package com.abdallahaler.admglass.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.abdallahaler.admglass.R
import com.abdallahaler.admglass.db.Task
import com.abdallahaler.admglass.design.*
import com.abdallahaler.admglass.engine.EngineDescriptor
import com.abdallahaler.admglass.engine.EngineId
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.launch

/**
 * Progressive Disclosure Liquid Glass Download Sheet (ADM-007-C08):
 * - Clean main sheet showing only the active selections for Quality, Subtitles, and Engine.
 * - Dedicated Liquid Glass sub-sheets for Quality/Format Picker, Advanced Subtitle Selector
 *   (single/multi/all, search, Arabic-first, Original vs Auto, SRT/VTT/ASS, Sidecar vs Embed),
 *   and Compatible Engine Selector.
 * - 4 Download Modes: Video+Audio, Audio Only, Video Only, Subtitles Only (--skip-download).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartDownloadSheetV2(
    initialUrl: String,
    coord: DownloadCoordinator,
    layer: Backdrop?,
    engines: List<EngineDescriptor>,
    onDismiss: () -> Unit,
) {
    val ar = java.util.Locale.getDefault().language == "ar"
    val palette = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    var analysis by remember(initialUrl) { mutableStateOf<UrlAnalysis?>(null) }
    var existingTasks by remember(initialUrl) { mutableStateOf<List<Task>>(emptyList()) }
    var storageReport by remember(initialUrl) { mutableStateOf<Publisher.StorageSpaceReport?>(null) }
    var mode by remember(initialUrl) { mutableStateOf(MediaMode.VIDEO_AUDIO) }
    var selectedFormatId by remember(initialUrl) { mutableStateOf<String?>(null) }
    var folder by remember(initialUrl){mutableStateOf("")}
    var customName by remember(initialUrl) { mutableStateOf("") }
    var selectedEngineId by remember(initialUrl) { mutableStateOf<EngineId?>(null) } // null = Auto

    // Advanced Subtitle state
    var selectedSubLangs by remember(initialUrl) { mutableStateOf(setOf<String>()) }
    var subFormat by remember(initialUrl) { mutableStateOf("srt") }
    var embedSubs by remember(initialUrl) { mutableStateOf(false) }

    // Progressive Disclosure sub-sheets
    var showQualitySheet by remember { mutableStateOf(false) }
    var showSubtitleSheet by remember { mutableStateOf(false) }
    var showEngineSheet by remember { mutableStateOf(false) }

    LaunchedEffect(initialUrl) {
        analysis = null
        kotlinx.coroutines.coroutineScope {
            val dupJob = launch { existingTasks = coord.findExisting(initialUrl) }
            val storeJob = launch { storageReport = runCatching { coord.inspectStorage() }.getOrNull() }
            val res = coord.analyzeUrl(initialUrl)
            analysis = res
            when (res) {
                is UrlAnalysis.Media -> {
                    customName = res.info.title
                    // Prefer Arabic subtitle by default if available
                    val arSub = res.info.subtitles.firstOrNull { it.code.startsWith("ar", ignoreCase = true) }
                    if (arSub != null) selectedSubLangs = setOf(arSub.code)
                }
                is UrlAnalysis.Direct -> {
                    customName = res.info?.name ?: res.route.suggestedName.orEmpty()
                }
                else -> {}
            }
            dupJob.join()
            storeJob.join()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceContainerHigh,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (ar) "تحليل وتنزيل" else "Analyze & Download",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            // Duplicate Resolution Banner
            if (existingTasks.isNotEmpty()) {
                GlassCard(layer, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), padding = 10.dp) {
                    Text(
                        if (ar) "هذا الرابط موجود مسبقًا (${existingTasks.size}). سيتم حفظ النسخة الجديدة باسم مميز تلقائيًا."
                        else "Link already in queue (${existingTasks.size}). New download will be auto-numbered.",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.primary,
                    )
                }
            }

            when (val a = analysis) {
                null -> {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                            Text(if (ar) "جاري تحليل الرابط..." else "Analyzing link...")
                        }
                        FilledTonalButton(
                            onClick = {
                                scope.launch {
                                    coord.enqueueBatch(initialUrl, autoStart = true)
                                    onDismiss()
                                }
                            },
                        ) {
                            GlassIcon(AdmIcon.Downloads, size = 16.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(if (ar) "تنزيل فوري (أفضل جودة)" else "Quick Download (Best)")
                        }
                    }
                }
                is UrlAnalysis.Error -> {
                    val tr = ErrorTranslator.translate(a.message, ar)
                    GlassCard(layer, Modifier.fillMaxWidth(), padding = 14.dp) {
                        Text(tr.userMessage, color = palette.error)
                    }
                    GlassButton(layer, onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.cancel))
                    }
                }
                is UrlAnalysis.Direct -> {
                    val info = a.info
                    FolderButton(folder,ar){folder=it}
                    StorageHealthBanner(storageReport, expectedBytes = info?.size, ar = ar, layer = layer)
                    OutlinedTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        label = { Text(if (ar) "اسم الملف" else "File Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                    )
                    GlassCard(layer, Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), padding = 12.dp) {
                        Text(a.route.platform, style = MaterialTheme.typography.labelMedium, color = palette.primary)
                        Text(
                            info?.size?.let { Formatters.bytes(it) } ?: (if (ar) "حجم غير محدد من الخادم" else "Size unknown from server"),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            if (info?.resumable == true) (if (ar) "يدعم الاستكمال متعدد الاتصالات" else "Supports multi-connection resume")
                            else (if (ar) "اتصال واحد (الخادم لا يعلن عن Range)" else "Single connection"),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onSurfaceVariant,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassButton(
                            layer,
                            onClick = {
                                scope.launch {
                                    coord.enqueueDirect(a.route.resolvedUrl, autoStart = true, folder=folder, customName = customName.takeIf { it.isNotBlank() }, knownSize = info?.size)
                                    onDismiss()
                                }
                            },
                            modifier = Modifier.weight(1f),
                            tint = palette.primary,
                            contentColor = palette.onPrimary,
                        ) { Text(if (ar) "تنزيل الآن" else "Download Now", fontWeight = FontWeight.Bold) }
                        GlassButton(
                            layer,
                            onClick = {
                                scope.launch {
                                    coord.enqueueDirect(a.route.resolvedUrl, autoStart = false, folder=folder, customName = customName.takeIf { it.isNotBlank() }, knownSize = info?.size)
                                    onDismiss()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(if (ar) "إضافة للانتظار" else "Add to Queue") }
                    }
                }
                is UrlAnalysis.Media -> {
                    val info = a.info
                    val availableModes = remember(info) {
                        buildList {
                            if (info.formats.any { it.mode == MediaMode.VIDEO_AUDIO }) add(MediaMode.VIDEO_AUDIO to (if (ar) "فيديو وصوت" else "Video + Audio"))
                            if (info.formats.any { it.mode == MediaMode.AUDIO_ONLY }) add(MediaMode.AUDIO_ONLY to (if (ar) "صوت فقط" else "Audio Only"))
                            if (info.formats.any { it.mode == MediaMode.VIDEO_ONLY }) add(MediaMode.VIDEO_ONLY to (if (ar) "فيديو فقط" else "Video Only"))
                            if (info.subtitles.isNotEmpty()) add(MediaMode.SUBTITLES_ONLY to (if (ar) "ترجمة فقط" else "Subtitles Only"))
                        }
                    }
                    LaunchedEffect(availableModes) {
                        if (availableModes.isNotEmpty() && availableModes.none { it.first == mode }) {
                            mode = availableModes.first().first
                        }
                    }
                    val modeFormats = remember(info, mode) {
                        if (mode == MediaMode.SUBTITLES_ONLY) emptyList()
                        else info.formats.filter { it.mode == mode }
                    }
                    val chosen = modeFormats.firstOrNull { it.id == selectedFormatId } ?: modeFormats.firstOrNull()

                    // Header: Thumbnail + Title + Platform + Duration
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (com.abdallahaler.admglass.LocalThumbnails.current && !info.thumbnail.isNullOrBlank()) {
                            AsyncImage(
                                model = info.thumbnail,
                                contentDescription = info.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(width = 96.dp, height = 64.dp).clip(RoundedCornerShape(14.dp)),
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(info.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(info.platform, info.uploader, info.durationSec?.let { Formatters.eta(it) }).joinToString(" • "),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // Editable filename
                    FolderButton(folder,ar){folder=it}
                    StorageHealthBanner(storageReport, expectedBytes = chosen?.sizeBytes, ar = ar, layer = layer)
                    val freeForFit = (storageReport?.destinationFreeBytes?.takeIf { it >= 0L } ?: storageReport?.tempFreeBytes?.takeIf { it >= 0L })
                    val needForFit = chosen?.sizeBytes?.takeIf { it > 0L }
                    if (freeForFit != null && needForFit != null && needForFit > freeForFit) {
                        val suggested = remember(modeFormats, freeForFit) { suggestBestFittingFormat(modeFormats, freeForFit) }
                        if (suggested != null && suggested.id != chosen.id) {
                            AssistChip(
                                onClick = { selectedFormatId = suggested.id },
                                label = {
                                    val sz = suggested.sizeBytes?.let { Formatters.bytes(it) }.orEmpty()
                                    Text(
                                        if (ar) "اقتراح ذكي للمساحة المتاحة: ${suggested.label} ($sz)"
                                        else "Best fit for free space: ${suggested.label} ($sz)",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        label = { Text(if (ar) "اسم الملف" else "File Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                    )

                    // Download Modes — ONLY show tabs that have real available streams/subtitles!
                    if (availableModes.size > 1) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            availableModes.forEach { (m, label) ->
                                FilterChip(
                                    selected = mode == m,
                                    onClick = {
                                        mode = m
                                        selectedFormatId = null
                                    },
                                    label = { Text(label) },
                                    modifier = Modifier.springPopSelection(mode == m),
                                )
                            }
                        }
                    }

                    // Inline quick-select chips for top real available qualities (Seal/YTDLnis pattern)
                    if (mode != MediaMode.SUBTITLES_ONLY && modeFormats.size > 1) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            modeFormats.take(6).forEach { fmt ->
                                val isSel = fmt.id == chosen?.id
                                val shortTag = when {
                                    fmt.height != null -> "${fmt.height}p"
                                    else -> fmt.label.substringBefore("•").trim()
                                }
                                val sz = MediaSizeResolver.formatSize(fmt.sizeBytes, fmt.sizeIsApproximate, ar)
                                FilterChip(
                                    selected = isSel,
                                    onClick = { selectedFormatId = fmt.id },
                                    label = {
                                        Text(
                                            if (fmt.sizeBytes != null && fmt.sizeBytes > 0L) "$shortTag · $sz" else shortTag,
                                            maxLines = 1,
                                        )
                                    },
                                    modifier = Modifier.springPopSelection(isSel),
                                )
                            }
                        }
                    }

                    // Progressive Disclosure Row 1: Quality & Format (hidden in Subtitles-Only mode)
                    if (mode != MediaMode.SUBTITLES_ONLY && chosen != null) {
                        val sizeText = MediaSizeResolver.formatSize(chosen.sizeBytes, chosen.sizeIsApproximate, ar)
                        DisclosureRow(
                            layer = layer,
                            icon = AdmIcon.Play,
                            title = if (ar) "الجودة والصيغة" else "Quality & Format",
                            summary = "${formatOptionTitle(chosen)} • $sizeText",
                            onClick = { showQualitySheet = true },
                        )
                    }

                    // Progressive Disclosure Row 2: Advanced Subtitles
                    val subSummary = when {
                        !info.subtitlesChecked -> if (ar) "تعذر التحقق من الترجمات" else "Could not verify subtitles"
                        info.subtitles.isEmpty() -> if (ar) "لا توجد ترجمات متاحة" else "No subtitles available"
                        selectedSubLangs.isEmpty() -> if (ar) "بدون ترجمة (${info.subtitles.size} متاحة)" else "None (${info.subtitles.size} available)"
                        else -> "${selectedSubLangs.joinToString(", ").uppercase()} • ${subFormat.uppercase()}" +
                            if (embedSubs && mode != MediaMode.SUBTITLES_ONLY) (if (ar) " • مدمجة" else " • Embedded") else ""
                    }
                    DisclosureRow(
                        layer = layer,
                        icon = AdmIcon.Link,
                        title = if (ar) "الترجمة" else "Subtitles",
                        summary = subSummary,
                        onClick = { showSubtitleSheet = true },
                    )

                    // Progressive Disclosure Row 3: Engine / Package Selector
                    val engName = selectedEngineId?.let { id -> engines.firstOrNull { it.id == id }?.name }
                        ?: (if (ar) "تلقائي (${a.usedEngine.name})" else "Automatic (${a.usedEngine.name})")
                    DisclosureRow(
                        layer = layer,
                        icon = AdmIcon.Settings,
                        title = if (ar) "المحرك والحزم" else "Engine & Packages",
                        summary = engName,
                        onClick = { showEngineSheet = true },
                    )

                    // Build final MediaFormatOption with subtitle directives
                    fun buildFinalOption(): MediaFormatOption? {
                        val langSpec = selectedSubLangs.joinToString(",").ifBlank { "ar,en" }
                        if (mode == MediaMode.SUBTITLES_ONLY) {
                            return MediaFormatOption(
                                id = "subs_only",
                                label = if (ar) "ترجمة فقط ($langSpec)" else "Subtitles ($langSpec)",
                                ext = subFormat,
                                height = null,
                                fps = null,
                                vcodec = null,
                                acodec = null,
                                sizeBytes = null,
                                mode = MediaMode.SUBTITLES_ONLY,
                                selector = "subs:$langSpec:$subFormat",
                            )
                        }
                        val base = chosen ?: return null
                        if (selectedSubLangs.isEmpty()) return base
                        val suffix = "|subs=$langSpec:$subFormat" + if (embedSubs) ":embed" else ""
                        return base.copy(selector = base.selector + suffix, directStreamUrl = null)
                    }

                    // Bottom Action Buttons (guaranteed visible & never overlapping options)
                    val canStart = if (mode == MediaMode.SUBTITLES_ONLY) {
                        info.subtitles.isNotEmpty() && selectedSubLangs.isNotEmpty()
                    } else chosen != null

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassButton(
                            layer,
                            enabled = canStart,
                            onClick = {
                                val opt = buildFinalOption() ?: return@GlassButton
                                scope.launch {
                                    coord.enqueueMedia(info, opt, selectedSubLangs.isNotEmpty(), autoStart = true, folder=folder, customName = customName.takeIf { it.isNotBlank() })
                                    onDismiss()
                                }
                            },
                            modifier = Modifier.weight(1f),
                            tint = palette.primary,
                            contentColor = palette.onPrimary,
                        ) {
                            GlassIcon(AdmIcon.Downloads, size = 18.dp, tint = palette.onPrimary)
                            Text(if (ar) "تنزيل الآن" else "Download Now", fontWeight = FontWeight.Bold)
                        }
                        GlassButton(
                            layer,
                            enabled = canStart,
                            onClick = {
                                val opt = buildFinalOption() ?: return@GlassButton
                                scope.launch {
                                    coord.enqueueMedia(info, opt, selectedSubLangs.isNotEmpty(), autoStart = false, folder=folder, customName = customName.takeIf { it.isNotBlank() })
                                    onDismiss()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(if (ar) "إضافة للانتظار" else "Add to Queue") }
                    }

                    // Sub-sheet 1: Dedicated Quality & Format Picker
                    if (showQualitySheet) {
                        ModalBottomSheet(onDismissRequest = { showQualitySheet = false }, containerColor = palette.surfaceContainerHigh) {
                            Column(
                                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 24.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(if (ar) "اختيار الجودة والصيغة" else "Select Quality & Format", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(modeFormats, key = { it.id }) { fmt ->
                                        val isSel = fmt.id == chosen?.id
                                        val needsMerge = fmt.requiresMerge || (fmt.mode == MediaMode.VIDEO_AUDIO && fmt.directStreamUrl == null && fmt.acodec == null)
                                        val sizeStr = fmt.sizeBytes?.takeIf { it > 0 }?.let { Formatters.bytes(it) }
                                            ?: (if (ar) "حجم غير محدد" else "Size unknown")
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .elasticPress()
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(if (isSel) palette.primaryContainer.copy(alpha = 0.35f) else palette.surfaceContainer)
                                                .border(if (isSel) 1.5.dp else 0.5.dp, if (isSel) palette.primary else palette.outlineVariant, RoundedCornerShape(16.dp))
                                                .clickable {
                                                    selectedFormatId = fmt.id
                                                    showQualitySheet = false
                                                }
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(
                                                    "${fmt.label} • ${fmt.ext.uppercase()}" + (fmt.fps?.takeIf { it > 30 }?.let { " • ${it}fps" } ?: ""),
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                                val details = buildList {
                                                    fmt.vcodec?.takeIf { it != "none" }?.let { add(it.substringBefore('.')) }
                                                    fmt.acodec?.takeIf { it != "none" }?.let { add(it.substringBefore('.')) }
                                                    if (needsMerge) add(if (ar) "يتطلب دمج الصوت والفيديو" else "Requires audio+video merge")
                                                }.joinToString(" • ")
                                                if (details.isNotBlank()) {
                                                    Text(details, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                                                }
                                            }
                                            Text(sizeStr, style = MaterialTheme.typography.labelMedium, color = palette.primary, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Sub-sheet 2: Advanced Subtitle Selector
                    if (showSubtitleSheet) {
                        var subQuery by remember { mutableStateOf("") }
                        val sortedSubs = remember(info.subtitles, subQuery) {
                            info.subtitles
                                .filter { subQuery.isBlank() || it.name.contains(subQuery, true) || it.code.contains(subQuery, true) }
                                .sortedWith(
                                    compareByDescending<SubtitleTrack> { it.code.startsWith("ar", ignoreCase = true) }
                                        .thenBy { it.isAutoGenerated }
                                        .thenBy { it.name }
                                )
                        }
                        ModalBottomSheet(onDismissRequest = { showSubtitleSheet = false }, containerColor = palette.surfaceContainerHigh) {
                            Column(
                                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 24.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (ar) "اختيار الترجمة المتقدم" else "Advanced Subtitle Selector", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    if (info.subtitles.isNotEmpty()) {
                                        val allSel = selectedSubLangs.size == info.subtitles.size
                                        TextButton(onClick = {
                                            selectedSubLangs = if (allSel) emptySet() else info.subtitles.map { it.code }.toSet()
                                        }) {
                                            Text(if (allSel) (if (ar) "إلغاء الكل" else "Clear") else (if (ar) "تحديد الكل" else "Select All"))
                                        }
                                    }
                                }

                                if (!info.subtitlesChecked) {
                                    Text(if (ar) "تعذر التحقق من الترجمات لهذا الرابط." else "Could not verify subtitles for this link.", color = palette.error)
                                } else if (info.subtitles.isEmpty()) {
                                    Text(if (ar) "لا توجد ترجمات متاحة لهذا الفيديو." else "No subtitles available for this video.", color = palette.onSurfaceVariant)
                                } else {
                                    OutlinedTextField(
                                        value = subQuery,
                                        onValueChange = { subQuery = it },
                                        singleLine = true,
                                        placeholder = { Text(if (ar) "ابحث عن لغة (مثلاً العربية، English)..." else "Search language...") },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(16.dp),
                                    )
                                    // Format selector (SRT / VTT / ASS) + Embed toggle
                                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf("srt", "vtt", "ass").forEach { f ->
                                            FilterChip(
                                                selected = subFormat == f,
                                                onClick = { subFormat = f },
                                                label = { Text(f.uppercase()) },
                                                modifier = Modifier.springPopSelection(subFormat == f),
                                            )
                                        }
                                        if (mode != MediaMode.SUBTITLES_ONLY) {
                                            FilterChip(
                                                selected = embedSubs,
                                                onClick = { embedSubs = !embedSubs },
                                                label = { Text(if (ar) "دمج داخل الفيديو" else "Embed in Video") },
                                                modifier = Modifier.springPopSelection(embedSubs),
                                            )
                                        }
                                    }
                                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        items(sortedSubs, key = { "${it.code}_${it.isAutoGenerated}" }) { track ->
                                            val isSel = track.code in selectedSubLangs
                                            val badge = when {
                                                track.isTranslated -> if (ar) "مترجمة آليًا" else "Translated"
                                                track.isAutoGenerated -> if (ar) "تلقائية" else "Auto"
                                                else -> if (ar) "أصلية" else "Original"
                                            }
                                            Row(
                                                Modifier.fillMaxWidth()
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(if (isSel) palette.primaryContainer.copy(alpha = 0.28f) else palette.surfaceContainer)
                                                    .clickable {
                                                        selectedSubLangs = if (isSel) selectedSubLangs - track.code else selectedSubLangs + track.code
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Checkbox(
                                                    checked = isSel,
                                                    onCheckedChange = { c ->
                                                        selectedSubLangs = if (c) selectedSubLangs + track.code else selectedSubLangs - track.code
                                                    },
                                                    modifier = Modifier.springPopSelection(isSel),
                                                )
                                                Column(Modifier.weight(1f)) {
                                                    Text("${track.name} (${track.code})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                                    Text("$badge • ${track.format.uppercase()}", style = MaterialTheme.typography.labelSmall, color = palette.primary)
                                                }
                                            }
                                        }
                                    }
                                }
                                GlassButton(layer, onClick = { showSubtitleSheet = false }, modifier = Modifier.fillMaxWidth(), tint = palette.primary, contentColor = palette.onPrimary) {
                                    Text(if (ar) "تأكيد" else "Done", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // Sub-sheet 3: Compatible Engine & Packages Selector
                    if (showEngineSheet) {
                        val compatible = engines.filter { it.enabled && it.id != EngineId.ZAJIL_HTTP }
                        ModalBottomSheet(onDismissRequest = { showEngineSheet = false }, containerColor = palette.surfaceContainerHigh) {
                            Column(
                                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 24.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(if (ar) "اختيار المحرك" else "Select Engine", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                DisclosureRow(
                                    layer = layer,
                                    icon = AdmIcon.Check,
                                    title = if (ar) "تلقائي (موصى به)" else "Automatic (Recommended)",
                                    summary = if (ar) "يختار أسرع محرك متوافق مع انتقال تلقائي عند الفشل" else "Picks fastest compatible engine with automatic fallback",
                                    highlighted = selectedEngineId == null,
                                    onClick = { selectedEngineId = null; showEngineSheet = false },
                                )
                                compatible.forEach { eng ->
                                    DisclosureRow(
                                        layer = layer,
                                        icon = AdmIcon.Settings,
                                        title = "${eng.name} (${eng.version})",
                                        summary = "${eng.license} • ${eng.supportedPlatforms.take(3).joinToString(", ")}",
                                        highlighted = selectedEngineId == eng.id,
                                        onClick = { selectedEngineId = eng.id; showEngineSheet = false },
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

@Composable
private fun DisclosureRow(
    layer: Backdrop?,
    icon: AdmIcon,
    title: String,
    summary: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    GlassCard(
        source = layer,
        modifier = Modifier
            .fillMaxWidth()
            .elasticPress(hapticOnPress = true)
            .then(if (highlighted) Modifier.border(1.5.dp, palette.primary, RoundedCornerShape(18.dp)) else Modifier)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        padding = 12.dp,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(palette.primaryContainer.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                GlassIcon(icon, size = 18.dp, tint = palette.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(summary, style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            GlassIcon(AdmIcon.Open, size = 16.dp, tint = palette.onSurfaceVariant)
        }
    }
}

@Composable
private fun StorageHealthBanner(
    report: Publisher.StorageSpaceReport?,
    expectedBytes: Long?,
    ar: Boolean,
    layer: Backdrop?,
) {
    if (report == null) return
    val palette = MaterialTheme.colorScheme
    val destFree = report.destinationFreeBytes?.takeIf { it >= 0L }
    val tempFree = report.tempFreeBytes.takeIf { it >= 0L }
    val effectiveFree = destFree ?: tempFree
    val need = expectedBytes?.takeIf { it > 0L }
    val lowSpace = need != null && effectiveFree != null && need > effectiveFree
    if (!report.safRevoked && !lowSpace && effectiveFree == null) return

    GlassCard(
        source = layer,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        padding = 10.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            effectiveFree?.let { free ->
                val label = if (destFree != null) {
                    if (ar) "المساحة المتاحة بوجهة الحفظ: ${Formatters.bytes(free)}" else "Destination free space: ${Formatters.bytes(free)}"
                } else {
                    if (ar) "المساحة المتاحة مؤقتًا: ${Formatters.bytes(free)}" else "Available storage: ${Formatters.bytes(free)}"
                }
                Text(label, style = MaterialTheme.typography.labelSmall, color = if (lowSpace) palette.error else palette.onSurfaceVariant)
            }
            if (lowSpace && need != null && effectiveFree != null) {
                Text(
                    if (ar) "⚠ مساحة التخزين غير كافية: المطلوب ${Formatters.bytes(need)} والمتاح ${Formatters.bytes(effectiveFree)}."
                    else "⚠ Low storage space: needs ${Formatters.bytes(need)}, available ${Formatters.bytes(effectiveFree)}.",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.error,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (report.safRevoked) {
                Text(
                    if (ar) "⚠ أُلغيت صلاحية مجلد الحفظ (SAF). أعد اختيار المجلد من الإعدادات دون حذف التنزيلات."
                    else "⚠ SAF folder permission revoked. Re-pick the save folder in Settings without deleting tasks.",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.error,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

internal fun formatOptionTitle(fmt: MediaFormatOption): String = buildString {
    append(fmt.label)
    val extUp = fmt.ext.uppercase()
    if (extUp.isNotBlank() && !fmt.label.contains(extUp, ignoreCase = true)) {
        append(" • ")
        append(extUp)
    }
    val fps = fmt.fps
    if (fps != null && fps > 30 && !fmt.label.contains("${fps}fps", ignoreCase = true)) {
        append(" • ")
        append("${fps}fps")
    }
}

/**
 * Pure-JVM storage-aware format picker (ADM-032-C33 Ultra):
 * Picks the highest-resolution (or largest-bitrate) format whose size fits comfortably inside
 * [availableBytes] × [safetyRatio] (default 85% leaving room for temp/mux overhead).
 */
internal fun suggestBestFittingFormat(
    formats: List<MediaFormatOption>,
    availableBytes: Long,
    safetyRatio: Double = 0.85,
): MediaFormatOption? {
    if (availableBytes <= 0L) return null
    val budget = (availableBytes.toDouble() * safetyRatio.coerceIn(0.5, 0.98)).toLong()
    val fitting = formats.filter { it.sizeBytes != null && it.sizeBytes > 0L && it.sizeBytes <= budget }
    if (fitting.isEmpty()) return null
    val videoAudio = fitting.filter { it.mode == MediaMode.VIDEO_AUDIO }
    val pool = videoAudio.ifEmpty { fitting }
    return pool.maxWithOrNull(compareBy<MediaFormatOption>({ it.height ?: 0 }, { it.sizeBytes ?: 0L }))
}

