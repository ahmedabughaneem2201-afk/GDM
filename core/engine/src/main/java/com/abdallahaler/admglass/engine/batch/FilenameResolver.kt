package com.abdallahaler.admglass.engine.batch

import com.abdallahaler.admglass.engine.FilenameSanitizer
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

enum class FilenameOrigin(val rank: Int) {
    USER_MANUAL(100),
    URL_QUERY_PARAM(90),
    CONTENT_DISPOSITION(85),
    FINAL_URL_PATH(70),
    IMPORT_TEXT_HINT(60),
    FALLBACK_GENERATED(10),
}

data class ResolvedFilename(
    /** Exact raw filename before normalization (kept in DB for provenance). */
    val originalFilename: String,
    /** Deduplicated-extension, path-safe filename (e.g. `.mkv.mkv` -> `.mkv`). */
    val normalizedFilename: String,
    val extension: String?,
    val origin: FilenameOrigin,
)

/**
 * Intelligent Filename Resolution Pipeline:
 * 1. User manual filename (`USER_MANUAL`)
 * 2. URL query `filename` / `response-content-disposition` / `file_name` / `file` / `fn` / `name` (`URL_QUERY_PARAM`)
 * 3. `Content-Disposition` (`filename*` RFC 8187 UTF-8 first, then `filename=`) (`CONTENT_DISPOSITION`)
 * 4. Final redirected URL path leaf (then original URL path leaf) (`FINAL_URL_PATH`)
 * 5. Import text hint (`IMPORT_TEXT_HINT`) + `Content-Type` extension ONLY when extension is missing
 * 6. Temporary fallback ONLY when no real filename can be resolved (`FALLBACK_GENERATED`)
 *
 * Hardening:
 * - Parses URL query & path directly without failing on `java.net.URI` for spaces, brackets, or Unicode.
 * - Supports single & double URL encoding, RFC 8187 `UTF-8''...`, Arabic & Chinese characters, and signed CDN URLs.
 * - NEVER mutates the original URL or drops query parameters / tokens.
 * - Deduplicates repeated extensions (`.mkv.mkv` -> `.mkv`) and strips `.bin` appended after known extensions (`.mkv.bin` -> `.mkv`).
 * - NEVER replaces a known extension with `.bin`.
 * - Rejects UUIDs, opaque CDN hashes, server hostnames, and previous fallback names (`Download 01.bin`, `Download_01.bin`).
 */
