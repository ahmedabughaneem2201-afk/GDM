package com.abdallahaler.admglass.downloads

import android.content.Context
import android.os.*
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.*
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/** One bounded worker per descriptor. Never wait on a binder or UI thread for segment data. */
internal object PreviewDescriptor {
    private val slots = Semaphore(6)
    fun open(context: Context, file: File, inode: Long, total: Long, valid: () -> Boolean,
             available: (Long) -> Long): ParcelFileDescriptor {
        if (!slots.tryAcquire()) throw FileNotFoundException("Preview busy")
        val worker = HandlerThread("ADM preview", Process.THREAD_PRIORITY_DEFAULT)
        var stream: FileInputStream? = null
        val closed = AtomicBoolean()
        fun release() {
            if (closed.compareAndSet(false,true)) {
                try { stream?.close() } finally { worker.quitSafely(); slots.release() }
            }
        }
        try {
            val input = FileInputStream(file)
            stream = input
            if (Os.fstat(input.fd).st_ino != inode || !valid()) throw FileNotFoundException()
            val reader = VerifiedRead(input.channel,total,valid,available)
            worker.start()
            val callback = object : ProxyFileDescriptorCallback() {
                override fun onGetSize() = reader.total
                override fun onRead(offset: Long, size: Int, data: ByteArray): Int =
                    try { reader.read(offset,size,data) }
                    catch (_: java.net.SocketTimeoutException) { throw ErrnoException("waiting",OsConstants.ETIMEDOUT) }
                    catch (_: Exception) { throw ErrnoException("read",OsConstants.EIO) }
                override fun onRelease() = release()
            }
            return context.getSystemService(StorageManager::class.java)!!.openProxyFileDescriptor(
                ParcelFileDescriptor.MODE_READ_ONLY, callback, Handler(worker.looper))
        } catch (e: Throwable) {
            release()
            if (e is Error) throw e
            throw FileNotFoundException("Cannot open partial video").apply { initCause(e) }
        }
    }
}
