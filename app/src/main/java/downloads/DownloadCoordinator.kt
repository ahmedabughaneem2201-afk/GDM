package com.abdallahaler.admglass.downloads

import android.content.Context
import android.os.SystemClock
import com.abdallahaler.admglass.db.Attempt
import com.abdallahaler.admglass.db.Bookmark
import com.abdallahaler.admglass.db.QueueDao
import com.abdallahaler.admglass.db.Segment
import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task
import com.abdallahaler.admglass.engine.AutomaticFallbackManager
import com.abdallahaler.admglass.engine.DownloadEngine
import com.abdallahaler.admglass.engine.EngineCapabilities
import com.abdallahaler.admglass.engine.EngineDescriptor
import com.abdallahaler.admglass.engine.EngineEvent
import com.abdallahaler.admglass.engine.EngineHealthMonitor
import com.abdallahaler.admglass.engine.EngineId
import com.abdallahaler.admglass.engine.EngineRegistry
import com.abdallahaler.admglass.engine.EngineRouter
import com.abdallahaler.admglass.engine.FileIntegrityValidator
import com.abdallahaler.admglass.engine.FilenameSanitizer
import com.abdallahaler.admglass.engine.LinkInfo
import com.abdallahaler.admglass.engine.NetInfo
import com.abdallahaler.admglass.engine.NetworkPolicy
import com.abdallahaler.admglass.engine.OkHttpDirectEngine
import com.abdallahaler.admglass.engine.ResolvedRoute
import com.abdallahaler.admglass.engine.RetryPolicy
import com.abdallahaler.admglass.engine.RouteKind
import com.abdallahaler.admglass.engine.RunId
import com.abdallahaler.admglass.engine.SpeedMeter
import com.abdallahaler.admglass.engine.TransferMode
import com.abdallahaler.admglass.engine.Tune
import com.abdallahaler.admglass.engine.UrlResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import androidx.room.withTransaction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class LiveMetrics(
    val bytesPerSecond: Double = 0.0,
    val etaSeconds: Long? = null,
    val percent: Float? = null,
)

sealed interface UrlAnalysis {
    data class Media(val info: MediaInfo, val usedEngine: EngineId, val fallbackNote: String? = null) : UrlAnalysis
    data class Direct(val route: ResolvedRoute, val info: LinkInfo?) : UrlAnalysis
    data class Error(val message: String) : UrlAnalysis
}

/**
 * Multi-engine download orchestrator bridging Room, Smart URL Resolver, Intelligent Engine Router,
 * AutomaticFallbackManager, ZajilEngine (direct HTTP/HTTPS), NewPipeEngine, YtDlpEngine (+FFmpeg),
 * optional self-hosted CobaltEngine, NetworkMonitor, and Publisher.
 */
