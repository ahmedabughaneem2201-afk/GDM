package com.abdallahaler.admglass.engine

import java.net.URI

enum class RouteKind {
    DIRECT,
    MEDIA_EXTRACTOR,
    PLAYLIST,
    HLS,
    DASH,
    GOOGLE_DRIVE,
    WEB_PAGE,
}

data class ResolvedRoute(
    val originalUrl: String,
    val resolvedUrl: String,
    val kind: RouteKind,
    val platform: String,
    val suggestedName: String?,
)

/**
 * Central Smart URL Resolver, Safe URL Normalizer & Platform Detector (P0 Audit Fix):
 * - Distinguishes Homepages / Channel pages (RouteKind.WEB_PAGE) from actual Video/Shorts/Playlist URLs
 *   so https://m.youtube.com/ never triggers false video engine failures.
 * - Normalizes mobile media URLs and strips harmless tracking params while preserving required IDs & signatures.
 */
object UrlResolver {
    private val mediaHosts = mapOf(
        "youtube.com" to "YouTube",
        "youtu.be" to "YouTube",
        "music.youtube.com" to "YouTube Music",
        "instagram.com" to "Instagram",
        "tiktok.com" to "TikTok",
        "vm.tiktok.com" to "TikTok",
        "vt.tiktok.com" to "TikTok",
        "x.com" to "X",
        "twitter.com" to "X",
        "facebook.com" to "Facebook",
        "fb.watch" to "Facebook",
        "vimeo.com" to "Vimeo",
        "dailymotion.com" to "Dailymotion",
        "dai.ly" to "Dailymotion",
        "soundcloud.com" to "SoundCloud",
        "twitch.tv" to "Twitch",
        "reddit.com" to "Reddit",
        "redd.it" to "Reddit",
        "pinterest.com" to "Pinterest",
        "bilibili.com" to "Bilibili",
    )

    private val trackingParams = setOf("si", "pp", "feature", "fbclid", "igshid", "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content")

    fun resolve(raw: String): ResolvedRoute? {
        val trimmed = raw.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: runCatching {
            URI(trimmed.replace(" ", "%20").replace("[", "%5B").replace("]", "%5D"))
        }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (!uri.userInfo.isNullOrEmpty()) return null
        val rawHost = uri.host?.lowercase() ?: return null
        val host = rawHost.removePrefix("www.").removePrefix("m.")
        val path = uri.path.orEmpty()
        val lowerPath = path.lowercase()
        val lowerQuery = uri.query.orEmpty().lowercase()
        val clean = normalizeSafeUrl(stripFragment(trimmed), rawHost, host, path, uri.rawQuery)

        // 1. Streaming manifests (HLS / DASH)
        if (lowerPath.endsWith(".m3u") || lowerPath.endsWith(".m3u8") || lowerQuery.contains(".m3u8")) {
            return ResolvedRoute(trimmed, clean, RouteKind.HLS, "HLS", pathSegmentName(path) ?: "stream.mp4")
        }
        if (lowerPath.endsWith(".mpd") || lowerQuery.contains(".mpd")) {
            return ResolvedRoute(trimmed, clean, RouteKind.DASH, "DASH", pathSegmentName(path) ?: "stream.mp4")
        }

        // 2. Google Drive public/authorized file links
        if (host == "drive.google.com" || host == "drive.usercontent.google.com") {
            val direct = GoogleDriveResolver.toDirectDownloadUrl(clean)
            if (direct != null) {
                return ResolvedRoute(trimmed, direct, RouteKind.GOOGLE_DRIVE, "Google Drive", null)
            }
            return ResolvedRoute(trimmed, clean, RouteKind.WEB_PAGE, "Google Drive", null)
        }

        // 3. Video / audio platforms: distinguish Homepage/Channel (WEB_PAGE) vs Playlist vs Specific Media
        val platform = matchPlatform(host)
        if (platform != null) {
            if (isPlatformHomepageOrBrowse(host, lowerPath, lowerQuery)) {
                return ResolvedRoute(trimmed, clean, RouteKind.WEB_PAGE, platform, null)
            }
            val isYoutubePlaylist = (host == "youtube.com" || host == "youtu.be" || host == "music.youtube.com") &&
                (lowerPath.startsWith("/playlist") || lowerQuery.contains("list="))
            val isSoundCloudPlaylist = host == "soundcloud.com" && lowerPath.contains("/sets/")
            if (isYoutubePlaylist || isSoundCloudPlaylist) {
                return ResolvedRoute(trimmed, clean, RouteKind.PLAYLIST, platform, null)
            }
            return ResolvedRoute(trimmed, clean, RouteKind.MEDIA_EXTRACTOR, platform, null)
        }

        // 4. Direct HTTP/HTTPS file — resolve real filename from ?filename= query param before falling back to path
        val resolved = com.abdallahaler.admglass.engine.batch.FilenameResolver.resolve(trimmed)
        val bestName = if (resolved.origin != com.abdallahaler.admglass.engine.batch.FilenameOrigin.FALLBACK_GENERATED) {
            resolved.normalizedFilename
        } else {
            pathSegmentName(path) ?: host
        }
        return ResolvedRoute(trimmed, clean, RouteKind.DIRECT, "HTTP", bestName)
    }

