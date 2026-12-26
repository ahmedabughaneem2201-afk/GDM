package com.abdallahaler.admglass.settings

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.edit
import com.abdallahaler.admglass.R
import com.abdallahaler.admglass.design.*
import com.abdallahaler.admglass.downloads.*
import com.abdallahaler.admglass.engine.EngineId
import com.abdallahaler.admglass.update.AppUpdater
import com.abdallahaler.admglass.update.ReleaseWatch
import com.abdallahaler.admglass.update.DeltaManifest
import com.abdallahaler.admglass.update.DeltaPatcher
import com.abdallahaler.admglass.update.UpdateCheckResult
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class SettingsRoute {
    HOME,
    THEMES,
    GLASS_LAB,
    LIQUID_PHYSICS,
    MOTION_LAYOUT,
    ENGINES,
    DOWNLOADS,
    TESTING_LAB,
    PERFORMANCE_LAB,
    UPDATES,
    BACKUP_ABOUT,
    DOWNLOAD_RULES,
    ANALYTICS,
}

private data class SettingsHubItem(
    val route: SettingsRoute,
    val groupAr: String,
    val groupEn: String,
    val icon: AdmIcon,
    val titleAr: String,
    val titleEn: String,
    val subAr: String,
    val subEn: String,
)

private val SETTINGS_ITEMS = listOf(
    SettingsHubItem(SettingsRoute.THEMES, "المظهر", "Appearance", AdmIcon.Palette, "عائلات التصميم والثيمات", "Design Families & Theme Studio", "Liquid Glass · Material 3 · Cupertino · AMOLED · مكتبة ثيمات", "Liquid Glass · Material 3 · Cupertino · AMOLED · Theme Library"),
    SettingsHubItem(SettingsRoute.GLASS_LAB, "المظهر", "Appearance", AdmIcon.Droplet, "مختبر الزجاج والفقاعات التفاعلي", "Interactive Liquid Glass & Bubble Lab", "دمج فقاعات AGSL · تموجات اللمس · Gel Press · الانكسار", "Live AGSL Metaballs · Touch Ripples · Gel Press · Refraction"),
    SettingsHubItem(SettingsRoute.LIQUID_PHYSICS, "المظهر", "Appearance", AdmIcon.Retry, "فيزياء الزجاج والفقاعات والاهتزاز", "Liquid Physics, Bubbles & Haptics", "الفقاعات · Jelly · الاضطراب · التموج · الإضاءة · Haptics", "Bubbles · Jelly · Turbulence · Ripple · Light · Haptics"),
    SettingsHubItem(SettingsRoute.MOTION_LAYOUT, "المظهر", "Appearance", AdmIcon.Play, "تخصيص الواجهة والبطاقات", "Layout & Interface", "حجم البطاقات · الزر العائم +", "Card density · Floating + FAB"),
    SettingsHubItem(SettingsRoute.ENGINES, "التنزيل", "Downloads", AdmIcon.Link, "الحزم والمحركات", "Engines & Packages Center", "Zajil Rust · NewPipe · yt-dlp · FFmpeg · Cobalt", "Zajil Rust · NewPipe · yt-dlp · FFmpeg · Cobalt"),
    SettingsHubItem(SettingsRoute.DOWNLOADS, "التنزيل", "Downloads", AdmIcon.Downloads, "إعدادات التنزيل والشبكة", "Downloads & Smart Network", "Wi-Fi فقط · Ultra/Smart · حد السرعة · Gaming Mode · إشعارات خاصة", "Wi-Fi only · Ultra/Smart · Speed limit · Gaming Mode · Private Notifs"),
    SettingsHubItem(SettingsRoute.DOWNLOAD_RULES, "التنزيل", "Downloads", AdmIcon.Repair, "قواعد التنزيل التلقائية", "Automated Download Rules", "توجيه تلقائي للمجلدات · حد سرعة · أولوية حسب النطاق أو الامتداد", "Auto subfolder · speed cap · priority by host or extension"),
    SettingsHubItem(SettingsRoute.ANALYTICS, "التنزيل", "Downloads", AdmIcon.Speed, "مركز الإحصائيات والمساحة", "Traffic & Storage Center", "اليومي/الأسبوعي/الشهري · Wi-Fi/البيانات · أعلى سرعة · المكررات", "Daily/Weekly/Monthly · Wi-Fi/Mobile · Peak speed · Duplicates"),
    SettingsHubItem(SettingsRoute.TESTING_LAB, "المختبرات", "Labs & QA", AdmIcon.Lab, "مختبر ADM Glass (محلي وحي)", "ADM Glass Lab (Local Fixtures & Live)", "HTTP 206/416 محلي · Zajil · استخراج حي · .adm8 · تصدير منقح", "Loopback HTTP 206/416 · Zajil · Live metadata · .adm8 · Redacted export"),
    SettingsHubItem(SettingsRoute.PERFORMANCE_LAB, "المختبرات", "Labs & QA", AdmIcon.Speed, "مختبر الأداء والسلاسة", "Performance Lab (FPS, Jank & PSS)", "FPS/Hz · Jank & Stalls · Heap & PSS · إثبات Backdrop", "FPS/Hz · Jank & Stalls · Heap & PSS · Backdrop Proof"),
    SettingsHubItem(SettingsRoute.UPDATES, "التطبيق", "App", AdmIcon.Update, "تحديثات ADM Glass (.adm8)", "ADM Glass Updates (Delta-First .adm8)", "تحديث تفاضلي أولًا · اختيار ملف من Drive · تحقق صارم", "Delta-First manifest · Drive .adm8 picker · Fail-closed verify"),
    SettingsHubItem(SettingsRoute.BACKUP_ABOUT, "التطبيق", "App", AdmIcon.Shield, "النسخ الاحتياطي والتشخيص وحول", "Backup, Diagnostics & About", "تصدير/استيراد JSON · التراخيص · حول التطبيق", "Export/Import JSON · Licenses · About"),
)

private val LocalSettingsBottomClearance = compositionLocalOf { 104.dp }

@Composable
fun SettingsHubScreen(
    layer: Backdrop?,
    appearance: AppearancePrefs,
    dlPrefs: DownloadPrefs,
    coord: DownloadCoordinator,
    bottomOverlayClearanceDp: androidx.compose.ui.unit.Dp = 104.dp,
    openUpdates: Boolean = false,
    onUpdatesOpened: () -> Unit = {},
    onPickFolder: () -> Unit,
    onResetFolder: () -> Unit,
    onReplayIntro: () -> Unit = {},
) {
    val ar = java.util.Locale.getDefault().language == "ar"
    var route by rememberSaveable { mutableStateOf(SettingsRoute.HOME) }
    var search by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(openUpdates) { if (openUpdates) { route = SettingsRoute.UPDATES; onUpdatesOpened() } }
    BackHandler(enabled = route != SettingsRoute.HOME) {
        route = SettingsRoute.HOME
    }

    CompositionLocalProvider(LocalSettingsBottomClearance provides bottomOverlayClearanceDp) {
        AnimatedContent(targetState = route, label = "settings_nav") { cur ->
            when (cur) {
                SettingsRoute.HOME -> SettingsHomeList(layer, ar, search, { search = it }, { route = it })
                SettingsRoute.THEMES -> ThemesSettingsPage(layer, ar, appearance) { route = SettingsRoute.HOME }
                SettingsRoute.GLASS_LAB -> GlassLabSettingsPage(layer, ar, appearance) { route = SettingsRoute.HOME }
                SettingsRoute.LIQUID_PHYSICS -> LiquidPhysicsSettingsPage(layer, ar, appearance) { route = SettingsRoute.HOME }
                SettingsRoute.MOTION_LAYOUT -> MotionLayoutPage(layer, ar, appearance, dlPrefs, onReplayIntro) { route = SettingsRoute.HOME }
                SettingsRoute.ENGINES -> EnginesCenterPage(layer, ar, dlPrefs, coord) { route = SettingsRoute.HOME }
                SettingsRoute.DOWNLOADS -> DownloadsNetworkPage(layer, ar, appearance, dlPrefs, onPickFolder, onResetFolder) { route = SettingsRoute.HOME }
                SettingsRoute.DOWNLOAD_RULES -> DownloadRulesPage(layer, ar) { route = SettingsRoute.HOME }
                SettingsRoute.ANALYTICS -> StatsAnalyticsPage(layer, ar, coord) { route = SettingsRoute.HOME }
                SettingsRoute.TESTING_LAB -> TestingLabPage(layer, ar, coord) { route = SettingsRoute.HOME }
                SettingsRoute.PERFORMANCE_LAB -> PerformanceLabPage(layer, ar, appearance) { route = SettingsRoute.HOME }
                SettingsRoute.UPDATES -> UpdatesSettingsPage(layer, ar, appearance) { route = SettingsRoute.HOME }
                SettingsRoute.BACKUP_ABOUT -> BackupAboutPage(layer, ar, appearance) { route = SettingsRoute.HOME }
            }
        }
    }
}

@Composable
private fun SettingsPageScaffold(
    layer: Backdrop?,
    title: String,
    onBack: () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val ar = java.util.Locale.getDefault().language == "ar"
    val bottomClearance = LocalSettingsBottomClearance.current
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomClearance + 64.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlassButton(layer, onClick = onBack) {
                    Text(if (ar) "→ رجوع" else "← Back", maxLines = 1)
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        content()
    }
}

