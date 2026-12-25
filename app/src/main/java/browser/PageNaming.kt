package com.abdallahaler.admglass.browser

import java.net.URI

private val prefix=Regex("""^(?:(?:مشاهدة|تحميل|أنمي|انمي|مسلسل)\s+)+""")
private val suffix=Regex("""\s+(?:مترجم[ةه]?|مدبلج[ةه]?|اون لاين|أون لاين)(?:\s.*)?$""")
private val technical=Regex("""(?i)^(?:[\d_-]+|(?:master|playlist|index|stream|video|manifest|rendition|chunklist)[-_.\d]*|[\da-f]{16,}|\d{3,4}p)(?:\.[a-z\d]{2,5})?$""")
private val spaces=Regex("""\s+""")
private val separated=Regex("""\s+[|]\s+""")
private val marker=Regex("""(?i)(?:الحلق[ةه]|حلق[ةه]|(?:الموسم|موسم|م)\s*\S+\s*ح|\bepisode|\bep\.?|\bS\d{1,2}E|\bE)\s*[:#-]?\s*\d{1,4}(?!\d)""")

private fun decodedLastPathSegment(url:String):String? {
    val rawPath = runCatching { URI(url).path }.getOrNull()
        ?: runCatching {
            val afterScheme = url.substringAfter("://", "")
            val pathStart = afterScheme.indexOf('/')
            if (pathStart < 0) "" else afterScheme.substring(pathStart).substringBefore('?').substringBefore('#')
        }.getOrNull()
        ?: return null
    val leaf = rawPath.trimEnd('/').substringAfterLast('/')
    if (leaf.isBlank()) return null
    val decoded = runCatching { java.net.URLDecoder.decode(leaf.replace("+", "%20"), "UTF-8") }.getOrDefault(leaf)
    return decoded.replace('-', ' ').replace('_', ' ').replace('+', ' ')
}

private fun pageText(raw:String):String? {
    val text=raw.take(300).map{if(it.isDigit()) it.digitToInt().digitToChar() else it}.joinToString("")
        .replace(spaces," ").trim().replace(prefix,"")
    if("://" in text || text.isBlank() || text in setOf("صفحة البداية","تبويب خاص (محدود)","New Tab","Start Page")) return null
    val label=text.split(separated).first().replace(suffix,"").trim()
    return label.takeIf{it.length>=3 && !TitleResolver.isGenericTechnicalName(it) &&
        !technical.matches(it) && !it.startsWith("بث من ") &&
        !it.matches(Regex("""(?i)(?:www\.)?[\w.-]+\.(com|org|net|site|tv|io|me|co)"""))}
}

private fun episodeName(label:String):String? {
    if(!marker.containsMatchIn(label)) return null
    val parsed=episodeInfo(label) ?:return null
    val code=parsed.episodeCode?:return null
    return "${parsed.title} - $code"
}

internal fun BrowserTabState.pageName():String? {
    if(isStartPage) return null
    val path=decodedLastPathSegment(committedUrl)
    val slug=path?.let(::pageText)?.let(::episodeName)
    val titles=listOf(episode,title).mapNotNull(::pageText)
    // During a SPA transition the old heading may survive the new URL.
    for(name in titles) {
        val resolved=episodeName(name)?:continue
        if(slug==null || slug.substringAfterLast(" - ")==resolved.substringAfterLast(" - ")) return resolved
    }
    return slug ?: titles.firstOrNull()
}

internal fun MediaCandidate.namedFor(tab:BrowserTabState, pageName:String?=tab.pageName()):MediaCandidate {
    if(!isVideoLike || pageName==null || sourcePage!=tab.committedUrl || userEditedName!=null ||
        titleSource.rank>=TitleSource.CONTENT_DISPOSITION.rank) return this
    val weak=isTitleEstimated || TitleResolver.isGenericTechnicalName(displayTitle) ||
        technical.matches(displayTitle) || displayTitle==server() || displayTitle.startsWith("بث من ")
    if(!weak && titleSource==TitleSource.URL_FILENAME && category!=MediaCategory.STREAM) return this
    if(!weak && displayTitle!=tab.title && displayTitle!=tab.episode &&
        (episodeInfo(displayTitle)!=null || category!=MediaCategory.STREAM && source!="Player")) return this
    return copy(displayTitle=pageName,titleSource=TitleSource.ELEMENT_METADATA,isTitleEstimated=false)
}
