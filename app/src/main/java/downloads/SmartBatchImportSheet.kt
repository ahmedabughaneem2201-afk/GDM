package com.abdallahaler.admglass.downloads

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.abdallahaler.admglass.design.*
import com.abdallahaler.admglass.engine.batch.*
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Liquid Glass Smart Batch Import & Intelligent Media Recognition Sheet (Section 11):
 * - Paste Links / Import TXT-JSON-CSV / Mixed text (NEVER auto-starts downloads on paste!).
 * - Series & Season expandable library cards with cover art (opt-in Metadata), numerical episode
 *   ordering, honest gap indicators, verified vs filename-inferred track badges, masked signed URLs,
 *   multi-signal duplicate controls, manual item editing, and strict Import Only vs Download actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartBatchImportSheet(
    initialRawText: String?,
    coord: DownloadCoordinator,
    layer: Backdrop?,
    onDismiss: () -> Unit,
    onCompleted: (DownloadCoordinator.SmartBatchEnqueueReport) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = MaterialTheme.colorScheme
    val ar = Locale.getDefault().language == "ar"

    var rawInput by remember { mutableStateOf(initialRawText.orEmpty()) }
    var inputExpanded by remember { mutableStateOf(initialRawText.isNullOrBlank()) }
    var items by remember { mutableStateOf<List<BatchImportItem>>(emptyList()) }
    var metadataMap by remember { mutableStateOf<Map<String, ExternalMetadataMatch>>(emptyMap()) }
    var existingRecords by remember { mutableStateOf<List<ExistingQueueRecord>>(emptyList()) }
    var lastFormat by remember { mutableStateOf<ImportSourceFormat?>(null) }

    var hideDuplicates by remember { mutableStateOf(false) }
    var skipServerCheck by remember { mutableStateOf(false) }
    var enableMetadata by remember { mutableStateOf(false) }
    var enableTrackProbe by remember { mutableStateOf(false) }
    var storageConfig by remember { mutableStateOf(StorageOrganizationConfig(createSeriesFolder=false,createSeasonFolder=false)) }

    var parsing by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var analyzing by remember { mutableStateOf(false) }
    var analyzedDone by remember { mutableIntStateOf(0) }
    var analyzeTotal by remember { mutableIntStateOf(0) }
    var analyzeJob by remember { mutableStateOf<Job?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    var expandedSeries by remember { mutableStateOf<Set<String>>(emptySet()) }
    var expandedSeasons by remember { mutableStateOf<Set<String>>(emptySet()) }
    var editingItem by remember { mutableStateOf<BatchImportItem?>(null) }

    val availableBytes = remember { coord.availableStorageBytes() }

    val existingGroupKeys = remember(existingRecords) {
        existingRecords.mapNotNull { it.groupKey }.toSet()
    }
    val grouped = remember(items, metadataMap, existingGroupKeys, hideDuplicates) {
        SeriesGroupingEngine.group(
            items = items,
            metadataByGroupKey = metadataMap,
            existingGroupKeys = existingGroupKeys,
            hideDuplicates = hideDuplicates,
        ).let { view ->
            val singles=view.seriesGroups.filter { it.totalEpisodes==1 }.flatMap{it.seasons.flatMap{season->season.episodes}}
            view.copy(seriesGroups=view.seriesGroups.filter{it.totalEpisodes>1},standaloneItems=(view.standaloneItems+singles).sortedBy{it.importIndex})
        }
    }

    fun runParse(text: String, extHint: String? = null) {
        if (text.isBlank()) {
            notice = if (ar) "ألصق روابط أو استورد ملف TXT/JSON/CSV أولًا" else "Paste links or import a TXT/JSON/CSV file first"
            return
        }
        analyzeJob?.cancel()
        analyzing = false
        analyzeJob = scope.launch {
            parsing = true
            notice = null
            val existing = coord.existingQueueRecords()
            existingRecords = existing
            val (report, parsed) = coord.batchImportManager.parseBatch(
                rawInput = text,
                fileExtensionHint = extHint,
                existingQueue = existing,
                skipServerCheck = skipServerCheck,
            )
            lastFormat = report.format
            items = parsed
            // Auto-expand first 3 series & their seasons for instant clarity
            val previewGrouped = SeriesGroupingEngine.group(parsed, metadataMap, existing.mapNotNull { it.groupKey }.toSet(), false)
            expandedSeries = previewGrouped.seriesGroups.take(3).map { it.groupKey }.toSet()
            expandedSeasons = previewGrouped.seriesGroups.take(3).flatMap { g ->
                g.seasons.map { "${g.groupKey}#${it.seasonNumber}" }
            }.toSet()
            if (parsed.isNotEmpty()) inputExpanded = false
            parsing = false
            notice = if (ar) {
                "تم استخراج ${parsed.size} رابط (${report.format.name})" +
                    if (report.exactUrlDuplicatesCollapsed > 0) " · دمج ${report.exactUrlDuplicatesCollapsed} مكرر مطابق" else ""
            } else {
                "Extracted ${parsed.size} link(s) (${report.format.name})" +
                    if (report.exactUrlDuplicatesCollapsed > 0) " · collapsed ${report.exactUrlDuplicatesCollapsed} exact dupes" else ""
            }
        }
    }

    LaunchedEffect(initialRawText) {
        if (!initialRawText.isNullOrBlank()) {
            runParse(initialRawText)
        }
    }

    DisposableEffect(Unit) {
        onDispose { analyzeJob?.cancel() }
    }

    val txtPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                parsing = true
                val (text, ext) = withContext(Dispatchers.IO) {
                    val cr = context.contentResolver
                    var name = ""
                    cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) name = c.getString(0).orEmpty()
                    }
                    val content = runCatching {
                        cr.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                            val output = StringBuilder()
                            val chunk = CharArray(8192)
                            while (true) {
                                val n = reader.read(chunk)
                                if (n < 0) break
                                require(output.length + n <= 4 * 1024 * 1024)
                                output.append(chunk, 0, n)
                            }
                            output.toString()
                        }.orEmpty()
                    }.getOrDefault("")
                    content to name.substringAfterLast('.', "").ifBlank { null }
                }
                rawInput = text
                parsing = false
                if (text.isNotBlank()) runParse(text, ext)
                else notice = if (ar) "ملف فارغ أو غير مقروء أو أكبر من ٤ ملايين حرف" else "Empty, unreadable or over 4 Mi characters"
            }
        }
    }

    fun runAnalyze() {
        if (items.isEmpty()) {
            if (rawInput.isNotBlank()) runParse(rawInput)
            return
        }
        analyzeJob?.cancel()
        analyzeJob = scope.launch {
            analyzing = true
            analyzedDone = 0
            analyzeTotal = items.size
            notice = null

            if (!skipServerCheck) {
                val original = items.associateBy { it.id }
                val pending = mutableMapOf<String, BatchImportItem>()
                fun merge(item: BatchImportItem, checked: BatchImportItem): BatchImportItem {
                    val before = original[item.id] ?: return item
                    if (item.rawUrl != before.rawUrl || item.userEditedName != before.userEditedName ||
                        item.media != before.media) return item
                    return checked.copy(
                        selected = if (item.selected != before.selected) item.selected else checked.selected,
                        duplicateResolution = if (item.duplicateResolution != before.duplicateResolution)
                            item.duplicateResolution else checked.duplicateResolution
                    )
                }
                val updated = coord.batchImportManager.analyzeItems(
                    items = items,
                    existingQueue = existingRecords,
                    inspectTracks = enableTrackProbe,
                ) { singleUpdate ->
                    pending[singleUpdate.id] = singleUpdate
                    analyzedDone++
                    if (pending.size >= 16) {
                        items = items.map { item -> pending[item.id]?.let { merge(item, it) } ?: item }
                        pending.clear()
                    }
                }.associateBy { it.id }
                items = items.map { item -> updated[item.id]?.let { merge(item, it) } ?: item }
            } else {
                items = items.map { it.copy(preflightStatus = PreflightStatus.SKIPPED) }
            }

            if (enableMetadata) {
                val freshGrouped = SeriesGroupingEngine.group(items, metadataMap, existingGroupKeys, false)
                val resolved = coord.batchImportManager.resolveGroupMetadata(freshGrouped.seriesGroups)
                if (resolved.isNotEmpty()) metadataMap = metadataMap + resolved
            }

            analyzing = false
            notice = if (ar) "اكتمل التحليل (${items.count { it.preflightStatus == PreflightStatus.READY }} جاهز)" else "Analysis complete (${items.count { it.preflightStatus == PreflightStatus.READY }} ready)"
        }
    }

    fun commitBatch(onlySelected: Boolean, startImmediately: Boolean) {
        if (submitting || parsing || analyzing) return
        val targetList = items.filter { item ->
            val visibleOk = !hideDuplicates || !item.isTrueDuplicate || item.duplicateResolution == DuplicateResolution.KEEP_BOTH
            val selOk = if (onlySelected) item.selected else true
            val statusOk = item.preflightStatus in setOf(PreflightStatus.READY, PreflightStatus.SKIPPED, PreflightStatus.PENDING)
            visibleOk && selOk && statusOk
        }
        if (targetList.isEmpty()) {
            notice = if (ar) "لا توجد عناصر محددة صالحة للاستيراد" else "No valid selected items to import"
            return
        }
        analyzeJob?.cancel()
        scope.launch {
            submitting = true
            try {
                val report = coord.enqueueSmartBatchItems(
                items = targetList,
                config = storageConfig,
                metadataByGroup = metadataMap,
                startImmediately = startImmediately,
            )
                onCompleted(report)
            } finally {
                submitting = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            analyzeJob?.cancel()
            onDismiss()
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.surfaceContainer,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .navigationBarsPadding(),
        ) {
            // 1. Header
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (ar) "الاستيراد الجماعي الذكي" else "Smart Batch Import",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (ar) "تجميع المسلسلات والمواسم · كشف الأسماء والتكرار · فحص الروابط"
                        else "Series & Season Grouping · Smart Naming & Dedup · Preflight",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.primary,
                    )
                }
                TextButton(onClick = { inputExpanded = !inputExpanded }) {
                    Text(if (inputExpanded) (if (ar) "إخفاء النص" else "Hide Input") else (if (ar) "تعديل النص" else "Edit Text"))
                }
            }

            // 2. Primary Action Chips Row (Import TXT, Paste Links, Select All, Hide Duplicates, Skip Server Check, Analyze)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        txtPicker.launch(arrayOf("text/plain", "application/json", "text/csv", "text/*", "*/*"))
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(if (ar) "استيراد TXT/JSON/CSV" else "Import TXT", style = MaterialTheme.typography.labelMedium)
                }
                FilledTonalButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        if (clip.isNotBlank()) {
                            rawInput = clip
                            runParse(clip)
                        } else {
                            notice = if (ar) "الحافظة فارغة" else "Clipboard is empty"
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(if (ar) "لصق الروابط" else "Paste Links", style = MaterialTheme.typography.labelMedium)
                }
                if (items.isNotEmpty()) {
                    val ready = items.count { it.preflightStatus == PreflightStatus.READY && !it.isTrueDuplicate }
                    if (ready > 0) AssistChip(
                        enabled = !analyzing && !submitting,
                        onClick = { items = items.map { it.copy(selected = it.preflightStatus == PreflightStatus.READY && !it.isTrueDuplicate) } },
                        label = { Text(if (ar) "الجاهز دون تكرار ($ready)" else "Ready, unique ($ready)") }
                    )
                    val allSel = grouped.selectedCount == grouped.totalCount && grouped.totalCount > 0
                    FilterChip(
                        selected = allSel,
                        onClick = {
                            val next = !allSel
                            items = items.map { it.copy(selected = next) }
                        },
                        label = { Text(if (allSel) (if (ar) "إلغاء الكل" else "Clear All") else (if (ar) "تحديد الكل" else "Select All")) },
                    )
                    FilterChip(
                        selected = hideDuplicates,
                        onClick = { hideDuplicates = !hideDuplicates },
                        label = {
                            Text(
                                if (ar) "إخفاء المكرر (${grouped.duplicateCount})"
                                else "Hide Duplicates (${grouped.duplicateCount})"
                            )
                        },
                    )
                }
                FilterChip(
                    selected = skipServerCheck,
                    onClick = { skipServerCheck = !skipServerCheck },
                    label = { Text(if (ar) "تجاوز فحص الخادم" else "Skip Server Check") },
                )
                Button(
                    onClick = { if (analyzing) { analyzeJob?.cancel(); analyzing = false } else runAnalyze() },
                    enabled = !parsing && (items.isNotEmpty() || rawInput.isNotBlank()),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        if (analyzing) (if (ar) "إيقاف ($analyzedDone/$analyzeTotal)" else "Stop ($analyzedDone/$analyzeTotal)")
                        else (if (ar) "تحليل وفحص" else "Analyze"),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            // 3. Storage Organization & Optional Intelligence Toggles
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FolderButton(storageConfig.folder,ar){storageConfig=storageConfig.copy(folder=it)}
                FilterChip(
                    selected = storageConfig.useOrganizedFilename,
                    onClick = { storageConfig = storageConfig.copy(useOrganizedFilename = !storageConfig.useOrganizedFilename) },
                    label = { Text(if (storageConfig.useOrganizedFilename) (if (ar) "اسم منظم" else "Organized Name") else (if (ar) "الاسم الأصلي" else "Original Name")) },
                )
                FilterChip(
                    enabled = storageConfig.folder.isBlank(),
                    selected = storageConfig.createSeriesFolder,
                    onClick = { storageConfig = storageConfig.copy(createSeriesFolder = !storageConfig.createSeriesFolder) },
                    label = { Text(if (ar) "مجلد مسلسل" else "Series Folder") },
                )
                FilterChip(
                    enabled = storageConfig.folder.isBlank(),
                    selected = storageConfig.createSeasonFolder,
                    onClick = { storageConfig = storageConfig.copy(createSeasonFolder = !storageConfig.createSeasonFolder) },
                    label = { Text(if (ar) "مجلد موسم" else "Season Folder") },
                )
                FilterChip(
                    selected = enableMetadata,
                    onClick = { enableMetadata = !enableMetadata },
                    label = { Text(if (ar) "مطابقة Metadata (اختياري)" else "Metadata Lookup (Opt-in)") },
                )
                FilterChip(
                    selected = enableTrackProbe,
                    onClick = { enableTrackProbe = !enableTrackProbe },
                    label = { Text(if (ar) "فحص مسارات MKV/MP4" else "Probe MKV/MP4 Tracks") },
                )
            }

            // 4. Collapsible Raw Multi-Link Paste Box (supports ultra-long signed URLs!)
            AnimatedVisibility(visible = inputExpanded) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = rawInput,
                        onValueChange = { rawInput = it },
                        placeholder = {
                            Text(
                                if (ar) "ألصق عدة روابط (HTTP/HTTPS/CDN موقعة) أو نص مختلط أو JSON/CSV..."
                                else "Paste multiple URLs (HTTP/HTTPS/Signed CDN), mixed text, or JSON/CSV..."
                            )
                        },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        if (rawInput.isNotBlank()) {
                            TextButton(onClick = { rawInput = ""; items = emptyList(); metadataMap = emptyMap() }) {
                                Text(if (ar) "مسح" else "Clear")
                            }
                        }
                        FilledTonalButton(onClick = { runParse(rawInput) }, enabled = rawInput.isNotBlank() && !parsing) {
                            Text(if (ar) "استخراج وتجميع الروابط" else "Extract & Group Links")
                        }
                    }
                }
            }

            // 5. Status / Progress / Low Space Notice
            if (parsing || analyzing || submitting) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            }
            val spaceTight = !StorageOrganizer.hasEnoughSpace(availableBytes, grouped.knownSelectedBytes)
            if (spaceTight) {
                Surface(
                    color = palette.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Text(
                        if (ar) "تحذير المساحة: المطلوب ${Formatters.bytes(grouped.knownSelectedBytes)} والمتاح ${Formatters.bytes(availableBytes)}"
                        else "Low Storage Warning: Need ${Formatters.bytes(grouped.knownSelectedBytes)}, available ${Formatters.bytes(availableBytes)}",
                        color = palette.onErrorContainer,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            notice?.let { msg ->
                Text(
                    msg,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }

            // 6. Scrollable Grouped Series / Seasons / Standalone Library List
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (items.isEmpty() && !parsing) {
                    item {
                        GlassCard(layer, Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), padding = 20.dp) {
                            Text(
                                if (ar) "ألصق قائمة روابط أو استورد ملف TXT / JSON / CSV لتجميع المسلسلات والمواسم تلقائيًا وفحص الروابط قبل التنزيل."
                                else "Paste links or import a TXT / JSON / CSV file to automatically group series & seasons and inspect links before downloading.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Series & Anime / Donghua Groups
                items(grouped.seriesGroups, key = { "series_${it.groupKey}" }) { group ->
                    val isExpanded = group.groupKey in expandedSeries
                    SeriesGroupCard(
                        layer = layer,
                        group = group,
                        expanded = isExpanded,
                        expandedSeasons = expandedSeasons,
                        storageConfig = storageConfig,
                        ar = ar,
                        onToggleExpand = {
                            expandedSeries = if (isExpanded) expandedSeries - group.groupKey else expandedSeries + group.groupKey
                        },
                        onToggleSeasonExpand = { skey ->
                            expandedSeasons = if (skey in expandedSeasons) expandedSeasons - skey else expandedSeasons + skey
                        },
                        onToggleSeriesSelect = { next ->
                            val ids = group.seasons.flatMap { it.episodes }.map { it.id }.toSet()
                            items = items.map { if (it.id in ids) it.copy(selected = next) else it }
                        },
                        onToggleSeasonSelect = { season, next ->
                            val ids = season.episodes.map { it.id }.toSet()
                            items = items.map { if (it.id in ids) it.copy(selected = next) else it }
                        },
                        onToggleItemSelect = { itemId, next ->
                            items = items.map { if (it.id == itemId) it.copy(selected = next) else it }
                        },
                        onChangeResolution = { itemId, res ->
                            items = items.map {
                                if (it.id == itemId) it.copy(
                                    duplicateResolution = res,
                                    selected = res != DuplicateResolution.SKIP,
                                ) else it
                            }
                        },
                        onEditItem = { editingItem = it },
                    )
                }

                // Standalone Movies / Files / Archives / Documents
                if (grouped.standaloneItems.isNotEmpty()) {
                    item {
                        Text(
                            if (ar) "ملفات وأفلام مستقلة (${grouped.standaloneItems.size})"
                            else "Standalone Movies & Files (${grouped.standaloneItems.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.primary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    items(grouped.standaloneItems, key = { it.id }) { item ->
                        GlassCard(layer, Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), padding = 10.dp) {
                            BatchEpisodeRow(
                                item = item,
                                storageConfig = storageConfig,
                                ar = ar,
                                episodeTitleOverride = null,
                                onToggleSelect = { next ->
                                    items = items.map { if (it.id == item.id) it.copy(selected = next) else it }
                                },
                                onChangeResolution = { res ->
                                    items = items.map {
                                        if (it.id == item.id) it.copy(
                                            duplicateResolution = res,
                                            selected = res != DuplicateResolution.SKIP,
                                        ) else it
                                    }
                                },
                                onEdit = { editingItem = item },
                            )
                        }
                    }
                }
            }

            // 7. Docked Bottom Action Bar (Strict Separation: Import Only vs Download Selected vs Download All)
            Surface(
                color = palette.surfaceContainerHigh,
                tonalElevation = 4.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val summaryText = buildString {
                        if (ar) {
                            append("المحدد: ${grouped.selectedCount} / ${grouped.totalCount}")
                            if (grouped.knownSelectedBytes > 0L) append(" · ${Formatters.bytes(grouped.knownSelectedBytes)}")
                            if (grouped.unknownSelectedCount > 0) append(" (+${grouped.unknownSelectedCount} حجم غير معروف)")
                        } else {
                            append("Selected: ${grouped.selectedCount} / ${grouped.totalCount}")
                            if (grouped.knownSelectedBytes > 0L) append(" · ${Formatters.bytes(grouped.knownSelectedBytes)}")
                            if (grouped.unknownSelectedCount > 0) append(" (+${grouped.unknownSelectedCount} unknown)")
                        }
                    }
                    Text(summaryText, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = palette.onSurface)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { commitBatch(onlySelected = true, startImmediately = false) },
                            enabled = !submitting && !parsing && !analyzing && grouped.selectedCount > 0,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        ) {
                            Text(if (ar) "استيراد فقط" else "Import Only", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        FilledTonalButton(
                            onClick = { commitBatch(onlySelected = true, startImmediately = true) },
                            enabled = !submitting && !parsing && !analyzing && grouped.selectedCount > 0,
                            modifier = Modifier.weight(1.1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        ) {
                            Text(if (ar) "تنزيل المحدد" else "Download Selected", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Button(
                            onClick = { commitBatch(onlySelected = false, startImmediately = true) },
                            enabled = !submitting && !parsing && !analyzing && grouped.totalCount > 0,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        ) {
                            Text(if (ar) "تنزيل الكل" else "Download All", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    // Manual Item Edit Dialog (Filename, Series Title, Season, Episode, or Replace Expired URL)
    editingItem?.let { target ->
        var nameDraft by remember(target.id) { mutableStateOf(target.displayFilename(storageConfig)) }
        var seriesDraft by remember(target.id) { mutableStateOf(target.media.title) }
        var seasonDraft by remember(target.id) { mutableStateOf(target.media.season?.toString().orEmpty()) }
        var epDraft by remember(target.id) { mutableStateOf(target.media.episode?.toString().orEmpty()) }
        var urlDraft by remember(target.id) { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { editingItem = null },
            containerColor = palette.surfaceContainerHigh,
            title = { Text(if (ar) "تعديل بيانات الملف" else "Edit Item Details") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        label = { Text(if (ar) "اسم الملف" else "Filename") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = seriesDraft,
                        onValueChange = { seriesDraft = it },
                        label = { Text(if (ar) "اسم المسلسل / المجموعة" else "Series / Group Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = seasonDraft,
                            onValueChange = { seasonDraft = it.filter(Char::isDigit).take(2) },
                            label = { Text(if (ar) "الموسم" else "Season") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = epDraft,
                            onValueChange = { epDraft = it.filter(Char::isDigit).take(4) },
                            label = { Text(if (ar) "الحلقة" else "Episode") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OutlinedTextField(
                        value = urlDraft,
                        onValueChange = { urlDraft = it.trim() },
                        label = { Text(if (ar) "رابط بديل (اختياري لاستبدال رابط منتهٍ)" else "Replacement URL (optional)") },
                        placeholder = { Text(target.maskedUrl, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        if (ar) "الاسم الأصلي: ${target.resolvedFilename.originalFilename}"
                        else "Original: ${target.resolvedFilename.originalFilename}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val newTitle = seriesDraft.trim().ifBlank { target.media.title }
                    val newSeason = seasonDraft.toIntOrNull()
                    val newEp = epDraft.toIntOrNull()
                    val updated = target.copy(
                        rawUrl = urlDraft.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) } ?: target.rawUrl,
                        userEditedName = nameDraft.trim().ifBlank { null },
                        media = target.media.copy(
                            title = newTitle,
                            normalizedSeriesKey = MediaNameParser.normalizeKey(newTitle),
                            season = newSeason,
                            episode = newEp,
                        ),
                        preflightStatus = if (urlDraft.isNotBlank()) PreflightStatus.PENDING else target.preflightStatus,
                    )
                    items = DuplicateDetector.annotate(
                        items.map { if (it.id == target.id) updated else it },
                        existingRecords,
                    )
                    editingItem = null
                }) { Text(if (ar) "حفظ" else "Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingItem = null }) { Text(if (ar) "إلغاء" else "Cancel") }
            },
        )
    }
}

@Composable
private fun SeriesGroupCard(
    layer: Backdrop?,
    group: SeriesGroup,
    expanded: Boolean,
    expandedSeasons: Set<String>,
    storageConfig: StorageOrganizationConfig,
    ar: Boolean,
    onToggleExpand: () -> Unit,
    onToggleSeasonExpand: (String) -> Unit,
    onToggleSeriesSelect: (Boolean) -> Unit,
    onToggleSeasonSelect: (SeasonGroup, Boolean) -> Unit,
    onToggleItemSelect: (String, Boolean) -> Unit,
    onChangeResolution: (String, DuplicateResolution) -> Unit,
    onEditItem: (BatchImportItem) -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    GlassCard(layer, Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), padding = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onToggleExpand() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Checkbox(
                    checked = group.allSelected,
                    onCheckedChange = { onToggleSeriesSelect(it) },
                )
                if (com.abdallahaler.admglass.LocalThumbnails.current && !group.metadata?.posterUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = group.metadata?.posterUrl,
                        contentDescription = group.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(width = 48.dp, height = 66.dp).clip(RoundedCornerShape(10.dp)),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            group.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Surface(shape = CircleShape, color = palette.primaryContainer.copy(alpha = 0.7f)) {
                            Text(
                                if (ar) group.contentType.labelAr else group.contentType.labelEn,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                    val metaLine = buildString {
                        append(if (ar) "${group.seasons.size} موسم · ${group.totalEpisodes} حلقة" else "${group.seasons.size} season(s) · ${group.totalEpisodes} ep(s)")
                        if (group.knownTotalBytes > 0L) append(" · ${Formatters.bytes(group.knownTotalBytes)}")
                        if (group.unknownSizeCount > 0) append(if (ar) " (+${group.unknownSizeCount} غير معروف)" else " (+${group.unknownSizeCount} unknown)")
                        group.metadata?.releaseYear?.let { append(" · $it") }
                    }
                    Text(metaLine, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                    if (group.mergesIntoExistingGroup) {
                        Text(
                            if (ar) "سيُدمج تلقائيًا مع المجموعة الموجودة في التنزيلات"
                            else "Merges into existing series group in Downloads",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.tertiary,
                        )
                    }
                    if (!group.metadata?.genres.isNullOrEmpty()) {
                        Text(
                            group.metadata!!.genres.take(4).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(if (expanded) "▲" else "▼", color = palette.onSurfaceVariant)
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (season in group.seasons) {
                        val sKey = "${group.groupKey}#${season.seasonNumber}"
                        val sExpanded = sKey in expandedSeasons
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.surfaceContainerHighest.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { onToggleSeasonExpand(sKey) },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Checkbox(
                                        checked = season.allSelected,
                                        onCheckedChange = { onToggleSeasonSelect(season, it) },
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            "${season.label} (${Formatters.countFraction(season.selectedCount, season.episodes.size)})",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        val sInfo = buildString {
                                            if (season.knownTotalBytes > 0L) append(Formatters.bytes(season.knownTotalBytes))
                                            else append(if (ar) "الحجم غير معروف" else "Unknown size")
                                            if (season.knownTotalBytes > 0L && season.unknownSizeCount > 0) {
                                                append(" (+${season.unknownSizeCount})")
                                            }
                                        }
                                        Text(sInfo, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                                    }
                                    if (season.missingImportedEpisodes.isNotEmpty()) {
                                        Surface(shape = CircleShape, color = Color(0xFFF59E0B).copy(alpha = 0.22f)) {
                                            Text(
                                                if (ar) "فجوة: E${season.missingImportedEpisodes.take(3).joinToString(",")}"
                                                else "Gap: E${season.missingImportedEpisodes.take(3).joinToString(",")}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color(0xFFF59E0B),
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                    Text(if (sExpanded) "−" else "+", modifier = Modifier.padding(horizontal = 6.dp))
                                }

                                AnimatedVisibility(visible = sExpanded) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        for (ep in season.episodes) {
                                            val epTitle = group.metadata?.episodeTitles?.get(season.seasonNumber to (ep.media.episode ?: -1))
                                            BatchEpisodeRow(
                                                item = ep,
                                                storageConfig = storageConfig,
                                                ar = ar,
                                                episodeTitleOverride = epTitle,
                                                onToggleSelect = { onToggleItemSelect(ep.id, it) },
                                                onChangeResolution = { onChangeResolution(ep.id, it) },
                                                onEdit = { onEditItem(ep) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BatchEpisodeRow(
    item: BatchImportItem,
    storageConfig: StorageOrganizationConfig,
    ar: Boolean,
    episodeTitleOverride: String?,
    onToggleSelect: (Boolean) -> Unit,
    onChangeResolution: (DuplicateResolution) -> Unit,
    onEdit: () -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    var expandName by remember(item.id) { mutableStateOf(false) }
    val statusColor = when (item.preflightStatus) {
        PreflightStatus.READY -> Color(0xFF10B981)
        PreflightStatus.CHECKING -> palette.primary
        PreflightStatus.EXPIRED, PreflightStatus.AUTH_ERROR, PreflightStatus.NOT_FOUND, PreflightStatus.HTML_REJECTED, PreflightStatus.NETWORK_ERROR -> palette.error
        PreflightStatus.RATE_LIMITED -> Color(0xFFF59E0B)
        else -> palette.onSurfaceVariant
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.surface.copy(alpha = 0.55f))
            .border(1.dp, statusColor.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Checkbox(
            checked = item.selected,
            onCheckedChange = onToggleSelect,
            modifier = Modifier.size(32.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item.media.episodeCode?.let { code ->
                    Surface(shape = RoundedCornerShape(6.dp), color = palette.primary.copy(alpha = 0.16f)) {
                        Text(code, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = palette.primary, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                    }
                }
                Text(
                    Formatters.filenameLtr(item.displayFilename(storageConfig)),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (expandName) 6 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clickable { expandName = !expandName },
                )
            }
            if (!episodeTitleOverride.isNullOrBlank()) {
                Text(episodeTitleOverride, style = MaterialTheme.typography.labelSmall, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            // Technical tags (clearly labeled inferred vs verified!)
            val techTags = buildList {
                item.sizeBytes?.takeIf { it > 0L }?.let { add(Formatters.bytes(it)) } ?: add(if (ar) "حجم غير معروف" else "Unknown size")
                item.media.resolution?.let { add(it) }
                item.media.videoCodec?.let { add(it) }
                item.media.container?.uppercase()?.let { add(it) }
                if (item.media.languageLabels.isNotEmpty()) {
                    val label = item.media.languageLabels.joinToString("/")
                    add(if (ar) "$label (من الاسم)" else "$label (inferred)")
                }
                if (item.trackSummary.status == TrackVerificationStatus.VERIFIED_PRE_DOWNLOAD) {
                    val subs = item.trackSummary.subtitleTracks.mapNotNull { it.language }.distinct().joinToString(",")
                    val aud = item.trackSummary.audioTracks.mapNotNull { it.language }.distinct().joinToString(",")
                    add(if (ar) "مسارات متحققة: صوت[$aud] ترجمة[$subs]" else "Verified tracks: A[$aud] S[$subs]")
                }
            }
            Text(
                techTags.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = palette.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            // Status + Resume capability + Masked URL (tokens NEVER exposed raw!)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (ar) item.preflightStatus.labelAr else item.preflightStatus.labelEn,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = statusColor,
                )
                if (item.resumeCapability != ResumeCapability.UNKNOWN) {
                    Text(
                        "· " + if (ar) item.resumeCapability.labelAr else item.resumeCapability.labelEn,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (item.resumeCapability == ResumeCapability.CONFIRMED_206) Color(0xFF10B981) else palette.onSurfaceVariant,
                    )
                }
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text(
                    item.maskedUrl,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Duplicate / Quality Variant resolution controls
            if (item.duplicateStatus != DuplicateStatus.UNIQUE) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (ar) item.duplicateStatus.labelAr else item.duplicateStatus.labelEn,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (item.duplicateStatus == DuplicateStatus.DIFFERENT_QUALITY_VARIANT) palette.tertiary else Color(0xFFF59E0B),
                        fontWeight = FontWeight.SemiBold,
                    )
                    val choices = buildList {
                        add(DuplicateResolution.SKIP)
                        add(DuplicateResolution.KEEP_BOTH)
                        if (item.matchedExistingTaskId != null) add(DuplicateResolution.REFRESH_EXPIRED_LINK)
                    }
                    for (choice in choices) {
                        FilterChip(
                            selected = item.duplicateResolution == choice,
                            onClick = { onChangeResolution(choice) },
                            label = { Text(if (ar) choice.labelAr else choice.labelEn, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }
        }
        GlassIconButton(
            source = null,
            icon = AdmIcon.More,
            onClick = onEdit,
            buttonSize = 36.dp,
            iconSize = 18.dp,
            touchSize = 48.dp,
            contentDescription = if (ar) "خيارات العنصر" else "Item options",
            contentColor = palette.onSurfaceVariant,
        )
    }
}