@Composable
private fun SettingsHomeList(
    layer: Backdrop?,
    ar: Boolean,
    search: String,
    onSearch: (String) -> Unit,
    onOpen: (SettingsRoute) -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    val bottomClearance = LocalSettingsBottomClearance.current
    val filtered = remember(search, ar) {
        if (search.isBlank()) SETTINGS_ITEMS
        else SETTINGS_ITEMS.filter {
            it.titleAr.contains(search, true) || it.titleEn.contains(search, true) ||
                it.subAr.contains(search, true) || it.subEn.contains(search, true)
        }
    }
    val grouped = remember(filtered, ar) { filtered.groupBy { if (ar) it.groupAr else it.groupEn } }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomClearance + 36.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(stringResource(R.string.tab_settings), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        item {
            OutlinedTextField(
                value = search,
                onValueChange = onSearch,
                singleLine = true,
                placeholder = { Text(if (ar) "بحث في الإعدادات..." else "Search settings...") },
                modifier = Modifier.fillMaxWidth(),
                shape = CircleShape,
            )
        }
        grouped.forEach { (groupTitle, itemsInGroup) ->
            item(key = "hdr_$groupTitle") {
                Text(
                    groupTitle,
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.primary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                )
            }
            items(itemsInGroup, key = { it.route.name }) { item ->
                GlassCard(
                    source = layer,
                    selectiveBackdrop = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .elasticPress(hapticOnPress = true)
                        .clickable { onOpen(item.route) },
                    shape = RoundedCornerShape(20.dp),
                    padding = 14.dp,
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(palette.primaryContainer.copy(alpha = 0.5f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            GlassIcon(item.icon, size = 20.dp, tint = palette.primary)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(if (ar) item.titleAr else item.titleEn, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (ar) item.subAr else item.subEn, style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(if (ar) "‹" else "›", style = MaterialTheme.typography.titleLarge, color = palette.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemesSettingsPage(layer: Backdrop?, ar: Boolean, ap: AppearancePrefs, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = MaterialTheme.colorScheme
    val swatches = listOf(
        Color(0xFF00B4D8), Color(0xFF6366F1), Color(0xFF10B981),
        Color(0xFFF59E0B), Color(0xFFEC4899), Color(0xFFEF4444), Color(0xFF8B5CF6),
        Color(0xFF14B8A6), Color(0xFFF97316),
    )
    val existingCustom = ap.parsedCustomTheme
    var customPrimary by remember { mutableStateOf(existingCustom?.primaryDark ?: Color(0xFF00B4D8)) }
    var customSecondary by remember { mutableStateOf(existingCustom?.secondaryDark ?: Color(0xFF6366F1)) }
    var customName by remember { mutableStateOf(existingCustom?.name ?: "My Glass") }
    var hexDraft by remember { mutableStateOf("#00B4D8") }

    SettingsPageScaffold(layer, if (ar) "عائلات التصميم والثيمات" else "Design Families & Theme Studio", onBack) {
        // 1. Independent Design Family Axis (orthogonal to Color Palette!)
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(
                    if (ar) "عائلة التصميم (مستقلة عن الألوان)" else "Design Family (Independent of Colors)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    if (ar) "الأوضاع غير الزجاجية توقف طبقات Backdrop وAGSL فعليًا لتوفير البطارية والـ GPU."
                    else "Non-glass families physically disable Backdrop & AGSL passes for zero GPU cost.",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesignFamily.entries.forEach { fam ->
                        val sel = ap.designFamily == fam
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (sel) palette.primaryContainer.copy(alpha = 0.45f) else palette.surfaceContainerHigh.copy(alpha = 0.65f))
                                .border(if (sel) 1.5.dp else 0.5.dp, if (sel) palette.primary else palette.outlineVariant, RoundedCornerShape(16.dp))
                                .clickable {
                                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.designFamily] = fam.name } }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(if (ar) fam.labelAr else fam.labelEn, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(if (ar) fam.subtitleAr else fam.subtitleEn, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                            }
                            Text(
                                if (fam.usesBackdrop) "Backdrop ON" else "Zero Backdrop",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (fam.usesBackdrop) palette.primary else Color(0xFF10B981),
                            )
                        }
                    }
                }
            }
        }
        // 2. Light / Dark / System + AMOLED
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(if (ar) "وضع السطوع (فاتح / داكن / تلقائي)" else "Theme Mode (Light / Dark / System)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { m ->
                        FilterChip(
                            selected = ap.themeMode == m,
                            onClick = { scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.themeMode] = m.name } } },
                            label = { Text(if (ar) m.labelAr else m.labelEn) },
                            modifier = Modifier.springPopSelection(ap.themeMode == m),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                SettingsToggleRow(if (ar) "وضع AMOLED الأسود النقي" else "Pure Black AMOLED Mode", ap.amoled, layer) { v ->
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.amoled] = v } }
                }
            }
        }
        // 3. Built-in 32 Palettes (preserved from C10)
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(if (ar) "لوحات الألوان الجاهزة (${AppTheme.entries.size})" else "Built-in Color Palettes (${AppTheme.entries.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppTheme.entries.forEach { t ->
                        FilterChip(
                            selected = ap.themeName == t.name,
                            onClick = { scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.theme] = t.name } } },
                            label = { Text(t.name) },
                            modifier = Modifier.springPopSelection(ap.themeName == t.name),
                        )
                    }
                }
            }
        }
        // 4. Multi-Theme Studio & Saved Library
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(if (ar) "استوديو الثيمات المخصّصة (مكتبة متعددة)" else "Custom Theme Studio (Multi-Theme Library)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = customName,
                    onValueChange = { customName = it.take(30) },
                    label = { Text(if (ar) "اسم الثيم" else "Theme Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hexDraft,
                        onValueChange = { hexDraft = it.take(9) },
                        label = { Text("Primary HEX (#RRGGBB)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                    )
                    FilledTonalButton(onClick = {
                        val clean = hexDraft.trim().removePrefix("#")
                        if (clean.length == 6 || clean.length == 8) {
                            runCatching {
                                val argb = if (clean.length == 6) ("FF$clean").toLong(16) else clean.toLong(16)
                                customPrimary = Color(argb)
                            }
                        }
                    }) { Text(if (ar) "تطبيق HEX" else "Use HEX", maxLines = 1) }
                }
                Spacer(Modifier.height(8.dp))
                Text(if (ar) "اللون الأساسي (Primary)" else "Primary Accent", style = MaterialTheme.typography.labelMedium)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    swatches.forEach { c ->
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(c)
                                .border(if (customPrimary == c) 3.dp else 1.dp, Color.White, CircleShape)
                                .clickable { customPrimary = c },
                        )
                    }
                }
                Text(if (ar) "اللون الثانوي (Secondary)" else "Secondary Accent", style = MaterialTheme.typography.labelMedium)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    swatches.forEach { c ->
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(c)
                                .border(if (customSecondary == c) 3.dp else 1.dp, Color.White, CircleShape)
                                .clickable { customSecondary = c },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                GlassButton(
                    layer,
                    tint = palette.primary,
                    contentColor = palette.onPrimary,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val def = CustomThemeDefinition(
                            name = customName.ifBlank { "My Glass" },
                            primaryLight = customPrimary,
                            primaryDark = customPrimary,
                            secondaryLight = customSecondary,
                            secondaryDark = customSecondary,
                            tertiaryLight = customSecondary,
                            tertiaryDark = customSecondary,
                            backgroundLight = Color(0xFFF4F7FB),
                            backgroundDark = Color(0xFF0B1018),
                        )
                        val updatedLib = (ap.savedCustomThemes.filterNot { it.name == def.name } + def).takeLast(15)
                        scope.launch {
                            ctx.appearanceStore.edit {
                                it[AppearanceKeys.customTheme] = def.serialize()
                                it[AppearanceKeys.savedCustomThemes] = updatedLib.joinToString("\n") { t -> t.serialize() }
                                it[AppearanceKeys.theme] = "CUSTOM"
                            }
                        }
                    },
                ) { Text(if (ar) "حفظ في المكتبة وتطبيق الثيم" else "Save to Library & Apply", fontWeight = FontWeight.Bold) }

                if (ap.savedCustomThemes.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(if (ar) "الثيمات المحفوظة (${ap.savedCustomThemes.size})" else "Saved Custom Themes (${ap.savedCustomThemes.size})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ap.savedCustomThemes.forEach { saved ->
                            val isActive = ap.themeName == "CUSTOM" && ap.parsedCustomTheme?.name == saved.name
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isActive) palette.primaryContainer.copy(alpha = 0.35f) else palette.surfaceContainerHigh.copy(alpha = 0.6f))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(Modifier.size(20.dp).clip(CircleShape).background(saved.primaryDark))
                                Box(Modifier.size(20.dp).clip(CircleShape).background(saved.secondaryDark))
                                Text(saved.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TextButton(onClick = {
                                    customName = saved.name; customPrimary = saved.primaryDark; customSecondary = saved.secondaryDark
                                    scope.launch {
                                        ctx.appearanceStore.edit {
                                            it[AppearanceKeys.customTheme] = saved.serialize()
                                            it[AppearanceKeys.theme] = "CUSTOM"
                                        }
                                    }
                                }) { Text(if (ar) "تطبيق" else "Apply", maxLines = 1) }
                                TextButton(onClick = {
                                    val nextLib = ap.savedCustomThemes.filterNot { it.name == saved.name }
                                    scope.launch {
                                        ctx.appearanceStore.edit {
                                            it[AppearanceKeys.savedCustomThemes] = nextLib.joinToString("\n") { t -> t.serialize() }
                                        }
                                    }
                                }) { Text("×", color = palette.error) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassLabSettingsPage(layer: Backdrop?, ar: Boolean, ap: AppearancePrefs, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = MaterialTheme.colorScheme

    var curBlur by remember(ap.blur) { mutableFloatStateOf(ap.blur) }
    var curOpacity by remember(ap.opacity) { mutableFloatStateOf(ap.opacity) }
    var curRefrH by remember(ap.refractionHeight) { mutableFloatStateOf(ap.refractionHeight) }
    var curRefrA by remember(ap.refractionAmount) { mutableFloatStateOf(ap.refractionAmount) }

    SettingsPageScaffold(layer, if (ar) "مختبر الزجاج والفقاعات التفاعلي" else "Interactive Liquid Glass Lab", onBack) {
        item {
            InteractiveLiquidPhysicsSandbox(layer = layer, ar = ar, ap = ap)
        }
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        if (ar) "أنماط الزجاج المعايرة (Presets)" else "Calibrated Glass Presets",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = {
                            val def = GlassPreset.BALANCED
                            curBlur = def.blur; curOpacity = def.opacity
                            curRefrH = def.refractionHeight; curRefrA = def.refractionAmount
                            scope.launch {
                                ctx.appearanceStore.edit {
                                    it[AppearanceKeys.opticsMigration] = 2
                                    it[AppearanceKeys.glassPreset] = def.name
                                    it[AppearanceKeys.blur] = def.blur
                                    it[AppearanceKeys.opacity] = def.opacity
                                    it[AppearanceKeys.refrHeight] = def.refractionHeight
                                    it[AppearanceKeys.refrAmount] = def.refractionAmount
                                    it[AppearanceKeys.chromaticDispersion] = def.chromaticDispersion
                                }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(if (ar) "إعادة ضبط" else "Reset", maxLines = 1, softWrap = false)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = ap.glassPreset == preset,
                            onClick = {
                                curBlur = preset.blur; curOpacity = preset.opacity
                                curRefrH = preset.refractionHeight; curRefrA = preset.refractionAmount
                                scope.launch {
                                    ctx.appearanceStore.edit {
                                        it[AppearanceKeys.opticsMigration] = 2
                                        it[AppearanceKeys.glassPreset] = preset.name
                                        it[AppearanceKeys.blur] = preset.blur
                                        it[AppearanceKeys.opacity] = preset.opacity
                                        it[AppearanceKeys.refrHeight] = preset.refractionHeight
                                        it[AppearanceKeys.refrAmount] = preset.refractionAmount
                                        it[AppearanceKeys.chromaticDispersion] = preset.chromaticDispersion
                                    }
                                }
                            },
                            label = { Text(if (ar) preset.labelAr else preset.labelEn) },
                            modifier = Modifier.springPopSelection(ap.glassPreset == preset),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                SettingsToggleRow(if (ar) "Smart Glass (تخفيف تلقائي 8 ثوانٍ عند التقطع)" else "Smart Glass (8s Auto-Relax on Jank)", ap.smartBudget, layer) { v ->
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.smartBudget] = v } }
                }
                SettingsToggleRow(if (ar) "الوضع الخفيف (أقل استهلاك GPU)" else "Lightweight Mode (Low GPU)", ap.lightweight, layer) { v ->
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.lite] = v } }
                }
                SettingsToggleRow(
                    if (ar) "الانحراف اللوني للعدسة (Chromatic Dispersion — إيقاف لمنع قوس قزح)" else "Lens Chromatic Dispersion (Off = Zero Rainbow)",
                    ap.chromaticDispersion > 0.05f,
                    layer,
                ) { v ->
                    scope.launch {
                        ctx.appearanceStore.edit {
                            it[AppearanceKeys.opticsMigration] = 2
                            it[AppearanceKeys.chromaticDispersion] = if (v) 0.50f else 0.0f
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("${if (ar) "الضبابية (Blur)" else "Blur"}: ${(curBlur * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
                GlassSeekSlider(curBlur, { curBlur = it }, 0f..1f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.blur] = curBlur } }
                })
                val transparencyPct = ((1f - curOpacity) * 100).roundToInt()
                Text(
                    "${if (ar) "عتامة الطبقة (Tint Opacity)" else "Surface Tint Opacity"}: ${(curOpacity * 100).roundToInt()}% (${if (ar) "شفافية" else "Transparency"} $transparencyPct%)",
                    style = MaterialTheme.typography.bodySmall,
                )
                GlassSeekSlider(curOpacity, { curOpacity = it }, 0.15f..0.85f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.opacity] = curOpacity } }
                })
                Text("${if (ar) "ارتفاع الانكسار (0 = إيقاف)" else "Refraction Height (0 = Off)"}: ${"%.2f".format(curRefrH)}", style = MaterialTheme.typography.bodySmall)
                GlassSeekSlider(curRefrH, { curRefrH = it }, 0f..2.2f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.refrHeight] = curRefrH } }
                })
                Text("${if (ar) "قوة الانكسار (0 = إيقاف)" else "Refraction Amount (0 = Off)"}: ${"%.2f".format(curRefrA)}", style = MaterialTheme.typography.bodySmall)
                GlassSeekSlider(curRefrA, { curRefrA = it }, 0f..2.5f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.refrAmount] = curRefrA } }
                })
            }
        }
    }
}

