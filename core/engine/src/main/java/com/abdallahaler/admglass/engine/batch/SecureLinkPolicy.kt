package com.abdallahaler.admglass.engine.batch

import java.net.URI
import java.util.Locale

/**
 * Security & Privacy guardrails for signed/temporary CDN URLs and storage paths (Section 13):
 * - Masks auth tokens, signatures, expiry keys, and long opaque query values for UI/logs
 *   while NEVER mutating the underlying download URL.
 * - Prevents path traversal (`..`, `/`, `\`, control chars) in series/season folder names.
 */
object SecureLinkPolicy {
    private val sensitiveParamHints = listOf(
        "token", "sig", "signature", "auth", "key", "secret", "pass", "pwd",
        "expires", "expire", "exp", "policy", "x-amz-", "x-goog-", "hdnts",
        "hmac", "hash", "session", "sid", "jwt", "bearer", "access", "cred",
        "download_id", "dl_token", "verify", "nonce", "cookie",
    )

    private val reservedDirNames = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    )

    private val signedUrlInText = Regex("""https?://[^\s<>"'`]+""", RegexOption.IGNORE_CASE)

    /** Masks sensitive query parameters for safe UI display without ever mutating the real URL. */
    fun maskSensitiveUrl(rawUrl: String): String {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return rawUrl.take(96)
        val scheme = uri.scheme ?: "https"
        val host = uri.host ?: return rawUrl.take(96)
        val port = if (uri.port > 0) ":${uri.port}" else ""
        val path = uri.rawPath.orEmpty()
        val rawQuery = uri.rawQuery
        if (rawQuery.isNullOrBlank()) return "$scheme://$host$port$path"

        val maskedParams = rawQuery.split('&').map { pair ->
            val eq = pair.indexOf('=')
            if (eq <= 0) return@map pair
            val k = pair.substring(0, eq)
            val v = pair.substring(eq + 1)
            val lowK = k.lowercase(Locale.US)
            val isFilenameParam = lowK in setOf("filename", "file", "name", "fn")
            val isSensitive = !isFilenameParam && (
                sensitiveParamHints.any { lowK.contains(it) } || v.length >= 24
            )
            if (isSensitive) "$k=***" else "$k=$v"
        }
        return "$scheme://$host$port$path?${maskedParams.joinToString("&")}"
    }

    /** Returns true if a URL appears to contain signed/temporary CDN auth parameters. */
    fun hasSensitiveParams(rawUrl: String): Boolean {
        val query = runCatching { URI(rawUrl).rawQuery }.getOrNull()?.lowercase(Locale.US) ?: return false
        return sensitiveParamHints.any { query.contains("$it=") || query.contains(it) }
    }

    /** Redacts all URLs inside arbitrary log or error strings so tokens never leak into logs/reports. */
    fun redactForLogs(text: String): String = signedUrlInText.replace(text) { m -> maskSensitiveUrl(m.value) }

    /**
     * Sanitizes a single folder segment (e.g. series name or `Season 01`) to block path traversal
     * (`..`, `/`, `\`, leading/trailing dots, control characters, Windows/Android reserved names).
     */
    fun sanitizeFolderSegment(raw: String, fallback: String = "Media"): String {
        val cleaned = raw
            .replace("..", " ")
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '.', '-')
            .take(80)
        if (cleaned.isBlank() || cleaned.uppercase(Locale.US) in reservedDirNames) return fallback
        return cleaned
    }

    /** Validates and normalizes a multi-segment relative path like `Fog Hill of Five Elements/Season 01`. */
    fun sanitizeRelativeSubPath(rawPath: String?): String? {
        if (rawPath.isNullOrBlank()) return null
        val parts = rawPath.split('/', '\\')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .map { sanitizeFolderSegment(it, "") }
            .filter { it.isNotEmpty() }
            .take(4)
        return parts.takeIf { it.isNotEmpty() }?.joinToString("/")
    }
}
