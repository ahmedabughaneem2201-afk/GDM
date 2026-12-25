package com.abdallahaler.admglass.browser

import com.abdallahaler.admglass.engine.batch.MediaNameParser
import com.abdallahaler.admglass.engine.batch.ParsedMediaInfo
import com.abdallahaler.admglass.engine.batch.SecureLinkPolicy
import java.util.Locale

private val seasonThenEpisode = Regex(
    """(?:\b(\d{1,2})(?:st|nd|rd|th)\s+season|season\s*(\d{1,2})|الموسم\s*(\d{1,2}))\s*(?:episode|ep\.?|الحلق[ةه]|حلق[ةه])\s*[:#-]?\s*(\d{1,4})(?!\d)""",
    RegexOption.IGNORE_CASE)

internal fun episodeInfo(label: String): ParsedMediaInfo? {
    val clean = label.take(300).map { if (it.isDigit()) it.digitToInt().digitToChar() else it }
        .joinToString("").replace(Regex("[·|•–—]+"), " ")
    val name = seasonThenEpisode.replace(clean) { m ->
        " S" + m.groupValues.slice(1..3).first { it.isNotEmpty() } + "E" + m.groupValues[4] + " "
    }
    return MediaNameParser.parse(name.trim()).takeIf {
        it.episode != null && it.title.isNotBlank() && it.normalizedSeriesKey.isNotBlank()
    }
}

internal fun episodePath(info: ParsedMediaInfo): String? {
    val show = SecureLinkPolicy.sanitizeFolderSegment(info.title,"Series")
    val season = info.season?.let { if (it == 0) "Specials" else "Season %02d".format(Locale.US,it) }
    return SecureLinkPolicy.sanitizeRelativeSubPath(listOfNotNull(show,season).joinToString("/"))
}

internal fun MediaCandidate.server(): String = runCatching {
    java.net.URI(url.removePrefix("blob:")).host
}.getOrNull().orEmpty()
