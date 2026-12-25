package com.abdallahaler.admglass.downloads

import com.abdallahaler.admglass.browser.MediaClassifier
import com.abdallahaler.admglass.browser.PerTabMediaRegistry
import com.abdallahaler.admglass.engine.RouteKind
import com.abdallahaler.admglass.engine.UrlResolver
import com.abdallahaler.admglass.player.MediaPlayerActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistAndPlayerTest {
    @Test
    fun detectsYoutubeAndSoundcloudPlaylistsViaUrlResolver() {
        assertEquals(RouteKind.PLAYLIST, UrlResolver.resolve("https://www.youtube.com/playlist?list=PL1234567890")?.kind)
        assertEquals(RouteKind.PLAYLIST, UrlResolver.resolve("https://youtu.be/dQw4w9WgXcQ?list=PLabcdef")?.kind)
        assertEquals(RouteKind.PLAYLIST, UrlResolver.resolve("https://soundcloud.com/artist/sets/chill-mix")?.kind)
        assertEquals(RouteKind.MEDIA_EXTRACTOR, UrlResolver.resolve("https://youtu.be/dQw4w9WgXcQ")?.kind)
        assertFalse(PlaylistExtractor.isPlaylistUrl("https://students.up.edu.ps/"))
    }

    @Test
    fun browserRegistryIsUnboundedAndGenerationIsolated() {
        val reg = PerTabMediaRegistry()
        val gen1 = reg.beginNavigation(1)
        val longName = "محاضرة_خوارزميات_متقدمة_الفصل_الدراسي_الأول_جامعة_فلسطين_نسخة_محدثة_كاملة_جدا_2026_final_v2.pdf"
        assertTrue(longName.length > 80)
        for (i in 1..60) {
            val cand = MediaClassifier.classify(
                rawUrl = "https://example.edu/files/${i}_$longName",
                source = "Network",
                sourcePage = "https://example.edu/course",
                mimeType = "application/pdf",
                sizeBytes = 1024L * i,
            )
            assertNotNull(cand)
            reg.record(1, cand!!, expectedGeneration = gen1)
        }
        val items = reg.list(1)
        assertEquals(60, items.size) // Proves 40-item cap is removed
        assertTrue(items.first().originalFilename.length > 80) // Proves 80-char truncation is removed

        // Fast navigation to next page must reject stale gen1 candidates
        val gen2 = reg.beginNavigation(1)
        assertTrue(gen2 > gen1)
        assertEquals(0, reg.list(1).size)
        val stale = MediaClassifier.classify("https://example.edu/old.pdf")!!
        reg.record(1, stale, expectedGeneration = gen1)
        assertEquals(0, reg.list(1).size)
    }

    @Test
    fun detectsPlayableMediaForInternalPlayer() {
        assertTrue(MediaPlayerActivity.isPlayableMedia("محاضرة_1.mp4"))
        assertTrue(MediaPlayerActivity.isPlayableMedia("video.mkv"))
        assertTrue(MediaPlayerActivity.isPlayableMedia("audio.m4a"))
        assertFalse(MediaPlayerActivity.isPlayableMedia("lecture_notes.pdf"))
        assertFalse(MediaPlayerActivity.isPlayableMedia("slides.pptx"))
        assertFalse(MediaPlayerActivity.isPlayableMedia("archive.zip"))
    }
}
