package com.abdallahaler.admglass.browser

import com.abdallahaler.admglass.downloads.Formatters
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.abdallahaler.admglass.R
import com.abdallahaler.admglass.db.Bookmark
import com.abdallahaler.admglass.design.*
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.launch
import java.util.Locale

/** Pure-JVM helper for horizontal omnibox swipe tab switching (ADM-029-C30). */
internal fun adjacentTabId(tabs: List<BrowserTabState>, activeId: Int, step: Int): Int? {
    if (tabs.size <= 1 || step == 0) return null
    val idx = tabs.indexOfFirst { it.id == activeId }
    if (idx < 0) return null
    val next = idx + step
    return if (next in tabs.indices) tabs[next].id else null
}

/**
 * Full Re-Architected Browser Destination (`BrowserRoute` — C14):
 * - Composed ONLY when the Browser tab is active! Leaving Browser disposes ALL Browser chrome
 *   (Omnibox, FAB, sheets, semantics, hit targets) while `BrowserSessionManager` keeps up to 3
 *   live `WebView` instances warm with zero reloads.
 * - Single compact 56dp Chrome/1DM-style Omnibox (read-mode domain -> edit-mode full LTR URL),
 *   tab counter badge, organized More menu, Start Page, Tabs Overview, Find-in-Page, Diagnostics,
 *   HTML5 fullscreen video, full BackHandler priority chain, circular Media Explorer FAB, and
 *   structured `BrowserDownloadRequest` handoff.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserRoute(
    sessionManager: BrowserSessionManager,
    layer: Backdrop?,
    bookmarks: List<Bookmark>,
    bottomOverlayClearanceDp: Dp,
    safeRendering: Boolean,
    onSaveBookmark: (String, String) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    replacement: String? = null,
    onReplacement: (String?) -> Unit = {},
    onDownloadSingle: (BrowserDownloadRequest) -> Unit,
    onDownloadBatch: (List<BrowserDownloadRequest>, autoStart: Boolean) -> Unit,
    onDeepAnalyzeUrl: (String) -> Unit,
    onSendToBatchImport: (String) -> Unit = {},
    onNavigateBackToDownloads: () -> Unit,
) {
    val context = LocalContext.current
    val homePrefs = remember { context.getSharedPreferences("browser-controls", 0) }
    var showResume by remember { mutableStateOf(homePrefs.getBoolean("resume36", homePrefs.getBoolean("homeRecent34", true))) }
    var showMediaPill by remember { mutableStateOf(homePrefs.getBoolean("mediaPill36", true)) }
    var showRecent by remember { mutableStateOf(homePrefs.getBoolean("homeRecent34", true)) }
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val palette = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val ar = Locale.getDefault().language == "ar"

    val uiState by sessionManager.state.collectAsState()
    val activeTab = uiState.activeTab
    val pageName = remember(activeTab.committedUrl,activeTab.title,activeTab.episode,activeTab.isStartPage) { activeTab.pageName() }
    val detected = remember(uiState.detectedForActiveTab,pageName,activeTab.committedUrl) {
        uiState.detectedForActiveTab.groupManifests().map { it.namedFor(activeTab,pageName) }
    }
    activeTab.pendingFile?.let { file ->
        var folder by remember(file.id){mutableStateOf("")}
        AlertDialog(onDismissRequest = { sessionManager.takeFile(file) },
            title = { Text(if (ar) "تم التقاط ملف" else "File detected") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(file.namedFor(activeTab,pageName).suggestedDownloadFilename(), fontWeight = FontWeight.Bold)
                    com.abdallahaler.admglass.downloads.FolderButton(folder,ar){folder=it}
                    Text(file.server(),color = palette.primary)
                    file.sizeBytes?.let { Text(Formatters.bytes(it)) }
                    if (replacement != null && file.streamType == StreamType.DIRECT_FILE)
                        Button(onClick = { sessionManager.takeFile(file)?.let { onReplacement(it.mediaUrl) } }) {
                            Text(if (ar) "فحص كبديل للمهمة" else "Check replacement")
                        }
                    if (file.source == "Link") TextButton(onClick = { sessionManager.takeFile(file,true) }) {
                        Text(if (ar) "فتح في المتصفح" else "Open in browser")
                    }
                }
            },
            confirmButton = { Button(onClick = { sessionManager.takeFile(file)?.let { onDownloadSingle(it.copy(folder=folder)) } }) {
                Text(if (ar) "تنزيل" else "Download")
            } },
            dismissButton = { TextButton(onClick = { sessionManager.takeFile(file) }) { Text(if (ar) "إلغاء" else "Cancel") } })
    }
    val visibleMediaCount = remember(detected) { detected.count { !it.isDecorativeIcon } }
    // Badge shows actual detected Videos/Streams count — NEVER images/thumbnails (Prompt #2 §9)
    val videoCount = remember(detected) { detected.count { it.isVideoLike } }
    val isBookmarked = remember(bookmarks, activeTab.committedUrl) {
        !activeTab.isStartPage && bookmarks.any { it.url == activeTab.committedUrl }
    }

    var omniboxEditing by remember { mutableStateOf(false) }
    var omniboxText by remember(activeTab.id, activeTab.committedUrl, activeTab.isStartPage) {
        mutableStateOf(if (activeTab.isStartPage) "" else activeTab.committedUrl)
    }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showTabsSheet by remember { mutableStateOf(false) }
    var showMediaExplorer by remember(activeTab.id,activeTab.committedUrl) { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showShield by remember { mutableStateOf(false) }
    var showWatch by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }
    var findInPageOpen by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var scanningNow by remember { mutableStateOf(false) }
    var noticeText by remember { mutableStateOf<String?>(null) }
    var showSourceDialog by remember { mutableStateOf(false) }
    var pageSourceText by remember { mutableStateOf("") }
    var confirmCopyNormalTabs by remember { mutableStateOf(false) }

    // Back button priority chain (Section 3 & BR-05):
    // 1) Explorer/Sheets -> 2) FindInPage -> 3) Fullscreen Video -> 4) WebView Back -> 5) Fullscreen Reading -> 6) Downloads
    BackHandler {
        when {
            showSourceDialog -> showSourceDialog = false
            confirmCopyNormalTabs -> confirmCopyNormalTabs = false
            showMediaExplorer -> showMediaExplorer = false
            showTabsSheet -> showTabsSheet = false
            showBookmarksSheet -> showBookmarksSheet = false
            showHistorySheet -> showHistorySheet = false
            showDiagnosticsDialog -> showDiagnosticsDialog = false
            findInPageOpen -> {
                findInPageOpen = false
                findQuery = ""
                sessionManager.clearFindInPage()
            }
            uiState.hasFullscreenVideo -> sessionManager.exitFullscreenVideo()
            activeTab.pendingLink != null -> sessionManager.answerLink(false)
            sessionManager.goBack() -> Unit
            uiState.fullScreenReadingMode -> sessionManager.setFullScreenReadingMode(false)
            else -> onNavigateBackToDownloads()
        }
    }

    fun openInCustomTab(targetUrl: String) {
        runCatching {
            androidx.browser.customtabs.CustomTabsIntent.Builder()
                .setShowTitle(true)
                .setShareState(androidx.browser.customtabs.CustomTabsIntent.SHARE_STATE_ON)
                .build()
                .launchUrl(context, Uri.parse(targetUrl))
        }.onFailure {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
        }
    }

    fun copyUrl(url: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("ADM Browser URL", url))
        noticeText = if (ar) "تم نسخ الرابط الكامل" else "Copied full URL"
    }

    fun shareText(text: String) {
        runCatching {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }, null))
        }
    }

    var shieldPicker by remember{mutableStateOf(false)}
    if(shieldPicker) AlertDialog(onDismissRequest={shieldPicker=false},title={Text(if(ar)"حماية التبويب" else "Tab protection")},
        text={Column{
            val levels=if(ar) listOf("خفيف · حجب النطاقات","متوازن · النطاقات والمسارات وإخفاء الإعلانات","مشدّد · تأكيد مغادرة الموقع أيضاً") else listOf("Light · domains","Balanced · domains, paths and cosmetic filters","Strict · also confirm cross-site navigation")
            levels.forEachIndexed{i,label-> TextButton(onClick={sessionManager.protection(i);shieldPicker=false}){
                Text((if(i==when{activeTab.strictNavigation->2;activeTab.lightShield->0;else->1})"✓ " else "")+label)
            }}
        }},confirmButton={TextButton(onClick={shieldPicker=false}){Text(if(ar)"إغلاق" else "Close")}})
    if (showSourceDialog) {
        AlertDialog(
            onDismissRequest = { showSourceDialog = false },
            title = { Text(if (ar) "مصدر الصفحة (قراءة فقط)" else "Page Source (Read-only)") },
            text = {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
                ) {
                    Box(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                        Text(
                            pageSourceText.ifBlank { if (ar) "لا يوجد محتوى متاح." else "No source captured." },
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSourceDialog = false }) { Text(if (ar) "إغلاق" else "Close") }
            },
        )
    }
    if (confirmCopyNormalTabs) {
        val urls = remember(uiState.tabs) { sessionManager.copyableNormalTabUrls() }
        AlertDialog(
            onDismissRequest = { confirmCopyNormalTabs = false },
            title = { Text(if (ar) "نسخ روابط التبويبات العادية" else "Copy Normal Tab URLs") },
            text = {
                Text(
                    if (ar) "سيتم نسخ ${urls.size} رابطًا من التبويبات العادية فقط. يتم استبعاد التبويبات الخاصة وتنقيح الرموز الحساسة (Tokens)."
                    else "Copies ${urls.size} normal tab URLs only. Private tabs are excluded and sensitive tokens are redacted.",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            dismissButton = {
                TextButton(onClick = { confirmCopyNormalTabs = false }) { Text(if (ar) "إلغاء" else "Cancel") }
            },
            confirmButton = {
                TextButton(enabled = urls.isNotEmpty(), onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("ADM Normal Tabs", urls.joinToString("\n")))
                    noticeText = if (ar) "تم نسخ ${urls.size} رابطًا منقّحًا" else "Copied ${urls.size} redacted URLs"
                    confirmCopyNormalTabs = false
                }) { Text(if (ar) "نسخ" else "Copy") }
            },
        )
    }
    activeTab.heldLink?.let { link ->
        AlertDialog(onDismissRequest = { sessionManager.releaseLink() },
            title = { Text(Uri.parse(link).host.orEmpty()) },
            text = { Column {
                TextButton(onClick={sessionManager.releaseLink();sessionManager.newTab(link,activeTab.isPrivate,activeTab.id,background=true);noticeText=if(ar)"أضيف للخلفية" else "Added in background"}){
                    Text(if(ar)"فتح في الخلفية" else "Open in background")
                }
                if (directFileLink(link)) TextButton(onClick = { sessionManager.releaseLink(true) }) {
                    Text(if (ar) "التقاط الملف" else "Capture file")
                }
                if (replacement != null) TextButton(onClick = { sessionManager.releaseLink(); onReplacement(link) }) {
                    Text(if (ar) "فحص كرابط بديل" else "Check replacement link")
                }
                TextButton(onClick = { sessionManager.releaseLink(); onDeepAnalyzeUrl(link) }) {
                    Text(if (ar) "تحليل الرابط" else "Analyze link")
                }
                TextButton(onClick = { sessionManager.releaseLink(); sessionManager.newTab(link,activeTab.isPrivate,activeTab.id) }) {
                    Text(if (ar) "فتح بتبويب جديد" else "Open in new tab")
                }
                TextButton(onClick = { sessionManager.releaseLink(); copyUrl(link) }) {
                    Text(if (ar) "نسخ الرابط" else "Copy link")
                }
            } },confirmButton = { TextButton(onClick = { sessionManager.releaseLink() }) { Text(if (ar) "إغلاق" else "Close") } })
    }

    // HTML5 Fullscreen Video Host takes 100% of screen when active
    if (uiState.hasFullscreenVideo) {
        val fsView = sessionManager.getFullscreenVideoView()
        if (fsView != null) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            (fsView.parent as? ViewGroup)?.removeView(fsView)
                            addView(fsView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                        }
                    },
                )
                FilledTonalButton(
                    onClick = { sessionManager.exitFullscreenVideo() },
                    modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
                ) { Text(if (ar) "خروج" else "Exit") }
            }
            return
        }
    }

    val effectiveChromeBackdrop = if (safeRendering) null else layer
    // Single source of bottom viewport clearance (ZERO double navigationBarsPadding!)
    val slim=uiState.chromeHidden && !activeTab.isStartPage && !activeTab.rendererCrashed && replacement==null
    val effectiveBottomPadding = if (uiState.fullScreenReadingMode) 0.dp else bottomOverlayClearanceDp

    Box(Modifier.fillMaxSize().padding(bottom = effectiveBottomPadding)) {
        Column(Modifier.fillMaxSize()) {
            // 1. Clean Single-Row Omnibox Toolbar (Fenix-inspired: swipe to switch tabs, crisp vector icons)
            if (!uiState.fullScreenReadingMode && !slim) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .pointerInput(uiState.tabs, activeTab.id, omniboxEditing) {
                            if (omniboxEditing || uiState.tabs.size <= 1) return@pointerInput
                            var totalDrag = 0f
                            val thresholdPx = 48.dp.toPx()
                            detectHorizontalDragGestures(
                                onDragStart = { totalDrag = 0f },
                                onHorizontalDrag = { _, dragAmount -> totalDrag += dragAmount },
                                onDragEnd = {
                                    val step = when {
                                        totalDrag <= -thresholdPx -> 1
                                        totalDrag >= thresholdPx -> -1
                                        else -> 0
                                    }
                                    adjacentTabId(uiState.tabs, activeTab.id, step)?.let { targetId ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        sessionManager.switchTab(targetId)
                                    }
                                },
                            )
                        },
                    shape = CircleShape,
                    color = palette.surfaceContainerHigh.copy(alpha = 0.94f),
                    tonalElevation = 2.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // Crisp vector HTTPS / HTTP / Start security badge (never ASCII!)
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        activeTab.isStartPage -> palette.primaryContainer.copy(alpha = 0.6f)
                                        activeTab.isHttps -> Color(0xFF10B981).copy(alpha = 0.22f)
                                        else -> Color(0xFFF59E0B).copy(alpha = 0.26f)
                                    }
                                )
                                .clickable { showDiagnosticsDialog = true }
                                .semantics { contentDescription = if (activeTab.isHttps) "HTTPS Secure" else "HTTP" },
                            contentAlignment = Alignment.Center,
                        ) {
                            GlassIcon(
                                icon = when {
                                    activeTab.isStartPage -> AdmIcon.Home
                                    activeTab.isHttps -> AdmIcon.Shield
                                    else -> AdmIcon.Alert
                                },
                                size = 16.dp,
                                tint = when {
                                    activeTab.isStartPage -> palette.primary
                                    activeTab.isHttps -> Color(0xFF10B981)
                                    else -> Color(0xFFF59E0B)
                                },
                            )
                        }

                        // Flexible LTR Omnibox: domain in read mode, full selectable URL in edit mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .padding(horizontal = 2.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                BasicTextField(
                                    value = if (omniboxEditing) omniboxText else activeTab.displayHost,
                                    onValueChange = {
                                        omniboxEditing = true
                                        omniboxText = it
                                    },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = palette.onSurface,
                                        fontSize = 14.sp,
                                        fontWeight = if (omniboxEditing) FontWeight.Normal else FontWeight.Medium,
                                    ),
                                    cursorBrush = SolidColor(palette.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                    keyboardActions = KeyboardActions(
                                        onGo = {
                                            val q = omniboxText.trim()
                                            omniboxEditing = false
                                            focusManager.clearFocus()
                                            if (q.isNotEmpty()) sessionManager.navigateActive(q)
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { fs ->
                                            if (fs.isFocused && !omniboxEditing) {
                                                omniboxEditing = true
                                                omniboxText = if (activeTab.isStartPage) "" else activeTab.committedUrl
                                            } else if (!fs.isFocused) {
                                                omniboxEditing = false
                                            }
                                        },
                                    decorationBox = { inner ->
                                        if ((omniboxEditing && omniboxText.isEmpty()) || (!omniboxEditing && activeTab.isStartPage)) {
                                            Text(
                                                if (ar) "ابحث أو أدخل رابطًا..." else "Search or enter URL...",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = palette.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        inner()
                                    },
                                )
                            }
                        }

                        // Trailing omnibox action: Clear/Paste while editing, Stop/Reload otherwise
                        if (omniboxEditing) {
                            if (omniboxText.isNotEmpty()) {
                                IconButton(onClick = { omniboxText = "" }, modifier = Modifier.size(48.dp)) {
                                    GlassIcon(AdmIcon.Close, size = 16.dp, tint = palette.onSurfaceVariant)
                                }
                            } else {
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(ClipboardManager::class.java)
                                        val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                                        if (clip.isNotEmpty()) {
                                            omniboxEditing = false
                                            focusManager.clearFocus()
                                            sessionManager.navigateActive(clip)
                                        }
                                    },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    GlassIcon(AdmIcon.Paste, size = 16.dp, tint = palette.primary)
                                }
                            }
                        } else if (!activeTab.isStartPage) {
                            IconButton(
                                onClick = { sessionManager.reloadOrStop() },
                                modifier = Modifier.size(48.dp),
                            ) {
                                GlassIcon(
                                    icon = if (activeTab.isLoading) AdmIcon.Close else AdmIcon.Retry,
                                    size = 16.dp,
                                    tint = palette.onSurface,
                                )
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(ClipboardManager::class.java)
                                    val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                                    if (clip.isNotEmpty()) sessionManager.navigateActive(clip)
                                },
                                modifier = Modifier.size(48.dp),
                            ) {
                                GlassIcon(AdmIcon.Paste, size = 16.dp, tint = palette.onSurfaceVariant)
                            }
                        }
                    }
                }

                // Slim loading progress bar (2.dp) directly under Omnibox
                if (activeTab.isLoading && activeTab.progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { activeTab.progress / 100f },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(2.dp).clip(CircleShape),
                    )
                }

                // 1-tap "Paste & Go" pill (Fenix UX) while editing the omnibox
                val clipCandidate = remember(omniboxEditing, omniboxText) {
                    if (!omniboxEditing) null
                    else runCatching {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        val t = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                        t.takeIf { it.isNotEmpty() && it.length <= 2048 && it != omniboxText.trim() }
                    }.getOrNull()
                }
                if (clipCandidate != null) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.primaryContainer.copy(alpha = 0.85f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                omniboxEditing = false
                                focusManager.clearFocus()
                                sessionManager.navigateActive(clipCandidate)
                            },
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GlassIcon(AdmIcon.Paste, size = 16.dp, tint = palette.onPrimaryContainer)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (ar) "لصق وانتقال" else "Paste & Go",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.onPrimaryContainer,
                                )
                                Text(
                                    clipCandidate,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.onPrimaryContainer.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // Local Omnibox Autocomplete (Bookmarks + Local History only — zero external telemetry!)
                val suggestions = remember(omniboxEditing, omniboxText, bookmarks, uiState.history, activeTab.isPrivate) {
                    if (!omniboxEditing || omniboxText.trim().length < 2) emptyList()
                    else {
                        val q = omniboxText.trim()
                        val bms = bookmarks.filter { it.title.contains(q, true) || it.url.contains(q, true) }.map { it.title to it.url }
                        val hist = if (activeTab.isPrivate) emptyList() else uiState.history.filter { it.title.contains(q, true) || it.url.contains(q, true) }.map { it.title to it.url }
                        (bms + hist).distinctBy { it.second }.take(4)
                    }
                }
                if (suggestions.isNotEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = palette.surfaceContainerHigh,
                        tonalElevation = 4.dp,
                    ) {
                        Column(Modifier.padding(6.dp)) {
                            suggestions.forEach { (title, url) ->
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                        omniboxEditing = false
                                        focusManager.clearFocus()
                                        sessionManager.navigateActive(url)
                                    }.padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(url, style = MaterialTheme.typography.labelSmall, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }

                // Find-in-Page Bar when toggled
                AnimatedVisibility(visible = findInPageOpen) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedTextField(
                            value = findQuery,
                            onValueChange = { findQuery = it; sessionManager.findInPage(it) },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text(if (ar) "بحث في الصفحة..." else "Find in page...") },
                            shape = CircleShape,
                        )
                        TextButton(onClick = { sessionManager.findNext(false) }) { Text("↑") }
                        TextButton(onClick = { sessionManager.findNext(true) }) { Text("↓") }
                        TextButton(onClick = { findInPageOpen = false; findQuery = ""; sessionManager.clearFindInPage() }) { Text("×") }
                    }
                }

                // Honest Private Tab Constraint Disclosure (BR-09 — never falsely claims isolated cookies!)
                if (activeTab.isPrivate) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = palette.tertiaryContainer.copy(alpha = 0.55f),
                    ) {
                        Text(
                            if (ar) "تبويب خاص محدود: بدون سجل أو كاش (ملفات تعريف الارتباط مشتركة في System WebView دون مسح تبويباتك العادية)"
                            else "Limited Private Tab: No history/cache (System WebView shares cookie store; normal tabs untouched)",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }

                // Transient Notice Strip
                noticeText?.let { msg ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(msg, style = MaterialTheme.typography.labelSmall, color = palette.primary, modifier = Modifier.weight(1f))
                        TextButton(onClick = { noticeText = null }) { Text("×") }
                    }
                }

                // HTTP 403 Embedded-Browser-Blocked Banner (respects site policies, never spoofs)
                if (activeTab.blockedStatus == 403) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = palette.errorContainer.copy(alpha = 0.75f),
                    ) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.browser_blocked_title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = palette.onErrorContainer)
                                Text(stringResource(R.string.browser_blocked_desc), style = MaterialTheme.typography.labelSmall, color = palette.onErrorContainer)
                            }
                            Button(onClick = { openInCustomTab(activeTab.committedUrl) }) {
                                Text(stringResource(R.string.browser_open_chrome), maxLines = 1)
                            }
                        }
                    }
                }
            }

            // 2. Main Viewport (100% of remaining space — ZERO wasted black box!)
            activeTab.pendingLink?.let { link ->
                val host = android.net.Uri.parse(link).host.orEmpty()
                Surface(color = palette.secondaryContainer, shape = RoundedCornerShape(18.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (ar) "طلب فتح صفحة" else "Open new page?", style = MaterialTheme.typography.labelSmall)
                            Text(host, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        }
                        TextButton(onClick = { sessionManager.answerLink(false) }) { Text(if (ar) "منع" else "Block") }
                        TextButton(onClick = { sessionManager.answerLink(true) }) { Text(if (ar) "فتح" else "Open") }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    activeTab.isStartPage -> {
                        BrowserStartPage(
                            recent = if (showResume) uiState.watched.continueWatching(activeTab.isPrivate) else null,
                            pages = if (showRecent && !activeTab.isPrivate) uiState.history.take(3) else emptyList(),
                            forget = { sessionManager.forgetWatch(it) },
                            ar = ar,
                            bookmarks = bookmarks,
                            layer = effectiveChromeBackdrop,
                            onNavigate = { sessionManager.navigateActive(it) },
                            onOpenUniversity = { openInCustomTab(BrowserSessionManager.UNIVERSITY_PORTAL_URL) },
                        )
                    }
                    activeTab.rendererCrashed -> {
                        Column(
                            Modifier.fillMaxSize().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            GlassIcon(AdmIcon.Alert, size = 36.dp, tint = palette.error)
                            Spacer(Modifier.height(8.dp))
                            Text(if (ar) "توقفت عملية عرض WebView مؤقتًا" else "WebView renderer stopped", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = { sessionManager.recoverCrashedTab(activeTab.id) }) {
                                Text(if (ar) "استعادة التبويب" else "Recover Tab")
                            }
                        }
                    }
                    else -> {
                        // Real WebView-safe pull-to-refresh checking WebView.scrollY == 0 (zero scroll conflict!)
                        var hostRef by remember { mutableStateOf<FrameLayout?>(null) }
                        var pullFraction by remember { mutableFloatStateOf(0f) }
                        Box(Modifier.fillMaxSize()) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    PullToRefreshWebHost(
                                        context = ctx,
                                        isRefreshing = { activeTab.isLoading },
                                        onPullFraction = { pullFraction = it },
                                        onRefresh = { if (!activeTab.isLoading) sessionManager.reloadOrStop() },
                                    ).also { frame ->
                                        hostRef = frame
                                        sessionManager.attachTabWebView(frame, activeTab.id)
                                    }
                                },
                                update = { frame ->
                                    sessionManager.attachTabWebView(frame, activeTab.id)
                                },
                            )
                            val showIndicator = activeTab.isLoading || pullFraction > 0.08f
                            if (showIndicator) {
                                val offsetDp = if (activeTab.isLoading) 12.dp else (pullFraction * 52f - 36f).dp
                                Surface(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .offset(y = offsetDp)
                                        .size(38.dp),
                                    shape = CircleShape,
                                    color = palette.surfaceContainerHigh.copy(alpha = 0.94f),
                                    shadowElevation = 4.dp,
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (activeTab.isLoading) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp,
                                                color = palette.primary,
                                            )
                                        } else {
                                            CircularProgressIndicator(
                                                progress = { pullFraction.coerceIn(0f, 1f) },
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp,
                                                color = if (pullFraction >= 1f) palette.primary else palette.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        DisposableEffect(Unit) {
                            onDispose {
                                sessionManager.detachActiveFromHost(hostRef)
                            }
                        }

                        // Clear Main-Frame Error Overlay instead of silent gray page!
                        if (activeTab.mainFrameError != null) {
                            Surface(
                                modifier = Modifier.align(Alignment.Center).padding(20.dp),
                                shape = RoundedCornerShape(22.dp),
                                color = palette.surfaceContainerHigh,
                                tonalElevation = 4.dp,
                            ) {
                                Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    GlassIcon(AdmIcon.Alert, size = 28.dp, tint = palette.error)
                                    Text(if (ar) "تعذر تحميل الصفحة" else "Page Failed to Load", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(activeTab.mainFrameError, style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilledTonalButton(onClick = { sessionManager.reloadOrStop() }) { Text(if (ar) "إعادة المحاولة" else "Retry") }
                                        OutlinedButton(onClick = { openInCustomTab(activeTab.committedUrl) }) { Text(if (ar) "فتح في Chrome" else "Open in Chrome") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // 2.9 Floating Liquid Glass Media Detection Pill (ADM-032-C33 Ultra)
            if (showMediaPill && !uiState.fullScreenReadingMode && !slim && videoCount > 0) {
                var dismissedPillUrl by remember { mutableStateOf<String?>(null) }
                val currentKey = activeTab.committedUrl.ifBlank { activeTab.id.toString() }
                if (dismissedPillUrl != currentKey) {
                    OpticalGlassSurface(
                        source = effectiveChromeBackdrop,
                        shape = CircleShape,
                        baseColor = palette.primaryContainer.copy(alpha = 0.94f),
                        shadowRadius = 8.dp,
                        shadowAlpha = 0.22f,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = 4.dp)
                            .clip(CircleShape)
                            .clickable { showMediaExplorer = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GlassIcon(AdmIcon.Play, size = 16.dp, tint = palette.onPrimaryContainer)
                            Text(
                                modifier = Modifier.weight(1f, fill = false),
                                text = if (ar) "عرض الفيديوهات ($videoCount)" else "View videos ($videoCount)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = palette.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            GlassIconButton(
                                source = null,
                                icon = AdmIcon.Close,
                                onClick = { dismissedPillUrl = currentKey },
                                buttonSize = 34.dp,
                                touchSize = 48.dp,
                                iconSize = 14.dp,
                                contentColor = palette.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
            // 3. Sleek Docked Bottom Liquid Glass Toolbar (replaces overlapping pills & floating FAB)
            if (!uiState.fullScreenReadingMode && !slim) {
                val hasVideos = activeTab.player != null || videoCount > 0 || uiState.activeSiteRecognition?.kind == RecognizedSiteKind.PLAYLIST_PAGE
                OpticalGlassSurface(
                    source = effectiveChromeBackdrop,
                    shape = RoundedCornerShape(24.dp),
                    baseColor = palette.surfaceContainerHigh.copy(alpha = 0.94f),
                    shadowRadius = 8.dp,
                    shadowAlpha = 0.20f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 62.dp)
                            .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val canGoBack = !activeTab.isStartPage || activeTab.openerId != null
                        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                        @Composable fun tool(icon: AdmIcon, label: String, enabled: Boolean = true,
                            count: Int = 0, highlight: Boolean = false, click: () -> Unit) {
                            val ink = when {
                                !enabled -> palette.onSurface.copy(alpha = .4f)
                                highlight -> palette.onPrimary
                                else -> palette.onSurface
                            }
                            val source = remember { MutableInteractionSource() }
                            val pressed by source.collectIsPressedAsState()
                            Column(Modifier.weight(if (highlight) 1.22f else 1f).heightIn(min = 54.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(if (highlight) palette.primary else Color.Transparent)
                                .clickable(interactionSource = source, indication = androidx.compose.foundation.LocalIndication.current, enabled = enabled, onClick = click).padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    val glyph = when (icon) {
                                        AdmIcon.Back -> BrowserGlyph.Back
                                        AdmIcon.Forward -> BrowserGlyph.Forward
                                        AdmIcon.Tabs -> BrowserGlyph.Tabs
                                        AdmIcon.More -> BrowserGlyph.More
                                        AdmIcon.Add -> BrowserGlyph.Add
                                        AdmIcon.Play -> BrowserGlyph.Player
                                        else -> BrowserGlyph.Media
                                    }
                                    BrowserSymbol(glyph, ink, if (enabled && !highlight) palette.primary else ink,
                                        pressed, size = 23.dp, enter = false)
                                    if (count > 0) Text(if (count > 99) "99+" else count.toString(), color = ink,
                                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                }
                                Text(label, color = ink, style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        tool(if (rtl) AdmIcon.Forward else AdmIcon.Back, if (ar) "رجوع" else "Back", canGoBack) {
                            sessionManager.goBack()
                        }
                        tool(if (rtl) AdmIcon.Back else AdmIcon.Forward, if (ar) "تقدّم" else "Forward", activeTab.canGoForward) {
                            sessionManager.goForward()
                        }
                        if (activeTab.isStartPage) {
                            tool(AdmIcon.Add, if (ar) "جديد" else "New", highlight = true) {
                                sessionManager.newTab(isPrivate = activeTab.isPrivate)
                            }
                        } else {
                            tool(if (hasVideos) AdmIcon.Play else AdmIcon.Downloads, if (scanningNow) "…" else if (ar) "وسائط" else "Media",
                                !scanningNow && !activeTab.rendererCrashed, videoCount, hasVideos) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                scope.launch {
                                    scanningNow = true
                                    noticeText = null
                                    try {
                                        sessionManager.scanActiveTabMedia()
                                        if (sessionManager.state.value.activeTab.id == activeTab.id) showMediaExplorer = true
                                    } finally { scanningNow = false }
                                }
                            }
                        }
                        tool(AdmIcon.Tabs, if (ar) "تبويبات" else "Tabs", count = uiState.tabs.size) {
                            sessionManager.capturePreview(activeTab.id)
                            showTabsSheet = true
                        }
                        tool(AdmIcon.More, if (ar) "المزيد" else "More") { showMoreMenu = true }
                    }
                }
            }
        }

        // Full-Screen Restore Chip (only visible in Full-Screen Reading Mode)
        if (uiState.fullScreenReadingMode || slim) {
            FilledTonalButton(
                onClick = { sessionManager.setFullScreenReadingMode(false) },
                modifier = Modifier.align(Alignment.BottomStart).padding(14.dp),
            ) {
                Text(if (ar) "إظهار الأشرطة" else "Show Bars", style = MaterialTheme.typography.labelSmall)
            }
        }

        if (replacement != null) {
            FilledTonalButton(
                onClick = { onReplacement(null) },
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 74.dp).widthIn(max = 220.dp),
            ) {
                Text((if (ar) "التقاط بديل · إلغاء" else "Replace link · Cancel") + "\n" + replacement, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        val resumeAt = if (replacement == null) activeTab.player?.resume ?: 0 else 0
        if (showResume && !slim && resumeAt > 0 && !activeTab.isPrivate && !activeTab.isStartPage &&
            !uiState.fullScreenReadingMode && !activeTab.isLoading && !activeTab.rendererCrashed) {
            FilledTonalButton(
                onClick = sessionManager::seekSavedPosition,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 74.dp).widthIn(max = 210.dp),
            ) {
                Text((if (ar) "متابعة من " else "Resume at ") + clockText(resumeAt), maxLines = 1)
            }
        }
    }

    // Categorized Browser Menu ModalBottomSheet (replaces 28-item DropdownMenu, preserves every action!)
    if (showMoreMenu) {
        val closeMenu = { showMoreMenu = false }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = closeMenu, sheetState = sheetState,
            containerColor = palette.surfaceContainerLow, dragHandle = null) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (ar) "أدوات المتصفح" else "Browser tools", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    GlassIconButton(source = null, icon = AdmIcon.Close, buttonSize = 32.dp,
                        touchSize = 48.dp, iconSize = 17.dp, onClick = closeMenu,
                        contentDescription = if (ar) "إغلاق" else "Close")
                }
                val pageOpen = !activeTab.isStartPage
                ActionSection("", listOf(
                    BrowserAction(BrowserGlyph.Home, if (ar) "البداية" else "Home") { sessionManager.goHome() },
                    BrowserAction(BrowserGlyph.Bookmark, if (isBookmarked) (if (ar) "محفوظة" else "Saved")
                        else (if (ar) "حفظ" else "Save"), enabled = pageOpen && !activeTab.isPrivate, selected = isBookmarked) {
                        if (isBookmarked) onDeleteBookmark(activeTab.committedUrl)
                        else onSaveBookmark(activeTab.committedUrl, activeTab.title)
                    },
                    BrowserAction(BrowserGlyph.Share, if (ar) "مشاركة" else "Share", enabled = pageOpen) { shareText(activeTab.committedUrl) },
                    BrowserAction(BrowserGlyph.Copy, if (ar) "نسخ" else "Copy", enabled = pageOpen) { copyUrl(activeTab.committedUrl) },
                    BrowserAction(BrowserGlyph.External, if (ar) "خارجي" else "External", enabled = pageOpen) { openInCustomTab(activeTab.committedUrl) }
                ), quick = true, dismiss = closeMenu)
                HorizontalDivider(Modifier.padding(top = 10.dp), color = palette.outlineVariant.copy(alpha = .42f))
                Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(top = 6.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val pageItems = buildList<BrowserAction> {
                        add(BrowserAction(BrowserGlyph.Shield, (if (ar) "لوحة الحماية" else "Protection Panel")) { showShield = true })
                        if (!activeTab.isStartPage) {
                            val protOn = sessionManager.protectionEnabled(activeTab)
                            val pLabel = if (ar) {
                                if (protOn) "حجب الإعلانات (${activeTab.blockedRequests})" else "تفعيل الحجب"
                            } else {
                                if (protOn) "Blocking (${activeTab.blockedRequests})" else "Enable Blocking"
                            }
                            add(BrowserAction(BrowserGlyph.Block, pLabel, selected = protOn) { sessionManager.toggleProtection() })
                            if (protOn) {

                                add(BrowserAction(BrowserGlyph.Player, (if (ar) "توافق المشغّل" else "Player Compat"), selected = activeTab.compatibilityPage == activeTab.committedUrl) { sessionManager.togglePlayerMode() })
                                add(BrowserAction(BrowserGlyph.Levels, (if (ar) "مستوى الحماية" else "Shield Level")) { shieldPicker = true })
                            }
                            add(BrowserAction(BrowserGlyph.Find, (if (ar) "بحث في الصفحة" else "Find in Page")) { findInPageOpen = true })
                            val jsOn = sessionManager.isJavaScriptEnabledFor(activeTab.committedUrl)
                            add(BrowserAction(BrowserGlyph.Script, (if (ar) "جافاسكربت" else "JavaScript"), selected = jsOn) {
                                val enabledNow = sessionManager.toggleJavaScriptForCurrentHost()
                                if (enabledNow != null) {
                                    noticeText = if (enabledNow) (if (ar) "تم تفعيل JavaScript لهذا الموقع" else "JavaScript enabled for site")
                                    else (if (ar) "تم تعطيل JavaScript لهذا الموقع" else "JavaScript disabled for site")
                                }
                            })
                            add(BrowserAction(BrowserGlyph.Print, (if (ar) "طباعة / PDF" else "Print / PDF")) {
                                val ok = (context as? android.app.Activity)?.let { sessionManager.printActiveTab(it) } == true
                                if (!ok) noticeText = if (ar) "تعذر بدء الطباعة" else "Unable to start print"
                            })
                            add(BrowserAction(BrowserGlyph.Offline, (if (ar) "حفظ أوفلاين .mht" else "Save Offline .mht")) {
                                val dir = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
                                sessionManager.saveActivePageArchive(dir) { path ->
                                    noticeText = if (path != null) (if (ar) "تم حفظ الصفحة للأوفلاين" else "Saved offline archive")
                                    else (if (ar) "تعذر حفظ الصفحة" else "Archive save failed")
                                }
                            })
                            add(BrowserAction(BrowserGlyph.Source, (if (ar) "عرض المصدر" else "View Source")) {
                                sessionManager.capturePageSource { src ->
                                    pageSourceText = src
                                    showSourceDialog = true
                                }
                            })
                            if (journalKey(activeTab.committedUrl, activeTab.isPrivate) != null) {
                                add(BrowserAction(BrowserGlyph.Home, (if (ar) "تعيين كرئيسية" else "Set as Home")) { sessionManager.saveHome(activeTab.committedUrl) })
                            }
                        }
                        if (sessionManager.homepage() != null) {
                            add(BrowserAction(BrowserGlyph.ClearHome, (if (ar) "مسح الرئيسية" else "Clear Home")) { sessionManager.saveHome(null) })
                        }
                        val deskLabel = stringResource(R.string.browser_desktop)
                        add(BrowserAction(BrowserGlyph.Desktop, deskLabel, selected = activeTab.desktopMode) { sessionManager.toggleDesktopMode() })
                        val darkLabel = (if (ar) "صفحات داكنة" else "Page Dark Mode")
                        add(BrowserAction(BrowserGlyph.Moon, darkLabel, selected = uiState.webDarkMode) {
                            val on = sessionManager.toggleWebDarkMode()
                            noticeText = if (on) (if (ar) "تم تفعيل الوضع الداكن للصفحات" else "Page dark mode enabled")
                            else (if (ar) "تم إيقاف الوضع الداكن للصفحات" else "Page dark mode disabled")
                        })
                        add(BrowserAction(BrowserGlyph.Campus, (if (ar) "بوابة الجامعة" else "Univ. Portal")) { openInCustomTab(BrowserSessionManager.UNIVERSITY_PORTAL_URL) })
                    }
                    ActionSection(if (ar) "الصفحة والحماية" else "Page & protection", pageItems, dismiss = closeMenu)
                    val libItems = buildList<BrowserAction> {
                        add(BrowserAction(BrowserGlyph.Star, if (ar) "المفضلة" else "Bookmarks", count = bookmarks.size) { showBookmarksSheet = true })
                        if (!activeTab.isPrivate) {
                            add(BrowserAction(BrowserGlyph.History, if (ar) "السجل" else "History", count = uiState.history.size) { showHistorySheet = true })
                            add(BrowserAction(BrowserGlyph.Watch, if (ar) "المشاهدة" else "Watch", count = uiState.watched.size) { showWatch = true })
                        }
                        add(BrowserAction(BrowserGlyph.Private, (if (ar) "تبويب خاص" else "Private Tab")) { sessionManager.newTab(isPrivate = true) })
                        add(BrowserAction(BrowserGlyph.Duplicate, (if (ar) "تكرار التبويب" else "Duplicate Tab")) { sessionManager.duplicateActiveTab() })
                        add(BrowserAction(BrowserGlyph.Expand, (if (ar) "ملء الشاشة" else "Full-Screen")) { sessionManager.setFullScreenReadingMode(true) })
                        add(BrowserAction(BrowserGlyph.Search, "${if (ar) "البحث" else "Search"}: ${uiState.searchEngine.label}") { sessionManager.cycleSearchEngine() })
                        add(BrowserAction(BrowserGlyph.Pulse, (if (ar) "تشخيص" else "Diagnostics")) { showDiagnosticsDialog = true })
                    }
                    ActionSection(if (ar) "المكتبة والتبويبات" else "Library & tabs", libItems, dismiss = closeMenu)
                    var customize by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(18.dp))
                        .clickable { customize = !customize }.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BrowserSymbol(BrowserGlyph.Levels, palette.primary, palette.onSurface, pressed = customize, enter = false)
                        Text(if (ar) "تخصيص المتصفح" else "Customize browser", Modifier.weight(1f))
                        Text(if (customize) "−" else "+", style = MaterialTheme.typography.titleLarge)
                    }
                    if (customize) {
                        @Composable fun displayOption(label: String, key: String, checked: Boolean, change: (Boolean) -> Unit) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Switch(checked = checked, onCheckedChange = {
                                    change(it)
                                    homePrefs.edit().putBoolean(key, it).apply()
                                })
                            }
                        }
                        displayOption(if (ar) "آخر المواقع في البداية" else "Recent sites on home", "homeRecent34", showRecent) { showRecent = it }
                        displayOption(if (ar) "متابعة المشاهدة واقتراح الاستئناف" else "Continue watching and resume prompts", "resume36", showResume) { showResume = it }
                        displayOption(if (ar) "زر الفيديو العائم" else "Floating video button", "mediaPill36", showMediaPill) { showMediaPill = it }

                    }
                }
            }
        }
    }

    // Smart Media Explorer Sheet (Videos tab default!)
    if (showMediaExplorer) {
        SmartMediaExplorerSheet(
            candidates = detected,
            tab = activeTab,
            onResumePlayer = { sessionManager.seekSavedPosition(); showMediaExplorer = false },
            onCompatibility = { sessionManager.togglePlayerMode() },
            protectedSite = sessionManager.protectionEnabled(activeTab),
            probingCount = uiState.probingCount,
            pageUrl = activeTab.committedUrl,
            layer = effectiveChromeBackdrop,
            siteRecognition = uiState.activeSiteRecognition,
            onDismiss = { showMediaExplorer = false },
            onRescan = { scope.launch { sessionManager.scanActiveTabMedia() } },
            onRenameCandidate = { u, newName -> sessionManager.updateCandidateTitle(activeTab.id, u, newName) },
            onDownloadSingle = { req ->
                if (replacement != null && req.formatSelector == null) {
                    showMediaExplorer = false
                    onReplacement(req.mediaUrl)
                } else onDownloadSingle(req)
            },
            onDownloadBatch = onDownloadBatch,
            onAnalyzePageUrl = onDeepAnalyzeUrl,
            onOpenSource = { u -> sessionManager.navigateActive(u) },
            onSendToBatchImport = onSendToBatchImport,
            onClearTabMedia = { sessionManager.clearActiveTabMedia() },
        )
    }

    // Tabs Overview Sheet (Section 4.4 — real multi-tab switcher, no private screenshots!)
    if (showTabsSheet) {
        ModalBottomSheet(onDismissRequest = { showTabsSheet = false }, containerColor = palette.surfaceContainerHigh) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${stringResource(R.string.browser_tabs)} (${uiState.tabs.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            if (ar) "جلسات حيّة بالذاكرة: ${uiState.liveWebViewCount}/${uiState.maxLiveWebViews}"
                            else "Live WebViews in memory: ${uiState.liveWebViewCount}/${uiState.maxLiveWebViews}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { sessionManager.newTab(isPrivate = true); showTabsSheet = false }) {
                            Text(if (ar) "خاص" else "Private", maxLines = 1)
                        }
                        Button(onClick = { sessionManager.newTab(); showTabsSheet = false }) {
                            Text(if (ar) "+ تبويب" else "+ Tab", maxLines = 1)
                        }
                    }
                }
                var collections by remember{mutableStateOf(false)}
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if(!activeTab.isPrivate) TextButton(onClick={collections=!collections}){Text(if(ar)"مجموعات التبويبات" else "Tab groups")}
                    if(uiState.tabs.any { !it.isPrivate && !it.isStartPage && it.committedUrl.isNotBlank() }) {
                        TextButton(onClick = { confirmCopyNormalTabs = true }) {
                            Text(if (ar) "نسخ روابط التبويبات العادية" else "Copy normal tab URLs")
                        }
                    }
                }
                if(collections){
                    var label by remember{mutableStateOf("")}
                    var names by remember{mutableStateOf(sessionManager.groups())}
                    Row(verticalAlignment=Alignment.CenterVertically){
                        OutlinedTextField(label,{label=it.take(32)},Modifier.weight(1f),singleLine=true,label={Text(if(ar)"اسم المجموعة" else "Group name")})
                        TextButton(enabled=label.isNotBlank() && label.trim() !in names && uiState.records().any{it.url.isNotEmpty()},onClick={sessionManager.saveGroup(label.trim());label="";names=sessionManager.groups()}){Text(if(ar)"حفظ" else "Save")}
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState())){
                        names.forEach{name->
                            TextButton(onClick={sessionManager.restoreGroup(name);collections=false}){Text("+ "+name)}
                            TextButton(onClick={sessionManager.removeGroup(name);names=sessionManager.groups()}){Text(if(ar)"حذف" else "Delete")}
                        }
                    }
                }
                var query by remember { mutableStateOf("") }
                if (uiState.canReopen) {
                    TextButton(onClick = { sessionManager.reopenLastTab(); showTabsSheet = false }) {
                        Text(if (ar) "إعادة فتح آخر تبويب عادي" else "Reopen last regular tab")
                    }
                }
                if (uiState.tabs.size >= 3 || query.isNotEmpty()) {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(if (ar) "بحث في التبويبات" else "Search tabs") })
                }
                LazyVerticalGrid(columns = GridCells.Adaptive(148.dp), modifier = Modifier.heightIn(max = 440.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(uiState.tabs.sortedByDescending{it.pinned}.filter { it.title.contains(query,true) || it.committedUrl.contains(query,true) }, key = { it.id }) { t ->
                        val selected = t.id == activeTab.id
                        val shape = RoundedCornerShape(22.dp)
                        val shot = if (t.isStartPage || t.isPrivate) null else sessionManager.preview(t.id)
                        OpticalGlassSurface(source = effectiveChromeBackdrop, shape = shape,
                            baseColor = if (selected) palette.primaryContainer else palette.surfaceContainer,
                            shadowRadius = 4.dp, shadowAlpha = 0.12f,
                            modifier = Modifier.animateItem().fillMaxWidth().clip(shape)
                                .pointerInput(t.id,t.pinned,t.isPrivate){
                                    if(!t.pinned && !t.isPrivate){
                                        var distance=0f
                                        detectHorizontalDragGestures(onDragStart={distance=0f},onDragEnd={
                                            if(kotlin.math.abs(distance)>size.width*.65f) sessionManager.closeTab(t.id)
                                        }){change,d->change.consume();distance+=d}
                                    }
                                }
                                .border(1.dp, if (selected) palette.primary else palette.outlineVariant, shape)
                                .elasticPress(clipShape = shape).clickable {
                                    sessionManager.switchTab(t.id)
                                    showTabsSheet = false
                                }, contentAlignment = Alignment.Center) {
                            Column(Modifier.fillMaxWidth()) {
                                Box(Modifier.fillMaxWidth().height(96.dp).background(palette.surfaceContainerLow),
                                    contentAlignment = Alignment.Center) {
                                    if (shot != null) Image(shot.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    else Text(if (t.isPrivate) (if (ar) "خاص" else "Private") else t.displayHost.take(1).uppercase().ifBlank { "⌂" },
                                        style = MaterialTheme.typography.headlineMedium, color = palette.primary)
                                }
                                Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(t.title.ifBlank { t.displayHost }, style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(t.displayHost, style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(onClick={sessionManager.pin(t.id)}){Text(if(t.pinned)"★" else "☆",Modifier.semantics{contentDescription=if(ar)"تثبيت أو إلغاء التثبيت" else "Toggle pin"})}
                                    if(!t.pinned) IconButton(onClick = { sessionManager.closeTab(t.id) }) {
                                        Text("×", modifier = Modifier.semantics { contentDescription = if (ar) "إغلاق التبويب" else "Close tab" })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Bookmarks Sheet
    if (showBookmarksSheet) {
        ModalBottomSheet(onDismissRequest = { showBookmarksSheet = false }, containerColor = palette.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.browser_bookmarks), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (bookmarks.isEmpty()) {
                    Text(if (ar) "لا توجد مفضلات محفوظة بعد." else "No saved bookmarks yet.", color = palette.onSurfaceVariant)
                } else {
                    LazyColumn(Modifier.heightIn(max = 360.dp)) { items(bookmarks, key = { it.url }) { bm ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(palette.surfaceContainer)
                                .clickable { showBookmarksSheet = false; sessionManager.navigateActive(bm.url) }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(bm.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(bm.url, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            TextButton(onClick = { onDeleteBookmark(bm.url) }) { Text("×", color = palette.error) }
                        }
                        }
                    }
                }
            }
        }
    }

    if (showShield) ShieldPanel(uiState,sessionManager,ar) { showShield = false }

    if (showWatch && !activeTab.isPrivate) {
        ModalBottomSheet(onDismissRequest = { showWatch = false }) {
            Column(Modifier.navigationBarsPadding().padding(horizontal = 18.dp, vertical = 8.dp)) {
                Text(if (ar) "سجل المشاهدة" else "Watch history", style = MaterialTheme.typography.titleLarge)
                var search by remember { mutableStateOf("") }
                if (uiState.watched.isEmpty()) Text(if (ar) "ستظهر الحلقات هنا بعد المشاهدة" else "Your watched episodes will appear here")
                else {
                    OutlinedTextField(search, { search = it.take(100) }, singleLine = true, shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(), placeholder = { Text(if (ar) "ابحث عن مسلسل أو حلقة" else "Search shows or episodes") })
                    TextButton(onClick = { sessionManager.forgetWatch() }) { Text(if (ar) "مسح سجل المشاهدة" else "Clear watch history") }
                }
                LazyColumn(Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(uiState.watched.filter { it.title.contains(search,true) }, key = { it.url }) { h ->
                        val episode = remember(h.title) { episodeInfo(h.title) }
                        val progress = (h.seconds.toFloat() / h.duration.coerceAtLeast(1)).coerceIn(0f,1f)
                        Surface(onClick = { showWatch = false; sessionManager.navigateActive(h.url) },
                            shape = RoundedCornerShape(20.dp), color = palette.surfaceContainerHigh) {
                            Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(episode?.title ?: h.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(episode?.episodeCode,h.origin.substringAfter("://")).joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium, color = palette.primary)
                                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${clockText(h.seconds)} / ${clockText(h.duration)} · ${(progress * 100).toInt()}%",
                                        Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                                    TextButton(onClick = { sessionManager.forgetWatch(h.url) }) { Text(if (ar) "حذف" else "Remove") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Local History Sheet
    if (showHistorySheet && !activeTab.isPrivate) {
        ModalBottomSheet(onDismissRequest = { showHistorySheet = false }, containerColor = palette.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (ar) "سجل التصفح المحلي" else "Local Browsing History", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (uiState.history.isEmpty()) {
                    Text(if (ar) "لا توجد صفحات محفوظة." else "No saved pages.", color = palette.onSurfaceVariant)
                } else {
                    var query by remember { mutableStateOf("") }
                    OutlinedTextField(query, { query = it.take(100) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(if (ar) "ابحث في السجل" else "Search history") }, shape = CircleShape)
                    TextButton(onClick = { sessionManager.clearSessionHistory() }) {
                        Text(if (ar) "مسح التصفح والمشاهدة والتبويب المغلق" else "Clear browsing, watch history and recently closed")
                    }
                    LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(uiState.history.filter { it.url.contains(query,true) || it.title.contains(query,true) }, key = { "${it.url}_${it.visitedAt}" }) { h ->
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.surfaceContainer)
                                    .clickable { showHistorySheet = false; sessionManager.navigateActive(h.url) }.padding(10.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    val date = java.text.DateFormat.getDateTimeInstance(3,3).format(java.util.Date(h.visitedAt))
                                    Text(if (h.seconds > 0) "$date · ${clockText(h.seconds)}" else date,
                                        modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                                    TextButton(onClick = { sessionManager.forgetPage(h.url) }) { Text(if (ar) "حذف" else "Remove") }
                                }
                                Text(h.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(h.url, style = MaterialTheme.typography.labelSmall, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }

    // Browser Diagnostics Dialog (WebView Version, Pool, Safe Rendering — moved out of toolbar!)
    if (showDiagnosticsDialog) {
        AlertDialog(
            onDismissRequest = { showDiagnosticsDialog = false },
            title = { Text(if (ar) "تشخيص المتصفح الداخلي" else "Browser Diagnostics") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Engine: Android System WebView (${uiState.webViewVersion})", style = MaterialTheme.typography.bodySmall)
                    Text("Live WebView Pool: ${uiState.liveWebViewCount} / ${uiState.maxLiveWebViews}", style = MaterialTheme.typography.bodySmall)
                    Text("Safe Rendering (WebView Isolated from Glass Shaders): $safeRendering", style = MaterialTheme.typography.bodySmall)
                    Text("Mixed Content Policy: MIXED_CONTENT_NEVER_ALLOW", style = MaterialTheme.typography.bodySmall)
                    Text("Detected Media (Active Tab): ${detected.size} ($visibleMediaCount visible)", style = MaterialTheme.typography.bodySmall)
                    Text("Manual Reload Count: ${uiState.reloadCounter}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        if (ar) "ملاحظة: بوابة جامعة فلسطين تُفتح عبر Chrome Custom Tabs الرسمي (لا يتدخل WebView في جلستها المصرح بها)."
                        else "Note: University Portal opens in official Chrome Custom Tabs (WebView never inspects Custom Tabs sessions).",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showDiagnosticsDialog = false }) { Text(if (ar) "إغلاق" else "Close") } },
        )
    }
}

@Composable
private fun BrowserStartPage(
    recent: BrowserHistoryItem?,
    pages: List<BrowserHistoryItem>,
    forget: (String) -> Unit,
    ar: Boolean,
    bookmarks: List<Bookmark>,
    layer: Backdrop?,
    onNavigate: (String) -> Unit,
    onOpenUniversity: () -> Unit,
) {
    val palette = MaterialTheme.colorScheme

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("ADM Browser", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    if (ar) "تصفح نظيف مع كشف حقيقي للوسائط"
                    else "Clean browsing with real media discovery",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.onSurfaceVariant,
                )
            }
        }
        if (recent != null) item {
            GlassCard(
                source = layer,
                modifier = Modifier.fillMaxWidth().clickable { onNavigate(recent.url) },
                shape = RoundedCornerShape(20.dp),
                padding = 14.dp,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val label = if (ar) "متابعة المشاهدة" else "Continue watching"
                    Text(
                        if (recent.seconds > 0) "$label · ${clockText(recent.seconds)}" else label,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.primary,
                    )
                    Text(recent.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (recent.duration > 0) {
                        LinearProgressIndicator(
                            progress = { (recent.seconds.toFloat() / recent.duration).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(4.dp).clip(CircleShape),
                        )
                    }
                }
            }
        }
        if (recent != null) item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (ar) "افتح الصفحة ثم اختر متابعة عند ظهور المشغّل" else "Open the page, then tap Resume when the player loads.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { forget(recent.url) }) { Text(if (ar) "نسيان التقدّم" else "Forget progress") }
            }
        }
        if (pages.isNotEmpty()) item {
            GlassCard(source = layer, modifier = Modifier.fillMaxWidth(), padding = 12.dp) {
                Text(if (ar) "آخر المواقع" else "Recent pages", style = MaterialTheme.typography.titleSmall, color = palette.primary)
                pages.forEach { page ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onNavigate(page.url) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassIcon(AdmIcon.Link, size = 18.dp, tint = palette.onSurfaceVariant)
                        Text(page.title.ifBlank { page.url }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        item {
            Text(if (ar) "وصول سريع" else "Speed Dial", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            val tiles = listOf(
                Triple("Google", AdmIcon.Search) { onNavigate("https://www.google.com") },
                Triple("YouTube", AdmIcon.Video) { onNavigate("https://m.youtube.com") },
                Triple("Archive", AdmIcon.Folder) { onNavigate("https://archive.org") },
                Triple(if (ar) "الجامعة" else "Portal", AdmIcon.Open) { onOpenUniversity() },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                tiles.forEach { (label, icon, onClick) ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .clickable(onClick = onClick)
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(palette.surfaceContainerHigh),
                            contentAlignment = Alignment.Center,
                        ) {
                            GlassIcon(icon, size = 22.dp, tint = palette.primary)
                        }
                        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (bookmarks.isNotEmpty()) {
            item {
                Text(if (ar) "المفضلة المحفوظة" else "Saved Bookmarks", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            items(bookmarks.take(10), key = { it.url }) { bm ->
                Surface(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onNavigate(bm.url) },
                    color = palette.surfaceContainer,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassIcon(AdmIcon.Bookmark, size = 18.dp, tint = palette.primary)
                        Column(Modifier.weight(1f)) {
                            Text(bm.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(bm.url, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/**
 * WebView-safe pull-to-refresh host (ADM-031-C32):
 * Intercepts downward drags ONLY when the attached WebView is scrolled strictly to the top (scrollY == 0).
 */
