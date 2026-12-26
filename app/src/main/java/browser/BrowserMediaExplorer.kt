package com.abdallahaler.admglass.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.abdallahaler.admglass.design.*
import com.abdallahaler.admglass.downloads.Formatters
import com.abdallahaler.admglass.downloads.InspectorRedactor
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Advanced Smart Media Explorer Sheet (Prompt #2 §§4–9):
 * - Separates detected resources into Videos (default!), Audio, Subtitles, Images, Documents, Other Files, All.
 * - Excludes thumbnails, logos, CSS/JS, trackers, and `.ts`/`.m4s` segments from Videos.
 * - Shows real video metadata: title, thumbnail, duration, real/estimated size, qualities (360p..2160p),
 *   FPS, video/audio codec, container, audio tracks, subtitle tracks, resumability, stream type,
 *   separate-audio merge note, and honest download eligibility + real reason (DRM / MSE-Blob / Live).
 * - Supports Rescan, Playlist Recognition card, per-video quality picking, batch queue/TXT export.
 * - Uses circular Liquid Glass icon buttons (no square press bleed).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartMediaExplorerSheet(
    tab: BrowserTabState,
    onResumePlayer: () -> Unit,
    onCompatibility: () -> Unit,
    protectedSite: Boolean,
    candidates: List<MediaCandidate>,
    probingCount: Int,
    pageUrl: String,
    layer: Backdrop?,
    siteRecognition: SitePageRecognition? = null,
    onDismiss: () -> Unit,
    onRescan: () -> Unit,
    onRenameCandidate: (url: String, newName: String) -> Unit,
    onDownloadSingle: (BrowserDownloadRequest) -> Unit,
    onDownloadBatch: (List<BrowserDownloadRequest>, autoStart: Boolean) -> Unit,
    onAnalyzePageUrl: (String) -> Unit,
    onOpenSource: (String) -> Unit,
    onSendToBatchImport: (String) -> Unit = {},
    onClearTabMedia: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = MaterialTheme.colorScheme
    val ar = Locale.getDefault().language == "ar"

    var search by remember(pageUrl) { mutableStateOf("") }
    // Videos tab is ALWAYS default on open (Prompt #2 §4)
    var selectedTab by remember(pageUrl) { mutableStateOf(ExplorerTabFilter.VIDEOS) }
    var selectedFormat by remember(pageUrl) { mutableStateOf<String?>(null) }
    var sortOrder by remember(pageUrl) { mutableStateOf(MediaSortOrder.LARGEST_FIRST) }
    var hideTinyIcons by remember(pageUrl) { mutableStateOf(true) }
    var freezeOrder by remember(pageUrl) { mutableStateOf(false) }
    var frozenIds by remember(pageUrl) { mutableStateOf<List<String>>(emptyList()) }
    var selectedIds by remember(pageUrl) { mutableStateOf<Set<String>>(emptySet()) }
    val prefs=LocalContext.current.getSharedPreferences("browser-controls",0)
    var advanced by remember { mutableStateOf(prefs.getBoolean("advanced",false)) }
    var quickFilters by remember(pageUrl, selectedTab) { mutableStateOf(emptySet<MediaQuickFilter>()) }
    var quality by remember { mutableIntStateOf(prefs.getInt("preferredHeight", Int.MAX_VALUE)) }
    var pendingExport by remember { mutableStateOf(emptyList<String>()) }
    var folder by remember(pageUrl) { mutableStateOf("") }
    var previewCandidate by remember { mutableStateOf<MediaCandidate?>(null) }
    var detailCandidate by remember { mutableStateOf<MediaCandidate?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    // Real SAF UTF-8 TXT export launcher
    val exportTxtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val chosen = pendingExport
        pendingExport = emptyList()
        if (uri != null && chosen.isNotEmpty()) {
            val payload = chosen.joinToString("\n")
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri, "w")?.use { out ->
                            out.write(payload.toByteArray(Charsets.UTF_8))
                            out.flush()
                        } ?: error("Cannot open output stream")
                    }
                }
                statusNotice = res.fold(
                    onSuccess = { if (ar) "تم تصدير ${chosen.size} رابط إلى ملف TXT (UTF-8)" else "Exported ${chosen.size} URL(s) to UTF-8 TXT" },
                    onFailure = { (if (ar) "فشل التصدير: " else "Export failed: ") + (it.message ?: "") },
                )
            }
        }
    }

    // Filter pipeline
    val visiblePool = remember(candidates, hideTinyIcons) {
        if (hideTinyIcons) candidates.filterNot { it.isDecorativeIcon } else candidates
    }

    val tabCounts = remember(visiblePool) {
        ExplorerTabFilter.entries.associateWith { tab ->
            visiblePool.count { it.category.matchesTab(tab) }
        }
    }

    var server by remember(pageUrl) { mutableStateOf<String?>(null) }
    val servers = remember(visiblePool) { visiblePool.filter { it.isVideoLike }.groupBy { it.server() }.filterKeys { it.isNotBlank() } }
    val activeServer = server?.takeIf { selectedTab == ExplorerTabFilter.VIDEOS && it in servers }
    val tabFiltered = remember(visiblePool, selectedTab, activeServer, quickFilters) {
        visiblePool.filter { it.category.matchesTab(selectedTab) && (activeServer == null || it.server() == activeServer) && quickFilters.all { rule -> rule.accepts(it) } }
    }

    val availableFormats = remember(tabFiltered) {
        tabFiltered.map { it.containerExt.uppercase() }.distinct().sorted()
    }

    LaunchedEffect(selectedTab, activeServer, quickFilters) { selectedFormat = null }

    val filteredSorted = remember(tabFiltered, selectedFormat, search, sortOrder, freezeOrder, frozenIds) {
        val afterFormat = if (selectedFormat == null) tabFiltered else tabFiltered.filter { it.containerExt.equals(selectedFormat, ignoreCase = true) }
        val q = search.trim()
        val afterSearch = if (q.isEmpty()) afterFormat else afterFormat.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.containerExt.contains(q, ignoreCase = true) ||
                it.rawTechnicalName.contains(q, ignoreCase = true) ||
                (it.platformName?.contains(q, ignoreCase = true) == true)
        }
        if (freezeOrder && frozenIds.isNotEmpty()) {
            val orderMap = frozenIds.withIndex().associate { it.value to it.index }
            afterSearch.sortedBy { orderMap[it.id] ?: Int.MAX_VALUE }
        } else {
            MediaExplorerSorter.sort(afterSearch, sortOrder)
        }
    }

    // Prune stale IDs if page changed
    LaunchedEffect(candidates) {
        val valid = candidates.map { it.id }.toSet()
        val pruned = selectedIds.intersect(valid)
        if (pruned.size != selectedIds.size) selectedIds = pruned
    }

    val selectedItems = remember(candidates, selectedIds) {
        candidates.filter { it.id in selectedIds && it.eligibility == DownloadEligibility.READY }
    }
    val batch = remember(selectedItems, quality) {
        selectedItems.map { it.toDownloadRequest(it.preferredVariant(quality)) }
    }
    val selectionSummary = remember(batch, selectedItems) {
        MediaExplorerSorter.summarizeSelection(selectedItems.zip(batch) { item, request ->
            item.copy(sizeBytes = request.sizeBytes, sizeKind = request.sizeKind)
        })
    }
    val exportUrls = remember(selectedItems, filteredSorted) {
        selectedItems.ifEmpty { filteredSorted }.exportableUrls()
    }
    val videoCount = tabCounts[ExplorerTabFilter.VIDEOS] ?: 0

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceContainerHigh,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.90f)
                .navigationBarsPadding()
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (candidates.isNotEmpty()) com.abdallahaler.admglass.downloads.FolderButton(folder, ar) { folder = it }
                FilterChip(
                    selected = advanced,
                    onClick = { advanced = !advanced; prefs.edit().putBoolean("advanced", advanced).apply() },
                    label = { Text(if (ar) "متقدم" else "Advanced") },
                )
            }
            // 1. Fixed Header + Rescan
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (ar) "الوسائط · $videoCount"
                        else "Media · $videoCount",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (probingCount > 0) {
                        Text(
                            if (ar) "جاري فحص الجودات والأحجام ($probingCount متبقٍ)..." else "Probing qualities & headers ($probingCount left)...",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.primary,
                        )
                    } else if (siteRecognition != null) {
                        Text(
                            if (ar) "منصة معرّفة: ${siteRecognition.platformName}" else "Recognized platform: ${siteRecognition.platformName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.primary,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (candidates.isNotEmpty()) TextButton(onClick = {
                        selectedIds = emptySet()
                        frozenIds = emptyList()
                        onClearTabMedia()
                    }) {
                        Text(if (ar) "مسح" else "Clear", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                    if (visiblePool.size > 1) TextButton(onClick = {
                        if (!freezeOrder) frozenIds = filteredSorted.map { it.id }
                        freezeOrder = !freezeOrder
                    }) {
                        Text(if (freezeOrder) (if (ar) "فك التثبيت" else "Unfreeze") else (if (ar) "تثبيت" else "Freeze"))
                    }
                    FilledTonalButton(
                        onClick = onRescan,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(if (ar) "فحص" else "Rescan", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }

            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp)) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        tab.player?.let { info ->
                            Surface(shape = RoundedCornerShape(22.dp), color = palette.primaryContainer) {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(tab.episode.ifBlank { tab.title }, style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val kind = if (info.embedded) (if (ar) "مشغّل مضمّن" else "Embedded player")
                                        else (if (ar) "مشغّل الصفحة" else "Page player")
                                    Text("$kind · ${info.origin.substringAfter("://")}", style = MaterialTheme.typography.labelMedium)
                                    if (info.duration > 0) {
                                        LinearProgressIndicator(progress = { info.seconds.toFloat() / info.duration }, modifier = Modifier.fillMaxWidth())
                                        Text("${clockText(info.seconds)} / ${clockText(info.duration)}", style = MaterialTheme.typography.labelMedium)
                                    }
                                    if (info.locked || info.temporary) Text(when {
                                        info.locked -> if (ar) "تشغيل محمي · التنزيل غير متاح" else "Protected playback · no download"
                                        ar -> "تشغيل مؤقت داخل المتصفح · لا يوفّر المشغّل رابط ملف مباشر"
                                        else -> "Browser playback buffer · no direct file link from the player"
                                    }, style = MaterialTheme.typography.bodySmall)
                                    if (info.resume > 0) Button(onClick = onResumePlayer) {
                                        Text((if (ar) "متابعة من " else "Resume at ") + clockText(info.resume))
                                    }
                                }
                            }
                        }
                        if (selectedTab == ExplorerTabFilter.VIDEOS && servers.isNotEmpty()) {
                            Text(if (ar) "مصادر الفيديو المكتشفة" else "Detected video sources", fontWeight = FontWeight.Bold)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = activeServer == null, onClick = { server = null; selectedFormat = null },
                                    label = { Text(if (ar) "الكل" else "All") })
                                servers.forEach { (host, options) ->
                                    FilterChip(selected = host == activeServer, onClick = {
                                        server = host.takeUnless { it == activeServer }
                                        selectedFormat = null
                                    }, label = {
                                        Column(Modifier.padding(vertical = 5.dp)) {
                                            Text(host, fontWeight = FontWeight.Bold)
                                            val height = options.flatMap { c -> listOfNotNull(c.heightPx) + c.variants.mapNotNull { it.heightPx } }.maxOrNull()
                                            val bytes = options.singleOrNull()?.takeIf { it.sizeKind == SizeKind.EXACT }?.sizeBytes
                                            Text(listOfNotNull("${options.size} " + if (ar) "مصدر" else "source(s)",
                                                height?.let { "${it}p" }, bytes?.let { Formatters.bytes(it) }).joinToString(" · "),
                                                style = MaterialTheme.typography.labelSmall)
                                        }
                                    })
                                }
                            }
                        }
                    // Playlist Recognition Card (Prompt #2 §8)
                    if (siteRecognition?.kind == RecognizedSiteKind.PLAYLIST_PAGE) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.primaryContainer.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        if (ar) "تم اكتشاف قائمة تشغيل (${siteRecognition.platformName})"
                                        else "Playlist Detected (${siteRecognition.platformName})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.onPrimaryContainer,
                                    )
                                    Text(
                                        if (ar) "افتح محدد القائمة لاختيار الفيديوهات والجودة لكل فيديو وإرسالها للطابور"
                                        else "Open Playlist Selector to pick videos, per-video quality & enqueue",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.onPrimaryContainer.copy(alpha = 0.85f),
                                    )
                                }
                                Button(onClick = {
                                    onDismiss()
                                    onAnalyzePageUrl(siteRecognition.canonicalUrl)
                                }) {
                                    Text(if (ar) "فتح القائمة" else "Open Playlist", maxLines = 1)
                                }
                            }
                        }
                    }

                    // 2. Search + Sort
                    if (visiblePool.size > 1 || search.isNotBlank()) Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = search,
                            onValueChange = { search = it.take(80) },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text(if (ar) "بحث في الوسائط" else "Search media") },
                            shape = CircleShape,
                        )
                        FilledTonalButton(
                            onClick = {
                                val next = MediaSortOrder.entries[(MediaSortOrder.entries.indexOf(sortOrder) + 1) % MediaSortOrder.entries.size]
                                sortOrder = next
                                freezeOrder = false
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text(if (ar) sortOrder.labelAr else sortOrder.labelEn, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }

                    // 3. Smart Media Filtering Tabs (Videos is DEFAULT!)
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ExplorerTabFilter.entries.forEach { tab ->
                            val cnt = tabCounts[tab] ?: 0
                            val showTab = tab == ExplorerTabFilter.VIDEOS ||
                                tab == ExplorerTabFilter.AUDIO ||
                                tab == ExplorerTabFilter.SUBTITLES ||
                                tab == ExplorerTabFilter.IMAGES ||
                                tab == ExplorerTabFilter.ALL ||
                                cnt > 0
                            if (showTab) {
                                FilterChip(
                                    selected = selectedTab == tab,
                                    onClick = { selectedTab = tab },
                                    label = { Text("${if (ar) tab.labelAr else tab.labelEn} ($cnt)") },
                                )
                            }
                        }
                        if (selectedTab == ExplorerTabFilter.IMAGES || selectedTab == ExplorerTabFilter.ALL) {
                            FilterChip(
                                selected = !hideTinyIcons,
                                onClick = { hideTinyIcons = !hideTinyIcons },
                                label = { Text(if (ar) "إظهار الأيقونات الصغيرة" else "Show Tiny Icons") },
                            )
                        }
                    }

                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MediaQuickFilter.entries.forEach { rule ->
                            val enabled = rule in quickFilters
                            FilterChip(selected = enabled,
                                onClick = { quickFilters = if (enabled) quickFilters - rule else quickFilters + rule },
                                label = { Text(if (ar) rule.ar else rule.en) })
                        }
                    }
                    if (visiblePool.any { it.variants.any { v -> !v.isAudioOnly } }) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(if (ar) "الجودة المفضّلة" else "Preferred quality",
                                style = MaterialTheme.typography.labelMedium)
                            listOf(Int.MAX_VALUE, 1080, 720, 480, 360).forEach { height ->
                                FilterChip(selected = quality == height, onClick = {
                                    quality = height
                                    prefs.edit().putInt("preferredHeight", height).apply()
                                }, label = {
                                    Text(if (height == Int.MAX_VALUE) (if (ar) "الأعلى" else "Best") else "${height}p")
                                })
                            }
                        }
                    }

                    // Secondary Format Chips inside active tab
                    if (availableFormats.size > 1) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            availableFormats.forEach { fmt ->
                                FilterChip(
                                    selected = selectedFormat == fmt,
                                    onClick = { selectedFormat = if (selectedFormat == fmt) null else fmt },
                                    label = { Text(fmt, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }
                    }

                    if (protectedSite && (tab.blockedRequests > 0 || tab.compatibilityPage == pageUrl)) {
                        val mode = tab.compatibilityPage == pageUrl
                        TextButton(onClick = onCompatibility) {
                            Text(when {
                                mode -> if (ar) "التوافق مفعّل · حدّث الصفحة للتجربة أو اضغط للإلغاء" else "Compatibility on · reload to retry or tap to disable"
                                ar -> "حُجب ${tab.blockedRequests} طلب · جرّب توافق المشغّل"
                                else -> "${tab.blockedRequests} blocked · try player compatibility"
                            })
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val selectableInTab = filteredSorted.filter { it.eligibility == DownloadEligibility.READY }
                        if (selectableInTab.isNotEmpty()) {
                            AssistChip(
                                onClick = { selectedIds = selectedIds + selectableInTab.map { it.id } },
                                label = { Text(if (ar) "تحديد التبويب (${selectableInTab.size})" else "Select Tab (${selectableInTab.size})") },
                            )
                            AssistChip(
                                onClick = {
                                    val allIds = selectableInTab.map { it.id }.toSet()
                                    selectedIds = (allIds - selectedIds) + (selectedIds - allIds)
                                },
                                label = { Text(if (ar) "عكس التحديد" else "Invert") },
                            )
                        }
                        if (selectedIds.isNotEmpty()) {
                            AssistChip(onClick = { selectedIds = emptySet() }, label = { Text(if (ar) "مسح التحديد" else "Clear") })
                        }
                        if (MediaClassifier.isAnalyzableMediaPage(pageUrl)) {
                            AssistChip(
                                onClick = { onDismiss(); onAnalyzePageUrl(pageUrl) },
                                label = { Text(if (ar) "تحليل متقدم (NewPipe / yt-dlp)" else "Deep Extract (NewPipe/yt-dlp)") },
                            )
                        }
                        if (selectedItems.size > 1) {
                            AssistChip(
                                onClick = {
                                    val payload = selectedItems.joinToString("\n") { it.url }
                                    onDismiss()
                                    onSendToBatchImport(payload)
                                },
                                label = { Text(if (ar) "إرسال للاستيراد الجماعي" else "Send to Batch Import") },
                            )
                        }
                    }

                    statusNotice?.let { note ->
                        Surface(shape = RoundedCornerShape(12.dp), color = palette.secondaryContainer.copy(alpha = 0.7f)) {
                            Text(note, style = MaterialTheme.typography.labelSmall, modifier = Modifier.fillMaxWidth().padding(8.dp))
                        }
                    }

                    }
                }
            // 4. Scrollable Results List (never covered by bottom bar!)
            if (filteredSorted.isEmpty()) item {
                Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 20.dp),
                    ) {
                        GlassIcon(
                            if (selectedTab == ExplorerTabFilter.VIDEOS) AdmIcon.Video else AdmIcon.Downloads,
                            size = 34.dp,
                            tint = palette.primary,
                        )
                        val emptyTitle = when (selectedTab) {
                            ExplorerTabFilter.VIDEOS -> if (ar) "لم يتم اكتشاف فيديوهات قابلة للتنزيل بعد" else "No downloadable videos detected yet"
                            ExplorerTabFilter.AUDIO -> if (ar) "لا توجد مسارات صوتية مكتشفة في هذه الصفحة" else "No audio tracks detected on this page"
                            ExplorerTabFilter.SUBTITLES -> if (ar) "لا توجد ملفات ترجمة (VTT/SRT) مكتشفة" else "No subtitle tracks (VTT/SRT) detected"
                            else -> if (ar) "لا توجد موارد مطابقة في هذا التصنيف" else "No matching resources in this category"
                        }
                        Text(emptyTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        if (selectedTab == ExplorerTabFilter.VIDEOS && tab.player == null) {
                            Text(
                                if (ar) "لا توجد وسائط متاحة للتنزيل من هذا المصدر. شغّل الفيديو ثم اضغط «فحص» أو استخدم رابط تنزيل رسمي إن توفر."
                                else "No downloadable media available from this source. Play the video then tap Rescan or use an official download link.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.onSurfaceVariant,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = onRescan) {
                                Text(if (ar) "فحص" else "Rescan")
                            }
                            if (MediaClassifier.isAnalyzableMediaPage(pageUrl)) {
                                Button(onClick = { onDismiss(); onAnalyzePageUrl(pageUrl) }) {
                                    Text(if (ar) "استخراج بالمحركات" else "Deep Extract")
                                }
                            }
                        }
                    }
                }
            } else {
                    items(filteredSorted, key = { it.id }) { cand ->
                        val isSel = cand.id in selectedIds
                        MediaExplorerCard(
                            cand = cand,
                            isSelected = isSel,
                            ar = ar,
                            layer = layer,
                            onToggleSelect = {
                                if (cand.eligibility == DownloadEligibility.READY) {
                                    selectedIds = if (isSel) selectedIds - cand.id else selectedIds + cand.id
                                }
                            },
                            onPreview = { previewCandidate = cand },
                            onDownload = {
                                if (cand.eligibility == DownloadEligibility.READY) {
                                    if (cand.variants.isNotEmpty() || cand.category==MediaCategory.STREAM) {
                                        detailCandidate = cand
                                    } else {
                                        onDownloadSingle(cand.toDownloadRequest().copy(folder=folder))
                                        statusNotice = if (ar) "أُضيف للتنزيل: ${cand.suggestedDownloadFilename()}" else "Queued: ${cand.suggestedDownloadFilename()}"
                                    }
                                } else {
                                    detailCandidate = cand
                                }
                            },
                            onDetails = { detailCandidate = cand },
                        )
                    }
                }
            }

            // 5. Docked Batch Action Bar (strictly below list, never covers results!)
            if (selectedItems.isNotEmpty() || filteredSorted.any { it.eligibility == DownloadEligibility.READY }) {
            HorizontalDivider()
            Column(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val summaryText = if (selectedItems.isEmpty()) {
                    ""
                } else {
                    val knownStr = if (selectionSummary.knownTotalBytes > 0L) {
                        val pfx = if (selectionSummary.hasEstimated) "~" else ""
                        "$pfx${Formatters.bytes(selectionSummary.knownTotalBytes)}"
                    } else if (ar) "غير معروف" else "Unknown"
                    val unkStr = if (selectionSummary.unknownCount > 0) {
                        if (ar) " + ${selectionSummary.unknownCount} بحجم مجهول" else " + ${selectionSummary.unknownCount} unknown"
                    } else ""
                    if (ar) "المحدد: ${selectionSummary.count} · الحجم المعروف: $knownStr$unkStr"
                    else "Selected: ${selectionSummary.count} · Known: $knownStr$unkStr"
                }
                if (summaryText.isNotEmpty()) Text(summaryText, style = MaterialTheme.typography.labelSmall, color = palette.primary, fontWeight = FontWeight.SemiBold)

                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (selectedItems.isNotEmpty()) Button(
                        enabled = selectedItems.isNotEmpty(),
                        onClick = {
                            onDownloadBatch(batch.map { it.copy(folder = folder) }, true)
                            selectedIds = emptySet()
                            onDismiss()
                        },
                    ) {
                        Text(if (ar) "تنزيل المحدد (${selectedItems.size})" else "Download (${selectedItems.size})", maxLines = 1)
                    }
                    if (selectedItems.isNotEmpty()) FilledTonalButton(
                        enabled = selectedItems.isNotEmpty(),
                        onClick = {
                            onDownloadBatch(batch.map { it.copy(folder = folder) }, false)
                            selectedIds = emptySet()
                            statusNotice = if (ar) "حُفظت المهام متوقفة في قائمة الانتظار" else "Saved paused to queue"
                        },
                    ) {
                        Text(if (ar) "حفظ متوقف" else "Save Paused", maxLines = 1)
                    }
                    OutlinedButton(
                        enabled = exportUrls.isNotEmpty(),
                        onClick = {
                            val list = exportUrls
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("ADM Media URLs", list.joinToString("\n")))
                            statusNotice = if (ar) "تم نسخ ${list.size} رابط" else "Copied ${list.size} URL(s)"
                        },
                    ) {
                        Text(if (ar) "نسخ الروابط" else "Copy URLs", maxLines = 1)
                    }
                    OutlinedButton(
                        enabled = exportUrls.isNotEmpty(),
                        onClick = {
                            pendingExport = exportUrls
                            exportTxtLauncher.launch("adm-media-links.txt")
                        },
                    ) {
                        Text(if (ar) "تصدير TXT (SAF)" else "Export TXT", maxLines = 1)
                    }
                }
            }
            }
        }
    }

    // Pre-Download Media3 / Zoomable Image / On-Tap GIF Preview
    previewCandidate?.let { snapshot ->
        val target=candidates.firstOrNull { it.id==snapshot.id && it.url==snapshot.url } ?: return@let
        MediaPreviewDialog(
            candidate = target,
            onDismiss = { previewCandidate = null },
            onDownload = { req ->
                onDownloadSingle(req.copy(folder=folder))
                statusNotice = if (ar) "بدأ تنزيل: ${req.suggestedFilename}" else "Queued: ${req.suggestedFilename}"
            },
            onOpenSource = { u ->
                previewCandidate = null
                onDismiss()
                onOpenSource(u)
            },
        )
    }

    // Item Details, Quality Picker & Rename Dialog
    detailCandidate?.let { snapshot ->
        val target=candidates.firstOrNull { it.id==snapshot.id && it.url==snapshot.url } ?: return@let
        MediaCandidateDetailDialog(
            preferred = quality, advanced = advanced,
            candidate = target,
            ar = ar,
            onDismiss = { detailCandidate = null },
            onRename = { newName ->
                onRenameCandidate(target.url, newName)
                detailCandidate = target.copy(userEditedName = newName)
            },
            onDownload = { req ->
                onDownloadSingle(req.copy(folder=folder))
                statusNotice = if (ar) "أُضيف للطابور: ${req.suggestedFilename}" else "Queued: ${req.suggestedFilename}"
                detailCandidate = null
            },
            onOpenSource = { u ->
                detailCandidate = null
                onDismiss()
                onOpenSource(u)
            },
        )
    }
}