    private fun isPlatformHomepageOrBrowse(host: String, lowerPath: String, lowerQuery: String): Boolean {
        val cleanPath = lowerPath.trimEnd('/')
        if (cleanPath.isEmpty()) {
            // Only treat root as media if it carries an explicit video/playlist query
            return !lowerQuery.contains("v=") && !lowerQuery.contains("list=")
        }
        return when (host) {
            "youtube.com", "music.youtube.com" -> {
                val isVideoOrList = cleanPath.startsWith("/watch") ||
                    cleanPath.startsWith("/shorts/") ||
                    cleanPath.startsWith("/live/") ||
                    cleanPath.startsWith("/embed/") ||
                    cleanPath.startsWith("/playlist") ||
                    lowerQuery.contains("v=") ||
                    lowerQuery.contains("list=")
                !isVideoOrList && (
                    cleanPath == "/feed" || cleanPath.startsWith("/feed/") ||
                        cleanPath == "/results" || cleanPath == "/explore" ||
                        cleanPath == "/shorts" || cleanPath.startsWith("/@") ||
                        cleanPath.startsWith("/channel/") || cleanPath.startsWith("/c/")
                    )
            }
            "instagram.com" -> cleanPath in setOf("/explore", "/reels", "/accounts/login", "/direct")
            "tiktok.com" -> cleanPath in setOf("/foryou", "/following", "/explore", "/live", "/search")
            "x.com", "twitter.com" -> cleanPath in setOf("/home", "/explore", "/search", "/notifications", "/messages")
            "facebook.com" -> cleanPath in setOf("/home.php", "/watch", "/reels", "/login")
            else -> false
        }
    }

    private fun normalizeSafeUrl(clean: String, rawHost: String, normHost: String, path: String, rawQuery: String?): String {
        // Only strip known harmless tracking params on known media hosts (never touch signed CDN/direct URLs!)
        if (matchPlatform(normHost) == null) return clean
        val hostPrefix = if (rawHost == "m.youtube.com") "www.youtube.com" else rawHost
        val filteredQuery = rawQuery?.split('&')
            ?.filter { kv ->
                val k = kv.substringBefore('=').lowercase()
                k.isNotBlank() && k !in trackingParams
            }
            ?.joinToString("&")
            ?.takeIf { it.isNotBlank() }
        val scheme = clean.substringBefore("://", "https")
        return buildString {
            append(scheme).append("://").append(hostPrefix).append(path)
            if (filteredQuery != null) append('?').append(filteredQuery)
        }
    }

    private fun matchPlatform(host: String): String? {
        mediaHosts[host]?.let { return it }
        return mediaHosts.entries.firstOrNull { (domain, _) -> host.endsWith(".$domain") }?.value
    }

    private fun stripFragment(url: String): String {
        val idx = url.indexOf('#')
        return if (idx >= 0) url.substring(0, idx) else url
    }

    private fun pathSegmentName(path: String): String? =
        path.split('/').lastOrNull { it.isNotBlank() }
}

/** Converts Google Drive share URLs into direct download URLs. */
object GoogleDriveResolver {
    private val fileIdRegex = Regex("/file/d/([a-zA-Z0-9_-]{10,})")
    private val queryIdRegex = Regex("[?&]id=([a-zA-Z0-9_-]{10,})")

    fun extractFileId(url: String): String? =
        fileIdRegex.find(url)?.groupValues?.get(1)
            ?: queryIdRegex.find(url)?.groupValues?.get(1)

    fun toDirectDownloadUrl(url: String): String? {
        val id = extractFileId(url) ?: return null
        return "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
    }
}
