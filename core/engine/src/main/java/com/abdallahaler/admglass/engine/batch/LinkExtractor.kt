package com.abdallahaler.admglass.engine.batch

import com.abdallahaler.admglass.engine.MultiUrlParser
import java.net.URI

enum class ImportSourceFormat {
    PLAIN_TEXT,
    JSON_LIST,
    CSV_TABLE,
    MIXED_TEXT,
}

/**
 * Single extracted link entry BEFORE filename/media/server analysis.
 * Keeps `rawUrl` completely intact (no truncation, no token stripping!).
 */
data class ExtractedLink(
    val index: Int,
    val rawUrl: String,
    val hintFilename: String? = null,
    val hintSeries: String? = null,
    val hintSeason: Int? = null,
    val hintEpisode: Int? = null,
    val contextLine: String? = null,
)

data class LinkExtractionReport(
    val format: ImportSourceFormat,
    val entries: List<ExtractedLink>,
    val exactUrlDuplicatesCollapsed: Int,
    val invalidTokens: List<String>,
)

/**
 * High-throughput Smart Batch Link Extractor (Section 1):
 * - Supports plain TXT (100s–1000s+ links), mixed clipboard/chat text, JSON lists, and CSV tables.
 * - Preserves ultra-long signed CDN URLs verbatim (never truncates or drops query tokens).
 * - Handles UTF-8 BOM, Arabic/Chinese/English text, empty lines, and `[001-010]` range expansion.
 * - Extracts adjacent manual filename hints when provided alongside URLs.
 */
object LinkExtractor {
    private val urlRegex = Regex("""https?://[^\s<>"'`\u200E\u200F]+""", RegexOption.IGNORE_CASE)

    fun extract(rawInput: String, fileExtensionHint: String? = null): LinkExtractionReport {
        val cleaned = rawInput.removePrefix("\uFEFF")
        val trimmed = cleaned.trim()
        if (trimmed.isEmpty()) {
            return LinkExtractionReport(ImportSourceFormat.PLAIN_TEXT, emptyList(), 0, emptyList())
        }

        val ext = fileExtensionHint?.lowercase()?.trimStart('.')
        if (ext == "json" || (ext == null && (trimmed.startsWith("[") || trimmed.startsWith("{")))) {
            extractJson(trimmed)?.let { return it }
        }
        if (ext == "csv" || (ext == null && looksLikeCsv(trimmed))) {
            extractCsv(trimmed)?.let { return it }
        }
        return extractMixedOrPlainText(cleaned)
    }

