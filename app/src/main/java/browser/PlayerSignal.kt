package com.abdallahaler.admglass.browser

import java.net.URI

data class PlayerSignal(
    val origin: String, val seconds: Int, val duration: Int, val embedded: Boolean,
    val temporary: Boolean, val locked: Boolean, val resume: Int,
)

internal fun resumePoint(item: BrowserHistoryItem?, origin: String, duration: Int): Int {
    if (item == null || item.origin != origin || duration < 30 ||
        kotlin.math.abs(item.duration - duration) > 2) return 0
    return item.seconds.takeIf { it in 5 until duration - 3 } ?: 0
}

internal fun playerCandidate(src: String, page: String, title: String, signal: PlayerSignal,
                             width: Int, height: Int): MediaCandidate? {
    if (!src.startsWith("blob:")) {
        val uri = runCatching { URI(src) }.getOrNull() ?: return null
        if (uri.host == null || uri.userInfo != null || uri.scheme !in setOf("http","https")) return null
    }
    val hint = DomMediaHint(src, "video", pageTitle = title, isPrimaryMedia = true,
        durationSec = signal.duration.toLong().takeIf { it > 0 },
        widthPx = width.takeIf { it in 1..16384 }, heightPx = height.takeIf { it in 1..16384 })
    val candidate = MediaClassifier.classify(src, "Player", page, domHint = hint) ?: return null
    if (!candidate.isVideoLike) return null
    return if (signal.locked) candidate.copy(eligibility = DownloadEligibility.DRM_PROTECTED,
        eligibilityReason = "Encrypted playback") else candidate
}
