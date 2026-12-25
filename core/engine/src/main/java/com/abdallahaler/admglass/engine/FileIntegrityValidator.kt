package com.abdallahaler.admglass.engine

import java.io.File

data class IntegrityReport(
    val valid: Boolean,
    val detectedKind: String,
    val reason: String? = null,
)

/**
 * Validates downloaded files before marking any task COMPLETED.
 * Prevents fake completions such as HTML error/login pages saved as video or archive files.
 */
object FileIntegrityValidator {
    private val mediaExtensions = setOf(
        "mp4", "mkv", "webm", "mov", "avi", "flv", "ts", "m4v", "mpeg", "mpg", "3gp",
        "mp3", "m4a", "aac", "flac", "wav", "opus", "ogg", "alac",
    )

    fun validate(file: File, expectedName: String, expectMedia: Boolean = false): IntegrityReport {
        if (!file.exists() || !file.isFile) {
            return IntegrityReport(false, "missing", "Downloaded file does not exist")
        }
        val length = file.length()
        if (length <= 0L) {
            return IntegrityReport(false, "empty", "Downloaded file is empty (0 bytes)")
        }
        val head = ByteArray(minOf(length, 512L).toInt())
        file.inputStream().use { input ->
            var read = 0
            while (read < head.size) {
                val n = input.read(head, read, head.size - read)
                if (n < 0) break
                read += n
            }
        }
        return validateHeader(head, expectedName, expectMedia)
    }

    fun validateHeader(head: ByteArray, expectedName: String, expectMedia: Boolean = false): IntegrityReport {
        if (head.isEmpty()) return IntegrityReport(false, "empty", "Empty file header")
        val ext = expectedName.substringAfterLast('.', "").lowercase()
        val isHtmlExpected = ext == "html" || ext == "htm"
        val kind = detectMagic(head)

        if (kind == "html" && !isHtmlExpected) {
            return IntegrityReport(
                valid = false,
                detectedKind = "html",
                reason = "Received an HTML web page instead of the actual file/media",
            )
        }
        if ((expectMedia || ext in mediaExtensions) && kind == "json") {
            return IntegrityReport(
                valid = false,
                detectedKind = "json",
                reason = "Received a JSON API error response instead of media",
            )
        }
        return IntegrityReport(valid = true, detectedKind = kind)
    }

    fun detectMagic(head: ByteArray): String {
        if (head.size >= 12 && head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() &&
            head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte()
        ) return "mp4"
        if (head.size >= 4 && head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
            head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte()
        ) return "mkv/webm"
        if (head.size >= 4 && head[0] == 'R'.code.toByte() && head[1] == 'I'.code.toByte() &&
            head[2] == 'F'.code.toByte() && head[3] == 'F'.code.toByte()
        ) return "riff"
        if (head.size >= 4 && head[0] == 'f'.code.toByte() && head[1] == 'L'.code.toByte() &&
            head[2] == 'a'.code.toByte() && head[3] == 'C'.code.toByte()
        ) return "flac"
        if (head.size >= 4 && head[0] == 'O'.code.toByte() && head[1] == 'g'.code.toByte() &&
            head[2] == 'g'.code.toByte() && head[3] == 'S'.code.toByte()
        ) return "ogg"
        if (head.size >= 3 && head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() &&
            head[2] == '3'.code.toByte()
        ) return "mp3"
        if (head.size >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) return "zip/apk"
        if (head.size >= 4 && head[0] == '%'.code.toByte() && head[1] == 'P'.code.toByte() &&
            head[2] == 'D'.code.toByte() && head[3] == 'F'.code.toByte()
        ) return "pdf"
        if (head.size >= 2 && head[0] == 0x1F.toByte() && head[1] == 0x8B.toByte()) return "gzip"
        if (head.size >= 3 && head[0] == 'F'.code.toByte() && head[1] == 'L'.code.toByte() &&
            head[2] == 'V'.code.toByte()
        ) return "flv"

        val text = head.decodeToString().trimStart().lowercase()
        if (text.startsWith("<!doctype html") || text.startsWith("<html") ||
            text.startsWith("<head") || text.contains("<html") && text.contains("<body")
        ) return "html"
        if (text.startsWith("{") && text.contains("\"error\"")) return "json"
        return "binary"
    }
}
