package com.abdallahaler.admglass.browser

import org.junit.Assert.*
import org.junit.Test

class EpisodeTest {
    @Test fun mixed() {
        val info = episodeInfo("Black Clover 2nd Season · الحلقة ١")!!
        assertEquals("S02E01",info.episodeCode)
        assertEquals("Black Clover/Season 02",episodePath(info))
    }
    @Test fun arabic() {
        assertEquals("S03E15",episodeInfo("مسلسل النور الموسم الثالث الحلقة ١٥")?.episodeCode)
        assertNull(episodeInfo("Movie 2024 1080p"))
    }
    @Test fun groupsOnlyByHostname() {
        val src = MediaClassifier.classify("https://cdn.invalid/v.mp4?token=123","Network")!!
        assertEquals("cdn.invalid",src.server())
    }
}
