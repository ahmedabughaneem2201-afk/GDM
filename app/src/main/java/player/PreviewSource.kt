package com.abdallahaler.admglass.player

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.abdallahaler.admglass.engine.OkHttpDirectEngine
import java.io.IOException
import java.io.InterruptedIOException

/** Only the local video uses the range guard. Subtitle reads pass through unchanged. */
internal class PreviewSource(
    private val delegate: DataSource,
    private val video: Uri,
    private val ranges: OkHttpDirectEngine.PreviewRanges
) : DataSource by delegate {
    private var position = 0L
    private var guarded = false

    override fun open(dataSpec: DataSpec): Long {
        guarded = dataSpec.uri == video
        position = dataSpec.position
        return delegate.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!guarded || length == 0) return delegate.read(buffer, offset, length)
        val deadline = System.nanoTime() + 12_000_000_000L
        var available = ranges.available(position)
        while (available == 0L && ranges.active && System.nanoTime() < deadline) {
            try { Thread.sleep(100) } catch (_: InterruptedException) { throw InterruptedIOException() }
            available = ranges.available(position)
        }
        if (available < 0) return -1
        if (available == 0L) throw IOException("Preview range not yet downloaded")
        val n = delegate.read(buffer, offset, minOf(length.toLong(), available).toInt())
        if (n > 0) position += n
        return n
    }
}
