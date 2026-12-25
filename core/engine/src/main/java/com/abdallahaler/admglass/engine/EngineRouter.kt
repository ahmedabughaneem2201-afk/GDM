package com.abdallahaler.admglass.engine

import java.util.concurrent.ConcurrentHashMap

enum class EngineId(val label: String) {
    ZAJIL_HTTP("Zajil Rust Direct"),
    NEWPIPE("NewPipe Extractor"),
    YTDLP("yt-dlp + FFmpeg"),
    COBALT("Cobalt (Self-Hosted)"),
}

data class EngineCapabilities(
    val directHttp: Boolean = false,
    val videoPlatforms: Boolean = false,
    val hlsDash: Boolean = false,
    val audioExtract: Boolean = false,
    val subtitles: Boolean = false,
    val resumable: Boolean = false,
    val localOnly: Boolean = true,
)

data class EngineDescriptor(
    val id: EngineId,
    val name: String,
    val version: String,
    val license: String,
    val supportedPlatforms: List<String>,
    val capabilities: EngineCapabilities,
    val installed: Boolean = true,
    val enabled: Boolean = true,
    val healthy: Boolean = true,
    val lastCheck: String = "Ready",
    val requiresUserServer: Boolean = false,
)

/** Tracks runtime health of each independent engine so a failing engine never breaks the app. */
class EngineHealthMonitor {
    private val failures = ConcurrentHashMap<EngineId, Int>()
    private val messages = ConcurrentHashMap<EngineId, String>()

    fun recordSuccess(id: EngineId, message: String = "OK") {
        failures[id] = 0
        messages[id] = message
    }

    fun recordFailure(id: EngineId, reason: String) {
        failures.compute(id) { _, prev -> (prev ?: 0) + 1 }
        messages[id] = reason.take(120)
    }

    fun isHealthy(id: EngineId): Boolean = (failures[id] ?: 0) < 3
    fun failureCount(id: EngineId): Int = failures[id] ?: 0
    fun lastMessage(id: EngineId): String = messages[id] ?: "Not tested yet"
}

/** Central registry of all installed/configured engines. */
class EngineRegistry {
    private val engines = LinkedHashMap<EngineId, EngineDescriptor>()

    @Synchronized
    fun register(descriptor: EngineDescriptor) {
        engines[descriptor.id] = descriptor
    }

    @Synchronized
    fun update(id: EngineId, transform: (EngineDescriptor) -> EngineDescriptor) {
        engines[id]?.let { engines[id] = transform(it) }
    }

    @Synchronized
    fun all(): List<EngineDescriptor> = engines.values.toList()

    @Synchronized
    fun get(id: EngineId): EngineDescriptor? = engines[id]
}

/**
 * Intelligent Engine Router: selects an ordered fallback chain based on route kind,
 * platform, enabled state, health monitor, and optional manual user preference.
 */
object EngineRouter {
    private val newPipePlatforms = setOf("YouTube", "YouTube Music", "SoundCloud")

    fun route(
        resolved: ResolvedRoute,
        enabled: Set<EngineId>,
        health: EngineHealthMonitor,
        preferredMedia: EngineId? = null,
    ): List<EngineId> {
        val base: List<EngineId> = when (resolved.kind) {
            RouteKind.DIRECT, RouteKind.GOOGLE_DRIVE -> listOf(EngineId.ZAJIL_HTTP)
            RouteKind.HLS, RouteKind.DASH -> listOf(EngineId.YTDLP)
            RouteKind.WEB_PAGE -> emptyList()
            RouteKind.MEDIA_EXTRACTOR, RouteKind.PLAYLIST -> {
                val candidates = mutableListOf<EngineId>()
                if (resolved.platform in newPipePlatforms) {
                    candidates += EngineId.NEWPIPE
                    candidates += EngineId.YTDLP
                    candidates += EngineId.COBALT
                } else {
                    candidates += EngineId.YTDLP
                    candidates += EngineId.COBALT
                }
                candidates
            }
        }

        val active = base.filter { it in enabled }
        val ordered = if (preferredMedia != null && preferredMedia in active) {
            listOf(preferredMedia) + active.filter { it != preferredMedia }
        } else {
            // Healthy engines first, degraded ones kept at the end as last-resort fallback.
            active.sortedBy { if (health.isHealthy(it)) 0 else 1 }
        }
        return ordered
    }
}

data class FallbackOutcome<T>(
    val winner: EngineId?,
    val value: T?,
    val attempts: List<Pair<EngineId, String>>,
    val elapsedMs: Long = 0L,
)

/**
 * Executes an extraction across the routed engine chain with:
 * - Per-attempt timeout & cancellation support.
 * - Bounded retry with exponential backoff on transient network errors.
 * - Strict separation between invalid/private content errors (do NOT penalize engine health)
 *   and real engine/runtime failures.
 */
object AutomaticFallbackManager {
    private fun isContentOrPolicyError(msg: String): Boolean {
        val m = msg.lowercase()
        return "private video" in m || "video unavailable" in m || "removed" in m ||
            "drm" in m || "sign in to confirm" in m || "age" in m || "geo" in m ||
            "404" in m || "not a valid url" in m || "homepage" in m
    }

    private fun isTransientNetworkError(msg: String): Boolean {
        val m = msg.lowercase()
        return "timeout" in m || "timed out" in m || "reset by peer" in m ||
            "unable to resolve" in m || "connection" in m || "eof" in m
    }

    suspend fun <T> execute(
        chain: List<EngineId>,
        health: EngineHealthMonitor,
        perAttemptTimeoutMs: Long = 18_000L,
        maxTransientRetries: Int = 1,
        runner: suspend (EngineId) -> Result<T>,
    ): FallbackOutcome<T> {
        val startNano = System.nanoTime()
        val attempts = mutableListOf<Pair<EngineId, String>>()
        for (id in chain) {
            var retry = 0
            while (true) {
                val t0 = System.nanoTime()
                val res = try {
                    kotlinx.coroutines.withTimeout(perAttemptTimeoutMs) { runner(id) }
                } catch (c: kotlinx.coroutines.CancellationException) {
                    if (c is kotlinx.coroutines.TimeoutCancellationException) {
                        Result.failure(IllegalStateException("Timed out after ${perAttemptTimeoutMs}ms"))
                    } else throw c
                } catch (t: Throwable) {
                    Result.failure(t)
                }
                val dt = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                if (res.isSuccess) {
                    health.recordSuccess(id, "OK (${dt}ms)")
                    attempts += id to "OK (${dt}ms)"
                    val totalMs = ((System.nanoTime() - startNano) / 1_000_000L).coerceAtLeast(1L)
                    return FallbackOutcome(id, res.getOrNull(), attempts, totalMs)
                } else {
                    val msg = res.exceptionOrNull()?.message ?: "Unknown error"
                    if (retry < maxTransientRetries && isTransientNetworkError(msg)) {
                        retry++
                        kotlinx.coroutines.delay(600L * retry)
                        continue
                    }
                    // Never degrade an engine's health score for a deleted/private/invalid link!
                    if (!isContentOrPolicyError(msg)) {
                        health.recordFailure(id, msg)
                    }
                    attempts += id to "$msg (${dt}ms)"
                    break
                }
            }
        }
        val totalMs = ((System.nanoTime() - startNano) / 1_000_000L).coerceAtLeast(1L)
        return FallbackOutcome(null, null, attempts, totalMs)
    }
}
