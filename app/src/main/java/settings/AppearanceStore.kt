package com.abdallahaler.admglass.settings

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.abdallahaler.admglass.design.AdmMotionMode
import com.abdallahaler.admglass.design.AppTheme
import com.abdallahaler.admglass.design.CustomThemeDefinition
import com.abdallahaler.admglass.design.DesignFamily
import com.abdallahaler.admglass.design.GlassPreset
import com.abdallahaler.admglass.design.LiquidPhysicsConfig
import com.abdallahaler.admglass.design.MiniPillMode
import com.abdallahaler.admglass.design.NavLensStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

val Context.appearanceStore by preferencesDataStore("appearance")

enum class ThemeMode(val labelAr: String, val labelEn: String) {
    DARK("داكن", "Dark"),
    LIGHT("فاتح", "Light"),
    SYSTEM("تلقائي (النظام)", "System"),
}

enum class PageTransitionStyle(val labelAr: String, val labelEn: String) {
    SPRING_SLIDE("انزلاق مرن (Spring Slide)", "Spring Slide"),
    SHARED_AXIS("محور مشترك (Shared Axis)", "Shared Axis"),
    PEEK("كشف تدريجي (Peek)", "Peek"),
    SOFT_FADE("تلاشي ناعم (Soft Fade)", "Soft Fade"),
}

@Immutable
data class AppearancePrefs(
    val designFamily: DesignFamily = DesignFamily.LIQUID_GLASS,
    val glassPreset: GlassPreset = GlassPreset.BALANCED,
    val themeName: String = AppTheme.Tidal.name,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val amoled: Boolean = false,
    val lightweight: Boolean = false,
    val smartBudget: Boolean = true,
    val blur: Float = GlassPreset.BALANCED.blur,
    val opacity: Float = GlassPreset.BALANCED.opacity,
    val refractionHeight: Float = GlassPreset.BALANCED.refractionHeight,
    val refractionAmount: Float = GlassPreset.BALANCED.refractionAmount,
    val customThemeSerialized: String = "",
    val savedCustomThemesRaw: String = "",
    val compactCards: Boolean = false,
    val showFloatingFab: Boolean = true,
    val navIconSizeDp: Int = 24,
    val navLensStyle: NavLensStyle = NavLensStyle.CAPSULE,
    val navShowLabels: Boolean = true,
    val miniPillMode: MiniPillMode = MiniPillMode.CAPSULE,
    val hideMiniPillInBrowser: Boolean = true,
    val browserSafeRendering: Boolean = true,
    val pageTransition: PageTransitionStyle = PageTransitionStyle.SPRING_SLIDE,
    val gamingMode: Boolean = false,
    val updateChannel: String = "alpha",
    // Liquid Physics & Motion parameters (ADM-010-C11+, balanced C13 defaults)
    val bubblesEnabled: Boolean = true,
    val bubbleMergeRadius: Float = 0.44f,
    val bubbleElasticity: Float = 0.64f,
    val jellyBounce: Float = 0.62f,
    val jellyStretch: Float = 1.0f,
    val turbulenceEnabled: Boolean = true,
    val turbulenceStrength: Float = 0.58f,
    val turbulenceDecay: Float = 1.0f,
    val rippleIntensity: Float = 0.75f,
    val chromaticDispersion: Float = 0.0f,
    val interactiveLightEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val motionSpeed: Float = 1.0f,
    val motionMode: AdmMotionMode = AdmMotionMode.SYSTEM,
    val experimentalApi34Glass: Boolean = false,
    val privateNotifications: Boolean = false,
) {
    val parsedCustomTheme: CustomThemeDefinition?
        get() = customThemeSerialized.takeIf { it.isNotBlank() }?.let { CustomThemeDefinition.parse(it) }

    val savedCustomThemes: List<CustomThemeDefinition>
        get() {
            val fromList = savedCustomThemesRaw
                .lines()
                .mapNotNull { it.trim().takeIf { s -> s.isNotEmpty() }?.let { s -> CustomThemeDefinition.parse(s) } }
            val active = parsedCustomTheme
            return if (active != null && fromList.none { it.name == active.name }) {
                listOf(active) + fromList
            } else fromList
        }

    fun toLiquidPhysics(): LiquidPhysicsConfig = LiquidPhysicsConfig(
        bubblesEnabled = bubblesEnabled,
        bubbleMergeRadius = bubbleMergeRadius,
        bubbleElasticity = bubbleElasticity,
        jellyBounce = jellyBounce,
        jellyStretch = jellyStretch,
        turbulenceEnabled = turbulenceEnabled,
        turbulenceStrength = turbulenceStrength,
        turbulenceDecay = turbulenceDecay,
        rippleIntensity = rippleIntensity,
        chromaticDispersion = chromaticDispersion,
        interactiveLightEnabled = interactiveLightEnabled,
        hapticsEnabled = hapticsEnabled,
        motionSpeed = motionSpeed,
    ).clamped()

    fun toExportJson(): String = JSONObject().apply {
        put("schema", 1)
        put("designFamily", designFamily.name)
        put("glassPreset", glassPreset.name)
        put("themeName", themeName)
        put("themeMode", themeMode.name)
        put("amoled", amoled)
        put("lightweight", lightweight)
        put("smartBudget", smartBudget)
        put("blur", blur.toDouble())
        put("opacity", opacity.toDouble())
        put("refractionHeight", refractionHeight.toDouble())
        put("refractionAmount", refractionAmount.toDouble())
        put("customTheme", customThemeSerialized)
        put("savedCustomThemes", JSONArray(savedCustomThemes.map { it.serialize() }))
        put("compactCards", compactCards)
        put("showFloatingFab", showFloatingFab)
        put("navIconSizeDp", navIconSizeDp)
        put("navLensStyle", navLensStyle.name)
        put("navShowLabels", navShowLabels)
        put("miniPillMode", miniPillMode.name)
        put("hideMiniPillInBrowser", hideMiniPillInBrowser)
        put("browserSafeRendering", browserSafeRendering)
        put("pageTransition", pageTransition.name)
        put("updateChannel", updateChannel)
        put("bubblesEnabled", bubblesEnabled)
        put("bubbleMergeRadius", bubbleMergeRadius.toDouble())
        put("bubbleElasticity", bubbleElasticity.toDouble())
        put("jellyBounce", jellyBounce.toDouble())
        put("jellyStretch", jellyStretch.toDouble())
        put("turbulenceEnabled", turbulenceEnabled)
        put("turbulenceStrength", turbulenceStrength.toDouble())
        put("turbulenceDecay", turbulenceDecay.toDouble())
        put("rippleIntensity", rippleIntensity.toDouble())
        put("chromaticDispersion", chromaticDispersion.toDouble())
        put("interactiveLightEnabled", interactiveLightEnabled)
        put("hapticsEnabled", hapticsEnabled)
        put("motionSpeed", motionSpeed.toDouble())
        put("motionMode", motionMode.name)
        put("experimentalApi34Glass", experimentalApi34Glass)
        put("privateNotifications", privateNotifications)
    }.toString(2)
}

