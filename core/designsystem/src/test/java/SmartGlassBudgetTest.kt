package com.abdallahaler.admglass.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartGlassBudgetTest {
    @Test
    fun budgetTransitionsBetweenFullRelaxedEcoAndLightweight() {
        assertEquals(GlassBudgetMode.FULL, computeGlassBudgetMode(false, false, 10_000L, 0L))
        assertEquals(GlassBudgetMode.RELAXED_8S, computeGlassBudgetMode(false, false, 10_000L, 18_000L))
        assertEquals(GlassBudgetMode.FULL, computeGlassBudgetMode(false, false, 18_001L, 18_000L))
        assertEquals(GlassBudgetMode.THERMAL_ECO, computeGlassBudgetMode(false, true, 10_000L, 18_000L))
        assertEquals(GlassBudgetMode.LIGHTWEIGHT, computeGlassBudgetMode(true, false, 10_000L, 0L))
    }

    @Test
    fun refreshRateAwareJankThresholdAdaptsFor60And120Hz() {
        val t60 = jankThresholdMsForRefreshRate(60f)
        val t90 = jankThresholdMsForRefreshRate(90f)
        val t120 = jankThresholdMsForRefreshRate(120f)
        assertTrue("60Hz threshold should be ~22.5ms, got $t60", t60 in 21.5f..23.5f)
        assertTrue("90Hz threshold ($t90) should be stricter than 60Hz ($t60)", t90 < t60)
        assertTrue("120Hz threshold ($t120) should be ~11.25ms", t120 in 10.5f..12.5f)
    }

    @Test
    fun nonGlassDesignFamiliesPhysicallyDisableBackdropPasses() {
        assertTrue(DesignFamily.LIQUID_GLASS.usesBackdrop)
        assertFalse(DesignFamily.MATERIAL_EXPRESSIVE.usesBackdrop)
        assertFalse(DesignFamily.CUPERTINO_CLASSIC.usesBackdrop)
        assertFalse(DesignFamily.AMOLED_PERFORMANCE.usesBackdrop)
        assertEquals(DesignFamily.LIQUID_GLASS, DesignFamily.fromNameOrDefault("UNKNOWN"))
        assertEquals(DesignFamily.MATERIAL_EXPRESSIVE, DesignFamily.fromNameOrDefault("MATERIAL_EXPRESSIVE"))
    }
}
