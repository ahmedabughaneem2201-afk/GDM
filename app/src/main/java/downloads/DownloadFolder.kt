package com.abdallahaler.admglass.downloads

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abdallahaler.admglass.engine.batch.GroupedQueueView
import com.abdallahaler.admglass.engine.batch.SecureLinkPolicy

internal fun folderSegment(input: String?) = input?.trim()?.takeIf { it.isNotEmpty() }?.let {
    SecureLinkPolicy.sanitizeFolderSegment(it, "").ifBlank { null }
}

internal fun GroupedQueueView.singleEpisodesAsFiles(): GroupedQueueView {
    val singles = seriesGroups.filter { it.uniqueEpisodeCount <= 1 }.flatMap { group -> group.allTasks.map { it.id } }.toSet()
    return copy(
        seriesGroups = seriesGroups.filter { it.uniqueEpisodeCount > 1 },
        standaloneTaskIds = standaloneTaskIds + singles,
        groupedTaskIds = groupedTaskIds - singles,
    )
}

/** Pure-JVM file-type subfolder router inspired by AB Download Manager & Seal (ADM-030-C31). */
internal object CategoryFolderRouter {
    private val videoExts = setOf("mp4", "mkv", "webm", "avi", "mov", "flv", "wmv", "m4v", "ts", "3gp")
    private val audioExts = setOf("mp3", "m4a", "opus", "ogg", "flac", "wav", "aac", "wma")
    private val docExts = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "epub", "csv", "md", "rtf")
    private val archiveExts = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso")
    private val apkExts = setOf("apk", "xapk", "apks", "apkm")
    private val imageExts = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "svg", "heic", "avif")

    val defaultCategories = listOf("Video", "Audio", "Documents", "Archives", "APK", "Images")

    fun subfolderFor(filename: String?, mimeType: String? = null): String? {
        val ext = filename?.substringAfterLast('.', "")?.lowercase()?.trim().orEmpty()
        when {
            ext in videoExts -> return "Video"
            ext in audioExts -> return "Audio"
            ext in docExts -> return "Documents"
            ext in archiveExts -> return "Archives"
            ext in apkExts -> return "APK"
            ext in imageExts -> return "Images"
        }
        val m = mimeType?.lowercase().orEmpty()
        return when {
            m.startsWith("video/") -> "Video"
            m.startsWith("audio/") -> "Audio"
            m.startsWith("image/") -> "Images"
            m == "application/vnd.android.package-archive" -> "APK"
            m == "application/pdf" || m.startsWith("text/") -> "Documents"
            m.contains("zip") || m.contains("compressed") || m.contains("tar") || m.contains("7z") -> "Archives"
            else -> null
        }
    }
}

/** Remembers up to 4 most-recently used download subfolders for 1-tap selection. */
object RecentFoldersStore {
    private const val PREFS = "recent_folders"
    private const val KEY = "items"

    fun list(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "")
            .orEmpty()
            .split('\n')
            .mapNotNull { folderSegment(it) }
            .distinct()
            .take(4)

    fun record(context: Context, folder: String?) {
        val clean = folderSegment(folder) ?: return
        val next = (listOf(clean) + list(context).filterNot { it.equals(clean, ignoreCase = true) }).take(4)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, next.joinToString("\n"))
            .apply()
    }
}

@Composable
internal fun FolderButton(value: String, ar: Boolean, save: (String) -> Unit) {
    val context = LocalContext.current
    var editing by remember { mutableStateOf(false) }
    TextButton(onClick = { editing = true }) {
        Text(value.ifBlank { if (ar) "مجلد الحفظ" else "Folder" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (!editing) return
    var draft by remember { mutableStateOf(value) }
    val recent = remember(editing) { RecentFoldersStore.list(context) }
    val clean = folderSegment(draft)
    AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text(if (ar) "مجلد داخل وجهة التنزيل" else "Subfolder in download destination") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    draft,
                    { draft = it.take(80) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (ar) "اسم المجلد" else "Folder name") },
                    supportingText = { Text(clean ?: if (ar) "اتركه فارغًا للوجهة الافتراضية" else "Leave empty for default") },
                )
                if (recent.isNotEmpty()) {
                    Text(if (ar) "الأخيرة" else "Recent", style = MaterialTheme.typography.labelSmall)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        recent.forEach { r ->
                            AssistChip(onClick = { draft = r }, label = { Text(r, maxLines = 1) })
                        }
                    }
                }
                Text(if (ar) "تصنيفات سريعة" else "Quick categories", style = MaterialTheme.typography.labelSmall)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Video", "Audio", "Documents", "Archives").forEach { cat ->
                        AssistChip(onClick = { draft = cat }, label = { Text(cat, maxLines = 1) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = draft.isBlank() || clean != null,
                onClick = {
                    val final = clean.orEmpty()
                    if (final.isNotEmpty()) RecentFoldersStore.record(context, final)
                    save(final)
                    editing = false
                },
            ) {
                Text(if (ar) "حفظ" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = { editing = false }) { Text(if (ar) "إلغاء" else "Cancel") }
        },
    )
}
