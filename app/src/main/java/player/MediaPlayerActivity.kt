package com.abdallahaler.admglass.player

import android.content.Context
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import android.content.pm.ActivityInfo
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.abdallahaler.admglass.design.*
import com.abdallahaler.admglass.settings.AppearancePrefs
import com.abdallahaler.admglass.settings.appearancePrefsFlow
import java.security.MessageDigest

/**
 * Internal AndroidX Media3 (ExoPlayer) media player:
 * - Follows user's selected ADM Glass color palette (`AppearancePrefs`).
 * - Persists resume playback position safely per URI SHA-256 key.
 * - Supports playback speed cycling (0.75x / 1.0x / 1.25x / 1.5x / 2.0x).
 * - Supports external subtitle loading (.srt / .vtt via SAF OpenDocument).
 * - Preserves 1-tap MPV67 / external player handoff.
 */
class MediaPlayerActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_URI = "adm_uri"
        private const val EXTRA_TITLE = "adm_title"
        private const val PREF_PLAYBACK = "adm_player_positions"
        private val SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        private const val MPV67="app.satr.player.glass"

        private fun mpvIntent(context: Context, raw: String, title: String):Intent? {
            val parsed=Uri.parse(raw)
            val shared=when(parsed.scheme){
                "content" -> parsed
                "file" -> runCatching { FileProvider.getUriForFile(context,
                    "${context.packageName}.fileprovider", File(requireNotNull(parsed.path))) }.getOrNull()?:return null
                else -> return null
            }
            val mime=android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(title.substringAfterLast('.').lowercase())
            val view=Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(shared,mime?.takeIf { it.startsWith("audio/") || it.startsWith("video/") }?:"video/*")
                setPackage(MPV67)
                putExtra("title",title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            return view.takeIf{it.resolveActivity(context.packageManager)!=null}
        }

        fun isPlayableMedia(fileName: String): Boolean {
            val n = fileName.lowercase()
            return n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".webm") ||
                n.endsWith(".mov") || n.endsWith(".avi") || n.endsWith(".ts") ||
                n.endsWith(".m4v") || n.endsWith(".3gp") || n.endsWith(".mp3") ||
                n.endsWith(".m4a") || n.endsWith(".aac") || n.endsWith(".opus") ||
                n.endsWith(".flac") || n.endsWith(".wav") || n.endsWith(".ogg")
        }

        fun open(context: Context, uriString: String, title: String, internalOnly:Boolean=false, previewId:Long?=null) {
            if(!internalOnly) {
                val external=runCatching{mpvIntent(context,uriString,title)}.getOrNull()
                if(external!=null && runCatching{context.startActivity(external)}.isSuccess) return
            }
            val intent = Intent(context, MediaPlayerActivity::class.java).apply {
                previewId?.let { putExtra("previewId", it) }
                putExtra(EXTRA_URI, uriString)
                putExtra(EXTRA_TITLE, title)
            }
            context.startActivity(intent)
        }

        private fun posKey(uriString: String): String =
            MessageDigest.getInstance("SHA-256").digest(uriString.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    }

    private var player: ExoPlayer? = null
    private var activeUriStr: String = ""

    private var pip by mutableStateOf(false)

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pip = isInPictureInPictureMode
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val uriStr = intent.getStringExtra(EXTRA_URI)
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "ADM Glass Player"
        if (uriStr.isNullOrBlank()) {
            finish()
            return
        }
        val previewId = intent.getLongExtra("previewId", -1L)
        val preview = previewId >= 0
        activeUriStr = if (preview) "partial:$previewId:$title" else uriStr
        val prefs = getSharedPreferences(PREF_PLAYBACK, Context.MODE_PRIVATE)
        val savedPosMs = prefs.getLong(posKey(activeUriStr), 0L).coerceAtLeast(0L)

        val builder = ExoPlayer.Builder(this)
        val video = Uri.parse(uriStr)
        val liveRanges = if (preview) com.abdallahaler.admglass.downloads.PartialVideo.ranges(video) else null
        liveRanges?.let { ranges ->
            val base = androidx.media3.datasource.DefaultDataSource.Factory(this)
            val factory = androidx.media3.datasource.DataSource.Factory {
                PreviewSource(base.createDataSource(), video, ranges)
            }
            builder.setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(factory))
        }
        var failed by mutableStateOf(false)
        val exo = builder.setSeekBackIncrementMs(10000L).setSeekForwardIncrementMs(10000L).build().apply {
            addListener(object : androidx.media3.common.Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) { failed = true }
            })
            setMediaItem(MediaItem.fromUri(Uri.parse(uriStr)))
            prepare()
            if (savedPosMs > 2_000L) seekTo(savedPosMs)
            playWhenReady = true
        }
        player = exo

        val ar = java.util.Locale.getDefault().language == "ar"
        setContent {
            val ap by remember { appearancePrefsFlow() }.collectAsState(AppearancePrefs())
            val scheme = remember(ap.themeName, ap.customThemeSerialized, ap.amoled) {
                val custom = if (ap.themeName == "CUSTOM") ap.parsedCustomTheme else null
                if (custom != null) custom.darkColorScheme(ap.amoled)
                else (AppTheme.entries.find { it.name == ap.themeName } ?: AppTheme.Tidal).getDarkColorScheme()
            }
            var speedIdx by remember { mutableIntStateOf(1) } // 1.0x default
            var subAttached by remember { mutableStateOf(false) }

            val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { subUri ->
                if (subUri != null) {
                    val mime = when {
                        subUri.toString().lowercase().endsWith(".vtt") -> MimeTypes.TEXT_VTT
                        subUri.toString().lowercase().endsWith(".ass") || subUri.toString().lowercase().endsWith(".ssa") -> MimeTypes.TEXT_SSA
                        else -> MimeTypes.APPLICATION_SUBRIP
                    }
                    val curPos = exo.currentPosition
                    val wasPlaying = exo.isPlaying
                    val subCfg = MediaItem.SubtitleConfiguration.Builder(subUri)
                        .setMimeType(mime)
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                    val itemWithSub = MediaItem.Builder()
                        .setUri(Uri.parse(uriStr))
                        .setSubtitleConfigurations(listOf(subCfg))
                        .build()
                    exo.setMediaItem(itemWithSub, curPos)
                    exo.prepare()
                    exo.playWhenReady = wasPlaying
                    subAttached = true
                }
            }

            val external=remember(uriStr){runCatching{mpvIntent(this@MediaPlayerActivity,uriStr,title)}.getOrNull()}
            var controls by remember { mutableStateOf(true) }
            var mode by remember { mutableIntStateOf(0) }
            val modes=listOf(AspectRatioFrameLayout.RESIZE_MODE_FIT,AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
                AspectRatioFrameLayout.RESIZE_MODE_FILL)
            val labels=if(ar)listOf("احتواء","قصّ","تمديد") else listOf("Fit","Crop","Stretch")
            MaterialTheme(colorScheme = scheme) {
                Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                this.player = exo
                                useController = true
                                setShowNextButton(false)
                                setShowPreviousButton(false)
                                setControllerVisibilityListener(PlayerView.ControllerVisibilityListener {
                                    controls=it==android.view.View.VISIBLE
                                })
                            }
                        },
                        update={it.resizeMode=modes[mode]; it.useController = !pip},
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (!failed && !pip) {
                        var indicator by remember { mutableStateOf("") }
                        for (brightness in listOf(true, false)) {
                            Box(Modifier.align(if (brightness) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight)
                                .fillMaxHeight(.46f).fillMaxWidth(.2f).pointerInput(brightness) {
                                    val audio = getSystemService(android.media.AudioManager::class.java) ?: return@pointerInput
                                    val stream = android.media.AudioManager.STREAM_MUSIC
                                    val max = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
                                    var level = 0f
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            level = if (brightness) window.attributes.screenBrightness.takeIf { it >= 0f }
                                                ?: (android.provider.Settings.System.getInt(contentResolver,
                                                    android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) / 255f)
                                            else audio.getStreamVolume(stream).toFloat() / max
                                        },
                                        onDragEnd = { indicator = "" }, onDragCancel = { indicator = "" }
                                    ) { change, dy ->
                                        change.consume()
                                        level = (level - dy / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        if (brightness) window.attributes = window.attributes.apply { screenBrightness = level.coerceAtLeast(.03f) }
                                        else runCatching { audio.setStreamVolume(stream, (level * max + .5f).toInt(), 0) }
                                        val name = if (brightness) (if (ar) "السطوع" else "Brightness") else (if (ar) "الصوت" else "Volume")
                                        indicator = "$name  ${(level * 100).toInt()}%"
                                    }
                                })
                        }
                        if (indicator.isNotBlank()) Text(indicator, color = Color.White,
                            modifier = Modifier.align(Alignment.Center).background(Color.Black.copy(alpha=.7f)).padding(12.dp))
                    }
                    if (failed && !pip) Column(Modifier.align(Alignment.Center).background(Color.Black).padding(16.dp)) {
                        Text(when {
                            preview && ar -> "قد تكون أجزاء الفيديو أو الفهرس غير جاهزة. انتظر التحميل أو الدمج ثم أعد المحاولة."
                            preview -> "Video data or index may be missing. Retry after downloading or merging."
                            ar -> "تعذّر تشغيل الملف"
                            else -> "Unable to play this file"
                        }, color = Color.White)
                        androidx.compose.material3.TextButton(onClick = {
                            failed = false
                            exo.prepare()
                            exo.play()
                        }) { Text(if (ar) "إعادة المحاولة" else "Retry") }
                    }
                    if((controls || failed) && !pip) Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha=.66f)).padding(horizontal=8.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically){
                            androidx.compose.material3.TextButton(onClick={finish()}) {
                                Text(if(ar)"رجوع" else "Back",color=Color.White)
                            }
                            Text(title,color=Color.White,style=MaterialTheme.typography.titleSmall,
                                modifier=Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis)
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom=6.dp),
                            horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically){
                            @Composable fun action(label:String,click:()->Unit){
                                GlassButton(source=null,onClick=click,tint=Color.White.copy(alpha=.14f),contentColor=Color.White){
                                    Text(label,maxLines=1,style=MaterialTheme.typography.labelMedium)
                                }
                            }
                            if (packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
                                action(if (ar) "نافذة عائمة" else "Picture in picture") {
                                    runCatching { enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().build()) }
                                }
                            }
                            action(if(ar)"تدوير" else "Rotate"){
                                requestedOrientation=if(resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE)
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            }
                            action(labels[mode]){mode=(mode+1)%modes.size}
                            action("${SPEEDS[speedIdx]}×"){
                                speedIdx=(speedIdx+1)%SPEEDS.size
                                exo.playbackParameters=PlaybackParameters(SPEEDS[speedIdx])
                            }
                            action((if(ar)"ترجمة" else "Subs")+if(subAttached)" ✓" else ""){
                                subtitlePicker.launch(arrayOf("*/*"))
                            }
                            if(external!=null)action("MPV67"){
                                savePlaybackPosition()
                                if(runCatching{startActivity(external)}.isSuccess)exo.pause()
                            }
                        }
                        if (liveRanges != null) RangeStrip(liveRanges, ar)
                    }
                }
            }
        }
    }

    private fun savePlaybackPosition() {
        val exo = player ?: return
        if (activeUriStr.isBlank()) return
        val pos = exo.currentPosition
        val dur = exo.duration
        val prefs = getSharedPreferences(PREF_PLAYBACK, Context.MODE_PRIVATE)
        if (dur > 0 && pos >= dur - 3_000L) {
            prefs.edit().remove(posKey(activeUriStr)).apply()
        } else if (pos > 2_000L) {
            prefs.edit().putLong(posKey(activeUriStr), pos).apply()
        }
    }

    override fun onStop() {
        super.onStop()
        savePlaybackPosition()
        player?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        savePlaybackPosition()
        player?.release()
        player = null
    }
}

