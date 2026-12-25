package com.abdallahaler.admglass

import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task
import com.abdallahaler.admglass.downloads.AnalyticsAggregator
import com.abdallahaler.admglass.downloads.DownloadRule
import com.abdallahaler.admglass.downloads.DownloadRuleEngine
import com.abdallahaler.admglass.downloads.FailureDiagnosticsEngine
import com.abdallahaler.admglass.downloads.MediaFormatOption
import com.abdallahaler.admglass.downloads.MediaMode
import com.abdallahaler.admglass.downloads.SuggestedFixAction
import com.abdallahaler.admglass.downloads.suggestBestFittingFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class C33UltraFeaturesTest {

    @Test
    fun failureDiagnostics_mapsCommonHttpStorageAndNetworkErrors() {
        assertEquals(SuggestedFixAction.REFRESH_LINK, FailureDiagnosticsEngine.diagnose("REFUSED: HTTP 403").action)
        assertEquals(SuggestedFixAction.REFRESH_LINK, FailureDiagnosticsEngine.diagnose("BAD_LINK: HTTP 404").action)
        assertEquals(SuggestedFixAction.REDUCE_CONNECTIONS, FailureDiagnosticsEngine.diagnose("SERVER: HTTP 429 Retry-After=10").action)
        assertEquals(SuggestedFixAction.REFRESH_LINK, FailureDiagnosticsEngine.diagnose("SOURCE_CHANGED: ETag changed").action)
        assertEquals(SuggestedFixAction.FREE_STORAGE, FailureDiagnosticsEngine.diagnose("ENOSPC: no space left on device").action)
        assertEquals(SuggestedFixAction.OPEN_NETWORK_SETTINGS, FailureDiagnosticsEngine.diagnose("NETWORK: WIFI required").action)
        assertEquals(SuggestedFixAction.OPEN_BROWSER, FailureDiagnosticsEngine.diagnose("URL returned HTML webpage").action)
        assertEquals(SuggestedFixAction.RETRY_NOW, FailureDiagnosticsEngine.diagnose("SocketTimeoutException").action)
    }

    @Test
    fun suggestBestFittingFormat_picksHighestFittingVideoAudioWithinBudget() {
        val formats = listOf(
            MediaFormatOption("f1080", "1080p", "mp4", 1080, 30, "avc", "aac", 900L * 1024 * 1024, MediaMode.VIDEO_AUDIO, "1080"),
            MediaFormatOption("f720", "720p", "mp4", 720, 30, "avc", "aac", 400L * 1024 * 1024, MediaMode.VIDEO_AUDIO, "720"),
            MediaFormatOption("f480", "480p", "mp4", 480, 30, "avc", "aac", 180L * 1024 * 1024, MediaMode.VIDEO_AUDIO, "480"),
            MediaFormatOption("ao", "128k AAC", "m4a", null, null, null, "aac", 20L * 1024 * 1024, MediaMode.AUDIO_ONLY, "ao"),
        )
        // 500 MB free -> 85% budget = 425 MB -> picks 720p (400 MB)
        val pick = suggestBestFittingFormat(formats, availableBytes = 500L * 1024 * 1024)
        assertNotNull(pick)
        assertEquals("f720", pick!!.id)
        // 10 MB free -> nothing fits
        assertNull(suggestBestFittingFormat(formats, availableBytes = 10L * 1024 * 1024))
    }

    @Test
    fun downloadRuleEngine_matchesHostAndExtensionsAndRoundTripsJson() {
        val rules = listOf(
            DownloadRule(id = "r1", name = "Disabled rule", enabled = false, extensionMatch = "mkv", targetSubfolder = "Bad"),
            DownloadRule(id = "r2", name = "GitHub APKs", enabled = true, hostContains = "github.com", extensionMatch = "apk,xapk", targetSubfolder = "GitHubAPKs", maxSpeedKib = 1024, priorityBoost = 3),
            DownloadRule(id = "r3", name = "Videos", enabled = true, extensionMatch = "mp4,mkv", targetSubfolder = "Video"),
        )
        val m1 = DownloadRuleEngine.matchFirst(rules, "https://github.com/org/repo/releases/app.apk", "app.apk")
        assertNotNull(m1)
        assertEquals("GitHubAPKs", m1!!.targetSubfolder)
        assertEquals(1024, m1.maxSpeedKib)

        val m2 = DownloadRuleEngine.matchFirst(rules, "https://cdn.example.com/ep01.mkv", "ep01.mkv")
        assertNotNull(m2)
        assertEquals("Video", m2!!.targetSubfolder)

        assertNull(DownloadRuleEngine.matchFirst(rules, "https://example.com/doc.pdf", "doc.pdf"))

        val roundTripped = DownloadRuleEngine.fromJson(DownloadRuleEngine.toJson(rules))
        assertEquals(3, roundTripped.size)
        assertEquals("GitHubAPKs", roundTripped[1].targetSubfolder)
        assertEquals(3, roundTripped[1].priorityBoost)
    }

    @Test
    fun analyticsAggregator_tracksBucketsPeakAndDuplicates() {
        val now = 1_798_150_000_000L // Dec 2026 fixed timestamp
        val buckets = mutableMapOf<String, Long>()
        AnalyticsAggregator.recordDelta(buckets, 1000L, nowMillis = now)
        AnalyticsAggregator.recordDelta(buckets, 500L, nowMillis = now - 2L * 86_400_000L) // 2 days ago
        AnalyticsAggregator.recordDelta(buckets, 700L, nowMillis = now - 15L * 86_400_000L) // 15 days ago
        AnalyticsAggregator.recordDelta(buckets, 900L, nowMillis = now - 40L * 86_400_000L) // outside 30d

        val snap = AnalyticsAggregator.snapshot(
            dailyBuckets = buckets,
            wifiBytes = 1800L,
            mobileBytes = 400L,
            peakSpeedBps = 12_500_000.0,
            completedCount = 9,
            failedCount = 1,
            nowMillis = now,
        )
        assertEquals(1000L, snap.todayBytes)
        assertEquals(1500L, snap.weekBytes)
        assertEquals(2200L, snap.monthBytes)
        assertEquals(90, snap.successRatePercent)
        assertTrue(snap.wifiFraction > 0.8f)

        val tasks = listOf(
            Task(id = 1L, url = "https://a/1", name = "movie.mkv", state = State.COMPLETED, bytes = 500L, total = 500L),
            Task(id = 2L, url = "https://a/2", name = "Movie.mkv", state = State.COMPLETED, bytes = 500L, total = 500L),
            Task(id = 3L, url = "https://a/3", name = "big.iso", state = State.COMPLETED, bytes = 2000L, total = 2000L),
            Task(id = 4L, url = "https://a/4", name = "active.mp4", state = State.DOWNLOADING, bytes = 100L, total = 900L),
        )
        val insights = AnalyticsAggregator.analyzeStorage(tasks)
        assertEquals(3, insights.completedFileCount)
        assertEquals(3000L, insights.totalCompletedBytes)
        assertEquals("big.iso", insights.largestFiles.first().name)
        assertEquals(1, insights.duplicateGroups.size)
        assertEquals(500L, insights.duplicateGroups.first().wastedBytes)
    }
}
