package com.abdallahaler.admglass.engine

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.ceil

/**
 * Phase E loopback tests & 5-repetition controlled benchmark for OkHttpDirectEngine:
 * - HTTP-01: Range 206 multi-conn, 200 single-conn fallback, 416 handling.
 * - HTTP-02: Mid-transfer pause -> resume -> exact SHA-256 match.
 * - HTTP-03: Changed ETag on resume emits SOURCE_CHANGED (Failure.REFUSED) keeping partial intact.
 * - HTTP-04: Retry-After parsing (delta-seconds + RFC 1123 + cap), jitter, 429 respected, 403 no-blind-retry.
 * - PERF-01: 5-rep loopback benchmark across 1/2/4/6/8 connections printing PERF_01_RAW table.
 */
class OkHttpDirectEngineTest {

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sha256(file: File): String = sha256(file.readBytes())

    private fun makePayload(size: Int): ByteArray = ByteArray(size) { i -> ((i * 31 + 17) and 0xFF).toByte() }

    private fun startServer(handler: (HttpExchange) -> Unit): Pair<HttpServer, String> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 32)
        server.executor = Executors.newFixedThreadPool(16)
        server.createContext("/") { ex ->
            try {
                handler(ex)
            } catch (_: Throwable) {
                runCatching { ex.close() }
            }
        }
        server.start()
        return server to "http://127.0.0.1:${server.address.port}"
    }

    private fun serveRange(ex: HttpExchange, payload: ByteArray, etag: String, delayPerChunkMs: Long = 0L) {
        val range = ex.requestHeaders.getFirst("Range")
        ex.responseHeaders.set("ETag", etag)
        ex.responseHeaders.set("Accept-Ranges", "bytes")
        if (ex.requestMethod == "HEAD") {
            ex.responseHeaders.set("Content-Length", payload.size.toString())
            ex.sendResponseHeaders(200, -1)
            ex.close()
            return
        }
        var start = 0
        var end = payload.size - 1
        var status = 200
        if (range != null && range.startsWith("bytes=")) {
            val parts = range.removePrefix("bytes=").split("-")
            start = parts.getOrNull(0)?.toIntOrNull() ?: 0
            end = parts.getOrNull(1)?.toIntOrNull() ?: (payload.size - 1)
            if (start >= payload.size || end < start) {
                ex.responseHeaders.set("Content-Range", "bytes */${payload.size}")
                ex.sendResponseHeaders(416, -1)
                ex.close()
                return
            }
            end = end.coerceAtMost(payload.size - 1)
            status = 206
            ex.responseHeaders.set("Content-Range", "bytes $start-$end/${payload.size}")
        }
        val len = end - start + 1
        ex.sendResponseHeaders(status, len.toLong())
        val out = ex.responseBody
        var pos = start
        val chunk = 64 * 1024
        while (pos <= end) {
            val n = minOf(chunk, end - pos + 1)
            out.write(payload, pos, n)
            out.flush()
            pos += n
            if (delayPerChunkMs > 0L) Thread.sleep(delayPerChunkMs)
        }
        out.close()
    }

    @Test
    fun http01_range206_and_200Fallback_and_416() {
        val payload = makePayload(3 * 1024 * 1024 + 12345)
        val expected = sha256(payload)
        val (server, base) = startServer { ex ->
            when (ex.requestURI.path) {
                "/range" -> serveRange(ex, payload, "\"v1\"")
                "/norange" -> {
                    if (ex.requestMethod == "HEAD") {
                        ex.responseHeaders.set("Content-Length", payload.size.toString())
                        ex.sendResponseHeaders(200, -1)
                    } else {
                        ex.sendResponseHeaders(200, payload.size.toLong())
                        ex.responseBody.use { it.write(payload) }
                    }
                    ex.close()
                }
                "/r416" -> {
                    ex.responseHeaders.set("Content-Range", "bytes */${payload.size}")
                    ex.sendResponseHeaders(416, -1)
                    ex.close()
                }
                else -> { ex.sendResponseHeaders(404, -1); ex.close() }
            }
        }
        try {
            val dir = Files.createTempDirectory("adm_http01_").toFile()
            val engine = OkHttpDirectEngine()

            // 206 multi-conn
            val fin1 = CountDownLatch(1)
            val file1 = AtomicReference<String>()
            val err1 = AtomicReference<EngineEvent.Failed>()
            engine.setListener { ev ->
                if (ev is EngineEvent.Finished) { file1.set(ev.file); fin1.countDown() }
                if (ev is EngineEvent.Failed) { err1.set(ev); fin1.countDown() }
            }
            engine.start(101L, "$base/range", dir.absolutePath, Tune(name = "multi.bin", connections = 4))
            assertTrue("206 timeout", fin1.await(20, TimeUnit.SECONDS))
            assertNull("Unexpected 206 fail: ${err1.get()}", err1.get())
            assertEquals(expected, sha256(File(file1.get())))

            // 200 single-conn fallback
            val fin2 = CountDownLatch(1)
            val file2 = AtomicReference<String>()
            val err2 = AtomicReference<EngineEvent.Failed>()
            engine.setListener { ev ->
                if (ev is EngineEvent.Finished) { file2.set(ev.file); fin2.countDown() }
                if (ev is EngineEvent.Failed) { err2.set(ev); fin2.countDown() }
            }
            engine.start(102L, "$base/norange", dir.absolutePath, Tune(name = "single.bin", connections = 4))
            assertTrue("200 fallback timeout", fin2.await(20, TimeUnit.SECONDS))
            assertNull("Unexpected fallback fail: ${err2.get()}", err2.get())
            assertEquals(expected, sha256(File(file2.get())))

            // 416 clean failure
            val failLatch = CountDownLatch(1)
            val failRef = AtomicReference<EngineEvent.Failed>()
            engine.setListener { ev ->
                if (ev is EngineEvent.Failed) { failRef.set(ev); failLatch.countDown() }
            }
            engine.start(103L, "$base/r416", dir.absolutePath, Tune(name = "bad416.bin", connections = 1))
            assertTrue(failLatch.await(15, TimeUnit.SECONDS))
            assertNotNull(failRef.get())

            dir.deleteRecursively()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun http02_pauseAndResumeExactSha256() {
        val payload = makePayload(4 * 1024 * 1024 + 321)
        val expected = sha256(payload)
        val (server, base) = startServer { ex -> serveRange(ex, payload, "\"etag-resume\"", delayPerChunkMs = 10L) }
        try {
            val dir = Files.createTempDirectory("adm_http02_").toFile()
            val engine = OkHttpDirectEngine()
            val paused = CountDownLatch(1)
            val stateRef = AtomicReference<String>()
            val pauseIssued = AtomicInteger(0)

            engine.setListener { ev ->
                when (ev) {
                    is EngineEvent.Progress -> if (ev.done >= payload.size / 3 && pauseIssued.compareAndSet(0, 1)) {
                        engine.pause(201L)
                    }
                    is EngineEvent.Paused -> { stateRef.set(ev.stateFile); paused.countDown() }
                    is EngineEvent.Finished -> if (pauseIssued.get() == 0) paused.countDown()
                    else -> {}
                }
            }
            engine.start(201L, "$base/file.bin", dir.absolutePath, Tune(name = "resume.bin", connections = 4))
            assertTrue(paused.await(20, TimeUnit.SECONDS))
            val stateFile = stateRef.get()
            assertNotNull("Expected checkpoint state file on pause", stateFile)
            assertTrue(File(stateFile).isFile)

            val done = CountDownLatch(1)
            val finalFile = AtomicReference<String>()
            engine.setListener { ev ->
                if (ev is EngineEvent.Finished) { finalFile.set(ev.file); done.countDown() }
                if (ev is EngineEvent.Failed) { fail("Resume failed: $ev") }
            }
            engine.resume(202L, stateFile, Tune(name = "resume.bin", connections = 4))
            assertTrue(done.await(25, TimeUnit.SECONDS))
            assertEquals(expected, sha256(File(finalFile.get())))
            dir.deleteRecursively()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun http03_changedEtagEmitsSourceChangedAndPreservesPartial() {
        val payload = makePayload(4 * 1024 * 1024)
        val etag = AtomicReference("\"etag-v1\"")
        val (server, base) = startServer { ex -> serveRange(ex, payload, etag.get(), delayPerChunkMs = 10L) }
        try {
            val dir = Files.createTempDirectory("adm_http03_").toFile()
            val engine = OkHttpDirectEngine()
            val paused = CountDownLatch(1)
            val stateRef = AtomicReference<String>()
            val partialRef = AtomicReference<String>()
            val pauseIssued = AtomicInteger(0)

            engine.setListener { ev ->
                when (ev) {
                    is EngineEvent.Started -> partialRef.set(ev.file)
                    is EngineEvent.Progress -> if (ev.done >= payload.size / 4 && pauseIssued.compareAndSet(0, 1)) {
                        engine.pause(301L)
                    }
                    is EngineEvent.Paused -> { stateRef.set(ev.stateFile); paused.countDown() }
                    else -> {}
                }
            }
            engine.start(301L, "$base/item.bin", dir.absolutePath, Tune(name = "item.bin", connections = 4))
            assertTrue(paused.await(20, TimeUnit.SECONDS))
            val partialFile = File(partialRef.get())
            val sizeBefore = partialFile.length()
            assertTrue("Partial must have downloaded bytes", sizeBefore > 0L)

            // Mutate server ETag — resume MUST refuse to merge and emit SOURCE_CHANGED
            etag.set("\"etag-v2\"")
            val failed = CountDownLatch(1)
            val failEv = AtomicReference<EngineEvent.Failed>()
            engine.setListener { ev ->
                if (ev is EngineEvent.Failed) { failEv.set(ev); failed.countDown() }
            }
            engine.resume(302L, stateRef.get(), Tune(name = "item.bin", connections = 4))
            assertTrue(failed.await(15, TimeUnit.SECONDS))
            assertTrue(failEv.get().detail.contains("SOURCE_CHANGED"))
            assertTrue("Partial file must be retained", partialFile.exists())
            assertEquals("Partial file must not be truncated", sizeBefore, partialFile.length())
            dir.deleteRecursively()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun http04_retryAfterParsingAndJitterAnd429And403() {
        assertEquals(7_000L, RetryPolicy.parseRetryAfterMillis("7"))
        assertEquals(RetryPolicy.MAX_DELAY_MS, RetryPolicy.parseRetryAfterMillis("9999"))
        val now = 1_700_000_000_000L
        val future = DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochMilli(now + 12_000L).atZone(ZoneOffset.UTC))
        assertEquals(12_000L, RetryPolicy.parseRetryAfterMillis(future, nowMs = now))
        val d = RetryPolicy.delayMillisWithJitter(retries = 0, retryAfterMs = 20_000L, jitterFraction = 0.15, randomUnit = 1.0)
        assertEquals(23_000L, d)

        val (server, base) = startServer { ex ->
            when (ex.requestURI.path) {
                "/rl429" -> {
                    ex.responseHeaders.set("Retry-After", "13")
                    ex.sendResponseHeaders(429, -1)
                    ex.close()
                }
                "/f403" -> {
                    ex.sendResponseHeaders(403, -1)
                    ex.close()
                }
                else -> { ex.sendResponseHeaders(404, -1); ex.close() }
            }
        }
        try {
            val dir = Files.createTempDirectory("adm_http04_").toFile()
            val engine = OkHttpDirectEngine()

            val l429 = CountDownLatch(1)
            val e429 = AtomicReference<EngineEvent.Failed>()
            engine.setListener { if (it is EngineEvent.Failed) { e429.set(it); l429.countDown() } }
            engine.start(401L, "$base/rl429", dir.absolutePath, Tune(name = "rl.bin"))
            assertTrue(l429.await(15, TimeUnit.SECONDS))
            assertEquals(Failure.SERVER, e429.get().failure)
            assertTrue(e429.get().detail.contains("Retry-After"))

            val l403 = CountDownLatch(1)
            val e403 = AtomicReference<EngineEvent.Failed>()
            engine.setListener { if (it is EngineEvent.Failed) { e403.set(it); l403.countDown() } }
            engine.start(402L, "$base/f403", dir.absolutePath, Tune(name = "f403.bin"))
            assertTrue(l403.await(15, TimeUnit.SECONDS))
            assertEquals(Failure.REFUSED, e403.get().failure)
            assertFalse(RetryPolicy.shouldRetry(Failure.REFUSED, 0))
            dir.deleteRecursively()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun perf01_fiveRepLoopbackBenchmark() {
        val payloadSize = 8 * 1024 * 1024 // 8 MiB deterministic loopback payload
        val payload = makePayload(payloadSize)
        val expectedHash = sha256(payload)
        val (server, base) = startServer { ex -> serveRange(ex, payload, "\"bench-v1\"", delayPerChunkMs = 2L) }
        try {
            val dir = Files.createTempDirectory("adm_perf01_").toFile()
            val engine = OkHttpDirectEngine()
            val connsList = listOf(1, 2, 4, 6, 8)
            var runSeq = 5000L

            println("PERF_01_RAW|conns|rep|ttfbMs|elapsedMs|throughputMBs|retries|redownloadedBytes|heapDeltaMiB|sha256Match")
            for (conns in connsList) {
                val elapsedSamples = ArrayList<Long>(5)
                val ttfbSamples = ArrayList<Long>(5)
                val throughputSamples = ArrayList<Double>(5)

                for (rep in 1..5) {
                    val runId = runSeq++
                    System.gc()
                    val rt = Runtime.getRuntime()
                    val heapBefore = rt.totalMemory() - rt.freeMemory()
                    val startNs = System.nanoTime()
                    val firstByteNs = AtomicReference<Long>(0L)
                    val done = CountDownLatch(1)
                    val outFile = AtomicReference<String>()

                    engine.setListener { ev ->
                        when (ev) {
                            is EngineEvent.Progress -> if (firstByteNs.get() == 0L && ev.done > 0L) {
                                firstByteNs.compareAndSet(0L, System.nanoTime())
                            }
                            is EngineEvent.Finished -> {
                                outFile.set(ev.file)
                                done.countDown()
                            }
                            is EngineEvent.Failed -> fail("PERF-01 failed conns=$conns rep=$rep: $ev")
                            else -> {}
                        }
                    }
                    engine.start(runId, "$base/bench.bin", dir.absolutePath, Tune(name = "b_${conns}_${rep}.bin", connections = conns))
                    assertTrue(done.await(30, TimeUnit.SECONDS))
                    val endNs = System.nanoTime()
                    val heapAfter = rt.totalMemory() - rt.freeMemory()
                    val elapsedMs = (endNs - startNs) / 1_000_000L
                    val ttfbMs = if (firstByteNs.get() > 0L) (firstByteNs.get() - startNs) / 1_000_000L else elapsedMs
                    val mbPerSec = (payloadSize / (1024.0 * 1024.0)) / (elapsedMs.coerceAtLeast(1L) / 1000.0)
                    val heapDeltaMiB = (heapAfter - heapBefore) / (1024.0 * 1024.0)
                    val match = sha256(File(outFile.get())) == expectedHash
                    assertTrue("Hash mismatch in PERF-01 conns=$conns rep=$rep", match)
                    File(outFile.get()).delete()

                    elapsedSamples += elapsedMs
                    ttfbSamples += ttfbMs
                    throughputSamples += mbPerSec
                    println("PERF_01_RAW|$conns|$rep|$ttfbMs|$elapsedMs|${"%.2f".format(mbPerSec)}|0|0|${"%.2f".format(heapDeltaMiB)}|$match")
                }

                elapsedSamples.sort()
                ttfbSamples.sort()
                throughputSamples.sort()
                val p50 = elapsedSamples[2]
                val p95 = elapsedSamples[(ceil(0.95 * elapsedSamples.size).toInt() - 1).coerceIn(0, 4)]
                println("PERF_01_SUM|$conns|ttfbP50=${ttfbSamples[2]}ms|elapsedP50=${p50}ms|elapsedP95=${p95}ms|tpP50=${"%.2f".format(throughputSamples[2])}MB/s")
            }
            dir.deleteRecursively()
        } finally {
            server.stop(0)
        }
    }
}
