package com.abdallahaler.admglass.downloads

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.abdallahaler.admglass.R
import com.abdallahaler.admglass.db.Attempt
import com.abdallahaler.admglass.db.Segment
import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task
import com.abdallahaler.admglass.design.*
import com.abdallahaler.admglass.player.MediaPlayerActivity
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Pure JVM-testable action policy determining exactly which inspector actions are legal for a [Task]. */
data class DownloadActionPolicy(
    val canPause: Boolean,
    val canResume: Boolean,
    val canCancel: Boolean,
    val canReplaceLink: Boolean,
    val canRedownloadFromScratch: Boolean,
    val canPlayInternal: Boolean,
    val canOpenExternal: Boolean,
    val canShareFile: Boolean,
    val canVerifyHash: Boolean,
    val canCopyToFolder: Boolean,
    val canDownloadSubtitlesLater: Boolean,
    val canDeletePublishedFile: Boolean,
) {
    companion object {
        fun forTask(task: Task): DownloadActionPolicy {
            val isActive = task.state in setOf(State.DOWNLOADING, State.QUEUED, State.WAITING_NETWORK, State.ANALYZING)
            val isPausedOrFailed = task.state in setOf(State.PAUSED, State.FAILED, State.WAITING_NETWORK)
            val isCompleted = task.state == State.COMPLETED
            val hasUri = !task.uri.isNullOrBlank()
            val canPlay = isCompleted && hasUri && MediaPlayerActivity.isPlayableMedia(task.name)
            val canSubs = isCompleted && task.formatSelector != null && !task.formatSelector!!.startsWith("subs:")
            return DownloadActionPolicy(
                canPause = isActive,
                canResume = isPausedOrFailed,
                canCancel = isActive || task.state == State.PAUSED,
                canReplaceLink = task.state in setOf(State.PAUSED, State.FAILED),
                canRedownloadFromScratch = task.state in setOf(State.PAUSED, State.FAILED, State.CANCELLED),
                canPlayInternal = canPlay,
                canOpenExternal = isCompleted && hasUri,
                canShareFile = isCompleted && hasUri,
                canVerifyHash = isCompleted && hasUri,
                canCopyToFolder = isCompleted && hasUri,
                canDownloadSubtitlesLater = canSubs,
                canDeletePublishedFile = isCompleted && hasUri,
            )
        }
    }
}

/** Pure JVM-testable redactor & URL copy helper (INS-01). */
object InspectorRedactor {
    private val headerPattern = Regex("(?im)(Authorization|Cookie|Set-Cookie|X-Api-Key|Proxy-Authorization)\\s*:\\s*[^\\r\\n]+")
    private val querySecretPattern = Regex("(?i)([?&](?:token|access_token|auth|sig|signature|key|api_key|apikey|expires|x-amz-signature|x-amz-credential)=)[^&\\s]+")

    /** Byte-for-byte original URL without injecting bidi control characters. */
    fun copyableOriginalUrl(task: Task): String = task.url

    /** Strips auth headers, cookies, and sensitive signed query parameters from diagnostic text. */
    fun sanitize(text: String): String =
        text.replace(headerPattern) { "${it.groupValues[1]}: [REDACTED]" }
            .replace(querySecretPattern) { "${it.groupValues[1]}[REDACTED]" }

