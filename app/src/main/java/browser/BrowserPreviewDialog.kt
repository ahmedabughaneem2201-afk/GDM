package com.abdallahaler.admglass.browser

import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.request.ImageRequest
import com.abdallahaler.admglass.design.*
import com.abdallahaler.admglass.downloads.Formatters
import java.util.Locale

/**
 * In-App Pre-Download Media Preview Dialog (Section 8 — PREVIEW-01 & PREVIEW-02):
 * - Single active Media3 ExoPlayer with HLS/DASH/progressive support & explicit MIME type for extensionless URLs.
 * - Uses bounded data-saver buffer (`DefaultLoadControl`) so previewing on slow internet never drains quota.
 * - Strictly decoupled from download queue (NEVER creates a download task automatically!).
 * - Releases ExoPlayer cleanly on dismiss (`DisposableEffect.onDispose`) and handles audio focus.
 * - Images support pinch-to-zoom; GIF/Animated WebP play ONLY when opened in preview (never in the list!).
 */
@Composable
fun MediaPreviewDialog(
    candidate: MediaCandidate,
    onDismiss: () -> Unit,
    onDownload: (BrowserDownloadRequest) -> Unit,
    onOpenSource: (String) -> Unit,
) {
    val context = LocalContext.current
    val palette = MaterialTheme.colorScheme
    val ar = Locale.getDefault().language == "ar"
    var selectedVariant by remember(candidate.id) { mutableStateOf(candidate.variants.firstOrNull()) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .wrapContentHeight()
                .clip(RoundedCornerShape(26.dp)),
            color = palette.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Header
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            candidate.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val meta = buildList {
                            add(if (ar) candidate.category.labelAr else candidate.category.labelEn)
                            add(candidate.containerExt.uppercase())
                            candidate.sizeBytes?.let { b ->
                                val prefix = if (candidate.sizeKind == SizeKind.ESTIMATED) "~" else ""
                                add("$prefix${Formatters.bytes(b)}")
                            }
                            candidate.resolutionLabel?.let { add(it) }
                        }.joinToString(" • ")
                        Text(meta, style = MaterialTheme.typography.labelSmall, color = palette.primary)
                    }
                    TextButton(onClick = onDismiss) { Text(if (ar) "إغلاق" else "Close") }
                }

                // HLS / DASH Variant Selector when available
                if (candidate.variants.size > 1) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        candidate.variants.forEach { v ->
                            FilterChip(
                                selected = selectedVariant?.id == v.id,
                                onClick = { selectedVariant = v },
                                label = { Text(v.label) },
                            )
                        }
                    }
                }

                // Preview Body by Category
                when {
                    candidate.eligibility == DownloadEligibility.DRM_PROTECTED -> {
                        PreviewNoticeBox(
                            title = if (ar) "محتوى محمي بـ DRM" else "DRM-Protected Stream",
                            desc = if (ar) "لا يمكن معاينة أو تنزيل المحتوى المحمي بـ DRM داخل ADM Glass." else "DRM-protected streams cannot be previewed or bypassed.",
                            isError = true,
                        )
                    }
                    candidate.category in setOf(MediaCategory.VIDEO, MediaCategory.STREAM, MediaCategory.AUDIO) -> {
                        Media3StreamPreviewPlayer(
                            url = selectedVariant?.url ?: candidate.url,
                            mimeType = selectedVariant?.mimeType ?: candidate.mimeType,
                            isAudioOnly = candidate.category == MediaCategory.AUDIO || selectedVariant?.isAudioOnly == true,
                            ar = ar,
                            onOpenSource = { onOpenSource(candidate.sourcePage.ifBlank { candidate.url }) },
                        )
                    }
                    candidate.category == MediaCategory.IMAGE -> {
                        ZoomableImagePreview(url = candidate.url, contentDesc = candidate.title, ar = ar)
                    }
                    candidate.category == MediaCategory.GIF_ANIMATED -> {
                        AnimatedGifPreview(url = candidate.url, contentDesc = candidate.title, ar = ar)
                    }
                    else -> {
                        PreviewNoticeBox(
                            title = if (ar) "معاينة بيانات الملف (${candidate.containerExt.uppercase()})" else "File Metadata Preview (${candidate.containerExt.uppercase()})",
                            desc = if (ar) "هذا النوع (${candidate.mimeType ?: candidate.containerExt}) لا يُعرض داخليًا قبل التنزيل — يمكنك تنزيله وفتحه بالتطبيق المناسب."
                            else "This type (${candidate.mimeType ?: candidate.containerExt}) does not render inline before download — download it to open safely.",
                            isError = false,
                        )
                    }
                }

                // Footer Actions: Download This Item (never auto-downloads on preview!)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onOpenSource(candidate.sourcePage.ifBlank { candidate.url }) },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (ar) "المصدر" else "Source", maxLines = 1) }
                    Button(
                        enabled = candidate.eligibility == DownloadEligibility.READY,
                        onClick = {
                            onDownload(candidate.toDownloadRequest(selectedVariant = selectedVariant))
                            onDismiss()
                        },
                        modifier = Modifier.weight(1.4f),
                    ) {
                        Text(if (ar) "تنزيل هذا العنصر" else "Download This", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun Media3StreamPreviewPlayer(
    url: String,
    mimeType: String?,
    isAudioOnly: Boolean,
    ar: Boolean,
    onOpenSource: () -> Unit,
) {
    val context = LocalContext.current
    val palette = MaterialTheme.colorScheme
    var errorMsg by remember(url) { mutableStateOf<String?>(null) }
    var muted by remember(url) { mutableStateOf(false) }

    // Data-saver bounded load control (caps pre-buffering on slow internet)
    val exoPlayer = remember(url, mimeType) {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(2500, 12_000, 1500, 2500)
            .build()
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(if (isAudioOnly) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .build().apply {
                val itemBuilder = MediaItem.Builder().setUri(Uri.parse(url))
                if (!mimeType.isNullOrBlank()) itemBuilder.setMimeType(mimeType)
                setMediaItem(itemBuilder.build())
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        errorMsg = error.localizedMessage ?: error.errorCodeName
                    }
                })
                prepare()
                playWhenReady = true
            }
    }

    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(exoPlayer, owner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) exoPlayer.pause()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            runCatching {
                exoPlayer.stop()
                exoPlayer.release()
            }
        }
    }

    LaunchedEffect(muted, exoPlayer) {
        exoPlayer.volume = if (muted) 0f else 1f
    }

    if (errorMsg != null) {
        PreviewNoticeBox(
            title = if (ar) "تعذرت المعاينة المباشرة" else "Direct Preview Unavailable",
            desc = (if (ar) "قد يكون الرابط منتهيًا أو يتطلب صلاحية أو ترميزًا غير مدعوم: " else "Link may be expired, restricted, or unsupported codec: ") + errorMsg,
            isError = true,
        )
        TextButton(onClick = { errorMsg = null; exoPlayer.prepare(); exoPlayer.play() }) {
            Text(if (ar) "إعادة محاولة المعاينة" else "Retry preview")
        }
        TextButton(onClick = onOpenSource) { Text(if (ar) "فتح المصدر الأصلي" else "Open Original Source") }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(if (isAudioOnly) 110.dp else 230.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.Black),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = exoPlayer
                            useController = true
                            controllerAutoShow = true
                        }
                    },
                    update = { view ->
                        if (view.player !== exoPlayer) view.player = exoPlayer
                    },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (ar) "معاينة محدودة الذاكرة المؤقتة (لا تنشئ مهمة تنزيل)" else "Buffered preview (does not enqueue download)",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { muted = !muted }) {
                    Text(if (muted) (if (ar) "إلغاء الكتم" else "Unmute") else (if (ar) "كتم" else "Mute"))
                }
            }
        }
    }
}

