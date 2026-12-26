package com.abdallahaler.admglass.browser

import androidx.compose.ui.graphics.vector.PathParser
import com.abdallahaler.admglass.design.BrowserGlyph
import org.junit.Assert.*
import org.junit.Test

class BrowserActionsTest {
    @Test fun smallScreensAndLargeFontsUseSingleColumn() {
        assertEquals(1, browserColumns(275f, 1f))
        assertEquals(2, browserColumns(320f, 1f))
        assertEquals(1, browserColumns(320f, 1.5f))
        assertEquals(2, browserColumns(640f, 2f))
    }

    @Test fun bothLayersParseAndHaveMotion() {
        for (glyph in BrowserGlyph.entries) {
            for (d in listOf(glyph.shell, glyph.accent)) {
                assertTrue(glyph.name, PathParser().parsePathString(d).toNodes().size >= 2)
            }
            assertTrue(glyph.name, glyph.dx != 0 || glyph.dy != 0 || glyph.tilt != 0)
        }
    }

    @Test fun iconsHaveDistinctSilhouettesAndDetails() {
        val entries = BrowserGlyph.entries
        assertEquals(entries.size, entries.map { it.shell to it.accent }.distinct().size)
    }
}
