package com.abdallahaler.admglass.downloads

import com.abdallahaler.admglass.db.PlaylistCache
import com.abdallahaler.admglass.db.QueueDao
import com.abdallahaler.admglass.engine.RouteKind
import com.abdallahaler.admglass.engine.UrlResolver
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.ConcurrentHashMap

data class PlaylistVideoItem(
    val itemId: String,
    val index: Int,
    val title: String,
    val url: String,
    val thumbnail: String? = null,
    val durationSec: Long? = null,
    val author: String? = null,
)

data class PlaylistTelemetry(
    val engine: String,
    val firstCardMs: Long,
    val totalMs: Long,
    val fromCache: Boolean,
)

data class PlaylistAnalysis(
    val title: String,
    val author: String?,
    val platform: String,
    val sourceUrl: String,
    val items: List<PlaylistVideoItem>,
    val nextPage: Page? = null,
    val isComplete: Boolean = true,
    val telemetry: PlaylistTelemetry,
)

/**
 * Progressive, Room-cached, deduplicated Multi-Engine Playlist Extractor (P0-A):
 * - Uses NewPipe PlaylistInfo.getInfo() + PlaylistInfo.getMoreItems() for progressive pages.
 * - Falls back to yt-dlp --flat-playlist --dump-single-json with independent timeout.
 * - Preserves cache completeness flag (never silently hides remaining pages when cache was partial).
 * - Preserves real platform per URL (never forces YouTube inside inspectSingleVideo).
 * - Uses monotonic System.nanoTime() clock for accurate latency telemetry.
 */
object PlaylistExtractor {
    private const val CACHE_TTL_MS = 1000L * 60L * 30L // 30 minutes
    private const val NEWPIPE_TIMEOUT_MS = 15_000L
    private const val YTDLP_TIMEOUT_MS = 25_000L
    private val inFlight = ConcurrentHashMap<String, Deferred<Result<PlaylistAnalysis>>>()
    private val newPipe = NewPipeEngine()

    fun isPlaylistUrl(url: String): Boolean {
        val route = UrlResolver.resolve(url)
        return route?.kind == RouteKind.PLAYLIST
    }

    suspend fun extractFirstPage(
        url: String,
        dao: QueueDao? = null,
        forceRefresh: Boolean = false,
    ): Result<PlaylistAnalysis> = coroutineScope {
        val cleanUrl = url.trim()
        val startNano = System.nanoTime()
        val nowWall = System.currentTimeMillis()

        // 1. Room cache hit unless forceRefresh
        if (!forceRefresh && dao != null) {
            val cached = runCatching { dao.getPlaylistCache(cleanUrl) }.getOrNull()
            if (cached != null && (nowWall - cached.cachedAt) < CACHE_TTL_MS) {
                val (parsed, complete) = decodeCachePayload(cached.itemsJson)
                if (parsed.isNotEmpty()) {
                    val elapsedMs = ((System.nanoTime() - startNano) / 1_000_000L).coerceAtLeast(1L)
                    return@coroutineScope Result.success(
                        PlaylistAnalysis(
                            title = cached.title,
                            author = cached.author,
                            platform = cached.platform,
                            sourceUrl = cleanUrl,
                            items = parsed,
                            nextPage = null,
                            isComplete = complete,
                            telemetry = PlaylistTelemetry("Room Cache", elapsedMs, elapsedMs, fromCache = true),
                        )
                    )
                }
            }
        }

        // 2. Deduplicate concurrent identical playlist requests
        val existing = inFlight[cleanUrl]
        if (existing != null && existing.isActive && !forceRefresh) {
            return@coroutineScope existing.await()
        }

        val job = async(Dispatchers.IO) {
            try {
                fetchFreshFirstPage(cleanUrl, dao, startNano)
            } finally {
                inFlight.remove(cleanUrl)
            }
        }
        inFlight[cleanUrl] = job
        job.await()
    }

