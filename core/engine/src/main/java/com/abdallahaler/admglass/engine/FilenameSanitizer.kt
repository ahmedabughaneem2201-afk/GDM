package com.abdallahaler.admglass.engine

import java.text.BreakIterator
import java.text.Normalizer
import java.util.Locale

/**
 * Unicode-safe, Arabic-preserving filename sanitizer and collision resolver.
 * Preserves Arabic letters, tashkeel, spaces, and valid punctuation while enforcing
 * UTF-8 byte limits on grapheme cluster boundaries and preventing path traversal or double extensions.
 */
object FilenameSanitizer {
    private val illegalChars = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val multiSpace = Regex("\\s+")
    private val reservedNames = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    )

    /**
     * Produces a safe filename with [extension] (without leading dot), leaving room for
     * collision suffixes and temporary `.part` suffixes within Android's 255-byte limit.
     */
    fun sanitize(
        rawTitle: String,
        extension: String? = null,
        maxStemBytes: Int = 180,
    ): String {
        val normalized = Normalizer.normalize(rawTitle.trim(), Normalizer.Form.NFC)
        val cleanExt = extension?.trim()?.trimStart('.')?.lowercase(Locale.US)
            ?.replace(Regex("[^a-z0-9]"), "")
            ?.take(10)
            ?.ifBlank { null }

        // Strip illegal chars & collapse whitespace without stripping Arabic or Unicode
        var stem = illegalChars.replace(normalized, " ")
            .replace("..", ".")
            .let { multiSpace.replace(it, " ") }
            .trim(' ', '.', '-')

        // Strip broken trailing numeric suffixes attached to container extensions (e.g. "clip.mp4_1210416" -> "clip" or "clip.mp4")
        stem = stem.replace(Regex("\\.(mp4|mkv|webm|mov|m4a|mp3|pdf|zip)_\\d+$", RegexOption.IGNORE_CASE)) { m ->
            if (cleanExt != null) "" else ".${m.groupValues[1].lowercase(Locale.US)}"
        }
        // Normalize inline manifest double-extensions even when extension parameter is null (e.g. "master.m3u8.mp4" -> "master.mp4")
        stem = stem.replace(Regex("\\.(m3u8|mpd|m4s)\\.(mp4|mkv|webm|m4a|mp3|ts)$", RegexOption.IGNORE_CASE)) { m ->
            ".${m.groupValues[2].lowercase(Locale.US)}"
        }

        // Avoid double extension (e.g. "video.mp4" + ext "mp4" -> "video.mp4")
        if (cleanExt != null && stem.lowercase(Locale.US).endsWith(".$cleanExt")) {
            stem = stem.dropLast(cleanExt.length + 1).trim(' ', '.')
        }
        // Prevent manifest double-extensions when saving muxed video (e.g. "master.m3u8" + "mp4" -> "master.mp4")
        if (cleanExt != null && cleanExt in setOf("mp4", "mkv", "webm", "m4a", "mp3", "ts")) {
            for (manifestExt in listOf(".m3u8", ".mpd", ".m4s")) {
                if (stem.lowercase(Locale.US).endsWith(manifestExt)) {
                    stem = stem.dropLast(manifestExt.length).trim(' ', '.')
                }
            }
        }
        // Never allow ".part" or ".ytdl" as final extension
        if (stem.lowercase(Locale.US).endsWith(".part")) {
            stem = stem.dropLast(5).trim(' ', '.')
        }
        if (stem.lowercase(Locale.US).endsWith(".ytdl")) {
            stem = stem.dropLast(5).trim(' ', '.')
        }

        if (stem.isBlank() || stem.uppercase(Locale.US) in reservedNames) {
            stem = "download"
        }

        stem = truncateUtf8GraphemeSafe(stem, maxStemBytes).trim(' ', '.')
        if (stem.isBlank()) stem = "download"

        return if (cleanExt != null) "$stem.$cleanExt" else stem
    }

    /** Truncates [text] to at most [maxBytes] UTF-8 bytes without splitting any Unicode grapheme cluster. */
    fun truncateUtf8GraphemeSafe(text: String, maxBytes: Int): String {
        if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return text
        val iter = BreakIterator.getCharacterInstance(Locale.ROOT)
        iter.setText(text)
        var end = 0
        var next = iter.next()
        while (next != BreakIterator.DONE) {
            val candidate = text.substring(0, next)
            if (candidate.toByteArray(Charsets.UTF_8).size > maxBytes) break
            end = next
            next = iter.next()
        }
        return if (end > 0) text.substring(0, end) else text.take(32)
    }

    /** Generates a collision-free numbered name like `Video (2).mp4`, `Video (3).mp4`. */
    fun nextAvailableName(desired: String, existingNames: Set<String>): String {
        val lowerExisting = existingNames.map { it.lowercase(Locale.ROOT) }.toSet()
        if (desired.lowercase(Locale.ROOT) !in lowerExisting) return desired
        val dot = desired.lastIndexOf('.')
        val stem = if (dot > 0) desired.substring(0, dot) else desired
        val ext = if (dot > 0) desired.substring(dot) else ""
        var index = 2
        while (true) {
            val candidate = "$stem ($index)$ext"
            if (candidate.lowercase(Locale.ROOT) !in lowerExisting) return candidate
            index++
        }
    }
}
