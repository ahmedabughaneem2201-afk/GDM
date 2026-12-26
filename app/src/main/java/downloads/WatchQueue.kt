package com.abdallahaler.admglass.downloads

import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task

internal fun State.queueRank() = when (this) {
    State.DOWNLOADING -> 0
    State.ANALYZING, State.MERGING, State.VERIFYING -> 1
    State.QUEUED, State.WAITING_NETWORK -> 2
    State.PAUSED -> 3
    State.FAILED, State.CANCELLED -> 4
    State.COMPLETED -> 5
}

internal fun Task.videoFile() = mimeType?.startsWith("video/", true) == true ||
    name.substringAfterLast('.', "").lowercase() in setOf("mp4","mkv","webm","m4v","mov","ts","3gp")

internal fun Task.previewCandidate() = state in setOf(State.DOWNLOADING, State.PAUSED, State.WAITING_NETWORK) &&
    (videoFile() || (formatSelector != null && mimeType?.startsWith("audio/") != true))

@androidx.compose.runtime.Composable
internal fun WatchButton(task: Task, ar: Boolean) {
    androidx.compose.foundation.layout.FlowRow {
        PlayerAction(task, ar, false)
        PlayerAction(task, ar, true)
    }
}

@androidx.compose.runtime.Composable
internal fun PlayerAction(task: Task, ar: Boolean, external: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val checking = androidx.compose.runtime.remember(task.id) { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.material3.TextButton(enabled = !checking.value, onClick = {
        checking.value = true
        scope.launch {
            try {
                val view = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    PartialVideo.prepare(context, task, internal = !external)
                }
                val uri = view?.data
                if (view == null || uri == null) {
                    val message = when {
                        task.formatSelector != null -> if (ar) "الفيديو غير جاهز. قد يحتاج دمج الصوت والصورة." else "Waiting for video data or merging."
                        task.state == State.PAUSED -> if (ar) "استأنف التنزيل لتوفير أجزاء المعاينة." else "Resume to make more video data available."
                        external && task.transferEngineId?.contains("Zajil",true)==true ->
                            if(ar) "لا توجد خريطة للأجزاء. استخدم وضع المشاهدة وOkHttp للفيديوهات الجديدة." else "No range map. Use Watch mode and OkHttp for new videos."
                        else -> if (ar) "انتظر وصول بداية الفيديو. بعض الملفات تحتاج اكتمال التنزيل." else "Waiting for the video header. Some files must finish first."
                    }
                    android.widget.Toast.makeText(context,message,android.widget.Toast.LENGTH_LONG).show()
                } else if (external) {
                    context.startActivity(android.content.Intent.createChooser(view,if(ar)"فتح بواسطة" else "Open with"))
                } else com.abdallahaler.admglass.player.MediaPlayerActivity.open(
                    context, uri.toString(), task.name, internalOnly = true, previewId = task.id)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                android.widget.Toast.makeText(context, if (ar) "تعذرت المعاينة حالياً" else "Preview unavailable", 1).show()
            } finally { checking.value = false }
        }
    }) {
        if (!external) com.abdallahaler.admglass.design.GlassIcon(com.abdallahaler.admglass.design.AdmIcon.Play, size = 18.dp)
        androidx.compose.material3.Text(if (checking.value) " …" else if(external) { if(ar)"فتح بواسطة" else "Open with" } else if (ar) " مشاهدة" else " Watch")
    }
}