@Composable
private fun MediaExplorerCard(
    cand: MediaCandidate,
    isSelected: Boolean,
    ar: Boolean,
    layer: Backdrop?,
    onToggleSelect: () -> Unit,
    onPreview: () -> Unit,
    onDownload: () -> Unit,
    onDetails: () -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    val context = LocalContext.current
    var expandedTitle by remember { mutableStateOf(false) }
    val canDownload = cand.eligibility == DownloadEligibility.READY

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isSelected) palette.primaryContainer.copy(alpha = 0.45f) else palette.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(
                checked = isSelected,
                enabled = canDownload,
                onCheckedChange = { onToggleSelect() },
            )

            // Thumbnail or Semantic Media Icon
            val thumb = cand.thumbnailUrl ?: cand.posterUrl
            if (com.abdallahaler.admglass.LocalThumbnails.current && !thumb.isNullOrBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(thumb)
                        .size(160)
                        .crossfade(false)
                        .build(),
                    contentDescription = cand.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 60.dp, height = 46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onPreview),
                )
            } else {
                val icon = when (cand.category) {
                    MediaCategory.VIDEO, MediaCategory.STREAM -> AdmIcon.Video
                    MediaCategory.SUBTITLE -> AdmIcon.Subtitle
                    MediaCategory.DOCUMENT, MediaCategory.ARCHIVE -> AdmIcon.Files
                    else -> AdmIcon.Downloads
                }
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.primaryContainer.copy(alpha = 0.6f))
                        .clickable(onClick = onPreview),
                    contentAlignment = Alignment.Center,
                ) {
                    GlassIcon(icon, size = 20.dp, tint = palette.onPrimaryContainer)
                }
            }

            Column(
                Modifier.weight(1f).clickable { expandedTitle = !expandedTitle },
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    Formatters.filenameLtr(cand.title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (expandedTitle) 4 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sizeStr = when {
                    cand.sizeBytes != null && cand.sizeBytes > 0L -> {
                        val pfx = if (cand.sizeKind == SizeKind.ESTIMATED) "~" else ""
                        "$pfx${Formatters.bytes(cand.sizeBytes)}"
                    }
                    else -> if (ar) "حجم مجهول" else "Unknown size"
                }
                val subLine = buildList {
                    add(sizeStr)
                    add(cand.containerExt.uppercase())
                    cand.resolutionLabel?.let { add(it) }
                    cand.fps?.takeIf { it > 0.0 }?.let { add("${it.toInt()}fps") }
                    cand.videoCodec?.let { add(it.uppercase()) }
                    cand.durationSec?.let { add(Formatters.eta(it)) }
                }.joinToString(" • ")
                Text(subLine, style = MaterialTheme.typography.labelSmall, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)

                val metaLine = buildList {
                    if (cand.isVideoLike) cand.server().takeIf { it.isNotBlank() }?.let { add(it) }
                    cand.platformName?.let { add(it) }
                    add(if (ar) cand.streamType.labelAr else cand.streamType.labelEn)
                    cand.segmentCount?.takeIf { it > 0 }?.let { add(if (ar) "$it مقطع" else "$it segs") }
                    if (cand.sizeKind == SizeKind.ESTIMATED && cand.estimateBasis != SizeEstimateBasis.UNKNOWN) {
                        add(if (ar) cand.estimateBasis.labelAr else cand.estimateBasis.labelEn)
                    }
                    if (cand.resumeStatus == ResumeStatus.VERIFIED_206) add(if (ar) "استئناف 206" else "206 ✓")
                    else if (cand.resumeStatus == ResumeStatus.UNSUPPORTED && cand.category != MediaCategory.STREAM) add(if (ar) "بلا استئناف" else "No resume")
                    if (cand.variants.size > 1) add("${cand.variants.size} ${if (ar) "جودات" else "qualities"}")
                    if (cand.variants.any { it.isSeparateAudio }) add(if (ar) "صوت منفصل (يُدمج)" else "Sep. audio (auto-merge)")
                    if (cand.audioTracks.isNotEmpty()) add("${cand.audioTracks.size} ${if (ar) "صوت" else "audio"}")
                    if (cand.subtitleTracks.isNotEmpty()) add("${cand.subtitleTracks.size} ${if (ar) "ترجمة" else "subs"}")
                }.joinToString(" · ")
                Text(metaLine, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)

                if (!canDownload) {
                    Text(
                        if (ar) cand.eligibility.labelAr else cand.eligibilityReason ?: cand.eligibility.labelEn,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Unified circular Liquid Glass action buttons (zero square press artifact!)
            if (cand.streamType != StreamType.MSE_BLOB_ONLY && cand.eligibility != DownloadEligibility.DRM_PROTECTED) {
                GlassIconButton(layer, AdmIcon.Play, onClick = onPreview, buttonSize = 38.dp, touchSize = 44.dp, iconSize = 18.dp)
            }
            GlassIconButton(
                layer,
                AdmIcon.Downloads,
                onClick = onDownload,
                enabled = canDownload,
                buttonSize = 38.dp,
                touchSize = 44.dp,
                iconSize = 18.dp,
                tint = if (canDownload) palette.primaryContainer else palette.surfaceContainerHighest,
                contentColor = if (canDownload) palette.onPrimaryContainer else palette.onSurfaceVariant,
            )
            GlassIconButton(layer, AdmIcon.More, onClick = onDetails, buttonSize = 36.dp, touchSize = 44.dp, iconSize = 17.dp)
        }
    }
}

@Composable
private fun MediaCandidateDetailDialog(
    preferred:Int,advanced:Boolean,
    candidate: MediaCandidate,
    ar: Boolean,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
    onDownload: (BrowserDownloadRequest) -> Unit,
    onOpenSource: (String) -> Unit,
) {
    val context = LocalContext.current
    val palette = MaterialTheme.colorScheme
    var edit by remember(candidate.id) { mutableStateOf<String?>(null) }
    val nameDraft=edit?:candidate.title
    var variantId by remember(candidate.id){mutableStateOf<String?>(null)}
    val chosenVariant=candidate.variants.firstOrNull{it.id==variantId}?:candidate.preferredVariant(preferred)
    var audio by remember(chosenVariant?.id){mutableStateOf<String?>(null)}
    var subtitle by remember(candidate.id){mutableStateOf<String?>(null)}
    val languages=candidate.audioTracks.filter{it.group==chosenVariant?.audioGroup}.mapNotNull{it.language.trackLanguage()}.distinct()
    val subs=candidate.subtitleTracks.mapNotNull{it.language.trackLanguage()}.distinct()
    var copiedNote by remember { mutableStateOf<String?>(null) }
    val canDownload = candidate.eligibility == DownloadEligibility.READY

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (ar) "تفاصيل الفيديو والجودات" else "Video Metadata & Qualities", maxLines = 1) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(candidate.server(),style=MaterialTheme.typography.labelMedium)
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { edit = it.take(160) },
                    label = { Text(if (ar) "اسم الملف النهائي" else "Final Filename") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
                if (!canDownload) {
                    Surface(shape = RoundedCornerShape(12.dp), color = palette.errorContainer.copy(alpha = 0.7f)) {
                        Text(
                            "${if (ar) candidate.eligibility.labelAr else candidate.eligibility.labelEn}: ${candidate.eligibilityReason ?: ""}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onErrorContainer,
                            modifier = Modifier.fillMaxWidth().padding(8.dp),
                        )
                    }
                }
                Text(
                    "${if (ar) "نوع البث" else "Stream Type"}: ${if (ar) candidate.streamType.labelAr else candidate.streamType.labelEn}" +
                        (candidate.platformName?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                if(advanced){
                val codecLine = buildList {
                    add("Container: ${candidate.containerExt.uppercase()}")
                    candidate.videoCodec?.let { add("Video: $it") }
                    candidate.audioCodec?.let { add("Audio: $it") }
                    candidate.fps?.takeIf { it > 0.0 }?.let { add("${it.toInt()} fps") }
                    candidate.durationSec?.let { add(Formatters.eta(it)) }
                }.joinToString(" · ")
                Text(codecLine, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                Text(
                    "${if (ar) "الاسم الخام" else "Raw Name"}: ${candidate.rawTechnicalName} · MIME: ${candidate.mimeType ?: "—"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant,
                )
                val resLabel = if (ar) candidate.resumeStatus.labelAr else candidate.resumeStatus.labelEn
                val sizeBasisLabel = if (ar) candidate.estimateBasis.labelAr else candidate.estimateBasis.labelEn
                val segSuffix = candidate.segmentCount?.takeIf { it > 0 }?.let {
                    " · " + (if (ar) "$it مقطع" else "$it segs")
                }.orEmpty()
                Text(
                    "${if (ar) "الاستكمال" else "Resume"}: $resLabel · ${if (ar) "الحجم" else "Size"}: $sizeBasisLabel$segSuffix",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant,
                )
                if (candidate.audioTracks.isNotEmpty()) {
                    val audioSummary = candidate.audioTracks.joinToString(", ") { t ->
                        listOfNotNull(t.label, t.language, t.codec).distinct().joinToString(" ")
                    }
                    Text("${if (ar) "مسارات الصوت" else "Audio Tracks"}: $audioSummary", style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                }
                if (candidate.subtitleTracks.isNotEmpty()) {
                    val subSummary = candidate.subtitleTracks.joinToString(", ") { s ->
                        listOfNotNull(s.label, s.language?.uppercase()).distinct().joinToString(" ")
                    }
                    Text("${if (ar) "الترجمات المتاحة" else "Subtitles"}: $subSummary", style = MaterialTheme.typography.labelSmall, color = palette.primary)
                }
                }
                if (candidate.variants.isNotEmpty()) {
                    Text(if (ar) "الجودات المتوفرة فعليًا:" else "Available Qualities:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if(chosenVariant==null) Text(if(ar)"تلقائي · الدقة غير معلنة" else "Auto · resolution unknown")
                            candidate.variants.forEach { v ->
                                val chipLabel = buildList {
                                    add(if (advanced || v.heightPx == null) v.label else (StreamManifestParser.honestResolutionLabel(v.widthPx, v.heightPx) ?: "${v.heightPx}p"))
                                    v.videoCodec?.let { add(it) }
                                    v.sizeBytes?.takeIf { it > 0L }?.let {
                                        val pfx = if (v.estimateBasis in setOf(SizeEstimateBasis.AVERAGE_BITRATE, SizeEstimateBasis.PEAK_BITRATE_APPROX)) "~" else ""
                                        add("$pfx${Formatters.bytes(it)}")
                                    }
                                    if (v.isSeparateAudio) add(if (ar) "دمج صوت" else "+Merge Audio")
                                    else if (!v.hasAudio && !v.isAudioOnly) add(if (ar) "فيديو فقط" else "Video-only")
                                }.joinToString(" · ")
                                FilterChip(
                                    enabled = v.isAudioOnly || v.heightPx in 1..32768 || !v.formatSelector.isNullOrBlank(),
                                    selected = chosenVariant?.id == v.id,
                                    onClick = { variantId = v.id },
                                    label = { Text(chipLabel, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }
                        if (chosenVariant?.isSeparateAudio == true) {
                            Text(
                                if (ar) "ملاحظة: مسار الصوت منفصل عن الفيديو وسيتم دمجه تلقائيًا بالجودة الأصلية عبر محرك FFmpeg بدون إعادة ترميز."
                                else "Note: Audio is separate from video and will be merged automatically via FFmpeg without re-encoding.",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.primary,
                            )
                        }
                    }
                }
                if(chosenVariant?.isSeparateAudio==true && languages.isNotEmpty()){
                    Text(if(ar)"لغة الصوت" else "Audio language")
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        FilterChip(selected=audio==null,onClick={audio=null},label={Text(if(ar)"تلقائي" else "Auto")})
                        languages.forEach { lang-> FilterChip(selected=audio==lang,onClick={audio=lang},label={Text(lang)}) }
                    }
                }
                if(subs.isNotEmpty()){
                    Text(if(ar)"ترجمة اختيارية" else "Optional subtitles")
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        subs.forEach { lang-> FilterChip(selected=subtitle==lang,onClick={subtitle=if(subtitle==lang)null else lang},label={Text(lang)}) }
                    }
                }
                if(advanced)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        InspectorRedactor.sanitize(candidate.url),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (candidate.streamType != StreamType.MSE_BLOB_ONLY) {
                        TextButton(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("ADM Media URL", chosenVariant?.url ?: candidate.url))
                            copiedNote = if (ar) "تم نسخ الرابط المباشر" else "Copied direct URL"
                        }) { Text(if (ar) "نسخ الرابط" else "Copy URL") }
                    }
                    if (candidate.sourcePage.isNotBlank()) {
                        TextButton(onClick = { onOpenSource(candidate.sourcePage) }) { Text(if (ar) "فتح الصفحة" else "Source Page") }
                    }
                }
                copiedNote?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = palette.primary) }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { onRename(nameDraft) }) { Text(if (ar) "حفظ الاسم" else "Save Name") }
                Button(
                    enabled = canDownload,
                    onClick = {
                        onRename(nameDraft)
                        onDownload(candidate.toDownloadRequest(selectedVariant = chosenVariant, customName = nameDraft,audioLanguage=audio,subtitleLanguage=subtitle))
                    },
                ) { Text(if (ar) "تنزيل" else "Download") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(if (ar) "إغلاق" else "Close") }
        },
    )
}
