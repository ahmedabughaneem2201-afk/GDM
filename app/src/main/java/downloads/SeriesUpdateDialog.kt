package com.abdallahaler.admglass.downloads

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abdallahaler.admglass.browser.journalKey
import com.abdallahaler.admglass.browser.safeDownloadUrl
import com.abdallahaler.admglass.engine.batch.QueueSeriesSummary
import kotlinx.coroutines.launch

@Composable
internal fun SeriesUpdateDialog(series: QueueSeriesSummary, ar: Boolean, coord: DownloadCoordinator,
                                open: (String) -> Unit, close: () -> Unit) {
    val prefs = LocalContext.current.getSharedPreferences("series-sources",Context.MODE_PRIVATE)
    val key = series.groupKey
    val context=LocalContext.current
    var watching by remember(key){mutableStateOf(context.watch().getInt("season:$key",-1))}
    val scope = rememberCoroutineScope()
    var url by remember(key) { mutableStateOf(prefs.getString(key,"").orEmpty()) }
    var season by remember(key) { mutableStateOf((series.seasons.maxOfOrNull { it.seasonNumber } ?: 1).toString()) }
    var manual by remember(key) { mutableStateOf("") }
    var rows by remember(key) { mutableStateOf(emptyList<SeriesEntry>()) }
    var chosen by remember(key) { mutableStateOf(emptySet<String>()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun clear() { rows = emptyList(); chosen = emptySet(); message = "" }
    AlertDialog(onDismissRequest = { if (!busy) close() },
        title = { Text(if (ar) "تحديث · ${series.title}" else "Update · ${series.title}", maxLines=2, overflow=TextOverflow.Ellipsis) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max=440.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                item {
                    Text(if (ar) "ألصق رابط صفحة مسلسل، قائمة تشغيل أو حلقة مباشرة. تُضاف اختياراتك متوقفة." else
                        "Paste a series page, playlist or episode file. Selected episodes are added paused.",style=MaterialTheme.typography.bodySmall)
                    OutlinedTextField(url,{ url=it.trim().take(4096); clear() },enabled=!busy, singleLine=true,
                        label={ Text(if(ar) "رابط التحديث" else "Source URL") })
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(season,{ season=it.filter(Char::isDigit).take(2);clear() },Modifier.weight(1f),
                            enabled=!busy,singleLine=true,label={ Text(if(ar) "الموسم" else "Season") })
                        OutlinedTextField(manual,{ manual=it.filter(Char::isDigit).take(4);clear() },Modifier.weight(1f),
                            enabled=!busy,singleLine=true,label={ Text(if(ar) "حلقة مفردة" else "Single ep.") })
                    }
                    Button(enabled=!busy && safeDownloadUrl(url) && season.toIntOrNull()!=null,onClick={
                        clear()
                        busy=true
                        scope.launch {
                            try {
                                val found=SeriesSource.inspect(url,season.toInt(),manual.toIntOrNull())
                                rows=SeriesSource.fresh(series,found)
                                message=when {
                                    found.isEmpty() -> if(ar) "لم أجد حلقات مرقّمة. افتح الصفحة في المتصفح أو أدخل رقم الحلقة للرابط المباشر." else "No numbered episodes. Open the page or enter an episode number for a file."
                                    rows.isEmpty() -> if(ar) "لا حلقات جديدة ضمن النتائج" else "No new episodes in results"
                                    else -> if(ar) "الجديد ${rows.size} · اختر ما تريد إضافته" else "${rows.size} new · select episodes"
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { message=if(ar) "تعذّر الفحص. جرّب المتصفح." else "Check failed. Try the browser." }
                            finally { busy=false }
                        }
                    }) { Text(if(ar) "فحص الجديد" else "Check for episodes") }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (safeDownloadUrl(url)) {
                        TextButton(enabled=!busy,onClick={ open(url) }) { Text(if(ar) "فتح في المتصفح" else "Open in browser") }
                        if (journalKey(url,false) != null) TextButton(enabled=!busy,onClick={
                            if(prefs.getString(key,null)!=url){context.scheduleSeries(key,null);watching=-1}
                            prefs.edit().putString(key,url).apply()
                            message=if(ar) "حُفظ رابط الفحص محليًا" else "Source saved locally"
                        }) { Text(if(ar) "حفظ الرابط للمرة القادمة" else "Remember source") }
                    }
                    if(watching>=0 || (url.startsWith("https://") && prefs.getString(key,null)==url && season.toIntOrNull()!=null)) {
                        TextButton(enabled=!busy,onClick={
                            val next=if(watching>=0)null else season.toIntOrNull()
                            if(next!=null && !context.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled())
                                message=if(ar)"فعّل إشعارات التطبيق أولًا" else "Enable app notifications first"
                            else if(context.scheduleSeries(key,next)){watching=next?:-1;message=""}
                            else message=if(ar)"تعذّرت الجدولة" else "Scheduling failed"
                        }){Text(if(watching>=0) (if(ar)"إيقاف المتابعة · موسم $watching" else "Stop watching · S$watching")
                                else if(ar)"تنبيه كل ١٢ ساعة تقريبًا · شبكة غير محدودة" else "Notify every ~12 h · unmetered")}
                    }
                    if (prefs.contains(key)) TextButton(enabled=!busy,onClick={
                        context.scheduleSeries(key,null);watching=-1; prefs.edit().remove(key).apply();url="";clear()
                    }) { Text(if(ar) "نسيان الرابط" else "Forget source") }
                    if (message.isNotBlank()) Text(message,color=MaterialTheme.colorScheme.primary)
                    if (rows.any { it.canQueue }) TextButton(enabled=!busy,onClick={
                        chosen=if(chosen.isEmpty()) rows.filter { it.canQueue }.map { it.code }.toSet() else emptySet()
                    }) { Text(if (ar) "تحديد المتاح / إلغاء" else "Select available / Clear") }
                }
                items(rows,key={ it.code }) { row ->
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(row.code + " · " + java.net.URI(row.url).host,style=MaterialTheme.typography.labelMedium)
                            Text(row.label, maxLines=2,overflow=TextOverflow.Ellipsis)
                        }
                        if (row.canQueue) Checkbox(row.code in chosen,enabled=!busy,onCheckedChange={
                            chosen=if(it) chosen+row.code else chosen-row.code
                        }) else TextButton(enabled=!busy,onClick={open(row.url)}) { Text(if(ar) "فتح" else "Open") }
                    }
                }
            }
        },
        confirmButton = { Button(enabled=!busy && chosen.isNotEmpty(),onClick={
            busy=true
            scope.launch {
                try {
                    val count=coord.appendEpisodes(series,rows.filter { it.code in chosen })
                    clear()
                    message=if(ar) "أضيفت $count حلقة متوقفة. استأنفها من قائمة التنزيلات." else "Added $count paused. Resume from Downloads."
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { message=if(ar) "تعذّرت الإضافة. أعد الفحص." else "Could not finish. Check again." }
                finally { busy=false }
            }
        }) { Text((if(ar) "إضافة " else "Add ") + chosen.size) } },
        dismissButton = { TextButton(enabled=!busy,onClick=close) { Text(if(ar) "إغلاق" else "Close") } })
}