@Composable
private fun RangeStrip(ranges: com.abdallahaler.admglass.engine.OkHttpDirectEngine.PreviewRanges, ar: Boolean) {
    var coverage by remember(ranges) { mutableStateOf(ranges.coverage()) }
    LaunchedEffect(ranges) {
        while (ranges.active) {
            coverage = ranges.coverage()
            kotlinx.coroutines.delay(500)
        }
        coverage = ranges.coverage()
    }
    val total = coverage.total.takeIf { it > 0 } ?: return
    val percent = (coverage.written.sumOf { it.last - it.first + 1 } * 100.0 / total).toInt()
    val label = if (ar) "بيانات الفيديو المحمّلة" else "Video bytes downloaded"
    val waiting = if (coverage.waiting && ranges.active)
        (if (ar) " · بانتظار الجزء المطلوب" else " · Waiting for requested range") else ""
    Text("$label  $percent%$waiting", style = MaterialTheme.typography.labelSmall, color = Color.White)
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(5.dp)) {
        drawRect(Color.White.copy(alpha = .22f))
        for (span in coverage.written) {
            val start = size.width * span.first / total
            val end = size.width * (span.last + 1) / total
            drawRect(Color(0xFF8AEADC), androidx.compose.ui.geometry.Offset(start, 0f),
                androidx.compose.ui.geometry.Size(end - start, size.height))
        }
    }
}