object FilenameResolver {
    private val uuidRegex = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE)
    private val opaqueHashRegex = Regex("^[0-9a-f_-]{24,}$", RegexOption.IGNORE_CASE)
    private val pureDigitsRegex = Regex("^\\d{6,}$")
    private val generatedFallbackRegex = Regex("^(?:download|file|media|video|untitled)[\\s_-]*\\d{0,4}(?:\\s*\\(\\d+\\))?$", RegexOption.IGNORE_CASE)
    private val genericLeafNames = setOf(
        "download", "dl", "dld", "file", "get", "stream", "video", "audio", "media", "index",
        "watch", "play", "view", "fetch", "blob", "content", "attachment", "redirect",
        "videoplayback", "master", "manifest", "playlist", "untitled", "null", "undefined",
    )
    val knownExtensions: Set<String> = setOf(
        "mkv", "mp4", "webm", "mov", "avi", "flv", "ts", "m4v", "3gp", "mpeg", "mpg", "ogv", "wmv", "rmvb",
        "mp3", "m4a", "aac", "flac", "wav", "opus", "ogg", "alac", "mka", "wma",
        "srt", "vtt", "ass", "ssa", "sub", "idx", "mks",
        "pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "epub", "txt", "csv", "json", "xml", "md", "cbz", "cbr",
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "apk", "xapk", "apks", "iso", "img", "dmg", "exe", "msi", "deb", "torrent",
        "png", "jpg", "jpeg", "webp", "gif", "svg", "avif", "bmp",
    )
    private val allRecognizedExtensions: Set<String> = knownExtensions + "bin"

    private val mimeToExt = mapOf(
        "video/x-matroska" to "mkv",
        "video/matroska" to "mkv",
        "video/mp4" to "mp4",
        "video/webm" to "webm",
        "video/quicktime" to "mov",
        "video/x-msvideo" to "avi",
        "video/mp2t" to "ts",
        "audio/mpeg" to "mp3",
        "audio/mp4" to "m4a",
        "audio/x-m4a" to "m4a",
        "audio/aac" to "aac",
        "audio/flac" to "flac",
        "audio/wav" to "wav",
        "audio/ogg" to "ogg",
        "audio/opus" to "opus",
        "text/vtt" to "vtt",
        "application/x-subrip" to "srt",
        "application/pdf" to "pdf",
        "application/zip" to "zip",
        "application/x-rar-compressed" to "rar",
        "application/vnd.rar" to "rar",
        "application/x-7z-compressed" to "7z",
        "application/vnd.android.package-archive" to "apk",
        "image/png" to "png",
        "image/jpeg" to "jpg",
        "image/webp" to "webp",
        "image/gif" to "gif",
    )

    fun resolve(
        rawUrl: String,
        finalRedirectedUrl: String? = null,
        contentDisposition: String? = null,
        mimeType: String? = null,
        importHint: String? = null,
        userManualName: String? = null,
        fallbackIndex: Int = 1,
    ): ResolvedFilename {
        val inferredExt = mimeToExtension(mimeType)

        // 1. User manual filename (highest priority; always preserved)
        userManualName?.trim()?.takeIf { it.isNotBlank() }?.let {
            return finalize(it, inferredExt, FilenameOrigin.USER_MANUAL)
        }

        // 2. URL query parameter `filename=` / `response-content-disposition=` (works offline & with Skip Server Check)
        val effectiveUrl = finalRedirectedUrl?.takeIf { it.isNotBlank() } ?: rawUrl
        extractFromQueryParams(rawUrl)?.takeIf { !isJunkFilename(it) }?.let {
            return finalize(it, inferredExt, FilenameOrigin.URL_QUERY_PARAM)
        }
        if (finalRedirectedUrl != null && finalRedirectedUrl != rawUrl) {
            extractFromQueryParams(finalRedirectedUrl)?.takeIf { !isJunkFilename(it) }?.let {
                return finalize(it, inferredExt, FilenameOrigin.URL_QUERY_PARAM)
            }
        }

        // 3. Content-Disposition header (RFC 8187 filename* UTF-8 first, then filename=)
        extractFromContentDisposition(contentDisposition)?.takeIf { !isJunkFilename(it) }?.let {
            return finalize(it, inferredExt, FilenameOrigin.CONTENT_DISPOSITION)
        }

        // 4. Final redirected URL path leaf (then original URL path leaf)
        extractFromUrlPath(effectiveUrl)?.takeIf { !isJunkFilename(it) }?.let {
            return finalize(it, inferredExt, FilenameOrigin.FINAL_URL_PATH)
        }
        if (finalRedirectedUrl != null && finalRedirectedUrl != rawUrl) {
            extractFromUrlPath(rawUrl)?.takeIf { !isJunkFilename(it) }?.let {
                return finalize(it, inferredExt, FilenameOrigin.FINAL_URL_PATH)
            }
        }

        // 5. Text / JSON / CSV import hint
        importHint?.trim()?.takeIf { it.isNotBlank() && !isJunkFilename(it) }?.let {
            return finalize(it, inferredExt, FilenameOrigin.IMPORT_TEXT_HINT)
        }

        // 6. Temporary fallback ONLY when no real filename exists (never a raw UUID or bare CDN host)
        val ext = inferredExt ?: "bin"
        val fallback = "Download_%02d.%s".format(Locale.US, fallbackIndex.coerceAtLeast(1), ext)
        return finalize(fallback, ext, FilenameOrigin.FALLBACK_GENERATED)
    }

    fun mimeToExtension(mimeType: String?): String? {
        val clean = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US) ?: return null
        if (clean == "application/octet-stream" || clean == "binary/octet-stream") return null
        return mimeToExt[clean]
    }

    fun extractFromContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        // RFC 8187 / RFC 5987: filename*=UTF-8''%D9%85...
        val rfc8187 = Regex("""(?i)filename\*\s*=\s*(?:UTF-8|utf-8)?'[^']*'([^;\r\n]+)""").find(header)?.groupValues?.get(1)
        if (!rfc8187.isNullOrBlank()) {
            val decoded = safeDecode(rfc8187.trim().trim('"'), decodePlusAsSpace = false)
            val leaf = stripPath(decoded)
            if (leaf.isNotBlank()) return leaf
        }
        val quoted = Regex("""filename\s*=\s*"([^"\r\n]+)"""", RegexOption.IGNORE_CASE).find(header)?.groupValues?.get(1)
        if (!quoted.isNullOrBlank()) {
            val leaf = stripPath(safeDecode(quoted.trim(), decodePlusAsSpace = false))
            if (leaf.isNotBlank()) return leaf
        }
        val unquoted = Regex("""filename\s*=\s*([^;\r\n]+)""", RegexOption.IGNORE_CASE).find(header)?.groupValues?.get(1)
        if (!unquoted.isNullOrBlank()) {
            val leaf = stripPath(safeDecode(unquoted.trim().trim('"'), decodePlusAsSpace = false))
            if (leaf.isNotBlank()) return leaf
        }
        return null
    }

    /**
     * Direct string-based query parser (never fails on `java.net.URI` for unencoded spaces,
     * brackets `[...]`, pipes, or Arabic/Chinese UTF-8 characters inside signed CDN URLs).
     */
    fun extractFromQueryParams(url: String): String? {
        val rawQuery = extractRawQuery(url) ?: return null
        val params = rawQuery.split('&').mapNotNull { pair ->
            val eq = pair.indexOf('=')
            if (eq <= 0) null
            else safeDecode(pair.substring(0, eq), decodePlusAsSpace = false).trim().lowercase(Locale.US) to pair.substring(eq + 1)
        }
        // Check response-content-disposition (S3/R2/Backblaze/CloudFront signed CDN links)
        params.firstOrNull { it.first in setOf("response-content-disposition", "rscd", "content-disposition") }?.let { (_, v) ->
            val decodedHeader = safeDecodeMulti(v, decodePlusAsSpace = true)
            extractFromContentDisposition(decodedHeader)?.let { candidate ->
                if (!isJunkFilename(candidate)) return candidate
            }
        }
        // Check RFC 8187 filename* directly in query params
        params.firstOrNull { it.first == "filename*" }?.let { (_, v) ->
            val afterCharset = v.substringAfter("''", v)
            val decoded = stripPath(safeDecodeMulti(afterCharset, decodePlusAsSpace = false))
            if (decoded.isNotBlank() && !isJunkFilename(decoded)) return decoded
        }
        for (key in listOf("filename", "file_name", "download_name", "downloadname", "attachment", "attname", "file", "fn", "name", "title", "download")) {
            params.firstOrNull { it.first == key }?.let { (_, v) ->
                val rawVal = v.trim().trim('"')
                if (rawVal.isNotEmpty() && rawVal.lowercase(Locale.US) !in setOf("1", "0", "true", "false", "yes", "no", "attachment")) {
                    val treatPlusAsSpace = rawVal.contains('+') && !rawVal.contains("%20", ignoreCase = true) && !rawVal.contains(' ') &&
                        !Regex("""(?:HDR10|DD|C\+|AC3|EAC3|H264|H265)\+""", RegexOption.IGNORE_CASE).containsMatchIn(rawVal)
                    val decoded = stripPath(safeDecodeMulti(rawVal, decodePlusAsSpace = treatPlusAsSpace))
                    if (decoded.isNotBlank() && !isJunkFilename(decoded)) return decoded
                }
            }
        }
        return null
    }

    fun extractFromUrlPath(url: String): String? {
        val path = extractRawPath(url) ?: return null
        val leaf = path.substringAfterLast('/').trim()
        if (leaf.isBlank()) return null
        val decoded = stripPath(safeDecodeMulti(leaf, decodePlusAsSpace = false))
        return decoded.takeIf { it.isNotBlank() }
    }

    /** Fixes repeated extensions (`.mkv.mkv` -> `.mkv`) and prevents `.bin` from overriding a real extension (`.mkv.bin` -> `.mkv`). */
    fun deduplicateRepeatedExtensions(filename: String): String {
        var cur = filename.trim()
        // Strip spurious `.bin` / `.dat` / `.tmp` appended after a known real extension (e.g. `ep01.mkv.bin` -> `ep01.mkv`)
        val binAfterKnown = Regex("""\.([a-z0-9]{2,6})\.(bin|dat|tmp)$""", RegexOption.IGNORE_CASE)
        while (true) {
            val m = binAfterKnown.find(cur) ?: break
            val realExt = m.groupValues[1].lowercase(Locale.US)
            if (realExt !in knownExtensions) break
            cur = cur.substring(0, m.range.first) + ".$realExt"
        }
        val repeatedRe = Regex("""\.([a-z0-9]{2,6})\.\1$""", RegexOption.IGNORE_CASE)
        while (true) {
            val m = repeatedRe.find(cur) ?: break
            val ext = m.groupValues[1].lowercase(Locale.US)
            if (ext !in allRecognizedExtensions) break
            cur = cur.substring(0, m.range.first) + ".$ext"
        }
        return cur
    }

    fun isJunkFilename(name: String): Boolean {
        val leaf = stripPath(name).trim()
        if (leaf.length < 2) return true
        val deduped = deduplicateRepeatedExtensions(leaf)
        val dot = deduped.lastIndexOf('.')
        val ext = if (dot > 0 && dot < deduped.length - 1) deduped.substring(dot + 1).lowercase(Locale.US) else ""
        val stem = if (dot > 0) deduped.substring(0, dot).trim() else deduped.trim()
        val lowStem = stem.lowercase(Locale.US)
        if (lowStem.isBlank()) return true
        if (lowStem in genericLeafNames) return true
        if (generatedFallbackRegex.matches(lowStem)) return true
        if (uuidRegex.matches(stem)) return true
        if (pureDigitsRegex.matches(stem) && (ext.isEmpty() || ext == "bin")) return true
        if (opaqueHashRegex.matches(stem) && !stem.contains(' ') && !stem.contains('.')) return true
        // Reject raw server hostnames like `cdn1.storage.example.com` (only when ending with a TLD, not a file extension)
        if (Regex("""^[a-z0-9-]+(\.[a-z0-9-]+){2,}$""", RegexOption.IGNORE_CASE).matches(deduped) &&
            ext !in knownExtensions &&
            ext in setOf("com", "net", "org", "io", "dev", "app", "cloud", "invalid", "local", "me", "tv", "co", "xyz", "info", "biz", "edu", "gov")
        ) return true
        return false
    }

    /** True if an existing saved task name looks like a bad fallback (`Download 01.bin`, UUID, `.mkv.mkv`, etc.). */
    fun isBrokenOrFallbackSavedName(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return true
        if (isJunkFilename(trimmed)) return true
        if (deduplicateRepeatedExtensions(trimmed) != trimmed) return true
        if (trimmed.lowercase(Locale.US).endsWith(".bin") && generatedFallbackRegex.matches(trimmed.substringBeforeLast('.'))) return true
        return false
    }

    private fun finalize(rawOriginal: String, fallbackExt: String?, origin: FilenameOrigin): ResolvedFilename {
        val original = stripPath(rawOriginal).trim()
        val deduped = deduplicateRepeatedExtensions(original)
        val dot = deduped.lastIndexOf('.')
        val rawExt = if (dot > 0 && dot < deduped.length - 1) {
            deduped.substring(dot + 1).lowercase(Locale.US).takeIf { it in allRecognizedExtensions }
        } else null
        // Never overwrite a known real extension with `.bin`
        val finalExt = when {
            rawExt != null && rawExt != "bin" -> rawExt
            rawExt == "bin" && fallbackExt != null && fallbackExt != "bin" -> fallbackExt
            rawExt != null -> rawExt
            else -> fallbackExt
        }
        val stem = if (rawExt != null) deduped.substring(0, dot) else deduped
        val normalized = FilenameSanitizer.sanitize(stem, finalExt)
        return ResolvedFilename(
            originalFilename = original,
            normalizedFilename = normalized,
            extension = finalExt,
            origin = origin,
        )
    }

    private fun extractRawQuery(url: String): String? {
        val noFrag = url.substringBefore('#')
        val qIdx = noFrag.indexOf('?')
        if (qIdx < 0 || qIdx >= noFrag.length - 1) return null
        return noFrag.substring(qIdx + 1)
    }

    private fun extractRawPath(url: String): String? {
        val noFrag = url.substringBefore('#').substringBefore('?')
        val schemeIdx = noFrag.indexOf("://")
        val afterScheme = if (schemeIdx >= 0) noFrag.substring(schemeIdx + 3) else noFrag
        val slashIdx = afterScheme.indexOf('/')
        if (slashIdx < 0) return null
        return afterScheme.substring(slashIdx)
    }

    private fun stripPath(value: String): String =
        value.replace("\u0000", "")
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()

    private fun safeDecodeMulti(value: String, decodePlusAsSpace: Boolean): String {
        var cur = safeDecode(value, decodePlusAsSpace)
        // Handle double-encoded query parameters (e.g. `%2520` or `%25D9%2585`) at most once more
        if (Regex("%[0-9a-fA-F]{2}").containsMatchIn(cur)) {
            val second = safeDecode(cur, decodePlusAsSpace = false)
            if (second.isNotBlank() && second != cur) cur = second
        }
        return cur
    }

    private fun safeDecode(value: String, decodePlusAsSpace: Boolean): String {
        val preservePlus = if (decodePlusAsSpace) value else value.replace("+", "%2B")
        val safe = preservePlus.replace(Regex("%(?![0-9a-fA-F]{2})"), "%25")
        return runCatching { URLDecoder.decode(safe, "UTF-8") }.getOrDefault(value)
    }
}
