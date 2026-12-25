package com.abdallahaler.admglass.settings

import com.abdallahaler.admglass.db.Attempt
import com.abdallahaler.admglass.db.Bookmark
import com.abdallahaler.admglass.db.Segment
import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task
import com.abdallahaler.admglass.downloads.DownloadPrefs
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Host verification tests for FullBackupArchive (Rule 7):
 * - Full round-trip of tasks (with Room v8 provenance + series metadata), segments, attempts,
 *   bookmarks, DownloadPrefs, AppearancePrefs JSON, and partial/Zajil state binary files.
 * - AES-256-GCM passphrase encryption + wrong-passphrase fail-closed rejection.
 * - Tampered archive SHA-256 fail-closed rejection.
 * - Sensitive URL token redaction mode.
 * - Safe normalization of active DOWNLOADING state to PAUSED on restore.
 */
class FullBackupManagerTest {

    private fun sampleSnapshot(): BackupSnapshot {
        val t1 = Task(
            id = 42L,
            url = "https://cdn.example.com/dld/u1?token=SUPER_SECRET_TOK&filename=Fog.Hill.S01E01.1080p.AV1.mkv",
            name = "Fog.Hill.S01E01.1080p.AV1.mkv",
            state = State.DOWNLOADING,
            bytes = 123_456_789L,
            total = 500_000_000L,
            tag = "\"etag-1\"",
            file = "/data/user/0/com.abdallahaler.admglass/files/part/t42.part",
            stateFile = "/data/user/0/com.abdallahaler.admglass/files/state/t42.state",
            groupKey = "fog_hill_of_five_elements",
            groupTitle = "Fog Hill of Five Elements",
            seasonNumber = 1,
            episodeNumber = 1,
            originalName = "Fog.Hill.S01E01.1080p.AV1.mkv",
            organizedName = "Fog Hill of Five Elements - S01E01.mkv",
            displayName = "Fog.Hill.S01E01.1080p.AV1.mkv",
            filenameOrigin = "URL_QUERY_PARAM",
        )
        return BackupSnapshot(
            tasks = listOf(t1),
            segments = listOf(
                Segment(task = 42L, start = 0L, endExclusive = 250_000_000L, saved = 100_000_000L),
                Segment(task = 42L, start = 250_000_000L, endExclusive = 500_000_000L, saved = 23_456_789L),
            ),
            attempts = listOf(Attempt(id = 1L, task = 42L, time = 1_700_000_000L, reason = "initial_start")),
            bookmarks = listOf(Bookmark(url = "https://archive.org", title = "Archive.org")),
            downloadPrefs = DownloadPrefs(parallel = 4, connections = 12, limitKib = 2048, wifiOnly = true, binaryUnits = true),
            appearanceJson = "{\"themeName\":\"Tidal\",\"blur\":24}",
            partialPayloads = mapOf(
                "partials/task_42_file" to ByteArray(2048) { (it * 7 % 251).toByte() },
                "partials/task_42_state" to "ZAJIL_RESUME_STATE_V1".toByteArray(),
            ),
        )
    }

    @Test
    fun fullRoundTrip_preservesTasksSegmentsAttemptsBookmarksSettingsAndPartialFiles() {
        val snap = sampleSnapshot()
        val out = ByteArrayOutputStream()
        val summary = FullBackupArchive.writeArchive(snap, out, FullBackupOptions(includePartialFiles = true))

        assertEquals(1, summary.taskCount)
        assertEquals(2, summary.segmentCount)
        assertEquals(1, summary.attemptCount)
        assertEquals(1, summary.bookmarkCount)
        assertEquals(2, summary.partialFileCount)
        assertFalse(summary.encrypted)

        val decoded = FullBackupArchive.readAndVerifyArchive(ByteArrayInputStream(out.toByteArray()))
        val restored = decoded.snapshot
        assertEquals(1, restored.tasks.size)
        val rt = restored.tasks.first()
        assertEquals(snap.tasks.first().url, rt.url)
        assertEquals(123_456_789L, rt.bytes)
        assertEquals(500_000_000L, rt.total)
        assertEquals("Fog Hill of Five Elements", rt.groupTitle)
        assertEquals("URL_QUERY_PARAM", rt.filenameOrigin)
        assertEquals(2, restored.segments.size)
        assertEquals(1, restored.attempts.size)
        assertEquals("Archive.org", restored.bookmarks.first().title)
        assertEquals(4, restored.downloadPrefs.parallel)
        assertEquals(2048, restored.downloadPrefs.limitKib)
        assertTrue(restored.downloadPrefs.wifiOnly)
        assertArrayEquals(snap.partialPayloads["partials/task_42_file"], restored.partialPayloads["partials/task_42_file"])
        assertArrayEquals(snap.partialPayloads["partials/task_42_state"], restored.partialPayloads["partials/task_42_state"])

        val (safeState, reason) = FullBackupArchive.sanitizeRestoredState(rt.state)
        assertEquals(State.PAUSED, safeState)
        assertEquals("restored_from_backup", reason)
    }

