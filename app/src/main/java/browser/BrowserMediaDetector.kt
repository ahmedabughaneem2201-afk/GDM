package com.abdallahaler.admglass.browser

import com.abdallahaler.admglass.engine.FilenameSanitizer
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Honest browser engine abstraction — WebView vs Chrome Custom Tabs vs External Browser. */
enum class BrowserEngineKind(val displayName: String) {
    SYSTEM_WEBVIEW("Android System WebView (Chromium)"),
    CHROME_CUSTOM_TABS("Chrome Custom Tabs (Trusted Session)"),
    EXTERNAL_BROWSER("Chrome / Default Browser"),
}

enum class SearchEngine(val label: String, val template: String) {
    GOOGLE("Google", "https://www.google.com/search?q=%s"),
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    BING("Bing", "https://www.bing.com/search?q=%s"),
}

/** Primary category for Smart Media Explorer filtering (Videos, Audio, Subtitles, Images, Documents, Other). */
enum class MediaCategory(val labelAr: String, val labelEn: String) {
    VIDEO("فيديوهات", "Videos"),
    STREAM("بث HLS/DASH", "HLS/DASH"),
    AUDIO("صوت", "Audio"),
    SUBTITLE("الترجمة", "Subtitles"),
    IMAGE("صور", "Images"),
    GIF_ANIMATED("GIF / متحركة", "GIF / Animated"),
    DOCUMENT("مستندات", "Documents"),
    ARCHIVE("أرشيفات", "Archives"),
    OTHER("ملفات أخرى", "Other Files"),
}

/** High-level tabs matching Smart Media Filtering (Videos tab is default!). */
enum class ExplorerTabFilter(val labelAr: String, val labelEn: String) {
    VIDEOS("الفيديوهات", "Videos"),
    AUDIO("الصوت", "Audio"),
    SUBTITLES("الترجمة", "Subtitles"),
    IMAGES("الصور", "Images"),
    DOCUMENTS("المستندات", "Documents"),
    OTHER("ملفات أخرى", "Other Files"),
    ALL("الكل", "All"),
}

fun MediaCategory.matchesTab(tab: ExplorerTabFilter): Boolean = when (tab) {
    ExplorerTabFilter.VIDEOS -> this == MediaCategory.VIDEO || this == MediaCategory.STREAM
    ExplorerTabFilter.AUDIO -> this == MediaCategory.AUDIO
    ExplorerTabFilter.SUBTITLES -> this == MediaCategory.SUBTITLE
    ExplorerTabFilter.IMAGES -> this == MediaCategory.IMAGE || this == MediaCategory.GIF_ANIMATED
    ExplorerTabFilter.DOCUMENTS -> this == MediaCategory.DOCUMENT
    ExplorerTabFilter.OTHER -> this == MediaCategory.ARCHIVE || this == MediaCategory.OTHER
    ExplorerTabFilter.ALL -> true
}

enum class StreamType(val labelAr: String, val labelEn: String) {
    DIRECT_FILE("ملف مباشر", "Direct File"),
    HLS_VOD("بث HLS (VOD)", "HLS VOD"),
    HLS_LIVE("بث مباشر HLS", "HLS Live"),
    DASH_VOD("بث DASH (VOD)", "DASH VOD"),
    DASH_LIVE("بث مباشر DASH", "DASH Live"),
    MSE_BLOB_ONLY("تشغيل مؤقت (MSE/Blob)", "MSE / Blob Playback"),
    SITE_EXTRACTED("صفحة فيديو معرّفة", "Recognized Video"),
    PLAYLIST("قائمة تشغيل", "Playlist"),
}

/** Backwards-compatible alias kept for any legacy references. */
typealias CandidateKind = MediaCategory

enum class SizeKind(val labelAr: String, val labelEn: String) {
    EXACT("حجم دقيق", "Exact"),
    ESTIMATED("حجم تقديري", "Estimated"),
    UNKNOWN("حجم غير معروف", "Unknown"),
}

enum class SizeEstimateBasis(val labelAr: String, val labelEn: String) {
    EXACT_CONTENT_LENGTH("دقيق (Content-Length)", "Exact (Content-Length)"),
    EXACT_CONTENT_RANGE("دقيق (Content-Range)", "Exact (Content-Range)"),
    AVERAGE_BITRATE("تقديري (متوسط البت)", "Estimated (Avg Bitrate)"),
    PEAK_BITRATE_APPROX("تقريبي (ذروة البت)", "Approx (Peak Bitrate)"),
    UNKNOWN("غير معروف", "Unknown"),
}

enum class ResumeStatus(val labelAr: String, val labelEn: String) {
    VERIFIED_206("استئناف مؤكد (206)", "Resume Verified (206)"),
    UNSUPPORTED("الاستئناف غير مدعوم", "Resume Unsupported"),
    UNKNOWN("الاستئناف غير متحقق", "Resume Unknown"),
}

enum class TitleSource(val rank: Int, val labelAr: String, val labelEn: String) {
    USER_CUSTOM(100, "اسم المستخدم", "User Custom"),
    EXTRACTOR(90, "عنوان المستخرج", "Extractor"),
    CONTENT_DISPOSITION(80, "ترويسة الملف", "Content-Disposition"),
    ELEMENT_METADATA(70, "بيانات العنصر", "Element Metadata"),
    URL_FILENAME(50, "اسم الرابط", "URL Filename"),
    ESTIMATED_FALLBACK(10, "عنوان تقديري", "Estimated Title"),
}

enum class MetadataStatus {
    DISCOVERED,
    PROBING,
    ENRICHED,
    PROBE_FAILED,
}

enum class DownloadEligibility(val labelAr: String, val labelEn: String) {
    READY("جاهز للتنزيل", "Ready"),
    DRM_PROTECTED("محمي بـ DRM", "DRM Protected"),
    ACCESS_RESTRICTED("يتطلب صلاحية وصول", "Access Restricted"),
    EXPIRED("انتهت صلاحية الرابط", "Link Expired"),
    MSE_NO_DIRECT_SOURCE("بث Blob/MSE بدون رابط مباشر", "MSE/Blob (No Direct Link)"),
    LIVE_STREAM("بث مباشر", "Live Stream"),
    UNSUPPORTED("غير مدعوم", "Unsupported"),
}

enum class MediaSortOrder(val labelAr: String, val labelEn: String) {
    LARGEST_FIRST("الأكبر حجمًا أولًا", "Largest First"),
    SMALLEST_FIRST("الأصغر حجمًا أولًا", "Smallest First"),
    HIGHEST_RESOLUTION("الأعلى دقة", "Highest Resolution"),
    NAME_ASC("الاسم (أ–ي)", "Name (A–Z)"),
    NEWEST_DISCOVERED("الأحدث اكتشافًا", "Newest"),
}

data class AudioTrackMeta(
    val language: String?,
    val label: String,
    val codec: String? = null,
    val url: String? = null,
    val bandwidthBps: Long? = null,
    val group:String?=null,
)

data class SubtitleTrackMeta(
    val language: String?,
    val label: String,
    val format: String = "vtt",
    val url: String? = null,
)

data class StreamVariant(
    val id: String,
    val url: String,
    val label: String,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val fps: Double? = null,
    val bandwidthBps: Long? = null,
    val averageBandwidthBps: Long? = null,
    val segmentCount: Int? = null,
    val estimateBasis: SizeEstimateBasis = SizeEstimateBasis.UNKNOWN,
    val codecs: String? = null,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val container: String? = null,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
    val isAudioOnly: Boolean = false,
    val hasAudio: Boolean = true,
    val isSeparateAudio: Boolean = false,
    val audioGroup:String?=null,
    val formatSelector: String? = null,
)

/**
 * Full-fidelity Smart Media Explorer candidate:
 * - Separates raw technical filename from resolved display title & user-editable final filename.
 * - Tracks real video metadata: FPS, video/audio codecs, container, audio & subtitle tracks, stream type,
 *   separate-audio merge flag, exact/estimated/unknown size, and honest download eligibility + reason.
 * - Suppresses all HLS/DASH technical segments (`.ts`, `.m4s`) and groups variants under one entry.
 */
