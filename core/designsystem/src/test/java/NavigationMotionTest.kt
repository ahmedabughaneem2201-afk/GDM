package com.abdallahaler.admglass.design

import org.junit.Assert.*
import org.junit.Test

/**
 * Automated JVM verification of NAV-01 .. NAV-04 MPV67 Navigation Jelly Gesture Contract:
 * - Cumulative displacement delta (no absolute X jump bug!)
 * - RTL & LTR lens horizontal offset math relative to Alignment.CenterStart
 * - Cancel restores prior selected tab without committing a new index
 * - Quick tap vs multi-tab slide settling accurately
 */
class NavigationMotionTest {

    @Test
    fun nav02_nav03_cumulativeDeltaTracksSmoothlyWithoutJumpingToEdge() {
        val motion = NavigationJellyMotion(initialIndex = 0, tabCount = 4)
        // Bar width = 328dp -> inset 4dp each side -> 320dp / 4 = 80dp per tab
        motion.resize(328f, 72f)

        // Start touch at tab 1 center (x = 124dp)
        motion.begin(positionX = 124f, positionY = 36f)
        // Small cumulative drag +10dp right should NOT jump to tab 3 (previously passing absolute 134dp slammed it!)
        motion.drag(distanceX = 10f, distanceY = 0f)
        motion.advance(0.016)
        assertEquals(1, motion.finish())

        // Drag one full tab width (+80dp) from tab 1 -> lands cleanly on tab 2
        motion.begin(positionX = 124f, positionY = 36f)
        motion.drag(distanceX = 80f, distanceY = 0f)
        assertEquals(2, motion.finish())

        // Drag backward (-80dp) from tab 2 -> lands cleanly back on tab 1
        motion.begin(positionX = 204f, positionY = 36f)
        motion.drag(distanceX = -80f, distanceY = 0f)
        assertEquals(1, motion.finish())
    }

    @Test
    fun nav04_cancelRestoresPriorSelectionWithoutCommit() {
        val motion = NavigationJellyMotion(initialIndex = 0, tabCount = 4)
        motion.resize(328f, 72f)
        motion.begin(positionX = 44f, positionY = 36f)
        motion.drag(distanceX = 160f, distanceY = 0f)
        // Multi-touch cancel restores index 0
        motion.cancel(restoreIndex = 0)
        assertFalse(motion.dragging)
        repeat(120) { motion.advance(0.016) }
        assertEquals(0f, motion.frame.position, 0.02f)
        assertFalse("Frame loop must stop at rest (zero idle CPU)", motion.running)
    }

    @Test
    fun nav01_lensTranslationXAlignsExactlyInBothLtrAndRtl() {
        val tabW = 80f
        // LTR: CenterStart is visual 0
        assertEquals(0f, computeLensTranslationXPx(0f, 4, tabW, rtl = false), 0.01f)
        assertEquals(80f, computeLensTranslationXPx(1f, 4, tabW, rtl = false), 0.01f)
        assertEquals(240f, computeLensTranslationXPx(3f, 4, tabW, rtl = false), 0.01f)

        // RTL: CenterStart is rightmost tab (visual 3); visual 3 -> 0px, visual 0 -> -240px
        assertEquals(0f, computeLensTranslationXPx(3f, 4, tabW, rtl = true), 0.01f)
        assertEquals(-80f, computeLensTranslationXPx(2f, 4, tabW, rtl = true), 0.01f)
        assertEquals(-240f, computeLensTranslationXPx(0f, 4, tabW, rtl = true), 0.01f)
    }
}
