package com.abdallahaler.admglass.design

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Unified ADM Motion Mode (aligned with `motion_tokens.json` schema `adm.motion.proposal.v1`).
 * `SYSTEM` delegates to Android animator scale + Smart Glass economy mode.
 * `REDUCED` and `OFF` disable live loops, parallax, live blur, and non-essential transitions.
 */
enum class AdmMotionMode(val labelAr: String, val labelEn: String) {
    SYSTEM("النظام", "System"),
    FULL("كامل", "Full"),
    REDUCED("مخفف", "Reduced"),
    OFF("إيقاف", "Off"),
}

/**
 * Safe rendering tier gate keeping Android 13 (API 33) and below on the proven flat/light fallback.
 * Experimental API 34+ AGSL shaders are strictly opt-in behind a feature flag and fall back on failure.
 */
enum class GlassRendererTier {
    FLAT_FALLBACK,
    EXPERIMENTAL_AGSL_API34,
}

object AdmMotionTokens {
    const val SCHEMA = "adm.motion.proposal.v1"

    // Durations (ms)
    const val TAP_MS = 100
    const val FADE_MS = 180
    const val NAVIGATION_MS = 240
    const val SHEET_MS = 280
    const val PROGRESS_MS = 200

    // Scale & touch targets
    const val PRESSED_SCALE = 0.97f
    const val REST_SCALE = 1.0f
    const val MIN_TOUCH_DP = 48

    // Telemetry sampling bounds (never extrapolate progress!)
    const val SAMPLE_MIN_MS = 250L
    const val SAMPLE_MAX_MS = 1000L
    const val DISPLAY_EWMA_ALPHA = 0.35
    const val DISABLE_EXTRAPOLATION = true

    /** Resolves user-requested [AdmMotionMode] against OS animator state and economy/power-save mode. */
    fun resolveEffectiveMode(
        requested: AdmMotionMode,
        systemAnimatorsEnabled: Boolean,
        lowPowerOrEconomy: Boolean,
    ): AdmMotionMode = when {
        requested == AdmMotionMode.OFF -> AdmMotionMode.OFF
        !systemAnimatorsEnabled -> AdmMotionMode.OFF
        requested == AdmMotionMode.REDUCED -> AdmMotionMode.REDUCED
        lowPowerOrEconomy -> AdmMotionMode.REDUCED
        else -> AdmMotionMode.FULL
    }

    /** Effective duration in ms; returns 0 under REDUCED/OFF for instant responsive feedback. */
    fun durationMs(baseMs: Int, effectiveMode: AdmMotionMode): Int =
        if (effectiveMode == AdmMotionMode.FULL) baseMs.coerceAtLeast(0) else 0

    /**
     * Verified download progress fraction derived strictly from committed bytes:
     * - Returns `1f` ONLY when [completed] is true.
     * - Returns `null` when [totalBytes] is unknown (`null` or `<= 0`) — never fakes progress.
     */
    fun verifiedProgressFraction(verifiedBytes: Long, totalBytes: Long?, completed: Boolean): Float? = when {
        completed -> 1f
        totalBytes == null || totalBytes <= 0L -> null
        else -> (verifiedBytes.coerceAtLeast(0L).toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    /** Clamps animated presentation progress so it NEVER exceeds the real verified byte target. */
    fun clampDisplayProgress(animated: Float, verifiedTarget: Float): Float {
        val safeTarget = verifiedTarget.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val safeAnim = animated.takeIf { it.isFinite() } ?: 0f
        return safeAnim.coerceIn(0f, safeTarget)
    }

    /**
     * Safe renderer gate (GLASS-01..04):
     * API 33 (Android 13) and below ALWAYS return [GlassRendererTier.FLAT_FALLBACK].
     */
    fun resolveRendererTier(
        apiLevel: Int,
        experimentalApi34GlassFlag: Boolean,
        effectiveMode: AdmMotionMode,
        lowPower: Boolean,
        shaderFailed: Boolean,
    ): GlassRendererTier {
        if (apiLevel < 34 || !experimentalApi34GlassFlag || effectiveMode != AdmMotionMode.FULL || lowPower || shaderFailed) {
            return GlassRendererTier.FLAT_FALLBACK
        }
        return GlassRendererTier.EXPERIMENTAL_AGSL_API34
    }
}

val LocalAdmMotionMode = staticCompositionLocalOf { AdmMotionMode.SYSTEM }