data class MediaCandidate(
    val id: String,
    val discoveryIndex: Int,
    val url: String,
    val originalFilename: String,
    val displayTitle: String,
    val rawTechnicalName: String,
    val titleSource: TitleSource,
    val isTitleEstimated: Boolean,
    val category: MediaCategory,
    val containerExt: String,
    val source: String,
    val mimeType: String? = null,
    val contentDisposition: String? = null,
    val sizeBytes: Long? = null,
    val sizeKind: SizeKind = if (sizeBytes != null && sizeBytes > 0L) SizeKind.EXACT else SizeKind.UNKNOWN,
    val estimateBasis: SizeEstimateBasis = SizeEstimateBasis.UNKNOWN,
    val segmentCount: Int? = null,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val fps: Double? = null,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val durationSec: Long? = null,
    val posterUrl: String? = null,
    val thumbnailUrl: String? = null,
    val resumable: Boolean? = null,
    val resumeStatus: ResumeStatus = ResumeStatus.UNKNOWN,
    val sourcePage: String = "",
    val metadataStatus: MetadataStatus = MetadataStatus.DISCOVERED,
    val eligibility: DownloadEligibility = DownloadEligibility.READY,
    val eligibilityReason: String? = null,
    val streamType: StreamType = StreamType.DIRECT_FILE,
    val variants: List<StreamVariant> = emptyList(),
    val audioTracks: List<AudioTrackMeta> = emptyList(),
    val subtitleTracks: List<SubtitleTrackMeta> = emptyList(),
    val platformName: String? = null,
    val isDecorativeIcon: Boolean = false,
    val isAnimatedContainerNote: String? = null,
    val userEditedName: String? = null,
) {
    val title: String get() = userEditedName?.takeIf { it.isNotBlank() } ?: displayTitle
    val ext: String get() = containerExt
    val kind: MediaCategory get() = category

    val isVideoLike: Boolean
        get() = (category == MediaCategory.VIDEO || category == MediaCategory.STREAM) && !isDecorativeIcon

    val resolutionLabel: String?
        get() = StreamManifestParser.honestResolutionLabel(widthPx, heightPx)
            ?: variants.maxByOrNull { (it.widthPx ?: 0).toLong() * (it.heightPx ?: 0).toLong() }
                ?.let { StreamManifestParser.honestResolutionLabel(it.widthPx, it.heightPx) }

    fun suggestedDownloadFilename(): String {
        val preferred = userEditedName?.takeIf { it.isNotBlank() } ?: displayTitle
        val finalExt = when (category) {
            MediaCategory.STREAM -> "mp4"
            else -> containerExt.ifBlank { "bin" }
        }
        return FilenameSanitizer.sanitize(preferred, finalExt)
    }

    fun toDownloadRequest(
        selectedVariant: StreamVariant? = null,
        customName: String? = null,
        audioLanguage:String?=null,
        subtitleLanguage:String?=null,
    ): BrowserDownloadRequest {
        val manifest=category==MediaCategory.STREAM && streamType!=StreamType.SITE_EXTRACTED
        val targetUrl = if(manifest) url else selectedVariant?.url ?: url
        val extOut = when {
            selectedVariant?.container != null -> selectedVariant.container
            selectedVariant?.isAudioOnly == true -> "m4a"
            category == MediaCategory.STREAM || streamType == StreamType.SITE_EXTRACTED -> "mp4"
            else -> containerExt.ifBlank { "bin" }
        }
        val finalBase = customName?.trim()?.ifBlank { null } ?: userEditedName?.trim()?.ifBlank { null } ?: displayTitle
        val finalName = FilenameSanitizer.sanitize(finalBase, extOut)
        val needsMergeOrExtractor = category == MediaCategory.STREAM ||
            streamType == StreamType.SITE_EXTRACTED ||
            selectedVariant?.isSeparateAudio == true ||
            !selectedVariant?.formatSelector.isNullOrBlank()
        val selector=selectedVariant?.formatSelector ?: when {
            manifest && selectedVariant!=null -> selectedVariant.strictSelector(audioLanguage)
                ?: "bestvideo+bestaudio/best"
            needsMergeOrExtractor -> "bestvideo+bestaudio/best"
            else -> null
        }
        val estimate=selectedVariant?.sizeBytes ?: selectedVariant?.let {
            StreamManifestParser.estimateVodSizeBytes(it.averageBandwidthBps ?: it.bandwidthBps, durationSec, 0)
        }
        return BrowserDownloadRequest(
            candidateId = id,
            sourcePageUrl = sourcePage.ifBlank { null },
            mediaUrl = targetUrl,
            originalTitle = displayTitle,
            suggestedFilename = finalName,
            selectedContainer = extOut,
            selectedFormatId = selectedVariant?.id,
            formatLabel = selectedVariant?.label ?: listOfNotNull(resolutionLabel, videoCodec, extOut.uppercase()).joinToString(" • ").ifBlank { extOut.uppercase() },
            formatSelector = selector?.plus(subtitleLanguage.trackLanguage()?.let { "|subs=$it:srt" }.orEmpty()),
            mimeType = selectedVariant?.mimeType ?: mimeType,
            sizeBytes = if(selectedVariant==null) sizeBytes else estimate,
            sizeKind = if(selectedVariant==null) sizeKind else if(estimate!=null) SizeKind.ESTIMATED else SizeKind.UNKNOWN,
            resumable = resumable,
            thumbnailUrl = thumbnailUrl ?: posterUrl,
            category = category,
            durationSec = durationSec,
            engineHint = if (needsMergeOrExtractor) "yt-dlp + FFmpeg" else "Browser Explorer",
        )
    }
}

/** Structured download request handed from Browser Media Explorer to DownloadCoordinator (never raw URL-only). */
data class BrowserDownloadRequest(
    val candidateId: String,
    val sourcePageUrl: String?,
    val mediaUrl: String,
    val originalTitle: String,
    val suggestedFilename: String,
    val selectedContainer: String,
    val selectedFormatId: String? = null,
    val formatLabel: String? = null,
    val formatSelector: String? = null,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
    val sizeKind: SizeKind = SizeKind.UNKNOWN,
    val resumable: Boolean? = null,
    val thumbnailUrl: String? = null,
    val category: MediaCategory = MediaCategory.OTHER,
    val durationSec: Long? = null,
    val engineHint: String? = null,
    val folder:String?=null,
)

/** Structured item returned by the upgraded read-only DOM / Live Media Observer JS. */
data class DomMediaHint(
    val url: String,
    val elementKind: String,
    val title: String? = null,
    val alt: String? = null,
    val downloadAttr: String? = null,
    val poster: String? = null,
    val durationSec: Long? = null,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val pageTitle: String? = null,
    val ogTitle: String? = null,
    val jsonLdTitle: String? = null,
    val isPrimaryMedia: Boolean = false,
    val srclang: String? = null,
    val isBlobMse: Boolean = false,
)

data class ResolvedTitle(
    val displayTitle: String,
    val rawTechnicalName: String,
    val source: TitleSource,
    val isEstimated: Boolean,
)

/**
 * Multi-source title resolver:
 * Rejects technical junk names (`index-v1-a1`, `master.m3u8`, `video_with_sound`) when better
 * metadata exists, also checks `?filename=` query param, preserves Arabic/Unicode/Emoji,
 * and never stamps `document.title` onto every image.
 */
object TitleResolver {
    private val genericNames = setOf(
        "index", "index-v1-a1", "master", "manifest", "playlist", "chunklist", "stream",
        "video", "audio", "media", "download", "file", "blob", "init", "segment", "chunk",
        "video_with_sound", "videoplayback", "play", "watch", "get", "default", "hqdefault",
    )
    private val pureHashPattern = Regex("^[a-f0-9_-]{20,}$", RegexOption.IGNORE_CASE)
    private val segmentNumberPattern = Regex("^(?:seg|segment|chunk|frag|part|index[-_]?v\\d+[-_]?a\\d+)[-_]?\\d*$", RegexOption.IGNORE_CASE)

    fun isGenericTechnicalName(name: String): Boolean {
        val stem = name.substringBeforeLast('.').trim().lowercase(Locale.US)
        if (stem.isBlank() || stem.length <= 2) return true
        if (stem in genericNames) return true
        if (segmentNumberPattern.matches(stem)) return true
        if (pureHashPattern.matches(stem)) return true
        return false
    }