object AppearanceKeys {
    val designFamily = stringPreferencesKey("design_family")
    val glassPreset = stringPreferencesKey("glass_preset")
    val opticsMigration = intPreferencesKey("optics_migration_v")
    val theme = stringPreferencesKey("theme")
    val themeMode = stringPreferencesKey("theme_mode")
    val amoled = booleanPreferencesKey("amoled")
    val lite = booleanPreferencesKey("lite")
    val smartBudget = booleanPreferencesKey("smart_budget")
    val blur = floatPreferencesKey("blur")
    val opacity = floatPreferencesKey("glass_opacity")
    val refrHeight = floatPreferencesKey("glass_refr_height")
    val refrAmount = floatPreferencesKey("glass_refr_amount")
    val customTheme = stringPreferencesKey("custom_theme_def")
    val savedCustomThemes = stringPreferencesKey("saved_custom_themes")
    val compactCards = booleanPreferencesKey("compact_cards")
    val showFab = booleanPreferencesKey("show_fab")
    val navIconSize = intPreferencesKey("nav_icon_size_dp")
    val navLensStyle = stringPreferencesKey("nav_lens_style")
    val navShowLabels = booleanPreferencesKey("nav_show_labels")
    val miniPillMode = stringPreferencesKey("mini_pill_mode")
    val hideMiniPillInBrowser = booleanPreferencesKey("hide_minipill_browser")
    val browserSafeRendering = booleanPreferencesKey("browser_safe_rendering")
    val pageTransition = stringPreferencesKey("page_transition_style")
    val gamingMode = booleanPreferencesKey("gaming_mode")
    val updateChannel = stringPreferencesKey("update_channel")
    val privateNotifications = booleanPreferencesKey("private_notifications")

