package com.abdallahaler.admglass.downloads

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task
import com.abdallahaler.admglass.engine.FilenameSanitizer
import kotlinx.coroutines.launch
import java.util.Locale

internal fun Task.liveRenameAllowed() = state in setOf(State.DOWNLOADING, State.QUEUED, State.PAUSED,
    State.WAITING_NETWORK, State.FAILED, State.ANALYZING) && formatSelector?.startsWith("subs:") != true

private fun extensionOf(name: String) = name.substringAfterLast('.', "").takeIf {
    it.matches(Regex("[A-Za-z0-9]{1,10}")) && !it.all(Char::isDigit)
}

internal fun chosenFilename(original: String, requested: String): String {
    require(requested.trim(' ','.','-').isNotEmpty() && requested.none { it == '/' || it == '\\' || it.isISOControl() })
    val ext = extensionOf(original)
    val stem = if (ext != null && requested.trim().endsWith(".$ext",true)) requested.trim().dropLast(ext.length+1) else requested
    require(stem.isNotBlank())
    return FilenameSanitizer.sanitize(stem,ext)
}

internal fun publishedMediaName(task: Task, actual: String): String {
    if (task.filenameOrigin != "USER_MANUAL" && task.filenameOrigin != "SERIES_UPDATE" && task.filenameOrigin != "BROWSER_EXPLORER") return actual
    val ext = extensionOf(actual) ?: return task.name
    val stem = if (extensionOf(task.name) == null) task.name else task.name.substringBeforeLast('.')
    return FilenameSanitizer.sanitize(stem,ext)
}

@Composable
internal fun LiveRename(task: Task, coord: DownloadCoordinator, close: () -> Unit) {
    val ar = Locale.getDefault().language == "ar"
    val scope = rememberCoroutineScope()
    val ext = extensionOf(task.name)
    var value by remember(task.id) { mutableStateOf(if (ext != null) task.name.substringBeforeLast('.') else task.name) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val preview = runCatching { chosenFilename(task.name,value) }.getOrNull()
    AlertDialog(onDismissRequest = { if (!busy) close() },
        title = { Text(if (ar) "إعادة تسمية الملف" else "Rename download") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value, { value=it.take(180); failed=false }, singleLine=true, enabled=!busy,
                    isError = failed || preview == null, modifier = Modifier.fillMaxWidth(),
                    label={ Text(if (ar) "الاسم الجديد" else "New name") })
                preview?.let { Text(it, color=MaterialTheme.colorScheme.primary) }
                Text(if (ar) "يستمر التنزيل ويُحفظ الملف بالاسم الجديد وامتداد الصيغة النهائية." else
                    "The transfer continues. The saved file uses the new name and final format extension.")
                if (failed) Text(if (ar) "الاسم مستخدم أو بدأت مرحلة الحفظ. تحقّق من حالة المهمة." else
                    "Name taken or saving has started. Check the task.", color=MaterialTheme.colorScheme.error)
            }
        }, confirmButton = { Button(enabled=!busy && preview != null && task.liveRenameAllowed(),onClick={
            busy=true
            scope.launch {
                val result=coord.renameTask(task.id,value)
                busy=false
                if (result.isSuccess) close() else failed=true
            }
        }) { Text(if(ar) "حفظ" else "Save") } },
        dismissButton={ TextButton(enabled=!busy,onClick=close) { Text(if(ar) "إلغاء" else "Cancel") } })
}