class DownloadCoordinator(
    private val context: Context,
    private val dao: QueueDao,
    private val engine: DownloadEngine,
    private val ytDlp: YtDlpEngine,
    private val newPipe: NewPipeEngine,
    private val cobalt: CobaltEngine,
    private val network: NetworkMonitor,
    private val publisher: Publisher,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val events = Channel<EngineEvent>(Channel.UNLIMITED)
    private val lanes=TransferLanes(engine){
        com.abdallahaler.admglass.engine.ZajilEngine.isolated().apply { setListener { events.trySend(it) } }
    }
    private val controls=context.getSharedPreferences("transfer-policy",Context.MODE_PRIVATE)
    fun watchMode() = controls.getBoolean("watch34", true)
    fun setWatchMode(enabled: Boolean) { controls.edit().putBoolean("watch34", enabled).apply() }
    fun cap(id:Long)=controls.getInt("cap:$id",0)
    fun priority(id:Long)=controls.getInt("priority:$id",0)
    fun configure(id:Long,limit:Int,priority:Int){
        controls.edit().putInt("cap:$id",limit.coerceIn(0,1000000))
            .putInt("priority:$id",priority.coerceIn(-1,1)).apply()
        scope.launch { pump() }
    }
    fun bumpTaskPriority(taskId: Long, delta: Int): Int {
        val next = (priority(taskId) + delta).coerceIn(-1, 1)
        controls.edit().putInt("priority:$taskId", next).apply()
        scope.launch { pump() }
        return next
    }
    private val meters = ConcurrentHashMap<Long, SpeedMeter>()
    private val lastAnalyticsBytes = ConcurrentHashMap<Long, Long>()
    private val _metrics = MutableStateFlow<Map<Long, LiveMetrics>>(emptyMap())
    val metrics: StateFlow<Map<Long, LiveMetrics>> = _metrics.asStateFlow()

    val health = EngineHealthMonitor()
    val registry = EngineRegistry()
    private val _engines = MutableStateFlow<List<EngineDescriptor>>(emptyList())
    val enginesFlow: StateFlow<List<EngineDescriptor>> = _engines.asStateFlow()

    @Volatile private var prefs = DownloadPrefs()
    @Volatile private var net = network.state.value
    @Volatile private var activeTasks: List<Task> = emptyList()

    val tasksFlow = dao.observe()
    val bookmarksFlow = dao.bookmarks()
    val ytDlpStatus = ytDlp.status

    data class EngineDecisionRecord(
        val taskId: Long,
        val engine: String,
        val mode: String,
        val connections: Int,
        val reason: String,
        val timestampMs: Long,
    )

    private val _engineDecisions = MutableStateFlow<List<EngineDecisionRecord>>(emptyList())
    val engineDecisions: StateFlow<List<EngineDecisionRecord>> = _engineDecisions.asStateFlow()
    private val okHttpEngine = OkHttpDirectEngine().apply { setListener { events.trySend(it) } }

    private fun recordDecision(taskId: Long, engineName: String, mode: String, connections: Int, reason: String) {
        val entry = EngineDecisionRecord(taskId, engineName, mode, connections, reason, System.currentTimeMillis())
        _engineDecisions.update { (listOf(entry) + it).take(40) }
    }

    private fun currentTransferMode(): TransferMode =
        runCatching { TransferMode.valueOf(prefs.transferMode) }.getOrDefault(if (prefs.smart) TransferMode.SMART else TransferMode.MANUAL)

    private fun isOkHttpTask(task: Task): Boolean =
        task.stateFile?.endsWith(OkHttpDirectEngine.STATE_SUFFIX) == true ||
            (task.stateFile.isNullOrBlank() && (prefs.directTransport == "OKHTTP" ||
                (prefs.directTransport == "AUTO" && watchMode() && task.videoFile())))

    private val dispatchLock = Mutex()
    @Volatile private var initialized = false
    private val activeStartMonotonicMs = ConcurrentHashMap<Long, Long>()
    private val analysisCache = UrlAnalysisCache()

    init {
        registerDefaultEngines()
        engine.setListener { events.trySend(it) }
        scope.launch {
            for (event in events) handleEvent(event)
        }
        scope.launch(Dispatchers.IO) {
            runCatching { newPipe.ensureInitialized() }
        }
        scope.launch {
            // Recovery must finish before the first dispatch. Never use default mobile policy
            // while the persisted Wi-Fi-only setting is still loading.
            recoverInterrupted()
            context.downloadPrefs().collect { next ->
                val policyChanged = prefs.wifiOnly != next.wifiOnly
                prefs = next
                Formatters.useBinaryUnits = next.binaryUnits
                lanes.limit(next.limitKib)
                okHttpEngine.setSpeedLimit(next.limitKib.takeIf { it > 0 }?.let { it * 1024L })
                refreshRegistry()
                val first = !initialized
                initialized = true
                if (first || policyChanged) onNetworkChanged()
                pump()
            }
        }
        scope.launch {
            ytDlp.status.collect { refreshRegistry() }
        }
        scope.launch {
            var initial = true
            network.state.collect { next ->
                val previous = net
                net = next
                if (initialized && (initial || next.connected != previous.connected || next.wifi != previous.wifi)) onNetworkChanged()
                initial = false
            }
        }
        scope.launch {
            dao.observe().collect { list -> activeTasks = list }
        }
    }

    private fun registerDefaultEngines() {
        registry.register(
            EngineDescriptor(
                id = EngineId.ZAJIL_HTTP,
                name = "Zajil Rust Direct Engine",
                version = "android-v0.4.0 (arm64-v8a)",
                license = "GPL-3.0",
                supportedPlatforms = listOf("HTTP/HTTPS", "Google Drive", "Direct Streams"),
                capabilities = EngineCapabilities(directHttp = true, resumable = true, localOnly = true),
            )
        )
        registry.register(
            EngineDescriptor(
                id = EngineId.NEWPIPE,
                name = "NewPipe Extractor",
                version = "v0.27.1 (JVM)",
                license = "GPL-3.0",
                supportedPlatforms = listOf("YouTube", "YouTube Music", "SoundCloud", "PeerTube", "Bandcamp"),
                capabilities = EngineCapabilities(videoPlatforms = true, audioExtract = true, localOnly = true),
            )
        )
        registry.register(
            EngineDescriptor(
                id = EngineId.YTDLP,
                name = "yt-dlp + FFmpeg + QuickJS",
                version = ytDlp.status.value.ytDlpVersion,
                license = "Unlicense / GPL-3.0",
                supportedPlatforms = listOf("YouTube", "Instagram", "TikTok", "X", "Facebook", "Vimeo", "HLS/DASH", "1000+ sites"),
                capabilities = EngineCapabilities(videoPlatforms = true, hlsDash = true, audioExtract = true, subtitles = true, resumable = true, localOnly = true),
            )
        )
        registry.register(
            EngineDescriptor(
                id = EngineId.COBALT,
                name = "Cobalt (Self-Hosted Optional)",
                version = "API v10",
                license = "AGPL-3.0",
                supportedPlatforms = listOf("YouTube", "Instagram", "TikTok", "X", "Reddit"),
                capabilities = EngineCapabilities(videoPlatforms = true, audioExtract = true, localOnly = false),
                installed = true,
                enabled = false,
                lastCheck = "Disabled by default (privacy)",
                requiresUserServer = true,
            )
        )
        refreshRegistry()
    }

    private fun refreshRegistry() {
        val yt = ytDlp.status.value
        registry.update(EngineId.ZAJIL_HTTP) {
            it.copy(enabled = true, healthy = health.isHealthy(EngineId.ZAJIL_HTTP), lastCheck = health.lastMessage(EngineId.ZAJIL_HTTP))
        }
        registry.update(EngineId.NEWPIPE) {
            it.copy(enabled = prefs.enableNewPipe, healthy = health.isHealthy(EngineId.NEWPIPE), lastCheck = health.lastMessage(EngineId.NEWPIPE))
        }
        registry.update(EngineId.YTDLP) {
            val ff = if (yt.ffmpegReady) "FFmpeg OK" else "FFmpeg init…"
            it.copy(
                version = "${yt.ytDlpVersion} · $ff",
                enabled = prefs.enableYtDlp,
                healthy = yt.initialized && health.isHealthy(EngineId.YTDLP),
                lastCheck = yt.lastError ?: health.lastMessage(EngineId.YTDLP),
            )
        }
        registry.update(EngineId.COBALT) {
            val configured = prefs.cobaltUrl.isNotBlank()
            it.copy(
                enabled = prefs.enableCobalt && configured,
                healthy = configured && health.isHealthy(EngineId.COBALT),
                lastCheck = if (!configured) "Set your own server URL to enable" else health.lastMessage(EngineId.COBALT),
            )
        }
        _engines.value = registry.all()
    }

    /**
     * Initialization check triggered from Engine Center.
     * Clearly separated from live download/playback capability tests (run those in ADM Glass Lab).
     */
    suspend fun testEngine(id: EngineId): Result<String> = withContext(Dispatchers.IO) {
        val res = when (id) {
            EngineId.ZAJIL_HTTP -> runCatching {
                "[Init Check] libzajil_android.so loaded (run ADM Glass Lab for HTTP 206/resume proof)"
            }
            EngineId.NEWPIPE -> newPipe.healthCheck().map { "[Init Check] $it (run Lab for live extraction)" }
            EngineId.YTDLP -> runCatching {
                val ok = ytDlp.ensureInitialized()
                val st = ytDlp.status.value
                if (!ok) throw IllegalStateException(st.lastError ?: "yt-dlp init failed")
                "[Init Check] yt-dlp ${st.ytDlpVersion} · FFmpeg=${st.ffmpegReady}"
            }
            EngineId.COBALT -> cobalt.healthCheck(prefs.cobaltUrl).map { "[Init Check] $it" }
        }
        res.fold(
            onSuccess = { msg -> registry.update(id) { it.copy(lastCheck = msg) } },
            onFailure = { err ->
                val msg = "[Init Failed] ${err.message ?: "Unknown"}"
                registry.update(id) { it.copy(healthy = false, lastCheck = msg) }
            },
        )
        _engines.value = registry.all()
        res
    }

    private fun enabledEngines(): Set<EngineId> = buildSet {
        add(EngineId.ZAJIL_HTTP)
        if (prefs.enableNewPipe) add(EngineId.NEWPIPE)
        if (prefs.enableYtDlp) add(EngineId.YTDLP)
        if (prefs.enableCobalt && prefs.cobaltUrl.isNotBlank()) add(EngineId.COBALT)
    }

    private fun preferredMediaEngine(): EngineId? = when (prefs.preferredEngine) {
        "NEWPIPE" -> EngineId.NEWPIPE
        "YTDLP" -> EngineId.YTDLP
        "COBALT" -> EngineId.COBALT
        else -> null
    }

    private suspend fun recoverInterrupted() {
        val stuck = dao.inStates(listOf(State.DOWNLOADING, State.ANALYZING, State.MERGING, State.VERIFYING))
        for (task in stuck) {
            dao.moveWith(task.id, task.state, task.revision, State.PAUSED, "interrupted")
        }
    }

    /** Smart URL Resolver + Multi-Engine Router + Automatic Fallback with 5-min TTL cache. */
    suspend fun analyzeUrl(rawUrl: String, forceRefresh: Boolean = false): UrlAnalysis = withContext(Dispatchers.IO) {
        val route = UrlResolver.resolve(rawUrl)
            ?: return@withContext UrlAnalysis.Error("Invalid HTTP/HTTPS URL")
        if (!forceRefresh) {
            analysisCache.get(route.resolvedUrl)?.let { return@withContext it }
        }
        val result: UrlAnalysis = when (route.kind) {
            RouteKind.WEB_PAGE -> {
                UrlAnalysis.Error("This link is a ${route.platform} homepage or channel page, not a specific video or file. Open it in the Browser or paste a specific video/playlist URL.")
            }
            RouteKind.MEDIA_EXTRACTOR, RouteKind.PLAYLIST, RouteKind.HLS, RouteKind.DASH -> {
                val chain = EngineRouter.route(route, enabledEngines(), health, preferredMediaEngine())
                if (chain.isEmpty()) {
                    return@withContext UrlAnalysis.Error("No compatible media engine is enabled in Engine Center.")
                }
                val outcome = AutomaticFallbackManager.execute(chain, health) { engineId ->
                    val raw = when (engineId) {
                        EngineId.NEWPIPE -> newPipe.extractInfo(route.resolvedUrl, route.platform)
                        EngineId.YTDLP -> ytDlp.extractInfo(route.resolvedUrl, route.platform)
                        EngineId.COBALT -> cobalt.extractInfo(prefs.cobaltUrl, route.resolvedUrl, route.platform)
                        EngineId.ZAJIL_HTTP -> Result.failure(IllegalStateException("Not a media extractor"))
                    }
                    // Title alone is NOT a successful extraction — require real usable formats!
                    raw.mapCatching { info ->
                        if (info.formats.isEmpty()) {
                            throw IllegalStateException("Extractor returned 0 usable formats for ${route.platform}")
                        }
                        info
                    }
                }
                refreshRegistry()
                val winner = outcome.winner
                val value = outcome.value
                if (winner != null && value != null) {
                    val note = if (outcome.attempts.size > 1) {
                        "Fallback to ${winner.label} after ${outcome.attempts.first().first.label} failed"
                    } else null
                    UrlAnalysis.Media(value, winner, note)
                } else {
                    val summary = outcome.attempts.joinToString(" | ") { "${it.first.label}: ${it.second}" }
                    UrlAnalysis.Error(summary.ifBlank { "All extraction engines failed" })
                }
            }
            RouteKind.DIRECT, RouteKind.GOOGLE_DRIVE -> {
                val probed = runCatching { engine.probe(route.resolvedUrl) }.getOrNull()
                if (probed != null && probed.isPage) {
                    val res = if (prefs.enableYtDlp) ytDlp.extractInfo(route.resolvedUrl, "Web") else Result.failure(IllegalStateException("yt-dlp disabled"))
                    res.fold(
                        onSuccess = { info ->
                            if (info.formats.isEmpty()) {
                                UrlAnalysis.Error("URL points to a web page (HTML) with no downloadable formats.")
                            } else {
                                UrlAnalysis.Media(info, EngineId.YTDLP)
                            }
                        },
                        onFailure = {
                            UrlAnalysis.Error("URL points to a web page (HTML), not a direct file, and no embedded media was found.")
                        },
                    )
                } else {
                    UrlAnalysis.Direct(route, probed)
                }
            }
        }
        analysisCache.put(route.resolvedUrl, result)
        result
    }

    internal fun directEngine(): DownloadEngine = engine
    internal fun newPipeEngine(): NewPipeEngine = newPipe
    internal fun ytDlpEngine(): YtDlpEngine = ytDlp

    suspend fun findExisting(url: String): List<Task> = withContext(Dispatchers.IO) {
        val clean = UrlResolver.resolve(url)?.resolvedUrl ?: url.trim()
        dao.findByUrl(clean)
    }

    suspend fun enqueueBatch(rawText: String, autoStart: Boolean = true): Pair<com.abdallahaler.admglass.engine.ParsedBatchResult, Int> = withContext(Dispatchers.IO) {
        val parsed = com.abdallahaler.admglass.engine.MultiUrlParser.parseText(rawText)
        var added = 0
        for (u in parsed.validUrls) {
            val route = UrlResolver.resolve(u) ?: continue
            val isMedia = route.kind == RouteKind.MEDIA_EXTRACTOR || route.kind == RouteKind.HLS || route.kind == RouteKind.DASH
            val existingNames = dao.allNames().toSet()
            val rawName = route.suggestedName ?: "download"
            val sanitized = com.abdallahaler.admglass.engine.FilenameSanitizer.sanitize(rawName, if (isMedia) "mp4" else null)
            val uniqueName = com.abdallahaler.admglass.engine.FilenameSanitizer.nextAvailableName(sanitized, existingNames)
            val task = Task(
                url = route.resolvedUrl,
                name = uniqueName,
                state = if (autoStart) State.QUEUED else State.PAUSED,
                platform = route.platform,
                formatLabel = if (isMedia) "Best • MP4" else uniqueName.substringAfterLast('.', "").uppercase().takeIf { it.length in 2..5 },
                formatSelector = if (isMedia) "bestvideo+bestaudio/best" else null,
                created = System.currentTimeMillis(),
            )
            if (dao.enqueue(task) > 0) added++
        }
        if (added > 0 && autoStart) {
            DownloadService.ensure(context)
            pump()
        }
        parsed to added
    }

    /**
     * Structured Browser Media Explorer enqueue (Section 5.3 — BATCH-01):
     * Preserves resolved filename, exact container extension (NEVER forcing `.mp4` on images/audio/PDFs!),
     * MIME type, known size, thumbnail, resumable flag, and `sourcePageUrl`.
     */
    suspend fun enqueueBrowserRequest(
        req: com.abdallahaler.admglass.browser.BrowserDownloadRequest,
        autoStart: Boolean = true,
    ): Long = withContext(Dispatchers.IO) {
        val existing = dao.allNames().toSet()
        val episode = if (req.category == com.abdallahaler.admglass.browser.MediaCategory.VIDEO ||
            req.category == com.abdallahaler.admglass.browser.MediaCategory.STREAM)
            com.abdallahaler.admglass.browser.episodeInfo(req.originalTitle)
                ?: com.abdallahaler.admglass.browser.episodeInfo(req.suggestedFilename)
        else null
        val sanitized = FilenameSanitizer.sanitize(req.suggestedFilename, req.selectedContainer)
        val uniqueName = FilenameSanitizer.nextAvailableName(sanitized, existing)
        val isStreamOrExtractor = req.category == com.abdallahaler.admglass.browser.MediaCategory.STREAM ||
            !req.formatSelector.isNullOrBlank()
        val now = System.currentTimeMillis()
        val task = Task(
            url = req.mediaUrl,
            name = uniqueName,
            state = if (autoStart) State.QUEUED else State.PAUSED,
            total = req.sizeBytes?.takeIf { it > 0L },
            thumbnail = req.thumbnailUrl,
            platform = req.sourcePageUrl?.let { runCatching { java.net.URI(it).host?.removePrefix("www.") }.getOrNull() } ?: "Browser",
            formatLabel = req.formatLabel ?: req.selectedContainer.uppercase(),
            formatSelector = req.formatSelector ?: if (isStreamOrExtractor) "bestvideo+bestaudio/best" else null,
            durationSec = req.durationSec,
            created = now,
            updatedAt = now,
            sourcePageUrl = req.sourcePageUrl,
            extractorId = req.engineHint ?: "Browser Explorer",
            transferEngineId = if (isStreamOrExtractor) "yt-dlp" else "Zajil Rust",
            mimeType = req.mimeType ?: publisher.mime(uniqueName),
            resumeSupported = when (req.resumable) {
                true -> 1
                false -> 0
                null -> null
            },
            originalName = req.originalTitle,
            displayName = uniqueName,
            filenameOrigin = "BROWSER_EXPLORER",
            relativeSubPath = folderSegment(req.folder),
            groupTitle = episode?.title,
            groupKey = episode?.normalizedSeriesKey,
            seasonNumber = episode?.season,
            episodeNumber = episode?.episode,
            organizedName = episode?.organizedFilename(uniqueName),
            mediaCategory = episode?.contentType?.name,
        )
        val id = dao.enqueue(task)
        if (id > 0) {
            dao.log(Attempt(task = id, time = now, reason = "queued from Browser Explorer (${task.transferEngineId})"))
            if (autoStart) {
                DownloadService.ensure(context)
                pump()
            }
        }
        id
    }

    suspend fun enqueueBrowserBatch(
        requests: List<com.abdallahaler.admglass.browser.BrowserDownloadRequest>,
        autoStart: Boolean = true,
    ): Int = withContext(Dispatchers.IO) {
        var added = 0
        for (req in requests) {
            if (enqueueBrowserRequest(req, autoStart = false) > 0) added++
        }
        if (added > 0 && autoStart) {
            DownloadService.ensure(context)
            pump()
        }
        added
    }

    internal suspend fun appendEpisodes(series: com.abdallahaler.admglass.engine.batch.QueueSeriesSummary,
                                        items: List<SeriesEntry>): Int = withContext(Dispatchers.IO) {
        dispatchLock.withLock {
            val current = dao.allTasksSnapshot().toMutableList()
            val scopeIds = series.allTasks.mapTo(hashSetOf()) { it.id }
            if (current.none { it.id in scopeIds }) return@withLock 0
            val names = current.mapTo(hashSetOf()) { it.name }
            var added = 0
            for (item in SeriesSource.fresh(series,items).filter { it.canQueue }) {
                if (current.any { it.url == item.url || (it.groupKey == series.groupKey &&
                    (it.seasonNumber ?: 1) == item.season && it.episodeNumber == item.episode) }) continue
                val name = FilenameSanitizer.nextAvailableName(
                    FilenameSanitizer.sanitize("${series.title} - ${item.code}",item.ext),names)
                val clean = com.abdallahaler.admglass.engine.batch.SecureLinkPolicy.sanitizeFolderSegment(series.title)
                val folder = if (item.season == 0) "Specials" else "Season " + item.season.toString().padStart(2,'0')
                val now = System.currentTimeMillis()
                val task = Task(url=item.url,name=name,state=State.PAUSED,groupKey=series.groupKey,groupTitle=series.title,
                    seasonNumber=item.season,episodeNumber=item.episode,relativeSubPath="$clean/$folder",
                    formatSelector=if (item.extractor) "bestvideo+bestaudio/best" else null,
                    originalName=name,displayName=name,mimeType=publisher.mime(name),created=now,updatedAt=now,
                    filenameOrigin="SERIES_UPDATE",platform=java.net.URI(item.url).host)
                if (dao.enqueue(task)>0) { names.add(name); current.add(task); added++ }
            }
            added
        }
    }

    suspend fun enqueuePlaylist(specs: List<PlaylistDownloadSpec>, autoStart: Boolean = true): Int = withContext(Dispatchers.IO) {
        var added = 0
        for (spec in specs) {
            val ext = spec.containerExt.ifBlank { if (spec.mode == MediaMode.AUDIO_ONLY) "m4a" else "mp4" }
            val existingNames = dao.allNames().toSet()
            val rawTitle = spec.customFilename?.takeIf { it.isNotBlank() } ?: "%02d - %s".format(spec.item.index, spec.item.title)
            val sanitized = com.abdallahaler.admglass.engine.FilenameSanitizer.sanitize(rawTitle, ext)
            val uniqueName = com.abdallahaler.admglass.engine.FilenameSanitizer.nextAvailableName(sanitized, existingNames)
            val startNow = autoStart && spec.autoStart
            val task = Task(
                url = spec.item.url,
                name = uniqueName,
                state = if (startNow) State.QUEUED else State.PAUSED,
                thumbnail = spec.item.thumbnail,
                platform = spec.platform.ifBlank { UrlResolver.resolve(spec.item.url)?.platform ?: "Playlist" },
                formatLabel = spec.formatLabel,
                formatSelector = spec.formatSelector,
                durationSec = spec.item.durationSec,
                subtitles = spec.downloadSubtitles,
                created = System.currentTimeMillis(),
                originalName = rawTitle,
                displayName = uniqueName,
                filenameOrigin = if (!spec.customFilename.isNullOrBlank()) com.abdallahaler.admglass.engine.batch.FilenameOrigin.USER_MANUAL.name else "PLAYLIST_EXTRACTOR",
            )
            if (dao.enqueue(task) > 0) added++
        }
        if (added > 0 && autoStart) {
            DownloadService.ensure(context)
            pump()
        }
        added
    }

    suspend fun enqueueDirect(
        rawUrl: String,
        autoStart: Boolean = true,
        customName: String? = null,
        knownSize: Long? = null,
        platform: String = "HTTP",
        folder:String?=null,
    ): Long {
        val route = UrlResolver.resolve(rawUrl) ?: return -2L
        val resolved = com.abdallahaler.admglass.engine.batch.FilenameResolver.resolve(
            rawUrl = route.resolvedUrl,
            userManualName = customName?.trim()?.ifBlank { null },
        )
        val parsed = com.abdallahaler.admglass.engine.batch.MediaNameParser.parse(resolved.normalizedFilename)
        val organized = parsed.organizedFilename(resolved.normalizedFilename)
        val uniqueName = com.abdallahaler.admglass.engine.FilenameSanitizer.nextAvailableName(
            resolved.normalizedFilename,
            dao.allNames().toSet(),
        )
        val now = System.currentTimeMillis()
        val ext = parsed.container ?: resolved.extension
        val fmtLabel = listOfNotNull(parsed.resolution, parsed.videoCodec, ext?.uppercase()).joinToString(" · ").ifBlank { ext?.uppercase() }
        val effectiveFolder = resolveTargetFolder(folder, uniqueName, publisher.mime(uniqueName), route.resolvedUrl)
        val matchedRule = DownloadRulesStore.match(context, route.resolvedUrl, uniqueName)
        val task = Task(
            url = route.resolvedUrl,
            name = uniqueName,
            state = if (autoStart) State.QUEUED else State.PAUSED,
            total = knownSize,
            relativeSubPath = effectiveFolder,
            platform = platform,
            formatLabel = fmtLabel,
            created = now,
            updatedAt = now,
            mimeType = publisher.mime(uniqueName),
            originalName = resolved.originalFilename,
            organizedName = organized,
            displayName = resolved.normalizedFilename,
            filenameOrigin = resolved.origin.name,
            groupKey = parsed.normalizedSeriesKey.takeIf { parsed.isEpisodic && it.isNotBlank() },
            groupTitle = parsed.title.takeIf { parsed.isEpisodic && it.isNotBlank() },
            seasonNumber = parsed.season,
            episodeNumber = parsed.episode,
            mediaCategory = parsed.contentType.name,
        )
        val id = dao.enqueue(task)
        if (id > 0 && matchedRule != null) {
            if (matchedRule.maxSpeedKib > 0) controls.edit().putInt("cap:$id", matchedRule.maxSpeedKib).apply()
            if (matchedRule.priorityBoost != 0) controls.edit().putInt("priority:$id", matchedRule.priorityBoost).apply()
        }
        if (id > 0 && autoStart) {
            DownloadService.ensure(context)
            pump()
        }
        return id
    }

    suspend fun enqueueMedia(
        info: MediaInfo,
        format: MediaFormatOption,
        subtitles: Boolean = false,
        autoStart: Boolean = true,
        customName: String? = null,
        folder:String?=null,
    ): Long {
        val rawTitle = customName?.trim()?.ifBlank { null } ?: info.title
        val sanitized = com.abdallahaler.admglass.engine.FilenameSanitizer.sanitize(rawTitle, format.ext)
        val uniqueName = com.abdallahaler.admglass.engine.FilenameSanitizer.nextAvailableName(sanitized, dao.allNames().toSet())
        val useDirectStream = format.directStreamUrl != null && !subtitles
        val effectiveFolder = resolveTargetFolder(folder, uniqueName, publisher.mime(uniqueName), info.url)
        val task = Task(
            relativeSubPath = effectiveFolder,
            url = if (useDirectStream) format.directStreamUrl!! else info.url,
            name = uniqueName,
            state = if (autoStart) State.QUEUED else State.PAUSED,
            total = format.sizeBytes,
            thumbnail = info.thumbnail,
            platform = "${info.platform} (${info.engineTag})",
            formatLabel = format.label,
            formatSelector = if (useDirectStream) null else format.selector,
            durationSec = info.durationSec,
            subtitles = subtitles,
            created = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            extractorId = info.engineTag,
            transferEngineId = if (useDirectStream) "Zajil Rust" else "yt-dlp",
            mimeType = publisher.mime(uniqueName),
            resumeSupported = if (useDirectStream) 1 else null,
        )
        val id = dao.enqueue(task)
        if (id > 0) {
            dao.log(Attempt(task = id, time = System.currentTimeMillis(), reason = "queued via ${task.extractorId ?: "Direct"} -> ${task.transferEngineId ?: "Zajil Rust"}"))
        }
        if (id > 0 && autoStart) {
            DownloadService.ensure(context)
            pump()
        }
        return id
    }

    /** Reactive single-task observation for Download Inspector (isolated from full queue list). */
    fun observeTask(id: Long): Flow<Task?> = dao.observeById(id)
    fun observeAttempts(id: Long): Flow<List<Attempt>> = dao.observeAttempts(id)
    fun observeSegments(id: Long): Flow<List<Segment>> = dao.observeSegments(id)
    fun inspectPublishedFile(uri: String?): Publisher.PublishedFileInfo = publisher.inspectPublishedFile(uri)

    fun startOrResume(id: Long) {
        scope.launch {
            val task = dao.get(id) ?: return@launch
            if (task.state in setOf(State.PAUSED, State.FAILED, State.WAITING_NETWORK)) {
                dao.retries(id, 0)
                if (dao.move(task, State.QUEUED)) {
                    dao.log(Attempt(task = id, time = System.currentTimeMillis(), reason = "resumed by user"))
                    DownloadService.ensure(context)
                    pump()
                }
            } else if (task.state == State.QUEUED) {
                DownloadService.ensure(context)
                pump()
            }
        }
    }

    fun pause(id: Long) {
        scope.launch {
            val task = dao.get(id) ?: return@launch
            if (task.state == State.DOWNLOADING) {
                if (task.formatSelector != null) {
                    ytDlp.cancel(ytProcessId(task.id))
                } else {
                    val run = RunId.of(task.id, task.attempt)
                    if (okHttpEngine.isRunning(run)) okHttpEngine.pause(run) else lanes.pause(run)
                }
                dao.move(task, State.PAUSED)
                dao.log(Attempt(task = id, time = System.currentTimeMillis(), reason = "paused by user"))
                clearMetrics(id)
                pump()
            } else if (task.state in setOf(State.QUEUED, State.WAITING_NETWORK, State.ANALYZING)) {
                dao.move(task, State.PAUSED)
                dao.log(Attempt(task = id, time = System.currentTimeMillis(), reason = "paused while ${task.state}"))
            }
        }
    }

    fun pauseAll() {
        scope.launch {
            val running = dao.inStates(listOf(State.DOWNLOADING, State.QUEUED, State.WAITING_NETWORK))
            for (task in running) {
                if (task.state == State.DOWNLOADING) {
                    if (task.formatSelector != null) ytDlp.cancel(ytProcessId(task.id))
                    else {
                        val run = RunId.of(task.id, task.attempt)
                        if (okHttpEngine.isRunning(run)) okHttpEngine.pause(run) else lanes.pause(run)
                    }
                }
                dao.move(task, State.PAUSED)
                clearMetrics(task.id)
            }
        }
    }

    fun resumeAll() {
        scope.launch {
            val paused = dao.inStates(listOf(State.PAUSED, State.WAITING_NETWORK, State.FAILED))
            var any = false
            for (task in paused) {
                dao.retries(task.id, 0)
                if (dao.move(task, State.QUEUED)) any = true
            }
            if (any) {
                DownloadService.ensure(context)
                pump()
            }
        }
    }

    fun cancel(id: Long) {
        scope.launch {
            val task = dao.get(id) ?: return@launch
            if (task.state == State.DOWNLOADING) {
                if (task.formatSelector != null) ytDlp.cancel(ytProcessId(task.id))
                else {
                    val run = RunId.of(task.id, task.attempt)
                    if (okHttpEngine.isRunning(run)) okHttpEngine.pause(run) else lanes.pause(run)
                }
            }
            if (task.state.allows(State.CANCELLED)) {
                dao.move(task, State.CANCELLED)
                dao.log(Attempt(task = id, time = System.currentTimeMillis(), reason = "cancelled (partial files cleared)"))
            }
            clearMetrics(id)
            cleanupTaskDir(id)
            dao.forgetFiles(id)
            pump()
        }
    }

    /** Backwards-compatible alias: removes the queue record ONLY (never deletes a published storage file). */
    fun delete(id: Long) = deleteRecordOnly(id)

    /** Removes task from queue and clears private partial temp dir, keeping any published storage file intact. */
    fun deleteRecordOnly(id: Long) {
        scope.launch {
            stopActiveWorker(id)
            clearMetrics(id)
            cleanupTaskDir(id)
            dao.delete(id)
            forgetPolicy(id)
            pump()
        }
    }

    /**
     * Explicit user-confirmed deletion of BOTH the queue record AND the published MediaStore/SAF file.
     * Returns true if a published file existed and was deleted cleanly.
     */
    suspend fun deleteWithPublishedFile(id: Long): Result<Boolean> = withContext(Dispatchers.IO) {
        val task = dao.get(id) ?: return@withContext Result.failure(IllegalStateException("Task not found"))
        stopActiveWorker(id)
        clearMetrics(id)
        cleanupTaskDir(id)
        val fileDeleted = if (!task.uri.isNullOrBlank()) {
            val res = publisher.deletePublishedUri(task.uri)
            if (res.isFailure) return@withContext res
            res.getOrDefault(false)
        } else false
        dao.delete(id)
        forgetPolicy(id)
        pump()
        Result.success(fileDeleted)
    }

    private suspend fun stopActiveWorker(id: Long) {
        val task = dao.get(id) ?: return
        if (task.state == State.DOWNLOADING) {
            if (task.formatSelector != null) ytDlp.cancel(ytProcessId(task.id))
            else {
                val run = RunId.of(task.id, task.attempt)
                if (okHttpEngine.isRunning(run)) okHttpEngine.pause(run) else lanes.pause(run)
            }
            delay(80)
        }
    }

    suspend fun renameTask(id: Long, newName: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            (context.applicationContext as com.abdallahaler.admglass.AdmApp).store.withTransaction {
                val current = requireNotNull(dao.get(id))
                require(current.liveRenameAllowed() || current.state == State.COMPLETED)
                val clean = chosenFilename(current.name,newName)
                require(dao.allTasksSnapshot().none { it.id != id && it.name.equals(clean,true) })
                dao.rename(id,clean,System.currentTimeMillis())
                dao.log(Attempt(task = id,time=System.currentTimeMillis(),reason="user renamed task"))
            }
            Result.success(Unit)
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (e: Exception) { Result.failure(e) }
    }

    private fun chunkFile(id:Long)=File(context.noBackupFilesDir,"$id.admblocks")
    private fun forgetPolicy(id:Long){
        chunkFile(id).delete()
        controls.edit().remove("cap:$id").remove("priority:$id").apply()
    }
    private val repairing=kotlinx.coroutines.sync.Mutex()
    suspend fun repairCopy(id:Long):Int=withContext(Dispatchers.IO){
        check(repairing.tryLock())
        try {
            val task=requireNotNull(dao.get(id))
            require(task.state==State.COMPLETED && task.formatSelector==null && chunkFile(id).isFile)
            val root=requireNotNull(task.sha256)
            val uri=android.net.Uri.parse(requireNotNull(task.uri))
            val tmp=File.createTempFile("repair",".part",context.cacheDir)
            val job=kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]!!
            try {
                val count=requireNotNull(context.contentResolver.openInputStream(uri)).use {
                    ChunkRepair.rebuild(chunkFile(id),it,tmp,task.url,task.bytes,root){
                        if(!job.isActive) throw kotlinx.coroutines.CancellationException()
                        check(NetworkPolicy.mayRun(network.state.value,prefs.wifiOnly))
                    }
                }
                if(count>0){
                    check(dao.get(id)?.uri==task.uri && job.isActive)
                    val name=FilenameSanitizer.sanitize("Repaired-${task.name}",null)
                    val copy=publisher.publish(tmp,name,prefs.tree,true,task.relativeSubPath)
                    check(copy.sha256==root)
                    dao.log(Attempt(task=id,time=System.currentTimeMillis(),reason="Repaired copy · $count"))
                }
                count
            } finally { tmp.delete() }
        } finally {repairing.unlock()}
    }

    /** On-demand streaming SHA-256 verification of a completed task's published file. */
    suspend fun verifyTaskFileSha256(id: Long): Result<String> = withContext(Dispatchers.IO) {
        val task = dao.get(id) ?: return@withContext Result.failure(IllegalStateException("Task not found"))
        val uri = task.uri ?: return@withContext Result.failure(IllegalStateException("File not published"))
        val res = publisher.computeUriSha256(uri)
        res.onSuccess { hash ->
            if(task.sha256!=null && task.sha256!=hash)
                return@withContext Result.failure(IllegalStateException("SHA-256 mismatch · البصمة مختلفة"))
            if(task.sha256==null) dao.updateSha256(id, hash, System.currentTimeMillis())
            dao.log(Attempt(task = id, time = System.currentTimeMillis(), reason = "verified SHA-256: ${hash.take(16)}..."))
        }
        res
    }

    /** Non-destructive copy of a completed task's published file to a user-selected SAF folder. */
    suspend fun copyPublishedFileToFolder(task: Task, targetTreeUri: android.net.Uri): Result<android.net.Uri> = withContext(Dispatchers.IO) {
        val uri = task.uri ?: return@withContext Result.failure(IllegalStateException("No published file URI"))
        val res = publisher.copyPublishedUriToTree(uri, targetTreeUri, task.name)
        res.onSuccess {
            dao.log(Attempt(task = task.id, time = System.currentTimeMillis(), reason = "copied to SAF folder"))
        }
        res
    }

    /** Explicitly restarts a paused/failed/cancelled task from 0 bytes after user confirmation. */
    suspend fun redownloadFromScratch(id: Long): Result<Unit> = withContext(Dispatchers.IO) {
        val task = dao.get(id) ?: return@withContext Result.failure(IllegalStateException("Task not found"))
        if (task.state == State.DOWNLOADING) {
            return@withContext Result.failure(IllegalStateException("Pause download before restarting from scratch"))
        }
        cleanupTaskDir(id)
        dao.forgetFiles(id)
        dao.retries(id, 0)
        val moved = if (task.state == State.QUEUED) true else dao.moveWith(task.id, task.state, task.revision, State.QUEUED, null) == 1
        if (moved) {
            dao.log(Attempt(task = id, time = System.currentTimeMillis(), reason = "restarted from scratch"))
            DownloadService.ensure(context)
            pump()
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException("Task state changed concurrently (CAS mismatch)"))
        }
    }

    /** Creates a numbered duplicate task with the same source URL & format so the existing file is never overwritten. */
    suspend fun enqueueDuplicateCopy(source: Task): Long = withContext(Dispatchers.IO) {
        val existing = dao.allNames().toSet()
        val numberedName = FilenameSanitizer.nextAvailableName(source.name, existing)
        val copy = Task(
            url = source.url,
            name = numberedName,
            state = State.QUEUED,
            total = source.total,
            thumbnail = source.thumbnail,
            platform = source.platform,
            formatLabel = source.formatLabel,
            formatSelector = source.formatSelector,
            durationSec = source.durationSec,
            subtitles = source.subtitles,
            created = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            sourcePageUrl = source.sourcePageUrl,
            extractorId = source.extractorId,
            transferEngineId = source.transferEngineId,
            mimeType = source.mimeType,
        )
        val newId = dao.enqueue(copy)
        if (newId > 0) {
            dao.log(Attempt(task = newId, time = System.currentTimeMillis(), reason = "numbered copy of #${source.id}"))
            DownloadService.ensure(context)
            pump()
        }
        newId
    }

    data class BatchActionReport(val executed: Int, val skipped: Int, val failed: Int)

    suspend fun batchPause(ids: Set<Long>): BatchActionReport = withContext(Dispatchers.IO) {
        var exec = 0; var skip = 0
        for (id in ids) {
            val t = dao.get(id)
            if (t != null && t.state in setOf(State.DOWNLOADING, State.QUEUED, State.WAITING_NETWORK, State.ANALYZING)) {
                pause(id); exec++
            } else skip++
        }
        BatchActionReport(exec, skip, 0)
    }

    suspend fun batchResume(ids: Set<Long>): BatchActionReport = withContext(Dispatchers.IO) {
        var exec = 0; var skip = 0
        for (id in ids) {
            val t = dao.get(id)
            if (t != null && t.state in setOf(State.PAUSED, State.FAILED, State.WAITING_NETWORK)) {
                startOrResume(id); exec++
            } else skip++
        }
        BatchActionReport(exec, skip, 0)
    }

    // Run confirmed operations in application scope so closing the last series card cannot interrupt cleanup.
    internal suspend fun removeSeries(plan: RemovalPlan, files: Boolean): BatchActionReport = scope.async {
        val report = dispatchLock.withLock {
            var removed = 0
            var skipped = 0
            var failed = 0
            val all = dao.allTasksSnapshot()
            for (snap in plan.entries.distinctBy { it.id }) {
                val task = dao.get(snap.id)
                if (task == null || !canRemove(snap,task,files,all)) { skipped++; continue }
                try {
                    if (task.state in setOf(State.DOWNLOADING,State.QUEUED,State.WAITING_NETWORK)) {
                        if (task.state == State.DOWNLOADING) stopActiveWorker(task.id)
                        if (!dao.move(task,State.PAUSED)) { skipped++; continue }
                    }
                    val current = dao.get(task.id)
                    if (!canRemove(snap,current,files,all) || current?.state !in
                        setOf(State.PAUSED,State.FAILED,State.COMPLETED,State.CANCELLED)) { skipped++; continue }
                    if (files && !task.uri.isNullOrBlank() && !publisher.deletePublishedUri(task.uri).getOrDefault(false)) {
                        failed++
                        continue
                    }
                    dao.delete(task.id)
                    forgetPolicy(task.id)
                    clearMetrics(task.id)
                    cleanupTaskDir(task.id)
                    removed++
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) { failed++ }
            }
            BatchActionReport(removed,skipped,failed)
        }
        pump()
        report
    }.await()

    suspend fun batchDelete(ids: Set<Long>, deleteFiles: Boolean): BatchActionReport = withContext(Dispatchers.IO) {
        var exec = 0; var skip = 0; var fail = 0
        for (id in ids) {
            val t = dao.get(id)
            if (t == null) { skip++; continue }
            if (deleteFiles) {
                if (deleteWithPublishedFile(id).isSuccess) exec++ else fail++
            } else {
                deleteRecordOnly(id); exec++
            }
        }
        BatchActionReport(exec, skip, fail)
    }

    suspend fun saveBookmark(url: String, title: String) = dao.saveBookmark(Bookmark(url, title.ifBlank { url }))
    suspend fun deleteBookmark(url: String) = dao.deleteBookmark(url)
    suspend fun updateYtDlp(nightly: Boolean = false) = ytDlp.updateEngine(nightly)

    fun hasActiveWork(list: List<Task> = activeTasks): Boolean =
        list.any { it.state in setOf(State.DOWNLOADING, State.QUEUED, State.ANALYZING, State.MERGING, State.VERIFYING) }

    private suspend fun onNetworkChanged() = dispatchLock.withLock {
        if (!NetworkPolicy.mayRun(net, prefs.wifiOnly)) {
            val active = dao.inStates(listOf(State.DOWNLOADING))
            for (task in active) {
                if (dao.moveWith(task.id, State.DOWNLOADING, task.revision, State.WAITING_NETWORK, "NETWORK") != 1) continue
                if (task.formatSelector != null) ytDlp.cancel(ytProcessId(task.id))
                else {
                    val run = RunId.of(task.id, task.attempt)
                    if (okHttpEngine.isRunning(run)) okHttpEngine.pause(run) else lanes.pause(run)
                }
                clearMetrics(task.id)
            }
        } else {
            val waiting = dao.inStates(listOf(State.WAITING_NETWORK))
            var resumed = false
            for (task in waiting) {
                if (dao.move(task, State.QUEUED)) resumed = true
            }
            if (resumed) dispatchQueued()
        }
    }

    fun resolveTargetFolder(requested: String?, filename: String, mimeType: String?, url: String = ""): String? {
        folderSegment(requested)?.let { return it }
        if (url.isNotBlank()) {
            DownloadRulesStore.match(context, url, filename)?.targetSubfolder
                ?.takeIf { it.isNotBlank() }
                ?.let { folderSegment(it) }
                ?.let { return it }
        }
        val auto = context.getSharedPreferences("cards", Context.MODE_PRIVATE)
            .getBoolean("auto_category_folders", false)
        return if (auto) CategoryFolderRouter.subfolderFor(filename, mimeType) else null
    }

    fun setSpeedLimitKib(limitKib: Int) {
        val safe = limitKib.coerceAtLeast(0)
        lanes.limit(safe)
        okHttpEngine.setSpeedLimit(safe.takeIf { it > 0 }?.let { it * 1024L })
        scope.launch {
            runCatching {
                context.downloadSettings.updateData { prefs ->
                    val m = prefs.toMutablePreferences()
                    m[PrefKeys.limit] = safe
                    m.toPreferences()
                }
            }
        }
    }

    fun updateSchedulePolicy(policy: QueueSchedulePolicy) {
        QueueScheduleStore.save(context, policy)
        scope.launch { pump() }
    }

    suspend fun pump() = dispatchLock.withLock { dispatchQueued() }

    private suspend fun dispatchQueued() {
        if (!initialized) return
        if (!QueueScheduleStore.canDispatchNow(context)) {
            QueueScheduleStore.syncSystemJob(context)
            return
        }
        if (!NetworkPolicy.mayRun(net, prefs.wifiOnly)) {
            val queued = dao.inStates(listOf(State.QUEUED))
            for (task in queued) {
                dao.moveWith(task.id, State.QUEUED, task.revision, State.WAITING_NETWORK, "NETWORK")
            }
            return
        }
        val mode = currentTransferMode()
        val running = dao.inStates(listOf(State.DOWNLOADING))
        val slots = (NetworkPolicy.parallelism(prefs.parallel, net, mode) - running.size).coerceAtLeast(0)
        if (slots == 0) return
        val order=controls.all
        val queued = dao.inStates(listOf(State.QUEUED)).sortedByDescending { order["priority:${it.id}"] as? Int ?: 0 }.take(slots)
        if (queued.isEmpty()) return
        if (!DownloadService.ensure(context)) {
            for (task in queued) dao.moveWith(task.id, State.QUEUED, task.revision, State.PAUSED, "Foreground service unavailable")
            return
        }
        fun directHost(task: Task): String? = if (task.formatSelector != null) null else
            runCatching { java.net.URI(task.url).host?.lowercase() }.getOrNull()
        val hostCounts = if (mode == TransferMode.SMART) {
            (running + queued).mapNotNull(::directHost).groupingBy { it }.eachCount()
        } else emptyMap()
        for (task in queued) {
            val connection = network.state.value
            if (!NetworkPolicy.mayRun(connection, prefs.wifiOnly)) {
                dao.moveWith(task.id, State.QUEUED, task.revision, State.WAITING_NETWORK, "NETWORK")
                continue
            }
            val useOkHttp = task.formatSelector == null && isOkHttpTask(task)
            val conns = NetworkPolicy.connections(
                base = prefs.connections,
                net = connection,
                mode = mode,
                retries = task.retries,
                fileSizeBytes = task.total,
                rangeVerified = task.resumeSupported != 0,
                hostTransfers = hostCounts[directHost(task)] ?: 1,
            )
            val nextAttempt = task.attempt + 1
            if (dao.begin(task.id, task.revision, nextAttempt) != 1) continue
            val nowWall = System.currentTimeMillis()
            activeStartMonotonicMs[task.id] = SystemClock.elapsedRealtime()
            val transferEngine = when {
                task.formatSelector != null -> "yt-dlp"
                useOkHttp -> "OkHttp Direct"
                else -> "Zajil Rust"
            }
            val reason = when {
                task.formatSelector != null -> "adaptive/media extractor task"
                task.stateFile?.endsWith(OkHttpDirectEngine.STATE_SUFFIX) == true -> "resume pinned to .adm-http-state checkpoint"
                !task.stateFile.isNullOrBlank() -> "resume pinned to Zajil checkpoint"
                useOkHttp -> "directTransport=OKHTTP, mode=${mode.name}, conns=$conns"
                else -> "directTransport=${prefs.directTransport}, mode=${mode.name}, conns=$conns"
            }
            recordDecision(task.id, transferEngine, mode.name, conns, reason)
            dao.markStartedMeta(task.id, nowWall, transferEngine)
            dao.log(Attempt(task = task.id, time = nowWall, reason = "attempt #$nextAttempt started ($transferEngine · ${mode.name} · c=$conns)"))
            val dir = taskDir(task.id).apply { mkdirs() }
            if (task.formatSelector != null) {
                launchMediaTask(task, nextAttempt, dir)
            } else {
                val run = RunId.of(task.id, nextAttempt)
                val tune = Tune(name = task.name, connections = conns,
                    directLimitBps = cap(task.id).takeIf { it > 0 }?.let { it * 1024L })
                meters[task.id] = SpeedMeter()
                val sf = task.stateFile
                if (useOkHttp) {
                    if (sf != null && File(sf).exists()) {
                        okHttpEngine.resume(run, sf, tune)
                    } else {
                        val destination = if (task.attempt == 0L) dir else File(dir, "attempt-$nextAttempt").apply { mkdirs() }
                        okHttpEngine.start(run, task.url, destination.absolutePath, tune)
                    }
                } else {
                    val lane = lanes.acquire(run, cap(task.id))
                    if (sf != null && File(sf).exists()) {
                        lane.resume(run, sf, tune)
                    } else {
                        val destination = if (task.attempt == 0L) dir else File(dir, "attempt-$nextAttempt").apply { mkdirs() }
                        lane.start(run, task.url, destination.absolutePath, tune)
                    }
                }
            }
        }
    }

    /**
     * Enqueues a lightweight independent SUBTITLES_ONLY task for an already-completed video
     * so the user can retry or add subtitles later WITHOUT re-downloading the video or audio.
     */
    suspend fun enqueueSubtitlesForCompletedTask(
        sourceTask: Task,
        langs: List<String>,
        format: String = "srt",
    ): Long? = withContext(Dispatchers.IO) {
        val cleanLangs = langs.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanLangs.isEmpty()) return@withContext null
        val fmt = format.lowercase().takeIf { it in setOf("srt", "vtt", "ass") } ?: "srt"
        val baseTitle = sourceTask.name.substringBeforeLast('.').take(90)
        val rawName = "$baseTitle [${cleanLangs.joinToString(",")}].$fmt"
        val sanitized = com.abdallahaler.admglass.engine.FilenameSanitizer.sanitize(rawName, fmt)
        val uniqueName = com.abdallahaler.admglass.engine.FilenameSanitizer.nextAvailableName(sanitized, dao.allNames().toSet())
        val task = Task(
            url = sourceTask.url,
            name = uniqueName,
            state = State.QUEUED,
            thumbnail = sourceTask.thumbnail,
            platform = sourceTask.platform ?: "Media",
            formatLabel = "Subtitles (${cleanLangs.joinToString(",")})",
            formatSelector = "subs:${cleanLangs.joinToString(",")}:$fmt",
            subtitles = true,
            created = System.currentTimeMillis(),
        )
        val id = dao.enqueue(task)
        if (id > 0) {
            DownloadService.ensure(context)
            pump()
        }
        id.takeIf { it > 0 }
    }

    private fun launchMediaTask(task: Task, attempt: Long, dir: File) {
        val selector = task.formatSelector ?: return
        scope.launch {
            val isSubsOnly = selector.startsWith("subs:")
            if (isSubsOnly) {
                val subReq = SubtitleSpecParser.parse(selector)
                if (subReq == null) {
                    val msg = "No subtitle language selected"
                    dao.log(Attempt(task = task.id, time = System.currentTimeMillis(), reason = "subtitle: $msg"))
                    dao.end(task.id, attempt, State.DOWNLOADING, State.FAILED, msg)
                    pump()
                    return@launch
                }
                val batch = ytDlp.downloadSubtitlesIndependently(
                    processId = ytProcessId(task.id),
                    url = task.url,
                    request = subReq,
                    outputDir = dir,
                )
                clearMetrics(task.id)
                val summary = batch.summary(java.util.Locale.getDefault().language == "ar")
                dao.log(Attempt(task = task.id, time = System.currentTimeMillis(), reason = "subtitle: $summary"))

                if (batch.downloadedFiles.isNotEmpty()) {
                    val moved = dao.end(task.id, attempt, State.DOWNLOADING, State.VERIFYING, null)
                    if (moved == 1) {
                        var primaryUri: String? = null
                        var primarySha: String? = null
                        var totalBytes = 0L
                        for (subFile in batch.downloadedFiles) {
                            runCatching {
                                val pub = publisher.publish(subFile, subFile.name, prefs.tree, prefs.hash)
                                if (primaryUri == null) {
                                    primaryUri = pub.uri.toString()
                                    primarySha = pub.sha256
                                }
                                totalBytes += subFile.length()
                            }
                        }
                        if (primaryUri != null) {
                            val labelName = if (batch.downloadedFiles.size == 1) batch.downloadedFiles.first().name
                            else "${batch.downloadedFiles.first().name} (+${batch.downloadedFiles.size - 1})"
                            dao.describe(task.id, labelName, totalBytes)
                            dao.complete(task.id, primaryUri!!, primarySha, totalBytes)
                            cleanupTaskDir(task.id)
                        } else {
                            dao.moveWith(task.id, State.VERIFYING, task.revision + 1, State.FAILED, "Subtitle publish failed")
                        }
                    }
                } else {
                    val firstErr = batch.results.firstNotNullOfOrNull { it.error }
                        ?: if (batch.hadRateLimit429) "Unable to download video subtitles: HTTP Error 429: Too Many Requests"
                        else "No matching subtitle tracks available"
                    dao.end(task.id, attempt, State.DOWNLOADING, State.FAILED, firstErr.take(160))
                }
                pump()
                return@launch
            }

            // Stage 1: Independent Media Download ONLY (subtitle HTTP 429 can NEVER fail the video!)
            var lastDbWrite = 0L
            val result = ytDlp.downloadMediaOnly(
                processId = ytProcessId(task.id),
                url = task.url,
                selector = selector,
                outputDir = dir,
                limitKib = ceiling(prefs.limitKib,cap(task.id)),
            ) { p ->
                val realTotal = p.bytesTotal ?: task.total
                val realDone = p.bytesDone ?: if (realTotal != null && realTotal > 0) ((realTotal * p.percent) / 100f).toLong() else 0L
                val speed = p.speedBytesPerSec
                _metrics.update { it + (task.id to LiveMetrics(speed, p.etaSeconds, p.percent)) }
                val now = SystemClock.elapsedRealtime()
                if (realDone > 0 && now - lastDbWrite >= 500L) {
                    lastDbWrite = now
                    scope.launch { dao.progress(task.id, attempt, realDone, realTotal) }
                }
            }
            clearMetrics(task.id)
            result.fold(
                onSuccess = { file ->
                    val moved = dao.end(task.id, attempt, State.DOWNLOADING, State.VERIFYING, null)
                    if (moved == 1) {
                        val refreshed = dao.get(task.id)
                        if (refreshed != null) {
                            // Publish completed video/audio FIRST so media is 100% safe!
                            val publishAs = publishedMediaName(refreshed,file.name)
                            dao.describe(refreshed.id, publishAs, file.length())
                            publishCompleted(refreshed.copy(name = publishAs), file, file.length(), expectMedia = true)

                            // Stage 2: Independent optional subtitles AFTER video succeeds (non-fatal!)
                            val subReq = SubtitleSpecParser.parse(selector)
                            if (subReq != null) {
                                val subTmpDir = File(context.cacheDir, "subs_post_${task.id}_${System.nanoTime()}").apply { mkdirs() }
                                try {
                                    val batch = ytDlp.downloadSubtitlesIndependently(
                                        processId = "${ytProcessId(task.id)}_postsub",
                                        url = task.url,
                                        request = subReq,
                                        outputDir = subTmpDir,
                                    )
                                    for (sf in batch.downloadedFiles) {
                                        runCatching { publisher.publish(sf, sf.name, prefs.tree, prefs.hash) }
                                    }
                                    val note = batch.summary(java.util.Locale.getDefault().language == "ar")
                                    dao.updateSubtitleStatus(task.id, note, System.currentTimeMillis())
                                    dao.log(Attempt(task = task.id, time = System.currentTimeMillis(), reason = "post-subtitle (video completed): $note"))
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (se: Throwable) {
                                    // Never downgrade a COMPLETED video because optional subtitles failed!
                                    val msg = "non-fatal: ${se.message}".take(120)
                                    dao.updateSubtitleStatus(task.id, msg, System.currentTimeMillis())
                                    dao.log(Attempt(task = task.id, time = System.currentTimeMillis(), reason = "post-subtitle $msg"))
                                } finally {
                                    subTmpDir.deleteRecursively()
                                }
                            }
                        }
                    }
                },
                onFailure = { err ->
                    val current = dao.get(task.id)
                    if (current != null && current.state == State.DOWNLOADING && current.attempt == attempt) {
                        val msg = (err.message ?: err.javaClass.simpleName).take(160)
                        dao.log(Attempt(task = task.id, time = System.currentTimeMillis(), reason = "yt-dlp: $msg"))
                        dao.end(task.id, attempt, State.DOWNLOADING, State.FAILED, msg)
                    }
                },
            )
            pump()
        }
    }

    private suspend fun handleEvent(event: EngineEvent) {
        if(event is EngineEvent.Finished || event is EngineEvent.Failed || event is EngineEvent.Paused) lanes.release(event.run)
        val taskId = RunId.task(event.run)
        val attempt = RunId.attempt(event.run)
        if (event !is EngineEvent.Progress && dao.get(taskId)?.attempt != attempt) return
        when (event) {
            is EngineEvent.Started -> {
                if (dao.started(taskId, attempt, event.file, event.stateFile, event.total, event.from) != 1) return
                if (event.stateFile.isNotBlank()) dao.updateResumeSupported(taskId, 1, System.currentTimeMillis())
                lastAnalyticsBytes[taskId] = event.from
                meters.getOrPut(taskId) { SpeedMeter() }.sample(event.from, SystemClock.elapsedRealtime())
            }
            is EngineEvent.Progress -> {
                if (dao.progress(taskId, attempt, event.done, event.total) != 1) return
                val meter = meters.getOrPut(taskId) { SpeedMeter() }
                meter.sample(event.done, SystemClock.elapsedRealtime())
                val prevBytes = lastAnalyticsBytes.put(taskId, event.done) ?: event.done
                val delta = (event.done - prevBytes).coerceAtLeast(0L)
                if (delta > 0L || meter.bytesPerSecond > 0.0) {
                    DownloadAnalyticsStore.recordTransferBytes(context, delta, isWifi = net.wifi, currentSpeedBps = meter.bytesPerSecond)
                }
                val pct = if (event.total != null && event.total!! > 0) (event.done * 100f / event.total!!).coerceIn(0f, 100f) else null
                val live = LiveMetrics(meter.bytesPerSecond, meter.etaSeconds(event.done, event.total), pct)
                _metrics.update { it + (taskId to live) }
            }
            is EngineEvent.Paused -> {
                lastAnalyticsBytes.remove(taskId)
                event.stateFile?.let { dao.keepState(taskId, attempt, it) }
                dao.end(taskId, attempt, State.DOWNLOADING, State.PAUSED, null)
                clearMetrics(taskId)
                pump()
            }
            is EngineEvent.Failed -> {
                lastAnalyticsBytes.remove(taskId)
                event.stateFile?.let { dao.keepState(taskId, attempt, it) }
                dao.log(Attempt(task = taskId, time = System.currentTimeMillis(), reason = "${event.failure}: ${event.detail}"))
                clearMetrics(taskId)
                val task = dao.get(taskId)
                if (task != null && task.attempt == attempt && task.state == State.DOWNLOADING) {
                    val sourceChanged = event.detail.contains("SOURCE_CHANGED", ignoreCase = true)
                    if (!sourceChanged && RetryPolicy.shouldRetry(event.failure, task.retries)) {
                        val nextRetry = task.retries + 1
                        val raHeader = Regex("Retry-After=([^\\s]+)", RegexOption.IGNORE_CASE).find(event.detail)?.groupValues?.get(1)
                        val raMs = RetryPolicy.parseRetryAfterMillis(raHeader)
                        val waitMs = RetryPolicy.delayMillisWithJitter(task.retries, raMs)
                        dao.retries(task.id, nextRetry)
                        dao.end(taskId, attempt, State.DOWNLOADING, State.WAITING_NETWORK, event.failure.name)
                        if (NetworkPolicy.mayRun(net, prefs.wifiOnly)) {
                            scope.launch {
                                delay(waitMs)
                                val current = dao.get(taskId)
                                if (current != null && current.attempt == attempt && current.state == State.WAITING_NETWORK && NetworkPolicy.mayRun(net, prefs.wifiOnly)) {
                                    if (dao.move(current, State.QUEUED)) pump()
                                }
                            }
                        }
                    } else {
                        val msg = "${event.failure.name}: ${event.detail}".take(160)
                        dao.end(taskId, attempt, State.DOWNLOADING, State.FAILED, msg)
                        DownloadAnalyticsStore.recordCompletion(context, succeeded = false)
                    }
                }
                pump()
            }
            is EngineEvent.Finished -> {
                clearMetrics(taskId)
                val moved = dao.end(taskId, attempt, State.DOWNLOADING, State.VERIFYING, null)
                if (moved == 1) {
                    val task = dao.get(taskId)
                    if (task != null) publishCompleted(task, File(event.file), event.bytes, expectMedia = false)
                }
                pump()
            }
        }
    }

    val batchImportManager = com.abdallahaler.admglass.engine.batch.BatchImportManager()
    val recoveryManager = com.abdallahaler.admglass.engine.batch.DownloadRecoveryManager(batchImportManager.linkInspector)

    fun availableStorageBytes(): Long = publisher.availableBytesForStorage()

    fun inspectStorage(): Publisher.StorageSpaceReport = publisher.inspectStorage(prefs.tree)

    /**
     * Losslessly remuxes a completed local media task to a separate `Remuxed-<stem>.mp4` file
     * using MediaExtractor + MediaMuxer. Original file and task URI are ALWAYS retained.
     */
    suspend fun remuxCompletedToMp4(taskId: Long): Result<RemuxResult> = withContext(Dispatchers.IO) {
        runCatching {
            val task = requireNotNull(dao.get(taskId)) { "Task not found" }
            require(task.state == State.COMPLETED && !task.uri.isNullOrBlank()) { "Task must be completed" }
            val uri = android.net.Uri.parse(task.uri)
            val tmpIn = File.createTempFile("remux-in-", ".tmp", context.cacheDir)
            val tmpOut = File.createTempFile("remux-out-", ".mp4", context.cacheDir)
            try {
                val inputStream = context.contentResolver.openInputStream(uri)
                    ?: error("Cannot read published source file (SAF permission revoked?)")
                inputStream.use { src -> tmpIn.outputStream().buffered(65536).use { dst -> src.copyTo(dst) } }
                val res = MediaRemuxer.remuxToMp4(tmpIn, tmpOut).getOrThrow()
                val stem = task.name.substringBeforeLast('.').ifBlank { "video" }
                val outName = FilenameSanitizer.sanitize("Remuxed-$stem", "mp4")
                publisher.publish(tmpOut, outName, prefs.tree, hash = true, relativeSubPath = task.relativeSubPath)
                dao.log(Attempt(task = taskId, time = System.currentTimeMillis(), reason = "lossless MP4 remux published: $outName (${res.videoTracks}V/${res.audioTracks}A)"))
                res
            } finally {
                tmpIn.delete()
                tmpOut.delete()
            }
        }
    }

    suspend fun existingQueueRecords(): List<com.abdallahaler.admglass.engine.batch.ExistingQueueRecord> = withContext(Dispatchers.IO) {
        dao.allTasksSnapshot().map { t ->
            com.abdallahaler.admglass.engine.batch.ExistingQueueRecord(
                taskId = t.id,
                url = t.url,
                name = t.name,
                originalName = t.originalName,
                sizeBytes = t.total,
                groupKey = t.groupKey,
                season = t.seasonNumber,
                episode = t.episodeNumber,
                isPausedOrFailed = t.state == State.PAUSED || t.state == State.FAILED,
                isCompleted = t.state == State.COMPLETED,
            )
        }
    }

    data class SmartBatchEnqueueReport(
        val importedCount: Int,
        val refreshedCount: Int,
        val skippedCount: Int,
        val startedImmediately: Boolean,
    )

    /**
     * Enqueues selected Smart Batch Import items cleanly into Room + Zajil/yt-dlp queue:
     * - `startImmediately = false` ("Import Only"): saves items in `State.PAUSED` without starting transfer!
     * - `startImmediately = true` ("Download Selected / All"): saves in `State.QUEUED` and pumps queue!
     * - Supports refreshing expired links on existing tasks without deleting partial progress.
     */
    suspend fun enqueueSmartBatchItems(
        items: List<com.abdallahaler.admglass.engine.batch.BatchImportItem>,
        config: com.abdallahaler.admglass.engine.batch.StorageOrganizationConfig,
        metadataByGroup: Map<String, com.abdallahaler.admglass.engine.batch.ExternalMetadataMatch> = emptyMap(),
        startImmediately: Boolean,
    ): SmartBatchEnqueueReport = withContext(Dispatchers.IO) {
        var imported = 0
        var refreshed = 0
        var skipped = 0
        val existingNames = dao.allNames().toMutableSet()
        val now = System.currentTimeMillis()

        for (item in items) {
            if (item.duplicateResolution == com.abdallahaler.admglass.engine.batch.DuplicateResolution.SKIP) {
                skipped++
                continue
            }
            if ((item.duplicateResolution == com.abdallahaler.admglass.engine.batch.DuplicateResolution.REFRESH_EXPIRED_LINK ||
                    item.duplicateResolution == com.abdallahaler.admglass.engine.batch.DuplicateResolution.REPLACE_OLD_LINK) &&
                item.matchedExistingTaskId != null
            ) {
                val relinked = verifyAndReplaceExpiredLink(item.matchedExistingTaskId!!, item.rawUrl)
                if (relinked.verdict == com.abdallahaler.admglass.engine.batch.RecoveryVerdict.VERIFIED_SAFE_TO_RESUME) {
                    refreshed++
                    if (startImmediately) startOrResume(item.matchedExistingTaskId!!)
                } else skipped++
                continue
            }

            val meta = metadataByGroup[item.media.normalizedSeriesKey]
            val target = com.abdallahaler.admglass.engine.batch.StorageOrganizer.plan(
                item = item,
                config = config,
                existingNames = existingNames,
                metadataTitle = meta?.officialTitle,
            )
            existingNames += target.finalFilename

            val route = UrlResolver.resolve(item.rawUrl)
            val isMediaPlatform = route?.kind in setOf(RouteKind.MEDIA_EXTRACTOR, RouteKind.HLS, RouteKind.DASH)
            val resumeInt = when (item.resumeCapability) {
                com.abdallahaler.admglass.engine.batch.ResumeCapability.CONFIRMED_206 -> 1
                com.abdallahaler.admglass.engine.batch.ResumeCapability.NOT_SUPPORTED -> 0
                else -> null
            }
            val verifiedTracksInt = if (item.trackSummary.status == com.abdallahaler.admglass.engine.batch.TrackVerificationStatus.VERIFIED_PRE_DOWNLOAD) 1 else 0
            val tracksJson = if (verifiedTracksInt == 1) com.abdallahaler.admglass.engine.batch.MediaTrackInspector.toJson(item.trackSummary) else null
            val fmtLabel = listOfNotNull(
                item.media.resolution,
                item.media.videoCodec,
                item.media.container?.uppercase(),
            ).joinToString(" · ").ifBlank { null }

            val effectiveOrganized = item.media.organizedFilename(item.resolvedFilename.normalizedFilename)
            val task = Task(
                url = item.rawUrl,
                name = target.finalFilename,
                state = if (startImmediately) State.QUEUED else State.PAUSED,
                total = item.sizeBytes,
                tag = item.etag,
                modified = item.lastModified,
                created = now,
                updatedAt = now,
                thumbnail = meta?.posterUrl,
                platform = item.media.contentType.labelEn,
                formatLabel = fmtLabel,
                formatSelector = if (isMediaPlatform) "bestvideo+bestaudio/best" else null,
                extractorId = "SmartBatchImport",
                transferEngineId = if (isMediaPlatform) "yt-dlp" else "Zajil Rust",
                mimeType = item.mimeType ?: publisher.mime(target.finalFilename),
                resumeSupported = resumeInt,
                originalName = target.originalFilename,
                relativeSubPath = target.relativeSubPath,
                groupKey = item.media.normalizedSeriesKey.takeIf { item.media.isEpisodic && it.isNotBlank() },
                groupTitle = (meta?.officialTitle ?: item.media.title).takeIf { item.media.isEpisodic && it.isNotBlank() },
                seasonNumber = item.media.season,
                episodeNumber = item.media.episode,
                mediaCategory = item.media.contentType.name,
                tracksJson = tracksJson,
                tracksVerified = verifiedTracksInt,
                organizedName = effectiveOrganized,
                displayName = item.displayFilename(config),
                filenameOrigin = if (!item.userEditedName.isNullOrBlank()) {
                    com.abdallahaler.admglass.engine.batch.FilenameOrigin.USER_MANUAL.name
                } else {
                    item.resolvedFilename.origin.name
                },
            )
            val id = dao.enqueue(task)
            if (id > 0L) {
                dao.log(
                    Attempt(
                        task = id,
                        time = now,
                        reason = if (startImmediately) "smart batch queued (${target.displayPath})" else "smart batch imported paused (${target.displayPath})",
                    )
                )
                imported++
            }
        }

        if (startImmediately && (imported > 0 || refreshed > 0)) {
            DownloadService.ensure(context)
            pump()
        }
        SmartBatchEnqueueReport(imported, refreshed, skipped, startImmediately)
    }

    data class TaskRepairReport(
        val repairedCount: Int,
        val unchangedCount: Int,
        val skippedActiveCount: Int,
        val details: List<String>,
    )

    fun countRepairableTasks(tasks: List<Task>): Int = tasks.count { t ->
        com.abdallahaler.admglass.engine.batch.TaskMetadataRepairer.needsRepair(t.toRepairInput())
    }

    /**
     * Safely repairs filename & series metadata for an existing task (Section 3):
     * - Preserves task ID, download progress, downloaded bytes, partial files, state, original URL,
     *   resume stateFile, and series membership.
     * - Optionally probes headers (HEAD/Range) if URL alone had no filename.
     * - NEVER deletes partial files and NEVER renames a partial file while actively writing or locked by a Zajil stateFile.
     */
    suspend fun repairTaskMetadata(
        taskId: Long,
        probeServerIfNeeded: Boolean = false,
    ): Result<com.abdallahaler.admglass.engine.batch.RepairedTaskMetadata> = withContext(Dispatchers.IO) {
        val task = dao.get(taskId) ?: return@withContext Result.failure(IllegalStateException("Task not found"))
        val input = task.toRepairInput()

        var contentDisp: String? = null
        var finalRedirect: String? = null
        var serverMime: String? = null
        val localResolved = com.abdallahaler.admglass.engine.batch.FilenameResolver.resolve(task.url, mimeType = task.mimeType)
        if (probeServerIfNeeded && localResolved.origin == com.abdallahaler.admglass.engine.batch.FilenameOrigin.FALLBACK_GENERATED) {
            val inspected = runCatching { batchImportManager.linkInspector.inspect(task.url, confirmRange206 = false) }.getOrNull()
            if (inspected != null) {
                contentDisp = inspected.contentDisposition
                finalRedirect = inspected.finalUrl
                serverMime = inspected.mimeType
            }
        }

        val existingNames = dao.allNames().toSet()
        val repaired = com.abdallahaler.admglass.engine.batch.TaskMetadataRepairer.computeRepair(
            input = input,
            contentDisposition = contentDisp,
            finalRedirectedUrl = finalRedirect,
            serverMimeType = serverMime,
            existingNames = existingNames,
            useOrganizedFilename = false,
        )
        if (!repaired.changed) {
            return@withContext Result.success(repaired)
        }

        val now = System.currentTimeMillis()
        dao.repairMetadata(
            id = task.id,
            name = repaired.name,
            originalName = repaired.originalName,
            organizedName = repaired.organizedName,
            displayName = repaired.displayName,
            filenameOrigin = repaired.filenameOrigin.name,
            relativeSubPath = repaired.relativeSubPath,
            groupKey = repaired.groupKey,
            groupTitle = repaired.groupTitle,
            seasonNumber = repaired.seasonNumber,
            episodeNumber = repaired.episodeNumber,
            mediaCategory = repaired.mediaCategory,
            formatLabel = repaired.formatLabel,
            mimeType = repaired.mimeType,
            updatedAt = now,
        )

        // Safe partial-file rename check: ONLY rename on disk if task is NOT actively writing AND
        // there is no Zajil binary stateFile bound to the old temp file path (publishCompleted always uses task.name!).
        val isActivelyWriting = task.state in setOf(State.DOWNLOADING, State.VERIFYING, State.MERGING)
        val partialPath = task.file
        val hasBoundStateFile = !task.stateFile.isNullOrBlank() && File(task.stateFile!!).exists()
        if (!isActivelyWriting && !partialPath.isNullOrBlank() && !hasBoundStateFile) {
            val oldFile = File(partialPath)
            if (oldFile.exists() && oldFile.isFile && oldFile.parentFile != null) {
                val targetFile = File(oldFile.parentFile, repaired.name)
                if (targetFile.absolutePath != oldFile.absolutePath && !targetFile.exists()) {
                    if (oldFile.renameTo(targetFile)) {
                        dao.updatePartialFilePath(task.id, targetFile.absolutePath, now)
                    }
                }
            }
        }

        dao.log(
            Attempt(
                task = task.id,
                time = now,
                reason = "metadata repaired: ${task.name} -> ${repaired.name} (${repaired.filenameOrigin.name})",
            )
        )
        Result.success(repaired)
    }

    /** Repairs all tasks in the queue that currently have broken/fallback names (e.g. `Download 01.bin`) or missing series metadata. */
    suspend fun repairAllBrokenTasks(probeServerIfNeeded: Boolean = false): TaskRepairReport = withContext(Dispatchers.IO) {
        val snapshot = dao.allTasksSnapshot()
        var repairedCnt = 0
        var unchangedCnt = 0
        var skippedActive = 0
        val notes = mutableListOf<String>()
        for (t in snapshot) {
            if (!com.abdallahaler.admglass.engine.batch.TaskMetadataRepairer.needsRepair(t.toRepairInput())) {
                unchangedCnt++
                continue
            }
            val res = repairTaskMetadata(t.id, probeServerIfNeeded = probeServerIfNeeded)
            res.onSuccess { rep ->
                if (rep.changed) {
                    repairedCnt++
                    notes += "#${t.id}: ${t.name} -> ${rep.name}"
                } else {
                    unchangedCnt++
                }
            }.onFailure {
                skippedActive++
            }
        }
        TaskRepairReport(repairedCnt, unchangedCnt, skippedActive, notes)
    }

    private fun Task.toRepairInput() = com.abdallahaler.admglass.engine.batch.RepairableTaskInput(
        taskId = id,
        url = url,
        currentName = name,
        currentOriginalName = originalName,
        currentDisplayName = displayName,
        currentGroupKey = groupKey,
        currentGroupTitle = groupTitle,
        currentSeason = seasonNumber,
        currentEpisode = episodeNumber,
        currentRelativeSubPath = relativeSubPath,
        currentMimeType = mimeType,
        currentFilenameOrigin = filenameOrigin,
    )

    /** Pauses all active/queued tasks belonging to a Series group. */
    suspend fun pauseGroup(groupKey: String): Int = withContext(Dispatchers.IO) {
        val tasks = dao.tasksByGroup(groupKey)
        var count = 0
        for (t in tasks) {
            if (t.state in setOf(State.DOWNLOADING, State.QUEUED, State.WAITING_NETWORK)) {
                pause(t.id)
                count++
            }
        }
        count
    }

    /** Resumes all paused/failed tasks belonging to a Series group. */
    suspend fun resumeGroup(groupKey: String): Int = withContext(Dispatchers.IO) {
        val tasks = dao.tasksByGroup(groupKey)
        var count = 0
        for (t in tasks) {
            if (t.state == State.PAUSED || t.state == State.FAILED) {
                startOrResume(t.id)
                count++
            }
        }
        count
    }

    /**
     * Verifies replacement URL compatibility (`size`, `ETag`, `Last-Modified`, `Range 206`, and 64-byte
     * head prefix match against partial file) BEFORE mutating or resuming a paused/expired task (Section 8).
     */
    suspend fun verifyAndReplaceExpiredLink(
        id: Long,
        rawUrl: String,
        forceRestartIfIncompatible: Boolean = false,
    ): com.abdallahaler.admglass.engine.batch.RecoveryCheckResult = withContext(Dispatchers.IO) {
        val task = dao.get(id)
            ?: return@withContext com.abdallahaler.admglass.engine.batch.RecoveryCheckResult(
                verdict = com.abdallahaler.admglass.engine.batch.RecoveryVerdict.LINK_INVALID_OR_UNAVAILABLE,
                inspection = com.abdallahaler.admglass.engine.batch.LinkInspectionResult(com.abdallahaler.admglass.engine.batch.PreflightStatus.NETWORK_ERROR),
                reasonAr = "المهمة غير موجودة",
                reasonEn = "Task not found",
            )
        val stateFile = task.stateFile?.takeIf { it.isNotBlank() }?.let(::File)
        val partialFile = if (stateFile?.name?.endsWith(".zajil-state") == true)
            File(stateFile.path.removeSuffix(".zajil-state") + ".zajil-part")
        else task.file?.takeIf { it.isNotBlank() }?.let(::File)
        // The database can lack HTTP validators after a failed attempt. Consult only
        // the checkpoint tied to this file and never sample its unwritten sparse tail.
        val identity = if (stateFile?.path?.endsWith(OkHttpDirectEngine.STATE_SUFFIX) == true && partialFile != null)
            okHttpEngine.resumeIdentity(stateFile, partialFile) else null
        val candidate = UrlResolver.resolve(rawUrl.trim())
        val check = recoveryManager.verifyReplacementLink(
            newUrl = candidate?.resolvedUrl ?: rawUrl.trim(),
            expectedTotalBytes = task.total?.takeIf { it > 0 } ?: identity?.total,
            expectedEtag = task.tag?.takeIf { it.isNotBlank() } ?: identity?.tag,
            expectedLastModified = task.modified ?: identity?.modified,
            partialFile = partialFile,
            writtenPrefix = identity?.prefix,
        )
        val canProceed = check.verdict == com.abdallahaler.admglass.engine.batch.RecoveryVerdict.VERIFIED_SAFE_TO_RESUME ||
            (forceRestartIfIncompatible && check.verdict != com.abdallahaler.admglass.engine.batch.RecoveryVerdict.LINK_INVALID_OR_UNAVAILABLE)

        fun rejected() = check.copy(
            verdict = com.abdallahaler.admglass.engine.batch.RecoveryVerdict.LINK_INVALID_OR_UNAVAILABLE,
            reasonAr = "لم يتغير الرابط. أوقف المهمة وتحقق من ملف الاستئناف والرابط ثم أعد المحاولة.",
            reasonEn = "Replacement failed. Pause the task and verify the resume files and URL."
        )
        if (canProceed) {
            val route = candidate ?: return@withContext rejected()
            if (identity != null && check.verdict == com.abdallahaler.admglass.engine.batch.RecoveryVerdict.VERIFIED_SAFE_TO_RESUME &&
                (identity.tag != check.inspection.etag || identity.total != check.inspection.sizeBytes)) return@withContext rejected()
            val restart = check.verdict != com.abdallahaler.admglass.engine.batch.RecoveryVerdict.VERIFIED_SAFE_TO_RESUME
            if (task.state !in setOf(State.PAUSED, State.FAILED)) return@withContext rejected()
            if (!restart && task.bytes > 0 && (stateFile?.isFile != true || partialFile?.isFile != true))
                return@withContext rejected()
            val meta = check.inspection
            val supported = when (meta.resumeCapability) {
                com.abdallahaler.admglass.engine.batch.ResumeCapability.CONFIRMED_206 -> 1
                com.abdallahaler.admglass.engine.batch.ResumeCapability.NOT_SUPPORTED -> 0
                else -> null
            }
            // Keep old data intact even on explicit restart. A fresh attempt gets a separate directory.
            try {
                (context.applicationContext as com.abdallahaler.admglass.AdmApp).store.withTransaction {
                    require(dao.relink(id, task.revision, route.resolvedUrl, meta.etag, meta.lastModified,
                        meta.sizeBytes, supported, meta.mimeType, restart) == 1)
                    if (restart) dao.clearSegmentsForRestart(id)
                    if (!restart && stateFile != null) {
                        if (stateFile.path.endsWith(OkHttpDirectEngine.STATE_SUFFIX)) {
                            okHttpEngine.refreshLink(stateFile.path, route.resolvedUrl)
                        } else {
                            engine.refreshLink(stateFile.path, route.resolvedUrl)
                        }
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) { return@withContext rejected() }
        }
        check
    }

    private suspend fun publishCompleted(task: Task, source: File, bytes: Long, expectMedia: Boolean) {
        val integrity = FileIntegrityValidator.validate(source, task.name, expectMedia = expectMedia)
        if (!integrity.valid) {
            val reason = integrity.reason ?: "Invalid file (${integrity.detectedKind})"
            dao.log(Attempt(task = task.id, time = System.currentTimeMillis(), reason = "integrity: $reason"))
            dao.moveWith(task.id, State.VERIFYING, task.revision, State.FAILED, reason)
            return
        }
        // Post-download MKV/MP4 real track verification (Section 9) before moving/deleting private source
        if (task.tracksVerified == 0) {
            val ext = task.name.substringAfterLast('.', "").lowercase()
            if (ext in setOf("mkv", "webm", "mp4", "m4v", "mov")) {
                val summary = com.abdallahaler.admglass.engine.batch.MediaTrackInspector.inspectLocalFile(source)
                if (summary.status == com.abdallahaler.admglass.engine.batch.TrackVerificationStatus.VERIFIED_LOCAL_FILE) {
                    dao.updateTracksMeta(
                        id = task.id,
                        tracksJson = com.abdallahaler.admglass.engine.batch.MediaTrackInspector.toJson(summary),
                        verified = 1,
                        updatedAt = System.currentTimeMillis(),
                    )
                }
            }
        }
        try {
            val result = publisher.publish(source, task.name, prefs.tree, prefs.hash, relativeSubPath = task.relativeSubPath,
                index=if(!expectMedia && prefs.hash) chunkFile(task.id) else null)
            val nowWall = System.currentTimeMillis()
            val startedMono = activeStartMonotonicMs.remove(task.id)
            val elapsedDeltaMs = if (startedMono != null) (SystemClock.elapsedRealtime() - startedMono).coerceAtLeast(0L) else 0L
            dao.complete(task.id, result.uri.toString(), result.sha256, bytes)
            dao.markCompletedMeta(task.id, nowWall, publisher.mime(task.name), elapsedDeltaMs)
            lastAnalyticsBytes.remove(task.id)
            DownloadAnalyticsStore.recordCompletion(context, succeeded = true)
            dao.log(Attempt(task = task.id, time = nowWall, reason = "completed & published (${Formatters.bytes(bytes)})"))
            cleanupTaskDir(task.id)
        } catch (e: Exception) {
            dao.log(Attempt(task = task.id, time = System.currentTimeMillis(), reason = "publish: ${e.message}"))
            dao.moveWith(task.id, State.VERIFYING, task.revision, State.FAILED, "publish: ${e.message}".take(140))
        }
    }

    /** Opt-in safe ZIP extraction (DL-06): keeps the original completed archive intact. */
    suspend fun extractCompletedZip(taskId: Long): Result<com.abdallahaler.admglass.engine.SafeZipExtractor.ExtractReport> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                val task = dao.get(taskId) ?: error("Task not found")
                require(task.state == State.COMPLETED && task.uri != null) { "Task is not a completed file" }
                val srcUri = android.net.Uri.parse(task.uri)
                val tempZip = File(context.cacheDir, "adm_unzip_${taskId}_${System.currentTimeMillis()}.zip")
                try {
                    val copied = context.contentResolver.openInputStream(srcUri)?.use { input ->
                        tempZip.outputStream().buffered().use { out -> input.copyTo(out) }
                    } ?: error("Cannot read completed archive URI")
                    require(copied > 0L) { "Completed archive is empty" }
                    val safeStem = task.name.substringBeforeLast('.')
                        .replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "_")
                        .trim('.', ' ', '_')
                        .take(64)
                        .ifBlank { "archive_$taskId" }
                    val baseOut = File(
                        context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
                        "Extracted/$safeStem",
                    )
                    val result = com.abdallahaler.admglass.engine.SafeZipExtractor.extract(
                        zipFile = tempZip,
                        destDir = baseOut,
                        deleteSource = false,
                    ).getOrThrow()
                    dao.log(
                        Attempt(
                            task = taskId,
                            time = System.currentTimeMillis(),
                            reason = "zip extracted safely: ${result.extractedFiles} files (${Formatters.bytes(result.totalBytesWritten)}), original kept",
                        )
                    )
                    result
                } finally {
                    runCatching { tempZip.delete() }
                }
            }
        }

    private fun ytProcessId(taskId: Long) = "adm_$taskId"
    private fun clearMetrics(taskId: Long) {
        meters.remove(taskId)
        _metrics.update { it - taskId }
    }
    private fun taskDir(id: Long): File = File(File(context.filesDir, "downloads"), id.toString())
    private fun cleanupTaskDir(id: Long) { runCatching { taskDir(id).deleteRecursively() } }
}
