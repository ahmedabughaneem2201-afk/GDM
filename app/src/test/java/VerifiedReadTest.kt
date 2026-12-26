package com.abdallahaler.admglass.downloads

import java.io.RandomAccessFile
import java.net.SocketTimeoutException
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class VerifiedReadTest {
    @Test fun preallocatedHoleCannotReturnZeros() {
        val f = Files.createTempFile("c38", ".mp4").toFile()
        try {
            RandomAccessFile(f, "rw").use { raf ->
                raf.setLength(8192)
                raf.write(byteArrayOf(4,5,6))
                val r=VerifiedRead(raf.channel,8192,{true},{(3L-it).coerceAtLeast(0)},40)
                val buf=ByteArray(4)
                assertEquals(3,r.read(0,3,buf))
                assertTrue(runCatching { r.read(0,4,buf) }.exceptionOrNull() is SocketTimeoutException)
            }
        } finally { f.delete() }
    }
    @Test fun adjacentSegmentsCanFillOneRead() {
        val f = Files.createTempFile("c38", ".mp4").toFile()
        try {
            val bytes=ByteArray(8192){(it%251).toByte()}
            f.writeBytes(bytes)
            f.inputStream().use {
                val reader=VerifiedRead(it.channel,8192,{true},{p->4096-p%4096})
                val out=ByteArray(8192)
                assertEquals(8192,reader.read(0,out.size,out))
                assertArrayEquals(bytes,out)
                assertEquals(0,reader.read(8192,1,out))
            }
        } finally { f.delete() }
    }
}
