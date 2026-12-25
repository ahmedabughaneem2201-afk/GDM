package com.abdallahaler.admglass.engine

import java.net.URI

data class ParsedBatchResult(
    val validUrls: List<String>,
    val duplicateCount: Int,
    val invalidTokens: List<String>,
)

/**
 * Extracts HTTP/HTTPS links from multi-line text, WhatsApp/Telegram messages, Markdown,
 * TXT/M3U files, or pattern ranges like `https://example.com/file_[001-010].pdf`.
 * Safely strips trailing punctuation without corrupting query parameters or signed URLs.
 */
object MultiUrlParser {
    private val urlPattern = Regex("""https?://[^\s<>"'`\u200E\u200F]+""", RegexOption.IGNORE_CASE)
    private val rangePattern = Regex("""\[(\d+)-(\d+)]""")
    private const val MAX_PATTERN_EXPANSION = 200

    fun parseText(raw: String): ParsedBatchResult {
        val seen = LinkedHashSet<String>()
        var duplicates = 0
        val invalid = mutableListOf<String>()

        for (match in urlPattern.findAll(raw)) {
            val cleaned = trimSurroundingPunctuation(match.value)
            val expanded = expandPattern(cleaned)
            for (candidate in expanded) {
                val uri = runCatching { URI(candidate) }.getOrNull()
                if (uri == null || uri.host.isNullOrBlank() || !uri.userInfo.isNullOrEmpty()) {
                    invalid += candidate
                } else {
                    if (!seen.add(candidate)) duplicates++
                }
            }
        }
        return ParsedBatchResult(seen.toList(), duplicates, invalid)
    }

    /** Expands `https://host/file_[001-005].pdf` into numbered URLs (capped at 200). */
    fun expandPattern(url: String): List<String> {
        val m = rangePattern.find(url) ?: return listOf(url)
        val startStr = m.groupValues[1]
        val endStr = m.groupValues[2]
        val start = startStr.toIntOrNull() ?: return listOf(url)
        val end = endStr.toIntOrNull() ?: return listOf(url)
        if (end < start || (end - start + 1) > MAX_PATTERN_EXPANSION) return listOf(url)
        val pad = startStr.length
        return (start..end).map { n ->
            val num = n.toString().padStart(pad, '0')
            url.replaceRange(m.range, num)
        }
    }

    private fun trimSurroundingPunctuation(token: String): String {
        var s = token.trim()
        while (s.isNotEmpty() && s.last() in charArrayOf('.', ',', ';', '!', '?', ')', ']', '}', '،', '؛')) {
            // Keep ')' if balanced inside the URL (e.g. Wikipedia links)
            if (s.last() == ')' && s.count { it == '(' } >= s.count { it == ')' }) break
            s = s.dropLast(1)
        }
        return s
    }
}
