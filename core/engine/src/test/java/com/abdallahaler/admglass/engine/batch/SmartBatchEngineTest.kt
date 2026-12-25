package com.abdallahaler.admglass.engine.batch

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/**
 * Comprehensive unit & acceptance suite for Smart Batch Import Engine (Section 15):
 * Covers 7 episodes across 2 seasons, 100 & 1000 TXT links, JSON/CSV/mixed imports,
 * Arabic/Chinese/English filenames, encoded query filenames, UUID/token handling,
 * repeated extensions (.mkv.mkv), non-episode number protection, smart deduplication,
 * gap detection, storage organization, and security masking/path-traversal blocking.
 */
class SmartBatchEngineTest {

    @Test
    fun parsesFogHillExampleAndGroups7EpisodesAcross2SeasonsNumerically() = runBlocking {
        val urls = listOf(
            "https://cdn1.example.invalid/dl/550e8400-e29b-41d4-a716-446655440002?token=secretAAA1234567890123456&filename=Fog.Hill.of.Five.Elements.S02E04.1080p.AV1.Arabic.AMS.mkv.mkv",
            "https://cdn1.example.invalid/dl/550e8400-e29b-41d4-a716-446655440001?token=secretBBB1234567890123456&filename=Fog.Hill.of.Five.Elements.S01E01.1080p.AV1.Arabic.AMS.mkv.mkv",
            "https://cdn2.example.invalid/dl/550e8400-e29b-41d4-a716-446655440003?token=secretCCC1234567890123456&filename=Fog.Hill.of.Five.Elements.S02E01.1080p.AV1.Arabic.AMS.mkv",
            "https://cdn2.example.invalid/dl/550e8400-e29b-41d4-a716-446655440004?token=secretDDD1234567890123456&filename=Fog.Hill.of.Five.Elements.S01E03.1080p.AV1.Arabic.AMS.mkv",
            "https://cdn2.example.invalid/dl/550e8400-e29b-41d4-a716-446655440005?token=secretEEE1234567890123456&filename=Fog.Hill.of.Five.Elements.S02E02.1080p.AV1.Arabic.AMS.mkv",
            "https://cdn2.example.invalid/dl/550e8400-e29b-41d4-a716-446655440006?token=secretFFF1234567890123456&filename=Fog.Hill.of.Five.Elements.S01E02.1080p.AV1.Arabic.AMS.mkv",
            "https://cdn2.example.invalid/dl/550e8400-e29b-41d4-a716-446655440007?token=secretGGG1234567890123456&filename=Fog.Hill.of.Five.Elements.S02E03.1080p.AV1.Arabic.AMS.mkv",
        ).joinToString("\n")

        val mgr = BatchImportManager()
        val (_, items) = mgr.parseBatch(urls)
        assertEquals(7, items.size)

        // Verify exact spec extraction on S01E01 `.mkv.mkv`
        val s1e1 = items.first { it.media.season == 1 && it.media.episode == 1 }
        assertEquals("Fog Hill of Five Elements", s1e1.media.title)
        assertEquals(1, s1e1.media.season)
        assertEquals(1, s1e1.media.episode)
        assertEquals("1080p", s1e1.media.resolution)
        assertEquals("AV1", s1e1.media.videoCodec)
        assertTrue("Arabic" in s1e1.media.languageLabels)
        assertEquals("AMS", s1e1.media.releaseTag)
        assertEquals("mkv", s1e1.media.container)
        assertEquals("Fog.Hill.of.Five.Elements.S01E01.1080p.AV1.Arabic.AMS.mkv.mkv", s1e1.resolvedFilename.originalFilename)
        assertTrue(s1e1.resolvedFilename.normalizedFilename.endsWith(".mkv"))
        assertFalse(s1e1.resolvedFilename.normalizedFilename.endsWith(".mkv.mkv"))
        // Raw URL token MUST remain completely untouched, while maskedUrl redacts it!
        assertTrue(s1e1.rawUrl.contains("token=secretBBB1234567890123456"))
        assertFalse(s1e1.maskedUrl.contains("secretBBB"))
        assertTrue(s1e1.maskedUrl.contains("token=***"))

        // Verify Series -> 2 Seasons -> Numerical episode ordering
        val grouped = SeriesGroupingEngine.group(items)
        assertEquals(1, grouped.seriesGroups.size)
        val series = grouped.seriesGroups.first()
        assertEquals("Fog Hill of Five Elements", series.title)
        assertEquals(MediaContentType.DONGHUA, series.contentType)
        assertEquals(2, series.seasons.size)
        assertEquals(listOf(1, 2, 3), series.seasons[0].episodes.map { it.media.episode })
        assertEquals(listOf(1, 2, 3, 4), series.seasons[1].episodes.map { it.media.episode })
        assertTrue(series.seasons[0].missingImportedEpisodes.isEmpty())
        assertTrue(series.seasons[1].missingImportedEpisodes.isEmpty())

        // Verify StorageOrganizer subfolder path
        val plan = StorageOrganizer.plan(s1e1, StorageOrganizationConfig(useOrganizedFilename = true, createSeriesFolder = true, createSeasonFolder = true))
        assertEquals("مكتبتي",StorageOrganizer.plan(s1e1,StorageOrganizationConfig(folder="مكتبتي")).relativeSubPath)
        assertNull(StorageOrganizer.plan(s1e1,StorageOrganizationConfig(createSeriesFolder=false,createSeasonFolder=false)).relativeSubPath)
        assertEquals("Fog Hill of Five Elements/Season 01", plan.relativeSubPath)
        assertEquals("Fog Hill of Five Elements - S01E01.mkv", plan.finalFilename)
    }

