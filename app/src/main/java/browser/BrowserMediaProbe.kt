package com.abdallahaler.admglass.browser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Bounded Metadata Probe Scheduler (Section 6 — META-01 & META-02):
 * - Concurrency limited to 2 in-flight probes (never saturates mobile connections).
 * - 90-second TTL cache per URL.
 * - Uses HEAD first; if server rejects HEAD (405/403/501) or omits Content-Length, performs
 *   a tiny `Range: bytes=0-1` probe and reads total length from `Content-Range: bytes 0-1/<TOTAL>`
 *   (NEVER treating sample length `2` as file size!).
 * - Respects HTTP 429 + `Retry-After` (bounded max 1 retry, no loops).
 * - Parses authorized HLS (.m3u8) / DASH (.mpd) manifests into grouped StreamVariants + estimated VOD size.
 * - Rejects `text/html` pages masquerading as media.
 */
class BrowserMediaProbeScheduler(
    private val maxConcurrent: Int = 2,
    private val cacheTtlMs: Long = 90_000L,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
) {
    data class ProbeOutcome(
        val url: String,
        val mimeType: String? = null,
        val contentDisposition: String? = null,
        val sizeBytes: Long? = null,
        val sizeKind: SizeKind = SizeKind.UNKNOWN,
        val estimateBasis: SizeEstimateBasis = SizeEstimateBasis.UNKNOWN,
        val segmentCount: Int? = null,
        val resumable: Boolean? = null,
        val resumeStatus: ResumeStatus = ResumeStatus.UNKNOWN,
        val variants: List<StreamVariant> = emptyList(),
        val audioTracks: List<AudioTrackMeta> = emptyList(),
        val subtitleTracks: List<SubtitleTrackMeta> = emptyList(),
        val durationSec: Long? = null,
        val streamType: StreamType? = null,
        val eligibility: DownloadEligibility = DownloadEligibility.READY,
        val eligibilityReason: String? = null,
        val isHtmlRejection: Boolean = false,
        val cachedAtMs: Long = System.currentTimeMillis(),
    )

    private val semaphore = Semaphore(maxConcurrent.coerceIn(1, 4))
    private val cache = ConcurrentHashMap<String, ProbeOutcome>()

    fun clear() = cache.clear()

    suspend fun probe(candidate: MediaCandidate): ProbeOutcome = withContext(Dispatchers.IO) {
        val key = candidate.url.substringBefore('#')
        val now = System.currentTimeMillis()
        cache[key]?.takeIf { now - it.cachedAtMs < cacheTtlMs }?.let { return@withContext it }

        semaphore.withPermit {
            val secondCheck = cache[key]?.takeIf { System.currentTimeMillis() - it.cachedAtMs < cacheTtlMs }
            if (secondCheck != null) return@withPermit secondCheck

            val result = executeBoundedProbe(candidate)
            if (cache.size >= 128) {
                cache.entries.removeIf { System.currentTimeMillis() - it.value.cachedAtMs >= cacheTtlMs }
                if (cache.size >= 128) cache.keys.firstOrNull()?.let { cache.remove(it) }
            }
            if(result.eligibility==DownloadEligibility.READY) cache[key] = result
            result
        }
    }

    private suspend fun executeBoundedProbe(candidate: MediaCandidate): ProbeOutcome {
        if (candidate.streamType == StreamType.MSE_BLOB_ONLY || candidate.url.startsWith("blob:", ignoreCase = true)) {
            return ProbeOutcome(
                url = candidate.url,
                streamType = StreamType.MSE_BLOB_ONLY,
                eligibility = DownloadEligibility.MSE_NO_DIRECT_SOURCE,
                eligibilityReason = "Temporary MSE/Blob stream — cannot be downloaded directly without manifest/extractor",
                resumeStatus = ResumeStatus.UNSUPPORTED,
                resumable = false,
            )
        }
        // HLS / DASH manifests: fetch small text manifest (never use manifest byte size as video size!)
        if (candidate.category == MediaCategory.STREAM) {
            return probeManifest(candidate)
        }
        var attempt = 0
        while (attempt <= 1) {
            attempt++
            val headOutcome = runCatching {
                val req = Request.Builder()
                    .url(candidate.url)
                    .head()
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val code = resp.code
                    if (code == 429) {
                        val waitSec = resp.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 5L) ?: 2L
                        return@use Pair(code, waitSec)
                    }
                    if (code == 403 || code == 401) {
                        return@use Pair(code, -1L)
                    }
                    if (code == 404 || code == 410) {
                        return@use Pair(code, -2L)
                    }
                    if (code in 200..299) {
                        val mime = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
                        if (mime == "text/html") {
                            return@use ProbeOutcome(candidate.url, mimeType = mime, isHtmlRejection = true, eligibility = DownloadEligibility.UNSUPPORTED)
                        }
                        val cd = resp.header("Content-Disposition")
                        val len = resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
                        // Never mark resume as VERIFIED from HEAD Accept-Ranges alone!
                        val advertisesNone = resp.header("Accept-Ranges")?.equals("none", ignoreCase = true) == true
                        return@use ProbeOutcome(
                            url = candidate.url,
                            mimeType = mime,
                            contentDisposition = cd,
                            sizeBytes = len,
                            sizeKind = if (len != null) SizeKind.EXACT else SizeKind.UNKNOWN,
                            estimateBasis = if (len != null) SizeEstimateBasis.EXACT_CONTENT_LENGTH else SizeEstimateBasis.UNKNOWN,
                            resumable = if (advertisesNone) false else null,
                            resumeStatus = if (advertisesNone) ResumeStatus.UNSUPPORTED else ResumeStatus.UNKNOWN,
                            eligibility = DownloadEligibility.READY,
                        )
                    }
                    // 405 Method Not Allowed / 501 Not Implemented -> fallback to Range 0-1
                    Pair(code, 0L)
                }
            }.getOrNull()

            if (headOutcome is ProbeOutcome) {
                if (headOutcome.isHtmlRejection) return headOutcome
                // Confirm real Range 206 support instead of trusting HEAD Accept-Ranges alone
                if (headOutcome.resumeStatus == ResumeStatus.UNSUPPORTED && headOutcome.sizeBytes != null) {
                    return headOutcome
                }
                return probeRangeTiny(
                    candidate,
                    fallbackMime = headOutcome.mimeType,
                    fallbackCd = headOutcome.contentDisposition,
                    fallbackSize = headOutcome.sizeBytes,
                )
            }
            if (headOutcome is Pair<*, *>) {
                val code = headOutcome.first as Int
                val signal = headOutcome.second as Long
                when {
                    code == 429 && attempt == 1 -> delay(signal * 1000L)
                    code == 429 -> return ProbeOutcome(candidate.url, eligibility = DownloadEligibility.ACCESS_RESTRICTED)
                    code == 403 || code == 401 -> return ProbeOutcome(candidate.url, eligibility = DownloadEligibility.ACCESS_RESTRICTED)
                    code == 404 || code == 410 -> return ProbeOutcome(candidate.url, eligibility = DownloadEligibility.EXPIRED)
                    else -> return probeRangeTiny(candidate)
                }
            } else {
                return probeRangeTiny(candidate)
            }
        }
        return ProbeOutcome(candidate.url)
    }

    private fun probeRangeTiny(
        candidate: MediaCandidate,
        fallbackMime: String? = null,
        fallbackCd: String? = null,
        fallbackSize: Long? = null,
    ): ProbeOutcome = runCatching {
        val req = Request.Builder()
            .url(candidate.url)
            .get()
            .header("Range", "bytes=0-1")
            .header("Accept-Encoding", "identity")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
            .build()
        client.newCall(req).execute().use { resp ->
            val code = resp.code
            if (code == 403 || code == 401) return@use ProbeOutcome(candidate.url, eligibility = DownloadEligibility.ACCESS_RESTRICTED)
            if (code == 404 || code == 410) return@use ProbeOutcome(candidate.url, eligibility = DownloadEligibility.EXPIRED)
            val mime = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase() ?: fallbackMime
            if (mime == "text/html") {
                return@use ProbeOutcome(candidate.url, mimeType = mime, isHtmlRejection = true, eligibility = DownloadEligibility.UNSUPPORTED)
            }
            val cd = resp.header("Content-Disposition") ?: fallbackCd
            val contentRange = resp.header("Content-Range")
            val encoding = resp.header("Content-Encoding").orEmpty().lowercase()
            val encodingOk = encoding.isEmpty() || encoding == "identity"
            val totalFromRange = if (code == 206) parseContentRangeTotal(contentRange) else null
            val valid206Prefix = code == 206 && encodingOk && contentRange?.trim()?.startsWith("bytes 0-1/", ignoreCase = true) == true
            val lenHeader = if (code == 200) resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L } else null
            // CRITICAL (META-01): on HTTP 206, NEVER use Content-Length (which is 2 bytes)! Only use total from Content-Range!
            val resolvedTotal = totalFromRange ?: lenHeader ?: fallbackSize
            val basis = when {
                totalFromRange != null -> SizeEstimateBasis.EXACT_CONTENT_RANGE
                lenHeader != null || fallbackSize != null -> SizeEstimateBasis.EXACT_CONTENT_LENGTH
                else -> SizeEstimateBasis.UNKNOWN
            }
            val resumeStatus = when {
                valid206Prefix -> ResumeStatus.VERIFIED_206
                code == 200 || code == 416 -> ResumeStatus.UNSUPPORTED
                else -> ResumeStatus.UNKNOWN
            }
            ProbeOutcome(
                url = candidate.url,
                mimeType = mime,
                contentDisposition = cd,
                sizeBytes = resolvedTotal,
                sizeKind = if (resolvedTotal != null) SizeKind.EXACT else SizeKind.UNKNOWN,
                estimateBasis = basis,
                resumable = when (resumeStatus) {
                    ResumeStatus.VERIFIED_206 -> true
                    ResumeStatus.UNSUPPORTED -> false
                    ResumeStatus.UNKNOWN -> null
                },
                resumeStatus = resumeStatus,
                eligibility = DownloadEligibility.READY,
            )
        }
    }.getOrElse {
        ProbeOutcome(
            candidate.url,
            mimeType = fallbackMime,
            contentDisposition = fallbackCd,
            sizeBytes = fallbackSize,
            sizeKind = if (fallbackSize != null) SizeKind.EXACT else SizeKind.UNKNOWN,
            estimateBasis = if (fallbackSize != null) SizeEstimateBasis.EXACT_CONTENT_LENGTH else SizeEstimateBasis.UNKNOWN,
        )
    }

    /** Bounded single child HLS media-playlist probe (max 512 KiB, never downloads .ts segments). */
    private fun fetchChildHlsMeta(childUrl: String): Triple<Long?, Int?, Boolean>? = runCatching {
        val req = Request.Builder()
            .url(childUrl)
            .get()
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val src = resp.body?.source() ?: return@use null
            if (src.request(524_289L)) return@use null
            val body = src.readUtf8().removePrefix("\uFEFF").trimStart()
            if (!body.startsWith("#EXTM3U") || !body.contains("#EXTINF:", ignoreCase = true)) return@use null
            val parsed = StreamManifestParser.parseHlsFull(resp.request.url.toString(), body)
            Triple(parsed.durationSec, parsed.segmentCount, parsed.isLive)
        }
    }.getOrNull()

    private fun probeManifest(candidate: MediaCandidate): ProbeOutcome = runCatching {
        val req = Request.Builder()
            .url(candidate.url)
            .get()
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
            .build()
        client.newCall(req).execute().use { resp ->
            if (resp.code == 403 || resp.code == 401) return@use ProbeOutcome(candidate.url, eligibility = DownloadEligibility.ACCESS_RESTRICTED)
            if (resp.code == 404 || resp.code == 410) return@use ProbeOutcome(candidate.url, eligibility = DownloadEligibility.EXPIRED)
            val mime = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
            if(!resp.isSuccessful) return@use ProbeOutcome(candidate.url,eligibility=DownloadEligibility.UNSUPPORTED,eligibilityReason="HTTP ${resp.code}")
            val src=requireNotNull(resp.body).source()
            if(src.request(1_048_577L)) return@use ProbeOutcome(candidate.url,eligibility=DownloadEligibility.UNSUPPORTED,eligibilityReason="Manifest exceeds 1 MiB")
            val body=src.readUtf8().removePrefix("\uFEFF").trimStart()
            if(!body.startsWith("#EXTM3U") && !body.contains("<MPD",true))
                return@use ProbeOutcome(candidate.url,eligibility=DownloadEligibility.UNSUPPORTED,eligibilityReason="Expected HLS or DASH")
            if(body.startsWith("#EXTM3U") && !body.contains("#EXT-X-"))
                return@use ProbeOutcome(candidate.url,eligibility=DownloadEligibility.UNSUPPORTED,eligibilityReason="Plain M3U list · use link import")
            val isMpd = candidate.containerExt == "mpd" || body.contains("<MPD", ignoreCase = true)
            val parsed = if (isMpd) StreamManifestParser.parseDashFull(resp.request.url.toString(), body) else StreamManifestParser.parseHlsFull(resp.request.url.toString(), body)
            if (parsed.isDrmProtected) {
                return@use ProbeOutcome(
                    url = candidate.url,
                    mimeType = mime,
                    variants = parsed.variants,
                    audioTracks = parsed.audioTracks,
                    subtitleTracks = parsed.subtitleTracks,
                    durationSec = parsed.durationSec ?: candidate.durationSec,
                    segmentCount = parsed.segmentCount,
                    streamType = if (isMpd) StreamType.DASH_VOD else StreamType.HLS_VOD,
                    eligibility = DownloadEligibility.DRM_PROTECTED,
                    eligibilityReason = "Manifest declares DRM protection (Widevine/PlayReady/FairPlay)",
                    resumeStatus = ResumeStatus.UNSUPPORTED,
                    resumable = false,
                )
            }
            var duration = parsed.durationSec ?: candidate.durationSec
            var segCount = parsed.segmentCount
            var isLive = parsed.isLive
            if (!isMpd && parsed.variants.isNotEmpty() && duration == null) {
                val firstChild = parsed.variants.first().url
                if (firstChild.startsWith("http") && firstChild != resp.request.url.toString()) {
                    fetchChildHlsMeta(firstChild)?.let { (childDur, childSegs, childLive) ->
                        duration = childDur ?: duration
                        segCount = childSegs ?: segCount
                        isLive = isLive || childLive
                    }
                }
            }
            val bestAudioBw = parsed.audioTracks.maxOfOrNull { it.bandwidthBps ?: 0L } ?: 0L
            val enrichedVariants = parsed.variants.map { v ->
                val rate = v.averageBandwidthBps ?: v.bandwidthBps
                val basis = when {
                    isLive || duration == null -> SizeEstimateBasis.UNKNOWN
                    v.averageBandwidthBps != null && v.averageBandwidthBps > 0L -> SizeEstimateBasis.AVERAGE_BITRATE
                    v.bandwidthBps != null && v.bandwidthBps > 0L -> SizeEstimateBasis.PEAK_BITRATE_APPROX
                    else -> SizeEstimateBasis.UNKNOWN
                }
                val size = if (isLive || duration == null) null else
                    StreamManifestParser.estimateVodSizeBytes(rate, duration, if (v.isSeparateAudio) bestAudioBw else 0L)
                v.copy(sizeBytes = size ?: v.sizeBytes, segmentCount = segCount ?: v.segmentCount, estimateBasis = basis)
            }
            val topVariant = enrichedVariants.maxByOrNull { (it.averageBandwidthBps ?: it.bandwidthBps ?: 0L) }
            val estSize = if (isLive) null else topVariant?.sizeBytes
            val topBasis = if (isLive || estSize == null) SizeEstimateBasis.UNKNOWN else (topVariant?.estimateBasis ?: SizeEstimateBasis.UNKNOWN)
            val streamType = when {
                isMpd && isLive -> StreamType.DASH_LIVE
                isMpd -> StreamType.DASH_VOD
                isLive -> StreamType.HLS_LIVE
                else -> StreamType.HLS_VOD
            }
            ProbeOutcome(
                url = candidate.url,
                mimeType = mime ?: if (isMpd) "application/dash+xml" else "application/vnd.apple.mpegurl",
                sizeBytes = estSize,
                sizeKind = if (estSize != null) SizeKind.ESTIMATED else SizeKind.UNKNOWN,
                estimateBasis = topBasis,
                segmentCount = segCount,
                resumable = !isLive,
                resumeStatus = if (isLive) ResumeStatus.UNSUPPORTED else ResumeStatus.UNKNOWN,
                variants = enrichedVariants,
                audioTracks = parsed.audioTracks,
                subtitleTracks = parsed.subtitleTracks,
                durationSec = duration,
                streamType = streamType,
                eligibility = if (isLive) DownloadEligibility.LIVE_STREAM else DownloadEligibility.READY,
                eligibilityReason = if (isLive) "Live broadcast stream" else null,
            )
        }
    }.getOrElse { ProbeOutcome(candidate.url,eligibility=DownloadEligibility.UNSUPPORTED,eligibilityReason="Manifest check failed · retry") }

    companion object {
        /** Parses total byte length from `Content-Range: bytes 0-1/123456` -> `123456L` (`*` -> `null`). */
        fun parseContentRangeTotal(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            val totalStr = header.substringAfter('/', "").trim()
            if (totalStr == "*" || totalStr.isBlank()) return null
            return totalStr.toLongOrNull()?.takeIf { it > 0L }
        }
    }
}
