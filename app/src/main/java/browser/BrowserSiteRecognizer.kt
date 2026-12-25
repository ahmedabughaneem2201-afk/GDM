package com.abdallahaler.admglass.browser

import java.net.URI
import java.util.Locale

enum class RecognizedSiteKind {
    VIDEO_PAGE,
    PLAYLIST_PAGE,
    AUDIO_PAGE,
    EMBEDDED_PLAYER_PAGE,
    DRM_PROTECTED_PLATFORM,
}

data class SitePageRecognition(
    val platform: String,
    val kind: RecognizedSiteKind,
    val canonicalUrl: String,
    val mediaId: String? = null,
    val playlistId: String? = null,
    val requiresExtractor: Boolean = true,
    val supportsDownloadViaExtractor: Boolean = true,
    val restrictionReasonAr: String? = null,
    val restrictionReasonEn: String? = null,
) {
    val platformName: String get() = platform
}

/**
 * Site-Specific Video & Playlist Recognition Layer (Prompt #2 Section 3):
 * - Separates video page recognition (title/metadata/playback) from authorized download extraction.
 * - Uses strict domain matching so lookalike hosts never spoof known platforms.
 * - Never bypasses DRM, paywalls, or authentication walls; flags known DRM-only streaming platforms honestly.
 */
object BrowserSiteRecognizer {

    private val drmOnlyDomains = mapOf(
        "netflix.com" to "Netflix",
        "disneyplus.com" to "Disney+",
        "primevideo.com" to "Prime Video",
        "max.com" to "Max",
        "hbomax.com" to "Max",
        "hulu.com" to "Hulu",
        "tv.apple.com" to "Apple TV+",
        "shahid.mbc.net" to "Shahid",
        "osnplus.com" to "OSN+",
    )

    fun recognize(rawUrl: String): SitePageRecognition? {
        val clean = rawUrl.trim()
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) return null
        val uri = runCatching { URI(clean) }.getOrNull() ?: return null
        val host = uri.host.orEmpty().lowercase(Locale.US)
        val path = uri.path.orEmpty().trimEnd('/')
        val query = uri.rawQuery.orEmpty()
        val params = parseQueryParams(query)

        // 1. Honest DRM-protected subscription platforms (recognize page, NEVER attempt DRM bypass!)
        drmOnlyDomains.entries.firstOrNull { (d, _) -> MediaClassifier.hostMatches(host, d) }?.let { (_, label) ->
            if (path.contains("/watch") || path.contains("/video") || path.contains("/title") || path.contains("/movie")) {
                return SitePageRecognition(
                    platform = label,
                    kind = RecognizedSiteKind.DRM_PROTECTED_PLATFORM,
                    canonicalUrl = clean,
                    requiresExtractor = false,
                    supportsDownloadViaExtractor = false,
                    restrictionReasonAr = "محتوى محمي بنظام DRM ولا يمكن تنزيله من المنصة",
                    restrictionReasonEn = "DRM-protected content; downloading is not permitted by this platform",
                )
            }
            return null
        }

        // 2. YouTube / YouTube Music / youtu.be (separate video vs playlist cleanly!)
        if (MediaClassifier.hostMatches(host, "youtube.com") || host == "youtu.be") {
            val platform = if (host.startsWith("music.")) "YouTube Music" else "YouTube"
            val listId = params["list"]?.takeIf { it.isNotBlank() }
            val videoId = when {
                host == "youtu.be" -> path.trimStart('/').substringBefore('/').takeIf { it.length >= 6 }
                path.startsWith("/watch") -> params["v"]?.takeIf { it.isNotBlank() }
                path.startsWith("/shorts/") -> path.removePrefix("/shorts/").substringBefore('/').takeIf { it.isNotBlank() }
                path.startsWith("/live/") -> path.removePrefix("/live/").substringBefore('/').takeIf { it.isNotBlank() }
                path.startsWith("/embed/") -> path.removePrefix("/embed/").substringBefore('/').takeIf { it.isNotBlank() }
                else -> null
            }
            if (path.startsWith("/playlist") && listId != null) {
                return SitePageRecognition(
                    platform = platform,
                    kind = RecognizedSiteKind.PLAYLIST_PAGE,
                    canonicalUrl = clean,
                    playlistId = listId,
                )
            }
            if (videoId != null) {
                return SitePageRecognition(
                    platform = platform,
                    kind = if (listId != null && !listId.startsWith("RD")) RecognizedSiteKind.PLAYLIST_PAGE else RecognizedSiteKind.VIDEO_PAGE,
                    canonicalUrl = clean,
                    mediaId = videoId,
                    playlistId = listId,
                )
            }
            return null
        }

