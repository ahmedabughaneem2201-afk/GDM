package com.abdallahaler.admglass

import androidx.compose.runtime.compositionLocalOf
import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal val LocalThumbnails = compositionLocalOf { false }

internal enum class Filter {
    ALL, ACTIVE, WAITING, PAUSED, FAILED, DONE;

    fun matches(state: State) = when (this) {
        ALL -> true
        ACTIVE -> state == State.DOWNLOADING || state == State.ANALYZING || state == State.VERIFYING || state == State.MERGING
        WAITING -> state == State.QUEUED || state == State.WAITING_NETWORK
        PAUSED -> state == State.PAUSED
        FAILED -> state == State.FAILED
        DONE -> state == State.COMPLETED
    }
}

internal fun searchText(value: String) = buildString {
    for (c in value.lowercase()) when (c) {
        in '٠'..'٩', in '۰'..'۹' -> append(c.digitToInt())
        in '\u064B'..'\u065F', 'ـ' -> Unit
        'أ', 'إ', 'آ' -> append('ا')
        else -> append(c)
    }
}

internal fun Task.matchesSearch(terms: List<String>): Boolean {
    if (terms.isEmpty()) return true
    // Search the host, never a signed query string.
    val haystack = searchText(listOfNotNull(name, originalName, displayName, platform, groupTitle,
        formatLabel, url.toHttpUrlOrNull()?.host, seasonNumber?.let { "season $it موسم $it" },
        episodeNumber?.let { "episode $it حلقة $it" }).joinToString(" "))
    return terms.all(haystack::contains)
}
