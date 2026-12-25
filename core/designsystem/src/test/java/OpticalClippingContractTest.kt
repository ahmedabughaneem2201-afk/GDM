package com.abdallahaler.admglass.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpticalClippingContractTest {

    @Test
    fun balancedPresetsDefaultToZeroChromaticDispersion() {
        for (preset in GlassPreset.entries) {
            assertEquals("Preset ${preset.name} must default to 0 dispersion", 0f, preset.chromaticDispersion, 0.0001f)
        }
        assertEquals(0f, LiquidPhysicsConfig().chromaticDispersion, 0.0001f)
        assertEquals(0f, GlassPreset.PERFORMANCE.refractionHeight, 0.0001f)
        assertEquals(0f, GlassPreset.PERFORMANCE.refractionAmount, 0.0001f)
    }

    @Test
    fun centeredCircleLensMathLtrAndRtl() {
        // 4 tabs of 100px each, true 1:1 circular lens of 60px -> centerInset = 20px
        val tabW = 100f
        val lensW = 60f
        // LTR: tab 0 starts at +20px, tab 3 starts at +320px
        assertEquals(20f, computeCenteredLensTranslationXPx(0f, 4, tabW, lensW, rtl = false), 0.01f)
        assertEquals(120f, computeCenteredLensTranslationXPx(1f, 4, tabW, lensW, rtl = false), 0.01f)
        assertEquals(320f, computeCenteredLensTranslationXPx(3f, 4, tabW, lensW, rtl = false), 0.01f)

        // RTL: Alignment.CenterStart is visual 3 (rightmost), so visual 3 -> -20px, visual 0 -> -320px
        assertEquals(-20f, computeCenteredLensTranslationXPx(3f, 4, tabW, lensW, rtl = true), 0.01f)
        assertEquals(-120f, computeCenteredLensTranslationXPx(2f, 4, tabW, lensW, rtl = true), 0.01f)
        assertEquals(-320f, computeCenteredLensTranslationXPx(0f, 4, tabW, lensW, rtl = true), 0.01f)
    }

    @Test
    fun nineOpticalIsolationStagesAreOrdered() {
        val stages = OpticalIsolationStage.entries
        assertEquals(9, stages.size)
        stages.forEachIndexed { idx, stage ->
            assertEquals(idx + 1, stage.index)
            assertTrue(stage.labelAr.isNotBlank())
            assertTrue(stage.labelEn.isNotBlank())
        }
    }
}
