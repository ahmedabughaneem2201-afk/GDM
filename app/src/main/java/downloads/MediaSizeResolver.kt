package com.abdallahaler.admglass.downloads

/**
 * Pure-JVM size resolution helper and TTL URL analysis cache (ADM-029-C30).
 *
 * Fixes "حجم غير محدد" across NewPipe, yt-dlp, and Cobalt by extracting real exact sizes
 * from ItagItem.contentLength / `&clen=` / Content-Length, falling back honestly to
 * `fileSizeApproximate` or `bitrate * duration / 8` (clearly marked approximate with `~`).
 */
data class ResolvedMediaSize(
    val bytes: Long,
    val isApproximate: Boolean,
)

internal object MediaSizeResolver {
    private val CLEN_REGEX = Regex("""[?&]clen=(\d+)""")

    /** Parses YouTube / CDN `clen=<bytes>` query parameter without any network round-trip. */
    fun extractClenFromUrl(url: String?): Long? {
        if (url.isNullOrBlank()) return null
        return CLEN_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L }
    }

    /**
     * Resolves a single stream's byte size using strict accuracy priority:
     * 1. Exact declared `exactBytes` (`ItagItem.contentLength` or yt-dlp `fileSize` > 0)
     * 2. Exact `clen=` parameter from the stream URL
     * 3. Approximate `approxBytes` (yt-dlp `fileSizeApproximate` > 0)
     * 4. Approximate `(bitrateBps / 8) * durationSec` (when both > 0)
     */
    fun resolveStreamSize(
        exactBytes: Long? = null,
        streamUrl: String? = null,
        approxBytes: Long? = null,
        bitrateBps: Long? = null,
        durationSec: Long? = null,
    ): ResolvedMediaSize? {
        if (exactBytes != null && exactBytes > 0L) {
            return ResolvedMediaSize(bytes = exactBytes, isApproximate = false)
        }
        extractClenFromUrl(streamUrl)?.let { clen ->
            return ResolvedMediaSize(bytes = clen, isApproximate = false)
        }
        if (approxBytes != null && approxBytes > 0L) {
            return ResolvedMediaSize(bytes = approxBytes, isApproximate = true)
        }
        if (bitrateBps != null && bitrateBps > 0L && durationSec != null && durationSec > 0L) {
            val est = (bitrateBps.toDouble() / 8.0) * durationSec.toDouble()
            val rounded = est.toLong()
            if (rounded > 0L) {
                return ResolvedMediaSize(bytes = rounded, isApproximate = true)
            }
        }
        return null
    }

    /** Combines a video-only stream size with the best audio track size for merged outputs. */
    fun combineMerged(video: ResolvedMediaSize?, audio: ResolvedMediaSize?): ResolvedMediaSize? {
        if (video == null) return null
        if (audio == null) return ResolvedMediaSize(bytes = video.bytes, isApproximate = true)
        val total = video.bytes + audio.bytes
        return if (total > 0L) {
            ResolvedMediaSize(bytes = total, isApproximate = video.isApproximate || audio.isApproximate)
        } else null
    }

    /** Formats exact sizes cleanly, prefixes approximate estimates with `~`, or shows honest unknown text. */
    fun formatSize(bytes: Long?, isApproximate: Boolean, ar: Boolean): String {
        val valid = bytes?.takeIf { it > 0L }
            ?: return if (ar) "حجم غير محدد" else "Size unknown"
        val formatted = Formatters.bytes(valid)
        return if (isApproximate) "~$formatted" else formatted
    }
}

/**
 * Lightweight thread-safe LRU TTL cache for successful URL analyses.
 * Avoids slow repeat extractions when a user re-opens or toggles the download sheet.
 * NEVER caches `UrlAnalysis.Error`.
 */
internal class UrlAnalysisCache(
    private val ttlMs: Long = 5 * 60_000L,
    private val maxEntries: Int = 32,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class Entry(val value: UrlAnalysis, val storedAtMs: Long)

    private val map = object : LinkedHashMap<String, Entry>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > maxEntries
    }

    @Synchronized
    fun get(url: String): UrlAnalysis? {
        val entry = map[url] ?: return null
        if (clock() - entry.storedAtMs > ttlMs) {
            map.remove(url)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(url: String, value: UrlAnalysis) {
        if (value is UrlAnalysis.Error) return
        map[url] = Entry(value, clock())
    }

    @Synchronized
    fun invalidate(url: String) {
        map.remove(url)
    }

    @Synchronized
    fun clear() {
        map.clear()
    }
}
