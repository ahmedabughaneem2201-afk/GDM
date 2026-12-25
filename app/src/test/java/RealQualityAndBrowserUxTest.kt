package com.abdallahaler.admglass

import com.abdallahaler.admglass.browser.BrowserTabState
import com.abdallahaler.admglass.browser.adjacentTabId
import com.abdallahaler.admglass.downloads.MediaFormatOption
import com.abdallahaler.admglass.downloads.MediaInfo
import com.abdallahaler.admglass.downloads.MediaMode
import com.abdallahaler.admglass.downloads.MediaSizeResolver
import com.abdallahaler.admglass.downloads.NotificationFormatter
import com.abdallahaler.admglass.downloads.PLAYLIST_HONEST_PRESETS
import com.abdallahaler.admglass.downloads.RawStreamFormat
import com.abdallahaler.admglass.downloads.ResolvedMediaSize
import com.abdallahaler.admglass.downloads.UrlAnalysis
import com.abdallahaler.admglass.downloads.UrlAnalysisCache
import com.abdallahaler.admglass.downloads.YtDlpFormatBuilder
import com.abdallahaler.admglass.downloads.formatOptionTitle
import com.abdallahaler.admglass.engine.EngineId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RealQualityAndBrowserUxTest {

    @Test
    fun mediaSizeResolver_extractsClenFromSignedUrl() {
        val url = "https://rr1---sn.googlevideo.com/videoplayback?expire=1700000&clen=412345678&itag=137"
        assertEquals(412345678L, MediaSizeResolver.extractClenFromUrl(url))
        assertNull(MediaSizeResolver.extractClenFromUrl("https://example.com/video.mp4"))
        assertNull(MediaSizeResolver.extractClenFromUrl("https://example.com/video.mp4?clen=0"))
    }

    @Test
    fun mediaSizeResolver_priorityOrderAndApproximation() {
        // 1. Exact bytes wins over clen & approx & bitrate
        val exact = MediaSizeResolver.resolveStreamSize(
            exactBytes = 1000L,
            streamUrl = "https://x?clen=2000",
            approxBytes = 3000L,
            bitrateBps = 8000L,
            durationSec = 10L,
        )
        assertEquals(ResolvedMediaSize(1000L, isApproximate = false), exact)

        // 2. clen= wins when exactBytes missing or -1 (ItagItem.CONTENT_LENGTH_UNKNOWN)
        val fromClen = MediaSizeResolver.resolveStreamSize(
            exactBytes = -1L,
            streamUrl = "https://x?clen=2000",
            approxBytes = 3000L,
        )
        assertEquals(ResolvedMediaSize(2000L, isApproximate = false), fromClen)

        // 3. approxBytes is marked approximate
        val fromApprox = MediaSizeResolver.resolveStreamSize(approxBytes = 3000L, bitrateBps = 8000L, durationSec = 10L)
        assertEquals(ResolvedMediaSize(3000L, isApproximate = true), fromApprox)

        // 4. bitrateBps * durationSec / 8 fallback
        val fromBitrate = MediaSizeResolver.resolveStreamSize(bitrateBps = 800_000L, durationSec = 100L)
        assertEquals(ResolvedMediaSize(10_000_000L, isApproximate = true), fromBitrate)
    }

    @Test
    fun mediaSizeResolver_combineMergedAndFormatting() {
        val exactExact = MediaSizeResolver.combineMerged(
            ResolvedMediaSize(100L, false),
            ResolvedMediaSize(20L, false),
        )
        assertEquals(ResolvedMediaSize(120L, false), exactExact)

        val exactApprox = MediaSizeResolver.combineMerged(
            ResolvedMediaSize(100L, false),
            ResolvedMediaSize(20L, true),
        )
        assertEquals(ResolvedMediaSize(120L, true), exactApprox)

        val missingAudio = MediaSizeResolver.combineMerged(ResolvedMediaSize(100L, false), null)
        assertEquals(ResolvedMediaSize(100L, true), missingAudio)

        val exactFmt = MediaSizeResolver.formatSize(1048576L, isApproximate = false, ar = true)
        assertFalse(exactFmt.startsWith("~"))
        val approxFmt = MediaSizeResolver.formatSize(1048576L, isApproximate = true, ar = true)
        assertTrue(approxFmt.startsWith("~"))
        assertEquals("حجم غير محدد", MediaSizeResolver.formatSize(null, isApproximate = false, ar = true))
        assertEquals("Size unknown", MediaSizeResolver.formatSize(0L, isApproximate = false, ar = false))
    }

    @Test
    fun urlAnalysisCache_respectsTtlEvictionAndSkipsErrors() {
        var now = 1_000L
        val cache = UrlAnalysisCache(ttlMs = 5_000L, maxEntries = 2, clock = { now })
        val info = MediaInfo(
            url = "https://youtu.be/abc",
            title = "Sample",
            thumbnail = null,
            durationSec = 60L,
            uploader = null,
            platform = "YouTube",
            formats = listOf(
                MediaFormatOption("f1", "720p", "mp4", 720, 30, "H.264", "AAC", 1234L, MediaMode.VIDEO_AUDIO, "best"),
            ),
        )
        val ok = UrlAnalysis.Media(info, EngineId.NEWPIPE)

        cache.put("u1", ok)
        assertNotNull(cache.get("u1"))

        // Errors are never cached
        cache.put("err", UrlAnalysis.Error("boom"))
        assertNull(cache.get("err"))

        // LRU eviction when exceeding maxEntries=2
        cache.put("u2", ok)
        cache.put("u3", ok)
        assertNull(cache.get("u1"))
        assertNotNull(cache.get("u2"))
        assertNotNull(cache.get("u3"))

        // TTL expiration
        now += 6_000L
        assertNull(cache.get("u2"))
        assertNull(cache.get("u3"))
    }

    @Test
    fun ytDlpFormatBuilder_realOnlyNoFabricatedAudioAndHonestMergeSizes() {
        val raw = listOf(
            RawStreamFormat("137", "mp4", 1920, 1080, 30, "avc1.640028", "none", 100_000_000L, 0L, tbrKbps = 4000),
            RawStreamFormat("136", "mp4", 1280, 536, 24, "avc1.4d401f", "none", 0L, 0L, tbrKbps = 1600),
            RawStreamFormat("140", "m4a", 0, 0, 0, "none", "mp4a.40.2", 10_000_000L, 0L, abrKbps = 128),
        )
        val out = YtDlpFormatBuilder.buildRealFormats(raw, fallbackExt = "mp4", fallbackSize = null, durationSec = 100L)

        // Merged 1080p uses exact sum 100MB + 10MB = 110MB
        val va1080 = out.firstOrNull { it.mode == MediaMode.VIDEO_AUDIO && it.height == 1080 }
        assertNotNull(va1080)
        assertEquals(110_000_000L, va1080!!.sizeBytes)
        assertFalse(va1080.sizeIsApproximate)
        assertTrue(va1080.requiresMerge)
        assertEquals("137+140/bestvideo[height<=1080]+bestaudio/best[height<=1080]/best", va1080.selector)

        // Non-standard 1280x536 labeled honestly (not falsely "536p")
        val va536 = out.firstOrNull { it.mode == MediaMode.VIDEO_AUDIO && it.height == 536 }
        assertNotNull(va536)
        assertTrue(va536!!.label.contains("1280×536"))
        assertTrue(va536.sizeIsApproximate) // estimated from tbrKbps * durationSec / 8

        // ONLY real audio stream emitted (no fabricated FLAC/MP3/OPUS!)
        val audios = out.filter { it.mode == MediaMode.AUDIO_ONLY }
        assertEquals(1, audios.size)
        assertEquals("m4a", audios.first().ext)
        assertEquals(10_000_000L, audios.first().sizeBytes)

        // No duplicate MP4 in formatted title
        val title = formatOptionTitle(
            MediaFormatOption("np_merge_1080", "1080p • FFmpeg Merge", "mp4", 1080, 30, "avc1", "aac", 50L, MediaMode.VIDEO_AUDIO, "sel"),
        )
        assertEquals("1080p • FFmpeg Merge • MP4", title)
        val noDupe = formatOptionTitle(
            MediaFormatOption("va", "1080p • MP4 • H.264", "mp4", 1080, 60, "H.264", "AAC", 50L, MediaMode.VIDEO_AUDIO, "sel"),
        )
        assertEquals(1, Regex("MP4").findAll(noDupe).count())
    }

    @Test
    fun playlistPresetsAreHonestAndSeriesGroupingDefaultsOff() {
        assertEquals(listOf("best", "audio"), PLAYLIST_HONEST_PRESETS.map { it.id })
        assertFalse(DEFAULT_SERIES_GROUPING)
    }

    @Test
    fun adjacentTabId_handlesNavigationAndBoundaries() {
        val single = listOf(BrowserTabState(id = 1))
        assertNull(adjacentTabId(single, 1, 1))
        assertNull(adjacentTabId(single, 1, -1))

        val tabs = listOf(BrowserTabState(id = 10), BrowserTabState(id = 20), BrowserTabState(id = 30))
        assertNull(adjacentTabId(tabs, 10, -1))
        assertEquals(20, adjacentTabId(tabs, 10, 1))
        assertEquals(10, adjacentTabId(tabs, 20, -1))
        assertEquals(30, adjacentTabId(tabs, 20, 1))
        assertNull(adjacentTabId(tabs, 30, 1))
        assertNull(adjacentTabId(tabs, 99, 1))
    }

    @Test
    fun notificationFormatter_isolatesByteRatioWithLriPdiForRtl() {
        val line = NotificationFormatter.formatSingleContentLine(
            done = 66_800_000L,
            total = 840_000_000L,
            speedBps = 536_000.0,
            etaSec = 1440L,
            ar = true,
        )
        // Must wrap ratio, speed, and ETA in LRI (\u2066) ... PDI (\u2069) with zero nested isolates
        val doneRaw = com.abdallahaler.admglass.downloads.Formatters.bytesRaw(66_800_000L)
        val totalRaw = com.abdallahaler.admglass.downloads.Formatters.bytesRaw(840_000_000L)
        assertTrue(line.contains("\u2066$doneRaw / $totalRaw\u2069"))
        assertFalse(line.contains("\u2066\u2066"))

        val sub = NotificationFormatter.formatSingleSubText(percent = 8, speedBps = 536_000.0, ar = true)
        assertTrue(sub.contains("\u20668%\u2069"))
        assertTrue(sub.contains("KB/s") || sub.contains("KiB/s"))

        val expanded = NotificationFormatter.formatSingleExpandedText(
            taskName = "episode.mp4",
            done = 66_800_000L,
            total = 840_000_000L,
            percent = 8,
            speedBps = 536_000.0,
            etaSec = 1440L,
            formatLabel = "1080p • FFmpeg Merge",
            platform = "YouTube",
            ar = true,
        )
        assertTrue(expanded.contains("\n"))
        assertTrue(expanded.contains("YouTube"))
        assertTrue(expanded.contains("1080p"))
    }
}
