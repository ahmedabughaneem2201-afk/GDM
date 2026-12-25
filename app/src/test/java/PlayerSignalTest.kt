package com.abdallahaler.admglass.browser

import org.junit.Assert.*
import org.junit.Test

class PlayerSignalTest {
    private val page = "https://watch.invalid/episode/1"
    private val title = "Black Clover 2nd Season · الحلقة 1"
    private val origin = "https://player.invalid"
    private val signal = PlayerSignal(origin, 42, 1300, true, false, false, 0)
    @Test fun playbackIsNotAFile() {
        val blob = playerCandidate("blob:$origin/uuid",page,title,signal,1920,1080)!!
        assertEquals(DownloadEligibility.MSE_NO_DIRECT_SOURCE,blob.eligibility)
        assertEquals(title,blob.title)
        assertEquals(DownloadEligibility.DRM_PROTECTED,
            playerCandidate("$origin/film.mp4",page,title,signal.copy(locked=true),1280,720)!!.eligibility)
        for (src in listOf("file:///tmp/a.mp4","javascript:alert(1)","$origin/thumb.jpg","https://user@host/video.mp4"))
            assertNull(playerCandidate(src,page,title,signal,0,0))
    }
    @Test fun nestedExtensionlessSourceNamedFromParent() {
        val video = playerCandidate("$origin/stream?id=22",page,title,signal,1920,1080)!!
        assertEquals(title,video.title)
        assertTrue(video.toDownloadRequest().suggestedFilename.contains("الحلقة 1"))
        assertTrue(video.toDownloadRequest(null, "Custom").suggestedFilename.startsWith("Custom"))
        assertEquals(1080,video.heightPx)
    }
    @Test fun resumeOnlyForConsistentPlayer() {
        val h = BrowserHistoryItem(page,title,seconds=42,duration=1300,origin=origin)
        assertEquals(42,resumePoint(h,origin,1301))
        assertEquals(0,resumePoint(h,origin,55))
        assertEquals(0,resumePoint(h,"https://other.invalid",1300))
        assertEquals(0,resumePoint(null,origin,1300))
        assertEquals(0,resumePoint(h.copy(seconds=1299),origin,1300))
    }
}
