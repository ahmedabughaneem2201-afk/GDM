package com.abdallahaler.admglass.engine

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class SegmentWorkStealerTest {

    @Test
    fun trySteal_splitsLargestRemainingTailSafely() {
        val segs = mutableListOf(
            OkHttpDirectEngine.Seg(0L, 1_000_000L, 950_000L),      // 50 KB left
            OkHttpDirectEngine.Seg(1_000_000L, 3_000_000L, 200_000L), // 1.8 MB left (victim!)
        )
        val stolen = OkHttpDirectEngine.SegmentWorkStealer.trySteal(segs, minChunkBytes = 256_000L)
        assertNotNull(stolen)
        assertEquals(3, segs.size)
        // Victim cursor = 1_200_000, rem = 1_800_000, mid = 2_100_000
        assertEquals(2_100_000L, segs[1].endExclusive)
        assertEquals(2_100_000L, stolen!!.start)
        assertEquals(3_000_000L, stolen.endExclusive)
        assertEquals(0L, stolen.done)

        // Small remaining segments must NOT be stolen
        val tiny = mutableListOf(OkHttpDirectEngine.Seg(0L, 400_000L, 0L))
        assertNull(OkHttpDirectEngine.SegmentWorkStealer.trySteal(tiny, minChunkBytes = 256_000L))
    }

    @Test
    fun transferModeUltra_scalesConnectionsAndParallelism() {
        val fastWifi = NetInfo(connected = true, wifi = true, metered = false, downKbps = 50_000)
        val metered = NetInfo(connected = true, wifi = false, metered = true, downKbps = 8_000)
        assertEquals(6, NetworkPolicy.parallelism(3, fastWifi, TransferMode.ULTRA))
        assertEquals(16, NetworkPolicy.connections(16, fastWifi, TransferMode.ULTRA, fileSizeBytes = 50L * 1024 * 1024))
        assertTrue(NetworkPolicy.connections(16, fastWifi, TransferMode.ULTRA, fileSizeBytes = 50L * 1024 * 1024) >= 12)
        assertTrue(NetworkPolicy.connections(16, metered, TransferMode.ULTRA, fileSizeBytes = 50L * 1024 * 1024) in 6..8)
        assertEquals(1, NetworkPolicy.parallelism(4, metered, TransferMode.DATA_SAVER))
    }

    @Test
    fun okhttpEngine_workStealingLoopback_reconstructsExactSha256() {
        val payloadSize = 4 * 1024 * 1024 // 4 MiB
        val payload = ByteArray(payloadSize) { ((it * 31) xor (it ushr 7)).toByte() }
        val expectedSha = sha256(payload)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val pool = Executors.newCachedThreadPool()
        server.executor = pool
        server.createContext("/ultra.bin") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            ex.responseHeaders.add("ETag", "\"ultra-v1\"")
            ex.responseHeaders.add("Accept-Ranges", "bytes")
            ex.responseHeaders.add("Content-Type", "application/octet-stream")
            if (range != null && range.startsWith("bytes=")) {
                val spec = range.removePrefix("bytes=").split("-")
                val start = spec[0].toInt()
                val end = if (spec.size > 1 && spec[1].isNotEmpty()) spec[1].toInt().coerceAtMost(payloadSize - 1) else payloadSize - 1
                val len = end - start + 1
                ex.responseHeaders.add("Content-Range", "bytes $start-$end/$payloadSize")
                ex.sendResponseHeaders(206, len.toLong())
                // Deliberately throttle the very first byte range so fast workers steal its tail!
                val slow = start == 0 && len > 100
                ex.responseBody.use { out ->
                    var pos = start
                    while (pos <= end) {
                        val chunk = minOf(65536, end - pos + 1)
                        out.write(payload, pos, chunk)
                        pos += chunk
                        if (slow) Thread.sleep(18L)
                    }
                }
            } else {
                ex.sendResponseHeaders(200, payloadSize.toLong())
                ex.responseBody.use { it.write(payload) }
            }
        }
        server.start()
        val dir = Files.createTempDirectory("adm-c33-ws").toFile()
        try {
            val engine = OkHttpDirectEngine()
            val doneLatch = CountDownLatch(1)
            val resultFile = AtomicReference<File?>(null)
            val errRef = AtomicReference<String?>(null)
            engine.setListener { ev ->
                when (ev) {
                    is EngineEvent.Finished -> {
                        resultFile.set(File(ev.file))
                        doneLatch.countDown()
                    }
                    is EngineEvent.Failed -> {
                        errRef.set("${ev.failure}: ${ev.detail}")
                        doneLatch.countDown()
                    }
                    else -> {}
                }
            }
            val url = "http://127.0.0.1:${server.address.port}/ultra.bin"
            engine.start(101L, url, dir.absolutePath, Tune(connections = 4, name = "ultra.bin"))
            assertTrue("Download timed out", doneLatch.await(30, TimeUnit.SECONDS))
            assertNull("Unexpected failure: ${errRef.get()}", errRef.get())
            val outFile = resultFile.get()
            assertNotNull(outFile)
            val actualBytes = outFile!!.readBytes()
            assertEquals(payloadSize, actualBytes.size)
            assertEquals(expectedSha, sha256(actualBytes))
            assertArrayEquals(payload.copyOfRange(0, 128), actualBytes.copyOfRange(0, 128))
        } finally {
            server.stop(0)
            pool.shutdownNow()
            dir.deleteRecursively()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