    // Liquid Physics & Motion keys
    val bubblesEnabled = booleanPreferencesKey("phys_bubbles_enabled")
    val bubbleMergeRadius = floatPreferencesKey("phys_bubble_merge")
    val bubbleElasticity = floatPreferencesKey("phys_bubble_elasticity")
    val jellyBounce = floatPreferencesKey("phys_jelly_bounce")
    val jellyStretch = floatPreferencesKey("phys_jelly_stretch")
    val turbulenceEnabled = booleanPreferencesKey("phys_turb_enabled")
    val turbulenceStrength = floatPreferencesKey("phys_turb_strength")
    val turbulenceDecay = floatPreferencesKey("phys_turb_decay")
    val rippleIntensity = floatPreferencesKey("phys_ripple_intensity")
    val chromaticDispersion = floatPreferencesKey("phys_chromatic_disp")
    val interactiveLight = booleanPreferencesKey("phys_interactive_light")
    val hapticsEnabled = booleanPreferencesKey("phys_haptics_enabled")
    val motionSpeed = floatPreferencesKey("phys_motion_speed")
    val motionMode = stringPreferencesKey("adm_motion_mode")
    val experimentalApi34Glass = booleanPreferencesKey("exp_api34_glass")
}

/**
 * Pure JVM-testable optics migration resolver (C12 -> C13):
 * If an upgraded user still has untouched C11/C12 legacy defaults (`chromaticDispersion == 0.80f`
 * and `opticsMigration < 2`), gently resolves to the Balanced zero-rainbow default (`0.0f`)
 * while preserving any explicitly customized values.
 */
fun resolveMigratedDispersion(savedDispersion: Float?, migrationVersion: Int): Float {
    if (savedDispersion == null) return GlassPreset.BALANCED.chromaticDispersion
    if (migrationVersion < 2 && kotlin.math.abs(savedDispersion - 0.80f) < 0.005f) {
        return GlassPreset.BALANCED.chromaticDispersion
    }
    return savedDispersion.coerceIn(0f, 1.5f)
}

fun Context.appearancePrefsFlow(): Flow<AppearancePrefs> = appearanceStore.data.map { p ->
    val migVer = p[AppearanceKeys.opticsMigration] ?: 0
    AppearancePrefs(
        designFamily = DesignFamily.fromNameOrDefault(p[AppearanceKeys.designFamily]),
        glassPreset = GlassPreset.fromNameOrDefault(p[AppearanceKeys.glassPreset]),
        themeName = p[AppearanceKeys.theme] ?: AppTheme.Tidal.name,
        themeMode = runCatching { ThemeMode.valueOf(p[AppearanceKeys.themeMode] ?: "DARK") }.getOrDefault(ThemeMode.DARK),
        amoled = p[AppearanceKeys.amoled] ?: false,
        lightweight = p[AppearanceKeys.lite] ?: false,
        smartBudget = p[AppearanceKeys.smartBudget] ?: true,
        blur = p[AppearanceKeys.blur] ?: GlassPreset.BALANCED.blur,
        opacity = p[AppearanceKeys.opacity] ?: GlassPreset.BALANCED.opacity,
        refractionHeight = p[AppearanceKeys.refrHeight] ?: GlassPreset.BALANCED.refractionHeight,
        refractionAmount = p[AppearanceKeys.refrAmount] ?: GlassPreset.BALANCED.refractionAmount,
        customThemeSerialized = p[AppearanceKeys.customTheme] ?: "",
        savedCustomThemesRaw = p[AppearanceKeys.savedCustomThemes] ?: "",
        compactCards = p[AppearanceKeys.compactCards] ?: false,
        showFloatingFab = p[AppearanceKeys.showFab] ?: true,
        navIconSizeDp = (p[AppearanceKeys.navIconSize] ?: 24).coerceIn(19, 28),
        navLensStyle = runCatching { NavLensStyle.valueOf(p[AppearanceKeys.navLensStyle] ?: "CAPSULE") }.getOrDefault(NavLensStyle.CAPSULE),
        navShowLabels = p[AppearanceKeys.navShowLabels] ?: true,
        miniPillMode = runCatching { MiniPillMode.valueOf(p[AppearanceKeys.miniPillMode] ?: "CAPSULE") }.getOrDefault(MiniPillMode.CAPSULE),
        hideMiniPillInBrowser = p[AppearanceKeys.hideMiniPillInBrowser] ?: true,
        browserSafeRendering = p[AppearanceKeys.browserSafeRendering] ?: true,
        pageTransition = runCatching { PageTransitionStyle.valueOf(p[AppearanceKeys.pageTransition] ?: "SPRING_SLIDE") }.getOrDefault(PageTransitionStyle.SPRING_SLIDE),
        gamingMode = p[AppearanceKeys.gamingMode] ?: false,
        updateChannel = p[AppearanceKeys.updateChannel] ?: "alpha",
        bubblesEnabled = p[AppearanceKeys.bubblesEnabled] ?: true,
        bubbleMergeRadius = p[AppearanceKeys.bubbleMergeRadius] ?: 0.44f,
        bubbleElasticity = p[AppearanceKeys.bubbleElasticity] ?: 0.64f,
        jellyBounce = p[AppearanceKeys.jellyBounce] ?: 0.62f,
        jellyStretch = p[AppearanceKeys.jellyStretch] ?: 1.0f,
        turbulenceEnabled = p[AppearanceKeys.turbulenceEnabled] ?: true,
        turbulenceStrength = p[AppearanceKeys.turbulenceStrength] ?: 0.58f,
        turbulenceDecay = p[AppearanceKeys.turbulenceDecay] ?: 1.0f,
        rippleIntensity = p[AppearanceKeys.rippleIntensity] ?: 0.75f,
        chromaticDispersion = resolveMigratedDispersion(p[AppearanceKeys.chromaticDispersion], migVer),
        interactiveLightEnabled = p[AppearanceKeys.interactiveLight] ?: true,
        hapticsEnabled = p[AppearanceKeys.hapticsEnabled] ?: true,
        motionSpeed = p[AppearanceKeys.motionSpeed] ?: 1.0f,
        motionMode = runCatching { AdmMotionMode.valueOf(p[AppearanceKeys.motionMode] ?: "SYSTEM") }.getOrDefault(AdmMotionMode.SYSTEM),
        experimentalApi34Glass = p[AppearanceKeys.experimentalApi34Glass] ?: false,
        privateNotifications = p[AppearanceKeys.privateNotifications] ?: false,
    )
}