    private suspend fun fetchFreshFirstPage(
        cleanUrl: String,
        dao: QueueDao?,
        startNano: Long,
    ): Result<PlaylistAnalysis> {
        val resolvedPlatform = UrlResolver.resolve(cleanUrl)?.platform ?: "YouTube"

        // Primary: NewPipe PlaylistInfo (fast JVM, progressive pagination)
        val npResult = runCatching {
            withTimeout(NEWPIPE_TIMEOUT_MS) {
                newPipe.ensureInitialized()
                val service = if ("soundcloud" in resolvedPlatform.lowercase()) ServiceList.SoundCloud else ServiceList.YouTube
                val info = PlaylistInfo.getInfo(service, cleanUrl)
                val items = info.relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .mapIndexed { idx, item ->
                        PlaylistVideoItem(
                            itemId = "${idx + 1}_${item.url}",
                            index = idx + 1,
                            title = item.name?.takeIf { it.isNotBlank() } ?: "Video ${idx + 1}",
                            url = item.url,
                            thumbnail = item.thumbnails.maxByOrNull { it.width }?.url,
                            durationSec = item.duration.takeIf { it > 0 },
                            author = item.uploaderName,
                        )
                    }
                if (items.isEmpty()) error("NewPipe returned empty playlist")
                val elapsedMs = ((System.nanoTime() - startNano) / 1_000_000L).coerceAtLeast(1L)
                PlaylistAnalysis(
                    title = info.name?.takeIf { it.isNotBlank() } ?: "Playlist",
                    author = info.uploaderName,
                    platform = service.serviceInfo.name,
                    sourceUrl = cleanUrl,
                    items = items,
                    nextPage = info.nextPage,
                    isComplete = info.nextPage == null,
                    telemetry = PlaylistTelemetry("NewPipe", elapsedMs, elapsedMs, fromCache = false),
                )
            }
        }
        if (npResult.isSuccess) {
            val res = npResult.getOrThrow()
            saveToRoomCache(dao, res)
            return Result.success(res)
        }

        // Fallback: yt-dlp --flat-playlist --dump-single-json
        val ytResult = runCatching {
            withTimeout(YTDLP_TIMEOUT_MS) {
                val req = YoutubeDLRequest(cleanUrl).apply {
                    addOption("--flat-playlist")
                    addOption("--dump-single-json")
                    addOption("--no-warnings")
                }
                val resp = YoutubeDL.getInstance().execute(req)
                val json = JSONObject(resp.out.trim())
                val entries = json.optJSONArray("entries") ?: error("No playlist entries found")
                val items = mutableListOf<PlaylistVideoItem>()
                for (i in 0 until entries.length()) {
                    val e = entries.optJSONObject(i) ?: continue
                    val rawUrl = e.optString("url").ifBlank { e.optString("webpage_url") }
                    if (rawUrl.isBlank()) continue
                    val fullUrl = if (rawUrl.startsWith("http")) rawUrl else "https://www.youtube.com/watch?v=$rawUrl"
                    val thumb = e.optJSONArray("thumbnails")?.let { arr ->
                        if (arr.length() > 0) arr.optJSONObject(arr.length() - 1)?.optString("url") else null
                    } ?: e.optString("thumbnail").takeIf { it.isNotBlank() }
                    items += PlaylistVideoItem(
                        itemId = "${i + 1}_$fullUrl",
                        index = i + 1,
                        title = e.optString("title").ifBlank { "Video ${i + 1}" },
                        url = fullUrl,
                        thumbnail = thumb,
                        durationSec = e.optLong("duration", -1L).takeIf { it > 0 },
                        author = e.optString("uploader").takeIf { it.isNotBlank() }
                            ?: e.optString("channel").takeIf { it.isNotBlank() },
                    )
                }
                if (items.isEmpty()) error("Playlist is empty or private")
                val elapsedMs = ((System.nanoTime() - startNano) / 1_000_000L).coerceAtLeast(1L)
                PlaylistAnalysis(
                    title = json.optString("title").ifBlank { "Playlist" },
                    author = json.optString("uploader").takeIf { it.isNotBlank() },
                    platform = json.optString("extractor_key").ifBlank { resolvedPlatform },
                    sourceUrl = cleanUrl,
                    items = items,
                    nextPage = null,
                    isComplete = true,
                    telemetry = PlaylistTelemetry("yt-dlp --flat-playlist", elapsedMs, elapsedMs, fromCache = false),
                )
            }
        }
        ytResult.getOrNull()?.let { saveToRoomCache(dao, it) }
        return ytResult
    }