    fun extractFilenameFromDisposition(cd: String?): String? =
        com.abdallahaler.admglass.engine.batch.FilenameResolver.extractFromContentDisposition(cd)

    fun resolve(
        url: String,
        category: MediaCategory,
        contentDisposition: String? = null,
        domHint: DomMediaHint? = null,
        extractorTitle: String? = null,
        userCustomTitle: String? = null,
        sequenceNumber: Int = 1,
    ): ResolvedTitle {
        val uri = runCatching { URI(url) }.getOrNull()
        val host = uri?.host.orEmpty().removePrefix("www.")
        val rawSeg = uri?.path.orEmpty().substringAfterLast('/').ifBlank { host.ifBlank { "media" } }
        val decodedUrlName = runCatching { URLDecoder.decode(rawSeg, "UTF-8") }.getOrDefault(rawSeg).trim()
        val rawTech = decodedUrlName.ifBlank { host.ifBlank { "media" } }

        userCustomTitle?.trim()?.takeIf { it.isNotBlank() }?.let {
            return ResolvedTitle(it, rawTech, TitleSource.USER_CUSTOM, isEstimated = false)
        }
        extractorTitle?.trim()?.takeIf { it.isNotBlank() && !isGenericTechnicalName(it) }?.let {
            return ResolvedTitle(it, rawTech, TitleSource.EXTRACTOR, isEstimated = false)
        }
        com.abdallahaler.admglass.engine.batch.FilenameResolver.extractFromQueryParams(url)?.let { qName ->
            if (!isGenericTechnicalName(qName)) {
                return ResolvedTitle(qName, rawTech, TitleSource.URL_FILENAME, isEstimated = false)
            }
        }
        extractFilenameFromDisposition(contentDisposition)?.let { cdName ->
            if (!isGenericTechnicalName(cdName)) {
                return ResolvedTitle(cdName, rawTech, TitleSource.CONTENT_DISPOSITION, isEstimated = false)
            }
        }
        domHint?.downloadAttr?.trim()?.takeIf { it.isNotBlank() && !isGenericTechnicalName(it) }?.let {
            return ResolvedTitle(it, rawTech, TitleSource.ELEMENT_METADATA, isEstimated = false)
        }
        domHint?.title?.trim()?.takeIf { it.isNotBlank() && !isGenericTechnicalName(it) }?.let {
            return ResolvedTitle(it, rawTech, TitleSource.ELEMENT_METADATA, isEstimated = false)
        }
        if (category == MediaCategory.IMAGE || category == MediaCategory.GIF_ANIMATED) {
            domHint?.alt?.trim()?.takeIf { it.length in 2..120 && !isGenericTechnicalName(it) }?.let {
                return ResolvedTitle(it, rawTech, TitleSource.ELEMENT_METADATA, isEstimated = false)
            }
        } else if (domHint?.isPrimaryMedia == true || category == MediaCategory.VIDEO || category == MediaCategory.STREAM) {
            val pageMeta = domHint?.jsonLdTitle?.trim()?.ifBlank { null }
                ?: domHint?.ogTitle?.trim()?.ifBlank { null }
                ?: domHint?.pageTitle?.trim()?.ifBlank { null }
            if (!pageMeta.isNullOrBlank() && !isGenericTechnicalName(pageMeta)) {
                return ResolvedTitle(pageMeta, rawTech, TitleSource.ELEMENT_METADATA, isEstimated = false)
            }
        }
        if (!isGenericTechnicalName(decodedUrlName)) {
            return ResolvedTitle(decodedUrlName, rawTech, TitleSource.URL_FILENAME, isEstimated = false)
        }
        val kindAr = when (category) {
            MediaCategory.VIDEO -> "فيديو"
            MediaCategory.STREAM -> "بث"
            MediaCategory.AUDIO -> "صوت"
            MediaCategory.SUBTITLE -> "ترجمة"
            MediaCategory.IMAGE -> "صورة"
            MediaCategory.GIF_ANIMATED -> "صورة متحركة"
            MediaCategory.DOCUMENT -> "مستند"
            MediaCategory.ARCHIVE -> "أرشيف"
            MediaCategory.OTHER -> "ملف"
        }
        val site = host.ifBlank { "web" }
        val num = "%02d".format(Locale.US, sequenceNumber.coerceAtLeast(1))
        return ResolvedTitle("$kindAr من $site — $num", rawTech, TitleSource.ESTIMATED_FALLBACK, isEstimated = true)
    }
}

/** Deterministic comparator & selection summary for Smart Media Explorer. */
object MediaExplorerSorter {
    fun sort(items: List<MediaCandidate>, order: MediaSortOrder): List<MediaCandidate> = when (order) {
        MediaSortOrder.LARGEST_FIRST -> items.sortedWith(
            compareBy<MediaCandidate> { it.sizeBytes == null || it.sizeBytes <= 0L }
                .thenByDescending { it.sizeBytes?.takeIf { s -> s > 0L } ?: Long.MIN_VALUE }
                .thenByDescending { it.heightPx ?: 0 }
                .thenBy { it.discoveryIndex }
                .thenBy { it.id }
        )
        MediaSortOrder.SMALLEST_FIRST -> items.sortedWith(
            compareBy<MediaCandidate> { it.sizeBytes == null || it.sizeBytes <= 0L }
                .thenBy { it.sizeBytes?.takeIf { s -> s > 0L } ?: Long.MAX_VALUE }
                .thenBy { it.discoveryIndex }
                .thenBy { it.id }
        )
        MediaSortOrder.HIGHEST_RESOLUTION -> items.sortedWith(
            compareBy<MediaCandidate> { (it.heightPx ?: it.variants.maxOfOrNull { v -> v.heightPx ?: 0 } ?: 0) <= 0 }
                .thenByDescending {
                    val h = it.heightPx ?: it.variants.maxOfOrNull { v -> v.heightPx ?: 0 } ?: 0
                    val w = it.widthPx ?: 1
                    h.toLong() * w.toLong()
                }
                .thenByDescending { it.sizeBytes ?: Long.MIN_VALUE }
                .thenBy { it.discoveryIndex }
        )
        MediaSortOrder.NAME_ASC -> items.sortedWith(
            compareBy<MediaCandidate> { it.title.lowercase(Locale.ROOT) }
                .thenBy { it.discoveryIndex }
        )
        MediaSortOrder.NEWEST_DISCOVERED -> items.sortedByDescending { it.discoveryIndex }
    }

    data class SelectionSummary(
        val count: Int,
        val knownTotalBytes: Long,
        val unknownCount: Int,
        val hasEstimated: Boolean,
    )

    fun summarizeSelection(selected: Collection<MediaCandidate>): SelectionSummary {
        var sum = 0L
        var unknown = 0
        var est = false
        for (c in selected) {
            val b = c.sizeBytes
            if (b != null && b > 0L) {
                sum += b
                if (c.sizeKind == SizeKind.ESTIMATED) est = true
            } else {
                unknown++
            }
        }
        return SelectionSummary(selected.size, sum, unknown, est)
    }
}

data class ParsedManifestInfo(
    val variants: List<StreamVariant>,
    val audioTracks: List<AudioTrackMeta> = emptyList(),
    val subtitleTracks: List<SubtitleTrackMeta> = emptyList(),
    val durationSec: Long? = null,
    val segmentCount: Int? = null,
    val isLive: Boolean = false,
    val isDrmProtected: Boolean = false,
)

/**
 * Full HLS (.m3u8) & MPEG-DASH (.mpd) Manifest Parser (Prompt #2 Sections 2, 5, 6):
 * - Extracts real resolutions (honest W×H for non-standard aspect ratios!), FPS, video/audio codecs,
 *   separate audio tracks, subtitle tracks with languages, VOD duration, segment counts, live vs VOD, and DRM detection.
 * - Never classifies `.ts` / `.m4s` / `.cmfv` / `.cmfa` stream segments as standalone videos.
 */
