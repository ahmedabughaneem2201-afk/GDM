package com.abdallahaler.admglass.downloads

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.TimeUnit

/** A non-EOF short FUSE read can zero-fill the rest of the page. Never return one. */
internal class VerifiedRead(
    private val channel: FileChannel,
    val total: Long,
    private val valid: () -> Boolean,
    private val available: (Long) -> Long,
    private val timeoutMs: Long = 12_000
) {
    init { require(total > 0 && timeoutMs in 1..60_000) }
    fun read(offset: Long, requested: Int, dst: ByteArray): Int {
        require(offset >= 0 && requested in 0..dst.size)
        if (offset >= total || requested == 0) return 0
        val count = minOf(requested.toLong(), total - offset).toInt()
        val start = System.nanoTime()
        var copied = 0
        while (copied < count) {
            if (!valid()) throw IOException("Preview no longer active")
            val position = offset + copied
            val ready = available(position)
            if (ready < 0) throw IOException("No coverage for offset")
            if (ready == 0L) {
                if (TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) >= timeoutMs)
                    throw java.net.SocketTimeoutException("Waiting for downloaded range")
                try { Thread.sleep(40) } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw java.io.InterruptedIOException()
                }
                continue
            }
            val chunk = minOf(ready, (count - copied).toLong()).toInt()
            val n = channel.read(ByteBuffer.wrap(dst, copied, chunk), position)
            if (n <= 0 || !valid()) throw IOException("Preview source changed")
            copied += n
        }
        return copied
    }
}
