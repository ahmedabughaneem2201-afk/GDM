package com.abdallahaler.admglass.browser

internal fun String?.trackLanguage()=this?.takeIf { it.matches(Regex("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{1,8}){0,2}")) }

internal fun StreamVariant.strictSelector(language:String?):String? {
    if(isAudioOnly) return "bestaudio"
    val height=heightPx?.takeIf{it in 1..32768}?:return null
    val size="[height=$height]"
    val lang=language.trackLanguage()?.let{"[language=$it]"}.orEmpty()
    return when {
        isSeparateAudio -> "bestvideo$size+bestaudio$lang"
        !hasAudio -> "bestvideo$size"
        else -> "best$size/bestvideo$size+bestaudio"
    }
}

internal fun MediaCandidate.preferredVariant(limit:Int):StreamVariant? {
    val video=variants.filter{!it.isAudioOnly && (it.heightPx in 1..32768 || !it.formatSelector.isNullOrBlank())}
    return video.firstOrNull{it.heightPx==limit} ?:
        video.filter { (it.heightPx?:Int.MAX_VALUE)<=limit }.maxByOrNull {it.heightPx?:0}
        ?: video.minByOrNull { it.heightPx?:Int.MAX_VALUE } ?: variants.firstOrNull()?.takeIf{variants.all{it.isAudioOnly}}
}

// Hide child renditions only if a selectable master exists in the same page's results.
internal fun List<MediaCandidate>.groupManifests():List<MediaCandidate>{
    val children=filter{it.category==MediaCategory.STREAM && it.eligibility==DownloadEligibility.READY}
        .flatMap { parent -> parent.variants.filter { it.url!=parent.url }.map { parent.sourcePage to it.url } }.toSet()
    return filterNot { it.variants.isEmpty() && it.sourcePage to it.url in children }
}