@Composable
private fun MotionLayoutPage(layer: Backdrop?, ar: Boolean, ap: AppearancePrefs, dlPrefs: DownloadPrefs, onReplayIntro: () -> Unit = {}, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var iconSize by remember(ap.navIconSizeDp) { mutableFloatStateOf(ap.navIconSizeDp.toFloat()) }
    var previewTab by remember { mutableIntStateOf(0) }

    SettingsPageScaffold(layer, if (ar) "شريط التنقل والواجهة والانتقالات" else "Navigation Bar, Layout & Transitions", onBack) {
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(if (ar) "معاينة حية لشريط التنقل والعدسة" else "Live Navigation Bar & Lens Preview", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                LiquidBottomBar(
                    source = layer,
                    tabs = listOf(
                        NavTabItem(AdmIcon.Downloads, stringResource(R.string.tab_downloads)),
                        NavTabItem(AdmIcon.Browser, stringResource(R.string.tab_browser)),
                        NavTabItem(AdmIcon.Files, stringResource(R.string.tab_files)),
                        NavTabItem(AdmIcon.Settings, stringResource(R.string.tab_settings)),
                    ),
                    selectedIndex = previewTab,
                    iconSize = iconSize.roundToInt().dp,
                    lensStyle = ap.navLensStyle,
                    showLabels = ap.navShowLabels,
                    onSelect = { previewTab = it },
                )
            }
        }
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(if (ar) "شكل العدسة المتحركة" else "Moving Lens Shape", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NavLensStyle.entries.forEach { st ->
                        FilterChip(
                            selected = ap.navLensStyle == st,
                            onClick = { scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.navLensStyle] = st.name } } },
                            label = { Text(if (ar) st.labelAr else st.labelEn) },
                            modifier = Modifier.springPopSelection(ap.navLensStyle == st),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(if (ar) "وضع الحركة الموحّد" else "Unified Motion Mode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdmMotionMode.entries.forEach { m ->
                        FilterChip(
                            selected = ap.motionMode == m,
                            onClick = { scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.motionMode] = m.name } } },
                            label = { Text(if (ar) m.labelAr else m.labelEn) },
                            modifier = Modifier.springPopSelection(ap.motionMode == m),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                GlassButton(
                    layer,
                    onClick = onReplayIntro,
                    modifier = Modifier.fillMaxWidth(),
                    tint = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    GlassIcon(AdmIcon.Play, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(if (ar) "معاينة الانترو والشعار" else "Replay Intro Animation", fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(6.dp))
                if (Build.VERSION.SDK_INT >= 34) {
                    SettingsToggleRow(
                        if (ar) "مُصيّر زجاج تجريبي (Android 14+ / AGSL)" else "Experimental Glass Renderer (API 34+ AGSL)",
                        ap.experimentalApi34Glass,
                        layer,
                    ) { v ->
                        scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.experimentalApi34Glass] = v } }
                    }
                } else {
                    Text(
                        if (ar) "ملاحظة التوافق: جهازك يعمل على Android 13 أو أقدم — يُستخدم الوضع المسطح/الخفيف الآمن تلقائيًا."
                        else "Compatibility: Android 13 or lower detected — safe flat/light fallback stays active.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(if (ar) "وضع شريط التنزيل المصغر (MiniPill)" else "Active Download MiniPill Mode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MiniPillMode.entries.forEach { mode ->
                        FilterChip(
                            selected = ap.miniPillMode == mode,
                            onClick = { scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.miniPillMode] = mode.name } } },
                            label = { Text(if (ar) mode.labelAr else mode.labelEn) },
                            modifier = Modifier.springPopSelection(ap.miniPillMode == mode),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                SettingsToggleRow(if (ar) "إظهار أسماء التبويبات أسفل الأيقونات" else "Show Tab Text Labels", ap.navShowLabels, layer) { v ->
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.navShowLabels] = v } }
                }
                SettingsToggleRow(if (ar) "إخفاء MiniPill أثناء التصفح لمنع التداخل" else "Hide MiniPill on Browser Tab", ap.hideMiniPillInBrowser, layer) { v ->
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.hideMiniPillInBrowser] = v } }
                }
                SettingsToggleRow(if (ar) "الرسم الآمن للمتصفح (منع وميض WebView)" else "Browser Safe Rendering (Anti-Flicker)", ap.browserSafeRendering, layer) { v ->
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.browserSafeRendering] = v } }
                }
            }
        }
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(if (ar) "نمط الانتقال بين الصفحات" else "Page Transition Style", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PageTransitionStyle.entries.forEach { st ->
                        FilterChip(
                            selected = ap.pageTransition == st,
                            onClick = { scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.pageTransition] = st.name } } },
                            label = { Text(if (ar) st.labelAr else st.labelEn) },
                            modifier = Modifier.springPopSelection(ap.pageTransition == st),
                        )
                    }
                }
            }
        }
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(
                    "${if (ar) "حجم أيقونات شريط التنقل" else "Bottom Bar Icon Size"}: ${iconSize.roundToInt()} dp",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                GlassSeekSlider(iconSize, { iconSize = it }, 20f..28f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.navIconSize] = iconSize.roundToInt() } }
                })
                Spacer(Modifier.height(6.dp))
                SettingsToggleRow(if (ar) "بطاقات تنزيل مضغوطة (Compact)" else "Compact Download Cards", ap.compactCards, layer) { v ->
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.compactCards] = v } }
                }
                SettingsToggleRow(if (ar) "إظهار الزر الدائري العائم (+)" else "Show Detached Floating (+) Button", ap.showFloatingFab, layer) { v ->
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.showFab] = v } }
                }
            }
        }
    }
}

