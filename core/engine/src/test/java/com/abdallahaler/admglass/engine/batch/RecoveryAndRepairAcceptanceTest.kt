package com.abdallahaler.admglass.engine.batch

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Acceptance tests for C16 Recovery & Continuation (Request #1 §§2, 3, 4, 10):
 * - 6-tier Filename Resolution Pipeline (User Manual -> URL filename param -> Content-Disposition ->
 *   Final URL path -> Content-Type ext -> Fallback), offline / Skip Server Check.
 * - Duplicate extension collapse (.mkv.mkv, .mkv.bin -> .mkv), Arabic/Chinese Unicode, spaces/brackets,
 *   signed CDN tokens intact, path traversal defense.
 * - Safe repair of previously imported broken `Download 01.bin` tasks + partial file rename without data loss.
 * - QueueSeriesGrouper unique episode deduplication across 2 seasons (7 episodes) & honest progress near 0%.
 */
class RecoveryAndRepairAcceptanceTest {

    private val sevenEpisodeSignedBatch = listOf(
        "https://cdn.example.com/dld/u1?token=SIG_A1&filename=Fog.Hill.of.Five.Elements.S01E01.1080p.AV1.Arabic.AMS.mkv.mkv",
        "https://cdn.example.com/dld/u2?token=SIG_A2&filename=Fog.Hill.of.Five.Elements.S01E02.1080p.AV1.Arabic.AMS.mkv.mkv",
        "https://cdn.example.com/dld/u3?token=SIG_A3&filename=Fog.Hill.of.Five.Elements.S01E03.1080p.AV1.Arabic.AMS.mkv.mkv",
        "https://cdn.example.com/dld/u4?token=SIG_B1&filename=Fog.Hill.of.Five.Elements.S02E01.1080p.AV1.Arabic.AMS.mkv.mkv",
        "https://cdn.example.com/dld/u5?token=SIG_B2&filename=Fog.Hill.of.Five.Elements.S02E02.1080p.AV1.Arabic.AMS.mkv.mkv",
        "https://cdn.example.com/dld/u6?token=SIG_B3&filename=Fog.Hill.of.Five.Elements.S02E03.1080p.AV1.Arabic.AMS.mkv.mkv",
        "https://cdn.example.com/dld/u7?token=SIG_B4&filename=Fog.Hill.of.Five.Elements.S02E04.1080p.AV1.Arabic.AMS.mkv.mkv",
    )

    @Test
    fun offlineBatchImport_7EpisodesAcross2Seasons_extractsRealFilenamesAndPreservesTokens() = runBlocking {
        val manager = BatchImportManager()
        val (report, items) = manager.parseBatch(
            rawInput = sevenEpisodeSignedBatch.joinToString("\n"),
            skipServerCheck = true,
        )

        assertEquals(7, report.entries.size)
        assertEquals(7, items.size)

        val expectedNames = listOf(
            "Fog.Hill.of.Five.Elements.S01E01.1080p.AV1.Arabic.AMS.mkv",
            "Fog.Hill.of.Five.Elements.S01E02.1080p.AV1.Arabic.AMS.mkv",
            "Fog.Hill.of.Five.Elements.S01E03.1080p.AV1.Arabic.AMS.mkv",
            "Fog.Hill.of.Five.Elements.S02E01.1080p.AV1.Arabic.AMS.mkv",
            "Fog.Hill.of.Five.Elements.S02E02.1080p.AV1.Arabic.AMS.mkv",
            "Fog.Hill.of.Five.Elements.S02E03.1080p.AV1.Arabic.AMS.mkv",
            "Fog.Hill.of.Five.Elements.S02E04.1080p.AV1.Arabic.AMS.mkv",
        )

        val defaultConfig = StorageOrganizationConfig() // real filename preserved by default!
        items.forEachIndexed { idx, item ->
            assertEquals(expectedNames[idx], item.resolvedFilename.normalizedFilename)
            assertEquals(expectedNames[idx], item.displayFilename(defaultConfig))
            assertEquals(FilenameOrigin.URL_QUERY_PARAM, item.resolvedFilename.origin)
            assertEquals(sevenEpisodeSignedBatch[idx], item.rawUrl) // token & query untouched!
            assertEquals(PreflightStatus.SKIPPED, item.preflightStatus)
            assertFalse("Must never produce Download 01.bin", item.displayFilename(defaultConfig).contains("Download", ignoreCase = true))
            assertFalse("Must collapse .mkv.mkv", item.resolvedFilename.normalizedFilename.endsWith(".mkv.mkv"))
        }

        val grouped = SeriesGroupingEngine.group(items)
        assertEquals(1, grouped.seriesGroups.size)
        val show = grouped.seriesGroups.first()
        assertEquals("Fog Hill of Five Elements", show.title)
        assertEquals(2, show.seasons.size)
        assertEquals(1, show.seasons[0].seasonNumber)
        assertEquals(3, show.seasons[0].episodes.size)
        assertEquals(2, show.seasons[1].seasonNumber)
        assertEquals(4, show.seasons[1].episodes.size)
        assertEquals(7, show.totalEpisodes)
    }

    @Test
    fun filenameResolutionPipeline_handlesEncodingUnicodeSpacesBracketsDoubleExtAndSecurity() {
        // 1. Unencoded spaces & brackets inside ?filename= (previously threw URISyntaxException!)
        val unencodedUrl = "https://cdn.example.com/dld/99?token=abc&filename=[AMS] Fog Hill S01E01 (1080p AV1).mkv.bin"
        val r1 = FilenameResolver.resolve(unencodedUrl, mimeType = "application/octet-stream")
        assertEquals("[AMS] Fog Hill S01E01 (1080p AV1).mkv", r1.normalizedFilename)
        assertEquals(FilenameOrigin.URL_QUERY_PARAM, r1.origin)

        // 2. Arabic + Chinese URL-encoded filename
        val encodedArabicChinese = "https://cdn.example.com/dl/x?token=t1&filename=%D8%AD%D9%84%D9%82%D8%A9_%E9%9B%BE%E5%B1%B1%E4%BA%94%E8%A1%8C_S01E01.mkv"
        val r2 = FilenameResolver.resolve(encodedArabicChinese)
        assertEquals("حلقة_雾山五行_S01E01.mkv", r2.normalizedFilename)
        assertEquals(FilenameOrigin.URL_QUERY_PARAM, r2.origin)

        // 3. Priority: User Manual > URL query param > Content-Disposition > Final URL path
        val r3 = FilenameResolver.resolve(
            rawUrl = "https://cdn.example.com/dld/1?filename=FromQuery.mkv",
            userManualName = "My Custom Episode.mkv",
            contentDisposition = "attachment; filename=\"FromCD.mkv\"",
        )
        assertEquals("My Custom Episode.mkv", r3.normalizedFilename)
        assertEquals(FilenameOrigin.USER_MANUAL, r3.origin)

        // 4. Content-Disposition filename* UTF-8 when URL has no filename param
        val r4 = FilenameResolver.resolve(
            rawUrl = "https://cdn.example.com/dld/8f42a9bc?token=xyz",
            contentDisposition = "attachment; filename*=UTF-8''Fog%20Hill%20S01E01.mkv",
        )
        assertEquals("Fog Hill S01E01.mkv", r4.normalizedFilename)
        assertEquals(FilenameOrigin.CONTENT_DISPOSITION, r4.origin)

        // 5. Never replace known extension with .bin even when Content-Type is octet-stream
        val r5 = FilenameResolver.resolve(
            rawUrl = "https://cdn.example.com/files/Movie.2026.1080p.mkv",
            mimeType = "application/octet-stream",
        )
        assertEquals("Movie.2026.1080p.mkv", r5.normalizedFilename)

        // 6. Path traversal sanitization
        val r6 = FilenameResolver.resolve(
            rawUrl = "https://cdn.example.com/dld/1?filename=../../etc/passwd.mkv",
        )
        assertFalse(r6.normalizedFilename.contains(".."))
        assertFalse(r6.normalizedFilename.contains("/"))
    }

    @Test
    fun taskMetadataRepairer_repairsBrokenDownload01BinAndPreservesPartialProgressAndSeries() {
        val broken1 = RepairableTaskInput(
            taskId = 101L,
            url = sevenEpisodeSignedBatch[0],
            currentName = "Download 01.bin",
            currentOriginalName = "Download_01.bin",
            currentDisplayName = "Download 01.bin",
            currentGroupKey = null,
            currentGroupTitle = null,
            currentSeason = null,
            currentEpisode = null,
            currentRelativeSubPath = null,
            currentMimeType = "application/octet-stream",
            currentFilenameOrigin = null,
        )
        val broken2 = broken1.copy(
            taskId = 102L,
            url = sevenEpisodeSignedBatch[3],
            currentName = "Download 04.bin",
            currentDisplayName = "Download 04.bin",
        )

        assertTrue(TaskMetadataRepairer.needsRepair(broken1))
        val plan1 = TaskMetadataRepairer.computeRepair(broken1)
        assertTrue(plan1.changed)
        assertEquals(101L, plan1.taskId)
        assertEquals("Fog.Hill.of.Five.Elements.S01E01.1080p.AV1.Arabic.AMS.mkv", plan1.name)
        assertEquals(FilenameOrigin.URL_QUERY_PARAM, plan1.filenameOrigin)
        assertEquals("Fog Hill of Five Elements", plan1.groupTitle)
        assertEquals(1, plan1.seasonNumber)
        assertEquals(1, plan1.episodeNumber)

        val plan2 = TaskMetadataRepairer.computeRepair(broken2)
        assertTrue(plan2.changed)
        assertEquals(2, plan2.seasonNumber)
        assertEquals(1, plan2.episodeNumber)
        assertEquals(plan1.groupKey, plan2.groupKey)

        // Safe partial-file rename without losing downloaded bytes
        val tmpDir = Files.createTempDirectory("adm_partial_repair_").toFile()
        try {
            val oldPartial = File(tmpDir, "Download 01.bin.part")
            val payload = ByteArray(4096) { (it % 251).toByte() }
            oldPartial.writeBytes(payload)

            val newPartial = File(tmpDir, "${plan1.name}.part")
            assertTrue(oldPartial.renameTo(newPartial))
            assertFalse(oldPartial.exists())
            assertTrue(newPartial.exists())
            assertArrayEquals(payload, newPartial.readBytes())
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun queueSeriesGrouper_deduplicatesRetriesAndComputesHonestProgress() {
        val snapshot = listOf(
            QueueTaskRecord(
                id = 1,
                name = "Fog.Hill.of.Five.Elements.S01E01.1080p.AV1.mkv",
                originalName = "Fog.Hill.of.Five.Elements.S01E01.1080p.AV1.mkv",
                displayName = "Fog.Hill.of.Five.Elements.S01E01.1080p.AV1.mkv",
                url = sevenEpisodeSignedBatch[0],
                stateName = "PAUSED",
                bytes = 0L,
                total = 500_000_000L,
                groupKey = "fog_hill_of_five_elements",
                groupTitle = "Fog Hill of Five Elements",
                seasonNumber = 1,
                episodeNumber = 1,
                formatLabel = "1080p · AV1 · MKV",
            ),
            // Duplicate retry record of S01E01 should NOT inflate unique episode count!
            QueueTaskRecord(
                id = 2,
                name = "Fog.Hill.of.Five.Elements.S01E01.1080p.AV1.mkv",
                originalName = "Fog.Hill.of.Five.Elements.S01E01.1080p.AV1.mkv",
                displayName = "Fog.Hill.of.Five.Elements.S01E01.1080p.AV1.mkv",
                url = sevenEpisodeSignedBatch[0],
                stateName = "FAILED",
                bytes = 100_000_000L,
                total = 500_000_000L,
                groupKey = "fog_hill_of_five_elements",
                groupTitle = "Fog Hill of Five Elements",
                seasonNumber = 1,
                episodeNumber = 1,
                formatLabel = "1080p · AV1 · MKV",
            ),
            QueueTaskRecord(
                id = 3,
                name = "Fog.Hill.of.Five.Elements.S02E01.1080p.AV1.mkv",
                originalName = "Fog.Hill.of.Five.Elements.S02E01.1080p.AV1.mkv",
                displayName = "Fog.Hill.of.Five.Elements.S02E01.1080p.AV1.mkv",
                url = sevenEpisodeSignedBatch[3],
                stateName = "PAUSED",
                bytes = 0L,
                total = 500_000_000L,
                groupKey = "fog_hill_of_five_elements",
                groupTitle = "Fog Hill of Five Elements",
                seasonNumber = 2,
                episodeNumber = 1,
                formatLabel = "1080p · AV1 · MKV",
            ),
            QueueTaskRecord(
                id = 4,
                name = "Fog.Hill.of.Five.Elements.S02E02.1080p.AV1.mkv",
                originalName = "Fog.Hill.of.Five.Elements.S02E02.1080p.AV1.mkv",
                displayName = "Fog.Hill.of.Five.Elements.S02E02.1080p.AV1.mkv",
                url = sevenEpisodeSignedBatch[4],
                stateName = "FAILED",
                bytes = 0L,
                total = 500_000_000L,
                groupKey = "fog_hill_of_five_elements",
                groupTitle = "Fog Hill of Five Elements",
                seasonNumber = 2,
                episodeNumber = 2,
                formatLabel = "1080p · AV1 · MKV",
            ),
        )
        val result = QueueSeriesGrouper.group(snapshot)
        assertEquals(1, result.seriesGroups.size)
        val group = result.seriesGroups.first()
        assertEquals(3, group.uniqueEpisodeCount) // S01E01 (deduplicated!) + S02E01 + S02E02
        assertEquals(2, group.seasons.size)
        assertEquals(1, group.seasons[0].seasonNumber)
        assertEquals(2, group.seasons[1].seasonNumber)
        assertEquals(2, group.pausedCount)
        assertEquals(1, group.failedCount)
        assertEquals(0, group.completedCount)
        assertTrue("Progress near zero must never look full", group.progressFraction < 0.15f)
    }
}
