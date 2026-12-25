package com.abdallahaler.admglass.engine.batch

import java.util.Locale

enum class MediaContentType(val labelAr: String, val labelEn: String) {
    SERIES("مسلسل", "Series"),
    ANIME("أنمي", "Anime"),
    DONGHUA("دونغهوا", "Donghua"),
    MOVIE("فيلم", "Movie"),
    SPECIAL("حلقة خاصة / OVA", "Special / OVA"),
    EDUCATIONAL("تعليمي / محاضرة", "Educational"),
    PLAYLIST("قائمة تشغيل", "Playlist"),
    ARCHIVE("أرشيف مضغوط", "Archive"),
    DOCUMENT("مستند", "Document"),
    GENERAL("ملف عام", "General File"),
}

/**
 * Structured media information parsed strictly from filename / text hints.
 * NOTE: `inferredFromFilename` is ALWAYS true here — verified container audio/subtitle tracks
 * live separately in `VerifiedTrackSummary` and are never conflated with filename tags!
 */
data class ParsedMediaInfo(
    val title: String,
    val normalizedSeriesKey: String,
    val contentType: MediaContentType,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeEnd: Int? = null,
    val isSpecial: Boolean = false,
    val specialKind: String? = null,
    val year: Int? = null,
    val resolution: String? = null,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val sourceType: String? = null,
    val hdrTag: String? = null,
    val languageLabels: List<String> = emptyList(),
    val releaseTag: String? = null,
    val container: String? = null,
    val inferredFromFilename: Boolean = true,
) {
    val isEpisodic: Boolean
        get() = season != null || episode != null || isSpecial

    val episodeCode: String?
        get() = when {
            season != null && episode != null && episodeEnd != null ->
                "S%02dE%02d-E%02d".format(Locale.US, season, episode, episodeEnd)
            season != null && episode != null ->
                "S%02dE%02d".format(Locale.US, season, episode)
            episode != null && episodeEnd != null ->
                "E%02d-E%02d".format(Locale.US, episode, episodeEnd)
            episode != null ->
                "E%02d".format(Locale.US, episode)
            isSpecial -> specialKind ?: "Special"
            else -> null
        }

    fun organizedFilename(fallbackOriginal: String): String {
        val ext = container?.lowercase(Locale.US)
        val cleanBase = when {
            episodeCode != null -> "$title - $episodeCode"
            year != null && contentType == MediaContentType.MOVIE -> "$title ($year)"
            else -> title
        }.trim()
        if (cleanBase.isBlank()) return fallbackOriginal
        return if (!ext.isNullOrBlank()) "$cleanBase.$ext" else cleanBase
    }
}

/**
 * Intelligent Media Recognition Engine (Section 3):
 * Parses Series, Anime, Donghua, Movies, Specials (OVA/ONA/Special), Educational, Documents, and Archives.
 * Accurately recognizes `S01E01`, `S01.E01`, `S01E01E02`, `01x02`, `Season 1 Episode 2`, `EP01`, `E01`,
 * `Episode 01`, Arabic `الحلقة 01`, etc., while NEVER confusing `1080p`, `2024`, `x265`, `AV1`, or `5.1`
 * with episode numbers!
 */
