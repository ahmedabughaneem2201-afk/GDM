package com.abdallahaler.admglass.engine

import org.junit.Assert.*
import org.junit.Test
import kotlin.coroutines.startCoroutine

class EngineRouterTest {
    @Test fun routesYoutubeToNewPipeThenYtDlpAndDeprioritizesUnhealthy() {
        val route = UrlResolver.resolve("https://youtu.be/DfmFviMYCUY")!!
        val health = EngineHealthMonitor()
        val enabled = setOf(EngineId.ZAJIL_HTTP, EngineId.NEWPIPE, EngineId.YTDLP)
        assertEquals(listOf(EngineId.NEWPIPE, EngineId.YTDLP), EngineRouter.route(route, enabled, health))

        // After 3 failures, NewPipe is marked unhealthy and yt-dlp automatically moves first.
        repeat(3) { health.recordFailure(EngineId.NEWPIPE, "HTTP 403") }
        assertFalse(health.isHealthy(EngineId.NEWPIPE))
        assertEquals(listOf(EngineId.YTDLP, EngineId.NEWPIPE), EngineRouter.route(route, enabled, health))
    }

    @Test fun respectsManualPreferredEngine() {
        val route = UrlResolver.resolve("https://www.youtube.com/watch?v=dQw4w9WgXcQ")!!
        val health = EngineHealthMonitor()
        val enabled = setOf(EngineId.NEWPIPE, EngineId.YTDLP)
        assertEquals(
            listOf(EngineId.YTDLP, EngineId.NEWPIPE),
            EngineRouter.route(route, enabled, health, preferredMedia = EngineId.YTDLP),
        )
    }

    @Test fun fallbackManagerSucceedsOnSecondEngineWhenFirstFails() {
        val health = EngineHealthMonitor()
        var outcome: FallbackOutcome<String>? = null
        val block: suspend () -> FallbackOutcome<String> = {
            AutomaticFallbackManager.execute(listOf(EngineId.NEWPIPE, EngineId.YTDLP), health) { id ->
                if (id == EngineId.NEWPIPE) Result.failure(RuntimeException("Signature error"))
                else Result.success("extracted-ok")
            }
        }
        block.startCoroutine(object : kotlin.coroutines.Continuation<FallbackOutcome<String>> {
            override val context = kotlin.coroutines.EmptyCoroutineContext
            override fun resumeWith(result: Result<FallbackOutcome<String>>) { outcome = result.getOrThrow() }
        })
        val res = outcome!!
        assertEquals(EngineId.YTDLP, res.winner)
        assertEquals("extracted-ok", res.value)
        assertEquals(2, res.attempts.size)
        assertEquals(1, health.failureCount(EngineId.NEWPIPE))
        assertEquals(0, health.failureCount(EngineId.YTDLP))
    }
}
