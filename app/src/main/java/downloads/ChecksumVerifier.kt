package com.abdallahaler.admglass.downloads

import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest

enum class ChecksumAlgorithm(val jcaName: String, val label: String, val hexLength: Int) {
    SHA256("SHA-256", "SHA-256", 64),
    MD5("MD5", "MD5", 32),
}

enum class ChecksumVerdict {
    MATCH,
    MISMATCH,
    INVALID_INPUT,
    IO_ERROR,
}

data class ChecksumResult(
    val verdict: ChecksumVerdict,
    val algorithm: ChecksumAlgorithm? = null,
    val expectedHex: String? = null,
    val actualHex: String? = null,
    val message: String? = null,
)

/**
 * Pure-JVM file integrity verifier supporting SHA-256 (64 hex chars) and MD5 (32 hex chars).
 * Strips whitespace, optional algorithm prefixes (`sha256:`, `md5:`), and compares case-insensitively.
 */
object ChecksumVerifier {
    fun normalizeHex(raw: String): String = raw
        .trim()
        .removePrefix("sha256:").removePrefix("SHA256:")
        .removePrefix("sha-256:").removePrefix("SHA-256:")
        .removePrefix("md5:").removePrefix("MD5:")
        .replace(Regex("\\s+"), "")
        .lowercase()

    fun detectAlgorithm(rawExpected: String): ChecksumAlgorithm? {
        val hex = normalizeHex(rawExpected)
        if (!hex.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return when (hex.length) {
            64 -> ChecksumAlgorithm.SHA256
            32 -> ChecksumAlgorithm.MD5
            else -> null
        }
    }

    fun computeHash(stream: InputStream, algorithm: ChecksumAlgorithm): String {
        val md = MessageDigest.getInstance(algorithm.jcaName)
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
        }
        val sb = StringBuilder(algorithm.hexLength)
        for (b in md.digest()) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_CHARS[v ushr 4])
            sb.append(HEX_CHARS[v and 0x0F])
        }
        return sb.toString()
    }

    fun verifyStream(stream: InputStream, rawExpected: String): ChecksumResult {
        val expected = normalizeHex(rawExpected)
        val algo = detectAlgorithm(expected) ?: return ChecksumResult(
            verdict = ChecksumVerdict.INVALID_INPUT,
            expectedHex = expected.ifBlank { null },
            message = "Enter a valid 64-char SHA-256 or 32-char MD5 hex digest",
        )
        return try {
            val actual = computeHash(stream, algo)
            ChecksumResult(
                verdict = if (actual.equals(expected, ignoreCase = true)) ChecksumVerdict.MATCH else ChecksumVerdict.MISMATCH,
                algorithm = algo,
                expectedHex = expected,
                actualHex = actual,
            )
        } catch (e: Exception) {
            ChecksumResult(
                verdict = ChecksumVerdict.IO_ERROR,
                algorithm = algo,
                expectedHex = expected,
                message = e.message ?: e.javaClass.simpleName,
            )
        }
    }

    fun verifyFile(file: File, rawExpected: String): ChecksumResult {
        val expected = normalizeHex(rawExpected)
        val algo = detectAlgorithm(expected) ?: return ChecksumResult(
            verdict = ChecksumVerdict.INVALID_INPUT,
            expectedHex = expected.ifBlank { null },
            message = "Enter a valid 64-char SHA-256 or 32-char MD5 hex digest",
        )
        if (!file.isFile) {
            return ChecksumResult(
                verdict = ChecksumVerdict.IO_ERROR,
                algorithm = algo,
                expectedHex = expected,
                message = "File not found: ${file.name}",
            )
        }
        return try {
            FileInputStream(file).use { verifyStream(it, expected) }
        } catch (e: Exception) {
            ChecksumResult(
                verdict = ChecksumVerdict.IO_ERROR,
                algorithm = algo,
                expectedHex = expected,
                message = e.message ?: e.javaClass.simpleName,
            )
        }
    }

    private const val HEX_CHARS = "0123456789abcdef"
}