    @Test
    fun encryptedBackup_decryptsWithValidPassphraseAndFailsClosedOnWrongPassphrase() {
        val snap = sampleSnapshot()
        val out = ByteArrayOutputStream()
        val summary = FullBackupArchive.writeArchive(
            snap,
            out,
            FullBackupOptions(includePartialFiles = true, passphrase = "Correct-Horse-Battery-42!"),
        )
        assertTrue(summary.encrypted)

        val ok = FullBackupArchive.readAndVerifyArchive(
            ByteArrayInputStream(out.toByteArray()),
            passphrase = "Correct-Horse-Battery-42!",
        )
        assertEquals(1, ok.snapshot.tasks.size)
        assertArrayEquals(snap.partialPayloads["partials/task_42_state"], ok.snapshot.partialPayloads["partials/task_42_state"])

        // Wrong passphrase must fail closed
        val wrongResult = runCatching {
            FullBackupArchive.readAndVerifyArchive(ByteArrayInputStream(out.toByteArray()), passphrase = "WrongPassword")
        }
        assertTrue("Wrong passphrase must fail closed", wrongResult.isFailure)
    }

    @Test
    fun tamperedArchive_failsSha256IntegrityVerificationClosed() {
        val snap = sampleSnapshot()
        val rawBuf = ByteArrayOutputStream()
        FullBackupArchive.writeArchive(snap, rawBuf, FullBackupOptions(includePartialFiles = true))

        // Tamper 1 byte inside partials/task_42_state without updating manifest.json
        val tamperedZip = ByteArrayOutputStream()
        ZipInputStream(ByteArrayInputStream(rawBuf.toByteArray())).use { zin ->
            ZipOutputStream(tamperedZip).use { zout ->
                var e = zin.nextEntry
                while (e != null) {
                    val data = zin.readBytes()
                    if (e.name == "partials/task_42_state" && data.isNotEmpty()) {
                        data[0] = (data[0].toInt() xor 0xFF).toByte()
                    }
                    zout.putNextEntry(ZipEntry(e.name))
                    zout.write(data)
                    zout.closeEntry()
                    zin.closeEntry()
                    e = zin.nextEntry
                }
            }
        }

        val res = runCatching {
            FullBackupArchive.readAndVerifyArchive(ByteArrayInputStream(tamperedZip.toByteArray()))
        }
        assertTrue("Tampered archive must fail SHA-256 verification", res.isFailure)
        assertTrue(res.exceptionOrNull()?.message?.contains("SHA-256", ignoreCase = true) == true)
    }

    @Test
    fun redactSensitiveTokensMode_stripsSecretsFromExportedUrls() {
        val snap = sampleSnapshot()
        val out = ByteArrayOutputStream()
        val summary = FullBackupArchive.writeArchive(
            snap,
            out,
            FullBackupOptions(includePartialFiles = false, redactSensitiveTokens = true),
        )
        assertTrue(summary.urlsRedacted)
        assertEquals(0, summary.partialFileCount)

        val decoded = FullBackupArchive.readAndVerifyArchive(ByteArrayInputStream(out.toByteArray()))
        val url = decoded.snapshot.tasks.first().url
        assertFalse("Secret token must be redacted", url.contains("SUPER_SECRET_TOK"))
    }