@Composable
private fun EnginesCenterPage(layer: Backdrop?, ar: Boolean, dlPrefs: DownloadPrefs, coord: DownloadCoordinator, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = MaterialTheme.colorScheme
    val engines by coord.enginesFlow.collectAsState()
    var cobaltDraft by remember(dlPrefs.cobaltUrl) { mutableStateOf(dlPrefs.cobaltUrl) }
    var updatingYtDlp by remember { mutableStateOf(false) }
    var updateMsg by remember { mutableStateOf<String?>(null) }

    SettingsPageScaffold(layer, if (ar) "مركز الحزم والمحركات" else "Engine & Packages Center", onBack) {
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(if (ar) "وضع توجيه المحركات" else "Engine Routing Mode", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("AUTO" to (if (ar) "تلقائي" else "Auto"), "NEWPIPE" to "NewPipe", "YTDLP" to "yt-dlp", "COBALT" to "Cobalt").forEach { (k, lbl) ->
                        FilterChip(
                            selected = dlPrefs.preferredEngine == k,
                            onClick = { scope.launch { ctx.downloadSettings.edit { it[PrefKeys.preferredEngine] = k } } },
                            label = { Text(lbl) },
                        )
                    }
                }
            }
        }
        items(engines, key = { it.id.name }) { eng ->
            GlassCard(layer, Modifier.fillMaxWidth(), selectiveBackdrop = true, padding = 14.dp) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${eng.name} (${eng.version})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("${eng.license} · ${eng.supportedPlatforms.take(4).joinToString(", ")}", style = MaterialTheme.typography.labelSmall, color = palette.primary)
                        Text(eng.lastCheck, style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant)
                    }
                    if (eng.id != EngineId.ZAJIL_HTTP) {
                        GlassSwitch(eng.enabled, { v ->
                            scope.launch {
                                ctx.downloadSettings.edit {
                                    when (eng.id) {
                                        EngineId.NEWPIPE -> it[PrefKeys.enableNewPipe] = v
                                        EngineId.YTDLP -> it[PrefKeys.enableYtDlp] = v
                                        EngineId.COBALT -> it[PrefKeys.enableCobalt] = v
                                        else -> {}
                                    }
                                }
                            }
                        }, layer)
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (eng.id == EngineId.YTDLP) {
                    var ytDlpNightly by remember { mutableStateOf(false) }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilterChip(
                            selected = !ytDlpNightly,
                            onClick = { ytDlpNightly = false },
                            label = { Text(if (ar) "مستقر" else "Stable") },
                        )
                        FilterChip(
                            selected = ytDlpNightly,
                            onClick = { ytDlpNightly = true },
                            label = { Text(if (ar) "ليلي (أحدث)" else "Nightly") },
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(
                            onClick = { scope.launch { coord.testEngine(eng.id) } },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) { Text(if (ar) "فحص التهيئة" else "Check Init", maxLines = 1) }
                        GlassButton(layer, enabled = !updatingYtDlp, onClick = {
                            scope.launch {
                                updatingYtDlp = true
                                updateMsg = coord.updateYtDlp(nightly = ytDlpNightly).fold(onSuccess = { it }, onFailure = { it.message ?: "Failed" })
                                updatingYtDlp = false
                            }
                        }) { Text(if (updatingYtDlp) (if (ar) "جاري التحديث..." else "Updating...") else (if (ar) "تحديث yt-dlp" else "Update yt-dlp")) }
                    }
                    updateMsg?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = palette.primary) }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(
                            onClick = { scope.launch { coord.testEngine(eng.id) } },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) { Text(if (ar) "فحص التهيئة" else "Check Init", maxLines = 1) }
                    }
                }
                if (eng.id == EngineId.COBALT) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = cobaltDraft,
                        onValueChange = { cobaltDraft = it },
                        label = { Text(if (ar) "رابط خادم Cobalt الخاص بك (اختياري)" else "Your Self-Hosted Cobalt URL (Optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = { scope.launch { ctx.downloadSettings.edit { it[PrefKeys.cobaltUrl] = cobaltDraft.trim() } } }) {
                        Text(if (ar) "حفظ الرابط" else "Save URL")
                    }
                }
            }
        }
        item {
            GlassCard(layer, Modifier.fillMaxWidth(), selectiveBackdrop = true) {
                Text(if (ar) "المكتبات المساعدة المدمجة (غير قابلة للتحديث المستقل)" else "Bundled Helper Libraries", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text("FFmpeg / FFprobe · Python 3 Runtime · QuickJS (EJS) · libzajil_android.so (ARM64) · Media3 1.5.1 · Kyant Backdrop 2.0.1", style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DownloadsNetworkPage(
    layer: Backdrop?,
    ar: Boolean,
    ap: AppearancePrefs,
    dlPrefs: DownloadPrefs,
    onPickFolder: () -> Unit,
    onResetFolder: () -> Unit,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = MaterialTheme.colorScheme
    var parallel by remember(dlPrefs.parallel) { mutableFloatStateOf(dlPrefs.parallel.toFloat()) }
    var limitKib by remember(dlPrefs.limitKib) { mutableFloatStateOf(dlPrefs.limitKib.toFloat()) }

    SettingsPageScaffold(layer, if (ar) "إعدادات التنزيل والشبكة" else "Downloads & Smart Network", onBack) {
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                SettingsToggleRow(stringResource(R.string.wifi_only), dlPrefs.wifiOnly, layer) { v ->
                    scope.launch { ctx.downloadSettings.edit { it[PrefKeys.wifiOnly] = v } }
                }
                SettingsToggleRow(stringResource(R.string.verify_hash), dlPrefs.hash, layer) { v ->
                    scope.launch { ctx.downloadSettings.edit { it[PrefKeys.hash] = v } }
                }
                SettingsToggleRow(if (ar) "تحميل صور القوائم المصغّرة" else "Load list thumbnails", dlPrefs.thumbnails, layer) { v ->
                    scope.launch { ctx.downloadSettings.edit { it[PrefKeys.thumbnails] = v } }
                }
                SettingsToggleRow(stringResource(R.string.binary_units), dlPrefs.binaryUnits, layer) { v ->
                    scope.launch { ctx.downloadSettings.edit { it[PrefKeys.binaryUnits] = v } }
                }
                SettingsToggleRow(if (ar) "وضع الألعاب (حفظ حد السرعة السابق وخفضه إلى 512 KB/s)" else "Gaming Mode (Saves prior limit & caps at 512 KB/s)", ap.gamingMode, layer) { v ->
                    scope.launch {
                        ctx.appearanceStore.edit { it[AppearanceKeys.gamingMode] = v }
                        ctx.downloadSettings.edit { prefs ->
                            if (v) {
                                val current = prefs[PrefKeys.limit] ?: 0
                                prefs[PrefKeys.previousLimit] = current
                                if (current == 0 || current > 512) prefs[PrefKeys.limit] = 512
                            } else {
                                val saved = prefs[PrefKeys.previousLimit] ?: -1
                                val current = prefs[PrefKeys.limit] ?: 0
                                // Restore prior user limit ONLY if user didn't manually change limit while in Gaming Mode
                                if (saved >= 0 && current == 512) {
                                    prefs[PrefKeys.limit] = saved
                                }
                                prefs.remove(PrefKeys.previousLimit)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (ar) "التنزيلات المتزامنة: ${parallel.roundToInt()}" else "Parallel downloads: ${parallel.roundToInt()}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                GlassSeekSlider(parallel, { parallel = it }, 1f..6f, layer, onValueChangeFinished = {
                    scope.launch { ctx.downloadSettings.edit { it[PrefKeys.parallel] = parallel.roundToInt() } }
                })
                val limText = if (limitKib.roundToInt() == 0) stringResource(R.string.unlimited) else "${limitKib.roundToInt()} KB/s"
                Text(stringResource(R.string.speed_limit, limText), style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (ar) "ملاحظة: حد السرعة ينطبق فورًا على محرك Zajil، ويسري على yt-dlp عند الاستئناف أو المهمة التالية."
                    else "Note: Speed limit applies live on Zajil, and on resume/next task for yt-dlp.",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant,
                )
                GlassSeekSlider(limitKib, { limitKib = (it / 256f).roundToInt() * 256f }, 0f..20480f, layer, onValueChangeFinished = {
                    scope.launch { ctx.downloadSettings.edit { it[PrefKeys.limit] = limitKib.roundToInt() } }
                })
                Spacer(Modifier.height(10.dp))
                Text(if (ar) "وضع النقل الذكي" else "Transfer Mode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "SMART" to (if (ar) "ذكي" else "Smart"),
                        "ULTRA" to (if (ar) "أقصى سرعة ⚡" else "Ultra ⚡"),
                        "STABLE" to (if (ar) "مستقر" else "Stable"),
                        "DATA_SAVER" to (if (ar) "توفير بيانات" else "Data Saver"),
                        "MANUAL" to (if (ar) "يدوي" else "Manual"),
                    ).forEach { (k, lbl) ->
                        FilterChip(
                            selected = dlPrefs.transferMode == k,
                            onClick = {
                                scope.launch {
                                    ctx.downloadSettings.edit {
                                        it[PrefKeys.transferMode] = k
                                        it[PrefKeys.smart] = (k == "SMART")
                                    }
                                }
                            },
                            label = { Text(lbl) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                SettingsToggleRow(
                    if (ar) "إشعارات خاصة (إخفاء أسماء الملفات والصور المصغرة)" else "Private Notifications (Hide filenames & thumbnails)",
                    ap.privateNotifications,
                    layer,
                ) { v ->
                    Notifications.setPrivateMode(ctx, v)
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.privateNotifications] = v } }
                }
                Spacer(Modifier.height(8.dp))
                Text(if (ar) "محرك التنزيل المباشر" else "Direct Transport Engine", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "AUTO" to (if (ar) "تلقائي (Zajil)" else "Auto (Zajil)"),
                        "ZAJIL" to "Zajil Rust",
                        "OKHTTP" to "OkHttp Direct",
                    ).forEach { (k, lbl) ->
                        FilterChip(
                            selected = dlPrefs.directTransport == k,
                            onClick = {
                                scope.launch {
                                    ctx.downloadSettings.edit { it[PrefKeys.directTransport] = k }
                                }
                            },
                            label = { Text(lbl) },
                        )
                    }
                }
                Text(
                    if (ar) "ملاحظة: التنزيلات المتوقفة تستأنف على نفس المحرك المحفوظ بملف الاستئناف لتجنب أي تعارض."
                    else "Note: Paused tasks stay pinned to their checkpoint engine on resume to prevent corruption.",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant,
                )
            }
        }
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.save_folder), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(if (dlPrefs.tree == null) stringResource(R.string.folder_default) else stringResource(R.string.folder_custom), style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton(layer, onClick = onPickFolder) {
                        GlassIcon(AdmIcon.Folder, size = 16.dp)
                        Text(stringResource(R.string.pick_folder))
                    }
                    if (dlPrefs.tree != null) {
                        GlassButton(layer, onClick = onResetFolder, tint = palette.surfaceVariant, contentColor = palette.onSurfaceVariant) {
                            Text(stringResource(R.string.reset_folder))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TestingLabPage(layer: Backdrop?, ar: Boolean, coord: DownloadCoordinator, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = MaterialTheme.colorScheme
    var cases by remember { mutableStateOf(AdmGlassLabEngine.initialCases()) }
    var customVideoUrl by remember { mutableStateOf(AdmGlassLabEngine.DEFAULT_SAMPLE_VIDEO) }
    var customPlaylistUrl by remember { mutableStateOf(AdmGlassLabEngine.DEFAULT_SAMPLE_PLAYLIST) }
    var runningSuite by remember { mutableStateOf(false) }
    var copyNote by remember { mutableStateOf<String?>(null) }

    fun runSingle(id: String) {
        scope.launch {
            val idx = cases.indexOfFirst { it.id == id }
            if (idx < 0) return@launch
            cases = cases.toMutableList().also { it[idx] = it[idx].copy(status = LabTestStatus.RUNNING, error = null) }
            val result = AdmGlassLabEngine.runCase(ctx, coord, cases[idx], customVideoUrl, customPlaylistUrl)
            cases = cases.toMutableList().also { it[idx] = result }
        }
    }

    fun runSubset(liveOnly: Boolean) {
        scope.launch {
            runningSuite = true
            for (i in cases.indices) {
                if (cases[i].isLiveNetwork != liveOnly) continue
                cases = cases.toMutableList().also { it[i] = it[i].copy(status = LabTestStatus.RUNNING, error = null) }
                val res = AdmGlassLabEngine.runCase(ctx, coord, cases[i], customVideoUrl, customPlaylistUrl)
                cases = cases.toMutableList().also { it[i] = res }
            }
            runningSuite = false
        }
    }

    SettingsPageScaffold(layer, if (ar) "مختبر ADM Glass" else "ADM Glass Testing Lab", onBack) {
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(
                    if (ar) "Quick Local Suite: صفر استهلاك إنترنت (HTTP 206/416/ETag محلي + Zajil + .adm8). اختبارات الشبكة الحية اختيارية وبموافقتك (~50-150 KB)."
                    else "Quick Local Suite: 0 KB internet (loopback HTTP 206/416/ETag + Zajil + .adm8). Live Network tests are opt-in (~50-150 KB).",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.primary,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = customVideoUrl,
                    onValueChange = { customVideoUrl = it },
                    label = { Text(if (ar) "رابط فيديو مصرح للاختبار الحي" else "Authorized Video URL (Live)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = customPlaylistUrl,
                    onValueChange = { customPlaylistUrl = it },
                    label = { Text(if (ar) "رابط Playlist مصرح للاختبار الحي" else "Authorized Playlist URL (Live)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton(
                        layer,
                        enabled = !runningSuite,
                        tint = palette.primary,
                        contentColor = palette.onPrimary,
                        modifier = Modifier.weight(1f),
                        onClick = { runSubset(liveOnly = false) },
                    ) { Text(if (ar) "محلي سريع (0 KB)" else "Quick Local (0 KB)", maxLines = 1, fontWeight = FontWeight.Bold) }
                    GlassButton(
                        layer,
                        enabled = !runningSuite,
                        tint = palette.secondaryContainer,
                        contentColor = palette.onSecondaryContainer,
                        modifier = Modifier.weight(1f),
                        onClick = { runSubset(liveOnly = true) },
                    ) { Text(if (ar) "اختبار حي (شبكة)" else "Run Live Net", maxLines = 1, fontWeight = FontWeight.SemiBold) }
                }
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = {
                        val report = AdmGlassLabEngine.exportRedactedReport(cases, "0.11.0-alpha-C12")
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("ADM Glass Lab Report", report))
                        copyNote = if (ar) "تم نسخ التقرير المنقّح (خالٍ من الأسرار والرموز)" else "Redacted report copied (no secrets/tokens)"
                    },
                    modifier = Modifier.align(Alignment.End),
                ) { Text(if (ar) "نسخ التقرير المنقّح" else "Copy Redacted Report") }
                copyNote?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = palette.primary) }
            }
        }
        items(cases, key = { it.id }) { tc ->
            val badgeColor = when (tc.status) {
                LabTestStatus.PASSED -> Color(0xFF10B981)
                LabTestStatus.FAILED -> palette.error
                LabTestStatus.RUNNING -> palette.primary
                LabTestStatus.INCONCLUSIVE -> Color(0xFFF59E0B)
                else -> palette.onSurfaceVariant
            }
            GlassCard(layer, Modifier.fillMaxWidth(), selectiveBackdrop = true, padding = 14.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("L${tc.level} · ${if (ar) tc.titleAr else tc.titleEn}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("${tc.engine} ${tc.engineVersion}".trim() + if (tc.elapsedMs > 0) " · ${tc.elapsedMs}ms" else "", style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                    }
                    Text(tc.status.name, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = badgeColor)
                    FilledTonalButton(
                        enabled = tc.status != LabTestStatus.RUNNING && !runningSuite,
                        onClick = { runSingle(tc.id) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) { Text(if (ar) "تشغيل" else "Run", maxLines = 1) }
                }
                if (tc.stageSummary.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(tc.stageSummary, style = MaterialTheme.typography.labelSmall, color = palette.secondary, fontWeight = FontWeight.Medium)
                }
                if (tc.summary.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(tc.summary, style = MaterialTheme.typography.bodySmall, color = palette.primary)
                }
                tc.error?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = palette.error)
                }
            }
        }
    }
}

@Composable
private fun PerformanceLabPage(layer: Backdrop?, ar: Boolean, ap: AppearancePrefs, onBack: () -> Unit) {
    val palette = MaterialTheme.colorScheme
    val tel by SmartGlassDiagnostics.collectTelemetry()

    SettingsPageScaffold(layer, if (ar) "مختبر الأداء والسلاسة" else "Real Performance Lab", onBack) {
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(if (ar) "القياس الحي المعزول (لا يسبب إعادة تركيب باقي الشاشات)" else "Isolated Live Frame Telemetry (Zero Root Recomposition)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MetricBadge("FPS/${tel.refreshRateHz}Hz", "${tel.fps}", palette.primary)
                    MetricBadge("Frame", "${"%.1f".format(tel.avgFrameMs)} ms", palette.secondary)
                    MetricBadge("Jank/Stall", "${"%.1f".format(tel.jankPercent)}%/${tel.severeStalls}", if (tel.jankPercent > 10f || tel.severeStalls > 0) palette.error else Color(0xFF10B981))
                    MetricBadge("Heap/PSS", "${tel.ramUsedMb}/${tel.pssMb}MB", palette.tertiary)
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "${if (ar) "عائلة التصميم" else "Design Family"}: ${if (ar) ap.designFamily.labelAr else ap.designFamily.labelEn} · Backdrop=${if (tel.backdropActive) "ACTIVE" else "OFF (0 passes)"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (tel.backdropActive) palette.primary else Color(0xFF10B981),
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "${if (ar) "وضع Smart Glass" else "Smart Glass Budget"}: ${if (ar) tel.mode.labelAr else tel.mode.labelEn}" +
                        if (tel.relaxRemainingSec > 0) " (${tel.relaxRemainingSec}s)" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.primary,
                )
                Text(
                    "Android API ${tel.apiLevel} · HW Accel=${tel.hardwareAccelerated} · Thermal=${tel.thermalStatus} · Monotonic Clock",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant,
                )
            }
        }
        item {
            GlassCard(layer, Modifier.fillMaxWidth(), selectiveBackdrop = true) {
                Text(if (ar) "شريط اختبار التمرير السريع (جرّب السحب وراقب FPS وJank بالأعلى)" else "Scroll Stress Strip (Drag & watch live FPS/Jank above)", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(24) { i ->
                        GlassCard(layer, Modifier.width(120.dp), selectiveBackdrop = true, padding = 10.dp) {
                            Text("Card #${i + 1}", fontWeight = FontWeight.Bold)
                            Text("${tel.refreshRateHz}Hz", style = MaterialTheme.typography.labelSmall, color = palette.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricBadge(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun UpdatesSettingsPage(layer: Backdrop?, ar: Boolean, ap: AppearancePrefs, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = MaterialTheme.colorScheme
    val pkgInfo = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull() }
    val verName = pkgInfo?.versionName ?: "0.11.0-alpha"
    val verCode = pkgInfo?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong() } ?: 12L

    var manifestId by remember { mutableStateOf(ReleaseWatch.FEED) }
    var advanced by remember { mutableStateOf(false) }
    var scheduled by remember { mutableStateOf(ReleaseWatch.enabled(ctx)) }
    var checking by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var dlProgress by remember { mutableFloatStateOf(0f) }
    var checkResult by remember { mutableStateOf<UpdateCheckResult?>(null) }
    var statusNote by remember { mutableStateOf<String?>(null) }

    var stagedPatch by remember { mutableStateOf<Pair<java.io.File, DeltaManifest>?>(null) }
    var inspecting by remember { mutableStateOf(false) }
    var patching by remember { mutableStateOf(false) }
    var patchProgress by remember { mutableFloatStateOf(0f) }
    var deltaNote by remember { mutableStateOf<String?>(null) }

    val deltaFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                inspecting = true
                stagedPatch = null
                deltaNote = null
                try {
                    val selected = DeltaPatcher.stageFromSafUri(ctx, uri).getOrThrow()
                    val dm = selected.second
                    deltaNote = when {
                        dm.packageName != ctx.packageName || dm.schemaVersion != 1 ->
                            if (ar) "ملف التحديث غير متوافق مع التطبيق." else "Incompatible update file."
                        else -> DeltaPatcher.rejection(dm.baseVersionCode, dm.targetVersionCode, verCode, ar)
                    }
                    if (deltaNote == null) {
                        val matches = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            DeltaPatcher.sha256File(java.io.File(ctx.applicationInfo.sourceDir)) == dm.baseApkSha256
                        }
                        if (!matches) deltaNote = if (ar) "نسخة التطبيق مختلفة. استخدم ملف APK الكامل دون حذف التطبيق."
                            else "Different base APK. Install the full APK without uninstalling."
                    }
                    if (deltaNote == null) stagedPatch = selected else selected.first.delete()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    deltaNote = if (ar) "تعذّرت قراءة ملف التحديث. اختر ملف adm8 صالحاً." else "Choose a readable ADM8 file."
                } finally { inspecting = false }
            }
        }
    }

    SettingsPageScaffold(layer, if (ar) "تحديثات التطبيق" else "ADM Glass Updates", onBack) {
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(Formatters.ltr("ADM Glass $verName · versionCode $verCode"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = palette.primary)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("alpha", "beta", "stable").forEach { ch ->
                        FilterChip(
                            selected = ap.updateChannel == ch, enabled = !checking && !downloading,
                            onClick = { checkResult = null; scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.updateChannel] = ch } } },
                            label = { Text(ch.uppercase()) },
                        )
                    }
                }
            }
        }
        item {
            GlassCard(layer, Modifier.fillMaxWidth(), selectiveBackdrop = true) {
                SettingsToggleRow(if (ar) "إشعار بالتحديثات كل 12 ساعة من المصدر الرسمي" else "Check official updates every 12 hours", scheduled, layer) { enabled ->
                    if (ReleaseWatch.schedule(ctx, enabled)) scheduled = enabled
                    else statusNote = if (ar) "تعذّرت جدولة الفحص" else "Could not schedule checks"
                }
                if (scheduled && ctx.getSystemService(android.app.NotificationManager::class.java)?.areNotificationsEnabled() != true)
                    Text(if (ar) "فعّل إشعارات التطبيق لاستلام التنبيه" else "Enable app notifications to receive alerts")
                TextButton(onClick = { advanced = !advanced }) {
                    Text(if (manifestId == ReleaseWatch.FEED) (if (ar) "المصدر الرسمي · تغيير" else "Official feed · Change")
                        else (if (ar) "مصدر يدوي · تعديل" else "Custom feed · Edit"))
                }
                if (advanced) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    OutlinedTextField(
                        value = manifestId, enabled = !checking && !downloading,
                        onValueChange = { manifestId = it.trim(); checkResult = null },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(if (ar) "معرّف Drive أو رابط HTTPS لـ update-manifest.json" else "Drive File ID or HTTPS update-manifest.json URL") },
                        shape = RoundedCornerShape(14.dp),
                    )
                }
                    TextButton(enabled = !checking && !downloading, onClick = { manifestId = ReleaseWatch.FEED; advanced = false; checkResult = null }) {
                        Text(if (ar) "استعادة المصدر الرسمي" else "Reset to official feed")
                    }
                }
                Spacer(Modifier.height(8.dp))
                GlassButton(layer, enabled = !checking && !downloading && manifestId.isNotBlank(), onClick = {
                    scope.launch {
                        checking = true; statusNote = null
                        checkResult = null
                        val result = AppUpdater.check(ctx, manifestId)
                        checkResult = if (result is UpdateCheckResult.Available && !result.manifest.channel.equals(ap.updateChannel, true))
                            UpdateCheckResult.Error(if (ar) "الإصدار المتاح على قناة أخرى" else "Available release belongs to another channel")
                        else result
                        checking = false
                    }
                }) { Text(stringResource(if (checking) R.string.checking_updates else R.string.check_updates)) }
                when (val r = checkResult) {
                    is UpdateCheckResult.UpToDate -> Text(stringResource(R.string.up_to_date), style = MaterialTheme.typography.bodySmall, color = palette.primary)
                    is UpdateCheckResult.Error -> Text(r.message, style = MaterialTheme.typography.bodySmall, color = palette.error)
                    is UpdateCheckResult.Available -> {
                        Spacer(Modifier.height(8.dp))
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text("${r.manifest.versionName} (${r.manifest.buildId})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = palette.primary)
                        }
                        if (!ar && r.manifest.notesEn.isNotBlank()) Text(r.manifest.notesEn)
                        if (ar && r.manifest.notesAr.isNotBlank()) Text(r.manifest.notesAr, style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant)
                        if (downloading) {
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(progress = { dlProgress / 100f }, modifier = Modifier.fillMaxWidth())
                        }
                        Spacer(Modifier.height(8.dp))
                        // DELTA-FIRST primary action! Never auto-downloads full APK without explicit tap.
                        val delta = r.matchedDelta
                        if (delta != null) {
                            val saved = (r.manifest.artifact.sizeBytes - delta.sizeBytes).coerceAtLeast(0L)
                            val pct = if (r.manifest.artifact.sizeBytes > 0) (saved * 100.0 / r.manifest.artifact.sizeBytes) else 0.0
                            Text(
                                if (ar) "تحديث تفاضلي مطابق لنسختك: ${Formatters.bytes(delta.sizeBytes)} بدل ${Formatters.bytes(r.manifest.artifact.sizeBytes)} (توفير ${"%.1f".format(pct)}%)"
                                else "Matched Delta Patch: ${Formatters.bytes(delta.sizeBytes)} vs ${Formatters.bytes(r.manifest.artifact.sizeBytes)} (Saves ${"%.1f".format(pct)}%)",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF10B981),
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(6.dp))
                            GlassButton(
                                layer,
                                enabled = !downloading,
                                tint = palette.primary,
                                contentColor = palette.onPrimary,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    scope.launch {
                                        downloading = true; statusNote = null
                                        AppUpdater.downloadDeltaAndReconstruct(ctx, r.manifest, delta) { dlProgress = it }.fold(
                                            onSuccess = { downloading = false; AppUpdater.launchInstaller(ctx, it) },
                                            onFailure = { downloading = false; statusNote = it.message },
                                        )
                                    }
                                },
                            ) { Text(if (ar) "تنزيل الفرق فقط وإعادة البناء (${Formatters.bytes(delta.sizeBytes)})" else "Download Delta & Rebuild (${Formatters.bytes(delta.sizeBytes)})", fontWeight = FontWeight.Bold) }
                        } else {
                            r.deltaUnavailableReason?.let { reason ->
                                Text(reason, style = MaterialTheme.typography.bodySmall, color = palette.error)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            enabled = !downloading,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                scope.launch {
                                    downloading = true; statusNote = null
                                    AppUpdater.downloadAndVerify(ctx, r.manifest) { dlProgress = it }.fold(
                                        onSuccess = { downloading = false; AppUpdater.launchInstaller(ctx, it) },
                                        onFailure = { downloading = false; statusNote = it.message },
                                    )
                                }
                            },
                        ) {
                            Text(
                                if (ar) "تنزيل APK الكامل يدويًا (${Formatters.bytes(r.manifest.artifact.sizeBytes)})"
                                else "Manual Full APK Download (${Formatters.bytes(r.manifest.artifact.sizeBytes)})",
                                maxLines = 1,
                            )
                        }
                    }
                    null -> {}
                }
                statusNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = palette.error) }
            }
        }
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(10.dp))
                GlassButton(
                    layer,
                    enabled = !patching && !inspecting,
                    onClick = { deltaFilePicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    tint = palette.primaryContainer,
                    contentColor = palette.onPrimaryContainer,
                ) {
                    GlassIcon(AdmIcon.Folder, size = 16.dp)
                    Text(if (ar) "اختيار ملف تحديث تفاضلي (.adm8) من Drive أو الجهاز" else "Select Single Delta File (.adm8) from Drive", fontWeight = FontWeight.SemiBold)
                }

                if (inspecting) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(if (ar) "جارٍ فحص التوافق…" else "Checking compatibility…")
                }
                stagedPatch?.let { (file, dm) ->
                    val savedPct = if (dm.targetApkSize > 0) (dm.bytesSaved * 100.0 / dm.targetApkSize) else 0.0
                    Spacer(Modifier.height(10.dp))
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text("${dm.baseVersionName} → ${dm.targetVersionName} (${dm.buildId})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = palette.primary)
                    }
                    Text(
                        if (ar) "حجم الفرق: ${Formatters.bytes(dm.patchFileSize)} بدل ${Formatters.bytes(dm.targetApkSize)} (توفير ${Formatters.bytes(dm.bytesSaved)} · ${"%.1f".format(savedPct)}%)"
                        else "Patch: ${Formatters.bytes(dm.patchFileSize)} vs ${Formatters.bytes(dm.targetApkSize)} (Saves ${Formatters.bytes(dm.bytesSaved)} · ${"%.1f".format(savedPct)}%)",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (ar && dm.notesAr.isNotBlank()) Text(dm.notesAr, style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant)
                    if (patching) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { patchProgress / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(8.dp))
                    GlassButton(
                        layer,
                        enabled = !patching && !inspecting,
                        tint = palette.primaryContainer.copy(alpha = 0.92f),
                        contentColor = palette.onPrimaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            scope.launch {
                                patching = true; deltaNote = null
                                DeltaPatcher.reconstructAndVerifyOnDevice(ctx, file) { patchProgress = it }.fold(
                                    onSuccess = { (apk, _) -> patching = false; AppUpdater.launchInstaller(ctx, apk) },
                                    onFailure = { patching = false; deltaNote = it.message ?: "Reconstruction failed" },
                                )
                            }
                        },
                    ) { Text(if (patching) (if (ar) "جاري إعادة البناء والتحقق..." else "Reconstructing...") else (if (ar) "إعادة بناء التحديث وتثبيته" else "Reconstruct & Install"), fontWeight = FontWeight.Bold) }
                }
                deltaNote?.let { Spacer(Modifier.height(6.dp)); Text(it, style = MaterialTheme.typography.bodySmall, color = palette.error) }
            }
        }
    }
}

