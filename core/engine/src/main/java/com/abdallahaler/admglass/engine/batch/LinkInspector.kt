package com.abdallahaler.admglass.engine.batch

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

data class LinkInspectionResult(
    val status: PreflightStatus,
    val httpStatus: Int? = null,
    val finalUrl: String? = null,
    val sizeBytes: Long? = null,
    val mimeType: String? = null,
    val contentDisposition: String? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    val resumeCapability: ResumeCapability = ResumeCapability.UNKNOWN,
    val retryAfterSec: Long? = null,
    val problemDetail: String? = null,
)

/**
 * Asynchronous Bounded Preflight Link Inspector (Section 6):
 * - Starts with `HEAD` (following redirects, capturing final URL, Content-Length > 4GB safe,
 *   Content-Disposition, ETag, Last-Modified, Accept-Ranges).
 * - If server rejects `HEAD` (405/403/501/400) OR omits Content-Length OR only declares `Accept-Ranges`
 *   without confirmation, performs a tiny `GET` with `Range: bytes=0-1`.
 * - NEVER trusts `Accept-Ranges` alone: confirms `CONFIRMED_206` ONLY on HTTP 206 + valid `Content-Range`.
 * - If server returns HTTP 200 (full file) instead of 206, immediately cancels the call & closes the stream
 *   to avoid wasting data, and reports `ResumeCapability.NOT_SUPPORTED`.
 * - Respects HTTP 429 + `Retry-After` (bounded max 1 retry, no loops).
 * - Uses standard TLS verification (never bypasses certificates).
 */
