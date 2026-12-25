package com.abdallahaler.admglass.engine.batch

import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Lightweight Real Container Track Inspector for MKV (EBML/Matroska) & MP4 (ISO BMFF) (Section 9):
 * - Extracts actual verified VIDEO, AUDIO, and embedded SUBTITLE tracks (codec, ISO language, title, default flag).
 * - Works on bounded pre-download Range buffers (e.g. first 256 KiB when server supports 206) AND local completed files.
 * - NEVER treats the word `Arabic` in a filename as verified subtitle evidence: if tracks cannot be parsed
 *   before download, returns `TrackVerificationStatus.NOT_VERIFIED` / `UNAVAILABLE` honestly.
 */
object MediaTrackInspector {
    private const val MAX_PRE_DOWNLOAD_PROBE_BYTES = 262_144 // 256 KiB bounded header read

    suspend fun inspectRemotePreDownload(
        rawUrl: String,
        containerHint: String?,
        resumeCapability: ResumeCapability,
        inspector: LinkInspector,
    ): VerifiedTrackSummary {
        val ext = containerHint?.lowercase(Locale.US)
        if (ext !in setOf("mkv", "webm", "mp4", "m4v", "mov")) {
            return VerifiedTrackSummary(TrackVerificationStatus.NOT_VERIFIED, ext)
        }
        if (resumeCapability != ResumeCapability.CONFIRMED_206) {
            return VerifiedTrackSummary(TrackVerificationStatus.UNAVAILABLE, ext)
        }
        val bytes = inspector.fetchBoundedRangePrefix(rawUrl, MAX_PRE_DOWNLOAD_PROBE_BYTES)
            ?: return VerifiedTrackSummary(TrackVerificationStatus.UNAVAILABLE, ext)
        val parsed = inspectBytes(bytes)
        return if (parsed.isNotEmpty()) {
            VerifiedTrackSummary(TrackVerificationStatus.VERIFIED_PRE_DOWNLOAD, ext, parsed)
        } else {
            // e.g. MP4 with `moov` atom at end of file -> honestly mark UNAVAILABLE until file completes
            VerifiedTrackSummary(TrackVerificationStatus.UNAVAILABLE, ext)
        }
    }

    fun inspectLocalFile(file: File): VerifiedTrackSummary {
        if (!file.exists() || !file.isFile || file.length() < 32L) {
            return VerifiedTrackSummary(TrackVerificationStatus.NOT_VERIFIED)
        }
        val ext = file.extension.lowercase(Locale.US).ifBlank { null }
        val headSize = minOf(file.length(), 512L * 1024L).toInt()
        val head = ByteArray(headSize)
        runCatching {
            RandomAccessFile(file, "r").use { raf ->
                raf.readFully(head)
                val headTracks = inspectBytes(head)
                if (headTracks.isNotEmpty()) {
                    return VerifiedTrackSummary(TrackVerificationStatus.VERIFIED_LOCAL_FILE, ext, headTracks)
                }
                // For MP4 where `moov` is located at the end of the file, inspect last 512 KiB
                if (file.length() > headSize) {
                    val tailSize = minOf(file.length(), 512L * 1024L).toInt()
                    val tail = ByteArray(tailSize)
                    raf.seek(file.length() - tailSize)
                    raf.readFully(tail)
                    val moovOffset = findFourCc(tail, "moov")
                    if (moovOffset >= 4) {
                        val slice = tail.copyOfRange(moovOffset - 4, tail.size)
                        val tailTracks = parseMp4Moov(slice, 0, slice.size)
                        if (tailTracks.isNotEmpty()) {
                            return VerifiedTrackSummary(TrackVerificationStatus.VERIFIED_LOCAL_FILE, ext, tailTracks)
                        }
                    }
                }
            }
        }
        return VerifiedTrackSummary(TrackVerificationStatus.NOT_VERIFIED, ext)
    }

