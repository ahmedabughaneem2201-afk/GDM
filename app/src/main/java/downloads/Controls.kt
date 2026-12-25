package com.abdallahaler.admglass.downloads

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task

@Composable internal fun TransferDialog(task:Task,coord:DownloadCoordinator,ar:Boolean,close:()->Unit){
    var cap by remember { mutableStateOf(coord.cap(task.id).toString()) }
    var priority by remember { mutableStateOf(coord.priority(task.id)) }
    AlertDialog(onDismissRequest=close,title={Text(if(ar)"سياسة التنزيل" else "Transfer settings")},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            Text(task.name,maxLines=2)
            OutlinedTextField(cap,{cap=it.filter(Char::isDigit).take(7)},singleLine=true,
                label={Text(if(ar)"الحد KiB/s · صفر لإلغاء الحد" else "KiB/s · 0 for default")})
            Text(if(ar)"تُطبَّق السرعة عند البدء أو الاستئناف. الأولوية لترتيب الانتظار." else
                "Rate applies on start or resume. Priority affects queued tasks.")
            listOf(-1,0,1).forEach { n ->
                FilterChip(selected=priority==n,onClick={priority=n},label={
                    Text((if(ar)listOf("منخفضة","عادية","عالية") else listOf("Low","Normal","High"))[n+1])
                })
            }
        }},
        confirmButton={TextButton(enabled=(cap.toIntOrNull()?:-1) in 0..1000000,onClick={
            coord.configure(task.id,cap.toInt(),priority);close()
        }){Text(if(ar)"حفظ" else "Save")}},
        dismissButton={TextButton(onClick=close){Text(if(ar)"إلغاء" else "Cancel")}})
}

internal fun diagnosis(t:Task, ar:Boolean):String {
    val p=t.problem.orEmpty().uppercase()
    return when {
        isExpiredProblem(p) -> if(ar)"رابط منتهي محتمل · تحقّق من رابط بديل" else "Possibly expired · verify a new link"
        "SPACE" in p || "ENOSPC" in p -> if(ar)"حرّر مساحة ثم استأنف" else "Free disk space before resuming"
        "CERTIFICATE" in p -> if(ar)"تحقق من الساعة وشهادة الموقع" else "Check device time and server certificate"
        "PUBLISH" in p -> if(ar)"تحقق من إذن مجلد الحفظ والمساحة" else "Check folder access and free space"
        "NETWORK" in p || t.state==State.WAITING_NETWORK -> if(ar)"تحقق من الاتصال وشرط الواي فاي" else "Check network and Wi-Fi policy"
        "INTEGRITY" in p -> if(ar)"فشل التحقق · راجع الملف والمصدر" else "Integrity failed · check file and source"
        else -> if(ar)"راجع آخر محاولة في التفاصيل قبل إعادة المحاولة" else "Review the last attempt in details before retrying"
    }
}

@Composable internal fun QueueHealth(tasks:List<Task>, ar:Boolean, details:(Task)->Unit,relink:(Task)->Unit,close:()->Unit){
    val issues=tasks.filter{ it.state==State.FAILED || it.state==State.WAITING_NETWORK || it.state==State.PAUSED && !it.problem.isNullOrBlank() }
    AlertDialog(onDismissRequest=close,title={Text(if(ar)"تشخيص التنزيلات" else "Download diagnostics")},
        text={LazyColumn(Modifier.heightIn(max=440.dp)){
            if(issues.isEmpty()) item{Text(if(ar)"لا توجد أعطال مسجّلة" else "No recorded failures")}
            items(issues,key={it.id}){ t ->
                Text(t.name,maxLines=2,style=MaterialTheme.typography.titleSmall)
                Text(diagnosis(t,ar))
                Row {
                    TextButton(onClick={close();details(t)}){Text(if(ar)"تفاصيل" else "Details")}
                    if(t.state!=State.WAITING_NETWORK && t.formatSelector==null)
                        TextButton(onClick={close();relink(t)}){Text(if(ar)"استبدال الرابط" else "Replace URL")}
                }
                HorizontalDivider()
            }
        }},confirmButton={TextButton(onClick=close){Text(if(ar)"إغلاق" else "Close")}})
}

@Composable internal fun CardStyle(bits:Int,ar:Boolean,save:(Int)->Unit,close:()->Unit){
    var mask by remember {mutableIntStateOf(bits)}
    val labels=if(ar) listOf("عرض مصغّر","إخفاء المصدر","إخفاء الحجم","إخفاء السرعة","إخفاء الوقت","تبديل ترتيب الأزرار")
        else listOf("Compact","Hide source","Hide size","Hide rate","Hide ETA","Swap actions")
    AlertDialog(onDismissRequest=close,title={Text(if(ar)"بطاقات التنزيل" else "Download cards")},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            labels.forEachIndexed { i,label ->
                val flag=1 shl i
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    Checkbox(mask and flag!=0,{mask=mask xor flag})
                    Text(label)
                }
            }
        }},confirmButton={TextButton(onClick={save(mask);close()}){Text(if(ar)"حفظ" else "Save")}},
        dismissButton={TextButton(onClick=close){Text(if(ar)"إلغاء" else "Cancel")}})
}