        // 3. Vimeo
        if (MediaClassifier.hostMatches(host, "vimeo.com")) {
            val id = Regex("""^/(?:video/|channels/[^/]+/)?(\d{5,})""").find(path)?.groupValues?.get(1)
            if (id != null) {
                return SitePageRecognition("Vimeo", RecognizedSiteKind.VIDEO_PAGE, clean, mediaId = id)
            }
        }

        // 4. Dailymotion
        if (MediaClassifier.hostMatches(host, "dailymotion.com") || host == "dai.ly") {
            val id = if (host == "dai.ly") path.trimStart('/').takeIf { it.length >= 4 }
            else Regex("""^/video/([a-zA-Z0-9]+)""").find(path)?.groupValues?.get(1)
            if (id != null) {
                return SitePageRecognition("Dailymotion", RecognizedSiteKind.VIDEO_PAGE, clean, mediaId = id)
            }
        }

        // 5. SoundCloud (track vs playlist/sets)
        if (MediaClassifier.hostMatches(host, "soundcloud.com")) {
            val parts = path.split('/').filter { it.isNotBlank() }
            if (parts.size >= 3 && parts[1] == "sets") {
                return SitePageRecognition("SoundCloud", RecognizedSiteKind.PLAYLIST_PAGE, clean, playlistId = parts[2])
            }
            if (parts.size == 2 && parts[0] !in setOf("discover", "feed", "search", "upload", "you", "charts")) {
                return SitePageRecognition("SoundCloud", RecognizedSiteKind.AUDIO_PAGE, clean, mediaId = parts[1])
            }
        }

        // 6. TikTok
        if (MediaClassifier.hostMatches(host, "tiktok.com")) {
            val id = Regex("""/video/(\d+)""").find(path)?.groupValues?.get(1)
            if (id != null || host.startsWith("vt.") || host.startsWith("vm.")) {
                return SitePageRecognition("TikTok", RecognizedSiteKind.VIDEO_PAGE, clean, mediaId = id)
            }
        }

        // 7. Instagram (Reels / Posts / TV)
        if (MediaClassifier.hostMatches(host, "instagram.com")) {
            val id = Regex("""^/(?:reel|reels|p|tv)/([A-Za-z0-9_-]+)""").find(path)?.groupValues?.get(1)
            if (id != null) {
                return SitePageRecognition("Instagram", RecognizedSiteKind.VIDEO_PAGE, clean, mediaId = id)
            }
        }

        // 8. X / Twitter
        if (MediaClassifier.hostMatches(host, "x.com") || MediaClassifier.hostMatches(host, "twitter.com")) {
            val id = Regex("""/status/(\d+)""").find(path)?.groupValues?.get(1)
            if (id != null) {
                return SitePageRecognition("X", RecognizedSiteKind.VIDEO_PAGE, clean, mediaId = id)
            }
        }

        // 9. Facebook
        if (MediaClassifier.hostMatches(host, "facebook.com") || MediaClassifier.hostMatches(host, "fb.watch")) {
            if (host == "fb.watch" || path.contains("/videos/") || path.contains("/reel/") || params.containsKey("v")) {
                return SitePageRecognition("Facebook", RecognizedSiteKind.VIDEO_PAGE, clean, mediaId = params["v"])
            }
        }

        // 10. Twitch VOD / Clip
        if (MediaClassifier.hostMatches(host, "twitch.tv")) {
            val id = Regex("""^/(?:videos/(\d+)|[^/]+/clip/([A-Za-z0-9_-]+))""").find(path)?.let {
                it.groupValues[1].ifBlank { it.groupValues[2] }
            }
            if (!id.isNullOrBlank()) {
                return SitePageRecognition("Twitch", RecognizedSiteKind.VIDEO_PAGE, clean, mediaId = id)
            }
        }

        // 11. Bilibili
        if (MediaClassifier.hostMatches(host, "bilibili.com")) {
            val id = Regex("""/video/(BV[A-Za-z0-9]+|av\d+)""", RegexOption.IGNORE_CASE).find(path)?.groupValues?.get(1)
            if (id != null) {
                return SitePageRecognition("Bilibili", RecognizedSiteKind.VIDEO_PAGE, clean, mediaId = id)
            }
        }

        return null
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                out[pair.substring(0, eq).lowercase(Locale.US)] = pair.substring(eq + 1)
            }
        }
        return out
    }
}