    /** Parses MKV/WebM (EBML magic `1A 45 DF A3`) or MP4 (`ftyp`/`moov`) directly from raw bytes. */
    fun inspectBytes(data: ByteArray): List<MediaTrackInfo> {
        if (data.size < 12) return emptyList()
        // Matroska / WebM EBML header: 0x1A 0x45 0xDF 0xA3
        if (data[0] == 0x1A.toByte() && data[1] == 0x45.toByte() && data[2] == 0xDF.toByte() && data[3] == 0xA3.toByte()) {
            return parseMatroskaTracks(data)
        }
        // MP4 / ISO BMFF (`ftyp` at offset 4, or direct `moov` atom)
        if (matchesFourCc(data, 4, "ftyp") || matchesFourCc(data, 4, "moov") || matchesFourCc(data, 4, "free")) {
            return parseMp4Bytes(data)
        }
        return emptyList()
    }

    // ── Matroska / EBML Tracks Parser ─────────────────────────────────────────
    // Element IDs:
    //   Tracks = 0x1654AE6B, TrackEntry = 0xAE
    //   TrackType = 0x83 (1=video, 2=audio, 17=subtitle)
    //   FlagDefault = 0x88, CodecID = 0x86, Name = 0x536E
    //   Language = 0x22B59C, LanguageIETF = 0x22B59D

    private fun parseMatroskaTracks(data: ByteArray): List<MediaTrackInfo> {
        // Locate `Tracks` element ID `16 54 AE 6B`
        val tracksIdPos = findBytes(data, byteArrayOf(0x16, 0x54, 0xAE.toByte(), 0x6B))
        if (tracksIdPos < 0) return emptyList()
        val sizePos = tracksIdPos + 4
        val (tracksSize, sizeLen) = readEbmlVintSize(data, sizePos) ?: return emptyList()
        val start = sizePos + sizeLen
        val end = if (tracksSize < 0) data.size else minOf(data.size.toLong(), start + tracksSize).toInt()

        val out = mutableListOf<MediaTrackInfo>()
        var pos = start
        while (pos < end - 2) {
            val (elId, idLen) = readEbmlId(data, pos) ?: break
            pos += idLen
            val (elSize, elSizeLen) = readEbmlVintSize(data, pos) ?: break
            pos += elSizeLen
            val payloadEnd = if (elSize < 0) end else minOf(end.toLong(), pos + elSize).toInt()
            if (elId == 0xAE) { // TrackEntry
                parseMatroskaTrackEntry(data, pos, payloadEnd)?.let { out += it }
            }
            if (payloadEnd <= pos) break
            pos = payloadEnd
        }
        return out
    }

    private fun parseMatroskaTrackEntry(data: ByteArray, start: Int, end: Int): MediaTrackInfo? {
        var trackTypeCode = -1
        var codecId: String? = null
        var lang: String? = null
        var langIetf: String? = null
        var title: String? = null
        var isDefault = true // Matroska spec: FlagDefault defaults to 1 if omitted

        var pos = start
        while (pos < end - 1) {
            val (elId, idLen) = readEbmlId(data, pos) ?: break
            pos += idLen
            val (elSize, elSizeLen) = readEbmlVintSize(data, pos) ?: break
            pos += elSizeLen
            val payloadEnd = if (elSize < 0) end else minOf(end.toLong(), pos + elSize).toInt()
            val len = (payloadEnd - pos).coerceAtLeast(0)
            when (elId) {
                0x83 -> if (len in 1..4) trackTypeCode = readUIntBE(data, pos, len).toInt()
                0x88 -> if (len in 1..4) isDefault = readUIntBE(data, pos, len) != 0L
                0x86 -> codecId = String(data, pos, len, Charsets.UTF_8).trim('\u0000', ' ')
                0x22B59C -> lang = String(data, pos, len, Charsets.UTF_8).trim('\u0000', ' ')
                0x22B59D -> langIetf = String(data, pos, len, Charsets.UTF_8).trim('\u0000', ' ')
                0x536E -> title = String(data, pos, len, Charsets.UTF_8).trim('\u0000', ' ')
            }
            if (payloadEnd <= pos) break
            pos = payloadEnd
        }

        val type = when (trackTypeCode) {
            1 -> TrackType.VIDEO
            2 -> TrackType.AUDIO
            17 -> TrackType.SUBTITLE
            else -> return null
        }
        val cleanCodec = prettifyMkvCodec(codecId ?: "UNKNOWN")
        val finalLang = (langIetf?.takeIf { it.isNotBlank() } ?: lang?.takeIf { it.isNotBlank() } ?: "und").lowercase(Locale.US)
        return MediaTrackInfo(
            type = type,
            codec = cleanCodec,
            language = finalLang,
            title = title?.takeIf { it.isNotBlank() },
            isDefault = isDefault,
            isEmbedded = true,
        )
    }