    private fun looksLikeCsv(text: String): Boolean {
        val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() }?.lowercase() ?: return false
        return firstLine.contains(',') && (firstLine.contains("url") || firstLine.contains("link")) && !firstLine.contains("http://") && !firstLine.contains("https://")
    }

    private fun extractMixedOrPlainText(text: String): LinkExtractionReport {
        val entries = mutableListOf<ExtractedLink>()
        val seenExact = HashSet<String>()
        var exactDupes = 0
        val invalid = mutableListOf<String>()
        var hadNonUrlText = false
        var idx = 0

        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach

            val matches = urlRegex.findAll(line).toList()
            if (matches.isEmpty()) {
                hadNonUrlText = true
                return@forEach
            }

            // If the entire line is a single URL whose `filename=` query param contains literal unencoded spaces
            // (e.g. `https://cdn.example/dl/UUID?token=abc&filename=Fog Hill S01E01.mkv`), preserve the full URL cleanly.
            val singleLineWithQuerySpaces = matches.size == 1 &&
                matches[0].range.first == 0 &&
                matches[0].range.last < line.length - 1 &&
                matches[0].value.contains("filename=", ignoreCase = true) &&
                !line.substring(matches[0].range.last + 1).trimStart().startsWith("|") &&
                !line.substring(matches[0].range.last + 1).trimStart().startsWith("-") &&
                !line.substring(matches[0].range.last + 1).trimStart().startsWith("http", ignoreCase = true)

            val effectiveMatches = if (singleLineWithQuerySpaces) {
                listOf(line.replace(" ", "%20"))
            } else {
                matches.map { it.value }
            }

            // Optional manual filename hint on the same line (e.g. "Episode 01.mkv | https://..." or "My Video - https://...")
            val lineHint = if (!singleLineWithQuerySpaces && matches.size == 1) {
                val before = line.substring(0, matches[0].range.first)
                    .trim(' ', '\t', '-', '|', ':', '•', '–', '—', '[', ']', '(', ')')
                val after = line.substring(matches[0].range.last + 1)
                    .trim(' ', '\t', '-', '|', ':', '•', '–', '—')
                when {
                    before.length in 2..180 && !before.startsWith("http", true) -> before
                    after.length in 2..180 && !after.startsWith("http", true) -> after
                    else -> null
                }
            } else if (!singleLineWithQuerySpaces) {
                hadNonUrlText = true
                null
            } else null
            if (lineHint != null) hadNonUrlText = true

            for (rawMatch in effectiveMatches) {
                val cleanedUrl = trimTrailingPunctuation(rawMatch)
                val expanded = MultiUrlParser.expandPattern(cleanedUrl)
                for (candidate in expanded) {
                    if (!isValidHttpUrl(candidate)) {
                        invalid += candidate
                        continue
                    }
                    if (!seenExact.add(candidate)) {
                        exactDupes++
                        continue
                    }
                    entries += ExtractedLink(
                        index = idx++,
                        rawUrl = candidate,
                        hintFilename = if (expanded.size == 1) lineHint else null,
                        contextLine = line.take(260),
                    )
                }
            }
        }

        val fmt = if (hadNonUrlText) ImportSourceFormat.MIXED_TEXT else ImportSourceFormat.PLAIN_TEXT
        return LinkExtractionReport(fmt, entries, exactDupes, invalid)
    }

    /** Lightweight zero-dependency JSON list/object extractor supporting strings & structured download objects. */
    private fun extractJson(text: String): LinkExtractionReport? {
        // Parse structured objects `{ ... "url": "..." ... }` or flat string arrays `["https://...", ...]`
        val entries = mutableListOf<ExtractedLink>()
        val seenExact = HashSet<String>()
        var dupes = 0
        val invalid = mutableListOf<String>()
        var idx = 0

        val objRegex = Regex("""\{[^{}]*"(?:url|link|href|download_url|downloadUrl)"\s*:\s*"((?:\\.|[^"\\])+)"[^{}]*\}""", RegexOption.IGNORE_CASE)
        val objMatches = objRegex.findAll(text).toList()
        if (objMatches.isNotEmpty()) {
            val nameRe = Regex(""""(?:filename|fileName|file_name|name|title)"\s*:\s*"((?:\\.|[^"\\])+)"""", RegexOption.IGNORE_CASE)
            val seriesRe = Regex(""""(?:series|show|seriesTitle|series_title)"\s*:\s*"((?:\\.|[^"\\])+)"""", RegexOption.IGNORE_CASE)
            val seasonRe = Regex(""""season"\s*:\s*(\d+)""", RegexOption.IGNORE_CASE)
            val epRe = Regex(""""episode"\s*:\s*(\d+)""", RegexOption.IGNORE_CASE)

            for (m in objMatches) {
                val block = m.value
                val url = unescapeJsonString(m.groupValues[1]).trim()
                if (!isValidHttpUrl(url)) {
                    invalid += url
                    continue
                }
                if (!seenExact.add(url)) {
                    dupes++
                    continue
                }
                val hintName = nameRe.find(block)?.groupValues?.get(1)?.let(::unescapeJsonString)?.trim()?.ifBlank { null }
                val hintSeries = seriesRe.find(block)?.groupValues?.get(1)?.let(::unescapeJsonString)?.trim()?.ifBlank { null }
                val hintSeason = seasonRe.find(block)?.groupValues?.get(1)?.toIntOrNull()
                val hintEpisode = epRe.find(block)?.groupValues?.get(1)?.toIntOrNull()
                entries += ExtractedLink(idx++, url, hintName, hintSeries, hintSeason, hintEpisode)
            }
            return LinkExtractionReport(ImportSourceFormat.JSON_LIST, entries, dupes, invalid)
        }

        // Fallback: JSON array of quoted URL strings
        val strRegex = Regex(""""((?:https?:\\/\\/|https?://)(?:\\.|[^"\\])+)"""", RegexOption.IGNORE_CASE)
        val strMatches = strRegex.findAll(text).toList()
        if (strMatches.isEmpty()) return null
        for (m in strMatches) {
            val url = unescapeJsonString(m.groupValues[1]).trim()
            if (!isValidHttpUrl(url)) {
                invalid += url
                continue
            }
            if (!seenExact.add(url)) {
                dupes++
                continue
            }
            entries += ExtractedLink(idx++, url)
        }
        return LinkExtractionReport(ImportSourceFormat.JSON_LIST, entries, dupes, invalid)
    }

    private fun extractCsv(text: String): LinkExtractionReport? {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.size < 2) return null
        val header = parseCsvRow(lines.first()).map { it.trim().lowercase() }
        val urlCol = header.indexOfFirst { it in setOf("url", "link", "href", "download_url", "downloadurl") }
        if (urlCol < 0) return null
        val nameCol = header.indexOfFirst { it in setOf("filename", "file_name", "name", "title") }
        val seriesCol = header.indexOfFirst { it in setOf("series", "show", "series_title") }
        val seasonCol = header.indexOfFirst { it == "season" }
        val epCol = header.indexOfFirst { it in setOf("episode", "ep") }

        val entries = mutableListOf<ExtractedLink>()
        val seenExact = HashSet<String>()
        var dupes = 0
        val invalid = mutableListOf<String>()
        var idx = 0

        for (i in 1 until lines.size) {
            val cols = parseCsvRow(lines[i])
            val url = cols.getOrNull(urlCol)?.trim().orEmpty()
            if (url.isEmpty()) continue
            if (!isValidHttpUrl(url)) {
                invalid += url
                continue
            }
            if (!seenExact.add(url)) {
                dupes++
                continue
            }
            entries += ExtractedLink(
                index = idx++,
                rawUrl = url,
                hintFilename = nameCol.takeIf { it >= 0 }?.let { cols.getOrNull(it)?.trim()?.ifBlank { null } },
                hintSeries = seriesCol.takeIf { it >= 0 }?.let { cols.getOrNull(it)?.trim()?.ifBlank { null } },
                hintSeason = seasonCol.takeIf { it >= 0 }?.let { cols.getOrNull(it)?.trim()?.toIntOrNull() },
                hintEpisode = epCol.takeIf { it >= 0 }?.let { cols.getOrNull(it)?.trim()?.toIntOrNull() },
            )
        }
        return LinkExtractionReport(ImportSourceFormat.CSV_TABLE, entries, dupes, invalid)
    }

    internal fun parseCsvRow(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
                    sb.append('"'); i++
                }
                c == '"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> {
                    out += sb.toString(); sb.setLength(0)
                }
                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString()
        return out
    }

    private fun unescapeJsonString(raw: String): String =
        raw.replace("\\/", "/")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
            .replace("\\u0026", "&")
            .replace("\\u003d", "=")
            .replace("\\u003f", "?")

    private fun isValidHttpUrl(url: String): Boolean {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return false
        val uri = runCatching { URI(url) }.getOrNull() ?: runCatching {
            val escaped = url.replace(" ", "%20").replace("[", "%5B").replace("]", "%5D").replace("|", "%7C").replace("{", "%7B").replace("}", "%7D")
            URI(escaped)
        }.getOrNull() ?: return false
        return !uri.host.isNullOrBlank() && uri.userInfo.isNullOrEmpty()
    }

    private fun trimTrailingPunctuation(token: String): String {
        var s = token.trim()
        while (s.isNotEmpty() && s.last() in charArrayOf('.', ',', ';', '!', '?', ')', ']', '}', '،', '؛')) {
            if (s.last() == ')' && s.count { it == '(' } >= s.count { it == ')' }) break
            if (s.last() == ']' && s.count { it == '[' } >= s.count { it == ']' }) break
            s = s.dropLast(1)
        }
        return s
    }
}
