package com.abdallahaler.admglass.browser

import com.abdallahaler.admglass.downloads.RemuxCompatibility
import org.junit.Assert.*
import org.junit.Test

/**
 * Phase E verification tests for ADM-027-C28 Upgrade Pack:
 * - MEDIA-01: Poster-only pages never produce video candidates.
 * - MEDIA-02: 3-variant HLS master with AVERAGE-BANDWIDTH, .ts segment suppression, and honest W×H labels.
 * - MEDIA-03: SizeEstimateBasis & unknown size semantics.
 * - MEDIA-05: Per-tab isolation & clear(tabId).
 * - MEDIA-06: DRM & blob: access safety.
 * - EXPORT-01: RemuxCompatibility lossless MP4 eligibility policy.
 * - BROWSER-01 / SEC-01: Normal-tab URL export excludes private tabs and redacts tokens.
 */
class UpgradePackMediaTest {

    @Test
    fun media01_posterOnlyProducesNoVideo() {
        val poster = MediaClassifier.classify(
            rawUrl = "https://cdn.example.com/posters/movie_1080p.jpg",
            source = "DOM-Image",
            sourcePage = "https://example.com/watch/1",
            mimeType = "image/jpeg",
        )
        val thumb = MediaClassifier.classify(
            rawUrl = "https://cdn.example.com/thumbs/preview.webp",
            source = "DOM-Image",
            sourcePage = "https://example.com/watch/1",
            mimeType = "image/webp",
        )
        val candidates = listOfNotNull(poster, thumb)
        assertEquals(0, candidates.count { it.isVideoLike })
    }

    @Test
    fun media02_hlsThreeVariantsAverageBandwidthAndHonestResolution() {
        assertEquals("720p (1280×720)", StreamManifestParser.honestResolutionLabel(1280, 720))
        assertEquals("1080p (1920×1080)", StreamManifestParser.honestResolutionLabel(1920, 1080))
        // Cinemascope 2.39:1 must NEVER be falsely labeled as "720p"
        val wide = StreamManifestParser.honestResolutionLabel(1280, 536)
        assertEquals("1280×536", wide)
        assertFalse(wide!!.contains("720p"))

        val master = """
            #EXTM3U
            #EXT-X-VERSION:4
            #EXT-X-STREAM-INF:BANDWIDTH=800000,AVERAGE-BANDWIDTH=600000,RESOLUTION=640x360,CODECS="avc1.4d401e,mp4a.40.2"
            v360/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,AVERAGE-BANDWIDTH=1800000,RESOLUTION=1280x536,CODECS="avc1.4d401f,mp4a.40.2"
            v536/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5500000,AVERAGE-BANDWIDTH=4200000,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2"
            v1080/index.m3u8
        """.trimIndent()
        val parsed = StreamManifestParser.parseHlsFull("https://media.example.com/hls/master.m3u8", master)
        assertEquals(3, parsed.variants.size)
        assertEquals(4_200_000L, parsed.variants[0].averageBandwidthBps)
        assertTrue(parsed.variants[0].label.startsWith("1080p (1920×1080)"))
        assertTrue(parsed.variants[1].label.startsWith("1280×536"))
        assertFalse(parsed.variants[1].label.contains("720p"))
        assertEquals(600_000L, parsed.variants[2].averageBandwidthBps)

        // Duplicate .ts segments must never be listed as standalone videos once a stream exists
        val reg = PerTabMediaRegistry()
        val gen = reg.beginNavigation(1)
        val m3u8 = MediaClassifier.classify("https://media.example.com/hls/master.m3u8", "Network", "https://media.example.com/watch", "application/vnd.apple.mpegurl")!!
        val ts = MediaClassifier.classify("https://media.example.com/hls/seg_0001.ts", "Network", "https://media.example.com/watch", "video/mp2t")
        reg.record(1, m3u8, gen)
        if (ts != null) reg.record(1, ts, gen)
        val listed = reg.list(1)
        assertEquals(1, listed.count { it.isVideoLike })
    }

