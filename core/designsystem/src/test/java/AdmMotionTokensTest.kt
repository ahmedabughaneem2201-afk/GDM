package com.abdallahaler.admglass.design

import org.junit.Assert.*
import org.junit.Test

/**
 * Unit tests for ADM-028-C29 unified motion tokens & safe API 34+ glass gate:
 * - MOT-01..04: AdmMotionMode resolution & duration scaling.
 * - YASH-02 / ADV-03: Verified progress clamping never exceeds real committed bytes.
 * - GLASS-01..04: Android 13 (API 33) always falls back to FLAT_FALLBACK; API 34+ is opt-in & fail-safe.
 */
class AdmMotionTokensTest {

    @Test
    fun mot01_mot04_effectiveModeAndDurations() {
        assertEquals("adm.motion.proposal.v1", AdmMotionTokens.SCHEMA)
        assertEquals(48, AdmMotionTokens.MIN_TOUCH_DP)
        assertEquals(AdmMotionMode.FULL, AdmMotionTokens.resolveEffectiveMode(AdmMotionMode.SYSTEM, true, false))
        assertEquals(AdmMotionMode.REDUCED, AdmMotionTokens.resolveEffectiveMode(AdmMotionMode.SYSTEM, true, true))
        assertEquals(AdmMotionMode.OFF, AdmMotionTokens.resolveEffectiveMode(AdmMotionMode.SYSTEM, false, false))
        assertEquals(AdmMotionMode.REDUCED, AdmMotionTokens.resolveEffectiveMode(AdmMotionMode.REDUCED, true, false))
        assertEquals(AdmMotionMode.OFF, AdmMotionTokens.resolveEffectiveMode(AdmMotionMode.OFF, true, false))

        assertEquals(200, AdmMotionTokens.durationMs(AdmMotionTokens.PROGRESS_MS, AdmMotionMode.FULL))
        assertEquals(0, AdmMotionTokens.durationMs(AdmMotionTokens.PROGRESS_MS, AdmMotionMode.REDUCED))
        assertEquals(0, AdmMotionTokens.durationMs(AdmMotionTokens.NAVIGATION_MS, AdmMotionMode.OFF))
    }

    @Test
    fun mot03_verifiedProgressNeverExtrapolatesOrLeads() {
        assertNull(AdmMotionTokens.verifiedProgressFraction(500L, null, false))
        assertNull(AdmMotionTokens.verifiedProgressFraction(500L, 0L, false))
        assertEquals(0.25f, AdmMotionTokens.verifiedProgressFraction(250L, 1000L, false)!!, 0.0001f)
        assertEquals(1f, AdmMotionTokens.verifiedProgressFraction(1000L, 1000L, true)!!, 0.0001f)
        assertEquals(1f, AdmMotionTokens.verifiedProgressFraction(0L, null, true)!!, 0.0001f)

        // Presentation clamp: animated value can NEVER exceed verified target
        assertEquals(0.30f, AdmMotionTokens.clampDisplayProgress(0.85f, 0.30f), 0.0001f)
        assertEquals(0.0f, AdmMotionTokens.clampDisplayProgress(-0.2f, 0.50f), 0.0001f)
        assertEquals(0.0f, AdmMotionTokens.clampDisplayProgress(Float.NaN, 0.50f), 0.0001f)
    }

    @Test
    fun glass01_to_glass04_api33AlwaysFlatAndApi34OptInSafe() {
        // Android 13 (API 33) MUST always stay FLAT_FALLBACK even when flag is true
        assertEquals(
            GlassRendererTier.FLAT_FALLBACK,
            AdmMotionTokens.resolveRendererTier(33, true, AdmMotionMode.FULL, false, false),
        )
        // Android 14 (API 34) defaults to FLAT_FALLBACK unless user opted in
        assertEquals(
            GlassRendererTier.FLAT_FALLBACK,
            AdmMotionTokens.resolveRendererTier(34, false, AdmMotionMode.FULL, false, false),
        )
        // Opt-in enabled under FULL mode, healthy GPU, no low power -> EXPERIMENTAL_AGSL_API34
        assertEquals(
            GlassRendererTier.EXPERIMENTAL_AGSL_API34,
            AdmMotionTokens.resolveRendererTier(34, true, AdmMotionMode.FULL, false, false),
        )
        // Shader failure, low power, or REDUCED mode -> safe FLAT_FALLBACK
        assertEquals(
            GlassRendererTier.FLAT_FALLBACK,
            AdmMotionTokens.resolveRendererTier(34, true, AdmMotionMode.FULL, false, true),
        )
        assertEquals(
            GlassRendererTier.FLAT_FALLBACK,
            AdmMotionTokens.resolveRendererTier(34, true, AdmMotionMode.FULL, true, false),
        )
        assertEquals(
            GlassRendererTier.FLAT_FALLBACK,
            AdmMotionTokens.resolveRendererTier(34, true, AdmMotionMode.REDUCED, false, false),
        )
    }
}