    @Test
    fun imports100And1000LinksFastAndSupportsJsonCsvAndUltraLongSignedUrls() = runBlocking {
        val mgr = BatchImportManager()
        val longSig = "A".repeat(420)
        val txt1000 = (1..1000).joinToString("\n") { i ->
            "https://cdn.example.invalid/files/Show.Name.S01E%03d.1080p.HEVC.mkv?sig=$longSig&idx=$i".format(i)
        }
        val t0 = System.currentTimeMillis()
        val (rep1000, items1000) = mgr.parseBatch(txt1000)
        val elapsedMs = System.currentTimeMillis() - t0
        assertEquals(1000, rep1000.entries.size)
        assertEquals(1000, items1000.size)
        assertTrue("Ultra-long signed URL must never be truncated", items1000.first().rawUrl.contains(longSig))
        assertTrue("1000-link parse took ${elapsedMs}ms (should be well under 5s)", elapsedMs < 5000L)

        // Numerical sort check: E002 comes before E010, E010 before E100!
        val grouped = SeriesGroupingEngine.group(items1000.take(100))
        val eps = grouped.seriesGroups.first().seasons.first().episodes.map { it.media.episode }
        assertEquals((1..100).toList(), eps)

        // JSON list import
        val json = """[
            {"url": "https://cdn.example.invalid/a1", "filename": "مسلسل عربي - الحلقة 01.mp4", "series": "مسلسل عربي", "season": 1, "episode": 1},
            {"url": "https://cdn.example.invalid/a2", "filename": "雾山五行.S01E02.1080p.mkv"}
        ]"""
        val jsonRep = LinkExtractor.extract(json, "json")
        assertEquals(ImportSourceFormat.JSON_LIST, jsonRep.format)
        assertEquals(2, jsonRep.entries.size)
        assertEquals("مسلسل عربي - الحلقة 01.mp4", jsonRep.entries[0].hintFilename)

        // CSV import
        val csv = """url,filename,season,episode
https://cdn.example.invalid/c1,"My Show - S01E01.mkv",1,1
https://cdn.example.invalid/c2,"My Show - S01E02.mkv",1,2"""
        val csvRep = LinkExtractor.extract(csv, "csv")
        assertEquals(ImportSourceFormat.CSV_TABLE, csvRep.format)
        assertEquals(2, csvRep.entries.size)
        assertEquals("My Show - S01E02.mkv", csvRep.entries[1].hintFilename)
    }