suspend fun Context.importAppearanceJson(rawJson: String): Result<Unit> = runCatching {
    require(rawJson.length <= 32_768) { "Settings JSON exceeds 32KB safety limit" }
    val j = JSONObject(rawJson)
    require(j.optInt("schema", 0) == 1) { "Unsupported backup schema" }
    appearanceStore.edit { e ->
        e[AppearanceKeys.opticsMigration] = 2
        j.optString("designFamily").takeIf { it.isNotBlank() }?.let {
            if (DesignFamily.entries.any { f -> f.name == it }) e[AppearanceKeys.designFamily] = it
        }
        j.optString("glassPreset").takeIf { it.isNotBlank() }?.let {
            if (GlassPreset.entries.any { g -> g.name == it }) e[AppearanceKeys.glassPreset] = it
        }
        j.optString("themeName").takeIf { it.isNotBlank() }?.let { e[AppearanceKeys.theme] = it }
        j.optString("themeMode").takeIf { it.isNotBlank() }?.let {
            if (ThemeMode.entries.any { m -> m.name == it }) e[AppearanceKeys.themeMode] = it
        }
        if (j.has("amoled")) e[AppearanceKeys.amoled] = j.getBoolean("amoled")
        if (j.has("lightweight")) e[AppearanceKeys.lite] = j.getBoolean("lightweight")
        if (j.has("smartBudget")) e[AppearanceKeys.smartBudget] = j.getBoolean("smartBudget")
        if (j.has("blur")) e[AppearanceKeys.blur] = j.getDouble("blur").toFloat().coerceIn(0f, 1f)
        if (j.has("opacity")) e[AppearanceKeys.opacity] = j.getDouble("opacity").toFloat().coerceIn(0.15f, 0.85f)
        if (j.has("refractionHeight")) e[AppearanceKeys.refrHeight] = j.getDouble("refractionHeight").toFloat().coerceIn(0f, 2.2f)
        if (j.has("refractionAmount")) e[AppearanceKeys.refrAmount] = j.getDouble("refractionAmount").toFloat().coerceIn(0f, 2.5f)
        val ct = j.optString("customTheme")
        if (ct.isNotBlank() && CustomThemeDefinition.parse(ct) != null) {
            e[AppearanceKeys.customTheme] = ct
        }
        j.optJSONArray("savedCustomThemes")?.let { arr ->
            val valid = (0 until arr.length().coerceAtMost(20))
                .mapNotNull { idx -> arr.optString(idx).takeIf { s -> CustomThemeDefinition.parse(s) != null } }
            if (valid.isNotEmpty()) e[AppearanceKeys.savedCustomThemes] = valid.joinToString("\n")
        }
        if (j.has("compactCards")) e[AppearanceKeys.compactCards] = j.getBoolean("compactCards")
        if (j.has("showFloatingFab")) e[AppearanceKeys.showFab] = j.getBoolean("showFloatingFab")
        if (j.has("navIconSizeDp")) e[AppearanceKeys.navIconSize] = j.getInt("navIconSizeDp").coerceIn(19, 28)
        j.optString("navLensStyle").takeIf { it.isNotBlank() }?.let {
            if (NavLensStyle.entries.any { s -> s.name == it }) e[AppearanceKeys.navLensStyle] = it
        }
        if (j.has("navShowLabels")) e[AppearanceKeys.navShowLabels] = j.getBoolean("navShowLabels")
        j.optString("miniPillMode").takeIf { it.isNotBlank() }?.let {
            if (MiniPillMode.entries.any { m -> m.name == it }) e[AppearanceKeys.miniPillMode] = it
        }
        if (j.has("hideMiniPillInBrowser")) e[AppearanceKeys.hideMiniPillInBrowser] = j.getBoolean("hideMiniPillInBrowser")
        if (j.has("browserSafeRendering")) e[AppearanceKeys.browserSafeRendering] = j.getBoolean("browserSafeRendering")
        j.optString("pageTransition").takeIf { it.isNotBlank() }?.let {
            if (PageTransitionStyle.entries.any { s -> s.name == it }) e[AppearanceKeys.pageTransition] = it
        }
        j.optString("updateChannel").takeIf { it in setOf("alpha", "beta", "stable") }?.let { e[AppearanceKeys.updateChannel] = it }
        if (j.has("privateNotifications")) e[AppearanceKeys.privateNotifications] = j.getBoolean("privateNotifications")
        if (j.has("bubblesEnabled")) e[AppearanceKeys.bubblesEnabled] = j.getBoolean("bubblesEnabled")
        if (j.has("bubbleMergeRadius")) e[AppearanceKeys.bubbleMergeRadius] = j.getDouble("bubbleMergeRadius").toFloat().coerceIn(0.12f, 0.85f)
        if (j.has("bubbleElasticity")) e[AppearanceKeys.bubbleElasticity] = j.getDouble("bubbleElasticity").toFloat().coerceIn(0.35f, 0.95f)
        if (j.has("jellyBounce")) e[AppearanceKeys.jellyBounce] = j.getDouble("jellyBounce").toFloat().coerceIn(0.35f, 0.95f)
        if (j.has("jellyStretch")) e[AppearanceKeys.jellyStretch] = j.getDouble("jellyStretch").toFloat().coerceIn(0.4f, 1.6f)
        if (j.has("turbulenceEnabled")) e[AppearanceKeys.turbulenceEnabled] = j.getBoolean("turbulenceEnabled")
        if (j.has("turbulenceStrength")) e[AppearanceKeys.turbulenceStrength] = j.getDouble("turbulenceStrength").toFloat().coerceIn(0f, 1.2f)
        if (j.has("turbulenceDecay")) e[AppearanceKeys.turbulenceDecay] = j.getDouble("turbulenceDecay").toFloat().coerceIn(0.5f, 2.0f)
        if (j.has("rippleIntensity")) e[AppearanceKeys.rippleIntensity] = j.getDouble("rippleIntensity").toFloat().coerceIn(0f, 1.4f)
        if (j.has("chromaticDispersion")) e[AppearanceKeys.chromaticDispersion] = j.getDouble("chromaticDispersion").toFloat().coerceIn(0f, 1.5f)
        if (j.has("interactiveLightEnabled")) e[AppearanceKeys.interactiveLight] = j.getBoolean("interactiveLightEnabled")
        if (j.has("hapticsEnabled")) e[AppearanceKeys.hapticsEnabled] = j.getBoolean("hapticsEnabled")
        if (j.has("motionSpeed")) e[AppearanceKeys.motionSpeed] = j.getDouble("motionSpeed").toFloat().coerceIn(0.5f, 1.6f)
        j.optString("motionMode").takeIf { it.isNotBlank() }?.let {
            if (AdmMotionMode.entries.any { m -> m.name == it }) e[AppearanceKeys.motionMode] = it
        }
        if (j.has("experimentalApi34Glass")) e[AppearanceKeys.experimentalApi34Glass] = j.getBoolean("experimentalApi34Glass")
    }
}

