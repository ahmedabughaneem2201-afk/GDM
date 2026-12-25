package com.abdallahaler.admglass.browser

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal enum class PageAction { ALLOW, DENY, ASK }
internal enum class ReturnAction { HISTORY, OPENER, LEAVE_BROWSER }

internal object NavigationPolicy {
    fun back(hasHistory: Boolean, openerAvailable: Boolean) = when {
        hasHistory -> ReturnAction.HISTORY
        openerAvailable -> ReturnAction.OPENER
        else -> ReturnAction.LEAVE_BROWSER
    }

    // Ignore stale duplicates, blank popups and known ad destinations in the back list.
    fun previousOffset(index: Int, urlAt: (Int) -> String?, rules: BrowserShield?, enabled: Boolean): Int {
        if (index <= 0) return 0
        val current = urlAt(index)
        for (i in index - 1 downTo 0) {
            val url = urlAt(i) ?: continue
            if (url == current) continue
            val target = url.toHttpUrlOrNull() ?: continue
            if (rules?.block(null, target.host, true, enabled, target.encodedPath) != true) return i - index
        }
        return 0
    }

    fun decide(from: String, to: String, popup: Boolean, gesture: Boolean, redirect: Boolean,
               committed: Boolean, enabled: Boolean, rules: BrowserShield?, strict: Boolean = false): PageAction {
        val destination = to.toHttpUrlOrNull() ?: return PageAction.DENY
        if (destination.username.isNotEmpty() || destination.password.isNotEmpty()) return PageAction.DENY
        if (popup && !gesture) return PageAction.DENY
        val origin = from.toHttpUrlOrNull()
        if (enabled && rules?.block(origin?.host, destination.host, true, true, destination.encodedPath) == true)
            return PageAction.DENY
        if (popup) return PageAction.ASK
        if (!enabled || !committed || origin == null) return PageAction.ALLOW
        val crossSite = (origin.topPrivateDomain() ?: origin.host) !=
            (destination.topPrivateDomain() ?: destination.host)
        // Post-commit, unsolicited cross-site navigation is a common popunder technique.
        // Initial HTTP redirects are handled before first commit. Never replay a POST.
        return if (crossSite && (strict || (!gesture && !redirect))) PageAction.ASK else PageAction.ALLOW
    }
}

internal fun safeDownloadUrl(raw: String): Boolean {
    val uri = runCatching { java.net.URI(raw) }.getOrNull() ?: return false
    return uri.scheme in setOf("https","http") && uri.host != null && uri.userInfo == null
}

internal fun directFileLink(raw: String): Boolean {
    if (!safeDownloadUrl(raw)) return false
    val ext = java.net.URI(raw).path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
    return ext in setOf("mp4","mkv","webm","mov","m4a","mp3","flac","wav","ogg","pdf","zip","rar","7z",
        "tar","gz","apk","epub","srt","vtt","doc","docx","ppt","pptx","xls","xlsx")
}

internal fun retainedPage(requested: String, download: String, shown: String?, committed: String?): String? {
    if (requested != download || committed == null || committed == download || !safeDownloadUrl(committed)) return null
    return committed.takeIf { shown == it || shown == download || shown == null }
}
