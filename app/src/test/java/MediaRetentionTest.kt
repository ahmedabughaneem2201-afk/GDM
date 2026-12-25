package com.abdallahaler.admglass.browser

import org.junit.Assert.*
import org.junit.Test

class MediaRetentionTest {
    @Test fun signedExtensionlessUrlsAndFalsePositives() {
        fun category(path: String) = MediaClassifier.classify("https://cdn.example/$path")?.category
        assertEquals(MediaCategory.STREAM, category("file?type=application%2Fdash%2Bxml"))
        assertEquals(MediaCategory.AUDIO, category("serve?response-content-type=audio%2Fmpeg"))
        assertEquals(MediaCategory.VIDEO, category("stats.example.mp4?src=google-analytics.com"))
        assertNull(category("file?type=text/html"))
        assertNull(MediaClassifier.classify("https://a.google-analytics.com/test.mp4"))
    }
    @Test fun posterFloodAndLateCallbacks() {
        val r = PerTabMediaRegistry(2)
        val gen = r.beginNavigation(1)
        fun add(name: String) = r.record(1, MediaClassifier.classify("https://cdn.example/$name")!!, gen)
        add("a.mp4")
        add("b.m3u8")
        repeat(50) { add("poster$it.jpg") }
        assertEquals(2, r.list(1).count { it.isVideoLike })
        r.beginNavigation(1)
        assertTrue(add("stale.mp4").isEmpty())
    }
}
