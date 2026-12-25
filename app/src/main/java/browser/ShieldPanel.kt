package com.abdallahaler.admglass.browser

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShieldPanel(state: BrowserUiState, manager: BrowserSessionManager, ar: Boolean, close: () -> Unit) {
    val tab = state.activeTab
    val domain = if (tab.isStartPage) "" else BrowserShield.normalize(Uri.parse(tab.committedUrl).host)
    val allowed = if (tab.isPrivate) tab.privateAllows else state.resourceAllows
    val hosts = (tab.blockedHosts.keys + allowed.filter { it.startsWith("$domain|") }.map { it.substringAfter('|') })
        .sortedByDescending { tab.blockedHosts[it] ?: 0 }
    val busy = state.ruleStatus == "loading"
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.navigationBarsPadding().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text(if (ar) "لوحة الحماية" else "Protection", style = MaterialTheme.typography.titleLarge)
                Text("HaGeZi LIGHT · ${state.ruleVersion}", style = MaterialTheme.typography.labelLarge)
                Text(when(state.ruleStatus) {
                    "loading" -> if (ar) "جارٍ التحقق…" else "Checking…"
                    "failed" -> if (ar) "تعذّر التحقق. بقيت القواعد المتاحة فعّالة." else "Check failed. Existing rules retained."
                    "current" -> if (ar) "القائمة محدّثة" else "Up to date"
                    "updated" -> if (ar) "تم تفعيل القائمة الجديدة" else "New list active"
                    "reset" -> if (ar) "تمت استعادة القائمة المدمجة" else "Bundled rules restored"
                    else -> if (ar) "قواعد الحجب المحلية مع BlockAds" else "Local rules with BlockAds"
                }, color = MaterialTheme.colorScheme.primary)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(if (ar) "التحديث من GitHub ينطبق على كل التبويبات. لا تُرسل روابط التصفح." else
                    "Updates from GitHub apply across tabs. Browsing URLs stay local.", style = MaterialTheme.typography.bodySmall)
                Button(enabled = !busy, onClick = { manager.changeRules("check") }) {
                    Text(if (ar) "التحقق من تحديث القائمة" else "Check for list updates")
                }
                if (state.ruleVersion != BUNDLED_VERSION) TextButton(enabled = !busy, onClick = { manager.changeRules("reset") }) {
                    Text(if (ar) "استعادة القائمة المدمجة" else "Restore bundled list")
                }
                HorizontalDivider()
                if (domain.isNotBlank()) {
                    Text(domain, fontWeight = FontWeight.Bold)
                    Text(if (ar) "المحجوب · ${tab.blockedRequests} طلب. فعّل الاستثناء للسماح بموارد هذا النطاق هنا ثم أعد تحميل الصفحة."
                        else "${tab.blockedRequests} blocked. Switch on to allow resources from that host here, then reload.")
                    if (tab.isPrivate) Text(if (ar) "استثناءات مؤقتة لهذا التبويب" else "Exceptions last for this tab only")
                    if (!manager.protectionEnabled(tab)) Text(if (ar) "الحماية معطّلة لهذا الموقع" else "Protection is off for this site")
                }
                if (hosts.isEmpty()) Text(if (ar) "لا توجد نطاقات موارد محجوبة أو مستثناة هنا" else "No blocked or allowed resource hosts here")
            }
            items(hosts, key = { it }) { host ->
                Surface(shape = RoundedCornerShape(18.dp),color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(host, fontWeight = FontWeight.Medium)
                            Text((if (ar) "استثناء" else "Allow") + " · ${tab.blockedHosts[host] ?: 0}",style = MaterialTheme.typography.labelSmall)
                        }
                        Switch(checked = "$domain|$host" in allowed, onCheckedChange = { manager.toggleResource(domain,host) })
                    }
                }
            }
        }
    }
}
