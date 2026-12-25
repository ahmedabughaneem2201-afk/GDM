package com.abdallahaler.admglass.downloads

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs

/** Pure JVM-testable codec compatibility policy for lossless MP4 stream-copy remuxing. */
object RemuxCompatibility {
    private val supportedVideo = setOf("video/avc", "video/hevc", "video/mp4v-es")
    private val supportedAudio = setOf("audio/mp4a-latm", "audio/mpeg", "audio/ac3", "audio/eac3")

    fun isVideoCompatible(mime: String?): Boolean = mime?.lowercase() in supportedVideo
    fun isAudioCompatible(mime: String?): Boolean = mime?.lowercase() in supportedAudio

    /** Returns true ONLY when at least one MP4-compatible video track exists and no incompatible primary audio would be silently dropped. */
    fun isMp4StreamCopyEligible(mimeTypes: List<String>): Boolean {
        val videos = mimeTypes.filter { it.startsWith("video/", ignoreCase = true) }
        val audios = mimeTypes.filter { it.startsWith("audio/", ignoreCase = true) }
        if (videos.isEmpty() || videos.none(::isVideoCompatible)) return false
        if (audios.isNotEmpty() && audios.none(::isAudioCompatible)) return false
        return true
    }

    /** Verifies remuxed output duration stays within 2 s or 5% of the source duration. */
    fun isDurationConsistent(sourceUs: Long, outputUs: Long): Boolean {
        if (sourceUs <= 0L) return outputUs >= 0L
        val toleranceUs = maxOf(2_000_000L, (sourceUs * 5L) / 100L)
        return abs(outputUs - sourceUs) <= toleranceUs
    }
}

data class RemuxResult(
    val videoTracks: Int,
    val audioTracks: Int,
    val durationMs: Long,
    val outputBytes: Long,
)

/**
 * Safe lossless MP4 stream-copy remuxer using Android's built-in MediaExtractor + MediaMuxer:
 * - Zero new native binaries.
 * - Never re-encodes silently and never blindly renames .ts/.mkv to .mp4.
 * - Validates output tracks, sample readability, and duration before returning success.
 * - Always deletes tempOutput on failure, leaving the original file 100% untouched.
 */
object MediaRemuxer {
    fun remuxToMp4(input: File, tempOutput: File): Result<RemuxResult> = runCatching {
        require(input.isFile && input.length() > 0L) { "Source file missing or empty" }
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(input.absolutePath)
            val mimes = (0 until extractor.trackCount).mapNotNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)
            }
            require(RemuxCompatibility.isMp4StreamCopyEligible(mimes)) {
                "Source codecs are not eligible for lossless MP4 remux (original retained)"
            }

            val trackMap = LinkedHashMap<Int, Int>()
            var srcMaxDurationUs = 0L
            var hasVideo = false
            var hasAudio = false
            muxer = MediaMuxer(tempOutput.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                val keepVideo = RemuxCompatibility.isVideoCompatible(mime) && !hasVideo
                val keepAudio = RemuxCompatibility.isAudioCompatible(mime) && !hasAudio
                if (keepVideo || keepAudio) {
                    val outIdx = muxer.addTrack(fmt)
                    trackMap[i] = outIdx
                    extractor.selectTrack(i)
                    if (keepVideo) hasVideo = true
                    if (keepAudio) hasAudio = true
                    if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        srcMaxDurationUs = maxOf(srcMaxDurationUs, fmt.getLong(MediaFormat.KEY_DURATION))
                    }
                }
            }
            require(hasVideo && trackMap.isNotEmpty()) { "No compatible video track found" }

            muxer.start()
            val buf = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val trackIdx = extractor.sampleTrackIndex
                if (trackIdx < 0) break
                val dstIdx = trackMap[trackIdx]
                if (dstIdx != null) {
                    info.offset = 0
                    info.size = extractor.readSampleData(buf, 0)
                    if (info.size < 0) break
                    info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                    info.flags = extractor.sampleFlags
                    muxer.writeSampleData(dstIdx, buf, info)
                }
                extractor.advance()
            }
            muxer.stop()
            muxer.release()
            muxer = null

            // Validate output thoroughly in a second read-only pass
            val verify = MediaExtractor()
            try {
                verify.setDataSource(tempOutput.absolutePath)
                var outVideos = 0
                var outAudios = 0
                var outDurUs = 0L
                for (i in 0 until verify.trackCount) {
                    val fmt = verify.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("video/")) outVideos++
                    if (mime.startsWith("audio/")) outAudios++
                    if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        outDurUs = maxOf(outDurUs, fmt.getLong(MediaFormat.KEY_DURATION))
                    }
                }
                check(outVideos >= 1) { "Output missing video track" }
                check(!hasAudio || outAudios >= 1) { "Output lost audio track" }
                check(RemuxCompatibility.isDurationConsistent(srcMaxDurationUs, outDurUs)) {
                    "Output duration mismatch (src=${srcMaxDurationUs}us, out=${outDurUs}us)"
                }
                verify.selectTrack(0)
                check(verify.readSampleData(ByteBuffer.allocate(262_144), 0) > 0) {
                    "Output contains no readable samples"
                }
                RemuxResult(
                    videoTracks = outVideos,
                    audioTracks = outAudios,
                    durationMs = outDurUs / 1000L,
                    outputBytes = tempOutput.length(),
                )
            } finally {
                verify.release()
            }
        } catch (t: Throwable) {
            runCatching { muxer?.release() }
            runCatching { tempOutput.delete() }
            throw t
        } finally {
            extractor.release()
        }
    }
}