    fun buildRedactedReport(
        task: Task,
        attempts: List<Attempt>,
        segmentsCount: Int,
        fileInfo: Publisher.PublishedFileInfo?,
    ): String = buildString {
        appendLine("ADM Glass Download Report")
        appendLine("ID: #${task.id}")
        appendLine("Name: ${task.name}")
        appendLine("State: ${task.state}")
        appendLine("URL: ${sanitize(task.url)}")
        task.sourcePageUrl?.let { appendLine("Source Page: ${sanitize(it)}") }
        appendLine("Platform: ${task.platform ?: "Direct HTTP"}")
        appendLine("Extractor: ${task.extractorId ?: "Direct / Unknown"}")
        appendLine("Transfer Engine: ${task.transferEngineId ?: if (task.formatSelector != null) "yt-dlp" else "Zajil Rust"}")
        task.formatLabel?.let { appendLine("Format: $it") }
        appendLine("Transferred: ${task.bytes} B / ${task.total?.let { "$it B" } ?: "Unknown"}")
        appendLine("Retries: ${task.retries} · Segments: ${if (segmentsCount > 0) segmentsCount else "N/A"}")
        task.subtitleStatus?.let { appendLine("Subtitles: $it") }
        task.sha256?.let { appendLine("SHA-256: $it") }
        fileInfo?.let {
            appendLine("Storage: ${it.providerLabel} · Exists=${it.exists} · Size=${it.sizeBytes ?: -1}")
        }
        task.problem?.let { appendLine("Last Error: ${sanitize(it)}") }
        if (attempts.isNotEmpty()) {
            appendLine("Recent Activity:")
            attempts.take(10).forEach { a ->
                appendLine(" - [${a.time}] ${sanitize(a.reason)}")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadInspectorSheet(
    taskId: Long,
    coord: DownloadCoordinator,
    layer: Backdrop?,
    onDismiss: () -> Unit,
    onReAddUrl: (String) -> Unit,
    onOpenInBrowser: (String) -> Unit,
    onRelink: (Task) -> Unit,
    onDownloadSubtitles: (Task) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = MaterialTheme.colorScheme
    val ar = Locale.getDefault().language == "ar"

    val task by remember(taskId) { coord.observeTask(taskId) }.collectAsState(initial = null)
    val attempts by remember(taskId) { coord.observeAttempts(taskId) }.collectAsState(initial = emptyList())
    val segments by remember(taskId) { coord.observeSegments(taskId) }.collectAsState(initial = emptyList())
    val metricsMap by coord.metrics.collectAsState()
    val live = metricsMap[taskId]

    // Auto-close safely if the task was deleted while inspector is open
    var seenTask by remember(taskId) { mutableStateOf(false) }
    LaunchedEffect(task) {
        if (task != null) seenTask = true
        else if (seenTask) onDismiss()
    }

    val currentTask = task ?: return
    val policy = remember(currentTask) { DownloadActionPolicy.forTask(currentTask) }
    val translated = remember(currentTask.problem) { currentTask.problem?.let { ErrorTranslator.translate(it) } }
    var fileInfo by remember(currentTask.uri) { mutableStateOf<Publisher.PublishedFileInfo?>(null) }
    var statusBanner by remember(taskId) { mutableStateOf<String?>(null) }
    var showTransfer by remember(taskId){mutableStateOf(false)}
    var verifyingHash by remember(taskId) { mutableStateOf(false) }
    var showRenameDialog by remember(taskId) { mutableStateOf(false) }
    var showDeleteDialog by remember(taskId) { mutableStateOf(false) }
    var showRedownloadConfirm by remember(taskId) { mutableStateOf(false) }

    LaunchedEffect(currentTask.uri, currentTask.state) {
        if (!currentTask.uri.isNullOrBlank()) {
            fileInfo = withContext(Dispatchers.IO) { coord.inspectPublishedFile(currentTask.uri) }
        }
    }

    val copyFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null) {
            scope.launch {
                val res = coord.copyPublishedFileToFolder(currentTask, treeUri)
                statusBanner = res.fold(
                    onSuccess = { if (ar) "تم نسخ الملف إلى المجلد المختار بنجاح" else "Copied file to selected folder" },
                    onFailure = { (if (ar) "فشل النسخ: " else "Copy failed: ") + (it.message ?: "") },
                )
            }
        }
    }

    fun copyText(label: String, value: String, toast: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, value))
        statusBanner = toast
    }