    private fun prettifyMkvCodec(raw: String): String = when {
        raw.startsWith("V_AV1") -> "AV1"
        raw.startsWith("V_MPEGH/ISO/HEVC") -> "H.265/HEVC"
        raw.startsWith("V_MPEG4/ISO/AVC") -> "H.264/AVC"
        raw.startsWith("V_VP9") -> "VP9"
        raw.startsWith("A_AAC") -> "AAC"
        raw.startsWith("A_AC3") -> "AC3"
        raw.startsWith("A_EAC3") -> "EAC3"
        raw.startsWith("A_FLAC") -> "FLAC"
        raw.startsWith("A_OPUS") -> "Opus"
        raw.startsWith("A_DTS") -> "DTS"
        raw.startsWith("S_TEXT/ASS") || raw.startsWith("S_TEXT/SSA") -> "ASS"
        raw.startsWith("S_TEXT/UTF8") -> "SRT"
        raw.startsWith("S_TEXT/WEBVTT") -> "WebVTT"
        raw.startsWith("S_HDMV/PGS") -> "PGS"
        else -> raw
    }

    private fun readEbmlId(data: ByteArray, offset: Int): Pair<Int, Int>? {
        if (offset >= data.size) return null
        val first = data[offset].toInt() and 0xFF
        if (first == 0) return null
        var mask = 0x80
        var len = 1
        while (len <= 4 && (first and mask) == 0) {
            mask = mask shr 1
            len++
        }
        if (len > 4 || offset + len > data.size) return null
        var value = 0
        for (i in 0 until len) {
            value = (value shl 8) or (data[offset + i].toInt() and 0xFF)
        }
        return value to len
    }

    private fun readEbmlVintSize(data: ByteArray, offset: Int): Pair<Long, Int>? {
        if (offset >= data.size) return null
        val first = data[offset].toInt() and 0xFF
        if (first == 0) return null
        var mask = 0x80
        var len = 1
        while (len <= 8 && (first and mask) == 0) {
            mask = mask shr 1
            len++
        }
        if (len > 8 || offset + len > data.size) return null
        var value = (first and (mask - 1)).toLong()
        for (i in 1 until len) {
            value = (value shl 8) or (data[offset + i].toInt() and 0xFF).toLong()
        }
        val allOnes = (1L shl (7 * len)) - 1L
        return (if (value == allOnes) -1L else value) to len
    }

    // ── MP4 / ISO BMFF `moov` -> `trak` Parser ────────────────────────────────

    private fun parseMp4Bytes(data: ByteArray): List<MediaTrackInfo> {
        var pos = 0
        while (pos + 8 <= data.size) {
            val size = readUInt32BE(data, pos)
            val boxSize = if (size == 0L) (data.size - pos).toLong() else size
            if (boxSize < 8L) break
            val end = minOf(data.size.toLong(), pos + boxSize).toInt()
            if (matchesFourCc(data, pos + 4, "moov")) {
                return parseMp4Moov(data, pos + 8, end)
            }
            if (end <= pos) break
            pos = end
        }
        return emptyList()
    }