    @Test fun streamingFilePairRoundTrip() {
        val dir = java.nio.file.Files.createTempDirectory("adm-test").toFile()
        try {
            val data = java.io.File(dir, "episode.mkv.zajil-part")
            data.writeBytes(ByteArray(1_048_591) { (it % 199).toByte() })
            val state = java.io.File(dir, "episode.mkv.zajil-state").apply { writeText("resume") }
            val names = mapOf("partials/task_42_file" to data, "partials/task_42_state" to state)
            val out = ByteArrayOutputStream()
            val summary = StreamingBackup.write(sampleSnapshot(), names, out, FullBackupOptions(passphrase = "test"))
            assertEquals(2, summary.partialFileCount)
            assertEquals(out.size().toLong(), summary.totalArchiveBytes)
            val bytes = out.toByteArray()
            val (backup, files) = StreamingBackup.read(bytes.inputStream(), "test", dir)
            assertEquals(42L, backup.snapshot.tasks.single().id)
            for ((path, file) in names) assertArrayEquals(file.readBytes(), files.getValue(path).readBytes())
            assertTrue(runCatching { StreamingBackup.read(bytes.inputStream(), "wrong", dir) }.isFailure)
            assertTrue(runCatching { StreamingBackup.read(bytes.copyOf(bytes.size/2).inputStream(), "test", dir) }.isFailure)
            bytes[bytes.size/2] = (bytes[bytes.size/2].toInt() xor 1).toByte()
            assertTrue(runCatching { StreamingBackup.read(bytes.inputStream(), "test", dir) }.isFailure)
        } finally { dir.deleteRecursively() }
    }

    @Test fun legacyReaderStillAcceptsC17() {
        val out = ByteArrayOutputStream()
        FullBackupArchive.writeArchive(sampleSnapshot(), out)
        val (backup, files) = StreamingBackup.read(out.toByteArray().inputStream(), null, java.io.File("."))
        assertTrue(files.isEmpty())
        assertEquals(2, backup.snapshot.partialPayloads.size)
        assertEquals(BackupExtras(), backup.snapshot.extras)
    }

    @Test fun extrasRoundTripAndRedactionSafety() {
        val dir = java.nio.file.Files.createTempDirectory("adm-extras-test").toFile()
        try {
            val withExtras = sampleSnapshot().copy(
                extras = BackupExtras(
                    cardDisplayMask = 0b10101,
                    taskPolicies = mapOf(42L to TaskPolicyBackup(capKib = 4096, priority = 1)),
                    seriesSources = mapOf(
                        "fog_hill_of_five_elements" to "https://series.example.org/fog-hill",
                        "insecure_rejected" to "http://plain.example.org/show",
                    ),
                    seriesWatchSeasons = mapOf("fog_hill_of_five_elements" to 2),
                    shieldExceptions = setOf("player.example.org"),
                    resourceAllows = setOf("series.example.org|cdn.example.org"),
                ),
            )
            val out = ByteArrayOutputStream()
            StreamingBackup.write(withExtras, emptyMap(), out, FullBackupOptions(includePartialFiles = false, passphrase = "vault-key-25"))
            val (decoded, _) = StreamingBackup.read(out.toByteArray().inputStream(), "vault-key-25", dir)
            val ex = decoded.snapshot.extras
            assertEquals(0b10101, ex.cardDisplayMask)
            assertEquals(TaskPolicyBackup(4096, 1), ex.taskPolicies[42L])
            assertEquals(mapOf("fog_hill_of_five_elements" to "https://series.example.org/fog-hill"), ex.seriesSources)
            assertEquals(mapOf("fog_hill_of_five_elements" to 2), ex.seriesWatchSeasons)
            assertEquals(setOf("player.example.org"), ex.shieldExceptions)
            assertEquals(setOf("series.example.org|cdn.example.org"), ex.resourceAllows)

            // Redacted export must strip seriesSources & seriesWatchSeasons while keeping harmless card/policy/shield prefs
            val redOut = ByteArrayOutputStream()
            FullBackupArchive.writeArchive(withExtras, redOut, FullBackupOptions(includePartialFiles = false, redactSensitiveTokens = true))
            val redEx = FullBackupArchive.readAndVerifyArchive(ByteArrayInputStream(redOut.toByteArray())).snapshot.extras
            assertEquals(0b10101, redEx.cardDisplayMask)
            assertTrue(redEx.seriesSources.isEmpty())
            assertTrue(redEx.seriesWatchSeasons.isEmpty())
            assertEquals(setOf("player.example.org"), redEx.shieldExceptions)
        } finally { dir.deleteRecursively() }
    }
}