object StreamManifestParser {
    private val hlsStreamInf = Regex("#EXT-X-STREAM-INF:([^\\r\\n]+)")
    private val hlsMediaTag = Regex("#EXT-X-MEDIA:([^\\r\\n]+)")
    private val hlsExtInf = Regex("#EXTINF:([0-9.]+)")
    private val dashAdaptationSet = Regex("<AdaptationSet\\b([^>]*)>([\\s\\S]*?)</AdaptationSet>", RegexOption.IGNORE_CASE)
    private val dashRep = Regex("<Representation\\b([^>]+)>", RegexOption.IGNORE_CASE)
    private val standardHeights = setOf(2160, 1440, 1080, 720, 540, 480, 360, 240, 144)

    /**
     * Honest resolution label: only labels standard 16:9-ish heights as `720p (1280×720)`.
     * Non-standard widescreen/anamorphic dimensions such as `1280×536` stay `1280×536`.
     */
    fun honestResolutionLabel(widthPx: Int?, heightPx: Int?): String? {
        val h = heightPx?.takeIf { it > 0 }
        val w = widthPx?.takeIf { it > 0 }
        return when {
            w != null && h != null -> {
                val aspect = w.toDouble() / h.toDouble()
                if (h in standardHeights && aspect in 1.45..1.90) "${h}p (${w}×${h})"
                else "${w}×${h}"
            }
            h != null -> "${h}p"
            else -> null
        }
    }

    fun parseHlsFull(manifestUrl: String, body: String): ParsedManifestInfo {
        val baseUri = runCatching { URI(manifestUrl) }.getOrNull()
        val isDrm = body.contains("EXT-X-KEY:METHOD=SAMPLE-AES", ignoreCase = true) ||
            body.contains("urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed", ignoreCase = true) ||
            body.contains("com.apple.streamingkeydelivery", ignoreCase = true)

        val audioTracks = mutableListOf<AudioTrackMeta>()
        val subtitleTracks = mutableListOf<SubtitleTrackMeta>()
        val audioGroupIds = HashSet<String>()

        hlsMediaTag.findAll(body).forEach { m ->
            val attrs = m.groupValues[1]
            val type = extractAttr(attrs, "TYPE")?.uppercase(Locale.US)
            val groupId = extractAttr(attrs, "GROUP-ID")
            val lang = extractAttr(attrs, "LANGUAGE")
            val name = extractAttr(attrs, "NAME") ?: lang ?: type.orEmpty()
            val relUri = extractAttr(attrs, "URI")
            val resolvedUri = relUri?.let { runCatching { baseUri?.resolve(it)?.toString() }.getOrNull() ?: it }
            when (type) {
                "AUDIO" -> {
                    if (groupId != null && resolvedUri!=null) audioGroupIds += groupId
                    audioTracks += AudioTrackMeta(language = lang, label = name, url = resolvedUri,group=groupId)
                }
                "SUBTITLES", "CLOSED-CAPTIONS" -> {
                    subtitleTracks += SubtitleTrackMeta(language = lang, label = name, format = "vtt", url = resolvedUri)
                }
            }
        }

        val duration = parseHlsDurationSeconds(body)
        val extInfCount = hlsExtInf.findAll(body).count().takeIf { it > 0 }
        val lines = body.lines().map { it.trim() }
        val variants = mutableListOf<StreamVariant>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val m = hlsStreamInf.find(line)
            if (m != null) {
                val attrs = m.groupValues[1]
                val nextUrlLine = lines.getOrNull(i+1)?.takeUnless{it.startsWith("#") || it.isBlank()}
                if (nextUrlLine != null) {
                    val resolved = runCatching { baseUri?.resolve(nextUrlLine)?.toString() }.getOrNull() ?: nextUrlLine
                    val bw = extractAttr(attrs, "BANDWIDTH")?.toLongOrNull()
                    val avgBw = extractAttr(attrs, "AVERAGE-BANDWIDTH")?.toLongOrNull()
                    val res = Regex("RESOLUTION=(\\d+)x(\\d+)").find(attrs)
                    val w = res?.groupValues?.get(1)?.toIntOrNull()
                    val h = res?.groupValues?.get(2)?.toIntOrNull()
                    val fps = Regex("FRAME-RATE=([0-9.]+)").find(attrs)?.groupValues?.get(1)?.toDoubleOrNull()
                    val codecs = extractAttr(attrs, "CODECS")
                    val audioGroup = extractAttr(attrs, "AUDIO")
                    val (vCodec, aCodec) = parseCodecPair(codecs)
                    val separateAudio = audioGroup != null && audioGroup in audioGroupIds
                    val hasAudio = separateAudio || aCodec != null || (codecs == null)
                    val basis = when {
                        duration == null -> SizeEstimateBasis.UNKNOWN
                        avgBw != null && avgBw > 0L -> SizeEstimateBasis.AVERAGE_BITRATE
                        bw != null && bw > 0L -> SizeEstimateBasis.PEAK_BITRATE_APPROX
                        else -> SizeEstimateBasis.UNKNOWN
                    }
                    val estSize = estimateVodSizeBytes(avgBw ?: bw, duration, 0L)
                    val resLabel = honestResolutionLabel(w, h)
                    val displayRate = (avgBw ?: bw)?.let { "${it / 1000} kbps" }
                    val lbl = buildString {
                        if (resLabel != null) append(resLabel)
                        else if (displayRate != null) append(displayRate)
                        else append("HLS Variant ${variants.size + 1}")
                        if (fps != null && fps > 31.0) append(" ${fps.toInt()}fps")
                        if (vCodec != null) append(" • $vCodec")
                        if (displayRate != null && resLabel != null) append(" • $displayRate")
                    }
                    variants += StreamVariant(
                        id = "hls_${h ?: 0}_${bw ?: 0}_${variants.size}",
                        audioGroup=audioGroup,
                        url = resolved,
                        label = lbl,
                        widthPx = w,
                        heightPx = h,
                        fps = fps,
                        bandwidthBps = bw,
                        averageBandwidthBps = avgBw,
                        segmentCount = extInfCount,
                        estimateBasis = basis,
                        codecs = codecs,
                        videoCodec = vCodec,
                        audioCodec = aCodec ?: if (separateAudio) "AAC (separate)" else null,
                        container = "mp4",
                        mimeType = "application/vnd.apple.mpegurl",
                        sizeBytes = estSize,
                        hasAudio = hasAudio,
                        isSeparateAudio = separateAudio,
                    )
                }
            }
            i++
        }
        val isMediaPlaylist = body.contains("#EXTINF:", ignoreCase = true)
        val isLive = (isMediaPlaylist && !body.contains("#EXT-X-ENDLIST", ignoreCase = true)) ||
            (body.contains("#EXT-X-PLAYLIST-TYPE:EVENT", ignoreCase = true) && !body.contains("#EXT-X-ENDLIST",true))

