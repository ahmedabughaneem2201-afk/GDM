package com.abdallahaler.admglass.engine

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.min

enum class TransferMode(val labelAr: String, val labelEn: String) {
    SMART("ذكي", "Smart"),
    ULTRA("أقصى سرعة", "Ultra"),
    STABLE("ثابت", "Stable"),
    DATA_SAVER("توفير البيانات", "Data Saver"),
    MANUAL("يدوي", "Manual"),
}

/** Exponentially smoothed speed and remaining time for one transfer. Not thread-safe. */
class SpeedMeter(private val alpha: Double = 0.3) {
    private var lastBytes = -1L
    private var lastAt = 0L
    var bytesPerSecond: Double = 0.0
        private set

    /** [now] in milliseconds of a monotonic clock. */
    fun sample(done: Long, now: Long) {
        if (lastBytes < 0 || done < lastBytes) { lastBytes = done; lastAt = now; return }
        val dt = now - lastAt
        if (dt < 200) return
        val instant = (done - lastBytes) * 1000.0 / dt
        bytesPerSecond = if (bytesPerSecond == 0.0) instant else alpha * instant + (1 - alpha) * bytesPerSecond
        lastBytes = done
        lastAt = now
    }

    /** Seconds left, or null when unknown. */
    fun etaSeconds(done: Long, total: Long?): Long? {
        if (total == null || total <= done || bytesPerSecond < 1.0) return null
        return ((total - done) / bytesPerSecond).toLong()
    }
}

/** Retry decisions for interrupted transfers. Completed parts are always kept by the engine. */
object RetryPolicy {
    const val MAX_NETWORK = 30
    const val MAX_SERVER = 5
    const val MAX_DELAY_MS = 300_000L

    fun shouldRetry(failure: Failure, retries: Int): Boolean = when (failure) {
        Failure.NETWORK -> retries < MAX_NETWORK
        Failure.SERVER -> retries < MAX_SERVER
        else -> false
    }

    /** 5 s, 10 s, 20 s ... capped at 5 minutes. */
    fun delayMillis(retries: Int): Long = min(5_000L shl min(retries, 6), MAX_DELAY_MS)

    /** Parses RFC 9110 Retry-After (delta-seconds or IMF-fixdate) capped at MAX_DELAY_MS. */
    fun parseRetryAfterMillis(header: String?, nowMs: Long = System.currentTimeMillis()): Long? {
        val raw = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { sec ->
            if (sec >= 0L) return min(sec * 1_000L, MAX_DELAY_MS)
        }
        return runCatching {
            val targetMs = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            (targetMs - nowMs).coerceIn(0L, MAX_DELAY_MS)
        }.getOrNull()
    }

    /** Honors Retry-After when longer than exponential backoff, plus bounded positive jitter. */
    fun delayMillisWithJitter(
        retries: Int,
        retryAfterMs: Long? = null,
        jitterFraction: Double = 0.15,
        randomUnit: Double = Math.random(),
    ): Long {
        val base = delayMillis(retries)
        val floor = if (retryAfterMs != null && retryAfterMs > base) min(retryAfterMs, MAX_DELAY_MS) else base
        val extra = (floor * jitterFraction.coerceIn(0.0, 0.5) * randomUnit.coerceIn(0.0, 1.0)).toLong()
        return min(floor + extra, MAX_DELAY_MS)
    }
}

data class NetInfo(
    val connected: Boolean,
    /** Wi-Fi or Ethernet transport (not merely "unmetered"). */
    val wifi: Boolean,
    val metered: Boolean,
    val downKbps: Int = 0,
)

object NetworkPolicy {
    private const val MIN_PARALLEL_BYTES = 2L * 1024L * 1024L

    fun mayRun(net: NetInfo, wifiOnly: Boolean): Boolean = net.connected && (!wifiOnly || net.wifi)

    fun parallelism(requested: Int, net: NetInfo, mode: TransferMode): Int {
        val slots = requested.coerceAtLeast(1)
        return when (mode) {
            TransferMode.MANUAL -> slots
            TransferMode.ULTRA -> if (net.metered || !net.wifi) min(slots, 4) else min(maxOf(slots, 6), 6)
            TransferMode.DATA_SAVER -> 1
            TransferMode.STABLE -> min(slots, 2)
            TransferMode.SMART -> when {
                net.downKbps in 1 until 1500 -> 1
                net.metered || net.downKbps in 1500 until 5000 -> min(slots, 2)
                else -> slots
            }
        }
    }

    fun parallelism(requested: Int, net: NetInfo, smart: Boolean): Int =
        parallelism(requested, net, if (smart) TransferMode.SMART else TransferMode.MANUAL)

    fun connections(
        base: Int,
        net: NetInfo,
        mode: TransferMode,
        retries: Int = 0,
        fileSizeBytes: Long? = null,
        rangeVerified: Boolean = true,
        hostTransfers: Int = 1,
    ): Int {
        if (!rangeVerified) return 1
        if (fileSizeBytes != null && fileSizeBytes in 1 until MIN_PARALLEL_BYTES) return 1
        val requested = base.coerceIn(1, 8)
        // Avoid starting eight tiny ranges or multiplying a server's connection
        // load by the whole queue. Existing live transfers are never interrupted.
        val wanted = if (mode == TransferMode.SMART) {
            val sizeLimit = fileSizeBytes?.takeIf { it > 0L }
                ?.let { (it / MIN_PARALLEL_BYTES).coerceIn(1L, 8L).toInt() } ?: 8
            val hostLimit = (requested / hostTransfers.coerceAtLeast(1)).coerceAtLeast(1)
            min(sizeLimit, hostLimit)
        } else requested
        return when (mode) {
            TransferMode.MANUAL -> base.coerceIn(1, 16)
            TransferMode.ULTRA -> when {
                retries >= 3 -> 2
                retries >= 1 -> min(maxOf(base, 4), 8)
                net.metered || !net.wifi -> min(maxOf(base, 6), 8)
                else -> min(maxOf(base, 12), 16)
            }
            TransferMode.DATA_SAVER -> if (retries >= 1 || net.metered || !net.wifi) 1 else min(wanted, 2)
            TransferMode.STABLE -> if (retries >= 1 || net.downKbps in 1 until 1_000) 1 else min(wanted, 2)
            TransferMode.SMART -> when {
                retries >= 2 || net.downKbps in 1 until 500 -> 1
                retries >= 1 || net.downKbps in 500 until 1_500 -> min(wanted, 2)
                net.metered || !net.wifi || net.downKbps < 10_000 -> min(wanted, 4)
                else -> min(wanted, 8)
            }
        }
    }

    fun connections(base: Int, net: NetInfo, smart: Boolean, retries: Int = 0): Int =
        connections(base, net, if (smart) TransferMode.SMART else TransferMode.MANUAL, retries)
}