object MediaNameParser {
    private val videoExts = setOf("mkv", "mp4", "webm", "mov", "avi", "flv", "ts", "m4v", "3gp", "mpeg", "mpg")
    private val archiveExts = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso")
    private val docExts = setOf("pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "epub", "txt", "csv")

    // Episode/Season patterns ordered from most specific to least specific
    private val sXeYMultiRe = Regex("""(?<![A-Za-z0-9])S(\d{1,2})[.\s_-]*E(\d{1,3})(?:[-~]E?|E)(\d{1,3})(?![0-9])""", RegexOption.IGNORE_CASE)
    private val sXeYRe = Regex("""(?<![A-Za-z0-9])S(\d{1,2})[.\s_-]*E(\d{1,4})(?![0-9])""", RegexOption.IGNORE_CASE)
    private val xFormatRe = Regex("""(?<![A-Za-z0-9])(\d{1,2})x(\d{1,3})(?![0-9])""", RegexOption.IGNORE_CASE)
    private val seasonEpisodeWordsRe = Regex("""Season[\s._-]*(\d{1,2})[\s._-]*(?:Episode|Ep)[\s._-]*(\d{1,3})""", RegexOption.IGNORE_CASE)
    private val arabicSeasonEpRe = Regex("""(?:الموسم|موسم|م)[\s._:-]*(\d{1,2})[\s._:-]*(?:الحلق[هة]|حلق[هة]|ح)[\s._:-]*(\d{1,4})(?!\d)""")
    private val arabicEpRe = Regex("""(?:الحلق[هة]|حلق[هة])[\s._:-]*(\d{1,4})(?!\d)""")
    private val ordinals = listOf("الأول", "الثاني", "الثالث", "الرابع", "الخامس", "السادس", "السابع", "الثامن", "التاسع", "العاشر")
    private val ordinalSeason = Regex("""(?:الموسم|موسم)[\s._:-]+(الاول|${ordinals.joinToString("|")})(?=[\s._:-])""")
    private fun episodeNumbers(value: String): String {
        val digits = value.map { if (it in '٠'..'٩' || it in '۰'..'۹') it.digitToInt().digitToChar() else it }.joinToString("")
        return ordinalSeason.replace(digits) { match ->
            val number = ordinals.indexOf(match.groupValues[1].replace("الاول", "الأول")) + 1
            "الموسم $number"
        }
    }
    private val epStandaloneRe = Regex("""(?<![A-Za-z0-9])(?:Episode|EP|E)[\s._-]?(\d{1,4})(?![0-9pPkK])""", RegexOption.IGNORE_CASE)
    private val seasonOnlyRe = Regex("""(?<![A-Za-z0-9])(?:Season|S)[\s._-]?(\d{1,2})(?![0-9])""", RegexOption.IGNORE_CASE)
    private val specialRe = Regex("""(?<![A-Za-z0-9])(OVA|ONA|Special|SP)[\s._-]?(\d{1,2})?(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)

    // Technical tag extractors
    private val resolutionRe = Regex("""(?<![0-9])(2160p|1440p|1080p|720p|480p|360p|4K|8K)(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)
    private val yearRe = Regex("""(?<![0-9])((?:19|20)\d{2})(?![0-9])""")
    private val videoCodecRe = Regex("""(?<![A-Za-z0-9])(AV1|H\.?265|HEVC|x265|H\.?264|AVC|x264|VP9)(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)
    private val audioCodecRe = Regex("""(?<![A-Za-z0-9])(Atmos|EAC3|E-AC-3|DDP5\.1|DD\+|AC3|FLAC|AAC|Opus|DTS-HD|DTS)(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)
    private val sourceTypeRe = Regex("""(?<![A-Za-z0-9])(WEB-DL|WEBDL|WEBRip|BluRay|Blu-Ray|BDRip|REMUX|HDTV)(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)
    private val hdrRe = Regex("""(?<![A-Za-z0-9])(Dolby[\s._-]?Vision|DoVi|DV|HDR10\+|HDR10|HDR)(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)
    private val educationalHints = listOf("lecture", "lesson", "course", "chapter", "tutorial", "محاضرة", "درس", "شرح", "كورس", "مادة")
    private val donghuaHints = listOf("donghua", "fog hill", "wu shan", "wu geng", "soul land", "battle through", "renegade immortal", "swallowed star", "perfect world", "shrouding the heavens", "国漫", "动画")
    private val animeHints = listOf("anime", "subbed", "fansub", "ova", "ona", "bdrip", "10bit", "أنمي", "انمي")

    private val languagePatterns = listOf(
        "Arabic" to Regex("""(?<![A-Za-z])(Arabic|Arab|AR|مترجم|عربي)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
        "English" to Regex("""(?<![A-Za-z])(English|ENG)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
        "Dual Audio" to Regex("""Dual[\s._-]?Audio""", RegexOption.IGNORE_CASE),
        "Multi Audio" to Regex("""Multi[\s._-]?(?:Audio|Sub|Lang)""", RegexOption.IGNORE_CASE),
        "Chinese" to Regex("""(?<![A-Za-z])(Chinese|CHS|CHT|Mandarin)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
        "Japanese" to Regex("""(?<![A-Za-z])(Japanese|JPN)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    )

    fun parse(
        filename: String,
        hintSeries: String? = null,
        hintSeason: Int? = null,
        hintEpisode: Int? = null,
    ): ParsedMediaInfo {
        val deduped = FilenameResolver.deduplicateRepeatedExtensions(filename.trim())
        val dot = deduped.lastIndexOf('.')
        val ext = if (dot > 0 && dot < deduped.length - 1) {
            deduped.substring(dot + 1).lowercase(Locale.US).takeIf { it.length in 2..6 && it.all(Char::isLetterOrDigit) }
        } else null
        val stem = episodeNumbers(if (ext != null) deduped.substring(0, dot) else deduped)

        // Non-video shortcuts
        if (ext in archiveExts) {
            val clean = prettifyTitle(stem)
            return ParsedMediaInfo(clean, normalizeKey(clean), MediaContentType.ARCHIVE, container = ext)
        }
        if (ext in docExts) {
            val clean = prettifyTitle(stem)
            val isEdu = educationalHints.any { clean.lowercase(Locale.US).contains(it) }
            return ParsedMediaInfo(clean, normalizeKey(clean), if (isEdu) MediaContentType.EDUCATIONAL else MediaContentType.DOCUMENT, container = ext)
        }

        // Extract technical metadata
        val resolution = resolutionRe.find(stem)?.groupValues?.get(1)?.let {
            when (it.uppercase(Locale.US)) {
                "4K" -> "2160p"
                "8K" -> "4320p"
                else -> it.lowercase(Locale.US)
            }
        }
        val videoCodec = videoCodecRe.find(stem)?.groupValues?.get(1)?.let { normalizeVideoCodec(it) }
        val audioCodec = audioCodecRe.find(stem)?.groupValues?.get(1)?.let { normalizeAudioCodec(it) }
        val sourceType = sourceTypeRe.find(stem)?.groupValues?.get(1)?.let { normalizeSource(it) }
        val hdrTag = hdrRe.find(stem)?.groupValues?.get(1)?.let { normalizeHdr(it) }
        val languages = languagePatterns.mapNotNull { (label, re) -> if (re.containsMatchIn(stem)) label else null }

        // Extract Season / Episode / Special accurately
        var season = hintSeason
        var episode = hintEpisode
        var episodeEnd: Int? = null
        var isSpecial = false
        var specialKind: String? = null
        var titleCutoff = stem.length

        fun recordCutoff(start: Int) {
            if (start in 1 until titleCutoff) titleCutoff = start
        }

        val mMulti = sXeYMultiRe.find(stem)
        val mSE = sXeYRe.find(stem)
        val mX = xFormatRe.find(stem)
        val mWord = seasonEpisodeWordsRe.find(stem)
        val mArSE = arabicSeasonEpRe.find(stem)
        val mArE = arabicEpRe.find(stem)
        val mEp = epStandaloneRe.find(stem)
        val mSpec = specialRe.find(stem)

        when {
            mMulti != null -> {
                season = season ?: mMulti.groupValues[1].toIntOrNull()
                episode = episode ?: mMulti.groupValues[2].toIntOrNull()
                episodeEnd = mMulti.groupValues[3].toIntOrNull()
                recordCutoff(mMulti.range.first)
            }
            mSE != null -> {
                season = season ?: mSE.groupValues[1].toIntOrNull()
                episode = episode ?: mSE.groupValues[2].toIntOrNull()
                recordCutoff(mSE.range.first)
            }
            mWord != null -> {
                season = season ?: mWord.groupValues[1].toIntOrNull()
                episode = episode ?: mWord.groupValues[2].toIntOrNull()
                recordCutoff(mWord.range.first)
            }
            mArSE != null -> {
                season = season ?: mArSE.groupValues[1].toIntOrNull()
                episode = episode ?: mArSE.groupValues[2].toIntOrNull()
                recordCutoff(mArSE.range.first)
            }
            mX != null -> {
                season = season ?: mX.groupValues[1].toIntOrNull()
                episode = episode ?: mX.groupValues[2].toIntOrNull()
                recordCutoff(mX.range.first)
            }
            mSpec != null -> {
                isSpecial = true
                val spType = mSpec.groupValues[1].uppercase(Locale.US)
                val spNum = mSpec.groupValues[2].toIntOrNull()
                specialKind = if (spNum != null) "$spType %02d".format(Locale.US, spNum) else spType
                season = season ?: 0
                episode = episode ?: spNum
                recordCutoff(mSpec.range.first)
            }
            mArE != null -> {
                episode = episode ?: mArE.groupValues[1].toIntOrNull()
                recordCutoff(mArE.range.first)
            }
            mEp != null -> {
                episode = episode ?: mEp.groupValues[1].toIntOrNull()
                recordCutoff(mEp.range.first)
            }
        }

        if (season == null) {
            seasonOnlyRe.find(stem)?.let { m ->
                season = m.groupValues[1].toIntOrNull()
                recordCutoff(m.range.first)
            }
        }
        // Default Season 1 when episode number exists without explicit season (and not special)
        if (episode != null && season == null && !isSpecial) {
            season = 1
        }

        // Year extraction (avoid confusing 2160 in 2160p)
        val yearMatch = yearRe.findAll(stem).firstOrNull { m ->
            val y = m.groupValues[1].toIntOrNull() ?: 0
            y in 1920..2035 && m.range.first > 0
        }
        val year = yearMatch?.groupValues?.get(1)?.toIntOrNull()
        yearMatch?.let { recordCutoff(it.range.first) }

        // Also cut title before technical metadata tokens if they appeared earlier
        listOfNotNull(
            resolutionRe.find(stem)?.range?.first,
            videoCodecRe.find(stem)?.range?.first,
            sourceTypeRe.find(stem)?.range?.first,
        ).forEach { recordCutoff(it) }

        // Extract release / localization tag (e.g. `AMS` at the end or `[SubGroup]` at start/end)
        val releaseTag = extractReleaseTag(stem, titleCutoff, resolution, videoCodec, audioCodec, sourceType, hdrTag, languages)

        // Clean Series / Movie Title
        val rawTitle = hintSeries?.takeIf { it.isNotBlank() } ?: stem.substring(0, titleCutoff)
        val cleanTitle = prettifyTitle(rawTitle).ifBlank { prettifyTitle(stem) }

        val lowFull = "$cleanTitle $stem".lowercase(Locale.US)
        val contentType = when {
            isSpecial -> MediaContentType.SPECIAL
            educationalHints.any { lowFull.contains(it) } -> MediaContentType.EDUCATIONAL
            donghuaHints.any { lowFull.contains(it) } -> MediaContentType.DONGHUA
            (season != null || episode != null) && animeHints.any { lowFull.contains(it) } -> MediaContentType.ANIME
            season != null || episode != null -> MediaContentType.SERIES
            ext in videoExts && (year != null || resolution != null || sourceType != null) -> MediaContentType.MOVIE
            ext in videoExts -> MediaContentType.MOVIE
            else -> MediaContentType.GENERAL
        }

        return ParsedMediaInfo(
            title = cleanTitle,
            normalizedSeriesKey = normalizeKey(cleanTitle),
            contentType = contentType,
            season = season,
            episode = episode,
            episodeEnd = episodeEnd,
            isSpecial = isSpecial,
            specialKind = specialKind,
            year = year,
            resolution = resolution,
            videoCodec = videoCodec,
            audioCodec = audioCodec,
            sourceType = sourceType,
            hdrTag = hdrTag,
            languageLabels = languages,
            releaseTag = releaseTag,
            container = ext,
            inferredFromFilename = true,
        )
    }

    private fun extractReleaseTag(
        stem: String,
        titleCutoff: Int,
        resolution: String?,
        videoCodec: String?,
        audioCodec: String?,
        sourceType: String?,
        hdrTag: String?,
        languages: List<String>,
    ): String? {
        // Leading fansub bracket e.g. `[SubsPlease] Title - 01`
        val leadBracket = Regex("""^\[([A-Za-z0-9._-]{2,24})\]""").find(stem)?.groupValues?.get(1)
        if (!leadBracket.isNullOrBlank()) return leadBracket

        // Trailing hyphen tag or final non-tech token after metadata cutoff (e.g. `...Arabic.AMS`)
        if (titleCutoff < stem.length) {
            val tail = stem.substring(titleCutoff)
            val knownTech = setOf(
                "10bit", "8bit", "sub", "subs", "subbed", "dub", "dubbed", "uncensored",
                "multi", "dual", "audio", "arabic", "english", "chinese", "japanese",
                "web", "dl", "rip", "bluray", "remux", "hdtv", "hdr", "hdr10", "dv",
                "av1", "hevc", "avc", "x264", "x265", "h264", "h265", "vp9",
                "aac", "ac3", "eac3", "flac", "atmos", "dts", "opus",
            )
            val tokens = tail.split('.', '_', '-', ' ', '[', ']', '(', ')')
                .map { it.trim() }
                .filter { it.length in 2..20 && it.any(Char::isLetter) }
            val last = tokens.lastOrNull()
            if (last != null) {
                val low = last.lowercase(Locale.US)
                if (low !in knownTech &&
                    !resolutionRe.matches(last) &&
                    !sXeYRe.matches(last) &&
                    !epStandaloneRe.matches(last) &&
                    low != resolution?.lowercase(Locale.US) &&
                    low != videoCodec?.lowercase(Locale.US) &&
                    low != audioCodec?.lowercase(Locale.US) &&
                    low != sourceType?.lowercase(Locale.US) &&
                    low != hdrTag?.lowercase(Locale.US) &&
                    languages.none { it.equals(last, ignoreCase = true) }
                ) {
                    return last
                }
            }
        }
        return null
    }

    fun prettifyTitle(raw: String): String {
        var s = raw
            .replace(Regex("""^\[[^\]]{1,30}\]\s*"""), "") // strip leading fansub tag
            .replace(Regex("""\([^)]*\)$"""), "")
            .replace('.', ' ')
            .replace('_', ' ')
            .replace(Regex("""\s*[-–—]+\s*$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '-', '_', '.', '[', ']', '(', ')')
        if (s.isBlank()) s = raw.replace('.', ' ').replace('_', ' ').trim()
        return s
    }

    fun normalizeKey(title: String): String =
        title.lowercase(Locale.ROOT)
            .replace(Regex("""[\p{Punct}\s]+"""), " ")
            .trim()

    private fun normalizeVideoCodec(raw: String): String = when (raw.uppercase(Locale.US).replace(".", "")) {
        "AV1" -> "AV1"
        "HEVC", "H265", "X265" -> "H.265/HEVC"
        "AVC", "H264", "X264" -> "H.264/AVC"
        "VP9" -> "VP9"
        else -> raw.uppercase(Locale.US)
    }

    private fun normalizeAudioCodec(raw: String): String = when (raw.uppercase(Locale.US)) {
        "E-AC-3", "EAC3", "DDP5.1", "DD+" -> "EAC3"
        "AC3" -> "AC3"
        "ATMOS" -> "Atmos"
        "FLAC" -> "FLAC"
        "AAC" -> "AAC"
        "OPUS" -> "Opus"
        else -> raw.uppercase(Locale.US)
    }

    private fun normalizeSource(raw: String): String = when (raw.uppercase(Locale.US).replace("-", "")) {
        "WEBDL" -> "WEB-DL"
        "WEBRIP" -> "WEBRip"
        "BLURAY" -> "BluRay"
        "BDRIP" -> "BDRip"
        "REMUX" -> "REMUX"
        else -> raw
    }

    private fun normalizeHdr(raw: String): String = when {
        raw.contains("Vision", true) || raw.equals("DV", true) || raw.equals("DoVi", true) -> "Dolby Vision"
        raw.contains("10+", true) -> "HDR10+"
        raw.contains("10", true) -> "HDR10"
        else -> "HDR"
    }
}
