package com.abdallahaler.admglass.design

import androidx.compose.runtime.compositionLocalOf

/**
 * Independent UI Design Family axis — completely orthogonal to Color Palette (`AppTheme`).
 * Non-glass families (`MATERIAL_EXPRESSIVE`, `CUPERTINO_CLASSIC`, `AMOLED_PERFORMANCE`)
 * physically disable `rememberLayerBackdrop`, `drawBackdrop`, and AGSL shaders for zero GPU overhead.
 */
enum class DesignFamily(
    val labelAr: String,
    val labelEn: String,
    val subtitleAr: String,
    val subtitleEn: String,
    val usesBackdrop: Boolean,
    val cardCornerDp: Int,
    val rimStrength: Float,
) {
    LIQUID_GLASS(
        labelAr = "الزجاج السائل (Liquid Glass)",
        labelEn = "Liquid Glass",
        subtitleAr = "انكسار حقيقي · فقاعات AGSL · حركة Jelly",
        subtitleEn = "Real backdrop refraction · AGSL bubbles · Jelly",
        usesBackdrop = true,
        cardCornerDp = 24,
        rimStrength = 0.90f,
    ),
    MATERIAL_EXPRESSIVE(
        labelAr = "Material 3 Expressive",
        labelEn = "Material 3 Expressive",
        subtitleAr = "أسطح Material ناعمة بدون طبقات Backdrop",
        subtitleEn = "Tonal M3 surfaces · Zero Backdrop passes",
        usesBackdrop = false,
        cardCornerDp = 26,
        rimStrength = 0.22f,
    ),
    CUPERTINO_CLASSIC(
        labelAr = "Cupertino Classic",
        labelEn = "Cupertino Classic",
        subtitleAr = "بطاقات وحواف نظيفة بنمط iOS كلاسيكي خفيف",
        subtitleEn = "Crisp iOS-inspired surfaces · Zero Backdrop passes",
        usesBackdrop = false,
        cardCornerDp = 18,
        rimStrength = 0.48f,
    ),
    AMOLED_PERFORMANCE(
        labelAr = "AMOLED للأداء الأقصى",
        labelEn = "AMOLED Performance",
        subtitleAr = "أسود نقي · أقل استهلاك بطارية وGPU",
        subtitleEn = "Pure black · Minimal GPU & battery load",
        usesBackdrop = false,
        cardCornerDp = 16,
        rimStrength = 0.32f,
    );

    companion object {
        fun fromNameOrDefault(name: String?): DesignFamily =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: LIQUID_GLASS
    }
}

val LocalDesignFamily = compositionLocalOf { DesignFamily.LIQUID_GLASS }

/** Shape style for the moving navigation lens in LiquidBottomBar. */
enum class NavLensStyle(val labelAr: String, val labelEn: String) {
    CAPSULE("كبسولة مستديرة", "Rounded Capsule"),
    CIRCLE("عدسة دائرية (1:1)", "True Circle (1:1)"),
}

/** Display mode for the floating active-download mini pill. */
enum class MiniPillMode(val labelAr: String, val labelEn: String) {
    CAPSULE("شريط كبسولة كامل", "Full Capsule Pill"),
    BUBBLE("فقاعة دائرية مضغوطة", "Compact Circular Bubble"),
    HIDDEN("مخفي", "Hidden"),
}

/**
 * Calibrated Liquid Glass optical presets with zero default rainbow bleed (dispersion = 0f).
 * Transparency vs Opacity are clearly distinguished: [opacity] is the surface tint fill alpha.
 */
enum class GlassPreset(
    val labelAr: String,
    val labelEn: String,
    val blur: Float,
    val opacity: Float,
    val refractionHeight: Float,
    val refractionAmount: Float,
    val chromaticDispersion: Float,
) {
    BALANCED(
        labelAr = "متوازن (موصى به)",
        labelEn = "Balanced (Default)",
        blur = 0.48f,
        opacity = 0.36f,
        refractionHeight = 0.95f,
        refractionAmount = 1.05f,
        chromaticDispersion = 0.0f,
    ),
    CLEAR(
        labelAr = "شفاف صافي (Clear)",
        labelEn = "Clear Crystal",
        blur = 0.40f,
        opacity = 0.30f,
        refractionHeight = 1.05f,
        refractionAmount = 1.15f,
        chromaticDispersion = 0.0f,
    ),
    FROSTED(
        labelAr = "ضبابي ناعم (Frosted)",
        labelEn = "Soft Frosted",
        blur = 0.55f,
        opacity = 0.44f,
        refractionHeight = 0.85f,
        refractionAmount = 0.90f,
        chromaticDispersion = 0.0f,
    ),
    PERFORMANCE(
        labelAr = "أداء عالٍ (بدون انكسار)",
        labelEn = "Performance (Zero Lens)",
        blur = 0.25f,
        opacity = 0.58f,
        refractionHeight = 0.0f,
        refractionAmount = 0.0f,
        chromaticDispersion = 0.0f,
    );

    companion object {
        fun fromNameOrDefault(name: String?): GlassPreset =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: BALANCED
    }
}

/**
 * 9-stage optical isolation stages (Spec Section A.3) for diagnosing layer clipping and shader bleed
 * on a high-contrast checkerboard backdrop inside Glass Lab.
 */
enum class OpticalIsolationStage(val index: Int, val labelAr: String, val labelEn: String) {
    STAGE_1_SHAPE_ONLY(1, "1. الشكل واللون فقط", "1. Shape + Fill Only"),
    STAGE_2_BACKDROP_RAW(2, "2. Backdrop بلا مؤثرات", "2. Raw Backdrop (No Blur/Lens)"),
    STAGE_3_BLUR_ONLY(3, "3. Blur فقط", "3. Blur Only"),
    STAGE_4_LENS_NO_CHROMA(4, "4. Lens فقط (بدون ألوان)", "4. Lens Only (Chroma=Off)"),
    STAGE_5_VIBRANCY_COLOR(5, "5. Vibrancy + Color Controls", "5. Vibrancy + Color Controls"),
    STAGE_6_ADAPTIVE_SCENE(6, "6. AdaptiveScene", "6. AdaptiveScene"),
    STAGE_7_RIM_SHADOW(7, "7. الحواف والظل الخارجي", "7. Rim + Outside Shadow"),
    STAGE_8_MOTION_SCALE(8, "8. حركة Scale/Translate", "8. Motion Scale/Translate"),
    STAGE_9_FULL_COMBINED(9, "9. جميع المراحل مدمجة", "9. Full Combined"),
}

