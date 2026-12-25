package com.abdallahaler.admglass.downloads

import java.util.Locale

object Formatters {
    /**
     * False = Decimal SI (1 MB = 1,000,000 B, matches Android Files app).
     * True = Binary IEC (1 MiB = 1,048,576 B).
     */
    @Volatile var useBinaryUnits: Boolean = false

    fun bytes(value: Long, binary: Boolean = useBinaryUnits): String = ltr(bytesRaw(value, binary))

    /** Unwrapped ASCII/SI or IEC byte string (used inside composite BiDi-isolated expressions). */
    fun bytesRaw(value: Long, binary: Boolean = useBinaryUnits): String {
        val safe = value.coerceAtLeast(0L)
        val base = if (binary) 1024.0 else 1000.0
        val units = if (binary) arrayOf("KiB", "MiB", "GiB", "TiB") else arrayOf("KB", "MB", "GB", "TB")
        if (safe < base.toLong()) return "$safe B"
        var v = safe.toDouble()
        var i = -1
        while (v >= base && i < units.lastIndex) {
            v /= base
            i++
        }
        return String.format(Locale.US, if (v >= 100) "%.0f %s" else "%.1f %s", v, units[i])
    }

    /**
     * BiDi-safe `downloaded / total` formatter wrapped in a SINGLE LTR isolate so Arabic RTL
     * NEVER reverses the order of downloaded bytes vs total file size!
     */
    fun sizeFraction(done: Long, total: Long?, unknownLabel: String = "?"): String {
        val doneStr = bytesRaw(done)
        return if (total != null && total > 0L) {
            ltr("$doneStr / ${bytesRaw(total)}")
        } else {
            ltr("$doneStr / $unknownLabel")
        }
    }

    /** BiDi-safe `done / total` integer ratio (e.g. `3 / 7`). */
    fun countFraction(done: Int, total: Int): String = ltr(String.format(Locale.US, "%d / %d", done, total))

    /** Clear Western digits integer formatting (never produces garbled/mixed numerals). */
    fun count(value: Int, pad2: Boolean = false): String =
        ltr(if (pad2) String.format(Locale.US, "%02d", value) else String.format(Locale.US, "%d", value))

    /** Honest percentage formatter (never displays 100% unless truly >= 99.95% or completed). */
    fun percent(fraction0to1: Float): String {
        val clamped = fraction0to1.coerceIn(0f, 1f) * 100f
        val text = when {
            clamped <= 0f -> "0%"
            clamped < 1f -> String.format(Locale.US, "%.1f%%", clamped)
            clamped >= 99.95f -> "100%"
            else -> String.format(Locale.US, "%d%%", clamped.toInt())
        }
        return ltr(text)
    }

    /** Keeps Latin filenames, extensions, and codecs reading LTR cleanly inside Arabic RTL layouts. */
    fun filenameLtr(name: String): String {
        val hasArabic = name.any { it in '\u0600'..'\u06FF' || it in '\u0750'..'\u077F' }
        return if (hasArabic) name else ltr(name)
    }

    fun speed(bytesPerSec: Double, binary: Boolean = useBinaryUnits): String {
        if (bytesPerSec < 1.0) return ltr("0 B/s")
        val raw = bytesRaw(bytesPerSec.toLong(), binary)
        return ltr("$raw/s")
    }

    fun eta(seconds: Long?): String {
        if (seconds == null || seconds < 0) return "--"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return ltr(
            when {
                h > 0 -> String.format(Locale.US, "%dh %02dm", h, m)
                m > 0 -> String.format(Locale.US, "%dm %02ds", m, s)
                else -> String.format(Locale.US, "%ds", s)
            }
        )
    }

    /** Wraps technical LTR values (sizes, speeds, codecs, URLs) in Unicode LRI..PDI isolates for clean Arabic RTL. */
    fun ltr(text: String): String = "\u2066$text\u2069"
}
