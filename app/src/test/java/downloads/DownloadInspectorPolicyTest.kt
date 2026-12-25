package com.abdallahaler.admglass.downloads

import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task
import com.abdallahaler.admglass.settings.resolveMigratedDispersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadInspectorPolicyTest {

    @Test
    fun copyableUrlPreservesArabicAndSignedParamsByteForByte() {
        val raw = "https://cdn.example.com/فيديو_عربي.mp4?token=abc123&sig=xyz789&lang=ar"
        val task = Task(id = 7, url = raw, name = "فيديو_عربي.mp4", state = State.COMPLETED)
        assertEquals(raw, InspectorRedactor.copyableOriginalUrl(task))
        // Zero bidi control marks injected
        assertFalse(InspectorRedactor.copyableOriginalUrl(task).contains('\u200E'))
        assertFalse(InspectorRedactor.copyableOriginalUrl(task).contains('\u200F'))
    }

    @Test
    fun diagnosticSanitizerRedactsAuthHeadersAndSignedQuerySecrets() {
        val raw = "GET https://cdn.example.com/v.mp4?token=SECRET1&sig=SECRET2&expires=9999\nAuthorization: Bearer topsecret\nCookie: sid=mycookie"
        val clean = InspectorRedactor.sanitize(raw)
        assertFalse(clean.contains("SECRET1"))
        assertFalse(clean.contains("SECRET2"))
        assertFalse(clean.contains("topsecret"))
        assertFalse(clean.contains("mycookie"))
        assertTrue(clean.contains("[REDACTED]"))
    }

    @Test
    fun actionPolicyEnforcesStateSpecificCapabilities() {
        val downloading = Task(id = 1, url = "https://x.test/a.mp4", name = "a.mp4", state = State.DOWNLOADING)
        val pDl = DownloadActionPolicy.forTask(downloading)
        assertTrue(pDl.canPause)
        assertFalse(pDl.canResume)
        assertFalse(pDl.canReplaceLink)
        assertFalse(pDl.canDeletePublishedFile)

        val failed = Task(id = 2, url = "https://x.test/a.mp4", name = "a.mp4", state = State.FAILED)
        val pFail = DownloadActionPolicy.forTask(failed)
        assertFalse(pFail.canPause)
        assertTrue(pFail.canResume)
        assertTrue(pFail.canReplaceLink)
        assertTrue(pFail.canRedownloadFromScratch)

        val doneVideo = Task(
            id = 3,
            url = "https://youtu.be/ucb6sTyd3pg",
            name = "lesson.mp4",
            state = State.COMPLETED,
            uri = "content://media/external/downloads/42",
            formatSelector = "bestvideo+bestaudio/best",
        )
        val pDone = DownloadActionPolicy.forTask(doneVideo)
        assertTrue(pDone.canPlayInternal)
        assertTrue(pDone.canOpenExternal)
        assertTrue(pDone.canShareFile)
        assertTrue(pDone.canVerifyHash)
        assertTrue(pDone.canCopyToFolder)
        assertTrue(pDone.canDownloadSubtitlesLater)
        assertTrue(pDone.canDeletePublishedFile)
    }

    @Test
    fun opticsMigrationUpdatesLegacyDefaultWithoutOverwritingCustomChoice() {
        assertEquals(0f, resolveMigratedDispersion(null, 0), 0.0001f)
        assertEquals(0f, resolveMigratedDispersion(0.80f, 0), 0.0001f)
        assertEquals(0.45f, resolveMigratedDispersion(0.45f, 0), 0.0001f)
        assertEquals(0.80f, resolveMigratedDispersion(0.80f, 2), 0.0001f)
    }
}
