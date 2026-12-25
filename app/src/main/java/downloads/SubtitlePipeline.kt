package com.abdallahaler.admglass.downloads

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

enum class SubtitleTrackStatus {
    PENDING,
    DOWNLOADING,
    SUCCEEDED,
    RATE_LIMITED_429,
    NOT_AVAILABLE,
    INVALID_HTML,
    FAILED,
}

data class SubtitleRequest(
    val langs: List<String>,
    val format: String = "srt",
    val embed: Boolean = false,
)

data class SubtitleTrackResult(
    val langCode: String,
    val format: String,
    val status: SubtitleTrackStatus,
    val file: File? = null,
    val attemptsUsed: Int = 1,
    val retryAfterSec: Long? = null,
    val error: String? = null,
)

data class SubtitleBatchResult(
    val results: List<SubtitleTrackResult>,
    val downloadedFiles: List<File>,
    val hadRateLimit429: Boolean,
) {
    val allSucceeded: Boolean get() = results.isNotEmpty() && results.all { it.status == SubtitleTrackStatus.SUCCEEDED }
    val partialSuccess: Boolean get() = downloadedFiles.isNotEmpty() && results.any { it.status != SubtitleTrackStatus.SUCCEEDED }
    val allFailed: Boolean get() = downloadedFiles.isEmpty()

    fun summary(arabic: Boolean): String {
        val ok = results.filter { it.status == SubtitleTrackStatus.SUCCEEDED }.map { it.langCode }
        val r429 = results.filter { it.status == SubtitleTrackStatus.RATE_LIMITED_429 }.map { it.langCode }
        val otherFail = results.filter {
            it.status != SubtitleTrackStatus.SUCCEEDED && it.status != SubtitleTrackStatus.RATE_LIMITED_429
        }.map { it.langCode }
        val parts = mutableListOf<String>()
        if (ok.isNotEmpty()) parts += if (arabic) "ترجمات مكتملة: ${ok.joinToString(",")}" else "Subtitles OK: ${ok.joinToString(",")}"
        if (r429.isNotEmpty()) parts += if (arabic) "تقييد 429 للترجمة: ${r429.joinToString(",")} (أعد المحاولة لاحقًا)" else "Subtitle 429 rate-limited: ${r429.joinToString(",")} (retry later)"
        if (otherFail.isNotEmpty()) parts += if (arabic) "غير متوفر/تعذر: ${otherFail.joinToString(",")}" else "Unavailable/failed: ${otherFail.joinToString(",")}"
        return parts.joinToString(" · ")
    }
}

/**
 * Parses explicit user-requested subtitle specifications ONLY.
 * NEVER injects default "ar,en" when the user did not select any subtitle language.
 */
object SubtitleSpecParser {
    fun parse(selector: String): SubtitleRequest? {
        val raw = when {
            selector.startsWith("subs:") -> selector.removePrefix("subs:")
            selector.contains("|subs=") -> selector.substringAfter("|subs=")
            else -> return null
        }.trim()
        if (raw.isBlank()) return null
        val parts = raw.split(':')
        val langs = parts.getOrNull(0)
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() && it.length <= 20 }
            ?.distinct()
            .orEmpty()
        if (langs.isEmpty()) return null
        val fmt = parts.getOrNull(1)?.lowercase()?.takeIf { it in setOf("srt", "vtt", "ass", "ssa") } ?: "srt"
        val embed = parts.getOrNull(2)?.equals("embed", ignoreCase = true) == true
        return SubtitleRequest(langs = langs, format = fmt, embed = embed)
    }

    fun stripSubtitlesFromSelector(selector: String): String =
        selector.substringBefore("|subs=").trim()
}

/**
 * Validates actual subtitle file contents to guarantee HTML error pages or empty/corrupted
 * files are NEVER saved as `.srt`, `.vtt`, or `.ass`.
 */
object SubtitleValidator {
    fun validate(file: File, expectedFormat: String? = null): Pair<Boolean, String> {
        if (!file.isFile || file.length() < 16L) {
            return false to "Subtitle file is empty or too short (${file.length()} B)"
        }
        val headBytes = runCatching {
            file.inputStream().use { inp ->
                val buf = ByteArray(4096)
                val n = inp.read(buf)
                if (n <= 0) "" else String(buf, 0, n, Charsets.UTF_8)
            }
        }.getOrDefault("")

        val trimmed = headBytes.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        val low = trimmed.lowercase()
        if (low.startsWith("<!doctype") || low.startsWith("<html") || low.contains("<head>") ||
            low.contains("<body") || low.contains("http error 429") || low.contains("too many requests")
        ) {
            return false to "Rejected HTML/error page masquerading as subtitle file"
        }

        val ext = (expectedFormat ?: file.extension).lowercase()
        val hasCueArrow = trimmed.contains("-->")
        val hasVttHeader = low.startsWith("webvtt")
        val hasAssSection = low.contains("[script info]") || low.contains("dialogue:")

        val valid = when (ext) {
            "vtt" -> hasVttHeader || hasCueArrow
            "srt" -> hasCueArrow
            "ass", "ssa" -> hasAssSection
            else -> hasCueArrow || hasVttHeader || hasAssSection
        }
        return if (valid) true to "Valid $ext subtitle (${file.length()} B)"
        else false to "Invalid $ext subtitle structure (missing timestamps/header)"
    }
}

