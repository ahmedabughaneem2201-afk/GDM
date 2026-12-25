package com.abdallahaler.admglass.downloads

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.util.concurrent.TimeUnit

/**
 * Independent Java/Kotlin media extractor powered by TeamNewPipe/NewPipeExtractor (GPL-3.0).
 * Fast, local, zero-Python extraction for YouTube, SoundCloud, PeerTube, Bandcamp, MediaCCC.
 */
class NewPipeEngine {
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()

    @Volatile private var initialized = false

    fun ensureInitialized() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            NewPipe.init(object : Downloader() {
                override fun execute(request: Request): Response {
                    val builder = okhttp3.Request.Builder()
                        .url(request.url())
                        .header("User-Agent", USER_AGENT)
                    request.headers().forEach { (name, values) ->
                        builder.removeHeader(name)
                        values.forEach { v -> builder.addHeader(name, v) }
                    }
                    val bodyBytes = request.dataToSend()
                    val method = request.httpMethod()
                    val reqBody = when {
                        bodyBytes != null -> bodyBytes.toRequestBody()
                        method == "POST" || method == "PUT" -> ByteArray(0).toRequestBody()
                        else -> null
                    }
                    builder.method(method, reqBody)
                    http.newCall(builder.build()).execute().use { resp ->
                        if (resp.code == 429) {
                            throw ReCaptchaException("reCaptcha Challenge requested", request.url())
                        }
                        val body = resp.body?.string()
                        return Response(
                            resp.code,
                            resp.message,
                            resp.headers.toMultimap(),
                            body,
                            resp.request.url.toString(),
                        )
                    }
                }
            })
            initialized = true
        }
    }

    fun healthCheck(): Result<String> = runCatching {
        ensureInitialized()
        val services = ServiceList.all().joinToString(", ") { it.serviceInfo.name }
        "v0.27.1 · $services"
    }

    suspend fun extractInfo(url: String, platformHint: String): Result<MediaInfo> = withContext(Dispatchers.IO) {
        runCatching {
            ensureInitialized()
            val service = NewPipe.getServiceByUrl(url)
            val info = StreamInfo.getInfo(service, url)
            val durationSec = info.duration.takeIf { it > 0L }
            val built = mutableListOf<MediaFormatOption>()

            // 0. Resolve audio-only streams FIRST so merged video+audio sizes are accurate!
            val audios = info.audioStreams.orEmpty()
                .filter { !it.content.isNullOrBlank() && it.isUrl }
                .sortedByDescending { it.averageBitrate }

            val audioEntries = audios.map { a ->
                val resolved = MediaSizeResolver.resolveStreamSize(
                    exactBytes = a.itagItem?.contentLength?.takeIf { it > 0L },
                    streamUrl = a.content,
                    bitrateBps = (a.itagItem?.bitrate?.takeIf { it > 0 }
                        ?: a.bitrate.takeIf { it > 0 }
                        ?: a.averageBitrate.takeIf { it > 0 }?.times(1000))?.toLong(),
                    durationSec = durationSec ?: a.itagItem?.approxDurationMs?.takeIf { it > 0L }?.div(1000L),
                )
                a to resolved
            }
            val bestAudioSize = audioEntries
                .firstOrNull { (it.first.format?.suffix ?: "").equals("m4a", ignoreCase = true) }?.second
                ?: audioEntries.firstOrNull()?.second

            // 1. Progressive Video+Audio streams (can be downloaded directly by Zajil Rust!)
            val progressive = info.videoStreams.orEmpty()
                .filter { !it.content.isNullOrBlank() && it.isUrl }
                .sortedByDescending { parseHeight(it.resolution) }

            for (s in progressive) {
                val h = parseHeight(s.resolution).takeIf { it > 0 }
                val ext = s.format?.suffix ?: "mp4"
                val res = s.resolution.ifBlank { "${h ?: "?"}p" }
                val resolved = MediaSizeResolver.resolveStreamSize(
                    exactBytes = s.itagItem?.contentLength?.takeIf { it > 0L },
                    streamUrl = s.content,
                    bitrateBps = (s.itagItem?.bitrate?.takeIf { it > 0 } ?: s.bitrate.takeIf { it > 0 })?.toLong(),
                    durationSec = durationSec ?: s.itagItem?.approxDurationMs?.takeIf { it > 0L }?.div(1000L),
                )
                built += MediaFormatOption(
                    id = "np_va_${res}_${ext}",
                    label = "$res • Direct",
                    ext = ext,
                    height = h,
                    fps = s.fps.takeIf { it > 0 },
                    vcodec = s.codec?.substringBefore('.'),
                    acodec = "aac",
                    sizeBytes = resolved?.bytes,
                    mode = MediaMode.VIDEO_AUDIO,
                    selector = "bestvideo[height<=${h ?: 720}]+bestaudio/best",
                    directStreamUrl = s.content,
                    requiresMerge = false,
                    sizeIsApproximate = resolved?.isApproximate ?: false,
                )
            }

            // 2. High-res Video-Only streams (1080p/1440p/4K -> video-only direct OR yt-dlp+FFmpeg merge)
            val videoOnly = info.videoOnlyStreams.orEmpty()
                .filter { !it.content.isNullOrBlank() && it.isUrl }
                .groupBy { parseHeight(it.resolution) }
                .entries
                .sortedByDescending { it.key }

            for ((h, group) in videoOnly) {
                if (h <= 0) continue
                val best = group.firstOrNull { (it.format?.suffix ?: "") == "mp4" } ?: group.first()
                val ext = best.format?.suffix ?: "mp4"
                val videoSize = MediaSizeResolver.resolveStreamSize(
                    exactBytes = best.itagItem?.contentLength?.takeIf { it > 0L },
                    streamUrl = best.content,
                    bitrateBps = (best.itagItem?.bitrate?.takeIf { it > 0 } ?: best.bitrate.takeIf { it > 0 })?.toLong(),
                    durationSec = durationSec ?: best.itagItem?.approxDurationMs?.takeIf { it > 0L }?.div(1000L),
                )
                // Offer merged Video+Audio via yt-dlp+FFmpeg if not already in progressive
                if (built.none { it.mode == MediaMode.VIDEO_AUDIO && it.height == h }) {
                    val mergedSize = MediaSizeResolver.combineMerged(videoSize, bestAudioSize)
                    built += MediaFormatOption(
                        id = "np_merge_${h}",
                        label = "${h}p • FFmpeg Merge",
                        ext = "mp4",
                        height = h,
                        fps = best.fps.takeIf { it > 0 },
                        vcodec = best.codec?.substringBefore('.'),
                        acodec = "aac/opus",
                        sizeBytes = mergedSize?.bytes,
                        mode = MediaMode.VIDEO_AUDIO,
                        selector = "bestvideo[height<=$h]+bestaudio/best[height<=$h]/best",
                        directStreamUrl = null,
                        requiresMerge = true,
                        sizeIsApproximate = mergedSize?.isApproximate ?: false,
                    )
                }
                built += MediaFormatOption(
                    id = "np_vo_${h}_${ext}",
                    label = "${h}p • Video Only",
                    ext = ext,
                    height = h,
                    fps = best.fps.takeIf { it > 0 },
                    vcodec = best.codec?.substringBefore('.'),
                    acodec = null,
                    sizeBytes = videoSize?.bytes,
                    mode = MediaMode.VIDEO_ONLY,
                    selector = "bestvideo[height<=$h]",
                    directStreamUrl = best.content,
                    requiresMerge = false,
                    sizeIsApproximate = videoSize?.isApproximate ?: false,
                )
            }

            // 3. Audio-Only direct streams (fast multi-connection download via Zajil Rust!)
            for ((a, audioResolved) in audioEntries.take(4)) {
                val ext = a.format?.suffix ?: "m4a"
                val kbps = if (a.averageBitrate > 0) "${a.averageBitrate}k" else "Audio"
                built += MediaFormatOption(
                    id = "np_ao_${ext}_${a.averageBitrate}",
                    label = kbps,
                    ext = ext,
                    height = null,
                    fps = null,
                    vcodec = null,
                    acodec = a.codec?.substringBefore('.'),
                    sizeBytes = audioResolved?.bytes,
                    mode = MediaMode.AUDIO_ONLY,
                    selector = "audio:$ext",
                    directStreamUrl = a.content,
                    sizeIsApproximate = audioResolved?.isApproximate ?: false,
                )
            }

            if (built.isEmpty()) {
                throw IllegalStateException("NewPipe returned no downloadable streams")
            }

            val thumb = info.thumbnails.orEmpty()
                .maxByOrNull { it.width * it.height }
                ?.url

            val subs = info.subtitles.orEmpty()
                .distinctBy { "${it.languageTag}_${it.isAutoGenerated}" }
                .map { s ->
                    SubtitleTrack(
                        code = s.languageTag.ifBlank { "und" },
                        name = s.displayLanguageName.ifBlank { s.languageTag },
                        isAutoGenerated = s.isAutoGenerated,
                    )
                }

            MediaInfo(
                url = url,
                title = info.name?.trim()?.ifBlank { null } ?: "media",
                thumbnail = thumb,
                durationSec = info.duration.takeIf { it > 0 },
                uploader = info.uploaderName?.trim()?.ifBlank { null },
                platform = service.serviceInfo.name.ifBlank { platformHint },
                formats = built,
                engineTag = "NewPipe",
                subtitles = subs,
            )
        }
    }

    private fun parseHeight(res: String?): Int {
        if (res.isNullOrBlank()) return 0
        return Regex("(\\d+)").find(res)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    companion object {
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0"
    }
}
