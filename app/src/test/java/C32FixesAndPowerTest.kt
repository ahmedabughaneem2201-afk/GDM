package com.abdallahaler.admglass

import com.abdallahaler.admglass.downloads.ChecksumAlgorithm
import com.abdallahaler.admglass.downloads.ChecksumVerdict
import com.abdallahaler.admglass.downloads.ChecksumVerifier
import com.abdallahaler.admglass.downloads.QueueSchedulePolicy
import com.abdallahaler.admglass.downloads.QueueSchedulePolicyEvaluator
import com.abdallahaler.admglass.update.AppUpdater
import com.abdallahaler.admglass.update.UpdateCheckResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.Calendar
import java.util.TimeZone

class C32FixesAndPowerTest {

    @Test
    fun queueSchedule_millisUntilNextWindowStart_overnightAndDaytime() {
        val utc = TimeZone.getTimeZone("UTC")
        fun utcMillis(hour: Int, minute: Int = 0): Long = Calendar.getInstance(utc).apply {
            set(2026, Calendar.DECEMBER, 25, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val overnight = QueueSchedulePolicy(enabled = true, chargingOnly = false, startHour = 23, endHour = 7)
        // Inside overnight window (23:30 and 02:00) -> wake immediately (0ms)
        assertEquals(0L, QueueSchedulePolicyEvaluator.millisUntilNextWindowStart(overnight, utcMillis(23, 30), utc))
        assertEquals(0L, QueueSchedulePolicyEvaluator.millisUntilNextWindowStart(overnight, utcMillis(2, 0), utc))
        // Outside overnight window (14:00 -> 23:00 = 9 hours)
        assertEquals(9L * 3600_000L, QueueSchedulePolicyEvaluator.millisUntilNextWindowStart(overnight, utcMillis(14, 0), utc))

        val daytime = QueueSchedulePolicy(enabled = true, chargingOnly = false, startHour = 9, endHour = 17)
        // Before daytime window (07:30 -> 09:00 = 90 minutes)
        assertEquals(90L * 60_000L, QueueSchedulePolicyEvaluator.millisUntilNextWindowStart(daytime, utcMillis(7, 30), utc))
        // After daytime window (20:00 -> next day 09:00 = 13 hours)
        assertEquals(13L * 3600_000L, QueueSchedulePolicyEvaluator.millisUntilNextWindowStart(daytime, utcMillis(20, 0), utc))

        // Disabled schedule -> always 0ms
        val disabled = QueueSchedulePolicy(enabled = false, startHour = 23, endHour = 7)
        assertEquals(0L, QueueSchedulePolicyEvaluator.millisUntilNextWindowStart(disabled, utcMillis(14, 0), utc))
    }

    @Test
    fun checksumVerifier_sha256AndMd5_matchMismatchAndInvalid() {
        val payload = "ADM Glass integrity check!".toByteArray(Charsets.UTF_8)
        val expectedSha256 = ChecksumVerifier.computeHash(ByteArrayInputStream(payload), ChecksumAlgorithm.SHA256)
        val expectedMd5 = ChecksumVerifier.computeHash(ByteArrayInputStream(payload), ChecksumAlgorithm.MD5)

        // Exact SHA-256 match with uppercase + prefix + spaces
        val shaMatch = ChecksumVerifier.verifyStream(ByteArrayInputStream(payload), "  SHA-256: ${expectedSha256.uppercase()}  ")
        assertEquals(ChecksumVerdict.MATCH, shaMatch.verdict)
        assertEquals(ChecksumAlgorithm.SHA256, shaMatch.algorithm)

        // SHA-256 mismatch
        val wrongSha = "0".repeat(64)
        val shaMismatch = ChecksumVerifier.verifyStream(ByteArrayInputStream(payload), wrongSha)
        assertEquals(ChecksumVerdict.MISMATCH, shaMismatch.verdict)
        assertEquals(expectedSha256, shaMismatch.actualHex)

        // Exact MD5 match
        val md5Match = ChecksumVerifier.verifyStream(ByteArrayInputStream(payload), "md5:$expectedMd5")
        assertEquals(ChecksumVerdict.MATCH, md5Match.verdict)
        assertEquals(ChecksumAlgorithm.MD5, md5Match.algorithm)

        // Invalid hex input
        assertEquals(ChecksumVerdict.INVALID_INPUT, ChecksumVerifier.verifyStream(ByteArrayInputStream(payload), "not-a-hash").verdict)
        assertNull(ChecksumVerifier.detectAlgorithm("abc123"))
    }

    @Test
    fun appUpdater_supportsDirectHttpsReleasesAndDriveFallback() {
        val apkSha = "a".repeat(64)
        val deltaSha = "b".repeat(64)
        val baseSha = "c".repeat(64)
        val cert = "195f453e465d87aebfd2978f622a88638041c4bcd1d0d0cd44758c30a2679ff0"
        val gitlabApkUrl = "https://gitlab.example.com/user/adm-glass/-/releases/v0.31.0/downloads/ADM-Glass.apk"
        val gitlabDeltaUrl = "https://gitlab.example.com/user/adm-glass/-/releases/v0.31.0/downloads/C31-to-C32.adm8"

        val json = """
            {
              "schemaVersion": 1,
              "packageName": "com.abdallahaler.admglass",
              "channel": "alpha",
              "versionName": "0.31.0-alpha",
              "versionCode": 32,
              "buildId": "ADM-031-C32",
              "signingCertSha256": "$cert",
              "artifacts": [
                {
                  "abi": "arm64-v8a",
                  "downloadUrl": "$gitlabApkUrl",
                  "sizeBytes": 80000000,
                  "sha256": "$apkSha",
                  "signingCertSha256": "$cert"
                }
              ],
              "deltaArtifacts": [
                {
                  "baseVersionCode": 31,
                  "baseVersionName": "0.30.0-alpha",
                  "baseApkSha256": "$baseSha",
                  "targetVersionCode": 32,
                  "abi": "arm64-v8a",
                  "fileName": "C31-to-C32.adm8",
                  "downloadUrl": "$gitlabDeltaUrl",
                  "sizeBytes": 2000000,
                  "sha256": "$deltaSha",
                  "algorithm": "adm8-zip-copy-insert-zlib-v1"
                }
              ]
            }
        """.trimIndent()

        val res = AppUpdater.parseManifest(
            rawJson = json,
            expectedPackage = "com.abdallahaler.admglass",
            currentVersionCode = 31L,
            installedApkSha256 = baseSha,
            isSplitApk = false,
        )
        assertTrue(res is UpdateCheckResult.Available)
        val avail = res as UpdateCheckResult.Available
        assertEquals(gitlabApkUrl, avail.manifest.artifact.downloadUrl)
        assertNotNull(avail.matchedDelta)
        assertEquals(gitlabDeltaUrl, avail.matchedDelta!!.downloadUrl)

        assertEquals(gitlabApkUrl, AppUpdater.resolveDownloadUrl(gitlabApkUrl, ""))
        assertEquals(
            "https://drive.usercontent.google.com/download?id=abc123&export=download&confirm=t",
            AppUpdater.resolveDownloadUrl(null, "abc123"),
        )
        assertEquals(
            "https://drive.usercontent.google.com/download?id=abc123&export=download&confirm=t",
            AppUpdater.resolveDownloadUrl("http://insecure.example.com/a.apk", "abc123"),
        )
    }
}
