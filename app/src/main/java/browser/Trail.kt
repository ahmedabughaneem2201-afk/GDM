package com.abdallahaler.admglass.browser

/** Only confirmed, journal-safe pages. Each tab keeps its own offsets even on the same URL. */
data class PageStep(val url:String,val y:Int=0)

internal fun List<PageStep>.visitPage(url:String):List<PageStep>{
    if(journalKey(url,false)==null || lastOrNull()?.url==url) return this
    val index=indexOfLast { it.url==url }
    return if(index>=0) take(index+1) else (this+PageStep(url)).takeLast(32)
}

internal fun List<PageStep>.atPosition(url:String,y:Int):List<PageStep> {
    if(lastOrNull()?.url!=url || last().y==y) return this
    return dropLast(1)+PageStep(url,y.coerceAtLeast(0))
}

internal fun BrowserTabState.savedPrevious():PageStep? {
    if(isPrivate || isStartPage) return null
    return trail.lastOrNull { it.url!=committedUrl }
}

/**
 * Resolves the previous allowed saved step and returns the truncated trail up to that step
 * so rapid consecutive Back presses walk cleanly backward instead of ping-ponging.
 */
internal fun BrowserTabState.popSavedBack(allowed: (String) -> Boolean): Pair<PageStep, List<PageStep>>? {
    if (isPrivate || isStartPage) return null
    val currentIdx = trail.indexOfLast { it.url == committedUrl }
    val searchEnd = if (currentIdx >= 0) currentIdx - 1 else trail.lastIndex
    for (i in searchEnd downTo 0) {
        val step = trail[i]
        if (step.url != committedUrl && allowed(step.url)) {
            return step to trail.take(i + 1)
        }
    }
    return null
}