/**
 * Bounded HTTP 429 & Retry-After backoff policy for subtitles (NEVER infinite retries!).
 */
object SubtitleRetryPolicy {
    const val MAX_ATTEMPTS = 3
    private const val MIN_BACKOFF_MS = 1_500L
    private const val MAX_BACKOFF_MS = 25_000L

    fun parseRetryAfterSeconds(raw: String?): Long? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        s.toLongOrNull()?.let { return it.coerceIn(1L, 60L) }
        val m = Regex("retry[- ]after[:\\s]+(\\d+)", RegexOption.IGNORE_CASE).find(s)
        return m?.groupValues?.getOrNull(1)?.toLongOrNull()?.coerceIn(1L, 60L)
    }

    fun isRateLimited429(message: String?): Boolean {
        val low = message?.lowercase().orEmpty()
        return low.contains("429") || low.contains("too many requests")
    }

    fun computeBackoffMs(attemptIndexZeroBased: Int, retryAfterSec: Long?): Long {
        if (retryAfterSec != null && retryAfterSec > 0L) {
            return (retryAfterSec * 1000L).coerceIn(1_000L, MAX_BACKOFF_MS)
        }
        val exp = when (attemptIndexZeroBased) {
            0 -> 2_000L
            1 -> 5_000L
            else -> 12_000L
        }
        return exp.coerceIn(MIN_BACKOFF_MS, MAX_BACKOFF_MS)
    }

    /**
     * Direct HTTP subtitle downloader honoring HTTP 429 + Retry-After + bounded exponential
     * backoff + SubtitleValidator HTML rejection.
     */
    suspend fun downloadDirectSubtitleWithPolicy(
        client: OkHttpClient,
        url: String,
        langCode: String,
        format: String,
        outFile: File,
        maxAttempts: Int = MAX_ATTEMPTS,
        baseDelayScaleMs: Long = 1000L,
    ): SubtitleTrackResult {
        var lastErr: String? = null
        var lastRetryAfter: Long? = null
        var attempts = 0

        for (attempt in 0 until maxAttempts.coerceIn(1, MAX_ATTEMPTS)) {
            attempts = attempt + 1
            try {
                val req = Request.Builder().url(url).get().build()
                client.newCall(req).execute().use { resp ->
                    if (resp.code == 429) {
                        val ra = parseRetryAfterSeconds(resp.header("Retry-After"))
                        lastRetryAfter = ra
                        lastErr = "HTTP 429 Too Many Requests" + (ra?.let { " (Retry-After=${it}s)" } ?: "")
                        if (attempt + 1 < maxAttempts) {
                            val waitMs = if (ra != null) (ra * baseDelayScaleMs).coerceAtMost(MAX_BACKOFF_MS)
                            else ((attempt + 1) * baseDelayScaleMs).coerceAtMost(MAX_BACKOFF_MS)
                            delay(waitMs)
                            return@use
                        }
                        return SubtitleTrackResult(
                            langCode = langCode,
                            format = format,
                            status = SubtitleTrackStatus.RATE_LIMITED_429,
                            attemptsUsed = attempts,
                            retryAfterSec = lastRetryAfter,
                            error = lastErr,
                        )
                    }
                    if (!resp.isSuccessful) {
                        lastErr = "HTTP ${resp.code}"
                        return SubtitleTrackResult(
                            langCode = langCode,
                            format = format,
                            status = if (resp.code == 404) SubtitleTrackStatus.NOT_AVAILABLE else SubtitleTrackStatus.FAILED,
                            attemptsUsed = attempts,
                            error = lastErr,
                        )
                    }
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    outFile.parentFile?.mkdirs()
                    outFile.writeBytes(bytes)
                    val (ok, reason) = SubtitleValidator.validate(outFile, format)
                    if (!ok) {
                        outFile.delete()
                        return SubtitleTrackResult(
                            langCode = langCode,
                            format = format,
                            status = SubtitleTrackStatus.INVALID_HTML,
                            attemptsUsed = attempts,
                            error = reason,
                        )
                    }
                    return SubtitleTrackResult(
                        langCode = langCode,
                        format = format,
                        status = SubtitleTrackStatus.SUCCEEDED,
                        file = outFile,
                        attemptsUsed = attempts,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                lastErr = e.message ?: e.javaClass.simpleName
                if (attempt + 1 < maxAttempts) {
                    delay(computeBackoffMs(attempt, null).coerceAtMost(baseDelayScaleMs * 4))
                }
            }
        }
        return SubtitleTrackResult(
            langCode = langCode,
            format = format,
            status = if (isRateLimited429(lastErr)) SubtitleTrackStatus.RATE_LIMITED_429 else SubtitleTrackStatus.FAILED,
            attemptsUsed = attempts,
            retryAfterSec = lastRetryAfter,
            error = lastErr ?: "Subtitle download failed",
        )
    }
}
