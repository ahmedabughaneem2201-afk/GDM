package com.abdallahaler.admglass.update

import com.abdallahaler.admglass.settings.AdmGlassLabEngine
import org.junit.Assert.*
import org.junit.Test

class AppUpdaterDeltaTest {

    @Test fun smallestExactPatchWinsEvenAfterGenericOrWrongTarget() {
        val obj = org.json.JSONObject(sampleManifestJson())
        val list = obj.getJSONArray("deltaArtifacts")
        val original = list.getJSONObject(0).toString()
        list.put(org.json.JSONObject(original).put("sizeBytes", 100).put("baseApkSha256", ""))
        list.put(org.json.JSONObject(original).put("sizeBytes", 200).put("targetVersionCode", 13))
        list.put(org.json.JSONObject(original).put("sizeBytes", 300))
        val result = AppUpdater.parseManifest(obj.toString(), obj.getString("appId"), 11, dummyShaA)
        assertEquals(300L, (result as UpdateCheckResult.Available).matchedDelta?.sizeBytes)
    }

    private val dummyShaA = "a".repeat(64)
    private val dummyShaB = "b".repeat(64)
    private val dummyShaTarget = "c".repeat(64)
    private val dummyDeltaSha = "d".repeat(64)

    private fun sampleManifestJson(baseSha: String = dummyShaA): String = """
        {
          "schemaVersion": 1,
          "appId": "com.abdallahaler.admglass",
          "channel": "alpha",
          "versionCode": 12,
          "versionName": "0.11.0-alpha",
          "buildId": "ADM-011-C12",
          "releasedAt": "2026-12-15T06:00:00Z",
          "minAndroidSdk": 26,
          "signingCertSha256": "195f453e465d87aebfd2978f622a88638041c4bcd1d0d0cd44758c30a2679ff0",
          "notesAr": "اختبار",
          "notesEn": "Test",
          "artifact": {
            "fileName": "ADM-Glass-0.11.0-alpha-C12-development.apk",
            "driveFileId": "FULL_ID",
            "sizeBytes": 77650000,
            "sha256": "$dummyShaTarget"
          },
          "deltaArtifacts": [
            {
              "baseVersionCode": 11,
              "baseVersionName": "0.10.0-alpha",
              "baseApkSha256": "$baseSha",
              "targetVersionCode": 12,
              "abi": "arm64-v8a",
              "fileName": "ADM-Glass-from-C11-to-C12-arm64.adm8",
              "driveFileId": "DELTA_11_12",
              "sizeBytes": 690000,
              "sha256": "$dummyDeltaSha",
              "algorithm": "adm8-copy-insert-zlib-v1"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parseManifest_matchesDeltaByVersionAndExactBaseSha256() {
        val res = AppUpdater.parseManifest(
            rawJson = sampleManifestJson(dummyShaA),
            expectedPackage = "com.abdallahaler.admglass",
            currentVersionCode = 11L,
            installedApkSha256 = dummyShaA,
            isSplitApk = false,
        )
        assertTrue(res is UpdateCheckResult.Available)
        val avail = res as UpdateCheckResult.Available
        assertNotNull("Expected matched delta", avail.matchedDelta)
        assertEquals("DELTA_11_12", avail.matchedDelta?.driveFileId)
        assertNull(avail.deltaUnavailableReason)
    }

    @Test
    fun parseManifest_rejectsDeltaWhenBaseShaMismatches() {
        val res = AppUpdater.parseManifest(
            rawJson = sampleManifestJson(dummyShaA),
            expectedPackage = "com.abdallahaler.admglass",
            currentVersionCode = 11L,
            installedApkSha256 = dummyShaB,
            isSplitApk = false,
        ) as UpdateCheckResult.Available
        assertNull(res.matchedDelta)
        assertNotNull(res.deltaUnavailableReason)
        assertTrue(res.deltaUnavailableReason!!.contains("baseApkSha256"))
    }

    @Test
    fun parseManifest_rejectsDeltaOnSplitApkInstall() {
        val res = AppUpdater.parseManifest(
            rawJson = sampleManifestJson(dummyShaA),
            expectedPackage = "com.abdallahaler.admglass",
            currentVersionCode = 11L,
            installedApkSha256 = dummyShaA,
            isSplitApk = true,
        ) as UpdateCheckResult.Available
        assertNull(res.matchedDelta)
        assertTrue(res.deltaUnavailableReason!!.contains("Split APK"))
    }

    @Test
    fun parseManifest_refusesDowngrade() {
        val res = AppUpdater.parseManifest(
            rawJson = sampleManifestJson(dummyShaA),
            expectedPackage = "com.abdallahaler.admglass",
            currentVersionCode = 12L,
            installedApkSha256 = dummyShaA,
        )
        assertTrue(res is UpdateCheckResult.UpToDate)
    }

    @Test
    fun labRedactor_stripsSignedTokensAndCookies() {
        val raw = "https://example.com/v.mp4?id=123&sig=SECRET123&token=MYTOK&expires=9999"
        val clean = AdmGlassLabEngine.redactUrl(raw)
        assertFalse(clean.contains("SECRET123"))
        assertFalse(clean.contains("MYTOK"))
        assertTrue(clean.contains("id=123"))
        assertTrue(clean.contains("<REDACTED>"))
    }
}
