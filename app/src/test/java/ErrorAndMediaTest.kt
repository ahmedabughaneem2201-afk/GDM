package com.abdallahaler.admglass.downloads

import com.abdallahaler.admglass.browser.CandidateKind
import com.abdallahaler.admglass.browser.MediaClassifier
import com.abdallahaler.admglass.browser.PerTabMediaRegistry
import org.junit.Assert.*
import org.junit.Test

class ErrorAndMediaTest {
    @Test fun separatesWarningFromRealErrorInYtDlpLogs() {
        val raw = "WARNING: Your yt-dlp version (2025.11.12) is older than 90 days!\nERROR: unable to download video data: HTTP Error 403: Forbidden"
        val extracted = ErrorTranslator.extractRealErrorLine(raw)
        assertFalse(extracted.contains("older than 90 days"))
        assertTrue(extracted.contains("403"))
        val ar = ErrorTranslator.translate(raw, arabic = true)
        assertTrue(ar.userMessage.contains("403"))
        assertTrue(ar.suggestFallback)
    }

    @Test fun classifiesAndDeduplicatesBrowserMediaPerTab() {
        val reg = PerTabMediaRegistry()
        val hls = MediaClassifier.classify("https://cdn.example.com/live/stream.m3u8?token=abc")
        val mp4 = MediaClassifier.classify("https://cdn.example.com/videos/clip.mp4")
        val html = MediaClassifier.classify("https://students.up.edu.ps/login.aspx")
        assertEquals(CandidateKind.STREAM, hls?.kind)
        assertEquals(CandidateKind.VIDEO, mp4?.kind)
        assertNull(html)
        reg.record(1, hls!!)
        reg.record(1, hls) // duplicate ignored
        reg.record(1, mp4!!)
        assertEquals(2, reg.list(1).size)
        assertEquals(0, reg.list(2).size)
    }
}
