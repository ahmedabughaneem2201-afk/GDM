package com.abdallahaler.admglass.browser

import com.abdallahaler.admglass.engine.FilenameSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserMediaScanPolicyTest {

    private fun testCandidate(
        id: String,
        idx: Int,
        url: String,
        category: MediaCategory,
        title: String,
        filename: String,
        ext: String = filename.substringAfterLast('.', "mp4"),
        sizeBytes: Long? = null,
        sizeKind: SizeKind = if (sizeBytes != null && sizeBytes > 0L) SizeKind.EXACT else SizeKind.UNKNOWN,
    ) = MediaCandidate(
        id = id,
        discoveryIndex = idx,
        url = url,
        originalFilename = filename,
        displayTitle = title,
        rawTechnicalName = filename,
        titleSource = TitleSource.URL_FILENAME,
        isTitleEstimated = false,
        category = category,
        containerExt = ext,
        source = "TEST",
        sizeBytes = sizeBytes,
        sizeKind = sizeKind,
    )

    @Test
    fun homepagesAreNeverTreatedAsAnalyzableVideos() {
        assertFalse(MediaClassifier.isAnalyzableMediaPage("https://www.google.com/"))
        assertFalse(MediaClassifier.isAnalyzableMediaPage("https://www.youtube.com/"))
        assertFalse(MediaClassifier.isAnalyzableMediaPage("https://www.instagram.com/"))
        assertFalse(MediaClassifier.isAnalyzableMediaPage("https://students.up.edu.ps/"))
    }

    @Test
    fun actualMediaPagesAndDirectFilesAreAccepted() {
        assertTrue(MediaClassifier.isAnalyzableMediaPage("https://youtu.be/ucb6sTyd3pg"))
        assertTrue(MediaClassifier.isAnalyzableMediaPage("https://www.youtube.com/watch?v=ucb6sTyd3pg"))
        assertTrue(MediaClassifier.isAnalyzableMediaPage("https://www.youtube.com/shorts/abc12345678"))
        assertTrue(MediaClassifier.isAnalyzableMediaPage("https://www.youtube.com/playlist?list=PL12345"))
        assertTrue(MediaClassifier.isAnalyzableMediaPage("https://example.edu/lecture01.pdf"))
        assertTrue(MediaClassifier.isAnalyzableMediaPage("https://cdn.example.com/stream/master.m3u8"))
    }

    @Test
    fun strictHostMatchingRejectsSpoofedSubstrings() {
        assertTrue(MediaClassifier.hostMatches("youtube.com", "youtube.com"))
        assertTrue(MediaClassifier.hostMatches("m.youtube.com", "youtube.com"))
        assertTrue(MediaClassifier.hostMatches("www.students.up.edu.ps", "up.edu.ps"))
        // Must NEVER match substring spoofing!
        assertFalse(MediaClassifier.hostMatches("example-youtube.com", "youtube.com"))
        assertFalse(MediaClassifier.hostMatches("notyoutube.com", "youtube.com"))
        assertFalse(MediaClassifier.hostMatches("evil-up.edu.ps", "up.edu.ps"))
        assertFalse(MediaClassifier.isAnalyzableMediaPage("https://example-youtube.com/watch?v=123"))
    }

    @Test
    fun meta02_perTabRegistryRejectsStalePageGenerationCandidates() {
        val reg = PerTabMediaRegistry()
        val gen1 = reg.beginNavigation(1)
        val c1 = MediaClassifier.classify("https://example.edu/old.pdf", source = "DOM")!!
        reg.record(1, c1, expectedGeneration = gen1)
        assertEquals(1, reg.list(1).size)

        val gen2 = reg.beginNavigation(1)
        assertEquals(0, reg.list(1).size)
        // Late async callback from gen1 MUST be dropped
        reg.record(1, c1, expectedGeneration = gen1)
        assertEquals(0, reg.list(1).size)

        val c2 = MediaClassifier.classify("https://example.edu/new.mp4", source = "DOM")!!
        reg.record(1, c2, expectedGeneration = gen2)
        assertEquals(1, reg.list(1).size)
        assertEquals("new.mp4", reg.list(1).first().originalFilename)
    }

    @Test
    fun media01_largestFirstSortsExactDescendingAndKeepsUnknownStrictlyLast() {
        val items = listOf(
            testCandidate("u1", 1, "https://cdn.example/u1.mp4", MediaCategory.VIDEO, "Unknown A", "u1.mp4", sizeBytes = null),
            testCandidate("k328", 2, "https://cdn.example/328k.jpg", MediaCategory.IMAGE, "328 KB", "328k.jpg", ext = "jpg", sizeBytes = 328L * 1024L),
            testCandidate("m44", 3, "https://cdn.example/44m.mp4", MediaCategory.VIDEO, "44.6 MB", "44m.mp4", sizeBytes = 46_766_490L),
            testCandidate("m408", 4, "https://cdn.example/408m.mp4", MediaCategory.VIDEO, "408 MB", "408m.mp4", sizeBytes = 427_819_008L),
            testCandidate("m5", 5, "https://cdn.example/5m.mp3", MediaCategory.AUDIO, "5.5 MB", "5m.mp3", ext = "mp3", sizeBytes = 5_767_168L),
            testCandidate("m9", 6, "https://cdn.example/9m.pdf", MediaCategory.DOCUMENT, "9 MB", "9m.pdf", ext = "pdf", sizeBytes = 9_437_184L),
            testCandidate("u2", 7, "https://cdn.example/u2.m3u8", MediaCategory.STREAM, "Unknown B", "u2.m3u8", ext = "m3u8", sizeBytes = 0L),
        )

        val sorted = MediaExplorerSorter.sort(items, MediaSortOrder.LARGEST_FIRST)
        assertEquals(
            listOf("408 MB", "44.6 MB", "9 MB", "5.5 MB", "328 KB", "Unknown A", "Unknown B"),
            sorted.map { it.title },
        )

        // Smallest first MUST STILL keep unknown strictly last (never 0 bytes first!)
        val smallestFirst = MediaExplorerSorter.sort(items, MediaSortOrder.SMALLEST_FIRST)
        assertEquals("328 KB", smallestFirst.first().title)
        assertEquals("408 MB", smallestFirst[4].title)
        assertTrue(smallestFirst.takeLast(2).all { it.sizeBytes == null || it.sizeBytes == 0L })

        // Batch summary must count known bytes + unknown items accurately
        val summary = MediaExplorerSorter.summarizeSelection(items)
        assertEquals(7, summary.count)
        assertEquals(2, summary.unknownCount)
        assertEquals(427_819_008L + 46_766_490L + 9_437_184L + 5_767_168L + 328L * 1024L, summary.knownTotalBytes)
    }

    @Test
    fun media02_extensionlessUrlsClassifiedByMimeAndGifSeparatedFromStaticImages() {
        val png = MediaClassifier.classify(
            rawUrl = "https://cdn.example.com/asset?id=101",
            mimeType = "image/png",
            source = "NETWORK",
        )
        assertNotNull(png)
        assertEquals(MediaCategory.IMAGE, png!!.category)
        assertEquals("png", png.containerExt)

        val gif = MediaClassifier.classify(
            rawUrl = "https://cdn.example.com/asset?id=102",
            mimeType = "image/gif",
            source = "NETWORK",
        )
        assertNotNull(gif)
        assertEquals(MediaCategory.GIF_ANIMATED, gif!!.category)
        assertEquals("gif", gif.containerExt)

        val mp4 = MediaClassifier.classify(
            rawUrl = "https://cdn.example.com/asset?id=103",
            mimeType = "video/mp4",
            source = "NETWORK",
        )
        assertNotNull(mp4)
        assertEquals(MediaCategory.VIDEO, mp4!!.category)
        assertEquals("mp4", mp4.containerExt)

        val pdf = MediaClassifier.classify(
            rawUrl = "https://students.up.edu.ps/portal/download?fileId=998",
            mimeType = "application/pdf",
            contentDisposition = "attachment; filename*=UTF-8''%D9%85%D8%AD%D8%A7%D8%B6%D8%B1%D8%A9%201.pdf",
            source = "NETWORK",
        )
        assertNotNull(pdf)
        assertEquals(MediaCategory.DOCUMENT, pdf!!.category)
        assertEquals("pdf", pdf.containerExt)
        assertEquals("محاضرة 1.pdf", pdf.displayTitle)
        assertEquals(TitleSource.CONTENT_DISPOSITION, pdf.titleSource)

        // HTML responses must NEVER be classified as media
        val html = MediaClassifier.classify(
            rawUrl = "https://cdn.example.com/asset?id=404",
            mimeType = "text/html; charset=utf-8",
            source = "NETWORK",
        )
        assertNull(html)
    }

    @Test
    fun media03_hlsMasterVariantsGroupedAndSegmentsSuppressed() {
        // Standalone .ts / .m4s segments MUST be suppressed from polluting explorer
        assertTrue(StreamManifestParser.isStreamSegmentUrl("https://cdn.example.com/live/seg-00014.ts"))
        assertTrue(StreamManifestParser.isStreamSegmentUrl("https://cdn.example.com/dash/chunk-stream0-00003.m4s"))
        assertNull(MediaClassifier.classify("https://cdn.example.com/live/seg-00014.ts", source = "NETWORK"))

        val masterM3u8 = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,CODECS="avc1.4d401f,mp4a.40.2"
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1280x720,CODECS="avc1.64001f,mp4a.40.2"
            hd/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5500000,RESOLUTION=1920x1080,FRAME-RATE=60.000,CODECS="avc1.64002a,mp4a.40.2"
            fhd/index.m3u8
        """.trimIndent()

        val variants = StreamManifestParser.parseHlsMaster(
            manifestUrl = "https://cdn.example.com/video/master.m3u8",
            body = masterM3u8,
        )
        assertEquals(3, variants.size)
        // Highest resolution first!
        assertEquals(1080, variants[0].heightPx)
        assertEquals("https://cdn.example.com/video/fhd/index.m3u8", variants[0].url)
        assertEquals(720, variants[1].heightPx)
        assertEquals(360, variants[2].heightPx)

        // Media playlist VOD duration + estimated size
        val mediaM3u8 = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.0,
            seg1.ts
            #EXTINF:10.0,
            seg2.ts
            #EXTINF:10.0,
            seg3.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val durationSec = StreamManifestParser.parseHlsDurationSeconds(mediaM3u8)
        assertEquals(30L, durationSec)
        val est = StreamManifestParser.estimateVodSizeBytes(4_000_000L, durationSec)
        assertEquals(15_000_000L, est)
    }

    @Test
    fun media04_titleResolverRejectsGenericManifestNamesAndNeverStampsPageTitleOnImages() {
        assertTrue(TitleResolver.isGenericTechnicalName("index-v1-a1"))
        assertTrue(TitleResolver.isGenericTechnicalName("master.m3u8"))
        assertTrue(TitleResolver.isGenericTechnicalName("video_with_sound"))
        assertTrue(TitleResolver.isGenericTechnicalName("chunklist"))

        val videoTitle = TitleResolver.resolve(
            url = "https://cdn.example.com/hls/index-v1-a1.m3u8",
            category = MediaCategory.STREAM,
            contentDisposition = null,
            domHint = DomMediaHint(
                url = "https://cdn.example.com/hls/index-v1-a1.m3u8",
                elementKind = "video",
                pageTitle = "شرح مادة هياكل البيانات — المحاضرة الثالثة",
                ogTitle = "شرح مادة هياكل البيانات — المحاضرة الثالثة",
                isPrimaryMedia = true,
            ),
        )
        assertEquals("شرح مادة هياكل البيانات — المحاضرة الثالثة", videoTitle.displayTitle)
        assertEquals(TitleSource.ELEMENT_METADATA, videoTitle.source)

        // Images MUST NOT receive document.title blindly; distinct alt/filename must remain distinct!
        val img1 = TitleResolver.resolve(
            url = "https://site.example/photos/campus-north.jpg",
            category = MediaCategory.IMAGE,
            contentDisposition = null,
            domHint = DomMediaHint(
                url = "https://site.example/photos/campus-north.jpg",
                elementKind = "img",
                alt = "المبنى الشمالي",
                pageTitle = "بوابة الأخبار",
            ),
        )
        val img2 = TitleResolver.resolve(
            url = "https://site.example/photos/library-hall.jpg",
            category = MediaCategory.IMAGE,
            contentDisposition = null,
            domHint = DomMediaHint(
                url = "https://site.example/photos/library-hall.jpg",
                elementKind = "img",
                alt = "",
                pageTitle = "بوابة الأخبار",
            ),
        )
        assertEquals("المبنى الشمالي", img1.displayTitle)
        assertEquals("library-hall.jpg", img2.displayTitle)
        assertNotEquals(img1.displayTitle, img2.displayTitle)
        assertNotEquals("بوابة الأخبار", img2.displayTitle)
    }

    @Test
    fun name01_filenameSanitizerFixesBrokenExtensionsAndPreservesArabic() {
        assertEquals("master.mp4", FilenameSanitizer.sanitize("master.m3u8.mp4"))
        assertEquals("master.mp4", FilenameSanitizer.sanitize("master.m3u8", "mp4"))
        assertEquals("stream.mp4", FilenameSanitizer.sanitize("stream.mpd.mp4"))
        assertEquals("clip.mp4", FilenameSanitizer.sanitize("clip.mp4_1210416"))
        assertEquals("محاضرة 1.pdf", FilenameSanitizer.sanitize("محاضرة 1.pdf"))
        assertEquals("محاضرة_1 (2).pdf", FilenameSanitizer.nextAvailableName("محاضرة_1.pdf", setOf("محاضرة_1.pdf")))
        // BrowserDownloadRequest preserves exact container extension for non-videos
        val imgCand = MediaClassifier.classify(
            rawUrl = "https://site.example/banner.png",
            mimeType = "image/png",
            source = "DOM",
        )!!
        val req = imgCand.toDownloadRequest()
        assertTrue(req.suggestedFilename.endsWith(".png"))
        assertFalse(req.suggestedFilename.endsWith(".mp4"))
    }
}