    private fun parseMp4Moov(data: ByteArray, start: Int, end: Int): List<MediaTrackInfo> {
        val out = mutableListOf<MediaTrackInfo>()
        var pos = start
        while (pos + 8 <= end) {
            val size = readUInt32BE(data, pos)
            val boxSize = if (size == 0L) (end - pos).toLong() else size
            if (boxSize < 8L) break
            val boxEnd = minOf(end.toLong(), pos + boxSize).toInt()
            if (matchesFourCc(data, pos + 4, "trak")) {
                parseMp4Trak(data, pos + 8, boxEnd)?.let { out += it }
            }
            if (boxEnd <= pos) break
            pos = boxEnd
        }
        return out
    }

    private fun parseMp4Trak(data: ByteArray, start: Int, end: Int): MediaTrackInfo? {
        var lang: String? = null
        var handler: String? = null
        var codec: String? = null
        var name: String? = null

        fun walk(s: Int, e: Int) {
            var p = s
            while (p + 8 <= e) {
                val sz = readUInt32BE(data, p)
                val bSz = if (sz == 0L) (e - p).toLong() else sz
                if (bSz < 8L) break
                val bEnd = minOf(e.toLong(), p + bSz).toInt()
                val fourCc = String(data, p + 4, 4, Charsets.US_ASCII)
                when (fourCc) {
                    "mdia", "minf", "stbl" -> walk(p + 8, bEnd)
                    "mdhd" -> {
                        if (p + 26 <= bEnd) {
                            val ver = data[p + 8].toInt() and 0xFF
                            val langOff = if (ver == 1) p + 36 else p + 24
                            if (langOff + 2 <= bEnd) {
                                val packed = ((data[langOff].toInt() and 0xFF) shl 8) or (data[langOff + 1].toInt() and 0xFF)
                                lang = decodeIso639Packed(packed)
                            }
                        }
                    }
                    "hdlr" -> {
                        if (p + 20 <= bEnd) {
                            handler = String(data, p + 16, 4, Charsets.US_ASCII)
                            if (p + 32 < bEnd) {
                                val rawName = String(data, p + 32, bEnd - (p + 32), Charsets.UTF_8).trim('\u0000', ' ')
                                if (rawName.isNotBlank() && !rawName.endsWith("Handler")) name = rawName
                            }
                        }
                    }
                    "stsd" -> {
                        // FullBox (12 bytes header + 4 bytes entry_count) -> first sample entry FourCC at +20
                        if (p + 24 <= bEnd) {
                            codec = prettifyMp4FourCc(String(data, p + 20, 4, Charsets.US_ASCII))
                        }
                    }
                }
                if (bEnd <= p) break
                p = bEnd
            }
        }

        walk(start, end)
        val type = when (handler) {
            "vide" -> TrackType.VIDEO
            "soun" -> TrackType.AUDIO
            "sbtl", "text", "subt", "clcp" -> TrackType.SUBTITLE
            else -> return null
        }
        return MediaTrackInfo(
            type = type,
            codec = codec ?: handler.orEmpty(),
            language = lang ?: "und",
            title = name,
            isDefault = true,
            isEmbedded = true,
        )
    }

    private fun decodeIso639Packed(packed: Int): String {
        val c1 = ((packed shr 10) and 0x1F) + 0x60
        val c2 = ((packed shr 5) and 0x1F) + 0x60
        val c3 = (packed and 0x1F) + 0x60
        val s = charArrayOf(c1.toChar(), c2.toChar(), c3.toChar()).concatToString()
        return if (s.all { it in 'a'..'z' }) s else "und"
    }

    private fun prettifyMp4FourCc(cc: String): String = when (cc.lowercase(Locale.US)) {
        "av01" -> "AV1"
        "hvc1", "hev1" -> "H.265/HEVC"
        "avc1", "avc3" -> "H.264/AVC"
        "vp09" -> "VP9"
        "mp4a" -> "AAC"
        "ac-3" -> "AC3"
        "ec-3" -> "EAC3"
        "opus" -> "Opus"
        "flac" -> "FLAC"
        "tx3g", "wvtt" -> "Subtitle ($cc)"
        else -> cc.uppercase(Locale.US)
    }

