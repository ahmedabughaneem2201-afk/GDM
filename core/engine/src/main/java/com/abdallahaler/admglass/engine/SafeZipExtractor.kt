package com.abdallahaler.admglass.engine

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * Safe opt-in ZIP extractor (DL-06):
 * - Rejects Zip-Slip traversal (`..`, absolute paths, Windows drive prefixes, NUL bytes, symlink escape).
 * - Enforces entry count cap, total uncompressed byte cap, and compression ratio cap (zip-bomb defense).
 * - Checks destination usableSpace before extracting.
 * - Retains the original archive file intact by default (`deleteSource = false`).
 */
object SafeZipExtractor {

    data class ExtractReport(
        val extractedFiles: Int,
        val createdDirs: Int,
        val totalBytesWritten: Long,
        val sourceRetained: Boolean,
        val destDir: String,
    )

    private const val BUFFER_BYTES = 32 * 1024
    private const val RATIO_CHECK_MIN_BYTES = 1L * 1024L * 1024L

    fun isSafeEntryName(rawName: String): Boolean {
        if (rawName.isEmpty() || rawName.indexOf('\u0000') >= 0) return false
        val normalized = rawName.replace('\\', '/')
        if (normalized.startsWith('/')) return false
        if (normalized.length >= 2 && normalized[1] == ':' && normalized[0].isLetter()) return false
        val segments = normalized.split('/')
        return segments.none { it == ".." }
    }

    fun extract(
        zipFile: File,
        destDir: File,
        maxEntries: Int = 2000,
        maxTotalBytes: Long = 2L * 1024L * 1024L * 1024L,
        maxRatio: Int = 100,
        deleteSource: Boolean = false,
    ): Result<ExtractReport> = runCatching {
        require(zipFile.isFile && zipFile.length() >= 0L) { "ZIP source missing" }
        require(maxEntries > 0 && maxTotalBytes > 0L && maxRatio > 0) { "Invalid extraction limits" }
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw IOException("Cannot create extraction directory")
        }
        val canonicalRoot = destDir.canonicalFile
        val rootPrefix = canonicalRoot.path + File.separator
        val compressedSize = maxOf(1L, zipFile.length())
        val minFree = destDir.usableSpace
        if (minFree > 0L && minFree < minOf(maxTotalBytes, compressedSize * 2L)) {
            throw IOException("Insufficient storage space for extraction")
        }

        var files = 0
        var dirs = 0
        var entries = 0
        var totalWritten = 0L
        val buffer = ByteArray(BUFFER_BYTES)

        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entries++
                if (entries > maxEntries) {
                    throw SecurityException("Archive exceeds max entry limit ($maxEntries)")
                }
                val name = entry.name
                if (!isSafeEntryName(name)) {
                    throw SecurityException("Blocked unsafe archive entry path")
                }
                val target = File(canonicalRoot, name.replace('\\', '/'))
                val canonicalTarget = target.canonicalFile
                if (canonicalTarget != canonicalRoot && !canonicalTarget.path.startsWith(rootPrefix)) {
                    throw SecurityException("Blocked Zip-Slip path traversal")
                }
                if (entry.isDirectory) {
                    if (!canonicalTarget.exists() && !canonicalTarget.mkdirs()) {
                        throw IOException("Failed creating directory")
                    }
                    dirs++
                } else {
                    val parent = canonicalTarget.parentFile
                    if (parent != null && !parent.exists() && !parent.mkdirs()) {
                        throw IOException("Failed creating parent directory")
                    }
                    BufferedOutputStream(FileOutputStream(canonicalTarget), BUFFER_BYTES).use { out ->
                        while (true) {
                            val read = zis.read(buffer)
                            if (read <= 0) break
                            totalWritten += read
                            if (totalWritten > maxTotalBytes) {
                                throw SecurityException("Archive exceeds max uncompressed size ($maxTotalBytes)")
                            }
                            if (totalWritten > RATIO_CHECK_MIN_BYTES && (totalWritten / compressedSize) > maxRatio) {
                                throw SecurityException("Archive exceeds compression ratio limit (${maxRatio}x)")
                            }
                            out.write(buffer, 0, read)
                        }
                    }
                    files++
                }
                zis.closeEntry()
            }
        }

        val retained = if (deleteSource) !zipFile.delete() else true
        ExtractReport(
            extractedFiles = files,
            createdDirs = dirs,
            totalBytesWritten = totalWritten,
            sourceRetained = retained,
            destDir = canonicalRoot.absolutePath,
        )
    }
}