@Composable
private fun BackupAboutPage(layer: Backdrop?, ar: Boolean, ap: AppearancePrefs, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = MaterialTheme.colorScheme
    val dao = remember { com.abdallahaler.admglass.AdmApp.from(ctx).store.queue() }

    var includePartials by remember { mutableStateOf(true) }
    var redactTokens by remember { mutableStateOf(false) }
    var passphrase by remember { mutableStateOf("") }
    var restoreMode by remember { mutableStateOf(BackupRestoreMode.MERGE_SAFE) }
    var busy by remember { mutableStateOf(false) }
    var fullBackupStatus by remember { mutableStateOf<String?>(null) }
    var fullBackupError by remember { mutableStateOf<String?>(null) }
    var appearanceMsg by remember { mutableStateOf<String?>(null) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true; fullBackupStatus = null; fullBackupError = null
                FullBackupManager.exportToUri(
                    context = ctx,
                    dao = dao,
                    uri = uri,
                    options = FullBackupOptions(
                        includePartialFiles = includePartials,
                        redactSensitiveTokens = redactTokens,
                        passphrase = passphrase.ifBlank { null },
                    ),
                ).fold(
                    onSuccess = { s ->
                        busy = false
                        val encTxt = if (s.encrypted) (if (ar) "مشفر AES-256" else "AES-256 encrypted") else (if (ar) "غير مشفر" else "Unencrypted")
                        fullBackupStatus = if (ar) {
                            "حُفظت النسخة ($encTxt): ${s.taskCount} مهمة، ${s.segmentCount} جزء استكمال، ${s.bookmarkCount} مفضلة، ${s.partialFileCount} ملف جزئي (${Formatters.bytes(s.totalArchiveBytes)})"
                        } else {
                            "Backup saved ($encTxt): ${s.taskCount} tasks, ${s.segmentCount} segments, ${s.bookmarkCount} bookmarks, ${s.partialFileCount} partial files (${Formatters.bytes(s.totalArchiveBytes)})"
                        }
                        if (s.warnings.isNotEmpty()) fullBackupError = s.warnings.joinToString("\n")
                    },
                    onFailure = { err ->
                        busy = false
                        fullBackupError = err.message ?: if (ar) "فشل إنشاء النسخة الاحتياطية" else "Backup export failed"
                    },
                )
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true; fullBackupStatus = null; fullBackupError = null
                FullBackupManager.restoreFromUri(
                    context = ctx,
                    dao = dao,
                    uri = uri,
                    passphrase = passphrase.ifBlank { null },
                    mode = restoreMode,
                ).fold(
                    onSuccess = { r ->
                        busy = false
                        fullBackupStatus = if (ar) {
                            "تمت الاستعادة بعد التحقق الكامل من SHA-256: ${r.tasksRestored} مهمة (تخطي ${r.tasksSkippedDuplicate} مكرر)، ${r.segmentsRestored} جزء، ${r.bookmarksRestored} مفضلة، ${r.partialFilesRestored} ملف جزئي + كافة الإعدادات"
                        } else {
                            "Restored after SHA-256 verification: ${r.tasksRestored} tasks (${r.tasksSkippedDuplicate} dupes skipped), ${r.segmentsRestored} segments, ${r.bookmarksRestored} bookmarks, ${r.partialFilesRestored} partial files + all settings"
                        }
                        if (r.warnings.isNotEmpty()) fullBackupError = r.warnings.joinToString("\n")
                    },
                    onFailure = { err ->
                        busy = false
                        fullBackupError = err.message ?: if (ar) "فشلت الاستعادة أو كلمة المرور خاطئة" else "Restore failed or wrong passphrase"
                    },
                )
            }
        }
    }

    SettingsPageScaffold(layer, if (ar) "النسخ الاحتياطي الكامل" else "Full Backup & Restore", onBack) {
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(
                    if (ar) "النسخ الاحتياطي والاستعادة الكاملة (.admbackup)" else "Full Verified Backup & Restore (.admbackup)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = palette.primary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (ar) "يحفظ ويستعيد: جميع التنزيلات، التقدم، سجل المحاولات، معلومات الاستئناف، الملفات الجزئية، المفضلة، إعدادات التنزيل والمحركات، وإعدادات المظهر — مع تحقق SHA-256 لكل ملف وتشفير AES-256 اختياري."
                    else "Backs up & restores: all download tasks, progress, attempt history, resume segments, private partial files, bookmarks, download/engine settings, and appearance — with per-entry SHA-256 integrity verification and optional AES-256-GCM encryption.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                SettingsToggleRow(
                    if (ar) "تضمين الملفات الجزئية وملفات استئناف Zajil" else "Include Partial & Zajil Resume Files",
                    includePartials,
                    layer,
                ) { includePartials = it }
                SettingsToggleRow(
                    if (ar) "تنقيح الروابط واستبعاد الملفات الجزئية. أبقِ النسخة خاصة" else "Redact URLs and omit partial files. Keep this archive private.",
                    redactTokens,
                    layer,
                ) { redactTokens = it }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = passphrase,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    onValueChange = { passphrase = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(if (ar) "كلمة مرور التشفير AES-256 (اختياري وموصى به)" else "AES-256 Passphrase (Optional, Recommended)") },
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = restoreMode == BackupRestoreMode.MERGE_SAFE,
                        onClick = { restoreMode = BackupRestoreMode.MERGE_SAFE },
                        label = { Text(if (ar) "استعادة بالدمج الآمن" else "Safe Merge Restore") },
                    )
                    FilterChip(
                        selected = restoreMode == BackupRestoreMode.REPLACE_ALL,
                        onClick = { restoreMode = BackupRestoreMode.REPLACE_ALL },
                        label = { Text(if (ar) "استبدال كامل" else "Replace All") },
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton(
                        layer,
                        enabled = !busy,
                        tint = palette.primary,
                        contentColor = palette.onPrimary,
                        onClick = { exportBackupLauncher.launch("adm-glass-full-backup.admbackup") },
                    ) { Text(if (ar) "تصدير نسخة كاملة" else "Export Full Backup", fontWeight = FontWeight.Bold) }
                    GlassButton(
                        layer,
                        enabled = !busy,
                        tint = palette.primaryContainer,
                        contentColor = palette.onPrimaryContainer,
                        onClick = { importBackupLauncher.launch(arrayOf("*/*")) },
                    ) { Text(if (ar) "استعادة نسخة" else "Restore Backup", fontWeight = FontWeight.SemiBold) }
                }
                if (busy) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                fullBackupStatus?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = Color(0xFF10B981), fontWeight = FontWeight.Medium)
                }
                fullBackupError?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = palette.error)
                }
            }
        }
        item {
            GlassCard(layer, Modifier.fillMaxWidth(), selectiveBackdrop = true) {
                Text(
                    if (ar) "إعدادات المظهر فقط (JSON — لا يشمل التنزيلات أو المهام)"
                    else "Appearance Settings Only (JSON — Does NOT include downloads)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton(layer, onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("ADM Glass Theme", ap.toExportJson()))
                        appearanceMsg = if (ar) "تم نسخ إعدادات المظهر فقط إلى الحافظة" else "Copied appearance-only JSON to clipboard"
                    }) { Text(if (ar) "نسخ المظهر JSON" else "Copy Theme JSON") }
                    GlassButton(layer, onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val raw = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                        scope.launch {
                            ctx.importAppearanceJson(raw).fold(
                                onSuccess = { appearanceMsg = if (ar) "تم استيراد المظهر بنجاح" else "Imported appearance successfully" },
                                onFailure = { appearanceMsg = it.message },
                            )
                        }
                    }) { Text(if (ar) "استيراد المظهر" else "Import Theme") }
                }
                appearanceMsg?.let { Spacer(Modifier.height(6.dp)); Text(it, style = MaterialTheme.typography.bodySmall, color = palette.primary) }
            }
        }
        item {
            GlassCard(layer, Modifier.fillMaxWidth(), selectiveBackdrop = true) {
                Text("ADM Glass — Aboud Download Manager", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text("Developer: Abdallahaler · Package: com.abdallahaler.admglass", style = MaterialTheme.typography.bodySmall)
                Text("Open Source: Zajil (GPL-3.0), NewPipeExtractor (GPL-3.0), yt-dlp (Unlicense), youtubedl-android (GPL-3.0), FFmpeg (LGPL/GPL), AndroidX Media3 (Apache-2.0), Kyant Backdrop (Apache-2.0), MPV67 CX086 components (AGPL-3.0).", style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                var showSources by remember { mutableStateOf(false) }
                TextButton(onClick = { showSources = !showSources }) {
                    Text(if (ar) "مراجع التصميم والأدوات على GitHub" else "Design and tool references on GitHub")
                }
                if (showSources) {
                    listOf(
                        "juliangarnier/anime",
                        "ManimCommunity/manim",
                        "motion-canvas/motion-canvas",
                        "motiondivision/motion",
                        "franciscop/ola",
                        "microsoft/playwright",
                        "jeremyckahn/shifty",
                        "remotion-dev/skills",
                        "emilkowalski/sonner",
                        "Leonxlnx/taste-skill",
                        "jonobr1/two.js",
                        "nextlevelbuilder/ui-ux-pro-max-skill",
                        "shadcn-ui/ui",
                    ).forEach { repo ->
                        TextButton(onClick = {
                            runCatching {
                                ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://github.com/$repo")))
                            }.onFailure {
                                android.widget.Toast.makeText(ctx, if (ar) "تعذر فتح الرابط" else "Cannot open link",
                                    android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }) { Text(repo) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(label: String, checked: Boolean, layer: Backdrop?, onChecked: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(end = 12.dp))
        GlassSwitch(checked, onChecked, layer)
    }
}

@Composable
private fun DownloadRulesPage(layer: Backdrop?, ar: Boolean, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val palette = MaterialTheme.colorScheme
    var rules by remember { mutableStateOf(DownloadRulesStore.load(ctx)) }
    var showAddDialog by remember { mutableStateOf(false) }

    fun updateRules(next: List<DownloadRule>) {
        rules = next
        DownloadRulesStore.save(ctx, next)
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var host by remember { mutableStateOf("") }
        var exts by remember { mutableStateOf("") }
        var folder by remember { mutableStateOf("") }
        var speedDraft by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text(if (ar) "قاعدة تنزيل جديدة" else "New Download Rule") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(if (ar) "اسم القاعدة" else "Rule name") }, singleLine = true)
                    OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text(if (ar) "النطاق (مثال: github.com)" else "Domain contains (optional)") }, singleLine = true)
                    OutlinedTextField(value = exts, onValueChange = { exts = it }, label = { Text(if (ar) "الامتدادات (مثال: mp4,mkv)" else "Extensions (e.g. mp4,mkv)") }, singleLine = true)
                    OutlinedTextField(value = folder, onValueChange = { folder = it }, label = { Text(if (ar) "المجلد الفرعي (مثال: Video)" else "Subfolder (e.g. Video)") }, singleLine = true)
                    OutlinedTextField(value = speedDraft, onValueChange = { speedDraft = it.filter(Char::isDigit) }, label = { Text(if (ar) "حد السرعة KiB/s (اختياري)" else "Max speed KiB/s (optional)") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() && (host.isNotBlank() || exts.isNotBlank()),
                    onClick = {
                        updateRules(
                            rules + DownloadRule(
                                name = name.trim(),
                                enabled = true,
                                hostContains = host.trim(),
                                extensionMatch = exts.trim(),
                                targetSubfolder = folder.trim(),
                                maxSpeedKib = speedDraft.toIntOrNull() ?: 0,
                            ),
                        )
                        showAddDialog = false
                    },
                ) { Text(if (ar) "إضافة" else "Add") }
            },
            dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    SettingsPageScaffold(layer, if (ar) "قواعد التنزيل التلقائية" else "Automated Download Rules", onBack) {
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(
                    if (ar) "توجيه الملفات الجديدة تلقائيًا إلى مجلدات فرعية مع حد سرعة أو أولوية مخصصة حسب الموقع أو الامتداد."
                    else "Automatically route new downloads to subfolders with optional speed cap or priority based on host or extension.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                GlassButton(layer, onClick = { showAddDialog = true }, modifier = Modifier.fillMaxWidth()) {
                    GlassIcon(AdmIcon.Add, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(if (ar) "إضافة قاعدة جديدة" else "Add Custom Rule", fontWeight = FontWeight.SemiBold)
                }
            }
        }
        items(rules, key = { it.id }) { rule ->
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(rule.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        val meta = buildList {
                            if (rule.hostContains.isNotBlank()) add("host: ${rule.hostContains}")
                            if (rule.extensionMatch.isNotBlank()) add("ext: ${rule.extensionMatch}")
                            if (rule.targetSubfolder.isNotBlank()) add("→ ${rule.targetSubfolder}")
                            if (rule.maxSpeedKib > 0) add("${rule.maxSpeedKib} KiB/s")
                        }.joinToString(" · ")
                        Text(meta, style = MaterialTheme.typography.labelSmall, color = palette.primary)
                    }
                    GlassSwitch(rule.enabled, { en ->
                        updateRules(rules.map { if (it.id == rule.id) it.copy(enabled = en) else it })
                    }, layer)
                }
                if (!rule.id.startsWith("preset_")) {
                    TextButton(onClick = { updateRules(rules.filterNot { it.id == rule.id }) }) {
                        Text(if (ar) "حذف القاعدة" else "Delete Rule", color = palette.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsAnalyticsPage(layer: Backdrop?, ar: Boolean, coord: DownloadCoordinator, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val palette = MaterialTheme.colorScheme
    val tasks by remember { coord.tasksFlow }.collectAsState(emptyList())
    var snap by remember { mutableStateOf(DownloadAnalyticsStore.loadSnapshot(ctx)) }
    val storage = remember(tasks) { AnalyticsAggregator.analyzeStorage(tasks) }

    SettingsPageScaffold(layer, if (ar) "مركز الإحصائيات والمساحة" else "Traffic & Storage Center", onBack) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassCard(layer, Modifier.weight(1f)) {
                    Text(if (ar) "اليوم" else "Today", style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                    Text(Formatters.bytes(snap.todayBytes), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = palette.primary)
                }
                GlassCard(layer, Modifier.weight(1f)) {
                    Text(if (ar) "7 أيام" else "7 Days", style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                    Text(Formatters.bytes(snap.weekBytes), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                GlassCard(layer, Modifier.weight(1f)) {
                    Text(if (ar) "30 يومًا" else "30 Days", style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                    Text(Formatters.bytes(snap.monthBytes), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            }
        }
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text(if (ar) "أعلى سرعة مسجّلة" else "Peak Speed", style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                        Text(Formatters.speed(snap.peakSpeedBps), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = palette.primary)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(if (ar) "معدل النجاح" else "Success Rate", style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
                        Text("${snap.successRatePercent}% (${snap.completedCount}/${snap.totalOutcomes})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    if (ar) "Wi-Fi: ${Formatters.bytes(snap.wifiBytes)}  ·  البيانات: ${Formatters.bytes(snap.mobileBytes)}"
                    else "Wi-Fi: ${Formatters.bytes(snap.wifiBytes)}  ·  Mobile: ${Formatters.bytes(snap.mobileBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { snap.wifiFraction },
                    modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape),
                    strokeCap = StrokeCap.Round,
                )
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = { DownloadAnalyticsStore.reset(ctx); snap = DownloadAnalyticsStore.loadSnapshot(ctx) }) {
                    Text(if (ar) "تصفير الإحصائيات" else "Reset Statistics", color = palette.error)
                }
            }
        }
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(
                    if (ar) "تحليل التخزين (${storage.completedFileCount} ملف · ${Formatters.bytes(storage.totalCompletedBytes)})"
                    else "Storage Analyzer (${storage.completedFileCount} files · ${Formatters.bytes(storage.totalCompletedBytes)})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                if (storage.largestFiles.isEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(if (ar) "لا توجد ملفات مكتملة بعد" else "No completed files yet", style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant)
                } else {
                    Spacer(Modifier.height(6.dp))
                    storage.largestFiles.forEach { entry ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(Formatters.filenameLtr(entry.name), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            Text(Formatters.bytes(entry.sizeBytes), style = MaterialTheme.typography.labelSmall, color = palette.primary)
                        }
                    }
                }
            }
        }
        if (storage.duplicateGroups.isNotEmpty()) {
            item {
                GlassCard(layer, Modifier.fillMaxWidth()) {
                    Text(if (ar) "ملفات مكررة مكتشفة" else "Detected Duplicate Files", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = palette.error)
                    Spacer(Modifier.height(6.dp))
                    storage.duplicateGroups.forEach { dup ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${dup.normalizedName} (×${dup.count})", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            Text("+${Formatters.bytes(dup.wastedBytes)}", style = MaterialTheme.typography.labelSmall, color = palette.error)
                        }
                    }
                }
            }
        }
    }
}
