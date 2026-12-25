package com.abdallahaler.admglass

import com.abdallahaler.admglass.db.Segment
import com.abdallahaler.admglass.downloads.CategoryFolderRouter
import com.abdallahaler.admglass.downloads.QueueSchedulePolicy
import com.abdallahaler.admglass.downloads.QueueSchedulePolicyEvaluator
import com.abdallahaler.admglass.downloads.SPEED_CAP_PRESETS_KIB
import com.abdallahaler.admglass.update.AppUpdater
import com.abdallahaler.admglass.update.UpdateCheckResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class C31PowerFeaturesTest {

    @Test
    fun categoryFolderRouter_mapsExtensionsAndMimeTypes() {
        assertEquals("Video", CategoryFolderRouter.subfolderFor("movie.mkv"))
        assertEquals("Audio", CategoryFolderRouter.subfolderFor("track.opus"))
        assertEquals("Documents", CategoryFolderRouter.subfolderFor("report.pdf"))
        assertEquals("Archives", CategoryFolderRouter.subfolderFor("pack.zip"))
        assertEquals("APK", CategoryFolderRouter.subfolderFor("app-release.apk"))
        assertEquals("Images", CategoryFolderRouter.subfolderFor("photo.webp"))
        assertEquals("Video", CategoryFolderRouter.subfolderFor("noext", "video/mp4"))
        assertEquals("Archives", CategoryFolderRouter.subfolderFor("bundle", "application/x-7z-compressed"))
        assertNull(CategoryFolderRouter.subfolderFor("mystery.xyz", "application/octet-stream"))
    }

    @Test
    fun queueSchedulePolicyEvaluator_handlesOvernightAndDaytimeWindows() {
        // Overnight window 23:00 -> 07:00
        assertTrue(QueueSchedulePolicyEvaluator.isWithinWindow(23, 23, 7))
        assertTrue(QueueSchedulePolicyEvaluator.isWithinWindow(2, 23, 7))
        assertFalse(QueueSchedulePolicyEvaluator.isWithinWindow(7, 23, 7))
        assertFalse(QueueSchedulePolicyEvaluator.isWithinWindow(15, 23, 7))

        // Daytime window 09:00 -> 17:00
        assertTrue(QueueSchedulePolicyEvaluator.isWithinWindow(9, 9, 17))
        assertTrue(QueueSchedulePolicyEvaluator.isWithinWindow(16, 9, 17))
        assertFalse(QueueSchedulePolicyEvaluator.isWithinWindow(8, 9, 17))
        assertFalse(QueueSchedulePolicyEvaluator.isWithinWindow(17, 9, 17))

        // Disabled schedule always allows dispatch
        assertTrue(QueueSchedulePolicyEvaluator.canDispatchNow(QueueSchedulePolicy(enabled = false, chargingOnly = true), 14, false))

        // Enabled + charging only blocks on battery
        val policy = QueueSchedulePolicy(enabled = true, chargingOnly = true, startHour = 23, endHour = 7)
        assertFalse(QueueSchedulePolicyEvaluator.canDispatchNow(policy, 1, isCharging = false))
        assertTrue(QueueSchedulePolicyEvaluator.canDispatchNow(policy, 1, isCharging = true))
        assertFalse(QueueSchedulePolicyEvaluator.canDispatchNow(policy, 14, isCharging = true))

        assertTrue(SPEED_CAP_PRESETS_KIB.contains(0))
        assertEquals(4, SPEED_CAP_PRESETS_KIB.size)
    }

    @Test
    fun clipboardUrlDetector_acceptsValidUrlsAndSuppressesDismissed() {
        assertEquals("https://example.com/file.mp4", ClipboardUrlDetector.extractNewUrl("  https://example.com/file.mp4  ", null))
        assertEquals("http://cdn.site.org/a.zip", ClipboardUrlDetector.extractNewUrl("http://cdn.site.org/a.zip", "https://other.com"))
        assertNull(ClipboardUrlDetector.extractNewUrl("https://example.com/file.mp4", "https://example.com/file.mp4"))
        assertNull(ClipboardUrlDetector.extractNewUrl("plain text message", null))
        assertNull(ClipboardUrlDetector.extractNewUrl("https://example.com line1\nhttps://example.com line2", null))
        assertNull(ClipboardUrlDetector.extractNewUrl("", null))
    }

    @Test
    fun computeSegmentSlices_producesBoundedFractions() {
        val segs = listOf(
            Segment(task = 1L, start = 0L, endExclusive = 500L, saved = 250L),
            Segment(task = 1L, start = 500L, endExclusive = 1000L, saved = 500L),
        )
        val slices = computeSegmentSlices(segs, totalBytes = 1000L)
        assertEquals(2, slices.size)
        assertEquals(0.0f, slices[0].startFraction, 0.001f)
        assertEquals(0.5f, slices[0].endFraction, 0.001f)
        assertEquals(0.5f, slices[0].doneFraction, 0.001f)
        assertEquals(0.5f, slices[1].startFraction, 0.001f)
        assertEquals(1.0f, slices[1].endFraction, 0.001f)
        assertEquals(1.0f, slices[1].doneFraction, 0.001f)
        assertTrue(computeSegmentSlices(emptyList(), 1000L).isEmpty())
    }

    @Test
    fun appUpdater_matchesC28DeltaFromManifest() {
        val fakeApkSha = "a".repeat(64)
        val c28BaseSha = "71092f2389539d0727715abfa211fe4df97918186cc21186ec64c647938a8f48"
        val c29BaseSha = "d2a49fc209543827061fb776fb6f6c3352711516db9003578299c11f2e90d434"
        val patchSha = "b".repeat(64)
        val json = """
            {
              "schemaVersion": 1,
              "packageName": "com.abdallahaler.admglass",
              "channel": "alpha",
              "versionName": "0.30.0-alpha",
              "versionCode": 31,
              "buildId": "ADM-030-C31",
              "signingCertSha256": "195f453e465d87aebfd2978f622a88638041c4bcd1d0d0cd44758c30a2679ff0",
              "artifacts": [
                {
                  "abi": "arm64-v8a",
                  "driveFileId": "apkId",
                  "sizeBytes": 80000000,
                  "sha256": "$fakeApkSha",
                  "signingCertSha256": "195f453e465d87aebfd2978f622a88638041c4bcd1d0d0cd44758c30a2679ff0"
                }
              ],
              "deltaArtifacts": [
                {
                  "baseVersionCode": 28,
                  "baseVersionName": "0.27.0-alpha",
                  "baseApkSha256": "$c28BaseSha",
                  "targetVersionCode": 31,
                  "abi": "arm64-v8a",
                  "fileName": "ADM-Glass-C28-to-C31.adm8",
                  "driveFileId": "delta28",
                  "sizeBytes": 3000000,
                  "sha256": "$patchSha",
                  "algorithm": "adm8-zip-copy-insert-zlib-v1"
                },
                {
                  "baseVersionCode": 29,
                  "baseVersionName": "0.28.0-alpha",
                  "baseApkSha256": "$c29BaseSha",
                  "targetVersionCode": 31,
                  "abi": "arm64-v8a",
                  "fileName": "ADM-Glass-C29-to-C31.adm8",
                  "driveFileId": "delta29",
                  "sizeBytes": 2500000,
                  "sha256": "$patchSha",
                  "algorithm": "adm8-zip-copy-insert-zlib-v1"
                }
              ]
            }
        """.trimIndent()

        val res = AppUpdater.parseManifest(
            rawJson = json,
            expectedPackage = "com.abdallahaler.admglass",
            currentVersionCode = 28L,
            installedApkSha256 = c28BaseSha,
            isSplitApk = false,
        )
        assertTrue(res is UpdateCheckResult.Available)
        val avail = res as UpdateCheckResult.Available
        assertNotNull(avail.matchedDelta)
        assertEquals("ADM-Glass-C28-to-C31.adm8", avail.matchedDelta!!.fileName)
        assertNull(avail.deltaUnavailableReason)
    }
}