private class PullToRefreshWebHost(
    context: Context,
    var isRefreshing: () -> Boolean,
    var onPullFraction: (Float) -> Unit,
    var onRefresh: () -> Unit,
) : FrameLayout(context) {
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val triggerDistance = 76f * resources.displayMetrics.density
    private var downY = 0f
    private var downX = 0f
    private var pulling = false

    private fun findWebView(group: ViewGroup): android.webkit.WebView? {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child is android.webkit.WebView) return child
            if (child is ViewGroup) {
                val nested = findWebView(child)
                if (nested != null) return nested
            }
        }
        return null
    }

    private fun isAtTop(): Boolean {
        val wv = findWebView(this) ?: return false
        return wv.scrollY <= 0 && !wv.canScrollVertically(-1)
    }

    override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (isRefreshing()) return false
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                pulling = false
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val dy = ev.y - downY
                val dx = kotlin.math.abs(ev.x - downX)
                if (dy > touchSlop * 1.4f && dy > dx * 1.5f && isAtTop()) {
                    pulling = true
                    return true
                }
            }
            android.view.MotionEvent.ACTION_CANCEL, android.view.MotionEvent.ACTION_UP -> {
                pulling = false
                onPullFraction(0f)
            }
        }
        return false
    }

    override fun onTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (!pulling) return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_MOVE -> {
                val dy = (ev.y - downY).coerceAtLeast(0f)
                onPullFraction((dy / triggerDistance).coerceIn(0f, 1.15f))
                return true
            }
            android.view.MotionEvent.ACTION_UP -> {
                val dy = ev.y - downY
                pulling = false
                onPullFraction(0f)
                if (dy >= triggerDistance) onRefresh()
                return true
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                pulling = false
                onPullFraction(0f)
                return true
            }
        }
        return super.onTouchEvent(ev)
    }
}