    fun shareText(text: String) {
        runCatching {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }, null))
        }
    }

    fun openExternal(uriStr: String, mime: String) {
        val uri = Uri.parse(uriStr)
        if (uri.scheme == "file") {
            statusBanner = if (ar) "تعذر مشاركة مسار file:// مباشرة مع تطبيق خارجي" else "Cannot expose file:// directly to external apps"
            return
        }
        runCatching {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, null))
        }.onFailure {
            statusBanner = if (ar) "لا يوجد تطبيق مثبت يدعم فتح هذا النوع من الملفات" else "No installed app supports opening this file type"
        }
    }

    fun shareFile(uriStr: String, mime: String) {
        val uri = Uri.parse(uriStr)
        if (uri.scheme == "file") {
            statusBanner = if (ar) "تعذر مشاركة مسار file:// مباشرة" else "Cannot share raw file:// URI"
            return
        }
        runCatching {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, null))
        }.onFailure {
            statusBanner = if (ar) "فشلت مشاركة الملف" else "Unable to share file"
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceContainerHigh,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Header: Thumbnail, Full Selectable Filename, Live State
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (com.abdallahaler.admglass.LocalThumbnails.current && !currentTask.thumbnail.isNullOrBlank()) {
                    AsyncImage(
                        model = currentTask.thumbnail,
                        contentDescription = currentTask.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(width = 76.dp, height = 54.dp).clip(RoundedCornerShape(14.dp)),
                    )
                } else {
                    Box(
                        Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(palette.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        GlassIcon(AdmIcon.Downloads, size = 24.dp, tint = palette.onPrimaryContainer)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SelectionContainer {
                        Text(
                            currentTask.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = CircleShape, color = palette.primaryContainer.copy(alpha = 0.7f)) {
                            val localizedState = if (ar) when (currentTask.state) {
                                State.QUEUED -> "في الانتظار"
                                State.ANALYZING -> "جاري التحليل"
                                State.WAITING_NETWORK -> "بانتظار الشبكة"
                                State.DOWNLOADING -> "جاري التنزيل"
                                State.MERGING -> "جاري الدمج"
                                State.VERIFYING -> "جاري التحقق"
                                State.PAUSED -> "متوقف مؤقتًا"
                                State.COMPLETED -> "مكتمل"
                                State.FAILED -> "فشل"
                                State.CANCELLED -> "ملغى"
                            } else currentTask.state.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
                            Text(
                                localizedState,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = palette.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            )
                        }
                        currentTask.formatLabel?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            // Live Progress Strip when active or paused with partial bytes
            val pct = live?.percent ?: currentTask.total?.takeIf { it > 0 }?.let { (currentTask.bytes * 100f / it).coerceIn(0f, 100f) }
            if (currentTask.state == State.DOWNLOADING || (currentTask.state == State.PAUSED && currentTask.bytes > 0)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (pct != null) {
                        com.abdallahaler.admglass.LiquidWaveProgressBar(
                            progress = (pct / 100f).coerceIn(0f, 1f),
                            active = currentTask.state == State.DOWNLOADING,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else if (currentTask.state == State.DOWNLOADING) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            Formatters.sizeFraction(
                                done = currentTask.bytes,
                                total = currentTask.total,
                                unknownLabel = if (ar) "غير معروف" else "Unknown",
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (currentTask.state == State.DOWNLOADING && live != null && live.bytesPerSecond > 0) {
                                com.abdallahaler.admglass.MiniSpeedSparkline(live.bytesPerSecond)
                            }
                            Text(
                                buildString {
                                    if (live != null && live.bytesPerSecond > 0) append(Formatters.speed(live.bytesPerSecond))
                                    if (pct != null) append(" · ${Formatters.percent(pct / 100f)}")
                                    live?.etaSeconds?.let { append(" · ${Formatters.eta(it)}") }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    if (segments.isNotEmpty() && (currentTask.total ?: 0L) > 0L) {
                        Spacer(Modifier.height(2.dp))
                        com.abdallahaler.admglass.SegmentProgressMap(segments = segments, totalBytes = currentTask.total)
                        Text(
                            if (ar) "خريطة الاتصالات (${segments.size} أجزاء)" else "Connection map (${segments.size} segments)",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onSurfaceVariant,
                        )
                    }
                }
            }

            statusBanner?.let { msg ->
                Surface(shape = RoundedCornerShape(14.dp), color = palette.secondaryContainer.copy(alpha = 0.7f)) {
                    Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth().padding(10.dp))
                }
            }

            // 2. Primary Quick Action Bar (Only legal actions shown!)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassButton(
                    source = layer,
                    tint = palette.primary,
                    contentColor = palette.onPrimary,
                    onClick = {
                        copyText("ADM URL", InspectorRedactor.copyableOriginalUrl(currentTask), if (ar) "تم نسخ الرابط الكامل" else "Copied full URL")
                    },
                ) {
                    GlassIcon(AdmIcon.Link, size = 16.dp)
                    Text(if (ar) "نسخ الرابط" else "Copy URL", maxLines = 1)
                }
                GlassButton(
                    source = layer,
                    onClick = { shareText(InspectorRedactor.copyableOriginalUrl(currentTask)) },
                ) {
                    Text(if (ar) "مشاركة الرابط" else "Share URL", maxLines = 1)
                }
                if(currentTask.state in setOf(State.DOWNLOADING, State.PAUSED, State.WAITING_NETWORK) &&
                    (MediaPlayerActivity.isPlayableMedia(currentTask.name) || currentTask.formatSelector!=null || currentTask.mimeType?.startsWith("video/")==true)){
                    var checking by remember(currentTask.id){ mutableStateOf(false) }
                    GlassButton(source=layer, onClick={
                        if(!checking) scope.launch {
                            checking=true
                            try {
                                val snapshot=currentTask
                                val view=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){PartialVideo.prepare(context,snapshot)}
                                if(view==null) android.widget.Toast.makeText(context,if(ar)"بداية الفيديو غير جاهزة. انتظر أو أعد المحاولة بعد الدمج" else "No readable video yet. Retry later or after merging.",1).show()
                                else {
                                    android.widget.Toast.makeText(context,if(ar)"معاينة جزئية. قد تتوقف عند جزء ناقص أو تعمل دون صوت قبل الدمج" else "Incomplete video. Gaps may stop playback. Audio may require merging.",1).show()
                                    context.startActivity(Intent.createChooser(view,if(ar)"فتح بواسطة" else "Open with"))
                                }
                            } catch(e:kotlinx.coroutines.CancellationException){throw e}
                            catch(_:Exception){android.widget.Toast.makeText(context,if(ar)"تعذّر فتح المعاينة الآن" else "Cannot open preview yet",1).show()}
                            finally {checking=false}
                        }
                    }) { Text(if(checking)"…" else if(ar)"▶ فتح بواسطة أثناء التنزيل" else "▶ Open with while downloading") }
                }
                if (policy.canPause) {
                    GlassButton(source = layer, onClick = { coord.pause(currentTask.id) }) {
                        GlassIcon(AdmIcon.Pause, size = 16.dp)
                        Text(if (ar) "إيقاف" else "Pause", maxLines = 1)
                    }
                }
                if (policy.canResume) {
                    GlassButton(source = layer, onClick = { coord.startOrResume(currentTask.id) }) {
                        GlassIcon(AdmIcon.ResumeDownload, size = 16.dp)
                        Text(if (ar) "استكمال" else "Resume", maxLines = 1)
                    }
                }
                GlassButton(
                    source = layer,
                    tint = palette.secondaryContainer,
                    contentColor = palette.onSecondaryContainer,
                    onClick = {
                        scope.launch {
                            val res = coord.repairTaskMetadata(currentTask.id, probeServerIfNeeded = true)
                            statusBanner = res.fold(
                                onSuccess = { rep ->
                                    if (rep.changed) {
                                        if (ar) "تم إصلاح معلومات الملف: ${rep.name}" else "Repaired metadata: ${rep.name}"
                                    } else {
                                        if (ar) "معلومات الملف سليمة بالفعل" else "File metadata is already accurate"
                                    }
                                },
                                onFailure = { (if (ar) "فشل الإصلاح: " else "Repair failed: ") + (it.message ?: "") },
                            )
                        }
                    },
                ) {
                    GlassIcon(AdmIcon.Repair, size = 16.dp)
                    Text(if (ar) "إصلاح المعلومات" else "Repair Metadata", maxLines = 1)
                }
                if (policy.canPlayInternal) {
                    GlassButton(
                        source = layer,
                        tint = palette.tertiaryContainer,
                        contentColor = palette.onTertiaryContainer,
                        onClick = {
                            currentTask.uri?.let { u -> MediaPlayerActivity.open(context, u, currentTask.name, internalOnly=true) }
                        },
                    ) {
                        GlassIcon(AdmIcon.Play, size = 16.dp)
                        Text(if (ar) "تشغيل داخلي" else "Internal player", maxLines = 1)
                    }
                }
                if (policy.canOpenExternal) {
                    GlassButton(
                        source = layer,
                        onClick = {
                            currentTask.uri?.let { u -> openExternal(u, currentTask.mimeType ?: "*/*") }
                        },
                    ) {
                        GlassIcon(AdmIcon.Open, size = 16.dp)
                        Text(if (ar) "فتح بواسطة" else "Open With", maxLines = 1)
                    }
                }
                if (policy.canShareFile) {
                    GlassButton(
                        source = layer,
                        onClick = {
                            currentTask.uri?.let { u -> shareFile(u, currentTask.mimeType ?: "*/*") }
                        },
                    ) {
                        Text(if (ar) "مشاركة الملف" else "Share File", maxLines = 1)
                    }
                }
            }

            // Friendly error banner if FAILED
            translated?.let { err ->
                Surface(shape = RoundedCornerShape(16.dp), color = palette.errorContainer.copy(alpha = 0.7f)) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(err.userMessage, style = MaterialTheme.typography.bodySmall, color = palette.onErrorContainer, fontWeight = FontWeight.Bold)
                        Text(InspectorRedactor.sanitize(err.technicalDetail), style = MaterialTheme.typography.labelSmall, color = palette.onErrorContainer.copy(alpha = 0.85f))
                    }
                }
            }

            // 3. Expandable Progressive-Disclosure Sections
            InspectorSection(title = if (ar) "المصدر والروابط" else "Source & Links", defaultExpanded = true) {
                Text(if (ar) "الرابط الأصلي (كامل — LTR)" else "Original URL (Full — LTR)", style = MaterialTheme.typography.labelSmall, color = palette.primary)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    SelectionContainer {
                        Text(
                            currentTask.url,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = palette.onSurface,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                InspectorKv(
                    if (ar) "صفحة المصدر" else "Source Page",
                    currentTask.sourcePageUrl ?: (if (ar) "غير معروف" else "Unknown"),
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(
                        onClick = { onDismiss(); onOpenInBrowser(currentTask.sourcePageUrl ?: currentTask.url) },
                        label = { Text(if (ar) "فتح في المتصفح" else "Open Source") },
                    )
                    AssistChip(
                        onClick = { onDismiss(); onReAddUrl(currentTask.url) },
                        label = { Text(if (ar) "إعادة التحليل" else "Re-analyze", maxLines = 1) },
                    )
                    AssistChip(
                        onClick = {
                            scope.launch {
                                val newId = coord.enqueueDuplicateCopy(currentTask)
                                statusBanner = if (ar) "تمت إضافة نسخة مرقمة (#$newId)" else "Queued numbered copy (#$newId)"
                            }
                        },
                        label = { Text(if (ar) "تنزيل نسخة مرقمة" else "Numbered Copy") },
                    )
                    if (policy.canReplaceLink) {
                        AssistChip(
                            onClick = { onDismiss(); onRelink(currentTask) },
                            label = { Text(if (ar) "تحديث الرابط المنتهي" else "Refresh Expired Link") },
                        )
                    }
                }
            }

            InspectorSection(title = if (ar) "عام والتخزين" else "General & Destination", defaultExpanded = false) {
                InspectorKv(if (ar) "الاسم النهائي" else "Filename", Formatters.filenameLtr(currentTask.name))
                currentTask.originalName?.takeIf { it.isNotBlank() }?.let {
                    InspectorKv(if (ar) "الاسم الأصلي" else "Original Name", Formatters.filenameLtr(it))
                }
                currentTask.organizedName?.takeIf { it.isNotBlank() }?.let {
                    InspectorKv(if (ar) "الاسم المنظم" else "Organized Name", Formatters.filenameLtr(it))
                }
                currentTask.filenameOrigin?.takeIf { it.isNotBlank() }?.let {
                    InspectorKv(if (ar) "مصدر اكتشاف الاسم" else "Filename Origin", it)
                }
                currentTask.relativeSubPath?.takeIf { it.isNotBlank() }?.let {
                    InspectorKv(if (ar) "المسار النسبي" else "Relative Folder", Formatters.ltr(it))
                }
                InspectorKv(if (ar) "الامتداد" else "Extension", currentTask.name.substringAfterLast('.', "").uppercase().ifBlank { "—" })
                InspectorKv(if (ar) "نوع MIME" else "MIME Type", currentTask.mimeType ?: fileInfo?.mimeType ?: (if (ar) "غير معروف" else "Unknown"))
                InspectorKv(if (ar) "موفر التخزين" else "Storage Provider", fileInfo?.providerLabel ?: (if (ar) "مجلد التنزيلات الافتراضي" else "Default Downloads"))
                InspectorKv(if (ar) "تاريخ الإضافة" else "Added", formatTimestamp(currentTask.created))
                if(currentTask.state!=State.COMPLETED){
                    if(showTransfer) TransferDialog(currentTask,coord,ar){showTransfer=false}
                    TextButton(onClick={showTransfer=true}){Text(if(ar)"السرعة والأولوية" else "Speed and priority")}
                }
                currentTask.startedAt?.let { InspectorKv(if (ar) "وقت البدء" else "Started", formatTimestamp(it)) }
                currentTask.completedAt?.let { InspectorKv(if (ar) "وقت الانتهاء" else "Completed", formatTimestamp(it)) }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(
                        onClick = { copyText("ADM Name", currentTask.name, if (ar) "تم نسخ الاسم" else "Filename copied") },
                        label = { Text(if (ar) "نسخ الاسم" else "Copy Name") },
                    )
                    AssistChip(
                        enabled = currentTask.liveRenameAllowed() || currentTask.state == State.COMPLETED,
                        onClick = { showRenameDialog = true },
                        label = { Text(if (ar) "إعادة تسمية" else "Rename") },
                    )
                    if (policy.canCopyToFolder) {
                        AssistChip(
                            onClick = { copyFolderLauncher.launch(null) },
                            label = { Text(if (ar) "نسخ إلى مجلد (SAF)" else "Copy to Folder") },
                        )
                    }
                }
            }

            InspectorSection(title = if (ar) "الإحصائيات والأجزاء" else "Stats & Segments", defaultExpanded = false) {
                InspectorKv(if (ar) "المنزّل" else "Downloaded", Formatters.bytes(currentTask.bytes))
                InspectorKv(if (ar) "الحجم الكلي" else "Total Size", currentTask.total?.let { Formatters.bytes(it) } ?: (if (ar) "غير معروف" else "Unknown"))
                InspectorKv(if (ar) "السرعة الحالية" else "Live Speed", live?.bytesPerSecond?.takeIf { it > 0 }?.let { Formatters.speed(it) } ?: (if (ar) "—" else "—"))
                val avgBps = if (currentTask.activeDurationMs >= 1000L && currentTask.bytes > 0L) {
                    currentTask.bytes.toDouble() / (currentTask.activeDurationMs / 1000.0)
                } else null
                InspectorKv(if (ar) "متوسط السرعة" else "Average Speed", avgBps?.let { Formatters.speed(it) } ?: (if (ar) "غير متاح" else "Not available"))
                InspectorKv(
                    if (ar) "الزمن النشط" else "Active Duration",
                    if (currentTask.activeDurationMs > 0L) Formatters.eta(currentTask.activeDurationMs / 1000L) else (if (ar) "غير متاح" else "Not available"),
                )
                val resumeLabel = when (currentTask.resumeSupported) {
                    1 -> if (ar) "مدعوم (مؤكد)" else "Confirmed"
                    0 -> if (ar) "غير مدعوم" else "Not Supported"
                    else -> if (ar) "غير معروف" else "Unknown"
                }
                InspectorKv(if (ar) "دعم الاستكمال" else "Resume Support", resumeLabel)
                InspectorKv(
                    if (ar) "الأجزاء المسجلة" else "Recorded Segments",
                    if (segments.isNotEmpty()) "${segments.size}" else (if (ar) "غير متاح من هذا المحرك" else "Not exposed by engine"),
                )
            }

            if (currentTask.state == State.COMPLETED) {
                InspectorSection(title = if (ar) "التحقق من البصمة (SHA-256 / MD5)" else "Checksum Verification", defaultExpanded = false) {
                    var expectedHash by remember(currentTask.id) { mutableStateOf("") }
                    var verifyingHash by remember(currentTask.id) { mutableStateOf(false) }
                    var checksumResult by remember(currentTask.id) { mutableStateOf<ChecksumResult?>(null) }

                    OutlinedTextField(
                        value = expectedHash,
                        onValueChange = { expectedHash = it; checksumResult = null },
                        label = { Text(if (ar) "الصق بصمة SHA-256 أو MD5" else "Paste SHA-256 or MD5 digest") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim()
                                if (clip.isNotBlank()) {
                                    expectedHash = clip
                                    checksumResult = null
                                }
                            },
                        ) { Text(if (ar) "لصق" else "Paste", maxLines = 1) }
                        FilledTonalButton(
                            enabled = !verifyingHash && expectedHash.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    verifyingHash = true
                                    checksumResult = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        val uriStr = currentTask.uri
                                        when {
                                            !uriStr.isNullOrBlank() && uriStr.startsWith("/") -> {
                                                ChecksumVerifier.verifyFile(java.io.File(uriStr), expectedHash)
                                            }
                                            !uriStr.isNullOrBlank() -> try {
                                                val parsed = android.net.Uri.parse(uriStr)
                                                if (parsed.scheme == "file" && parsed.path != null) {
                                                    ChecksumVerifier.verifyFile(java.io.File(parsed.path!!), expectedHash)
                                                } else {
                                                    context.contentResolver.openInputStream(parsed)?.use { stream ->
                                                        ChecksumVerifier.verifyStream(stream, expectedHash)
                                                    } ?: ChecksumResult(ChecksumVerdict.IO_ERROR, message = if (ar) "تعذر فتح الملف" else "Unable to open file stream")
                                                }
                                            } catch (e: Exception) {
                                                ChecksumResult(ChecksumVerdict.IO_ERROR, message = e.message ?: "IO Error")
                                            }
                                            else -> ChecksumResult(ChecksumVerdict.IO_ERROR, message = if (ar) "مسار الملف غير متاح" else "File path unavailable")
                                        }
                                    }
                                    verifyingHash = false
                                }
                            },
                        ) { Text(if (verifyingHash) (if (ar) "جارٍ الفحص..." else "Verifying...") else (if (ar) "تحقق" else "Verify"), maxLines = 1) }
                    }
                    checksumResult?.let { res ->
                        Spacer(Modifier.height(6.dp))
                        val isMatch = res.verdict == ChecksumVerdict.MATCH
                        val color = if (isMatch) palette.primary else palette.error
                        val label = when (res.verdict) {
                            ChecksumVerdict.MATCH -> if (ar) "✓ مطابقة تامة (${res.algorithm?.label})" else "✓ Exact match (${res.algorithm?.label})"
                            ChecksumVerdict.MISMATCH -> if (ar) "✕ غير متطابقة (${res.algorithm?.label})" else "✕ Mismatch (${res.algorithm?.label})"
                            ChecksumVerdict.INVALID_INPUT -> if (ar) "أدخل بصمة SHA-256 (64 خانة) أو MD5 (32 خانة)" else (res.message ?: "Invalid digest")
                            ChecksumVerdict.IO_ERROR -> res.message ?: if (ar) "خطأ قراءة" else "Read error"
                        }
                        Text(label, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.Bold)
                        res.actualHex?.let { actual ->
                            Text(
                                Formatters.ltr(actual),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            InspectorSection(title = if (ar) "الوسائط والترجمة والمحرك" else "Media, Subtitles & Engine", defaultExpanded = false) {
                InspectorKv(if (ar) "المنصة" else "Platform", currentTask.platform ?: "Direct HTTP")
                InspectorKv(if (ar) "محرك الاستخراج" else "Extractor Engine", currentTask.extractorId ?: (if (ar) "رابط مباشر / غير معروف" else "Direct / Unknown"))
                InspectorKv(
                    if (ar) "محرك النقل الفعلي" else "Transfer Engine",
                    currentTask.transferEngineId ?: if (currentTask.formatSelector != null) "yt-dlp" else "Zajil Rust",
                )
                val decisions by coord.engineDecisions.collectAsState()
                decisions.firstOrNull { it.taskId == currentTask.id }?.let { dec ->
                    InspectorKv(
                        if (ar) "سبب اختيار المحرك" else "Engine Decision",
                        "${dec.engine} (${dec.mode}, c=${dec.connections}) — ${dec.reason}",
                    )
                }
                currentTask.durationSec?.let { InspectorKv(if (ar) "المدة" else "Duration", Formatters.eta(it)) }
                InspectorKv(if (ar) "حالة الترجمة" else "Subtitles Status", currentTask.subtitleStatus ?: if (currentTask.subtitles) (if (ar) "مطلوبة" else "Requested") else (if (ar) "بدون ترجمة" else "None"))
                if (policy.canDownloadSubtitlesLater) {
                    Spacer(Modifier.height(4.dp))
                    FilledTonalButton(onClick = { onDownloadSubtitles(currentTask) }) {
                        Text(if (ar) "تنزيل / إعادة محاولة الترجمة فقط" else "Download / Retry Subtitles Only")
                    }
                }
                val extLower = currentTask.name.substringAfterLast('.', "").lowercase()
                if (currentTask.state == State.COMPLETED && extLower in setOf("ts", "mkv", "mp4", "m4v", "mov")) {
                    var remuxBusy by remember { mutableStateOf(false) }
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        enabled = !remuxBusy,
                        onClick = {
                            remuxBusy = true
                            scope.launch {
                                val res = coord.remuxCompletedToMp4(currentTask.id)
                                remuxBusy = false
                                res.fold(
                                    onSuccess = { r ->
                                        statusBanner = if (ar) "تم تصدير نسخة MP4 بدون إعادة ترميز (${r.videoTracks}V/${r.audioTracks}A · ${Formatters.bytes(r.outputBytes)}) — الأصل محفوظ"
                                        else "Published lossless MP4 copy (${r.videoTracks}V/${r.audioTracks}A · ${Formatters.bytes(r.outputBytes)}) — original retained"
                                    },
                                    onFailure = { e ->
                                        statusBanner = if (ar) "تعذّر الدمج بدون إعادة ترميز (الأصل محفوظ): ${e.message ?: ""}"
                                        else "Lossless remux skipped (original retained): ${e.message ?: ""}"
                                    },
                                )
                            }
                        },
                    ) {
                        Text(if (remuxBusy) (if (ar) "جاري التحويل..." else "Remuxing...") else (if (ar) "تصدير نسخة MP4 (بدون إعادة ترميز)" else "Export lossless MP4 copy"))
                    }
                }
                if (currentTask.state == State.COMPLETED && currentTask.name.endsWith(".zip", ignoreCase = true) && currentTask.uri != null) {
                    var unzipBusy by remember { mutableStateOf(false) }
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        enabled = !unzipBusy,
                        onClick = {
                            unzipBusy = true
                            scope.launch {
                                val res = coord.extractCompletedZip(currentTask.id)
                                unzipBusy = false
                                res.fold(
                                    onSuccess = { r ->
                                        statusBanner = if (ar) "تم استخراج ${r.extractedFiles} ملفًا بأمان (الأرشيف الأصلي محفوظ): ${Formatters.bytes(r.totalBytesWritten)}"
                                        else "Safely extracted ${r.extractedFiles} files (original retained): ${Formatters.bytes(r.totalBytesWritten)}"
                                    },
                                    onFailure = { e ->
                                        statusBanner = if (ar) "تم إيقاف الاستخراج الآمن (الأصل محفوظ): ${e.message ?: ""}"
                                        else "Safe extraction blocked (original retained): ${e.message ?: ""}"
                                    },
                                )
                            }
                        },
                    ) {
                        Text(if (unzipBusy) (if (ar) "جاري الاستخراج الآمن..." else "Extracting safely...") else (if (ar) "استخراج ZIP بأمان (مع حفظ الأصل)" else "Extract ZIP safely (keep original)"))
                    }
                }
            }

            InspectorSection(title = if (ar) "سلامة الملف والتحقق" else "File Integrity & Storage", defaultExpanded = false) {
                val storageReport = remember(currentTask.id) { runCatching { coord.inspectStorage() }.getOrNull() }
                storageReport?.let { sr ->
                    if (sr.tempFreeBytes >= 0L) {
                        InspectorKv(if (ar) "المساحة المؤقتة المتاحة" else "Temp Free Space", Formatters.bytes(sr.tempFreeBytes))
                    }
                    sr.destinationFreeBytes?.takeIf { it >= 0L }?.let {
                        InspectorKv(if (ar) "مساحة وجهة الحفظ المتاحة" else "Destination Free Space", Formatters.bytes(it))
                    }
                    if (sr.safRevoked) {
                        Text(
                            if (ar) "⚠ تم إلغاء صلاحية مجلد الحفظ (SAF). أعد اختيار المجلد من الإعدادات دون حذف المهام."
                            else "⚠ SAF folder permission was revoked. Re-pick the save folder in Settings without deleting tasks.",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.error,
                        )
                    }
                }
                InspectorKv(
                    if (ar) "وجود الملف" else "File Exists",
                    when {
                        fileInfo?.permissionError != null -> fileInfo!!.permissionError!!
                        fileInfo?.exists == true -> if (ar) "موجود وقابل للوصول" else "Present & accessible"
                        currentTask.state == State.COMPLETED -> if (ar) "مفقود أو أُزيل إذن SAF" else "Missing or SAF permission revoked"
                        else -> if (ar) "لم يُنشر بعد" else "Not published yet"
                    },
                )
                fileInfo?.sizeBytes?.let { InspectorKv(if (ar) "الحجم من ContentResolver" else "ContentResolver Size", Formatters.bytes(it)) }
                InspectorKv("SHA-256", currentTask.sha256 ?: (if (ar) "لم يُحسب بعد (اضغط تحقق)" else "Not computed (tap Verify)"))
                if (policy.canVerifyHash) {
                    if(currentTask.formatSelector==null && currentTask.sha256!=null){
                        var ask by remember { mutableStateOf(false) }
                        TextButton(enabled=!verifyingHash,onClick={ask=true}){
                            Text(if(ar)"فحص الأجزاء وإصلاح نسخة" else "Check blocks and repair a copy")
                        }
                        if(ask) AlertDialog(onDismissRequest={ask=false},
                            title={Text(if(ar)"إصلاح نسخة منفصلة" else "Repair a separate copy")},
                            text={Text(if(ar)"للتنزيلات المباشرة الجديدة المفهرسة فقط. قد يتطلب مساحة نسختين وتنزيل كل الأجزاء التالفة. أبقِ التفاصيل مفتوحة. يبقى الأصل كما هو."
                                else "New indexed direct downloads only. May need two copies of free space and data for all damaged blocks. Keep details open. Original retained.")},
                            dismissButton={TextButton(onClick={ask=false}){Text(if(ar)"إلغاء" else "Cancel")}},
                            confirmButton={TextButton(onClick={
                                ask=false
                                scope.launch {
                                    verifyingHash=true
                                    try {
                                        val count=coord.repairCopy(currentTask.id)
                                        statusBanner=if(count==0) (if(ar)"الملف سليم" else "File intact")
                                            else if(ar)"حُفظت نسخة Repaired في وجهة التنزيل · $count" else "Repaired copy in download destination · $count"
                                    } catch(e:kotlinx.coroutines.CancellationException){throw e}
                                      catch(_:Exception){ statusBanner=if(ar)"تعذّر الإصلاح. تحقّق من الفهرس والشبكة والمساحة ودعم الخادم." else "Repair unavailable. Check index, storage, network and range support." }
                                    finally {verifyingHash=false}
                                }
                            }){Text(if(ar)"فحص وإصلاح" else "Check and repair")}})
                    }
                    Spacer(Modifier.height(4.dp))
                    FilledTonalButton(
                        enabled = !verifyingHash,
                        onClick = {
                            scope.launch {
                                verifyingHash = true
                                val res = coord.verifyTaskFileSha256(currentTask.id)
                                verifyingHash = false
                                statusBanner = res.fold(
                                    onSuccess = { if (ar) "اكتمل حساب SHA-256" else "SHA-256 computed" },
                                    onFailure = { (if (ar) "فشل التحقق: " else "Verify failed: ") + (it.message ?: "") },
                                )
                            }
                        },
                    ) {
                        Text(
                            if (verifyingHash) (if (ar) "جاري حساب SHA-256..." else "Computing SHA-256...")
                            else (if (ar) "تحقق من سلامة الملف (SHA-256)" else "Verify File Integrity (SHA-256)"),
                        )
                    }
                }
            }

            InspectorSection(title = if (ar) "سجل العمليات (${attempts.size})" else "Activity Log (${attempts.size})", defaultExpanded = false) {
                if (attempts.isEmpty()) {
                    Text(if (ar) "لا توجد أحداث مسجلة بعد." else "No events logged yet.", style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant)
                } else {
                    attempts.take(12).forEach { a ->
                        Text(
                            "• ${formatTimestamp(a.time)} — ${InspectorRedactor.sanitize(a.reason)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        val report = InspectorRedactor.buildRedactedReport(currentTask, attempts, segments.size, fileInfo)
                        copyText("ADM Report", report, if (ar) "تم نسخ التقرير المنقّح (بدون رموز سرية)" else "Copied redacted report")
                    },
                ) {
                    Text(if (ar) "نسخ تقرير منقّح (بدون أسرار)" else "Copy Redacted Diagnostic Report")
                }
            }

            // 4. Destructive / Lifecycle Footer Actions
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (policy.canRedownloadFromScratch) {
                    OutlinedButton(onClick = { showRedownloadConfirm = true }) {
                        Text(if (ar) "إعادة التنزيل من الصفر" else "Redownload From Scratch")
                    }
                }
                if (policy.canCancel) {
                    OutlinedButton(onClick = { coord.cancel(currentTask.id); onDismiss() }) {
                        Text(if (ar) "إلغاء وحذف الأجزاء" else "Cancel & Clear Parts")
                    }
                }
                Button(
                    onClick = { showDeleteDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.errorContainer, contentColor = palette.onErrorContainer),
                ) {
                    Text(if (ar) "حذف..." else "Delete...")
                }
            }
        }
    }

    if (showRenameDialog && currentTask.state != State.COMPLETED) LiveRename(currentTask,coord) { showRenameDialog = false }
    else if (showRenameDialog) {
        var draft by remember(currentTask.name) { mutableStateOf(currentTask.name) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text(if (ar) "إعادة تسمية السجل" else "Rename Task") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(180) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        if (coord.renameTask(currentTask.id, draft).isSuccess) showRenameDialog = false
                    }
                }) { Text(if (ar) "حفظ" else "Save") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (showRedownloadConfirm) {
        AlertDialog(
            onDismissRequest = { showRedownloadConfirm = false },
            title = { Text(if (ar) "إعادة التنزيل من البداية؟" else "Redownload From Scratch?") },
            text = {
                Text(
                    if (ar) "سيتم حذف الأجزاء غير المكتملة والبدء من 0 بايت."
                    else "Partial temporary files will be cleared and transfer will restart from 0 bytes.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showRedownloadConfirm = false
                    scope.launch { coord.redownloadFromScratch(currentTask.id) }
                }) { Text(if (ar) "إعادة البدء" else "Restart") }
            },
            dismissButton = {
                TextButton(onClick = { showRedownloadConfirm = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(if (ar) "خيارات الحذف الآمن" else "Safe Delete Options") },
            text = {
                Text(
                    if (policy.canDeletePublishedFile) {
                        if (ar) "اختر ما إذا كنت تريد إزالة المهمة من القائمة فقط (يبقى الملف محفوظًا) أم حذف الملف من التخزين أيضًا."
                        else "Choose whether to remove only the queue entry (keeps the downloaded file) or also delete the file from storage."
                    } else {
                        if (ar) "سيتم حذف المهمة وملفاتها المؤقتة من القائمة."
                        else "Removes this task and its temporary partial files from the queue."
                    },
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        showDeleteDialog = false
                        coord.deleteRecordOnly(currentTask.id)
                        onDismiss()
                    }) {
                        Text(if (ar) "إزالة من القائمة فقط" else "Remove Entry Only")
                    }
                    if (policy.canDeletePublishedFile) {
                        TextButton(onClick = {
                            showDeleteDialog = false
                            scope.launch {
                                val res = coord.deleteWithPublishedFile(currentTask.id)
                                if (res.isSuccess) onDismiss()
                                else statusBanner = res.exceptionOrNull()?.message ?: "Storage refused delete"
                            }
                        }) {
                            Text(if (ar) "حذف الملف أيضًا" else "Delete File Too", color = palette.error)
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun InspectorSection(
    title: String,
    defaultExpanded: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(defaultExpanded) }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(if (expanded) "▲" else "▼", style = MaterialTheme.typography.labelMedium, color = palette.primary)
            }
            AnimatedVisibility(visible = expanded) {
                Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
            }
        }
    }
}

@Composable
private fun InspectorKv(label: String, value: String) {
    val palette = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant, modifier = Modifier.weight(0.42f))
        Text(
            value,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = palette.onSurface,
            modifier = Modifier.weight(0.58f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatTimestamp(ms: Long): String {
    if (ms <= 0L) return "—"
    return runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
    }.getOrDefault("$ms")
}