    @Test
    fun media03_unknownSizeAndEstimateBasis() {
        val c = MediaClassifier.classify(
            rawUrl = "https://cdn.example.com/video/clip.mp4",
            source = "Network",
            sourcePage = "https://example.com/v",
            mimeType = "video/mp4",
        )!!
        assertEquals(SizeKind.UNKNOWN, c.sizeKind)
        assertEquals(SizeEstimateBasis.UNKNOWN, c.estimateBasis)
        assertEquals(ResumeStatus.UNKNOWN, c.resumeStatus)
        assertNull(c.sizeBytes)

        val vod = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXTINF:6.0,
            seg0.ts
            #EXTINF:6.0,
            seg1.ts
            #EXTINF:6.0,
            seg2.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val parsedVod = StreamManifestParser.parseHlsFull("https://cdn.example.com/v/prog.m3u8", vod)
        assertEquals(3, parsedVod.segmentCount)
        assertEquals(18L, parsedVod.durationSec)
    }

    @Test
    fun media05_tabIsolationAndClear() {
        val reg = PerTabMediaRegistry()
        val g1 = reg.beginNavigation(10)
        val g2 = reg.beginNavigation(20)
        reg.record(10, MediaClassifier.classify("https://cdn.example.com/a.mp4", "Network", "https://a.example.com", "video/mp4")!!, g1)
        reg.record(20, MediaClassifier.classify("https://cdn.example.com/b.mp4", "Network", "https://b.example.com", "video/mp4")!!, g2)
        assertEquals(1, reg.list(10).size)
        assertEquals(1, reg.list(20).size)
        reg.clear(10)
        assertEquals(0, reg.list(10).size)
        assertEquals(1, reg.list(20).size)
    }

    @Test
    fun media06_drmAndBlobBlocked() {
        val drmManifest = """
            #EXTM3U
            #EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://license"
            #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720
            enc.m3u8
        """.trimIndent()
        val parsed = StreamManifestParser.parseHlsFull("https://drm.example.com/master.m3u8", drmManifest)
        assertTrue(parsed.isDrmProtected)

        val blob = MediaClassifier.classify("blob:https://example.com/550e8400-e29b-41d4-a716-446655440000", "DOM-Video", "https://example.com/watch", "video/mp4")
        if (blob != null) {
            assertNotEquals(DownloadEligibility.READY, blob.eligibility)
        }
    }

    @Test
    fun export01_remuxCompatibilityPolicy() {
        assertTrue(RemuxCompatibility.isMp4StreamCopyEligible(listOf("video/avc", "audio/mp4a-latm")))
        assertTrue(RemuxCompatibility.isMp4StreamCopyEligible(listOf("video/hevc", "audio/ac3")))
        assertFalse(RemuxCompatibility.isMp4StreamCopyEligible(listOf("video/x-vnd.on2.vp9", "audio/opus")))
        assertFalse(RemuxCompatibility.isMp4StreamCopyEligible(listOf("video/avc", "audio/opus")))
        assertFalse(RemuxCompatibility.isMp4StreamCopyEligible(listOf("audio/mp4a-latm")))
        assertTrue(RemuxCompatibility.isDurationConsistent(120_000_000L, 121_500_000L))
        assertFalse(RemuxCompatibility.isDurationConsistent(120_000_000L, 100_000_000L))
    }

    @Test
    fun browser01_sec01_normalRedactedUrlsExcludesPrivateAndTokens() {
        val tabs = listOf(
            BrowserTabState(id = 1, committedUrl = "https://example.com/watch?id=7&token=SECRET123&sig=DEAD", isStartPage = false, isPrivate = false),
            BrowserTabState(id = 2, committedUrl = "https://private.example.com/secret?token=NOPE", isStartPage = false, isPrivate = true),
            BrowserTabState(id = 3, committedUrl = "", isStartPage = true, isPrivate = false),
        )
        val exported = BrowserTabExportHelper.normalRedactedUrls(tabs)
        assertEquals(1, exported.size)
        assertFalse(exported[0].contains("SECRET123"))
        assertFalse(exported[0].contains("DEAD"))
        assertFalse(exported[0].contains("private.example.com"))
    }
}
