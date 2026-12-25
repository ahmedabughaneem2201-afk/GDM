package com.abdallahaler.admglass.design

import org.junit.Assert.*
import org.junit.Test

class OpticsTest {
    private val glass = LiquidGlassSettings(.58f, .55f, 1.12f, 1.28f, true, true, true, 1f, 0f, 1f,
        LiquidGlassHighlightStyle.Component, 1f, 1f, 1f)

    @Test fun lensFitsSmallSurface() {
        val pass = resolveLiquidGlassPass(glass, 100f, 80f, 60f, surfaceMinDimensionPx = 20f)
        assertTrue(pass.refractionAmountPx <= 8.5f && pass.refractionHeightPx < 8f)
        assertEquals(24f, pass.blurRadiusPx, .001f)
    }

    @Test fun nonFiniteInputsDoNotReachLens() {
        val pass = resolveLiquidGlassPass(glass, Float.NaN, Float.POSITIVE_INFINITY, 2f)
        assertFalse(pass.applyBlur || pass.applyLens || pass.chromaticAberration)
    }

    @Test fun economyPolicy() {
        assertTrue(useEconomy(true, false, false, 2))
        assertTrue(useEconomy(true, true, false, 0))
        assertTrue(useEconomy(true, false, true, 0))
        assertFalse(useEconomy(true, false, false, 1))
    }
}
