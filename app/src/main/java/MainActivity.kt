package com.abdallahaler.admglass

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.zIndex
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import coil.compose.AsyncImage
import com.abdallahaler.admglass.browser.BrowserRoute
import com.abdallahaler.admglass.browser.BrowserSessionManager
import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task
import com.abdallahaler.admglass.browser.*
import com.abdallahaler.admglass.design.*
import com.abdallahaler.admglass.downloads.*
import com.kyant.backdrop.Backdrop
import androidx.compose.foundation.isSystemInDarkTheme
import com.abdallahaler.admglass.settings.*
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.math.roundToInt


private enum class TaskSort(val labelAr: String, val labelEn: String) {
    RUNNING("الجاري أولاً", "Running first"),
    DATE("حسب اليوم", "By day"),
    NEWEST("الأحدث", "Newest"),
    NAME("الاسم", "Name"),
    SIZE("الحجم", "Size"),
    STATE("الحالة", "State"),
}

class MainActivity : ComponentActivity() {
    private var browserSessions: BrowserSessionManager? = null
    private var isBrowserTabActive: Boolean = false
    private val pendingSeriesOpenKey = mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_OPEN_SERIES_GROUP_KEY)?.takeIf { it.isNotBlank() }?.let {
            pendingSeriesOpenKey.value = it
        }
    }

    override fun onPause() {
        super.onPause()
        browserSessions?.onActivityPause()
    }

    override fun onResume() {
        super.onResume()
        browserSessions?.onActivityResume(isBrowserTabActive)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) browserSessions?.trimBackgroundTabs()
    }

    override fun onDestroy() {
        browserSessions?.destroyAll()
        browserSessions = null
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        intent?.getStringExtra(EXTRA_OPEN_SERIES_GROUP_KEY)?.takeIf { it.isNotBlank() }?.let {
            pendingSeriesOpenKey.value = it
        }
        val coord = AdmApp.from(this).coordinator
        val sessions = BrowserSessionManager(
            context = this,
            siteVideoExtractor = { pageUrl ->
                when (val analysis = coord.analyzeUrl(pageUrl)) {
                    is UrlAnalysis.Media -> {
                        val info = analysis.info
                        val variants = info.formats
                            .filter { it.mode != MediaMode.SUBTITLES_ONLY }
                            .map { f ->
                                val isAudioOnly = f.mode == MediaMode.AUDIO_ONLY
                                val isSepAudio = f.requiresMerge || f.mode == MediaMode.VIDEO_ONLY
                                StreamVariant(
                                    id = f.id,
                                    url = f.directStreamUrl ?: info.url,
                                    label = f.label,
                                    heightPx = f.height,
                                    fps = f.fps?.toDouble(),
                                    videoCodec = f.vcodec,
                                    audioCodec = f.acodec,
                                    container = f.ext,
                                    sizeBytes = f.sizeBytes,
                                    isAudioOnly = isAudioOnly,
                                    hasAudio = !isSepAudio || isAudioOnly,
                                    isSeparateAudio = isSepAudio,
                                    formatSelector = f.selector,
                                )
                            }
                        val best = variants.firstOrNull { !it.isAudioOnly } ?: variants.firstOrNull()
                        val subs = info.subtitles.map { s ->
                            SubtitleTrackMeta(
                                language = s.code,
                                label = s.name,
                                format = s.format,
                                url = s.url,
                            )
                        }
                        val audios = info.formats
                            .filter { it.mode == MediaMode.AUDIO_ONLY }
                            .take(4)
                            .map { a ->
                                AudioTrackMeta(
                                    language = null,
                                    label = a.label,
                                    codec = a.acodec,
                                    url = a.directStreamUrl,
                                )
                            }
                        MediaCandidate(
                            id = "site_${info.platform.lowercase()}_${info.url.hashCode()}",
                            discoveryIndex = 0,
                            url = info.url,
                            originalFilename = info.title,
                            displayTitle = info.title,
                            rawTechnicalName = info.title,
                            titleSource = TitleSource.EXTRACTOR,
                            isTitleEstimated = false,
                            category = MediaCategory.VIDEO,
                            containerExt = best?.container ?: "mp4",
                            source = "SiteExtractor(${analysis.usedEngine.label})",
                            sizeBytes = best?.sizeBytes,
                            sizeKind = if (best?.sizeBytes != null && best.sizeBytes > 0L) SizeKind.ESTIMATED else SizeKind.UNKNOWN,
                            heightPx = best?.heightPx,
                            fps = best?.fps,
                            videoCodec = best?.videoCodec,
                            audioCodec = best?.audioCodec,
                            durationSec = info.durationSec,
                            thumbnailUrl = info.thumbnail,
                            posterUrl = info.thumbnail,
                            resumable = true,
                            sourcePage = pageUrl,
                            metadataStatus = MetadataStatus.ENRICHED,
                            eligibility = DownloadEligibility.READY,
                            streamType = StreamType.SITE_EXTRACTED,
                            variants = variants,
                            audioTracks = audios,
                            subtitleTracks = subs,
                            platformName = info.platform,
                        )
                    }
                    else -> null
                }
            },
        ).also { browserSessions = it }
        val sharedRawText = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_SEND_MULTIPLE -> intent.getStringArrayListExtra(Intent.EXTRA_TEXT)?.joinToString("\n")
            else -> null
        }?.trim()?.ifBlank { null }
        val extractedShare = sharedRawText?.let { com.abdallahaler.admglass.engine.batch.LinkExtractor.extract(it) }
        val initialBatchShare = if ((extractedShare?.entries?.size ?: 0) > 1) sharedRawText else null
        val shared = if (initialBatchShare == null) extractedShare?.entries?.firstOrNull()?.rawUrl else null

        val coldLaunch = savedInstanceState == null && shared == null && initialBatchShare == null &&
            android.animation.ValueAnimator.areAnimatorsEnabled()
        setContent {
            var opening by remember { mutableStateOf(coldLaunch) }
            val context = LocalContext.current
            val density = LocalDensity.current
            // Root observes ONLY lightweight appearance state — download speed/progress ticks
            // are isolated in child composables so scrolling & UI never recompose globally!
            val ap by remember { context.appearancePrefsFlow() }.collectAsState(AppearancePrefs())
            val dlPrefs by remember { context.downloadPrefs() }.collectAsState(DownloadPrefs())
            val browserUi by sessions.state.collectAsState()
            val scope = rememberCoroutineScope()

            var fromUpdate by rememberSaveable { mutableStateOf(intent.action == com.abdallahaler.admglass.update.ReleaseWatch.OPEN) }
            var tab by rememberSaveable { mutableIntStateOf(if (fromUpdate) 3 else 0) }
            var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
            var sort by rememberSaveable { mutableStateOf(TaskSort.RUNNING) }
            var quickUrl by rememberSaveable { mutableStateOf("") }
            var sheetUrl by rememberSaveable { mutableStateOf<String?>(shared?.takeUnless { PlaylistExtractor.isPlaylistUrl(it) }) }
            var playlistUrl by rememberSaveable { mutableStateOf<String?>(shared?.takeIf { PlaylistExtractor.isPlaylistUrl(it) }) }
            var batchImportOpen by rememberSaveable { mutableStateOf(initialBatchShare != null) }
            var batchImportSeed by remember { mutableStateOf<String?>(initialBatchShare) }
            var quickAddOpen by rememberSaveable { mutableStateOf(false) }
            var capture by remember { mutableStateOf<Pair<Int,Task>?>(null) }
            var capturedUrl by remember { mutableStateOf("") }
            var relinkTask by remember { mutableStateOf<Task?>(null) }
            var inspectorTaskId by rememberSaveable { mutableStateOf<Long?>(null) }
            var subRetryTask by remember { mutableStateOf<Task?>(null) }
            // Measure ONLY the bottom bar (+ mini-pill if shown) excluding navigationBarsPadding & expanding FAB!
            var measuredBarColumnPx by remember { mutableIntStateOf(0) }
            val imeVisible = WindowInsets.ime.getBottom(density) > WindowInsets.navigationBars.getBottom(density)
            val hideBottomOverlayForBrowser = tab == 1 && (browserUi.fullScreenReadingMode || browserUi.hasFullscreenVideo || (browserUi.chromeHidden && !browserUi.activeTab.isStartPage && !browserUi.activeTab.rendererCrashed))
            val dynamicBottomInsetDp = if (imeVisible || hideBottomOverlayForBrowser) {
                0.dp
            } else {
                with(density) {
                    val barDp = measuredBarColumnPx.takeIf { it > 0 }?.toDp() ?: 68.dp
                    (barDp + 16.dp).coerceIn(72.dp, 168.dp)
                }
            }

            LaunchedEffect(tab) {
                isBrowserTabActive = (tab == 1)
                if (tab == 1) sessions.onActivityResume(true) else sessions.onActivityPause()
            }
            val deepLinkSeriesKey by pendingSeriesOpenKey
            LaunchedEffect(deepLinkSeriesKey) {
                if (deepLinkSeriesKey != null) tab = 0
            }

            val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
            LaunchedEffect(opening) {
                if (!opening && Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }

            val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                if (uri != null) {
                    runCatching {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                        )
                    }
                    scope.launch { context.downloadSettings.edit { it[PrefKeys.tree] = uri.toString() } }
                }
            }

            val isDark = when (ap.themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            val palette = remember(ap.themeName, ap.customThemeSerialized, isDark, ap.amoled) {
                val custom = if (ap.themeName == "CUSTOM") ap.parsedCustomTheme else null
                if (custom != null) {
                    if (isDark) custom.darkColorScheme(ap.amoled) else custom.lightColorScheme()
                } else {
                    val theme = AppTheme.entries.find { it.name == ap.themeName } ?: AppTheme.Tidal
                    if (theme == AppTheme.Dynamic && Build.VERSION.SDK_INT >= 31) {
                        if (isDark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
                    } else {
                        if (isDark) theme.getDarkColorScheme() else theme.getLightColorScheme()
                    }
                }
            }

            var fabExpanded by rememberSaveable { mutableStateOf(false) }

            MaterialTheme(colorScheme = palette) {
                CompositionLocalProvider(
                    LocalContentColor provides palette.onSurface,
                    LocalThumbnails provides dlPrefs.thumbnails,
                    LocalAdmMotionMode provides ap.motionMode,
                ) {
                    Box(Modifier.fillMaxSize()) {
                    Scene(
                        lightweight = ap.lightweight,
                        blur = ap.blur,
                        amoled = isDark && ap.amoled,
                        opacity = ap.opacity,
                        refractionHeight = ap.refractionHeight,
                        refractionAmount = ap.refractionAmount,
                        smartBudget = ap.smartBudget,
                        designFamily = ap.designFamily,
                        physics = ap.toLiquidPhysics(),
                        suspendRipple = tab == 1 && ap.browserSafeRendering,
                        overlay = { contentLayer ->
                            if (!hideBottomOverlayForBrowser && !(tab == 1 && imeVisible)) {
                                val sceneRipple = LocalSceneRipple.current
                                val clipMgr = remember { context.getSystemService(ClipboardManager::class.java) }
                                val ar = java.util.Locale.getDefault().language == "ar"
                                val overlayBackdrop = if (tab == 1 && ap.browserSafeRendering) null else contentLayer
                                Box(
                                    modifier = Modifier.align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .navigationBarsPadding()
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                ) {
                                    val showMiniPill = ap.miniPillMode != MiniPillMode.HIDDEN &&
                                        tab != 0 &&
                                        !(tab == 1 && ap.hideMiniPillInBrowser)
                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .fillMaxWidth()
                                            .padding(end = if (ap.showFloatingFab) 76.dp else 0.dp)
                                            .onSizeChanged { measuredBarColumnPx = it.height },
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        // Isolated Mini-Pill observes tasks/metrics ONLY for itself & never overlaps Browser scan button!
                                        ActiveDownloadMiniPillHost(
                                            coord = coord,
                                            contentLayer = overlayBackdrop,
                                            visibleOnTab = showMiniPill,
                                            mode = ap.miniPillMode,
                                            onTap = { tab = 0 },
                                        )
                                        LiquidBottomBar(
                                            source = overlayBackdrop,
                                            tabs = listOf(
                                                NavTabItem(AdmIcon.Downloads, stringResource(R.string.tab_downloads)),
                                                NavTabItem(AdmIcon.Browser, stringResource(R.string.tab_browser)),
                                                NavTabItem(AdmIcon.Files, stringResource(R.string.tab_files)),
                                                NavTabItem(AdmIcon.Settings, stringResource(R.string.tab_settings)),
                                            ),
                                            selectedIndex = tab,
                                            iconSize = ap.navIconSizeDp.dp,
                                            lensStyle = ap.navLensStyle,
                                            showLabels = ap.navShowLabels,
                                            onSelect = { next ->
                                                fabExpanded = false
                                                tab = next
                                                if (next != 1 && sceneRipple != null && ap.turbulenceEnabled && ap.rippleIntensity > 0.05f) {
                                                    scope.launch {
                                                        sceneRipple.trigger(
                                                            at = androidx.compose.ui.geometry.Offset(540f, 1850f),
                                                            intensity = ap.rippleIntensity * 0.55f,
                                                            durationMs = ap.toLiquidPhysics().rippleDurationMs(),
                                                        )
                                                    }
                                                }
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    if (ap.showFloatingFab) {
                                        LiquidBubbleFabCluster(
                                            source = overlayBackdrop,
                                            expanded = fabExpanded,
                                            onToggle = { fabExpanded = !fabExpanded },
                                            mainSize = 64.dp,
                                            modifier = Modifier.align(Alignment.BottomEnd),
                                            actions = listOf(
                                                BubbleClusterAction(
                                                    icon = AdmIcon.Folder,
                                                    label = if (ar) "استيراد جماعي" else "Batch Import",
                                                    onClick = {
                                                        batchImportSeed = null
                                                        batchImportOpen = true
                                                    },
                                                ),
                                                BubbleClusterAction(
                                                    icon = AdmIcon.Paste,
                                                    label = if (ar) "لصق سريع" else "Quick Paste",
                                                    onClick = {
                                                        val pasted = clipMgr?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                                                        if (pasted.isNotEmpty()) {
                                                            val extracted = com.abdallahaler.admglass.engine.batch.LinkExtractor.extract(pasted)
                                                            when {
                                                                extracted.entries.size > 1 -> {
                                                                    batchImportSeed = pasted
                                                                    batchImportOpen = true
                                                                }
                                                                PlaylistExtractor.isPlaylistUrl(pasted) -> playlistUrl = pasted
                                                                else -> sheetUrl = extracted.entries.firstOrNull()?.rawUrl ?: pasted
                                                            }
                                                        } else {
                                                            quickAddOpen = true
                                                        }
                                                    },
                                                ),
                                                BubbleClusterAction(
                                                    icon = AdmIcon.Link,
                                                    label = if (ar) "رابط جديد" else "New URL",
                                                    onClick = { quickAddOpen = true },
                                                ),
                                            ),
                                        )
                                    }
                                }
                            }
                        },
                    ) { layer ->
                        val isRtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
                        val stateHolder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()

                        // ZERO always-mounted BrowserScreen behind other tabs!
                        // BrowserRoute exists in composition ONLY when currentTab == 1, while BrowserSessionManager
                        // preserves live WebView sessions cleanly in its bounded LRU pool.
                        Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                            androidx.compose.animation.AnimatedContent(
                                targetState = tab,
                                transitionSpec = {
                                    val dir = (if (targetState > initialState) 1 else -1) * (if (isRtl) -1 else 1)
                                    val dur = (240f / ap.motionSpeed.coerceIn(0.6f, 1.5f)).toInt().coerceIn(140, 360)
                                    when (ap.pageTransition) {
                                        PageTransitionStyle.SPRING_SLIDE -> {
                                            androidx.compose.animation.ContentTransform(
                                                targetContentEnter = androidx.compose.animation.slideInHorizontally(
                                                    animationSpec = androidx.compose.animation.core.spring(
                                                        dampingRatio = 0.82f,
                                                        stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow,
                                                    ),
                                                ) { it / 3 * dir } + fadeIn(androidx.compose.animation.core.tween(dur)),
                                                initialContentExit = androidx.compose.animation.slideOutHorizontally(
                                                    animationSpec = androidx.compose.animation.core.tween(dur),
                                                ) { -it / 4 * dir } + fadeOut(androidx.compose.animation.core.tween(dur)),
                                            )
                                        }
                                        PageTransitionStyle.SHARED_AXIS -> {
                                            androidx.compose.animation.ContentTransform(
                                                targetContentEnter = androidx.compose.animation.slideInHorizontally(
                                                    animationSpec = androidx.compose.animation.core.tween(dur),
                                                ) { it / 6 * dir } + fadeIn(androidx.compose.animation.core.tween(dur)),
                                                initialContentExit = androidx.compose.animation.slideOutHorizontally(
                                                    animationSpec = androidx.compose.animation.core.tween(dur),
                                                ) { -it / 6 * dir } + fadeOut(androidx.compose.animation.core.tween(dur)),
                                            )
                                        }
                                        PageTransitionStyle.PEEK -> {
                                            androidx.compose.animation.ContentTransform(
                                                targetContentEnter = androidx.compose.animation.slideInHorizontally(
                                                    animationSpec = androidx.compose.animation.core.tween(dur),
                                                ) { it / 2 * dir } + scaleIn(initialScale = 0.96f, animationSpec = androidx.compose.animation.core.tween(dur)) + fadeIn(androidx.compose.animation.core.tween(dur)),
                                                initialContentExit = androidx.compose.animation.slideOutHorizontally(
                                                    animationSpec = androidx.compose.animation.core.tween(dur),
                                                ) { -it / 5 * dir } + fadeOut(androidx.compose.animation.core.tween(dur)),
                                            )
                                        }
                                        PageTransitionStyle.SOFT_FADE -> {
                                            androidx.compose.animation.ContentTransform(
                                                targetContentEnter = fadeIn(androidx.compose.animation.core.tween(180)),
                                                initialContentExit = fadeOut(androidx.compose.animation.core.tween(150)),
                                            )
                                        }
                                    }
                                },
                                label = "tabs",
                            ) { currentTab ->
                                stateHolder.SaveableStateProvider(currentTab) {
                                    when (currentTab) {
                                        0 -> {
                                            val tasks by remember { coord.tasksFlow }.collectAsState(emptyList())
                                            val metrics by coord.metrics.collectAsState()
                                            DownloadsTab(
                                                openSeriesPage = { url -> sessions.newTab(url); tab = 1 },
                                                pendingSeriesOpenKey = deepLinkSeriesKey,
                                                onConsumedSeriesOpen = { pendingSeriesOpenKey.value = null },
                                                layer = layer,
                                                coord = coord,
                                                tasks = tasks,
                                                metrics = metrics,
                                                compact = ap.compactCards,
                                                bottomOverlayClearanceDp = dynamicBottomInsetDp,
                                                quickUrl = quickUrl,
                                                onQuickUrl = { quickUrl = it },
                                                onAnalyzeUrl = { u ->
                                                    val target = u.trim()
                                                    if (target.isNotEmpty()) {
                                                        val batch = com.abdallahaler.admglass.engine.batch.LinkExtractor.extract(target)
                                                        if (batch.entries.size > 1) {
                                                            batchImportSeed = target
                                                            batchImportOpen = true
                                                        } else {
                                                            val single = batch.entries.firstOrNull()?.rawUrl ?: target
                                                            if (PlaylistExtractor.isPlaylistUrl(single)) playlistUrl = single
                                                            else sheetUrl = single
                                                        }
                                                        quickUrl = ""
                                                    }
                                                },
                                                onOpenBatchImport = {
                                                    batchImportSeed = null
                                                    batchImportOpen = true
                                                },
                                                filter = filter,
                                                onFilter = { filter = it },
                                                sort = sort,
                                                onSort = { sort = it },
                                                onPause = { coord.pause(it) },
                                                onResume = { coord.startOrResume(it) },
                                                onOpenFile = { task ->
                                                    task.uri?.let { u ->
                                                        if (com.abdallahaler.admglass.player.MediaPlayerActivity.isPlayableMedia(task.name)) {
                                                            com.abdallahaler.admglass.player.MediaPlayerActivity.open(this@MainActivity, u, task.name)
                                                        } else {
                                                            runCatching {
                                                                startActivity(Intent(Intent.ACTION_VIEW).apply {
                                                                    setDataAndType(Uri.parse(u), task.mimeType ?: "*/*")
                                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                                })
                                                            }
                                                        }
                                                    } ?: run { inspectorTaskId = task.id }
                                                },
                                                onCancel = { coord.cancel(it) },
                                                onDeleteRecordOnly = { coord.deleteRecordOnly(it) },
                                                onPauseAll = { coord.pauseAll() },
                                                onResumeAll = { coord.resumeAll() },
                                                onRelink = { relinkTask = it },
                                                onDetails = { inspectorTaskId = it.id },
                                            )
                                        }
                                        1 -> {
                                            val bookmarks by remember { coord.bookmarksFlow }.collectAsState(emptyList())
                                            val browsing by sessions.state.collectAsState()
                                            val target = capture?.takeIf { it.first == browsing.activeTabId }?.second
                                            BrowserRoute(
                                                replacement = target?.name,
                                                onReplacement = { link ->
                                                    capture = null
                                                    if (link != null && target != null) {
                                                        capturedUrl = link
                                                        relinkTask = target
                                                    }
                                                },
                                                sessionManager = sessions,
                                                layer = layer,
                                                bookmarks = bookmarks,
                                                bottomOverlayClearanceDp = dynamicBottomInsetDp,
                                                safeRendering = ap.browserSafeRendering,
                                                onSaveBookmark = { u, t -> scope.launch { coord.saveBookmark(u, t) } },
                                                onDeleteBookmark = { u -> scope.launch { coord.deleteBookmark(u) } },
                                                onDownloadSingle = { req ->
                                                    scope.launch { coord.enqueueBrowserRequest(req, autoStart = true) }
                                                },
                                                onDownloadBatch = { reqs, autoStart ->
                                                    scope.launch { coord.enqueueBrowserBatch(reqs, autoStart = autoStart) }
                                                },
                                                onDeepAnalyzeUrl = { captured ->
                                                    if (PlaylistExtractor.isPlaylistUrl(captured)) playlistUrl = captured
                                                    else sheetUrl = captured
                                                },
                                                onSendToBatchImport = { urlsPayload ->
                                                    batchImportSeed = urlsPayload
                                                    batchImportOpen = true
                                                    tab = 0
                                                },
                                                onNavigateBackToDownloads = { tab = 0 },
                                            )
                                        }
                                        2 -> {
                                            val tasks by remember { coord.tasksFlow }.collectAsState(emptyList())
                                            FilesTab(
                                                layer = layer,
                                                completed = tasks.filter { it.state == State.COMPLETED },
                                                bottomOverlayClearanceDp = dynamicBottomInsetDp,
                                            ) { task ->
                                                task.uri?.let { u ->
                                                    if (com.abdallahaler.admglass.player.MediaPlayerActivity.isPlayableMedia(task.name)) {
                                                        com.abdallahaler.admglass.player.MediaPlayerActivity.open(this@MainActivity, u, task.name)
                                                    } else {
                                                        runCatching {
                                                            startActivity(Intent(Intent.ACTION_VIEW).apply {
                                                                setDataAndType(Uri.parse(u), task.mimeType ?: "*/*")
                                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                            })
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        3 -> SettingsHubScreen(
                                            openUpdates = fromUpdate, onUpdatesOpened = { fromUpdate = false },
                                            layer = layer,
                                            appearance = ap,
                                            dlPrefs = dlPrefs,
                                            coord = coord,
                                            bottomOverlayClearanceDp = dynamicBottomInsetDp,
                                            onPickFolder = { folderPicker.launch(null) },
                                            onResetFolder = { scope.launch { context.downloadSettings.edit { it.remove(PrefKeys.tree) } } },
                                            onReplayIntro = { opening = true },
                                        )
                                    }
                                }
                            }
                        }

                        sheetUrl?.let { targetUrl ->
                            val engines by coord.enginesFlow.collectAsState()
                            SmartDownloadSheetV2(
                                initialUrl = targetUrl,
                                coord = coord,
                                layer = layer,
                                engines = engines,
                                onDismiss = { sheetUrl = null },
                            )
                        }

                        playlistUrl?.let { plUrl ->
                            PlaylistExplorerSheet(
                                layer = layer,
                                playlistUrl = plUrl,
                                dao = (application as AdmApp).store.queue(),
                                coord = coord,
                                onDismiss = { playlistUrl = null },
                                onEnqueue = { specs ->
                                    scope.launch { coord.enqueuePlaylist(specs, autoStart = true) }
                                    tab = 0
                                },
                                onEnqueueSingle = { singleSpec ->
                                    scope.launch { coord.enqueuePlaylist(listOf(singleSpec), autoStart = true) }
                                },
                            )
                        }

                        if (batchImportOpen) {
                            SmartBatchImportSheet(
                                initialRawText = batchImportSeed,
                                coord = coord,
                                layer = layer,
                                onDismiss = {
                                    batchImportOpen = false
                                    batchImportSeed = null
                                },
                                onCompleted = {
                                    batchImportOpen = false
                                    batchImportSeed = null
                                    tab = 0
                                },
                            )
                        }

                        if (quickAddOpen) {
                            val ar = java.util.Locale.getDefault().language == "ar"
                            var draft by remember { mutableStateOf("") }
                            AlertDialog(
                                onDismissRequest = { quickAddOpen = false },
                                containerColor = palette.surfaceContainerHigh,
                                title = { Text(if (ar) "إضافة رابط أو استيراد جماعي" else "Add URL, Playlist or Batch") },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(
                                            value = draft,
                                            onValueChange = { draft = it },
                                            placeholder = { Text(if (ar) "ألصق رابطًا واحدًا أو عدة روابط أو قائمة تشغيل..." else "Paste URL, playlist, or multiple links...") },
                                            minLines = 2,
                                            maxLines = 5,
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(16.dp),
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            TextButton(onClick = {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                                if (clip.isNotBlank()) draft = clip
                                            }) {
                                                Text(if (ar) "لصق من الحافظة" else "Paste from Clipboard")
                                            }
                                            TextButton(onClick = {
                                                quickAddOpen = false
                                                batchImportSeed = draft.trim().ifBlank { null }
                                                batchImportOpen = true
                                            }) {
                                                Text(if (ar) "استيراد TXT / جماعي" else "Smart Batch / TXT")
                                            }
                                        }
                                    }
                                },
                                confirmButton = {
                                    TextButton(
                                        enabled = draft.isNotBlank(),
                                        onClick = {
                                            val target = draft.trim()
                                            quickAddOpen = false
                                            val batch = com.abdallahaler.admglass.engine.batch.LinkExtractor.extract(target)
                                            if (batch.entries.size > 1) {
                                                batchImportSeed = target
                                                batchImportOpen = true
                                            } else {
                                                val single = batch.entries.firstOrNull()?.rawUrl ?: target
                                                if (PlaylistExtractor.isPlaylistUrl(single)) playlistUrl = single
                                                else sheetUrl = single
                                            }
                                        },
                                    ) {
                                        Text(if (ar) "تحليل / استيراد" else "Analyze / Import")
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = { quickAddOpen = false }) {
                                        Text(stringResource(R.string.cancel))
                                    }
                                },
                            )
                        }

                        relinkTask?.let { target ->
                            ReplaceLinkDialog(
                                task = target,
                                coord = coord,
                                initial = capturedUrl,
                                capture = {
                                    val page = target.sourcePageUrl?.takeIf { com.abdallahaler.admglass.browser.safeDownloadUrl(it) }
                                    capture = sessions.newTab(page) to target
                                    relinkTask = null
                                    capturedUrl = ""
                                    inspectorTaskId = null
                                    tab = 1
                                },
                                onDismiss = { relinkTask = null; capturedUrl = "" },
                                onSuccess = { relinkTask = null; capturedUrl = "" },
                            )
                        }

                        // P0 Full Progressive-Disclosure Download Inspector (replaces old AlertDialog)
                        inspectorTaskId?.let { id ->
                            DownloadInspectorSheet(
                                taskId = id,
                                coord = coord,
                                layer = layer,
                                onDismiss = { inspectorTaskId = null },
                                onReAddUrl = { url ->
                                    if (PlaylistExtractor.isPlaylistUrl(url)) playlistUrl = url
                                    else sheetUrl = url
                                },
                                onOpenInBrowser = { url ->
                                    sessions.navigateActive(url)
                                    tab = 1
                                },
                                onRelink = { relinkTask = it },
                                onDownloadSubtitles = { subRetryTask = it },
                            )
                        }

                        subRetryTask?.let { target ->
                            val ar = java.util.Locale.getDefault().language == "ar"
                            var subLangDraft by remember(target.id) {
                                val prev = SubtitleSpecParser.parse(target.formatSelector.orEmpty())?.langs?.joinToString(",") ?: "ar"
                                mutableStateOf(prev)
                            }
                            var subFmtDraft by remember(target.id) { mutableStateOf("srt") }
                            AlertDialog(
                                onDismissRequest = { subRetryTask = null },
                                title = { Text(if (ar) "تنزيل الترجمة لاحقًا (بدون إعادة تنزيل الفيديو)" else "Download Subtitles Only") },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            if (ar) "أدخل رموز اللغات مفصولة بفاصلة (مثال: ar أو ar,en):"
                                            else "Enter language codes comma-separated (e.g. ar or ar,en):",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        OutlinedTextField(
                                            value = subLangDraft,
                                            onValueChange = { subLangDraft = it },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(14.dp),
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf("srt", "vtt", "ass").forEach { f ->
                                                FilterChip(
                                                    selected = subFmtDraft == f,
                                                    onClick = { subFmtDraft = f },
                                                    label = { Text(f.uppercase()) },
                                                )
                                            }
                                        }
                                    }
                                },
                                confirmButton = {
                                    TextButton(
                                        enabled = subLangDraft.isNotBlank(),
                                        onClick = {
                                            val langs = subLangDraft.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                                            scope.launch {
                                                coord.enqueueSubtitlesForCompletedTask(target, langs, subFmtDraft)
                                            }
                                            subRetryTask = null
                                        },
                                    ) { Text(if (ar) "تنزيل الترجمة فقط" else "Download Subtitles") }
                                },
                                dismissButton = {
                                    TextButton(onClick = { subRetryTask = null }) { Text(stringResource(R.string.cancel)) }
                                },
                            )
                        }
                    }
                    if (opening) {
                        LaunchMark(
                            modifier = Modifier.zIndex(100f),
                        ) { opening = false }
                    }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveDownloadMiniPillHost(
    coord: DownloadCoordinator,
    contentLayer: Backdrop?,
    visibleOnTab: Boolean,
    mode: MiniPillMode,
    onTap: () -> Unit,
) {
    if (!visibleOnTab || mode == MiniPillMode.HIDDEN) return
    val tasks by remember { coord.tasksFlow }.collectAsState(emptyList())
    val metrics by coord.metrics.collectAsState()
    val liveTask = tasks.firstOrNull { it.state == State.DOWNLOADING || it.state == State.ANALYZING || it.state == State.MERGING }
    val liveMetrics = liveTask?.let { metrics[it.id] }
    val palette = MaterialTheme.colorScheme
    var expandedBubble by remember { mutableStateOf(false) }

    AnimatedVisibility(
        visible = liveTask != null,
        enter = slideInVertically { it / 2 } + fadeIn() + scaleIn(initialScale = 0.92f),
        exit = slideOutVertically { it / 2 } + fadeOut() + scaleOut(targetScale = 0.92f),
    ) {
        liveTask?.let { active ->
            val pct = liveMetrics?.percent?.div(100f)?.coerceIn(0f, 1f)
                ?: active.total?.takeIf { it > 0 }?.let { (active.bytes.toFloat() / it).coerceIn(0f, 1f) }
            val spd = liveMetrics?.bytesPerSecond ?: 0.0

            if (mode == MiniPillMode.BUBBLE && !expandedBubble) {
                // True 1:1 Circular Optical Bubble (zero rectangular bleed!)
                OpticalGlassSurface(
                    source = contentLayer,
                    shape = CircleShape,
                    baseColor = palette.surfaceContainer,
                    shadowRadius = 10.dp,
                    shadowAlpha = 0.22f,
                    modifier = Modifier.size(54.dp).aspectRatio(1f).elasticPress().clickable { expandedBubble = true },
                    contentAlignment = Alignment.Center,
                ) {
                    if (pct != null) {
                        CircularProgressIndicator(
                            progress = { pct },
                            modifier = Modifier.size(44.dp),
                            strokeWidth = 3.dp,
                            color = palette.primary,
                        )
                    } else {
                        CircularProgressIndicator(modifier = Modifier.size(44.dp), strokeWidth = 3.dp, color = palette.primary)
                    }
                    Text(
                        if (pct != null) "${(pct * 100).toInt()}%" else "↓",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.primary,
                    )
                }
            } else {
                // Strictly Clipped Rounded Capsule MiniPill (zero rectangular gray bleed!)
                OpticalGlassSurface(
                    source = contentLayer,
                    shape = CircleShape,
                    baseColor = palette.surfaceContainer,
                    shadowRadius = 10.dp,
                    shadowAlpha = 0.22f,
                    modifier = Modifier.fillMaxWidth().elasticPress().clickable {
                        if (mode == MiniPillMode.BUBBLE) expandedBubble = false
                        onTap()
                    },
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier.size(34.dp).aspectRatio(1f).clip(CircleShape).background(palette.primary.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            GlassIcon(AdmIcon.Downloads, size = 16.dp, tint = palette.primary)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(active.name, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val info = buildString {
                                if (spd > 0.0) append(Formatters.speed(spd)) else append(stringResource(R.string.state_downloading))
                                if (pct != null) append(" · ${(pct * 100).toInt()}%")
                            }
                            Text(info, style = MaterialTheme.typography.labelSmall, color = palette.primary, maxLines = 1)
                            if (pct != null) {
                                LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape), strokeCap = StrokeCap.Round)
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape), strokeCap = StrokeCap.Round)
                            }
                        }
                        GlassIconButton(source = contentLayer, icon = AdmIcon.Pause, onClick = { coord.pause(active.id) }, buttonSize = 36.dp, iconSize = 16.dp)
                    }
                }
            }
        }
    }
}

/** Default flat downloads view: noisy season/series grouping is opt-in (ADM-029-C30). */
internal const val DEFAULT_SERIES_GROUPING = false

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun DownloadsTab(
    openSeriesPage: (String) -> Unit,
    pendingSeriesOpenKey: String? = null,
    onConsumedSeriesOpen: () -> Unit = {},
    layer: Backdrop?,
    coord: DownloadCoordinator,
    tasks: List<Task>,
    metrics: Map<Long, LiveMetrics>,
    compact: Boolean,
    bottomOverlayClearanceDp: androidx.compose.ui.unit.Dp,
    quickUrl: String,
    onQuickUrl: (String) -> Unit,
    onAnalyzeUrl: (String) -> Unit,
    onOpenBatchImport: () -> Unit,
    filter: Filter,
    onFilter: (Filter) -> Unit,
    sort: TaskSort,
    onSort: (TaskSort) -> Unit,
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onOpenFile: (Task) -> Unit,
    onCancel: (Long) -> Unit,
    onDeleteRecordOnly: (Long) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onRelink: (Task) -> Unit,
    onDetails: (Task) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val palette = MaterialTheme.colorScheme
    val ar = java.util.Locale.getDefault().language == "ar"
    val cardPrefs=remember { context.getSharedPreferences("cards",0) }
    var mask by remember { mutableIntStateOf(cardPrefs.getInt("mask",0)) }
    var customize by remember {mutableStateOf(false)}
    var diagnose by remember {mutableStateOf(false)}
    if(customize) CardStyle(mask,ar,{mask=it;cardPrefs.edit().putInt("mask",it).apply()}){customize=false}
    if(diagnose) QueueHealth(tasks,ar,onDetails,onRelink){diagnose=false}

    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var batchNotice by remember { mutableStateOf<String?>(null) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var layout by remember{mutableIntStateOf(cardPrefs.getInt("layout27",0).coerceIn(0,3))}
    var tools by rememberSaveable{mutableStateOf(false)}
    var showDisplayTools by remember { mutableStateOf(false) }
    var searching by rememberSaveable{mutableStateOf(false)}
    var expandedStats by remember{mutableStateOf(cardPrefs.getBoolean("stats27",true))}
    var pins by remember{mutableStateOf(cardPrefs.getStringSet("pins27",emptySet()).orEmpty().toSet())}
    val layouts=if(ar) listOf("تفصيلي","مضغوط","شبكة","مجلدات") else listOf("Detailed","Compact","Grid","Folders")
    var groupedViewMode by remember {
        mutableStateOf(cardPrefs.getBoolean("series_grouping_opt_in", DEFAULT_SERIES_GROUPING))
    }
    var autoCategories by remember {
        mutableStateOf(cardPrefs.getBoolean("auto_category_folders", false))
    }
    val liveDlPrefs by remember { context.downloadPrefs() }.collectAsState(DownloadPrefs())
    val speedCapKib = liveDlPrefs.limitKib
    var schedulePolicy by remember {
        mutableStateOf(com.abdallahaler.admglass.downloads.QueueScheduleStore.load(context))
    }
    val pendingDeletes = remember { mutableStateMapOf<Long, String>() }
    val pendingDeleteJobs = remember { mutableMapOf<Long, kotlinx.coroutines.Job>() }
    fun scheduleSoftDelete(task: Task) {
        if (pendingDeletes.containsKey(task.id)) return
        pendingDeletes[task.id] = task.name
        pendingDeleteJobs[task.id]?.cancel()
        pendingDeleteJobs[task.id] = scope.launch {
            kotlinx.coroutines.delay(4000L)
            if (pendingDeletes.remove(task.id) != null) {
                pendingDeleteJobs.remove(task.id)
                onDeleteRecordOnly(task.id)
            }
        }
    }
    fun undoSoftDelete(taskId: Long) {
        pendingDeleteJobs.remove(taskId)?.cancel()
        pendingDeletes.remove(taskId)
    }
    DisposableEffect(Unit) {
        onDispose {
            pendingDeleteJobs.values.forEach { it.cancel() }
            pendingDeleteJobs.clear()
            pendingDeletes.keys.toList().forEach { id -> onDeleteRecordOnly(id) }
            pendingDeletes.clear()
        }
    }
    var dismissedClipUrl by remember { mutableStateOf<String?>(null) }
    var detectedClipUrl by remember { mutableStateOf<String?>(null) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    kotlinx.coroutines.delay(220L)
                    val clip = runCatching {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                    }.getOrNull()
                    detectedClipUrl = ClipboardUrlDetector.extractNewUrl(clip, dismissedClipUrl)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    if (showDisplayTools) {
        ModalBottomSheet(
            onDismissRequest = { showDisplayTools = false },
            containerColor = palette.surfaceContainerHigh,
        ) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    if (ar) "أدوات العرض والطابور" else "Display & Queue Tools",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(if (ar) "تخطيط القائمة" else "List Layout", style = MaterialTheme.typography.labelMedium, color = palette.primary)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    layouts.forEachIndexed { i, name ->
                        FilterChip(
                            selected = layout == i,
                            onClick = { layout = i; cardPrefs.edit().putInt("layout27", i).apply() },
                            label = { Text(name) },
                        )
                    }
                }
                Text(if (ar) "الفرز" else "Sort By", style = MaterialTheme.typography.labelMedium, color = palette.primary)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TaskSort.entries.forEach { s ->
                        FilterChip(
                            selected = sort == s,
                            onClick = { onSort(s) },
                            label = { Text(if (ar) s.labelAr else s.labelEn) },
                        )
                    }
                }
                var watchMode by remember { mutableStateOf(coord.watchMode()) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (ar) "وضع المشاهدة للفيديو المباشر الجديد (تلقائي)" else "Watch mode for new direct videos (Auto)",
                        modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = watchMode, onCheckedChange = { watchMode = it; coord.setWatchMode(it) })
                }
                Text(if (ar) "تحديد السرعة السريع" else "Quick Speed Cap", style = MaterialTheme.typography.labelMedium, color = palette.primary)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.abdallahaler.admglass.downloads.SPEED_CAP_PRESETS_KIB.forEach { cap ->
                        val label = when (cap) {
                            0 -> if (ar) "غير محدود" else "Unlimited"
                            2048 -> "2 MB/s"
                            512 -> "500 KB/s"
                            else -> "$cap KB/s"
                        }
                        FilterChip(
                            selected = speedCapKib == cap,
                            onClick = { coord.setSpeedLimitKib(cap) },
                            label = { Text(label) },
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { showDisplayTools = false; onPauseAll() },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.pause_all), maxLines = 1) }
                    FilledTonalButton(
                        onClick = { showDisplayTools = false; onResumeAll() },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.resume_all), maxLines = 1) }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = tools,
                        onClick = { tools = !tools },
                        label = { Text(if (ar) "شريط اللصق السريع" else "Quick URL Bar") },
                    )
                    FilterChip(
                        selected = expandedStats,
                        onClick = { expandedStats = !expandedStats; cardPrefs.edit().putBoolean("stats27", expandedStats).apply() },
                        label = { Text(if (ar) "بطاقة الإحصائيات" else "Live Stats") },
                    )
                    AssistChip(onClick = { showDisplayTools = false; customize = true }, label = { Text(if (ar) "نمط البطاقات" else "Card Style") })
                    AssistChip(onClick = { showDisplayTools = false; diagnose = true }, label = { Text(if (ar) "تشخيص الطابور" else "Diagnostics") })
                }
                // Queue Scheduler (Overnight / Charging Only)
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(palette.surfaceContainer).padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (ar) "جدولة الطابور الذكية (23:00–07:00)" else "Smart Queue Schedule (23:00–07:00)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (ar) "يشغّل المهام المنتظرة خلال الفترة الليلية فقط" else "Dispatches queued items during night window",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = schedulePolicy.enabled,
                        onCheckedChange = { en ->
                            val next = schedulePolicy.copy(enabled = en)
                            schedulePolicy = next
                            coord.updateSchedulePolicy(next)
                        },
                    )
                }
                if (schedulePolicy.enabled) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = schedulePolicy.chargingOnly,
                            onClick = {
                                val next = schedulePolicy.copy(chargingOnly = !schedulePolicy.chargingOnly)
                                schedulePolicy = next
                                coord.updateSchedulePolicy(next)
                            },
                            label = { Text(if (ar) "أثناء الشحن فقط" else "Charging only") },
                        )
                    }
                }
                // Auto-category folder routing
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(palette.surfaceContainer).padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (ar) "فرز تلقائي في مجلدات حسب النوع" else "Auto-sort into category folders",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (ar) "Video • Audio • Documents • Archives • APK" else "Video • Audio • Documents • Archives • APK",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoCategories,
                        onCheckedChange = { en ->
                            autoCategories = en
                            cardPrefs.edit().putBoolean("auto_category_folders", en).apply()
                        },
                    )
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(palette.surfaceContainer).padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (ar) "تجميع المواسم والمسلسلات (اختياري)" else "Group Series & Seasons (Optional)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (ar) "إيقاف افتراضي لعرض أنظف وأكثر وضوحًا" else "Off by default for a cleaner flat queue",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = groupedViewMode,
                        onCheckedChange = { enabled ->
                            groupedViewMode = enabled
                            cardPrefs.edit().putBoolean("series_grouping_opt_in", enabled).apply()
                        },
                    )
                }
            }
        }
    }
    var openSeriesGroupKey by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingSeriesOpenKey) {
        if (!pendingSeriesOpenKey.isNullOrBlank()) {
            layout=0
            groupedViewMode = true
            openSeriesGroupKey = pendingSeriesOpenKey
            onConsumedSeriesOpen()
        }
    }
    var repairingAll by remember { mutableStateOf(false) }

    var search by rememberSaveable { mutableStateOf("") }
    var debouncedSearch by remember { mutableStateOf("") }
    LaunchedEffect(search) {
        if (search.isEmpty()) debouncedSearch = ""
        else { kotlinx.coroutines.delay(200L); debouncedSearch = search }
    }
    val terms = remember(debouncedSearch) { searchText(normalizeSearchText(debouncedSearch)).split(' ').filter { it.isNotBlank() } }
    val matching = remember(tasks, terms) { if (terms.isEmpty()) tasks else tasks.filter { it.matchesSearch(terms) } }
    val activeCount = tasks.count { Filter.ACTIVE.matches(it.state) }
    val doneCount = tasks.count { it.state == State.COMPLETED }
    val totalSpeed = metrics.values.sumOf { it.bytesPerSecond }
    val repairableCount = remember(tasks) { coord.countRepairableTasks(tasks) }
    val tasksById = remember(tasks) { tasks.associateBy { it.id } }

    var foldDone by remember { mutableStateOf(cardPrefs.getBoolean("foldDone", false)) }
    val hideDone = foldDone && filter == Filter.ALL && terms.isEmpty()
    val filtered = remember(matching, filter, sort, pins, hideDone) {
        val base = matching.filter { filter.matches(it.state) && !(hideDone && it.state == State.COMPLETED) }
        when (sort) {
            TaskSort.RUNNING -> return@remember base.sortedWith(
                compareBy<Task> { it.state.queueRank() }
                    .thenByDescending { it.id.toString() in pins }
                    .thenByDescending { it.id })
            TaskSort.DATE -> return@remember base.sortedByDescending { it.created }
            TaskSort.NEWEST -> base.sortedByDescending { it.id }
            TaskSort.NAME -> base.sortedBy { it.name.lowercase() }
            TaskSort.SIZE -> base.sortedByDescending { it.total ?: it.bytes }
            TaskSort.STATE -> base.sortedBy { it.state.ordinal }
        }.sortedByDescending{it.id.toString() in pins}
    }

    val splitRunning = sort == TaskSort.RUNNING && layout < 2 && groupedViewMode && selectedIds.isEmpty()
    val groupedQueue = remember(filtered, splitRunning) {
        val records = filtered.filterNot { splitRunning && it.state.queueRank() < 2 }.map { t ->
            com.abdallahaler.admglass.engine.batch.QueueTaskRecord(
                id = t.id,
                name = t.name,
                originalName = t.originalName,
                displayName = t.displayName,
                url = t.url,
                stateName = t.state.name,
                bytes = t.bytes,
                total = t.total,
                groupKey = t.groupKey,
                groupTitle = t.groupTitle,
                seasonNumber = t.seasonNumber,
                episodeNumber = t.episodeNumber,
                formatLabel = t.formatLabel,
                tracksVerified = t.tracksVerified == 1,
                tracksJson = t.tracksJson,
                problem = t.problem,
                uri = t.uri,
            )
        }
        com.abdallahaler.admglass.engine.batch.QueueSeriesGrouper.group(records).singleEpisodesAsFiles()
    }

    val allTasksGrouped = remember(tasks, openSeriesGroupKey, groupedQueue, splitRunning, hideDone) {
        if (openSeriesGroupKey == null || (!splitRunning && !hideDone && filter == Filter.ALL && terms.isEmpty())) return@remember groupedQueue
        val records = tasks.map { t ->
            com.abdallahaler.admglass.engine.batch.QueueTaskRecord(
                id = t.id,
                name = t.name,
                originalName = t.originalName,
                displayName = t.displayName,
                url = t.url,
                stateName = t.state.name,
                bytes = t.bytes,
                total = t.total,
                groupKey = t.groupKey,
                groupTitle = t.groupTitle,
                seasonNumber = t.seasonNumber,
                episodeNumber = t.episodeNumber,
                formatLabel = t.formatLabel,
                tracksVerified = t.tracksVerified == 1,
                tracksJson = t.tracksJson,
                problem = t.problem,
                uri = t.uri,
            )
        }
        com.abdallahaler.admglass.engine.batch.QueueSeriesGrouper.group(records).singleEpisodesAsFiles()
    }

    val visibleStandaloneTasks = remember(filtered, groupedQueue, groupedViewMode, selectedIds) {
        if (groupedViewMode && groupedQueue.seriesGroups.isNotEmpty() && selectedIds.isEmpty()) {
            filtered.filter { it.id in groupedQueue.standaloneTaskIds }
        } else {
            filtered
        }
    }

    // Drop stale IDs if tasks were removed
    LaunchedEffect(filtered) {
        if (selectedIds.isNotEmpty()) {
            val valid = filtered.map { it.id }.toSet()
            val pruned = selectedIds.intersect(valid)
            if (pruned.size != selectedIds.size) selectedIds = pruned
        }
    }

    fun copyUrls(list: List<Task>) {
        val text = list.joinToString("\n") { InspectorRedactor.copyableOriginalUrl(it) }
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("ADM URLs", text))
        batchNotice = if (ar) "تم نسخ ${Formatters.count(list.size)} رابط (رابط بكل سطر)" else "Copied ${Formatters.count(list.size)} URL(s) (1 per line)"
    }

    fun shareUrls(list: List<Task>) {
        val text = list.joinToString("\n") { InspectorRedactor.copyableOriginalUrl(it) }
        runCatching {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }, null))
        }
    }

    fun repairSingleTask(task: Task) {
        scope.launch {
            val res = coord.repairTaskMetadata(task.id, probeServerIfNeeded = true)
            batchNotice = res.fold(
                onSuccess = { rep ->
                    if (rep.changed) {
                        if (ar) "تم إصلاح الاسم: ${rep.name}" else "Repaired filename: ${rep.name}"
                    } else {
                        if (ar) "معلومات الملف سليمة بالفعل" else "Metadata is already accurate"
                    }
                },
                onFailure = { (if (ar) "فشل الإصلاح: " else "Repair failed: ") + (it.message ?: "") },
            )
        }
    }

    fun androidx.compose.foundation.lazy.LazyListScope.taskRows(entries: List<Task>) {
        itemsIndexed(entries.filterNot { pendingDeletes.containsKey(it.id) }, key = { _, it -> it.id }) { index, task ->
            val isSelected = task.id in selectedIds
            val swipeState = rememberSwipeToDismissBoxState()
            SwipeToDismissBox(
                state = swipeState,
                enableDismissFromStartToEnd = selectedIds.isEmpty(),
                enableDismissFromEndToStart = selectedIds.isEmpty(),
                onDismiss = { value ->
                    if (selectedIds.isEmpty()) {
                        when (value) {
                            SwipeToDismissBoxValue.StartToEnd -> {
                                when (task.state) {
                                    State.DOWNLOADING -> onPause(task.id)
                                    State.PAUSED, State.QUEUED, State.FAILED, State.WAITING_NETWORK -> onResume(task.id)
                                    else -> onDetails(task)
                                }
                                scope.launch { swipeState.reset() }
                            }
                            SwipeToDismissBoxValue.EndToStart -> {
                                scheduleSoftDelete(task)
                                scope.launch { swipeState.reset() }
                            }
                            SwipeToDismissBoxValue.Settled -> {}
                        }
                    } else {
                        scope.launch { swipeState.reset() }
                    }
                },
                backgroundContent = {
                    val dir = swipeState.dismissDirection
                    val bgColor = when (dir) {
                        SwipeToDismissBoxValue.StartToEnd -> palette.primaryContainer
                        SwipeToDismissBoxValue.EndToStart -> palette.errorContainer
                        SwipeToDismissBoxValue.Settled -> androidx.compose.ui.graphics.Color.Transparent
                    }
                    val align = when (dir) {
                        SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
                        else -> Alignment.CenterStart
                    }
                    Box(
                        Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).background(bgColor).padding(horizontal = 20.dp),
                        contentAlignment = align,
                    ) {
                        when (dir) {
                            SwipeToDismissBoxValue.StartToEnd -> GlassIcon(
                                icon = if (task.state == State.DOWNLOADING) AdmIcon.Pause else AdmIcon.ResumeDownload,
                                size = 22.dp,
                                tint = palette.onPrimaryContainer,
                            )
                            SwipeToDismissBoxValue.EndToStart -> GlassIcon(
                                icon = AdmIcon.Trash,
                                size = 22.dp,
                                tint = palette.onErrorContainer,
                            )
                            SwipeToDismissBoxValue.Settled -> {}
                        }
                    }
                },
            ) {
            Column(Modifier.staggeredGlassEnter(index)) {
                if(task.id.toString() in pins) Text(if(ar)"★ مثبت" else "★ Pinned",style=MaterialTheme.typography.labelSmall,color=palette.primary)
                TaskCard(
                    coord = coord,
                    layer = layer,
                    task = task,
                    live = metrics[task.id],
                    compact = layout==1 || compact || mask and 1!=0, mask=mask,
                    isSelected = isSelected,
                    inSelectionMode = selectedIds.isNotEmpty(),
                    onToggleSelect = {
                        selectedIds = if (isSelected) selectedIds - task.id else selectedIds + task.id
                    },
                    onLongPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        selectedIds = selectedIds + task.id
                    },
                    onPause = onPause,
                    onResume = onResume,
                    onOpenFile = onOpenFile,
                    onCancel = onCancel,
                    onDeleteRecordOnly = onDeleteRecordOnly,
                    onRelink = onRelink,
                    onDetails = onDetails,
                    onRepair = { repairSingleTask(task) },
                    onCopyUrl = { copyUrls(listOf(task)) },
                    onShareUrl = { shareUrls(listOf(task)) },
                )
            }
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = bottomOverlayClearanceDp + 52.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
    ) {
        // Header or Multi-Select Action Bar
        item {
            if (selectedIds.isNotEmpty()) {
                val chosenTasks = remember(tasks, selectedIds) { tasks.filter { it.id in selectedIds } }
                GlassCard(layer, Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), padding = 12.dp) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (ar) "محدد: ${Formatters.count(selectedIds.size)}" else "Selected: ${Formatters.count(selectedIds.size)}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.primary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = {
                                selectedIds = if (selectedIds.size == filtered.size) emptySet() else filtered.map { it.id }.toSet()
                            }) { Text(if (selectedIds.size == filtered.size) (if (ar) "إلغاء الكل" else "None") else (if (ar) "تحديد الكل" else "Select All")) }
                            TextButton(onClick = { selectedIds = emptySet() }) { Text(if (ar) "إغلاق" else "Done") }
                        }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val ids=chosenTasks.map{it.id.toString()}
                        val allPinned=ids.all{it in pins}
                        AssistChip(onClick={
                            pins=if(allPinned)pins-ids.toSet() else pins+ids
                            cardPrefs.edit().putStringSet("pins27",pins).apply()
                            if(!allPinned) groupedViewMode=false
                            selectedIds=emptySet()
                        },label={Text(if(allPinned){if(ar)"إلغاء التثبيت" else "Unpin"} else if(ar)"تثبيت" else "Pin")})
                        AssistChip(onClick = { copyUrls(chosenTasks) }, label = { Text(if (ar) "نسخ الروابط" else "Copy URLs") })
                        AssistChip(onClick = { shareUrls(chosenTasks) }, label = { Text(if (ar) "تصدير TXT/مشاركة" else "Share / TXT") })
                        AssistChip(onClick = {
                            scope.launch {
                                val r = coord.batchPause(selectedIds)
                                batchNotice = if (ar) "إيقاف: نُفذ ${r.executed} · تم تجاوز ${r.skipped}" else "Pause: ${r.executed} ok, ${r.skipped} skipped"
                                selectedIds = emptySet()
                            }
                        }, label = { Text(if (ar) "إيقاف" else "Pause") })
                        AssistChip(onClick = {
                            scope.launch {
                                val r = coord.batchResume(selectedIds)
                                batchNotice = if (ar) "استكمال: نُفذ ${r.executed} · تم تجاوز ${r.skipped}" else "Resume: ${r.executed} ok, ${r.skipped} skipped"
                                selectedIds = emptySet()
                            }
                        }, label = { Text(if (ar) "استكمال" else "Resume") })
                        AssistChip(onClick = { showBatchDeleteConfirm = true }, label = { Text(if (ar) "حذف المحدد" else "Delete", color = palette.error) })
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("ADM Glass", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "${Formatters.speed(totalSpeed)} · $activeCount " + if (ar) "نشط" else "active",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.primary,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlassIconButton(
                            source = layer,
                            icon = AdmIcon.Search,
                            onClick = { searching = !searching; if (!searching) search = "" },
                            contentDescription = if (ar) "بحث" else "Search",
                        )
                        GlassIconButton(
                            source = layer,
                            icon = AdmIcon.Folder,
                            onClick = onOpenBatchImport,
                            contentDescription = if (ar) "الاستيراد الجماعي" else "Batch Import",
                        )
                        GlassIconButton(
                            source = layer,
                            icon = AdmIcon.More,
                            onClick = { showDisplayTools = true },
                            contentDescription = if (ar) "أدوات العرض والطابور" else "Display & Queue Tools",
                        )
                        if (activeCount > 0) {
                            GlassIconButton(
                                source = layer,
                                icon = AdmIcon.Pause,
                                onClick = onPauseAll,
                                contentDescription = stringResource(R.string.pause_all),
                                tint = palette.primaryContainer,
                                contentColor = palette.onPrimaryContainer,
                            )
                        } else {
                            GlassIconButton(
                                source = layer,
                                icon = AdmIcon.ResumeDownload,
                                onClick = onResumeAll,
                                contentDescription = stringResource(R.string.resume_all),
                                tint = palette.primaryContainer,
                                contentColor = palette.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
        }
        // One-tap Repair Banner when legacy/broken filenames (e.g. Download 01.bin) exist in queue
        if (repairableCount > 0) {
            item {
                GlassCard(layer, Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), padding = 12.dp) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                if (ar) "تتوفر أسماء حقيقية لـ ${Formatters.count(repairableCount)} تنزيل"
                                else "Real filenames recoverable for ${Formatters.count(repairableCount)} download(s)",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = palette.primary,
                            )
                            Text(
                                if (ar) "إصلاح آمن دون حذف الملفات الجزئية أو فقدان التقدم"
                                else "Safe metadata repair preserving partial files & progress",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(
                            enabled = !repairingAll,
                            onClick = {
                                scope.launch {
                                    repairingAll = true
                                    val rep = coord.repairAllBrokenTasks(probeServerIfNeeded = false)
                                    repairingAll = false
                                    batchNotice = if (ar) {
                                        "تم إصلاح ${Formatters.count(rep.repairedCount)} ملف بأمان دون فقدان التقدم"
                                    } else {
                                        "Safely repaired ${Formatters.count(rep.repairedCount)} file(s) with progress preserved"
                                    }
                                }
                            },
                        ) {
                            Text(if (repairingAll) (if (ar) "جارٍ الإصلاح…" else "Repairing…") else (if (ar) "إصلاح الكل" else "Repair All"))
                        }
                    }
                }
            }
        }

        if (pendingDeletes.isNotEmpty()) {
            items(pendingDeletes.entries.toList(), key = { "undo_delete_${it.key}" }) { (delId, delName) ->
                Surface(shape = RoundedCornerShape(16.dp), color = palette.errorContainer.copy(alpha = 0.85f)) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (ar) "تم إزالة «${delName.take(28)}»" else "Removed \"${delName.take(28)}\"",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.onErrorContainer,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = { undoSoftDelete(delId) }) {
                            Text(if (ar) "تراجع" else "Undo", fontWeight = FontWeight.Bold, color = palette.onErrorContainer)
                        }
                    }
                }
            }
        }

        detectedClipUrl?.let { clipUrl ->
            item(key = "smart_clipboard_pill") {
                val clipHost = remember(clipUrl) { clipUrl.toHttpUrlOrNull()?.host ?: clipUrl.take(36) }
                GlassCard(layer, Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), padding = 10.dp) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassIcon(AdmIcon.Paste, size = 18.dp, tint = palette.primary)
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (ar) "رابط جديد في الحافظة" else "Link in clipboard",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.primary,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(clipHost, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        FilledTonalButton(
                            onClick = {
                                dismissedClipUrl = clipUrl
                                detectedClipUrl = null
                                onAnalyzeUrl(clipUrl)
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) { Text(if (ar) "تحليل" else "Analyze", maxLines = 1) }
                        IconButton(
                            onClick = { dismissedClipUrl = clipUrl; detectedClipUrl = null },
                            modifier = Modifier.size(32.dp),
                        ) { GlassIcon(AdmIcon.Close, size = 16.dp, tint = palette.onSurfaceVariant) }
                    }
                }
            }
        }

        if (speedCapKib > 0 || schedulePolicy.enabled) {
            item(key = "policy_badge") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (speedCapKib > 0) {
                        val capLabel = if (speedCapKib >= 1024) "${speedCapKib / 1024} MB/s" else "$speedCapKib KB/s"
                        AssistChip(
                            onClick = { showDisplayTools = true },
                            label = { Text((if (ar) "حد السرعة: " else "Cap: ") + capLabel) },
                        )
                    }
                    if (schedulePolicy.enabled) {
                        AssistChip(
                            onClick = { showDisplayTools = true },
                            label = {
                                Text(
                                    (if (ar) "مجدول " else "Scheduled ") +
                                        "${schedulePolicy.startHour}:00–${schedulePolicy.endHour}:00" +
                                        (if (schedulePolicy.chargingOnly) (if (ar) " • شحن" else " • AC") else ""),
                                )
                            },
                        )
                    }
                }
            }
        }

        batchNotice?.let { note ->
            item {
                Surface(shape = RoundedCornerShape(14.dp), color = palette.secondaryContainer.copy(alpha = 0.7f)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(note, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)
                            .semantics { liveRegion = LiveRegionMode.Polite })
                        TextButton(onClick = { batchNotice = null }, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                            Text(if (ar) "إغلاق" else "Dismiss")
                        }
                    }
                }
            }
        }

        // Quick-paste Liquid Glass URL bar
        if(tools || tasks.isEmpty() || quickUrl.isNotEmpty()) item {
            GlassCard(layer, Modifier.fillMaxWidth(), shape = CircleShape, padding = 6.dp) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    GlassIconButton(
                        source = layer,
                        icon = AdmIcon.Paste,
                        onClick = {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                            if (clip.isNotEmpty()) onAnalyzeUrl(clip)
                        },
                        buttonSize = 40.dp,
                        iconSize = 20.dp,
                        contentDescription = stringResource(R.string.paste),
                    )
                    OutlinedTextField(
                        value = quickUrl,
                        onValueChange = onQuickUrl,
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.paste_bar_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        shape = CircleShape,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { onAnalyzeUrl(quickUrl) }),
                    )
                    GlassIconButton(
                        source = layer,
                        icon = AdmIcon.Add,
                        onClick = {
                            if (quickUrl.isNotBlank()) onAnalyzeUrl(quickUrl)
                            else {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                                onAnalyzeUrl(clip.ifBlank { "https://" })
                            }
                        },
                        buttonSize = 42.dp,
                        iconSize = 20.dp,
                        contentDescription = stringResource(R.string.add_download),
                        tint = palette.primary,
                        contentColor = palette.onPrimary,
                    )
                }
            }
        }

        // Live stats Glass Card (Speed + Active + Completed)
        if (expandedStats) item(key = "transfer-stats") {
            val downloading = tasks.filter { it.state == State.DOWNLOADING }
            val remaining = downloading.sumOf { ((it.total ?: 0L) - it.bytes).coerceAtLeast(0L) }
            val unknown = downloading.count { (it.total ?: 0L) <= 0L }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassCard(layer, Modifier.weight(1.2f), shape = RoundedCornerShape(22.dp), padding = 14.dp) {
                    Text(stringResource(R.string.stat_speed), style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    SpeedReadout(totalSpeed, downloading.isNotEmpty(), ar)
                }
                GlassCard(layer, Modifier.weight(1f), shape = RoundedCornerShape(22.dp), padding = 14.dp) {
                    Text(stringResource(R.string.stat_active), style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(Formatters.count(activeCount, pad2 = true), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        if (ar) "${Formatters.count(doneCount)} مكتمل" else "${Formatters.count(doneCount)} completed",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.onSurfaceVariant,
                    )
                    if (downloading.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(if (ar) "المتبقي للتنزيلات الجارية" else "Remaining in progress",
                            style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                        if (remaining > 0 || unknown == 0) {
                            Text(Formatters.bytes(remaining), style = MaterialTheme.typography.titleMedium)
                        }
                        if (unknown > 0) {
                            Text(if (ar) "حجم غير معروف لـ $unknown" else "$unknown unknown sizes",
                                style = MaterialTheme.typography.labelSmall)
                        } else if (totalSpeed >= 1 && remaining > 0) {
                            val estimate = Formatters.eta(kotlin.math.ceil(remaining / totalSpeed).toLong())
                            Text(if (ar) "حوالي $estimate" else "About $estimate",
                                style = MaterialTheme.typography.labelMedium, color = palette.primary)
                        }
                    }
                }
            }
        }

        if (searching || search.isNotEmpty()) {
            item(key = "queue-search") {
                OutlinedTextField(value = search, onValueChange = { search = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
                    placeholder = { Text(if (ar) "بحث بالاسم، الموقع أو الحلقة" else "Find a file, site or episode") },
                    trailingIcon = {
                        if (search.isNotEmpty()) TextButton(onClick = { search = "" }) {
                            Text(if (ar) "مسح" else "Clear")
                        }
                    })
            }
        }
        // Filter, Sort & Grouped/Individual View Mode Row
        item {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Filter.entries.forEach { option ->
                    val label = when (option) {
                        Filter.ALL -> stringResource(R.string.filter_all)
                        Filter.ACTIVE -> stringResource(R.string.filter_active)
                        Filter.WAITING -> if (ar) "منتظرة" else "Waiting"
                        Filter.PAUSED -> stringResource(R.string.filter_paused)
                        Filter.FAILED -> if (ar) "فشلت" else "Failed"
                        Filter.DONE -> stringResource(R.string.filter_done)
                    }
                    val count = matching.count { option.matches(it.state) }
                    FilterChip(filter == option, { onFilter(option) },
                        { Text("$label (${Formatters.count(count)})") },
                        modifier = Modifier.springPopSelection(filter == option), shape = CircleShape)
                }
            }
        }

        if (filter == Filter.ALL && terms.isEmpty() && doneCount > 0) item(key = "fold-done") {
            TextButton(onClick = {
                foldDone = !foldDone
                cardPrefs.edit().putBoolean("foldDone", foldDone).apply()
            }) {
                Text(if (ar) (if (hideDone) "إظهار المكتمل ($doneCount)" else "طيّ المكتمل ($doneCount)")
                    else if (hideDone) "Show completed ($doneCount)" else "Hide completed ($doneCount)")
            }
        }
        if (splitRunning) taskRows(filtered.filter { it.state.queueRank() < 2 })

        // Interactive Tappable Series Cards (ONLY in Grouped View — episodes are NOT duplicated below!)
        if (sort != TaskSort.DATE && layout<2 && groupedViewMode && selectedIds.isEmpty() && groupedQueue.seriesGroups.isNotEmpty()) {
            items(groupedQueue.seriesGroups, key = { "series_card_${it.groupKey}" }) { group ->
                GlassCard(
                    source = layer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { openSeriesGroupKey = group.groupKey },
                    shape = RoundedCornerShape(22.dp),
                    padding = 14.dp,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier.size(44.dp).clip(CircleShape).background(palette.primaryContainer.copy(alpha = 0.78f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    GlassIcon(AdmIcon.Folder, size = 21.dp, tint = palette.onPrimaryContainer)
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        Formatters.filenameLtr(group.title),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val summaryLine = buildString {
                                        append(
                                            if (ar) "${Formatters.count(group.seasons.size)} موسم · ${Formatters.count(group.uniqueEpisodeCount)} حلقة"
                                            else "${Formatters.count(group.seasons.size)} season(s) · ${Formatters.count(group.uniqueEpisodeCount)} ep(s)"
                                        )
                                        if (group.knownTotalBytes > 0L) {
                                            append(" · ")
                                            append(Formatters.sizeFraction(group.downloadedBytes, group.knownTotalBytes))
                                        }
                                    }
                                    Text(summaryLine, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (group.activeCount > 0) {
                                    GlassIconButton(
                                        source = layer,
                                        icon = AdmIcon.Pause,
                                        onClick = { scope.launch { coord.pauseGroup(group.groupKey) } },
                                        buttonSize = 40.dp,
                                        iconSize = 19.dp,
                                        contentDescription = if (ar) "إيقاف المجموعة" else "Pause Group",
                                    )
                                } else if (group.completedCount < group.uniqueEpisodeCount) {
                                    GlassIconButton(
                                        source = layer,
                                        icon = AdmIcon.ResumeDownload,
                                        onClick = { scope.launch { coord.resumeGroup(group.groupKey) } },
                                        buttonSize = 40.dp,
                                        iconSize = 19.dp,
                                        contentDescription = if (ar) "استئناف المجموعة" else "Resume Group",
                                        tint = palette.primaryContainer,
                                        contentColor = palette.onPrimaryContainer,
                                    )
                                }
                            }
                        }

                        LinearProgressIndicator(
                            progress = { group.progressFraction },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                            strokeCap = StrokeCap.Round,
                            drawStopIndicator = {},
                        )

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val countsText = buildString {
                                append(if (ar) "مكتمل ${Formatters.count(group.completedCount)}" else "Done ${Formatters.count(group.completedCount)}")
                                if (group.activeCount > 0) append(if (ar) " · نشط ${Formatters.count(group.activeCount)}" else " · Active ${Formatters.count(group.activeCount)}")
                                if (group.pausedCount > 0) append(if (ar) " · متوقف ${Formatters.count(group.pausedCount)}" else " · Paused ${Formatters.count(group.pausedCount)}")
                                if (group.failedCount > 0) append(if (ar) " · فشل ${Formatters.count(group.failedCount)}" else " · Failed ${Formatters.count(group.failedCount)}")
                            }
                            Text(countsText, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                            Text(
                                if (ar) "عرض المواسم والحلقات ›" else "View Seasons & Episodes ›",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.primary,
                            )
                        }
                    }
                }
            }
        }

        if (filtered.isEmpty() && !(hideDone && doneCount > 0)) {
            item {
                GlassCard(layer, Modifier.fillMaxWidth().padding(top = 6.dp).staggeredGlassEnter(0)) {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassIcon(AdmIcon.Downloads, size = 34.dp, tint = palette.primary)
                        if (tasks.isNotEmpty()) {
                            Text(if (ar) "لا توجد نتائج مطابقة" else "No matching downloads")
                            TextButton(onClick = { search = ""; onFilter(Filter.ALL) }) {
                                Text(if (ar) "عرض كل التنزيلات" else "Show all downloads")
                            }
                        } else {
                        Text(stringResource(R.string.empty), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.empty_sub), style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        if (sort == TaskSort.DATE) {
            val today = java.time.LocalDate.now()
            val zone = java.time.ZoneId.systemDefault()
            filtered.groupBy { task ->
                if (task.created <= 0L) 4 else {
                    val day = java.time.Instant.ofEpochMilli(task.created).atZone(zone).toLocalDate()
                    when (java.time.temporal.ChronoUnit.DAYS.between(day, today)) {
                        0L -> 0
                        1L -> 1
                        in 2L..6L -> 2
                        else -> 3
                    }
                }
            }.forEach { (bucket, entries) ->
                item(key = "day:$bucket") {
                    val names = if (ar) listOf("اليوم", "أمس", "باقي آخر ٧ أيام", "أقدم", "بدون تاريخ")
                        else listOf("Today", "Yesterday", "Earlier in the last 7 days", "Older", "Unknown date")
                    Text(names[bucket] + " · " + entries.size, color = palette.primary, style = MaterialTheme.typography.titleSmall)
                }
                taskRows(entries)
            }
        } else if(layout>=2 && selectedIds.isEmpty()){
            val groups=if(layout==3) filtered.groupBy{it.relativeSubPath.orEmpty()} else mapOf("" to filtered)
            groups.forEach{(folder,group)->
                if(layout==3) item(key="folder:$folder"){
                    Text(folder.ifBlank{if(ar)"التنزيلات" else "Downloads"}+"  ·  "+group.size,style=MaterialTheme.typography.titleMedium,color=palette.primary)
                }
                val cols=if(layout==2)2 else 1
                itemsIndexed(group.chunked(cols),key={_,row->"row:"+row.first().id}){_,row->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        row.forEach{task->
                            Surface(Modifier.weight(1f).combinedClickable(onClick={onDetails(task)},onLongClick={selectedIds=setOf(task.id)}),
                                shape=RoundedCornerShape(18.dp),color=palette.surfaceContainerHigh){
                                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                                    Text((if(task.id.toString() in pins)"★ " else "")+task.name,maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall)
                                    val pct=task.total?.takeIf{it>0}?.let{(task.bytes.toDouble()/it).coerceIn(0.0,1.0).toFloat()}
                                    if(pct!=null) LinearProgressIndicator(progress={pct},modifier=Modifier.fillMaxWidth())
                                    Text(taskStateLabel(task.state,false,ar)+" · "+(pct?.let{"${(100*it).toInt()}%"}?:Formatters.bytes(task.bytes)),style=MaterialTheme.typography.labelSmall,color=palette.primary)
                                    if (selectedIds.isEmpty() && task.previewCandidate()) WatchButton(task, ar)
                                    metrics[task.id]?.let{Text(Formatters.speed(it.bytesPerSecond),style=MaterialTheme.typography.labelSmall)}
                                }
                            }
                        }
                        if(row.size<cols)Spacer(Modifier.weight(1f))
                    }
                }
            }
        } else taskRows(if (splitRunning) visibleStandaloneTasks.filter { it.state.queueRank() >= 2 } else visibleStandaloneTasks)
    }

    // Series Detail Modal Sheet (Seasons -> Episodes)
    openSeriesGroupKey?.let { gKey ->
        val series = allTasksGrouped.seriesGroups.firstOrNull { it.groupKey == gKey }
        if (series != null) {
            SeriesDetailSheet(
                openSeriesPage = openSeriesPage,
                series = series,
                tasksById = tasksById,
                metrics = metrics,
                coord = coord,
                layer = layer,
                onDismiss = { openSeriesGroupKey = null },
                onPause = onPause,
                onResume = onResume,
                onOpenFile = onOpenFile,
                onRelink = onRelink,
                onDetails = onDetails,
                onRepairTask = { repairSingleTask(it) },
                onCancel = onCancel,
                onDeleteRecordOnly = onDeleteRecordOnly,
            )
        } else {
            openSeriesGroupKey = null
        }
    }

    if (showBatchDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text(if (ar) "حذف ${Formatters.count(selectedIds.size)} مهام محددة" else "Delete ${Formatters.count(selectedIds.size)} Selected Tasks") },
            text = {
                Text(
                    if (ar) "اختر إزالة السجلات من القائمة فقط (تبقى الملفات) أو حذف الملفات المنشورة أيضًا."
                    else "Choose removing entries only (keeps files) or deleting published storage files too.",
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        showBatchDeleteConfirm = false
                        val snap = selectedIds
                        selectedIds = emptySet()
                        scope.launch {
                            val r = coord.batchDelete(snap, deleteFiles = false)
                            batchNotice = if (ar) "أُزيل ${r.executed} سجل من القائمة (بقيت الملفات)" else "Removed ${r.executed} entries (files kept)"
                        }
                    }) { Text(if (ar) "إزالة من القائمة فقط" else "Entries Only") }
                    TextButton(onClick = {
                        showBatchDeleteConfirm = false
                        val snap = selectedIds
                        selectedIds = emptySet()
                        scope.launch {
                            val r = coord.batchDelete(snap, deleteFiles = true)
                            batchNotice = if (ar) "تم حذف ${r.executed} (فشل ${r.failed})" else "Deleted ${r.executed} (failed ${r.failed})"
                        }
                    }) { Text(if (ar) "حذف الملفات أيضًا" else "Delete Files Too", color = palette.error) }
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TaskCard(
    coord: DownloadCoordinator,
    layer: Backdrop?,
    task: Task,
    live: LiveMetrics?,
    compact: Boolean, mask:Int,
    isSelected: Boolean,
    inSelectionMode: Boolean,
    onToggleSelect: () -> Unit,
    onLongPress: () -> Unit,
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onOpenFile: (Task) -> Unit,
    onCancel: (Long) -> Unit,
    onDeleteRecordOnly: (Long) -> Unit,
    onRelink: (Task) -> Unit,
    onDetails: (Task) -> Unit,
    onRepair: () -> Unit,
    onCopyUrl: () -> Unit,
    onShareUrl: () -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    val ar = java.util.Locale.getDefault().language == "ar"
    var tune by remember(task.id){mutableStateOf(false)}
    if(tune) TransferDialog(task,coord,ar){tune=false}
    var rename by remember(task.id) { mutableStateOf(false) }
    if (rename) LiveRename(task,coord) { rename = false }
    var menuOpen by remember { mutableStateOf(false) }
    var expandName by remember(task.id) { mutableStateOf(false) }

    val isExpired = task.state == State.FAILED && isExpiredProblem(task.problem)
    val (badgeIcon, badgeBg, badgeFg) = when (task.state) {
        State.COMPLETED -> Triple(AdmIcon.Check, palette.primaryContainer, palette.onPrimaryContainer)
        State.FAILED -> Triple(if (isExpired) AdmIcon.RefreshLink else AdmIcon.Alert, palette.errorContainer, palette.onErrorContainer)
        State.PAUSED -> Triple(AdmIcon.ResumeDownload, palette.surfaceVariant, palette.onSurfaceVariant)
        State.WAITING_NETWORK, State.QUEUED -> Triple(AdmIcon.Downloads, palette.surfaceVariant, palette.onSurfaceVariant)
        else -> Triple(AdmIcon.Downloads, palette.secondaryContainer, palette.onSecondaryContainer)
    }

    val statusText = taskStateLabel(task.state, isExpired, ar)
    val frac = when {
        task.state == State.COMPLETED -> 1f
        live?.percent != null -> (live.percent / 100f).coerceIn(0f, 1f)
        task.total != null && task.total!! > 0L -> (task.bytes.toDouble() / task.total!!.toDouble()).toFloat().coerceIn(0f, 1f)
        else -> null
    }

    GlassCard(
        source = layer,
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isSelected) Modifier.border(2.dp, palette.primary, RoundedCornerShape(24.dp))
                else Modifier
            )
            .combinedClickable(
                onClick = { if (inSelectionMode) onToggleSelect() else onDetails(task) },
                onLongClick = onLongPress,
            ),
        padding = if (compact) 10.dp else 14.dp,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (inSelectionMode) {
                Checkbox(checked = isSelected, onCheckedChange = { onToggleSelect() })
            } else if (task.state == State.QUEUED) {
                var priority by remember(task.id, menuOpen, tune) { mutableIntStateOf(coord.priority(task.id)) }
                var drag by remember(task.id) { mutableFloatStateOf(0f) }
                val threshold = with(LocalDensity.current) { 24.dp.toPx() }
                val level = (priority + when {
                    drag < -threshold -> 1
                    drag > threshold -> -1
                    else -> 0
                }).coerceIn(-1, 1)
                val labels = if (ar) listOf("منخفضة", "عادية", "عالية") else listOf("Low", "Normal", "High")
                Column(Modifier.size(52.dp).clip(CircleShape).background(palette.primaryContainer)
                    .clickable { tune = true }
                    .pointerInput(task.id, priority) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                if (kotlin.math.abs(drag) >= threshold) {
                                    coord.bumpTaskPriority(task.id, if (drag < 0) 1 else -1)
                                    priority = coord.priority(task.id)
                                }
                                drag = 0f
                            }, onDragCancel = { drag = 0f }
                        ) { change, amount -> change.consume(); drag += amount }
                    }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text("↕", color = palette.onPrimaryContainer, style = MaterialTheme.typography.labelMedium)
                    Text(labels[level + 1], color = palette.onPrimaryContainer, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            } else if (com.abdallahaler.admglass.LocalThumbnails.current && !task.thumbnail.isNullOrBlank()) {
                AsyncImage(
                    model = task.thumbnail,
                    contentDescription = task.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(width = if (compact) 52.dp else 64.dp, height = if (compact) 38.dp else 46.dp).clip(RoundedCornerShape(12.dp)),
                )
            } else {
                // Consistent circular Liquid Glass status badge (zero mismatched square containers!)
                Box(
                    Modifier.size(if (compact) 38.dp else 42.dp).aspectRatio(1f).clip(CircleShape).background(badgeBg),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!compact && frac != null && task.state == State.DOWNLOADING) {
                        CircularProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxSize(),
                            strokeWidth = 2.dp, color = palette.primary, trackColor = palette.primary.copy(alpha = .1f))
                    }
                    GlassIcon(badgeIcon, size = 20.dp, tint = badgeFg)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    Formatters.filenameLtr(task.name),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (expandName) 4 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { expandName = !expandName },
                )
                val host = remember(task.url) { task.url.toHttpUrlOrNull()?.host }
                val badgeLine = listOfNotNull(task.platform ?: host, task.formatLabel).joinToString(" • ")
                if (mask and 2==0 && !compact && badgeLine.isNotEmpty()) {
                    Text(badgeLine, style = MaterialTheme.typography.labelSmall, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = buildString {
                            append(statusText)
                            if (mask and 4==0 && (task.bytes > 0L || (task.total != null && task.total!! > 0L))) {
                                append(" · ")
                                append(
                                    Formatters.sizeFraction(
                                        done = task.bytes,
                                        total = task.total,
                                        unknownLabel = if (ar) "غير معروف" else "Unknown",
                                    )
                                )
                            }
                            val stats = buildList {
                                if (mask and 8 == 0 && live != null && live.bytesPerSecond > 0)
                                    add(Formatters.speed(live.bytesPerSecond))
                                if (mask and 16 == 0) live?.etaSeconds?.let {
                                    add((if (ar) "متبقي " else "ETA ") + Formatters.eta(it))
                                }
                                if (frac != null && (task.state == State.DOWNLOADING ||
                                        (task.state == State.PAUSED && task.bytes > 0L))) add(Formatters.percent(frac))
                            }
                            if (stats.isNotEmpty()) append("\n").append(stats.joinToString(" · "))
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.onSurfaceVariant,
                        maxLines = if (task.state == State.DOWNLOADING) 4 else if (compact) 2 else 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!compact && task.state == State.DOWNLOADING && live != null && live.bytesPerSecond > 0) {
                        MiniSpeedSparkline(live.bytesPerSecond)
                    }
                }
            }
            if (!inSelectionMode) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val primary:@Composable ()->Unit = {
                    DownloadPrimaryActionButton(
                        task = task,
                        layer = layer,
                        ar = ar,
                        buttonSize = 42.dp,
                        iconSize = 20.dp,
                        onPause = { onPause(task.id) },
                        onResume = { onResume(task.id) },
                        onOpenFile = { onOpenFile(task) },
                        onRelink = { onRelink(task) },
                    )
                    }
                    if(mask and 32==0) primary()
                    Box {
                        GlassIconButton(
                            source = layer,
                            icon = AdmIcon.More,
                            onClick = { menuOpen = true },
                            buttonSize = 40.dp,
                            iconSize = 20.dp,
                            contentDescription = if (ar) "خيارات إضافية" else "More Options",
                            tint = palette.surfaceVariant.copy(alpha = 0.55f),
                        )
                        DropdownMenu(menuOpen, { menuOpen = false }) {
                            if(task.state!=State.COMPLETED) {
                                DropdownMenuItem(text={Text(if(ar)"السرعة والأولوية" else "Speed and priority")},onClick={menuOpen=false;tune=true})
                                DropdownMenuItem(text={Text(if(ar)"رفع الأولوية" else "Raise priority")},onClick={menuOpen=false;coord.bumpTaskPriority(task.id, +1)})
                                DropdownMenuItem(text={Text(if(ar)"خفض الأولوية" else "Lower priority")},onClick={menuOpen=false;coord.bumpTaskPriority(task.id, -1)})
                            }
                            if (task.liveRenameAllowed()) DropdownMenuItem(text = { Text(if (ar) "إعادة تسمية" else "Rename") },
                                onClick = { menuOpen = false; rename = true })
                            DropdownMenuItem(text = { Text(stringResource(R.string.details)) }, onClick = { menuOpen = false; onDetails(task) })
                            DropdownMenuItem(text = { Text(if (ar) "إصلاح معلومات الملف" else "Repair Metadata") }, onClick = { menuOpen = false; onRepair() })
                            DropdownMenuItem(text = { Text(if (ar) "نسخ الرابط الكامل" else "Copy Full URL") }, onClick = { menuOpen = false; onCopyUrl() })
                            DropdownMenuItem(text = { Text(if (ar) "مشاركة الرابط" else "Share URL") }, onClick = { menuOpen = false; onShareUrl() })
                            if (task.state == State.PAUSED || task.state == State.FAILED) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.replace_link)) }, onClick = { menuOpen = false; onRelink(task) })
                            }
                            if (task.state in setOf(State.DOWNLOADING, State.QUEUED, State.WAITING_NETWORK)) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.cancel)) }, onClick = { menuOpen = false; onCancel(task.id) })
                            }
                            DropdownMenuItem(
                                text = { Text(if (ar) "إزالة من القائمة فقط" else "Remove Entry Only", color = palette.error) },
                                onClick = { menuOpen = false; onDeleteRecordOnly(task.id) },
                            )
                        }
                    }
                    if(mask and 32!=0) primary()
                }
            }
        }

        if (!inSelectionMode && task.previewCandidate()) {
            WatchButton(task, ar)
        }

        // Honest progress bar: NEVER shows full/indeterminate bar when paused with unknown size or 0 bytes!
        val showProgressBar = task.state == State.DOWNLOADING ||
            task.state == State.VERIFYING ||
            (task.state == State.PAUSED && task.bytes > 0L && frac != null)
        if (showProgressBar) {
            Spacer(Modifier.height(10.dp))
            if (frac != null) {
                val fill = transferFill(task.id, frac, task.state == State.DOWNLOADING)
                LiquidWaveProgressBar(
                    progress = fill.value,
                    active = task.state == State.DOWNLOADING,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape))
            }
        }

        if (task.state == State.FAILED && !task.problem.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            val diag = remember(task.problem) { FailureDiagnosticsEngine.diagnose(task.problem) }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.errorContainer.copy(alpha = 0.52f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (ar) diag.titleAr else diag.titleEn,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (ar) diag.reasonAr else diag.reasonEn,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onErrorContainer,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    when (diag.action) {
                        SuggestedFixAction.REFRESH_LINK -> TextButton(onClick = { onRelink(task) }) {
                            Text(if (ar) diag.actionLabelAr else diag.actionLabelEn, maxLines = 1, fontWeight = FontWeight.Bold)
                        }
                        SuggestedFixAction.RETRY_NOW, SuggestedFixAction.REDUCE_CONNECTIONS -> TextButton(onClick = { onResume(task.id) }) {
                            Text(if (ar) diag.actionLabelAr else diag.actionLabelEn, maxLines = 1, fontWeight = FontWeight.Bold)
                        }
                        else -> TextButton(onClick = { onDetails(task) }) {
                            Text(if (ar) diag.actionLabelAr else diag.actionLabelEn, maxLines = 1, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilesTab(
    layer: Backdrop?,
    completed: List<Task>,
    bottomOverlayClearanceDp: androidx.compose.ui.unit.Dp,
    onOpen: (Task) -> Unit,
) {
    val ar = java.util.Locale.getDefault().language == "ar"
    var selectedFolder by rememberSaveable { mutableStateOf("ALL") }
    fun isUniversity(t: Task): Boolean {
        val u = t.url.lowercase()
        val n = t.name.lowercase()
        return "up.edu.ps" in u || "drive.google.com" in u || n.endsWith(".pdf") || n.endsWith(".docx") || n.endsWith(".pptx") || n.endsWith(".xlsx") || n.endsWith(".doc") || n.endsWith(".ppt")
    }
    fun isVideo(t: Task): Boolean {
        val n = t.name.lowercase()
        return n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".webm") || n.endsWith(".mov") || n.endsWith(".avi") || n.endsWith(".ts")
    }
    fun isAudio(t: Task): Boolean {
        val n = t.name.lowercase()
        return n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".aac") || n.endsWith(".opus") || n.endsWith(".flac") || n.endsWith(".wav") || n.endsWith(".ogg")
    }
    val uniFiles = remember(completed) { completed.filter(::isUniversity) }
    val vidFiles = remember(completed) { completed.filter(::isVideo) }
    val audFiles = remember(completed) { completed.filter(::isAudio) }
    val shown = when (selectedFolder) {
        "UNI" -> uniFiles
        "VID" -> vidFiles
        "AUD" -> audFiles
        else -> completed
    }
    val palette = MaterialTheme.colorScheme

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomOverlayClearanceDp + 36.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(stringResource(R.string.tab_files), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        // Liquid Glass Folder Container Grid (inspired by iOS 26 Glass Folder Tiles)
        item {
            val folders = listOf(
                Triple("ALL", if (ar) "الكل" else "All Files", completed.size),
                Triple("UNI", if (ar) "ملفات الجامعة" else "University", uniFiles.size),
                Triple("VID", if (ar) "فيديوهات" else "Videos", vidFiles.size),
                Triple("AUD", if (ar) "صوتيات" else "Audio", audFiles.size),
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                folders.chunked(2).forEach { rowFolders ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        rowFolders.forEach { (id, title, count) ->
                            val isSelected = selectedFolder == id
                            val icon = when (id) {
                                "UNI" -> AdmIcon.Browser
                                "VID" -> AdmIcon.Play
                                "AUD" -> AdmIcon.Downloads
                                else -> AdmIcon.Folder
                            }
                            GlassCard(
                                source = layer,
                                modifier = Modifier
                                    .weight(1f)
                                    .elasticPress(hapticOnPress = true, clipShape = RoundedCornerShape(22.dp))
                                    .springPopSelection(isSelected)
                                    .then(
                                        if (isSelected) Modifier.border(1.5.dp, palette.primary, RoundedCornerShape(22.dp))
                                        else Modifier
                                    )
                                    .clickable { selectedFolder = id },
                                shape = RoundedCornerShape(22.dp),
                                padding = 12.dp,
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier.size(36.dp).clip(CircleShape)
                                            .background(if (isSelected) palette.primary.copy(alpha = 0.28f) else palette.primaryContainer.copy(alpha = 0.45f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        GlassIcon(icon, size = 19.dp, tint = if (isSelected) palette.primary else palette.onPrimaryContainer)
                                    }
                                    Text(
                                        Formatters.count(count),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) palette.primary else palette.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    title,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (isSelected) palette.primary else palette.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (shown.isEmpty()) {
            item {
                GlassCard(layer, Modifier.fillMaxWidth().staggeredGlassEnter(0)) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassIcon(AdmIcon.Files, size = 34.dp, tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.empty_files), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        itemsIndexed(shown, key = { _, it -> it.id }) { idx, task ->
            GlassCard(layer, Modifier.fillMaxWidth().staggeredGlassEnter(idx), padding = 14.dp, selectiveBackdrop = true) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (com.abdallahaler.admglass.LocalThumbnails.current && !task.thumbnail.isNullOrBlank()) {
                        AsyncImage(
                            model = task.thumbnail,
                            contentDescription = task.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(width = 56.dp, height = 42.dp).clip(RoundedCornerShape(10.dp)),
                        )
                    } else {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                            GlassIcon(AdmIcon.Check, size = 18.dp, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(Formatters.filenameLtr(task.name), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(task.platform, task.formatLabel, Formatters.bytes(task.bytes)).joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val playable = com.abdallahaler.admglass.player.MediaPlayerActivity.isPlayableMedia(task.name)
                    GlassIconButton(
                        source = layer,
                        icon = if (playable) AdmIcon.Play else AdmIcon.Open,
                        onClick = { onOpen(task) },
                        buttonSize = 42.dp,
                        iconSize = 20.dp,
                        contentDescription = if (playable) (if (ar) "تشغيل" else "Play") else stringResource(R.string.open_file),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReplaceLinkDialog(
    initial: String,
    capture: () -> Unit,
    task: Task,
    coord: DownloadCoordinator,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit,
) {
    val ar = java.util.Locale.getDefault().language == "ar"
    val scope = rememberCoroutineScope()
    val palette = MaterialTheme.colorScheme
    var link by remember(task.id,initial) { mutableStateOf(initial) }
    var checking by remember { mutableStateOf(false) }
    var verdict by remember { mutableStateOf<com.abdallahaler.admglass.engine.batch.RecoveryCheckResult?>(null) }

    AlertDialog(
        onDismissRequest = { if (!checking) onDismiss() },
        containerColor = palette.surfaceContainerHigh,
        title = { Text(stringResource(R.string.replace_link)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (ar) "تُحفظ الأجزاء المنزّلة (${Formatters.bytes(task.bytes)}) ويُتحقق من تطابق الرابط الجديد قبل الاستئناف."
                    else "Downloaded progress (${Formatters.bytes(task.bytes)}) is preserved; the new URL is verified before resuming.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.onSurfaceVariant,
                )
                Text(
                    com.abdallahaler.admglass.engine.batch.SecureLinkPolicy.maskSensitiveUrl(task.url),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val source = task.groupKey?.let { LocalContext.current.sources().getString(it,null) }
                var hint by remember { mutableStateOf("") }
                if(source!=null && task.episodeNumber!=null && task.formatSelector==null) {
                    TextButton(enabled=!checking,onClick={
                        checking=true
                        scope.launch {
                            try {
                                val season=task.seasonNumber?:1
                                val found=SeriesSource.replacement(SeriesSource.inspect(source,season,null),season,task.episodeNumber,task.url)
                                if(found!=null){
                                    link=found.url
                                    verdict=null
                                    hint=if(ar)"اقتراح فقط · تحقّق من التطابق" else "Suggestion only · verify match"
                                } else hint=if(ar)"لم أجد بديلاً فريدًا" else "No unique replacement"
                            } catch(e:kotlinx.coroutines.CancellationException){throw e}
                              catch(_:Exception){hint=if(ar)"تعذّر فحص المصدر" else "Source unavailable"}
                            finally {checking=false}
                        }
                    }){Text(if(ar)"اقتراح من رابط المسلسل" else "Suggest from series source")}
                    if(hint.isNotEmpty()) Text(hint)
                }
                if (task.formatSelector == null) TextButton(enabled = !checking,onClick = capture) {
                    Text(if (ar) "التقاط رابط بديل من المتصفح" else "Capture replacement in browser")
                }
                OutlinedTextField(
                    value = link,
                    onValueChange = { link = it.trim(); verdict = null }, enabled = !checking,
                    label = { Text(stringResource(R.string.replace_link_hint)) },
                    placeholder = { Text("https://...") },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (checking) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                verdict?.let { v ->
                    val errColor = if (v.verdict == com.abdallahaler.admglass.engine.batch.RecoveryVerdict.VERIFIED_SAFE_TO_RESUME) palette.primary else palette.error
                    Text(if (ar) v.reasonAr else v.reasonEn, style = MaterialTheme.typography.bodySmall, color = errColor)
                }
            }
        },
        confirmButton = {
            val needsConfirmRestart = verdict?.verdict in setOf(
                com.abdallahaler.admglass.engine.batch.RecoveryVerdict.MISMATCH_REQUIRES_CONFIRMATION,
                com.abdallahaler.admglass.engine.batch.RecoveryVerdict.UNVERIFIABLE_NEEDS_CONFIRMATION,
            )
            TextButton(
                enabled = !checking && link.startsWith("http", ignoreCase = true),
                onClick = {
                    scope.launch {
                        checking = true
                        val res = coord.verifyAndReplaceExpiredLink(
                            id = task.id,
                            rawUrl = link,
                            forceRestartIfIncompatible = needsConfirmRestart,
                        )
                        checking = false
                        verdict = res
                        if (res.verdict == com.abdallahaler.admglass.engine.batch.RecoveryVerdict.VERIFIED_SAFE_TO_RESUME ||
                            (needsConfirmRestart && res.verdict != com.abdallahaler.admglass.engine.batch.RecoveryVerdict.LINK_INVALID_OR_UNAVAILABLE)
                        ) {
                            onSuccess()
                        }
                    }
                },
            ) {
                Text(
                    if (needsConfirmRestart) (if (ar) "تأكيد إعادة التنزيل من الصفر" else "Confirm Restart from 0")
                    else (if (ar) "فحص واستبدال آمن" else "Verify & Replace")
                )
            }
        },
        dismissButton = { TextButton(enabled = !checking, onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}