class LinkInspector(
    maxConcurrent: Int = 4,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
) {
    private val semaphore = Semaphore(maxConcurrent.coerceIn(1, 6))
    private val userAgent = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36"

    suspend fun inspect(rawUrl: String, confirmRange206: Boolean = true): LinkInspectionResult = withContext(Dispatchers.IO) {
        semaphore.withPermit {
            executeInspect(rawUrl, confirmRange206)
        }
    }

    /** Reads up to [maxBytes] from offset 0 ONLY if the server returns 206 Partial Content; cancels immediately on 200. */
    suspend fun fetchBoundedRangePrefix(rawUrl: String, maxBytes: Int): ByteArray? = withContext(Dispatchers.IO) {
        semaphore.withPermit {
            runCatching {
                val end = (maxBytes - 1).coerceAtLeast(0)
                val req = Request.Builder()
                    .url(rawUrl)
                    .get()
                    .header("Range", "bytes=0-$end")
                    .header("User-Agent", userAgent)
                    .build()
                val call = client.newCall(req)
                call.execute().use { resp ->
                    if (resp.code != 206 || !validRange(resp.header("Content-Range"), end, resp.header("Content-Length"))) {
                        call.cancel()
                        return@use null
                    }
                    val stream = resp.body?.byteStream() ?: return@use null
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var remaining = maxBytes
                    while (remaining > 0) {
                        val n = stream.read(buf, 0, minOf(buf.size, remaining))
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        remaining -= n
                    }
                    out.toByteArray()
                }
            }.getOrNull()
        }
    }

    private suspend fun executeInspect(rawUrl: String, confirmRange206: Boolean): LinkInspectionResult {
        var attempt = 0
        while (attempt <= 1) {
            attempt++
            val headStep = runCatching {
                val req = Request.Builder()
                    .url(rawUrl)
                    .head()
                    .header("User-Agent", userAgent)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val code = resp.code
                    val finalUrl = resp.request.url.toString()
                    val mime = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase(Locale.US)
                    val cd = resp.header("Content-Disposition")
                    val len = resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
                    val etag = resp.header("ETag")?.trim()
                    val lastMod = resp.header("Last-Modified")?.trim()
                    val acceptRanges = resp.header("Accept-Ranges")?.lowercase(Locale.US)
                    val retryAfter = resp.header("Retry-After")?.toLongOrNull()

                    when {
                        code == 429 -> HeadStep.RateLimited(code, retryAfter)
                        code == 410 -> HeadStep.Terminal(
                            LinkInspectionResult(PreflightStatus.EXPIRED, code, finalUrl, problemDetail = "HTTP 410 Gone")
                        )
                        code == 404 -> HeadStep.Terminal(
                            LinkInspectionResult(PreflightStatus.NOT_FOUND, code, finalUrl, problemDetail = "HTTP 404 Not Found")
                        )
                        code == 401 -> HeadStep.Terminal(
                            LinkInspectionResult(PreflightStatus.AUTH_ERROR, code, finalUrl, problemDetail = "HTTP 401 Unauthorized")
                        )
                        code == 403 -> {
                            // Some signed CDNs disallow HEAD (403) while allowing GET Range; try Range probe once before declaring expired!
                            HeadStep.NeedsRangeProbe(
                                fallbackStatus = if (SecureLinkPolicy.hasSensitiveParams(rawUrl)) PreflightStatus.EXPIRED else PreflightStatus.AUTH_ERROR,
                                headHttpCode = code,
                                finalUrl = finalUrl,
                                mimeType = mime,
                                contentDisposition = cd,
                                sizeBytes = len,
                                etag = etag,
                                lastModified = lastMod,
                                declaredAcceptRanges = acceptRanges == "bytes",
                            )
                        }
                        code == 405 || code == 501 || code == 400 -> HeadStep.NeedsRangeProbe(
                            fallbackStatus = PreflightStatus.NETWORK_ERROR,
                            headHttpCode = code,
                            finalUrl = finalUrl,
                            mimeType = mime,
                            contentDisposition = cd,
                            sizeBytes = len,
                            etag = etag,
                            lastModified = lastMod,
                            declaredAcceptRanges = acceptRanges == "bytes",
                        )
                        code in 200..299 -> {
                            if (mime == "text/html") {
                                HeadStep.Terminal(
                                    LinkInspectionResult(
                                        status = PreflightStatus.HTML_REJECTED,
                                        httpStatus = code,
                                        finalUrl = finalUrl,
                                        mimeType = mime,
                                        problemDetail = "Server returned HTML page instead of file",
                                    )
                                )
                            } else {
                                val declaredBytes = acceptRanges == "bytes"
                                val explicitlyNone = acceptRanges == "none"
                                val shouldVerifyRange = confirmRange206 && !explicitlyNone && (len == null || declaredBytes || acceptRanges == null)
                                if (shouldVerifyRange) {
                                    HeadStep.NeedsRangeProbe(
                                        fallbackStatus = PreflightStatus.READY,
                                        headHttpCode = code,
                                        finalUrl = finalUrl,
                                        mimeType = mime,
                                        contentDisposition = cd,
                                        sizeBytes = len,
                                        etag = etag,
                                        lastModified = lastMod,
                                        declaredAcceptRanges = declaredBytes,
                                    )
                                } else {
                                    HeadStep.Terminal(
                                        LinkInspectionResult(
                                            status = PreflightStatus.READY,
                                            httpStatus = code,
                                            finalUrl = finalUrl,
                                            sizeBytes = len,
                                            mimeType = mime,
                                            contentDisposition = cd,
                                            etag = etag,
                                            lastModified = lastMod,
                                            resumeCapability = when {
                                                explicitlyNone -> ResumeCapability.NOT_SUPPORTED
                                                declaredBytes -> ResumeCapability.HEADER_ONLY
                                                else -> ResumeCapability.UNKNOWN
                                            },
                                        )
                                    )
                                }
                            }
                        }
                        else -> HeadStep.Terminal(
                            LinkInspectionResult(
                                status = PreflightStatus.NETWORK_ERROR,
                                httpStatus = code,
                                finalUrl = finalUrl,
                                problemDetail = "HTTP $code",
                            )
                        )
                    }
                }
            }.getOrElse { err ->
                return LinkInspectionResult(
                    status = PreflightStatus.NETWORK_ERROR,
                    problemDetail = SecureLinkPolicy.redactForLogs(err.message ?: "Connection failed").take(140),
                )
            }

            when (headStep) {
                is HeadStep.Terminal -> return headStep.result
                is HeadStep.RateLimited -> {
                    if (attempt == 1) {
                        val waitSec = (headStep.retryAfterSec ?: 2L).coerceIn(1L, 5L)
                        delay(waitSec * 1000L)
                    } else {
                        return LinkInspectionResult(
                            status = PreflightStatus.RATE_LIMITED,
                            httpStatus = 429,
                            retryAfterSec = headStep.retryAfterSec,
                            problemDetail = "HTTP 429 Too Many Requests",
                        )
                    }
                }
                is HeadStep.NeedsRangeProbe -> return probeTinyRange(rawUrl, headStep)
            }
        }
        return LinkInspectionResult(PreflightStatus.NETWORK_ERROR, problemDetail = "Probe exhausted")
    }

    private fun probeTinyRange(rawUrl: String, head: HeadStep.NeedsRangeProbe): LinkInspectionResult = runCatching {
        val req = Request.Builder()
            .url(rawUrl)
            .get()
            .header("Range", "bytes=0-1")
            .header("User-Agent", userAgent)
            .build()
        val call = client.newCall(req)
        call.execute().use { resp ->
            val code = resp.code
            val finalUrl = resp.request.url.toString()
            val mime = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase(Locale.US) ?: head.mimeType
            val cd = resp.header("Content-Disposition") ?: head.contentDisposition
            val etag = resp.header("ETag")?.trim() ?: head.etag
            val lastMod = resp.header("Last-Modified")?.trim() ?: head.lastModified

            when {
                code == 410 -> LinkInspectionResult(PreflightStatus.EXPIRED, code, finalUrl, problemDetail = "HTTP 410 Gone")
                code == 404 -> LinkInspectionResult(PreflightStatus.NOT_FOUND, code, finalUrl, problemDetail = "HTTP 404 Not Found")
                code == 401 -> LinkInspectionResult(PreflightStatus.AUTH_ERROR, code, finalUrl, problemDetail = "HTTP 401 Unauthorized")
                code == 403 -> LinkInspectionResult(
                    status = if (SecureLinkPolicy.hasSensitiveParams(rawUrl)) PreflightStatus.EXPIRED else PreflightStatus.AUTH_ERROR,
                    httpStatus = code,
                    finalUrl = finalUrl,
                    problemDetail = if (SecureLinkPolicy.hasSensitiveParams(rawUrl)) "HTTP 403 (Signed URL expired or forbidden)" else "HTTP 403 Forbidden",
                )
                code == 429 -> LinkInspectionResult(
                    status = PreflightStatus.RATE_LIMITED,
                    httpStatus = 429,
                    finalUrl = finalUrl,
                    retryAfterSec = resp.header("Retry-After")?.toLongOrNull(),
                    problemDetail = "HTTP 429 Too Many Requests",
                )
                mime == "text/html" -> {
                    call.cancel()
                    LinkInspectionResult(
                        status = PreflightStatus.HTML_REJECTED,
                        httpStatus = code,
                        finalUrl = finalUrl,
                        mimeType = mime,
                        problemDetail = "Server returned HTML page instead of file",
                    )
                }
                code == 206 -> {
                    val rangeTotal = parseContentRangeTotal(resp.header("Content-Range"))
                    // Drain at most 2 bytes cleanly
                    val resolvedTotal = rangeTotal ?: head.sizeBytes
                    LinkInspectionResult(
                        status = PreflightStatus.READY,
                        httpStatus = 206,
                        finalUrl = finalUrl,
                        sizeBytes = resolvedTotal,
                        mimeType = mime,
                        contentDisposition = cd,
                        etag = etag,
                        lastModified = lastMod,
                        resumeCapability = if (validRange(resp.header("Content-Range"), 1, resp.header("Content-Length")) &&
                            (head.sizeBytes == null || rangeTotal == head.sizeBytes) &&
                            (head.etag == null || etag == head.etag)) {
                            ResumeCapability.CONFIRMED_206
                        } else {
                            ResumeCapability.HEADER_ONLY
                        },
                    )
                }
                code == 200 -> {
                    // Server ignored Range and started sending the full file -> ABORT IMMEDIATELY so we don't waste data!
                    val totalLen = resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L } ?: head.sizeBytes
                    call.cancel()
                    LinkInspectionResult(
                        status = PreflightStatus.READY,
                        httpStatus = 200,
                        finalUrl = finalUrl,
                        sizeBytes = totalLen,
                        mimeType = mime,
                        contentDisposition = cd,
                        etag = etag,
                        lastModified = lastMod,
                        resumeCapability = ResumeCapability.NOT_SUPPORTED,
                    )
                }
                else -> {
                    call.cancel()
                    LinkInspectionResult(
                        status = head.fallbackStatus,
                        httpStatus = code,
                        finalUrl = finalUrl,
                        sizeBytes = head.sizeBytes,
                        mimeType = mime,
                        contentDisposition = cd,
                        etag = etag,
                        lastModified = lastMod,
                        resumeCapability = if (head.declaredAcceptRanges) ResumeCapability.HEADER_ONLY else ResumeCapability.UNKNOWN,
                        problemDetail = "HTTP $code",
                    )
                }
            }
        }
    }.getOrElse { err ->
        LinkInspectionResult(
            status = if (head.fallbackStatus == PreflightStatus.READY) PreflightStatus.READY else PreflightStatus.NETWORK_ERROR,
            httpStatus = head.headHttpCode,
            finalUrl = head.finalUrl,
            sizeBytes = head.sizeBytes,
            mimeType = head.mimeType,
            contentDisposition = head.contentDisposition,
            etag = head.etag,
            lastModified = head.lastModified,
            resumeCapability = if (head.declaredAcceptRanges) ResumeCapability.HEADER_ONLY else ResumeCapability.UNKNOWN,
            problemDetail = SecureLinkPolicy.redactForLogs(err.message ?: "Range probe failed").take(140),
        )
    }

    private sealed interface HeadStep {
        data class Terminal(val result: LinkInspectionResult) : HeadStep
        data class RateLimited(val httpCode: Int, val retryAfterSec: Long?) : HeadStep
        data class NeedsRangeProbe(
            val fallbackStatus: PreflightStatus,
            val headHttpCode: Int,
            val finalUrl: String,
            val mimeType: String?,
            val contentDisposition: String?,
            val sizeBytes: Long?,
            val etag: String?,
            val lastModified: String?,
            val declaredAcceptRanges: Boolean,
        ) : HeadStep
    }

    companion object {
        private val rangePattern = Regex("bytes 0-([0-9]+)/([0-9]+)", RegexOption.IGNORE_CASE)
        internal fun validRange(header: String?, requestedEnd: Int, length: String?): Boolean {
            val match = rangePattern.matchEntire(header?.trim() ?: return false) ?: return false
            val end = match.groupValues[1].toLongOrNull() ?: return false
            val total = match.groupValues[2].toLongOrNull() ?: return false
            return total > 0 && end == minOf(requestedEnd.toLong(), total - 1) &&
                (length == null || length.toLongOrNull() == end + 1)
        }

        /** Parses total byte length from `Content-Range: bytes 0-1/5368709120` (>4GB Long safe; `*` -> `null`). */
        fun parseContentRangeTotal(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            val totalStr = header.substringAfter('/', "").trim()
            if (totalStr == "*" || totalStr.isBlank()) return null
            return totalStr.toLongOrNull()?.takeIf { it > 0L }
        }
    }
}
