package com.abdallahaler.admglass.downloads

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task
import com.abdallahaler.admglass.design.*
import com.abdallahaler.admglass.engine.batch.MediaNameParser
import com.abdallahaler.admglass.engine.batch.MediaTrackInspector
import com.abdallahaler.admglass.engine.batch.QueueSeriesSummary
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Complete Interactive Series Detail Sheet (Section 4):
 * - Opens when tapping a Series card in DownloadsTab.
 * - Shows overall Series progress, total downloaded/known size, Completed/Active/Paused/Failed counts,
 *   and Pause Group / Resume Group controls.
 * - Expands Seasons (`Season 01`, `Season 02`, ...) with every Episode showing:
 *   real filename (tap to view full LTR name), S/E badge, quality, codec, container, real size,
 *   download progress %, download state, honest Verified vs Inferred subtitle status, and individual
 *   state-bound Liquid Glass action buttons.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeriesDetailSheet(
    openSeriesPage: (String) -> Unit,
    series: QueueSeriesSummary,
    tasksById: Map<Long, Task>,
    metrics: Map<Long, LiveMetrics>,
    coord: DownloadCoordinator,
    layer: Backdrop?,
    onDismiss: () -> Unit,
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onOpenFile: (Task) -> Unit,
    onRelink: (Task) -> Unit,
    onDetails: (Task) -> Unit,
    onRepairTask: (Task) -> Unit,
    onCancel: (Long) -> Unit,
    onDeleteRecordOnly: (Long) -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val ar = Locale.getDefault().language == "ar"
    var expandedSeasons by remember(series.groupKey) {
        mutableStateOf(series.seasons.map { it.seasonNumber }.toSet())
    }
    var notice by remember(series.groupKey) { mutableStateOf<String?>(null) }

    var updating by remember(series.groupKey) { mutableStateOf(false) }
    if (updating) SeriesUpdateDialog(series,ar,coord,open = { url ->
        updating = false
        onDismiss()
        openSeriesPage(url)
    },close = { updating = false })
    var removal by remember(series.groupKey) { mutableStateOf<RemovalPlan?>(null) }
    var compact by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    removal?.let { plan ->
        var files by remember(plan) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { removal = null },
            title = { Text(if (ar) "حذف ${plan.label}؟" else "Remove ${plan.label}?") },
            text = {
                Column {
                    Text(if (ar) "ستُحذف ${plan.entries.size} مهمة مع أجزائها غير المكتملة. تبقى الملفات المكتملة ما لم تختر حذفها."
                         else "Remove ${plan.entries.size} tasks and partial data. Completed files are kept by default.")
                    if (plan.entries.any { !it.uri.isNullOrBlank() }) Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = files,onCheckedChange = { files = it })
                        Text(if (ar) "حذف ملفات الحلقات من الجهاز أيضًا" else "Also delete episode files from storage")
                    }
                    if (files) Text(if (ar) "لا يمكن التراجع عن حذف الملفات" else "File deletion cannot be undone", color = palette.error)
                }
            },
            dismissButton = { TextButton(onClick = { removal = null }) { Text(if (ar) "إلغاء" else "Cancel") } },
            confirmButton = { Button(onClick = {
                removal = null
                busy = true
                scope.launch {
                    try {
                        val report = coord.removeSeries(plan,files)
                        notice = if (ar) "حُذف ${report.executed} · تخطّي ${report.skipped} · تعذّر ${report.failed}" else
                            "Removed ${report.executed} · skipped ${report.skipped} · failed ${report.failed}"
                    } finally { busy = false }
                }
            }) { Text(if (files) (if (ar) "حذف مع الملفات" else "Delete with files") else (if (ar) "إزالة المهام" else "Remove tasks")) } }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceContainerHigh,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.90f)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 1. Series Header & Aggregate Stats
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        Formatters.filenameLtr(series.title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val seasonsLabel = if (ar) {
                        "${Formatters.count(series.seasons.size)} موسم · ${Formatters.count(series.uniqueEpisodeCount)} حلقة مستوردة"
                    } else {
                        "${Formatters.count(series.seasons.size)} season(s) · ${Formatters.count(series.uniqueEpisodeCount)} imported episode(s)"
                    }
                    Text(seasonsLabel, style = MaterialTheme.typography.labelMedium, color = palette.primary)
                }
                GlassIconButton(
                    source = layer,
                    icon = AdmIcon.Repair,
                    onClick = {
                        scope.launch {
                            var fixed = 0
                            for (t in series.allTasks) {
                                val res = coord.repairTaskMetadata(t.id, probeServerIfNeeded = false)
                                if (res.getOrNull()?.changed == true) fixed++
                            }
                            notice = if (fixed > 0) {
                                if (ar) "تم إصلاح بيانات $fixed حلقة" else "Repaired metadata for $fixed episode(s)"
                            } else {
                                if (ar) "جميع بيانات الحلقات سليمة" else "All episode metadata is already up to date"
                            }
                        }
                    },
                    contentDescription = if (ar) "إصلاح بيانات المسلسل" else "Repair Series Metadata",
                )
            }

            // Progress + Counters Glass Card
            GlassCard(layer, Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), padding = 12.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            Formatters.sizeFraction(
                                done = series.downloadedBytes,
                                total = series.knownTotalBytes.takeIf { it > 0L },
                                unknownLabel = if (ar) "غير معروف" else "Unknown",
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            Formatters.percent(series.progressFraction),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = palette.primary,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { series.progressFraction },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                        strokeCap = StrokeCap.Round,
                        drawStopIndicator = {},
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusCounterPill(
                            label = if (ar) "مكتمل ${Formatters.count(series.completedCount)}" else "Done ${Formatters.count(series.completedCount)}",
                            bg = Color(0xFF10B981).copy(alpha = 0.16f),
                            fg = Color(0xFF10B981),
                        )
                        StatusCounterPill(
                            label = if (ar) "نشط ${Formatters.count(series.activeCount)}" else "Active ${Formatters.count(series.activeCount)}",
                            bg = palette.primaryContainer.copy(alpha = 0.7f),
                            fg = palette.onPrimaryContainer,
                        )
                        StatusCounterPill(
                            label = if (ar) "متوقف ${Formatters.count(series.pausedCount)}" else "Paused ${Formatters.count(series.pausedCount)}",
                            bg = palette.surfaceVariant.copy(alpha = 0.8f),
                            fg = palette.onSurfaceVariant,
                        )
                        if (series.failedCount > 0) {
                            StatusCounterPill(
                                label = if (ar) "فشل ${Formatters.count(series.failedCount)}" else "Failed ${Formatters.count(series.failedCount)}",
                                bg = palette.errorContainer.copy(alpha = 0.7f),
                                fg = palette.onErrorContainer,
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassButton(
                            source = layer,
                            enabled = series.activeCount > 0,
                            onClick = { scope.launch { coord.pauseGroup(series.groupKey) } },
                            modifier = Modifier.weight(1f),
                            tint = palette.surfaceVariant,
                            contentColor = palette.onSurfaceVariant,
                        ) {
                            GlassIcon(AdmIcon.Pause, size = 16.dp)
                            Text(if (ar) "إيقاف المجموعة" else "Pause Group", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        GlassButton(
                            source = layer,
                            enabled = series.completedCount < series.uniqueEpisodeCount,
                            onClick = { scope.launch { coord.resumeGroup(series.groupKey) } },
                            modifier = Modifier.weight(1f),
                            tint = palette.primaryContainer,
                            contentColor = palette.onPrimaryContainer,
                        ) {
                            GlassIcon(AdmIcon.ResumeDownload, size = 16.dp)
                            Text(if (ar) "استئناف الكل" else "Resume Group", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            notice?.let { msg ->
                Surface(shape = RoundedCornerShape(12.dp), color = palette.secondaryContainer.copy(alpha = 0.75f)) {
                    Text(msg, style = MaterialTheme.typography.labelSmall, modifier = Modifier.fillMaxWidth().padding(10.dp))
                }
            }

            // 2. Scrollable Seasons -> Episodes Hierarchy
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !busy,onClick = { updating = true }) {
                            Text(if (ar) "تحديث المسلسل" else "Update series")
                        }
                        OutlinedButton(onClick = { compact = !compact }) {
                            Text(if (compact) (if (ar) "تفاصيل" else "Details") else (if (ar) "عرض مختصر" else "Compact"))
                        }
                        TextButton(enabled = !busy, onClick = {
                            removal = RemovalPlan(series.title,series.allTasks.mapNotNull { tasksById[it.id] })
                        }) { Text(if (ar) "حذف المسلسل" else "Remove series",color = palette.error) }
                    }
                }
                items(series.seasons, key = { "season_${it.seasonNumber}" }) { season ->
                    val expanded = season.seasonNumber in expandedSeasons
                    GlassCard(layer, Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), padding = 10.dp) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        expandedSeasons = if (expanded) expandedSeasons - season.seasonNumber else expandedSeasons + season.seasonNumber
                                    }
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        if (ar && season.seasonNumber > 0) "الموسم ${Formatters.count(season.seasonNumber, pad2 = true)} · ${season.label}"
                                        else season.label,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    val sMeta = buildString {
                                        append(Formatters.countFraction(season.completedCount, season.uniqueEpisodeCount))
                                        append(if (ar) " مكتمل" else " done")
                                        if (season.knownTotalBytes > 0L) {
                                            append(" · ")
                                            append(Formatters.sizeFraction(season.downloadedBytes, season.knownTotalBytes))
                                        }
                                    }
                                    Text(sMeta, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                                }
                                TextButton(enabled = !busy, onClick = {
                                    removal = RemovalPlan(series.title + " · " + season.label,season.episodes.mapNotNull { tasksById[it.id] })
                                }) { Text(if (ar) "حذف الموسم" else "Remove season",color = palette.error) }
                                Text(
                                    if (expanded) "▲" else "▼",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                )
                            }

                            LinearProgressIndicator(
                                progress = { season.progressFraction },
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                strokeCap = StrokeCap.Round,
                                drawStopIndicator = {},
                            )

                            AnimatedVisibility(visible = expanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (rec in season.episodes) {
                                        val task = tasksById[rec.id] ?: continue
                                        if (compact) {
                                            Row(Modifier.fillMaxWidth().clickable { onDetails(task) }.padding(vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically) {
                                                Text(task.name,Modifier.weight(1f),maxLines = 2,overflow = TextOverflow.Ellipsis)
                                                Text(if (task.state == State.COMPLETED) "✓" else task.total?.takeIf { it > 0 }?.let {
                                                    Formatters.percent((task.bytes.toFloat()/it).coerceIn(0f,1f))
                                                } ?: "—",color = palette.primary)
                                            }
                                        } else SeriesEpisodeCard(
                                            coord = coord,
                                            task = task,
                                            live = metrics[task.id],
                                            layer = layer,
                                            ar = ar,
                                            onPause = { onPause(task.id) },
                                            onResume = { onResume(task.id) },
                                            onOpenFile = { onOpenFile(task) },
                                            onRelink = { onRelink(task) },
                                            onDetails = { onDetails(task) },
                                            onRepair = { onRepairTask(task) },
                                            onCancel = { onCancel(task.id) },
                                            onDeleteRecordOnly = { onDeleteRecordOnly(task.id) },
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

@Composable
private fun StatusCounterPill(label: String, bg: Color, fg: Color) {
    Surface(shape = CircleShape, color = bg) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun SeriesEpisodeCard(
    coord: DownloadCoordinator,
    task: Task,
    live: LiveMetrics?,
    layer: Backdrop?,
    ar: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onOpenFile: () -> Unit,
    onRelink: () -> Unit,
    onDetails: () -> Unit,
    onRepair: () -> Unit,
    onCancel: () -> Unit,
    onDeleteRecordOnly: () -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    var expandName by remember(task.id) { mutableStateOf(false) }
    var rename by remember(task.id) { mutableStateOf(false) }
    if (rename) LiveRename(task,coord) { rename = false }
    var menuOpen by remember(task.id) { mutableStateOf(false) }

    val parsed = remember(task.name, task.originalName) {
        MediaNameParser.parse(task.originalName ?: task.name)
    }
    val verifiedTracks = remember(task.tracksJson, task.tracksVerified) {
        if (task.tracksVerified == 1 && !task.tracksJson.isNullOrBlank()) {
            MediaTrackInspector.fromJson(task.tracksJson)
        } else null
    }
    val isExpired = task.state == State.FAILED && isExpiredProblem(task.problem)
    val frac = when {
        task.state == State.COMPLETED -> 1f
        live?.percent != null -> (live.percent / 100f).coerceIn(0f, 1f)
        task.total != null && task.total!! > 0L -> (task.bytes.toDouble() / task.total!!.toDouble()).toFloat().coerceIn(0f, 1f)
        else -> 0f
    }
    val episodeBadge = when {
        task.seasonNumber != null && task.episodeNumber != null ->
            Formatters.ltr("S%02dE%02d".format(Locale.US, task.seasonNumber, task.episodeNumber))
        task.episodeNumber != null ->
            Formatters.ltr("E%02d".format(Locale.US, task.episodeNumber))
        else -> parsed.episodeCode?.let { Formatters.ltr(it) } ?: Formatters.ltr("#${task.id}")
    }
    val stateLabel = taskStateLabel(task.state, isExpired, ar)
    val subtitleBadge = when {
        verifiedTracks != null && verifiedTracks.hasVerifiedArabicSubtitle ->
            (if (ar) "ترجمة عربية مؤكدة ✓" else "Verified Arabic Sub ✓") to Color(0xFF10B981)
        verifiedTracks != null && verifiedTracks.subtitleTracks.isNotEmpty() ->
            (if (ar) "ترجمة مؤكدة (${verifiedTracks.subtitleTracks.size})" else "Verified Subtitles (${verifiedTracks.subtitleTracks.size})") to Color(0xFF10B981)
        parsed.languageLabels.isNotEmpty() ->
            (if (ar) "${parsed.languageLabels.joinToString("/")} (غير متحقق)" else "${parsed.languageLabels.joinToString("/")} (Unverified)") to Color(0xFFF59E0B)
        else -> null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surface.copy(alpha = 0.60f))
            .border(1.dp, palette.outlineVariant.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .clickable { expandName = !expandName }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(shape = RoundedCornerShape(7.dp), color = palette.primaryContainer.copy(alpha = 0.8f)) {
                        Text(
                            episodeBadge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        stateLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (task.state == State.FAILED) palette.error else palette.primary,
                    )
                }
                Text(
                    Formatters.filenameLtr(task.name),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (expandName) 5 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val techTags = buildList {
                    parsed.resolution?.let { add(it) }
                    parsed.videoCodec?.let { add(it) }
                    (parsed.container ?: task.name.substringAfterLast('.', "").takeIf { it.length in 2..5 })?.uppercase(Locale.US)?.let { add(it) }
                    add(
                        Formatters.sizeFraction(
                            done = task.bytes,
                            total = task.total,
                            unknownLabel = if (ar) "غير معروف" else "Unknown",
                        )
                    )
                    if (task.total != null && task.total!! > 0L || task.state == State.COMPLETED) {
                        add(Formatters.percent(frac))
                    }
                    if (live != null && live.bytesPerSecond > 0) {
                        add(Formatters.speed(live.bytesPerSecond))
                    }
                }.joinToString(" · ")
                Text(techTags, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant, maxLines = 2)
                subtitleBadge?.let { (text, col) ->
                    Text(text, style = MaterialTheme.typography.labelSmall, color = col, fontWeight = FontWeight.Medium)
                }
            }

            // State-bound circular Liquid Glass controls (48dp touch area, 40dp visual glass circle)
            DownloadPrimaryActionButton(
                task = task,
                layer = layer,
                ar = ar,
                buttonSize = 40.dp,
                iconSize = 19.dp,
                onPause = onPause,
                onResume = onResume,
                onOpenFile = onOpenFile,
                onRelink = onRelink,
            )
            Box {
                GlassIconButton(
                    source = layer,
                    icon = AdmIcon.More,
                    onClick = { menuOpen = true },
                    buttonSize = 40.dp,
                    iconSize = 19.dp,
                    contentDescription = if (ar) "المزيد" else "More Options",
                    tint = palette.surfaceVariant.copy(alpha = 0.65f),
                )
                DropdownMenu(menuOpen, { menuOpen = false }) {
                    if (task.liveRenameAllowed()) DropdownMenuItem(text = { Text(if (ar) "إعادة تسمية" else "Rename") },
                        onClick = { menuOpen = false; rename = true })
                    DropdownMenuItem(text = { Text(if (ar) "التفاصيل" else "Details") }, onClick = { menuOpen = false; onDetails() })
                    DropdownMenuItem(text = { Text(if (ar) "إصلاح معلومات الملف" else "Repair Metadata") }, onClick = { menuOpen = false; onRepair() })
                    if (task.state == State.PAUSED || task.state == State.FAILED) {
                        DropdownMenuItem(text = { Text(if (ar) "تحديث الرابط" else "Refresh Link") }, onClick = { menuOpen = false; onRelink() })
                    }
                    if (task.state in setOf(State.DOWNLOADING, State.QUEUED, State.WAITING_NETWORK)) {
                        DropdownMenuItem(text = { Text(if (ar) "إلغاء التنزيل" else "Stop / Cancel") }, onClick = { menuOpen = false; onCancel() })
                    }
                    DropdownMenuItem(
                        text = { Text(if (ar) "إزالة من القائمة" else "Remove Entry", color = palette.error) },
                        onClick = { menuOpen = false; onDeleteRecordOnly() },
                    )
                }
            }
        }

        if (task.state == State.DOWNLOADING || task.state == State.VERIFYING || (task.state == State.PAUSED && task.bytes > 0L && (task.total ?: 0L) > 0L)) {
            if ((task.total ?: 0L) > 0L || live?.percent != null) {
                LinearProgressIndicator(
                    progress = { frac },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    strokeCap = StrokeCap.Round,
                    drawStopIndicator = {},
                )
            } else if (task.state == State.DOWNLOADING || task.state == State.VERIFYING) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape))
            }
        }
    }
}

/** Shared state-bound primary action button ensuring 100% consistency across TaskCard & SeriesDetailSheet (Section 6). */
@Composable
fun DownloadPrimaryActionButton(
    task: Task,
    layer: Backdrop?,
    ar: Boolean,
    buttonSize: androidx.compose.ui.unit.Dp = 42.dp,
    iconSize: androidx.compose.ui.unit.Dp = 20.dp,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onOpenFile: () -> Unit,
    onRelink: () -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    val isExpired = task.state == State.FAILED && isExpiredProblem(task.problem)
    when (task.state) {
        State.DOWNLOADING, State.ANALYZING, State.MERGING, State.VERIFYING -> {
            GlassIconButton(
                source = layer,
                icon = AdmIcon.Pause,
                onClick = onPause,
                buttonSize = buttonSize,
                iconSize = iconSize,
                contentDescription = if (ar) "إيقاف مؤقت" else "Pause",
                tint = palette.surfaceContainerHigh,
                contentColor = palette.onSurface,
            )
        }
        State.PAUSED -> {
            GlassIconButton(
                source = layer,
                icon = AdmIcon.ResumeDownload,
                onClick = onResume,
                buttonSize = buttonSize,
                iconSize = iconSize,
                contentDescription = if (ar) "استئناف التنزيل" else "Resume Download",
                tint = palette.primaryContainer,
                contentColor = palette.onPrimaryContainer,
            )
        }
        State.QUEUED, State.WAITING_NETWORK -> {
            GlassIconButton(
                source = layer,
                icon = AdmIcon.ResumeDownload,
                onClick = onResume,
                buttonSize = buttonSize,
                iconSize = iconSize,
                contentDescription = if (ar) "بدء التنزيل" else "Start Download",
                tint = palette.secondaryContainer,
                contentColor = palette.onSecondaryContainer,
            )
        }
        State.FAILED -> {
            if (isExpired) {
                GlassIconButton(
                    source = layer,
                    icon = AdmIcon.RefreshLink,
                    onClick = onRelink,
                    buttonSize = buttonSize,
                    iconSize = iconSize,
                    contentDescription = if (ar) "تحديث الرابط المنتهي" else "Refresh Expired Link",
                    tint = palette.errorContainer,
                    contentColor = palette.onErrorContainer,
                )
            } else {
                GlassIconButton(
                    source = layer,
                    icon = AdmIcon.Retry,
                    onClick = onResume,
                    buttonSize = buttonSize,
                    iconSize = iconSize,
                    contentDescription = if (ar) "إعادة المحاولة" else "Retry",
                    tint = palette.primaryContainer,
                    contentColor = palette.onPrimaryContainer,
                )
            }
        }
        State.COMPLETED -> {
            val isMedia = com.abdallahaler.admglass.player.MediaPlayerActivity.isPlayableMedia(task.name)
            GlassIconButton(
                source = layer,
                icon = if (isMedia) AdmIcon.Play else AdmIcon.Open,
                onClick = onOpenFile,
                buttonSize = buttonSize,
                iconSize = iconSize,
                contentDescription = if (isMedia) (if (ar) "تشغيل الفيديو" else "Play Media") else (if (ar) "فتح الملف" else "Open File"),
                tint = palette.tertiaryContainer,
                contentColor = palette.onTertiaryContainer,
            )
        }
        State.CANCELLED -> {
            GlassIconButton(
                source = layer,
                icon = AdmIcon.Retry,
                onClick = onResume,
                buttonSize = buttonSize,
                iconSize = iconSize,
                contentDescription = if (ar) "إعادة التنزيل" else "Retry",
                tint = palette.surfaceVariant,
                contentColor = palette.onSurfaceVariant,
            )
        }
    }
}

fun isExpiredProblem(problem: String?): Boolean {
    if (problem.isNullOrBlank()) return false
    val low = problem.lowercase(Locale.US)
    return "403" in low || "410" in low || "401" in low || "expired" in low || "token" in low || "forbidden" in low || "gone" in low
}

fun taskStateLabel(state: State, isExpired: Boolean, ar: Boolean): String = when (state) {
    State.QUEUED -> if (ar) "في الطابور" else "Queued"
    State.ANALYZING -> if (ar) "جارٍ التحليل" else "Analyzing"
    State.DOWNLOADING -> if (ar) "جارٍ التنزيل" else "Downloading"
    State.PAUSED -> if (ar) "متوقف مؤقتًا" else "Paused"
    State.WAITING_NETWORK -> if (ar) "بانتظار الشبكة" else "Waiting Network"
    State.MERGING -> if (ar) "جارٍ الدمج" else "Merging"
    State.VERIFYING -> if (ar) "جارٍ التحقق" else "Verifying"
    State.COMPLETED -> if (ar) "مكتمل" else "Completed"
    State.FAILED -> if (isExpired) (if (ar) "رابط منتهٍ" else "Link Expired") else (if (ar) "فشل" else "Failed")
    State.CANCELLED -> if (ar) "ملغى" else "Cancelled"
}
