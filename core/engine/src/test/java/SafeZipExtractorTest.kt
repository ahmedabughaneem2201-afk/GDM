package com.abdallahaler.admglass.engine

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Unit tests for SafeZipExtractor (DL-06):
 * - Clean extraction retains original archive and matches SHA-256.
 * - Zip-Slip traversal (`../`, leading `/`, Windows drive, NUL byte) is strictly rejected.
 * - Entry count and uncompressed size caps reject zip-bomb inputs safely.
 */
class SafeZipExtractorTest {

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun buildZip(file: File, entries: List<Pair<String, ByteArray>>) {
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                if (!name.endsWith("/")) zos.write(data)
                zos.closeEntry()
            }
        }
    }

    @Test
    fun cleanExtractRetainsOriginalAndMatchesHash() {
        val dir = Files.createTempDirectory("adm_zip_ok_").toFile()
        try {
            val zip = File(dir, "sample.zip")
            val dest = File(dir, "out")
            val helloBytes = "مرحبا ADM Glass".toByteArray(Charsets.UTF_8)
            val nestedBytes = ByteArray(1024) { (it and 0xFF).toByte() }
            buildZip(zip, listOf("hello.txt" to helloBytes, "sub/" to ByteArray(0), "sub/data.bin" to nestedBytes))

            val res = SafeZipExtractor.extract(zip, dest, deleteSource = false)
            assertTrue("Expected success: ${res.exceptionOrNull()}", res.isSuccess)
            val report = res.getOrThrow()
            assertEquals(2, report.extractedFiles)
            assertTrue(report.sourceRetained)
            assertTrue("Original ZIP must remain intact", zip.exists())
            assertEquals(sha256(helloBytes), sha256(File(dest, "hello.txt").readBytes()))
            assertEquals(sha256(nestedBytes), sha256(File(dest, "sub/data.bin").readBytes()))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun zipSlipTraversalStrictlyRejected() {
        assertFalse(SafeZipExtractor.isSafeEntryName("../evil.txt"))
        assertFalse(SafeZipExtractor.isSafeEntryName("sub/../../evil.txt"))
        assertFalse(SafeZipExtractor.isSafeEntryName("/etc/passwd"))
        assertFalse(SafeZipExtractor.isSafeEntryName("C:\\Windows\\bad.dll"))
        assertFalse(SafeZipExtractor.isSafeEntryName("good\u0000bad.txt"))
        assertTrue(SafeZipExtractor.isSafeEntryName("folder/file.mkv"))

        val dir = Files.createTempDirectory("adm_zip_slip_").toFile()
        try {
            val zip = File(dir, "slip.zip")
            val dest = File(dir, "out")
            buildZip(zip, listOf("../escaped.txt" to "boom".toByteArray()))
            val res = SafeZipExtractor.extract(zip, dest)
            assertTrue("Zip-Slip must fail", res.isFailure)
            assertFalse("Escaped file must NOT exist", File(dir, "escaped.txt").exists())
            assertTrue("Original archive must remain intact", zip.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun entryAndByteCapsRejectZipBomb() {
        val dir = Files.createTempDirectory("adm_zip_bomb_").toFile()
        try {
            val zip = File(dir, "many.zip")
            val dest = File(dir, "out")
            buildZip(zip, (1..10).map { "f$it.txt" to "0123456789".toByteArray() })
            assertTrue(SafeZipExtractor.extract(zip, dest, maxEntries = 5).isFailure)
            assertTrue(SafeZipExtractor.extract(zip, File(dir, "out2"), maxTotalBytes = 50L).isFailure)
        } finally {
            dir.deleteRecursively()
        }
    }
}