        return ParsedManifestInfo(
            variants = variants.sortedByDescending { it.heightPx ?: 0 },
            audioTracks = audioTracks,
            subtitleTracks = subtitleTracks,
            durationSec = duration,
            segmentCount = extInfCount,
            isLive = isLive,
            isDrmProtected = isDrm,
        )
    }

    fun parseHlsMaster(manifestUrl: String, body: String): List<StreamVariant> =
        parseHlsFull(manifestUrl, body).variants

    fun parseHlsDurationSeconds(body: String): Long? {
        val matches = hlsExtInf.findAll(body).toList()
        if (matches.isEmpty()) return null
        val total = matches.sumOf { it.groupValues[1].toDoubleOrNull() ?: 0.0 }
        return total.toLong().takeIf { it > 0L }
    }

    fun parseDashFull(manifestUrl: String, body: String): ParsedManifestInfo {
        val isDrm = body.contains("urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed", ignoreCase = true) ||
            body.contains("urn:uuid:9a04f079-9840-4286-ab92-e65be0885f95", ignoreCase = true) ||
            body.contains("<ContentProtection", ignoreCase = true)
        val isLive = Regex("""<MPD\b[^>]*type="dynamic"""", RegexOption.IGNORE_CASE).containsMatchIn(body)
        val durationSec = Regex("""mediaPresentationDuration="([^"]+)"""", RegexOption.IGNORE_CASE)
            .find(body)?.groupValues?.get(1)?.let(::parseIso8601Duration)

        val variants = mutableListOf<StreamVariant>()
        val audioTracks = mutableListOf<AudioTrackMeta>()
        val subtitleTracks = mutableListOf<SubtitleTrackMeta>()

        val adaptationMatches = dashAdaptationSet.findAll(body).toList()
        if (adaptationMatches.isNotEmpty()) {
            var hasSeparateAudioSet = false
            // First pass: detect audio & subtitle AdaptationSets
            for (am in adaptationMatches) {
                val aAttrs = am.groupValues[1]
                val aBody = am.groupValues[2]
                val cType = Regex("""contentType="([^"]+)"""", RegexOption.IGNORE_CASE).find(aAttrs)?.groupValues?.get(1)?.lowercase(Locale.US)
                val aMime = Regex("""mimeType="([^"]+)"""", RegexOption.IGNORE_CASE).find(aAttrs)?.groupValues?.get(1)?.lowercase(Locale.US)
                val lang = Regex("""lang="([^"]+)"""", RegexOption.IGNORE_CASE).find(aAttrs)?.groupValues?.get(1)
                when {
                    cType == "audio" || aMime?.startsWith("audio/") == true -> {
                        hasSeparateAudioSet = true
                        dashRep.findAll(aBody).forEach { rm ->
                            val rAttrs = rm.groupValues[1]
                            val bw = Regex("""bandwidth="(\d+)"""").find(rAttrs)?.groupValues?.get(1)?.toLongOrNull()
                            val codecs = Regex("""codecs="([^"]+)"""").find(rAttrs)?.groupValues?.get(1)
                            val (_, aCodec) = parseCodecPair(codecs)
                            audioTracks += AudioTrackMeta(
                                language = lang,
                                label = listOfNotNull(lang?.uppercase(Locale.US), aCodec, bw?.let { "${it / 1000} kbps" }).joinToString(" • ").ifBlank { "Audio" },
                                codec = aCodec,
                                bandwidthBps = bw,
                            )
                        }
                    }
                    cType == "text" || aMime?.contains("vtt") == true || aMime?.contains("ttml") == true -> {
                        val fmt = if (aMime?.contains("ttml") == true) "ttml" else "vtt"
                        subtitleTracks += SubtitleTrackMeta(
                            language = lang,
                            label = lang?.uppercase(Locale.US) ?: "Subtitles",
                            format = fmt,
                        )
                    }
                }
            }
            val bestAudioBps = audioTracks.maxOfOrNull { it.bandwidthBps ?: 0L } ?: 0L
            // Second pass: collect video & audio representations with accurate hasAudio / isSeparateAudio flags
            for (am in adaptationMatches) {
                val aAttrs = am.groupValues[1]
                val aBody = am.groupValues[2]
                val cType = Regex("""contentType="([^"]+)"""", RegexOption.IGNORE_CASE).find(aAttrs)?.groupValues?.get(1)?.lowercase(Locale.US)
                val setMime = Regex("""mimeType="([^"]+)"""", RegexOption.IGNORE_CASE).find(aAttrs)?.groupValues?.get(1)
                if (cType == "text" || setMime?.startsWith("text/", ignoreCase = true) == true ||
                    setMime?.contains("vtt", ignoreCase = true) == true ||
                    setMime?.contains("ttml", ignoreCase = true) == true
                ) continue
                dashRep.findAll(aBody).forEachIndexed { idx, rm ->
                    val attrs = rm.groupValues[1]
                    val bw = Regex("""bandwidth="(\d+)"""").find(attrs)?.groupValues?.get(1)?.toLongOrNull()
                    val w = Regex("""width="(\d+)"""").find(attrs)?.groupValues?.get(1)?.toIntOrNull()
                    val h = Regex("""height="(\d+)"""").find(attrs)?.groupValues?.get(1)?.toIntOrNull()
                    val fps = Regex("""frameRate="([0-9./]+)"""").find(attrs)?.groupValues?.get(1)?.let(::parseFrameRate)
                    val mime = Regex("""mimeType="([^"]+)"""").find(attrs)?.groupValues?.get(1) ?: setMime
                    val codecs = Regex("""codecs="([^"]+)"""").find(attrs)?.groupValues?.get(1)
                    val (vCodec, aCodec) = parseCodecPair(codecs)
                    val audioOnly = cType == "audio" || mime?.startsWith("audio/") == true || (h == null && aCodec != null && vCodec == null)
                    val isVideoTrack = !audioOnly
                    val separateAudio = isVideoTrack && hasSeparateAudioSet && aCodec == null
                    val estSize = estimateVodSizeBytes(bw, durationSec, if (separateAudio) bestAudioBps else 0L)
                    val resLabel = honestResolutionLabel(w, h)
                    val label = when {
                        resLabel != null -> buildString {
                            append(resLabel)
                            if (fps != null && fps > 31.0) append(" ${fps.toInt()}fps")
                            if (vCodec != null) append(" • $vCodec")
                            if (bw != null) append(" • ${bw / 1000} kbps")
                        }
                        audioOnly -> "Audio${aCodec?.let { " • $it" }.orEmpty()}${bw?.let { " • ${it / 1000} kbps" }.orEmpty()}"
                        bw != null -> "DASH ${bw / 1000} kbps"
                        else -> "DASH Stream ${idx + 1}"
                    }
                    variants += StreamVariant(
                        id = "dash_${if (audioOnly) "a" else "v"}_${h ?: 0}_${bw ?: idx}",
                        url = manifestUrl,
                        label = label,
                        widthPx = w,
                        heightPx = h,
                        fps = fps,
                        bandwidthBps = bw,
                        estimateBasis = if (estSize != null) SizeEstimateBasis.PEAK_BITRATE_APPROX else SizeEstimateBasis.UNKNOWN,
                        codecs = codecs,
                        videoCodec = vCodec,
                        audioCodec = aCodec,
                        container = if (audioOnly) "m4a" else "mp4",
                        mimeType = mime ?: "application/dash+xml",
                        sizeBytes = estSize,
                        isAudioOnly = audioOnly,
                        hasAudio = audioOnly || aCodec != null,
                        isSeparateAudio = separateAudio,
                    )
                }
            }
        } else {
            // Flat fallback when MPD has Representation outside standard AdaptationSet wrapper
            dashRep.findAll(body).forEachIndexed { idx, m ->
                val attrs = m.groupValues[1]
                val bw = Regex("""bandwidth="(\d+)"""").find(attrs)?.groupValues?.get(1)?.toLongOrNull()
                val w = Regex("""width="(\d+)"""").find(attrs)?.groupValues?.get(1)?.toIntOrNull()
                val h = Regex("""height="(\d+)"""").find(attrs)?.groupValues?.get(1)?.toIntOrNull()
                val mime = Regex("""mimeType="([^"]+)"""").find(attrs)?.groupValues?.get(1)
                val codecs = Regex("""codecs="([^"]+)"""").find(attrs)?.groupValues?.get(1)
                val (vCodec, aCodec) = parseCodecPair(codecs)
                val audioOnly = mime?.startsWith("audio/") == true || (h == null && codecs?.startsWith("mp4a") == true)
                val label = when {
                    h != null -> "${h}p${bw?.let { " • ${it / 1000} kbps" }.orEmpty()}"
                    audioOnly -> "Audio${bw?.let { " • ${it / 1000} kbps" }.orEmpty()}"
                    bw != null -> "DASH ${bw / 1000} kbps"
                    else -> "DASH Stream ${idx + 1}"
                }
                variants += StreamVariant(
                    id = "dash_${h ?: 0}_${bw ?: idx}",
                    url = manifestUrl,
                    label = label,
                    widthPx = w,
                    heightPx = h,
                    bandwidthBps = bw,
                    codecs = codecs,
                    videoCodec = vCodec,
                    audioCodec = aCodec,
                    container = if (audioOnly) "m4a" else "mp4",
                    mimeType = mime ?: "application/dash+xml",
                    isAudioOnly = audioOnly,
                    hasAudio = audioOnly || aCodec != null,
                    isSeparateAudio = !audioOnly && aCodec == null,
                )
            }
        }

        return ParsedManifestInfo(
            variants = variants.distinctBy { it.id }.sortedByDescending { it.heightPx ?: 0 },
            audioTracks = audioTracks.distinctBy { "${it.language}_${it.bandwidthBps}" },
            subtitleTracks = subtitleTracks.distinctBy { "${it.language}_${it.format}" },
            durationSec = durationSec,
            isLive = isLive,
            isDrmProtected = isDrm,
        )
    }

    fun parseDashMpd(manifestUrl: String, body: String): List<StreamVariant> =
        parseDashFull(manifestUrl, body).variants

    /** Estimates VOD byte size from bitrate * duration / 8 (explicitly marked SizeKind.ESTIMATED). */
    fun estimateVodSizeBytes(bandwidthBps: Long?, durationSec: Long?, separateAudioBps: Long = 0L): Long? {
        if (bandwidthBps == null || bandwidthBps <= 0L || durationSec == null || durationSec <= 0L) return null
        return ((bandwidthBps + separateAudioBps.coerceAtLeast(0L)) * durationSec) / 8L
    }

    /**
     * Detects HLS/DASH stream chunk/segment URLs so small TS/M4S chunks are NEVER shown as
     * independent standalone videos (even before a parent manifest is captured!).
     */
    fun isStreamSegmentUrl(url: String): Boolean {
        val low = url.lowercase(Locale.US)
        val noFrag = low.substringBefore('#')
        val path = noFrag.substringBefore('?').substringAfter("://").substringAfter('/', "")
        val query = noFrag.substringAfter('?', "")
        val leaf = path.substringAfterLast('/')
        if (leaf.endsWith(".m4s") || leaf.endsWith(".cmfv") || leaf.endsWith(".cmfa") || leaf.endsWith(".cmft")) return true
        if (leaf.endsWith(".ts")) return true
        if (leaf == "init.mp4" || leaf.startsWith("init-") || leaf.startsWith("init_")) return true
        if (leaf.startsWith("seg-") || leaf.startsWith("seg_") || leaf.startsWith("chunk-") || leaf.startsWith("chunk_") || leaf.startsWith("frag-")) return true
        if (leaf.startsWith("index-v") && leaf.contains("-a")) return true
        if (query.contains("sq=") && query.contains("range=")) return true
        return false
    }

    private fun extractAttr(attrs: String, key: String): String? {
        val quoted = Regex("""(?:^|,)\s*$key="([^"]+)"""").find(attrs)?.groupValues?.get(1)
        if (!quoted.isNullOrBlank()) return quoted
        return Regex("""(?:^|,)\s*$key=([^,\s]+)""").find(attrs)?.groupValues?.get(1)
    }

    private fun parseCodecPair(codecs: String?): Pair<String?, String?> {
        if (codecs.isNullOrBlank()) return null to null
        var v: String? = null
        var a: String? = null
        for (tok in codecs.split(',').map { it.trim().lowercase(Locale.US) }) {
            when {
                tok.startsWith("av01") -> v = "AV1"
                tok.startsWith("hvc1") || tok.startsWith("hev1") -> v = "H.265/HEVC"
                tok.startsWith("avc1") || tok.startsWith("avc3") -> v = "H.264/AVC"
                tok.startsWith("vp09") || tok.startsWith("vp9") -> v = "VP9"
                tok.startsWith("mp4a") -> a = "AAC"
                tok.startsWith("opus") -> a = "Opus"
                tok.startsWith("ec-3") -> a = "EAC3"
                tok.startsWith("ac-3") -> a = "AC3"
                tok.startsWith("flac") -> a = "FLAC"
            }
        }
        return v to a
    }

    private fun parseFrameRate(raw: String): Double? {
        if (raw.contains('/')) {
            val parts = raw.split('/')
            val n = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
            val d = parts.getOrNull(1)?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: return null
            return n / d
        }
        return raw.toDoubleOrNull()
    }

    private fun parseIso8601Duration(iso: String): Long? {
        val m = Regex("""PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?""", RegexOption.IGNORE_CASE).find(iso) ?: return null
        val h = m.groupValues[1].toLongOrNull() ?: 0L
        val min = m.groupValues[2].toLongOrNull() ?: 0L
        val sec = m.groupValues[3].toDoubleOrNull()?.toLong() ?: 0L
        return (h * 3600L + min * 60L + sec).takeIf { it > 0L }
    }
}

/** Classifies and deduplicates downloadable media URLs per tab without touching credentials/forms. */
object MediaClassifier {
    private val videoExts = setOf("mp4", "mkv", "webm", "mov", "avi", "flv", "m4v", "3gp", "mpeg", "mpg")
    private val audioExts = setOf("mp3", "m4a", "aac", "flac", "wav", "opus", "ogg", "alac")
    private val subtitleExts = setOf("vtt", "srt", "ass", "ssa")
    private val docExts = setOf("pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "epub", "txt", "csv")
    private val archiveExts = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "apk", "iso")
    private val staticImageExts = setOf("png", "jpg", "jpeg", "webp", "avif", "bmp", "svg")
    private val ignoredNoiseExts = setOf("css", "js", "mjs", "map", "woff", "woff2", "ttf", "otf", "ico", "json", "xml")
    private val thumbnailUrlHints = listOf(
        "/thumb", "thumbnail", "poster", "preview.jpg", "hqdefault", "mqdefault", "sddefault",
        "maxresdefault", "vi_webp", "avatar", "sprite", "banner", "favicon",
    )

    private val seqCounter = AtomicInteger(0)

    /** Strict domain check so `example-youtube.com` is NEVER matched as `youtube.com`. */
    fun hostMatches(host: String, domain: String): Boolean {
        val h = host.lowercase(Locale.US).trimEnd('.')
        val d = domain.lowercase(Locale.US).trimEnd('.')
        return h == d || h.endsWith(".$d")
    }

    fun classify(
        rawUrl: String,
        source: String = "Network",
        sourcePage: String = "",
        mimeType: String? = null,
        contentDisposition: String? = null,
        sizeBytes: Long? = null,
        resumable: Boolean? = null,
        domHint: DomMediaHint? = null,
        isAnimatedHint: Boolean = false,
    ): MediaCandidate? {
        val clean = rawUrl.trim()

        // Handle MSE / Blob playback sources honestly (NEVER claim they are direct download links!)
        if (clean.startsWith("blob:", ignoreCase = true)) {
            if (domHint?.elementKind != "video" && domHint?.elementKind != "audio") return null
            val isAudio = domHint.elementKind == "audio"
            val seq = seqCounter.incrementAndGet()
            val cat = if (isAudio) MediaCategory.AUDIO else MediaCategory.VIDEO
            val titleRes = TitleResolver.resolve(
                url = sourcePage.ifBlank { clean },
                category = cat,
                domHint = domHint.copy(isPrimaryMedia = true),
                sequenceNumber = seq,
            )
            return MediaCandidate(
                id = "blob_${Integer.toHexString(clean.hashCode())}_$seq",
                discoveryIndex = seq,
                url = clean,
                originalFilename = "mse_stream",
                displayTitle = titleRes.displayTitle,
                rawTechnicalName = "blob (MSE)",
                titleSource = titleRes.source,
                isTitleEstimated = titleRes.isEstimated,
                category = cat,
                containerExt = if (isAudio) "m4a" else "mp4",
                source = "HTML5 MSE/Blob",
                mimeType = mimeType,
                widthPx = domHint.widthPx?.takeIf { it > 0 },
                heightPx = domHint.heightPx?.takeIf { it > 0 },
                durationSec = domHint.durationSec?.takeIf { it > 0L },
                posterUrl = domHint.poster?.takeIf { it.startsWith("http") },
                thumbnailUrl = domHint.poster?.takeIf { it.startsWith("http") },
                sourcePage = sourcePage,
                metadataStatus = MetadataStatus.ENRICHED,
                eligibility = DownloadEligibility.MSE_NO_DIRECT_SOURCE,
                eligibilityReason = "Temporary MSE/Blob buffer — requires manifest or supported extractor",
                streamType = StreamType.MSE_BLOB_ONLY,
            )
        }

        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return null
        val uri = runCatching { URI(clean) }.getOrNull() ?: runCatching {
            URI(clean.replace(" ", "%20").replace("[", "%5B").replace("]", "%5D"))
        }.getOrNull() ?: return null
        val host = uri.host.orEmpty().lowercase(Locale.US)
        val path = uri.path.orEmpty()
        val rawQuery = clean.substringBefore('#').substringAfter('?', "")
        val low = (path + "?" + rawQuery).lowercase(Locale.US)
        if (host.isBlank() || uri.userInfo != null) return null
        if (listOf("doubleclick.net", "google-analytics.com", "googletagmanager.com", "googlesyndication.com")
                .any { hostMatches(host, it) } || (hostMatches(host, "facebook.com") && path == "/tr")) return null

        val queryMime = rawQuery.split('&').firstNotNullOfOrNull { part ->
            if (part.substringBefore('=').lowercase(Locale.US) !in setOf("mime", "type", "content_type", "response-content-type")) null
            else runCatching { URLDecoder.decode(part.substringAfter('=', ""), "UTF-8") }.getOrNull()
        }
        val lowMime = (mimeType?.takeIf { it.isNotBlank() } ?: queryMime)?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
        // Reject CSS / JS / fonts / HTML responses masquerading as media
        if (lowMime.startsWith("text/css") || lowMime.contains("javascript") || lowMime.startsWith("font/") || lowMime == "text/html") {
            return null
        }

        // STRICT SEGMENT SUPPRESSION: NEVER classify small TS / M4S / init segments as standalone videos!
        if (StreamManifestParser.isStreamSegmentUrl(clean) && source != "DownloadListener") {
            return null
        }

        val queryFilename = com.abdallahaler.admglass.engine.batch.FilenameResolver.extractFromQueryParams(clean)
        val rawSegment = path.substringAfterLast('/').ifBlank { uri.host ?: "media" }
        val decodedName = runCatching { URLDecoder.decode(rawSegment, "UTF-8") }.getOrDefault(rawSegment)
        val cdFilename = TitleResolver.extractFilenameFromDisposition(contentDisposition)
        val fullOriginal = (cdFilename ?: queryFilename ?: domHint?.downloadAttr ?: decodedName).trim().ifBlank { "download" }
        val ext = fullOriginal.substringAfterLast('.', "").lowercase(Locale.US).takeIf { it.length in 1..6 && fullOriginal.contains('.') }.orEmpty()

        if (lowMime.isEmpty() && ext in ignoredNoiseExts && cdFilename == null && domHint?.downloadAttr == null) {
            return null
        }

        val queryHasVideoMime = lowMime.startsWith("video/")
        val queryHasAudioMime = lowMime.startsWith("audio/")

        // MIME & Structure-first classification (handles extensionless streams, subtitles, videos, and images accurately!)
        val category = when {
            lowMime.contains("mpegurl") || lowMime.contains("dash+xml") || ext == "m3u" || ext == "m3u8" || ext == "mpd" || low.contains(".m3u8") || low.contains(".mpd") -> MediaCategory.STREAM
            lowMime == "text/vtt" || lowMime == "application/x-subrip" || ext in subtitleExts || domHint?.elementKind == "track" -> MediaCategory.SUBTITLE
            lowMime == "image/gif" || ext == "gif" || (isAnimatedHint && (lowMime == "image/webp" || lowMime == "image/apng" || ext == "webp" || ext == "apng")) -> MediaCategory.GIF_ANIMATED
            lowMime.startsWith("video/") || ext in videoExts || domHint?.elementKind == "video" || queryHasVideoMime -> MediaCategory.VIDEO
            lowMime.startsWith("audio/") || ext in audioExts || domHint?.elementKind == "audio" || queryHasAudioMime -> MediaCategory.AUDIO
            lowMime.startsWith("image/") || ext in staticImageExts || domHint?.elementKind == "img" -> MediaCategory.IMAGE
            lowMime == "application/pdf" || lowMime.contains("officedocument") || lowMime.contains("msword") || ext in docExts -> MediaCategory.DOCUMENT
            lowMime.contains("zip") || lowMime.contains("rar") || lowMime.contains("7z") || lowMime.contains("android.package-archive") || ext in archiveExts -> MediaCategory.ARCHIVE
            hostMatches(host, "drive.google.com") && (low.contains("/file/d/") || low.contains("id=")) -> MediaCategory.DOCUMENT
            !cdFilename.isNullOrBlank() || !domHint?.downloadAttr.isNullOrBlank() || source == "DownloadListener" -> MediaCategory.OTHER
            else -> return null
        }

        // Guard: NEVER let a thumbnail/image URL leak into VIDEO even if referenced on a video tag!
        if (category == MediaCategory.VIDEO && ext in staticImageExts && !lowMime.startsWith("video/")) {
            return null
        }

        val finalExt = when (category) {
            MediaCategory.STREAM -> if (ext == "mpd" || low.contains(".mpd") || lowMime.contains("dash+xml")) "mpd" else "m3u8"
            MediaCategory.SUBTITLE -> if (ext in subtitleExts) ext else if (lowMime == "application/x-subrip") "srt" else "vtt"
            MediaCategory.GIF_ANIMATED -> if (lowMime == "image/webp" || ext == "webp") "webp" else if (ext == "apng") "apng" else "gif"
            else -> ext.ifBlank { mimeToExt(lowMime) ?: defaultExtFor(category) }
        }

        val streamType = when {
            category == MediaCategory.STREAM && finalExt == "mpd" -> StreamType.DASH_VOD
            category == MediaCategory.STREAM -> StreamType.HLS_VOD
            else -> StreamType.DIRECT_FILE
        }

        val seq = seqCounter.incrementAndGet()
        val resolvedTitle = TitleResolver.resolve(
            url = clean,
            category = category,
            contentDisposition = contentDisposition,
            domHint = domHint,
            sequenceNumber = seq,
        )

        val w = domHint?.widthPx?.takeIf { it > 0 }
        val h = domHint?.heightPx?.takeIf { it > 0 }
        val isDecorative = category == MediaCategory.IMAGE && (
            (w != null && h != null && (w <= 64 || h <= 64)) ||
                low.contains("favicon") || low.contains("/icon") || low.contains("sprite") || low.contains("logo-small")
            )

        val validSize = sizeBytes?.takeIf { it > 0L }
        val status = if (validSize != null || lowMime.isNotBlank()) MetadataStatus.ENRICHED else MetadataStatus.DISCOVERED
        val stableId = Integer.toHexString(clean.substringBefore('#').hashCode()) + "_$seq"

        return MediaCandidate(
            id = stableId,
            discoveryIndex = seq,
            url = clean,
            originalFilename = fullOriginal,
            displayTitle = resolvedTitle.displayTitle,
            rawTechnicalName = resolvedTitle.rawTechnicalName,
            titleSource = resolvedTitle.source,
            isTitleEstimated = resolvedTitle.isEstimated,
            category = category,
            containerExt = finalExt,
            source = source,
            mimeType = lowMime.ifBlank { null },
            contentDisposition = contentDisposition,
            sizeBytes = validSize,
            sizeKind = if (validSize != null) SizeKind.EXACT else SizeKind.UNKNOWN,
            widthPx = w,
            heightPx = h,
            durationSec = domHint?.durationSec?.takeIf { it > 0L },
            posterUrl = domHint?.poster?.takeIf { it.startsWith("http") },
            thumbnailUrl = when {
                !domHint?.poster.isNullOrBlank() && domHint!!.poster!!.startsWith("http") -> domHint.poster
                category == MediaCategory.IMAGE || category == MediaCategory.GIF_ANIMATED -> clean
                else -> null
            },
            resumable = resumable,
            sourcePage = sourcePage,
            metadataStatus = status,
            streamType = streamType,
            isDecorativeIcon = isDecorative,
        )
    }

    private fun mimeToExt(mime: String): String? = when {
        mime == "application/pdf" -> "pdf"
        mime == "text/vtt" -> "vtt"
        mime == "application/x-subrip" -> "srt"
        mime == "image/png" -> "png"
        mime == "image/jpeg" || mime == "image/jpg" -> "jpg"
        mime == "image/webp" -> "webp"
        mime == "image/gif" -> "gif"
        mime == "image/avif" -> "avif"
        mime == "image/svg+xml" -> "svg"
        mime.contains("wordprocessingml") -> "docx"
        mime.contains("presentationml") -> "pptx"
        mime.contains("spreadsheetml") -> "xlsx"
        mime.contains("zip") -> "zip"
        mime.contains("android.package-archive") -> "apk"
        mime.startsWith("video/mp4") -> "mp4"
        mime.startsWith("video/webm") -> "webm"
        mime.startsWith("video/x-matroska") -> "mkv"
        mime.startsWith("audio/mpeg") -> "mp3"
        mime.startsWith("audio/mp4") || mime.startsWith("audio/x-m4a") -> "m4a"
        mime.startsWith("audio/ogg") -> "ogg"
        mime.startsWith("audio/flac") -> "flac"
        else -> null
    }

    private fun defaultExtFor(cat: MediaCategory): String = when (cat) {
        MediaCategory.VIDEO -> "mp4"
        MediaCategory.STREAM -> "m3u8"
        MediaCategory.AUDIO -> "m4a"
        MediaCategory.SUBTITLE -> "vtt"
        MediaCategory.IMAGE -> "jpg"
        MediaCategory.GIF_ANIMATED -> "gif"
        MediaCategory.DOCUMENT -> "pdf"
        MediaCategory.ARCHIVE -> "zip"
        MediaCategory.OTHER -> "bin"
    }

    /**
     * Returns true ONLY when [rawUrl] points to an actual media item, video/short/playlist page,
     * or direct downloadable file — NEVER for generic search homepages or bare domain roots.
     */
    fun isAnalyzableMediaPage(rawUrl: String): Boolean {
        val clean = rawUrl.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return false
        if (BrowserSiteRecognizer.recognize(clean) != null) return true
        if (classify(clean, source = "Page") != null) return true
        return false
    }
}

/**
 * Per-tab deduplicated media registry with strict `(tabId, generation)` binding, confidence-based
 * metadata merging, strict stream-segment suppression, and Blob-to-Manifest superseding.
 */
class PerTabMediaRegistry(private val maxPerTab: Int = 250) {
    private val map = LinkedHashMap<Int, LinkedHashMap<String, MediaCandidate>>()
    private val generations = ConcurrentHashMap<Int, Int>()

    @Synchronized
    fun beginNavigation(tabId: Int): Int {
        val next = (generations[tabId] ?: 0) + 1
        generations[tabId] = next
        map.remove(tabId)
        return next
    }

    fun currentGeneration(tabId: Int): Int = generations[tabId] ?: 0

    @Synchronized
    fun record(tabId: Int, candidate: MediaCandidate, expectedGeneration: Int? = null): List<MediaCandidate> {
        if (expectedGeneration != null && expectedGeneration != (generations[tabId] ?: 0)) {
            return map[tabId]?.values?.toList().orEmpty()
        }
        val tabMap = map.getOrPut(tabId) { LinkedHashMap() }
        // Always suppress HLS/DASH technical child segments
        if (candidate.category != MediaCategory.STREAM && StreamManifestParser.isStreamSegmentUrl(candidate.url)) {
            return tabMap.values.toList()
        }
        // If a real STREAM or SITE_EXTRACTED video arrives, prune temporary MSE/Blob placeholders so the user sees the real downloadable entry!
        if (candidate.category == MediaCategory.STREAM || candidate.streamType == StreamType.SITE_EXTRACTED) {
            val iter = tabMap.entries.iterator()
            while (iter.hasNext()) {
                val e = iter.next().value
                if ((e.category != MediaCategory.STREAM && StreamManifestParser.isStreamSegmentUrl(e.url)) ||
                    e.streamType == StreamType.MSE_BLOB_ONLY
                ) {
                    iter.remove()
                }
            }
        }
        // If an MSE/Blob placeholder arrives AFTER a real STREAM or SITE_EXTRACTED video already exists, don't duplicate!
        if (candidate.streamType == StreamType.MSE_BLOB_ONLY &&
            tabMap.values.any { it.category == MediaCategory.STREAM || it.streamType == StreamType.SITE_EXTRACTED }
        ) {
            return tabMap.values.toList()
        }

        val key = candidate.url.substringBefore('#')
        val existing = tabMap[key]
        if (existing == null) {
            if (tabMap.size >= maxPerTab) {
                val discard = tabMap.entries.firstOrNull { it.value.isDecorativeIcon }
                    ?: tabMap.entries.firstOrNull { it.value.category == MediaCategory.IMAGE }
                    ?: tabMap.entries.firstOrNull { !it.value.isVideoLike }
                if (discard == null && !candidate.isVideoLike) return tabMap.values.toList()
                if (candidate.isDecorativeIcon && discard?.value?.isDecorativeIcon != true) return tabMap.values.toList()
                tabMap.remove(discard?.key ?: tabMap.keys.first())
            }
            tabMap[key] = candidate
        } else {
            tabMap[key] = mergeByConfidence(existing, candidate)
        }
        return tabMap.values.toList()
    }

    @Synchronized
    fun updateCandidate(tabId: Int, url: String, expectedGeneration: Int, transform: (MediaCandidate) -> MediaCandidate): List<MediaCandidate> {
        if (expectedGeneration != (generations[tabId] ?: 0)) return map[tabId]?.values?.toList().orEmpty()
        val tabMap = map[tabId] ?: return emptyList()
        val key = url.substringBefore('#')
        val current = tabMap[key] ?: return tabMap.values.toList()
        tabMap[key] = transform(current)
        return tabMap.values.toList()
    }

    @Synchronized
    fun list(tabId: Int): List<MediaCandidate> = map[tabId]?.values?.toList().orEmpty()

    @Synchronized
    fun clear(tabId: Int) {
        map.remove(tabId)
        generations.remove(tabId)
    }

    private fun mergeByConfidence(old: MediaCandidate, incoming: MediaCandidate): MediaCandidate {
        val useNewTitle = incoming.titleSource.rank > old.titleSource.rank && old.userEditedName == null
        val bestSize = when {
            incoming.sizeBytes != null && incoming.sizeBytes > 0L && (incoming.sizeKind == SizeKind.EXACT || old.sizeBytes == null) -> incoming.sizeBytes
            else -> old.sizeBytes
        }
        val bestSizeKind = when {
            incoming.sizeBytes != null && incoming.sizeBytes > 0L && (incoming.sizeKind == SizeKind.EXACT || old.sizeBytes == null) -> incoming.sizeKind
            else -> old.sizeKind
        }
        return old.copy(
            displayTitle = if (useNewTitle) incoming.displayTitle else old.displayTitle,
            titleSource = if (useNewTitle) incoming.titleSource else old.titleSource,
            isTitleEstimated = if (useNewTitle) incoming.isTitleEstimated else old.isTitleEstimated,
            mimeType = incoming.mimeType ?: old.mimeType,
            contentDisposition = incoming.contentDisposition ?: old.contentDisposition,
            sizeBytes = bestSize,
            sizeKind = bestSizeKind,
            widthPx = incoming.widthPx ?: old.widthPx,
            heightPx = incoming.heightPx ?: old.heightPx,
            fps = incoming.fps ?: old.fps,
            videoCodec = incoming.videoCodec ?: old.videoCodec,
            audioCodec = incoming.audioCodec ?: old.audioCodec,
            durationSec = incoming.durationSec ?: old.durationSec,
            posterUrl = incoming.posterUrl ?: old.posterUrl,
            thumbnailUrl = incoming.thumbnailUrl ?: old.thumbnailUrl,
            resumable = incoming.resumable ?: old.resumable,
            variants = if (incoming.variants.isNotEmpty()) incoming.variants else old.variants,
            audioTracks = if (incoming.audioTracks.isNotEmpty()) incoming.audioTracks else old.audioTracks,
            subtitleTracks = if (incoming.subtitleTracks.isNotEmpty()) incoming.subtitleTracks else old.subtitleTracks,
            streamType = if (incoming.streamType != StreamType.DIRECT_FILE) incoming.streamType else old.streamType,
            platformName = incoming.platformName ?: old.platformName,
            metadataStatus = if (incoming.metadataStatus == MetadataStatus.ENRICHED) MetadataStatus.ENRICHED else old.metadataStatus,
            eligibility = if (incoming.eligibility != DownloadEligibility.READY) incoming.eligibility else old.eligibility,
            eligibilityReason = incoming.eligibilityReason ?: old.eligibilityReason,
        )
    }
}