    // ── Compact JSON Serialization for Room persistence ──────────────────────

    fun toJson(summary: VerifiedTrackSummary): String {
        val sb = StringBuilder()
        sb.append("{\"status\":\"").append(summary.status.name).append("\"")
        if (summary.container != null) sb.append(",\"container\":\"").append(esc(summary.container)).append("\"")
        sb.append(",\"tracks\":[")
        summary.tracks.forEachIndexed { idx, t ->
            if (idx > 0) sb.append(',')
            sb.append("{\"type\":\"").append(t.type.name)
                .append("\",\"codec\":\"").append(esc(t.codec)).append("\"")
            if (t.language != null) sb.append(",\"lang\":\"").append(esc(t.language)).append("\"")
            if (t.title != null) sb.append(",\"title\":\"").append(esc(t.title)).append("\"")
            sb.append(",\"def\":").append(t.isDefault).append("}")
        }
        sb.append("]}")
        return sb.toString()
    }

    fun fromJson(raw: String?): VerifiedTrackSummary? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val statusStr = Regex("\"status\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.get(1)
            val status = TrackVerificationStatus.entries.firstOrNull { it.name == statusStr }
                ?: TrackVerificationStatus.NOT_VERIFIED
            val container = Regex("\"container\"\\s*:\\s*\"([^\"]*)\"").find(raw)?.groupValues?.get(1)?.ifBlank { null }
            val tracksBlock = Regex("\"tracks\"\\s*:\\s*\\[(.*)\\]", RegexOption.DOT_MATCHES_ALL)
                .find(raw)?.groupValues?.get(1).orEmpty()
            val tracks = Regex("\\{([^}]*)\\}").findAll(tracksBlock).mapNotNull { m ->
                val obj = m.groupValues[1]
                val typeStr = Regex("\"type\"\\s*:\\s*\"([^\"]+)\"").find(obj)?.groupValues?.get(1) ?: return@mapNotNull null
                val type = TrackType.entries.firstOrNull { it.name == typeStr } ?: return@mapNotNull null
                val codec = Regex("\"codec\"\\s*:\\s*\"([^\"]*)\"").find(obj)?.groupValues?.get(1).orEmpty()
                val lang = Regex("\"lang\"\\s*:\\s*\"([^\"]*)\"").find(obj)?.groupValues?.get(1)?.ifBlank { null }
                val title = Regex("\"title\"\\s*:\\s*\"([^\"]*)\"").find(obj)?.groupValues?.get(1)?.ifBlank { null }
                val isDef = Regex("\"def\"\\s*:\\s*(true|false)").find(obj)?.groupValues?.get(1) == "true"
                MediaTrackInfo(type = type, codec = codec, language = lang, title = title, isDefault = isDef)
            }.toList()
            VerifiedTrackSummary(status = status, container = container, tracks = tracks)
        }.getOrNull()
    }

    private fun esc(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun readUIntBE(data: ByteArray, offset: Int, len: Int): Long {
        var v = 0L
        for (i in 0 until len) v = (v shl 8) or (data[offset + i].toInt() and 0xFF).toLong()
        return v
    }

    private fun readUInt32BE(data: ByteArray, offset: Int): Long = readUIntBE(data, offset, 4)

    private fun matchesFourCc(data: ByteArray, offset: Int, cc: String): Boolean {
        if (offset < 0 || offset + 4 > data.size) return false
        return data[offset] == cc[0].code.toByte() &&
            data[offset + 1] == cc[1].code.toByte() &&
            data[offset + 2] == cc[2].code.toByte() &&
            data[offset + 3] == cc[3].code.toByte()
    }

    private fun findFourCc(data: ByteArray, cc: String): Int =
        findBytes(data, cc.toByteArray(Charsets.US_ASCII))

    private fun findBytes(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
