package com.abdallahaler.admglass.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.abdallahaler.admglass.db.QueueDao
import com.abdallahaler.admglass.design.*
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Rich per-video download specification (P0-A):
 * Separates playlist defaults from per-item user overrides and carries real format/subtitle choices.
 */
data class PlaylistDownloadSpec(
    val itemId: String,
    val item: PlaylistVideoItem,
    val platform: String,
    val mode: MediaMode = MediaMode.VIDEO_AUDIO,
    val formatSelector: String,
    val formatLabel: String,
    val containerExt: String = "mp4",
    val selectedSubLangs: Set<String> = emptySet(),
    val subFormat: String = "srt",
    val embedSubs: Boolean = false,
    val customFilename: String? = null,
    val autoStart: Boolean = true,
) {
    val downloadSubtitles: Boolean get() = selectedSubLangs.isNotEmpty() || mode == MediaMode.SUBTITLES_ONLY
}

internal data class QualityPreset(
    val id: String,
    val labelEn: String,
    val labelAr: String,
    val selector: String,
    val ext: String,
    val mode: MediaMode,
)

internal val PLAYLIST_HONEST_PRESETS = listOf(
    QualityPreset("best", "Best Available", "أفضل جودة متاحة", "bv*+ba/b", "mp4", MediaMode.VIDEO_AUDIO),
    QualityPreset("audio", "Audio Only (Best)", "صوت فقط (الأصل)", "audio:m4a", "m4a", MediaMode.AUDIO_ONLY),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistExplorerSheet(
    layer: Backdrop?,
    playlistUrl: String,
    dao: QueueDao? = null,
    coord: DownloadCoordinator? = null,
    onDismiss: () -> Unit,
    onEnqueue: (List<PlaylistDownloadSpec>) -> Unit,
    onEnqueueSingle: (PlaylistDownloadSpec) -> Unit = { onEnqueue(listOf(it)) },
) {
    val ar = java.util.Locale.getDefault().language == "ar"
    val palette = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    var loading by remember(playlistUrl) { mutableStateOf(true) }
    var loadingMore by remember(playlistUrl) { mutableStateOf(false) }
    var errorMsg by remember(playlistUrl) { mutableStateOf<String?>(null) }
    var analysis by remember(playlistUrl) { mutableStateOf<PlaylistAnalysis?>(null) }
    var selectedIds by remember(playlistUrl) { mutableStateOf(setOf<String>()) }
    var globalPreset by remember { mutableStateOf(PLAYLIST_HONEST_PRESETS.first()) }
    var globalSubLangs by remember { mutableStateOf(setOf<String>()) }
    var perItemOverrides by remember(playlistUrl) { mutableStateOf(mapOf<String, PlaylistDownloadSpec>()) }
    var queuedSingleIds by remember(playlistUrl) { mutableStateOf(setOf<String>()) }
    var editingItem by remember(playlistUrl) { mutableStateOf<PlaylistVideoItem?>(null) }
    var query by remember { mutableStateOf("") }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    fun load(forceRefresh: Boolean) {
        activeJob?.cancel()
        activeJob = scope.launch {
            loading = true
            errorMsg = null
            PlaylistExtractor.extractFirstPage(playlistUrl, dao = dao, forceRefresh = forceRefresh)
                .onSuccess { res ->
                    analysis = res
                    selectedIds = res.items.map { it.itemId }.toSet()
                }
                .onFailure { err ->
                    errorMsg = ErrorTranslator.translate(err.message ?: "Failed to load playlist", ar).userMessage
                }
            loading = false
        }
    }

    LaunchedEffect(playlistUrl) { load(forceRefresh = false) }
    DisposableEffect(Unit) { onDispose { activeJob?.cancel() } }

    fun defaultSpecFor(item: PlaylistVideoItem, platform: String): PlaylistDownloadSpec =
        PlaylistDownloadSpec(
            itemId = item.itemId,
            item = item,
            platform = platform,
            mode = globalPreset.mode,
            formatSelector = globalPreset.selector,
            formatLabel = if (ar) globalPreset.labelAr else globalPreset.labelEn,
            containerExt = globalPreset.ext,
            selectedSubLangs = globalSubLangs,
        )

    ModalBottomSheet(
        onDismissRequest = {
            activeJob?.cancel()
            onDismiss()
        },
        containerColor = palette.surfaceContainerHigh,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        analysis?.title ?: (if (ar) "مستكشف قائمة التشغيل" else "Playlist Explorer"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    analysis?.let { a ->
                        val loadedLabel = if (a.isComplete) {
                            if (ar) "${a.items.size} فيديو" else "${a.items.size} videos"
                        } else {
                            if (ar) "تم تحميل ${a.items.size} (يوجد المزيد)" else "Loaded ${a.items.size} (more available)"
                        }
                        Text(
                            "${a.platform} • $loadedLabel" + (a.author?.let { " • $it" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (analysis != null) {
                        GlassIconButton(
                            source = layer,
                            icon = AdmIcon.Retry,
                            onClick = { load(forceRefresh = true) },
                            buttonSize = 36.dp,
                            iconSize = 16.dp,
                        )
                        val allSelected = selectedIds.size == analysis!!.items.size
                        TextButton(onClick = {
                            selectedIds = if (allSelected) emptySet() else analysis!!.items.map { it.itemId }.toSet()
                        }) {
                            Text(
                                if (allSelected) (if (ar) "إلغاء الكل" else "Clear")
                                else (if (ar) "تحديد المحمّل" else "Select Loaded")
                            )
                        }
                    }
                }
            }

            if (loading && analysis == null) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text(if (ar) "جاري استخراج أول صفحة من قائمة التشغيل..." else "Streaming first page of playlist...")
                    }
                    TextButton(onClick = { activeJob?.cancel(); onDismiss() }) {
                        Text(if (ar) "إلغاء التحليل" else "Cancel Analysis")
                    }
                }
            } else if (errorMsg != null && analysis == null) {
                GlassCard(layer, Modifier.fillMaxWidth(), padding = 14.dp) {
                    Text(errorMsg!!, color = palette.error, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = { load(forceRefresh = true) }) {
                        Text(if (ar) "إعادة المحاولة" else "Retry")
                    }
                }
            } else {
                val curAnalysis = analysis!!
                val items = curAnalysis.items
                val filtered = if (query.isBlank()) items else items.filter {
                    it.title.contains(query, ignoreCase = true)
                }

                // Honest global default policy (no fake 1080p/720p/480p before inspecting each video)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PLAYLIST_HONEST_PRESETS.forEach { preset ->
                            val sel = globalPreset.id == preset.id
                            FilterChip(
                                selected = sel,
                                onClick = { globalPreset = preset },
                                label = { Text(if (ar) preset.labelAr else preset.labelEn) },
                                modifier = Modifier.springPopSelection(sel),
                            )
                        }
                    }
                    Text(
                        if (ar) "اضغط على أي فيديو لفحص جوداته وأحجامه الحقيقية المتاحة"
                        else "Tap any item to inspect its real available qualities & sizes",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.onSurfaceVariant,
                    )
                }

                // Search + Default Arabic Subtitles toggle
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text(if (ar) "بحث داخل القائمة..." else "Filter playlist...") },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                    )
                    FilterChip(
                        selected = "ar" in globalSubLangs,
                        onClick = {
                            globalSubLangs = if ("ar" in globalSubLangs) globalSubLangs - "ar" else globalSubLangs + "ar"
                        },
                        label = { Text(if (ar) "ترجمة AR" else "AR Subs") },
                        modifier = Modifier.springPopSelection("ar" in globalSubLangs),
                    )
                }

                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(filtered, key = { _, it -> it.itemId }) { idx, item ->
                        val isSel = item.itemId in selectedIds
                        val override = perItemOverrides[item.itemId]
                        val isQueuedSingle = item.itemId in queuedSingleIds
                        val effectiveSpec = override ?: defaultSpecFor(item, curAnalysis.platform)

                        Row(
                            Modifier
                                .fillMaxWidth()
                                .staggeredGlassEnter(idx)
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    if (isSel) palette.primaryContainer.copy(alpha = 0.25f)
                                    else palette.surfaceContainer.copy(alpha = 0.72f)
                                )
                                .border(
                                    width = if (override != null) 1.5.dp else if (isSel) 1.dp else 0.5.dp,
                                    color = if (override != null) palette.tertiary else if (isSel) palette.primary else palette.outlineVariant,
                                    shape = RoundedCornerShape(16.dp),
                                )
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // 1. Independent Checkbox (>= 48dp touch target)
                            Box(
                                Modifier.size(48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Checkbox(
                                    checked = isSel,
                                    onCheckedChange = { c ->
                                        selectedIds = if (c) selectedIds + item.itemId else selectedIds - item.itemId
                                    },
                                    modifier = Modifier.springPopSelection(isSel),
                                )
                            }

                            // 2. Thumbnail + Title + Honest Quality/Subtitle Summary (tapping opens per-video editor)
                            Row(
                                Modifier
                                    .weight(1f)
                                    .clickable { editingItem = item },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (com.abdallahaler.admglass.LocalThumbnails.current && !item.thumbnail.isNullOrBlank()) {
                                    AsyncImage(
                                        model = item.thumbnail,
                                        contentDescription = item.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(width = 60.dp, height = 40.dp).clip(RoundedCornerShape(10.dp)),
                                    )
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "%02d — %s".format(item.index, override?.customFilename?.takeIf { it.isNotBlank() } ?: item.title),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val metaParts = buildList {
                                        item.durationSec?.let { add(Formatters.eta(it)) }
                                        add(effectiveSpec.formatLabel)
                                        if (effectiveSpec.selectedSubLangs.isNotEmpty()) {
                                            add("Sub: ${effectiveSpec.selectedSubLangs.joinToString(",").uppercase()}")
                                        }
                                        if (isQueuedSingle) add(if (ar) "أُضيف للتنزيل ✓" else "Queued ✓")
                                    }
                                    Text(
                                        metaParts.joinToString(" • "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (override != null) palette.tertiary else palette.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            // 3. Independent Rotating Chevron Button (>= 48dp touch target) -> Opens Per-Video Editor
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .elasticPress(hapticOnPress = true)
                                    .background(if (override != null) palette.tertiaryContainer.copy(alpha = 0.55f) else palette.surfaceContainerHigh.copy(alpha = 0.65f))
                                    .clickable { editingItem = item },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (ar) "‹" else "›",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (override != null) palette.tertiary else palette.primary,
                                )
                            }
                        }
                    }

                    // Progressive Load More or Refresh Incomplete Cache
                    if (curAnalysis.nextPage != null || !curAnalysis.isComplete) {
                        item {
                            TextButton(
                                enabled = !loadingMore,
                                onClick = {
                                    scope.launch {
                                        loadingMore = true
                                        if (curAnalysis.nextPage != null) {
                                            PlaylistExtractor.loadMore(curAnalysis, dao).onSuccess { updated ->
                                                val newIds = updated.items.drop(curAnalysis.items.size).map { it.itemId }
                                                analysis = updated
                                                selectedIds = selectedIds + newIds
                                            }
                                        } else {
                                            // Cached page was incomplete -> refresh fresh continuation
                                            load(forceRefresh = true)
                                        }
                                        loadingMore = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    if (loadingMore) (if (ar) "جاري تحميل المزيد..." else "Loading more...")
                                    else (if (ar) "تحميل المزيد من الفيديوهات" else "Load More Videos")
                                )
                            }
                        }
                    }
                }

                GlassButton(
                    source = layer,
                    enabled = selectedIds.isNotEmpty(),
                    onClick = {
                        val specs = items.filter { it.itemId in selectedIds }.map { item ->
                            perItemOverrides[item.itemId] ?: defaultSpecFor(item, curAnalysis.platform)
                        }
                        onEnqueue(specs)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    tint = palette.primary,
                    contentColor = palette.onPrimary,
                ) {
                    GlassIcon(AdmIcon.Downloads, size = 18.dp, tint = palette.onPrimary)
                    Text(
                        if (ar) "تنزيل المحدد (${selectedIds.size})"
                        else "Download Selected (${selectedIds.size})",
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    // Per-Video Independent Settings & Single-Video Download Sheet (opened by Chevron arrow)
    editingItem?.let { item ->
        val curPlatform = analysis?.platform ?: "YouTube"
        PlaylistItemEditorSheet(
            layer = layer,
            item = item,
            platform = curPlatform,
            initialSpec = perItemOverrides[item.itemId] ?: defaultSpecFor(item, curPlatform),
            hasCustomOverride = item.itemId in perItemOverrides,
            coord = coord,
            onDismiss = { editingItem = null },
            onSaveOverride = { savedSpec ->
                perItemOverrides = perItemOverrides + (item.itemId to savedSpec)
                editingItem = null
            },
            onResetOverride = {
                perItemOverrides = perItemOverrides - item.itemId
                editingItem = null
            },
            onDownloadSingleOnly = { singleSpec ->
                perItemOverrides = perItemOverrides + (item.itemId to singleSpec)
                queuedSingleIds = queuedSingleIds + item.itemId
                onEnqueueSingle(singleSpec)
                editingItem = null
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaylistItemEditorSheet(
    layer: Backdrop?,
    item: PlaylistVideoItem,
    platform: String,
    initialSpec: PlaylistDownloadSpec,
    hasCustomOverride: Boolean,
    coord: DownloadCoordinator?,
    onDismiss: () -> Unit,
    onSaveOverride: (PlaylistDownloadSpec) -> Unit,
    onResetOverride: () -> Unit,
    onDownloadSingleOnly: (PlaylistDownloadSpec) -> Unit,
) {
    val ar = java.util.Locale.getDefault().language == "ar"
    val palette = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    var loading by remember(item.itemId) { mutableStateOf(true) }
    var errorMsg by remember(item.itemId) { mutableStateOf<String?>(null) }
    var mediaInfo by remember(item.itemId) { mutableStateOf<MediaInfo?>(null) }

    var mode by remember(item.itemId) { mutableStateOf(initialSpec.mode) }
    var selectedFormatId by remember(item.itemId) { mutableStateOf<String?>(null) }
    var selectedSubLangs by remember(item.itemId) { mutableStateOf(initialSpec.selectedSubLangs) }
    var subFormat by remember(item.itemId) { mutableStateOf(initialSpec.subFormat) }
    var embedSubs by remember(item.itemId) { mutableStateOf(initialSpec.embedSubs) }
    var customName by remember(item.itemId) { mutableStateOf(initialSpec.customFilename ?: item.title) }

    fun inspect() {
        scope.launch {
            loading = true
            errorMsg = null
            PlaylistExtractor.inspectSingleVideo(item.url, platform, coord)
                .onSuccess { info -> mediaInfo = info }
                .onFailure { err -> errorMsg = ErrorTranslator.translate(err.message ?: "Inspection failed", ar).userMessage }
            loading = false
        }
    }

    LaunchedEffect(item.itemId) { inspect() }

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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (com.abdallahaler.admglass.LocalThumbnails.current && !item.thumbnail.isNullOrBlank()) {
                    AsyncImage(
                        model = item.thumbnail,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(width = 84.dp, height = 54.dp).clip(RoundedCornerShape(12.dp)),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        "%02d — %s".format(item.index, item.title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull(platform, item.durationSec?.let { Formatters.eta(it) }).joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.primary,
                    )
                }
            }

            OutlinedTextField(
                value = customName,
                onValueChange = { customName = it },
                label = { Text(if (ar) "اسم الملف لهذا الفيديو" else "Filename for this video") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
            )

            // 4 Download Modes for this individual video
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    MediaMode.VIDEO_AUDIO to (if (ar) "فيديو وصوت" else "Video+Audio"),
                    MediaMode.AUDIO_ONLY to (if (ar) "صوت فقط" else "Audio Only"),
                    MediaMode.VIDEO_ONLY to (if (ar) "فيديو فقط" else "Video Only"),
                    MediaMode.SUBTITLES_ONLY to (if (ar) "ترجمة فقط" else "Subtitles Only"),
                ).forEach { (m, lbl) ->
                    FilterChip(
                        selected = mode == m,
                        onClick = { mode = m; selectedFormatId = null },
                        label = { Text(lbl) },
                        modifier = Modifier.springPopSelection(mode == m),
                    )
                }
            }

            if (loading) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(if (ar) "جاري فحص الجودات والترجمات الحقيقية..." else "Inspecting real formats & subtitles...")
                }
            } else if (errorMsg != null) {
                GlassCard(layer, Modifier.fillMaxWidth(), padding = 12.dp) {
                    Text(errorMsg!!, color = palette.error, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { inspect() }) { Text(if (ar) "إعادة الفحص" else "Retry Inspection") }
                }
            } else if (mediaInfo != null) {
                val info = mediaInfo!!
                var subQuery by remember(item.itemId) { mutableStateOf("") }
                // Strict mode-matched formats ONLY (never silently fall back to mismatched audio/video modes!)
                val availForMode = remember(info, mode) { info.formats.filter { it.mode == mode } }
                if (mode != MediaMode.SUBTITLES_ONLY) {
                    val chosen = availForMode.firstOrNull { it.id == selectedFormatId } ?: availForMode.firstOrNull()
                    Text(if (ar) "الجودات المتوفرة فعليًا" else "Real Available Formats", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    if (availForMode.isEmpty()) {
                        Text(
                            if (ar) "لا تتوفر صيغ مطابقة لهذا الوضع في المصدر. اختر وضعًا آخر."
                            else "No source formats match this download mode. Select another mode.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.error,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            availForMode.forEach { fmt ->
                                val isSel = fmt.id == chosen?.id
                                val sizeTxt = fmt.sizeBytes?.takeIf { it > 0 }?.let { Formatters.bytes(it) }
                                    ?: (if (ar) "حجم غير محدد" else "Size unknown")
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (isSel) palette.primaryContainer.copy(alpha = 0.35f) else palette.surfaceContainer)
                                        .border(if (isSel) 1.5.dp else 0.5.dp, if (isSel) palette.primary else palette.outlineVariant, RoundedCornerShape(14.dp))
                                        .clickable { selectedFormatId = fmt.id }
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("${fmt.label} • ${fmt.ext.uppercase()}", style = MaterialTheme.typography.bodyMedium, fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal)
                                    Text(sizeTxt, style = MaterialTheme.typography.labelSmall, color = palette.primary)
                                }
                            }
                        }
                    }
                }

                // Real available subtitles for this video (ALL discovered tracks, searchable, distinct original vs auto)
                Text(
                    if (ar) "الترجمات المتوفرة (${info.subtitles.size})" else "Available Subtitles (${info.subtitles.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
                if (!info.subtitlesChecked) {
                    Text(if (ar) "تعذر التحقق من الترجمات لهذا الفيديو." else "Could not verify subtitles for this video.", style = MaterialTheme.typography.bodySmall, color = palette.error)
                } else if (info.subtitles.isEmpty()) {
                    Text(if (ar) "لا توجد ترجمات متاحة لهذا الفيديو." else "No subtitles available.", style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant)
                } else {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("srt", "vtt", "ass").forEach { f ->
                            FilterChip(selected = subFormat == f, onClick = { subFormat = f }, label = { Text(f.uppercase()) })
                        }
                        if (mode != MediaMode.SUBTITLES_ONLY) {
                            FilterChip(selected = embedSubs, onClick = { embedSubs = !embedSubs }, label = { Text(if (ar) "دمج" else "Embed") })
                        }
                    }
                    if (info.subtitles.size > 6) {
                        OutlinedTextField(
                            value = subQuery,
                            onValueChange = { subQuery = it },
                            singleLine = true,
                            placeholder = { Text(if (ar) "بحث عن لغة ترجمة..." else "Search subtitle language...") },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                        )
                    }
                    val sortedSubs = remember(info.subtitles, subQuery) {
                        val base = info.subtitles.sortedWith(
                            compareByDescending<SubtitleTrack> { it.code.startsWith("ar", true) }
                                .thenBy { it.isAutoGenerated }
                                .thenBy { it.name.lowercase() }
                        )
                        if (subQuery.isBlank()) base else base.filter {
                            it.name.contains(subQuery, true) || it.code.contains(subQuery, true)
                        }
                    }
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        sortedSubs.forEach { tr ->
                            val trackKey = "${tr.code}|${if (tr.isAutoGenerated) "auto" else "orig"}"
                            val isSel = tr.code in selectedSubLangs
                            val tag = if (tr.isAutoGenerated) (if (ar) "تلقائي" else "Auto") else (if (ar) "أصلي" else "Orig")
                            key(trackKey) {
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (isSel) palette.primaryContainer.copy(alpha = 0.35f) else palette.surfaceContainer)
                                        .clickable {
                                            selectedSubLangs = if (isSel) selectedSubLangs - tr.code else selectedSubLangs + tr.code
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("${tr.name} (${tr.code.uppercase()}) • $tag", style = MaterialTheme.typography.bodySmall, fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal)
                                    if (isSel) Text("✓", color = palette.primary, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    if (mode == MediaMode.SUBTITLES_ONLY && selectedSubLangs.isEmpty()) {
                        Text(
                            if (ar) "اختر لغة ترجمة واحدة على الأقل (لن يتم فرض لغة تلقائيًا)."
                            else "Select at least one subtitle language (no automatic fallback).",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.error,
                        )
                    }
                }
            }

            val strictAvail = mediaInfo?.formats?.filter { it.mode == mode }.orEmpty()
            val canConfirm = when {
                loading || errorMsg != null || mediaInfo == null -> false
                mode == MediaMode.SUBTITLES_ONLY -> selectedSubLangs.isNotEmpty()
                else -> strictAvail.isNotEmpty()
            }

            fun buildSpec(): PlaylistDownloadSpec? {
                val info = mediaInfo ?: return null
                val langsStr = selectedSubLangs.joinToString(",")
                if (mode == MediaMode.SUBTITLES_ONLY) {
                    if (langsStr.isBlank()) return null
                    return PlaylistDownloadSpec(
                        itemId = item.itemId,
                        item = item,
                        platform = info.platform,
                        mode = MediaMode.SUBTITLES_ONLY,
                        formatSelector = "subs:$langsStr:$subFormat",
                        formatLabel = if (ar) "ترجمة فقط ($langsStr)" else "Subtitles ($langsStr)",
                        containerExt = subFormat,
                        selectedSubLangs = selectedSubLangs,
                        subFormat = subFormat,
                        embedSubs = false,
                        customFilename = customName.takeIf { it.isNotBlank() },
                    )
                }
                val chosen = strictAvail.firstOrNull { it.id == selectedFormatId } ?: strictAvail.firstOrNull() ?: return null
                val baseSel = chosen.selector
                val finalSel = if (selectedSubLangs.isNotEmpty()) {
                    baseSel.substringBefore("|subs=") + "|subs=$langsStr:$subFormat" + if (embedSubs) ":embed" else ""
                } else baseSel.substringBefore("|subs=")
                return PlaylistDownloadSpec(
                    itemId = item.itemId,
                    item = item,
                    platform = info.platform,
                    mode = mode,
                    formatSelector = finalSel,
                    formatLabel = chosen.label,
                    containerExt = chosen.ext,
                    selectedSubLangs = selectedSubLangs,
                    subFormat = subFormat,
                    embedSubs = embedSubs,
                    customFilename = customName.takeIf { it.isNotBlank() },
                )
            }

            if (hasCustomOverride) {
                TextButton(onClick = onResetOverride, modifier = Modifier.align(Alignment.End)) {
                    Text(if (ar) "إعادة ضبط حسب إعدادات القائمة" else "Reset to Playlist Defaults")
                }
            }

            // Two explicit actions: Save settings only vs Download THIS video only!
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassButton(
                    layer,
                    enabled = canConfirm,
                    onClick = { buildSpec()?.let(onSaveOverride) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (ar) "حفظ الإعدادات" else "Save Settings", fontWeight = FontWeight.SemiBold)
                }
                GlassButton(
                    layer,
                    enabled = canConfirm,
                    onClick = { buildSpec()?.let(onDownloadSingleOnly) },
                    modifier = Modifier.weight(1f),
                    tint = palette.primary,
                    contentColor = palette.onPrimary,
                ) {
                    GlassIcon(AdmIcon.Downloads, size = 16.dp, tint = palette.onPrimary)
                    Text(if (ar) "تنزيل هذا الفيديو" else "Download Only This", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