    @Test
    fun handlesArabicChineseEncodedFilenamesRejectsUuidsAndAvoidsFalseEpisodeNumbers() {
        // Encoded Arabic & Chinese filename in query param on UUID path
        val arUrl = "https://cdn.example.invalid/9c8b7a6d-1234-4321-abcd-0123456789ef?filename=%D9%85%D8%B3%D9%84%D8%B3%D9%84%20%D8%A7%D9%84%D8%AA%D8%A7%D8%B1%D9%8A%D8%AE%20%D8%A7%D9%84%D8%AD%D9%84%D9%82%D8%A9%2005.mp4.mp4"
        val resAr = FilenameResolver.resolve(arUrl)
        assertEquals(FilenameOrigin.URL_QUERY_PARAM, resAr.origin)
        assertEquals("مسلسل التاريخ الحلقة 05.mp4", resAr.normalizedFilename)
        val parsedAr = MediaNameParser.parse(resAr.normalizedFilename)
        assertEquals(5, parsedAr.episode)

        val zhRes = FilenameResolver.resolve(
            rawUrl = "https://cdn.example.invalid/download",
            contentDisposition = "attachment; filename*=UTF-8''%E9%9B%BE%E5%B1%B1%E4%BA%94%E8%A1%8C.S01E03.2160p.HEVC.HDR10%2B.mkv",
        )
        assertEquals(FilenameOrigin.CONTENT_DISPOSITION, zhRes.origin)
        assertTrue(zhRes.normalizedFilename.contains("雾山五行"))
        val parsedZh = MediaNameParser.parse(zhRes.normalizedFilename)
        assertEquals(1, parsedZh.season)
        assertEquals(3, parsedZh.episode)
        assertEquals("2160p", parsedZh.resolution)
        assertEquals("H.265/HEVC", parsedZh.videoCodec)
        assertEquals("HDR10+", parsedZh.hdrTag)

        // Pure UUID without hints MUST NOT become the filename
        val uuidOnly = FilenameResolver.resolve("https://cdn.example.invalid/550e8400-e29b-41d4-a716-446655440000", mimeType = "video/mp4")
        assertEquals(FilenameOrigin.FALLBACK_GENERATED, uuidOnly.origin)
        assertFalse(uuidOnly.normalizedFilename.contains("550e8400"))

        // Movie with year + resolution + codec + audio numbers MUST NOT be mistaken for an episode!
        val movie = MediaNameParser.parse("Blade.Runner.2049.2017.2160p.BluRay.x265.HDR.Atmos.5.1.mkv")
        assertEquals(MediaContentType.MOVIE, movie.contentType)
        assertNull(movie.episode)
        assertNull(movie.season)
        assertEquals("2160p", movie.resolution)
        assertEquals("H.265/HEVC", movie.videoCodec)
        assertEquals("BluRay", movie.sourceType)
        assertEquals("Atmos", movie.audioCodec)

        // Multi-episode & alternative formats
        val multi = MediaNameParser.parse("Arcane.S01E01E02.1080p.WEB-DL.mkv")
        assertEquals(1, multi.season)
        assertEquals(1, multi.episode)
        assertEquals(2, multi.episodeEnd)
        val xFmt = MediaNameParser.parse("Breaking.Bad.02x09.720p.H264.mp4")
        assertEquals(2, xFmt.season)
        assertEquals(9, xFmt.episode)
        val words = MediaNameParser.parse("Planet Earth Season 2 Episode 4 4K.mkv")
        assertEquals(2, words.season)
        assertEquals(4, words.episode)
    }

    @Test
    fun detectsCdnDuplicatesPreservesQualityVariantsDetectsGapsAndBlocksPathTraversal() = runBlocking {
        val mgr = BatchImportManager()
        val raw = listOf(
            // Ep 1 on CDN-A (1080p AV1)
            "https://cdn-a.example.invalid/get?token=aaa111111111111111111111&filename=MySeries.S01E01.1080p.AV1.mkv",
            // Ep 1 on CDN-B (SAME file, different CDN/token -> duplicate!)
            "https://cdn-b.example.invalid/get?token=bbb222222222222222222222&filename=MySeries.S01E01.1080p.AV1.mkv",
            // Ep 1 in 720p H.264 -> DIFFERENT QUALITY VARIANT (NOT flagged as duplicate!)
            "https://cdn-c.example.invalid/get?token=ccc333333333333333333333&filename=MySeries.S01E01.720p.x264.mkv",
            // Ep 3 (creates honest gap at Ep 2!)
            "https://cdn-a.example.invalid/get?token=ddd444444444444444444444&filename=MySeries.S01E03.1080p.AV1.mkv",
        ).joinToString("\n")

        val existing = listOf(
            ExistingQueueRecord(
                taskId = 42L,
                url = "https://old-expired.example.invalid/ep3?token=expired",
                name = "MySeries - S01E03.mkv",
                originalName = "MySeries.S01E03.1080p.AV1.mkv",
                groupKey = "myseries",
                season = 1,
                episode = 3,
                isPausedOrFailed = true,
            )
        )

        val (_, items) = mgr.parseBatch(raw, existingQueue = existing)
        assertEquals(DuplicateStatus.UNIQUE, items[0].duplicateStatus)
        assertEquals(DuplicateStatus.SAME_FILE_DIFFERENT_CDN, items[1].duplicateStatus)
        assertTrue(items[1].isTrueDuplicate)
        assertEquals(DuplicateStatus.DIFFERENT_QUALITY_VARIANT, items[2].duplicateStatus)
        assertFalse(items[2].isTrueDuplicate)
        assertEquals(DuplicateStatus.REFRESHES_EXPIRED_TASK, items[3].duplicateStatus)
        assertEquals(42L, items[3].matchedExistingTaskId)

        // Gap detection (imported E01 and E03 -> missing E02)
        val grouped = SeriesGroupingEngine.group(items, existingGroupKeys = setOf("myseries"), hideDuplicates = true)
        assertEquals(1, grouped.seriesGroups.size)
        assertTrue(grouped.seriesGroups.first().mergesIntoExistingGroup)
        assertEquals(listOf(2), grouped.seriesGroups.first().seasons.first().missingImportedEpisodes)

        // Path traversal strictly sanitized
        assertEquals("etc passwd", SecureLinkPolicy.sanitizeFolderSegment("../../etc/passwd"))
        assertEquals("Safe/Season 01", SecureLinkPolicy.sanitizeRelativeSubPath("../Safe/../Season 01"))
    }
}