    /** Progressive pagination via NewPipe PlaylistInfo.getMoreItems(). */
    suspend fun loadMore(current: PlaylistAnalysis, dao: QueueDao? = null): Result<PlaylistAnalysis> = withContext(Dispatchers.IO) {
        val page = current.nextPage ?: return@withContext Result.success(current)
        val t0 = System.nanoTime()
        runCatching {
            withTimeout(NEWPIPE_TIMEOUT_MS) {
                newPipe.ensureInitialized()
                val service = if ("soundcloud" in current.platform.lowercase()) ServiceList.SoundCloud else ServiceList.YouTube
                val more = PlaylistInfo.getMoreItems(service, current.sourceUrl, page)
                val baseIdx = current.items.size
                val added = more.items
                    .filterIsInstance<StreamInfoItem>()
                    .mapIndexed { idx, item ->
                        val nextIdx = baseIdx + idx + 1
                        PlaylistVideoItem(
                            itemId = "${nextIdx}_${item.url}",
                            index = nextIdx,
                            title = item.name?.takeIf { it.isNotBlank() } ?: "Video $nextIdx",
                            url = item.url,
                            thumbnail = item.thumbnails.maxByOrNull { it.width }?.url,
                            durationSec = item.duration.takeIf { it > 0 },
                            author = item.uploaderName,
                        )
                    }
                val merged = current.items + added
                val deltaMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                val updated = current.copy(
                    items = merged,
                    nextPage = more.nextPage,
                    isComplete = more.nextPage == null,
                    telemetry = current.telemetry.copy(totalMs = current.telemetry.totalMs + deltaMs),
                )
                saveToRoomCache(dao, updated)
                updated
            }
        }
    }

    /** On-demand format & subtitle inspection for a single video inside the playlist (platform-aware). */
    suspend fun inspectSingleVideo(
        videoUrl: String,
        platformHint: String = "YouTube",
        coord: DownloadCoordinator? = null,
    ): Result<MediaInfo> = withContext(Dispatchers.IO) {
        val platform = UrlResolver.resolve(videoUrl)?.platform ?: platformHint
        val np = runCatching {
            withTimeout(NEWPIPE_TIMEOUT_MS) {
                newPipe.extractInfo(videoUrl, platform).getOrThrow()
            }
        }
        if (np.isSuccess) return@withContext np
        if (coord != null) {
            val analysis = coord.analyzeUrl(videoUrl)
            if (analysis is UrlAnalysis.Media) return@withContext Result.success(analysis.info)
            if (analysis is UrlAnalysis.Error) return@withContext Result.failure(IllegalStateException(analysis.message))
        }
        np
    }

    private suspend fun saveToRoomCache(dao: QueueDao?, analysis: PlaylistAnalysis) {
        if (dao == null) return
        runCatching {
            dao.savePlaylistCache(
                PlaylistCache(
                    url = analysis.sourceUrl,
                    title = analysis.title,
                    author = analysis.author,
                    platform = analysis.platform,
                    itemsJson = encodeCachePayload(analysis.items, analysis.isComplete),
                    cachedAt = System.currentTimeMillis(),
                )
            )
        }
    }

    private fun encodeCachePayload(items: List<PlaylistVideoItem>, isComplete: Boolean): String {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.itemId)
                    put("i", item.index)
                    put("t", item.title)
                    put("u", item.url)
                    item.thumbnail?.let { put("th", it) }
                    item.durationSec?.let { put("d", it) }
                    item.author?.let { put("a", it) }
                }
            )
        }
        return JSONObject().apply {
            put("complete", isComplete)
            put("items", arr)
        }.toString()
    }

    private fun decodeCachePayload(raw: String): Pair<List<PlaylistVideoItem>, Boolean> = runCatching {
        val trimmed = raw.trim()
        val (arr, complete) = if (trimmed.startsWith("{")) {
            val obj = JSONObject(trimmed)
            (obj.optJSONArray("items") ?: JSONArray()) to obj.optBoolean("complete", false)
        } else {
            JSONArray(trimmed) to false
        }
        val items = (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            val u = o.optString("u")
            val num = o.optInt("i", idx + 1)
            PlaylistVideoItem(
                itemId = o.optString("id").ifBlank { "${num}_$u" },
                index = num,
                title = o.optString("t"),
                url = u,
                thumbnail = o.optString("th").takeIf { it.isNotBlank() },
                durationSec = o.optLong("d", -1L).takeIf { it > 0 },
                author = o.optString("a").takeIf { it.isNotBlank() },
            )
        }
        items to complete
    }.getOrDefault(emptyList<PlaylistVideoItem>() to false)
}
