package com.abdallahaler.admglass.browser

import org.junit.Assert.*
import org.junit.Test

class MediaQuickFilterTest {
    private val master = MediaClassifier.classify("https://cdn.invalid/main.m3u8", "Network")!!.copy(
        variants = listOf(360, 720, 1080).map {
            StreamVariant("$it", "https://cdn.invalid/$it.m3u8", "${it}p", heightPx = it, sizeBytes = it * 1000L)
        }
    )

    @Test fun preferredRenditionDrivesRequestAndEstimate() {
        val request = master.toDownloadRequest(master.preferredVariant(800))
        assertEquals("720", request.selectedFormatId)
        assertEquals(720000L, request.sizeBytes)
        assertEquals(1080, master.preferredVariant(Int.MAX_VALUE)?.heightPx)
        assertEquals(360, master.preferredVariant(240)?.heightPx)
    }

    @Test fun quickFiltersUseAvailableEvidence() {
        assertTrue(MediaQuickFilter.HD.accepts(master))
        assertFalse(MediaQuickFilter.HD.accepts(master.copy(variants = emptyList())))
        assertFalse(MediaQuickFilter.RESUME.accepts(master.copy(resumable = true)))
        assertTrue(MediaQuickFilter.RESUME.accepts(master.copy(resumeStatus = ResumeStatus.VERIFIED_206)))
        assertFalse(MediaQuickFilter.SUBS.accepts(master))
        assertFalse(MediaQuickFilter.READY.accepts(master.copy(eligibility = DownloadEligibility.EXPIRED)))
    }

    @Test fun exportDeduplicatesAndOmitsProtectedItemsAndIcons() {
        val items = listOf(master, master, master.copy(url = "blocked", eligibility = DownloadEligibility.DRM_PROTECTED),
            master.copy(url = "icon", isDecorativeIcon = true))
        assertEquals(listOf(master.url), items.exportableUrls())
    }
}