@Composable
private fun ZoomableImagePreview(url: String, contentDesc: String, ar: Boolean) {
    var scale by remember(url) { mutableFloatStateOf(1f) }
    var offset by remember(url) { mutableStateOf(Offset.Zero) }
    val state = rememberTransformableState { zoomChange, panChange, _ ->
        scale = (scale * zoomChange).coerceIn(1f, 4f)
        offset = if (scale > 1.02f) offset + panChange else Offset.Zero
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(280.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color.Black.copy(alpha = 0.85f))
                .transformable(state = state),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(url)
                    .crossfade(true)
                    .size(1440)
                    .build(),
                contentDescription = contentDesc,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
        }
        Text(
            if (ar) "يمكنك التكبير بإصبعين (${(scale * 100).toInt()}%)" else "Pinch to zoom (${(scale * 100).toInt()}%)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AnimatedGifPreview(url: String, contentDesc: String, ar: Boolean) {
    val context = LocalContext.current
    val gifLoader = remember(context) {
        ImageLoader.Builder(context)
            .components {
                if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory())
                else add(GifDecoder.Factory())
            }
            .build()
    }
    DisposableEffect(gifLoader) {
        onDispose { gifLoader.shutdown() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(260.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color.Black.copy(alpha = 0.85f)),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(url).size(960).build(),
                imageLoader = gifLoader,
                contentDescription = contentDesc,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Text(
            if (ar) "تشغيل GIF / الصورة المتحركة داخل المعاينة فقط لتوفير البطارية" else "Animated playback runs inside preview only to save battery",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PreviewNoticeBox(title: String, desc: String, isError: Boolean) {
    val palette = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isError) palette.errorContainer.copy(alpha = 0.65f) else palette.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (isError) palette.onErrorContainer else palette.onSurface,
            )
            Text(
                desc,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) palette.onErrorContainer else palette.onSurfaceVariant,
            )
        }
    }
}
