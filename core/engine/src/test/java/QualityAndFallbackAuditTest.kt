package com.abdallahaler.admglass.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityAndFallbackAuditTest {
    @Test
    fun distinguishesPlatformHomepagesFromVideosAndNormalizesMobileShorts() {
        assertEquals(RouteKind.WEB_PAGE, UrlResolver.resolve("https://m.youtube.com/")?.kind)
        assertEquals(RouteKind.WEB_PAGE, UrlResolver.resolve("https://www.youtube.com/@channelname")?.kind)
        assertEquals(RouteKind.WEB_PAGE, UrlResolver.resolve("https://x.com/home")?.kind)
        assertEquals(RouteKind.WEB_PAGE, UrlResolver.resolve("https://www.instagram.com/explore")?.kind)

        val shorts = UrlResolver.resolve("https://m.youtube.com/shorts/dQw4w9WgXcQ?si=tracking123")
        assertEquals(RouteKind.MEDIA_EXTRACTOR, shorts?.kind)
        assertEquals("https://www.youtube.com/shorts/dQw4w9WgXcQ", shorts?.resolvedUrl)

        val watch = UrlResolver.resolve("https://m.youtube.com/watch?v=jNQXAC9IVRw&feature=share&si=abc")
        assertEquals(RouteKind.MEDIA_EXTRACTOR, watch?.kind)
        assertEquals("https://www.youtube.com/watch?v=jNQXAC9IVRw", watch?.resolvedUrl)
    }

    @Test
    fun fallbackDoesNotPenalizeEngineHealthForContentOrPolicyErrors() = runBlocking {
        val health = EngineHealthMonitor()
        repeat(4) {
            AutomaticFallbackManager.execute(
                chain = listOf(EngineId.NEWPIPE),
                health = health,
                maxTransientRetries = 0,
            ) { Result.failure<String>(IllegalStateException("Private video — sign in to confirm")) }
        }
        // Engine must remain healthy because the failures were content/policy errors, not extractor bugs
        assertTrue(health.isHealthy(EngineId.NEWPIPE))
        assertEquals(0, health.failureCount(EngineId.NEWPIPE))
    }

    @Test
    fun fallbackEnforcesPerAttemptTimeoutAndMovesToNextEngine() = runBlocking {
        val health = EngineHealthMonitor()
        val outcome = AutomaticFallbackManager.execute(
            chain = listOf(EngineId.NEWPIPE, EngineId.YTDLP),
            health = health,
            perAttemptTimeoutMs = 120L,
            maxTransientRetries = 0,
        ) { id ->
            if (id == EngineId.NEWPIPE) {
                kotlinx.coroutines.delay(500L)
                Result.success("late")
            } else {
                Result.success("ytdlp-ok")
            }
        }
        assertEquals(EngineId.YTDLP, outcome.winner)
        assertEquals("ytdlp-ok", outcome.value)
        assertEquals(2, outcome.attempts.size)
        assertFalse(outcome.attempts[0].second.startsWith("OK"))
    }
}
