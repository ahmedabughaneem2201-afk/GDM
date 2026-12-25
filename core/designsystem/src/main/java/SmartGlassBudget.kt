// Adapted from MPV67 L8 v6.1 CX086 Smart Glass philosophy for ADM Glass.
package com.abdallahaler.admglass.design

import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import android.view.Choreographer
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

enum class GlassBudgetMode(val labelEn: String, val labelAr: String) {
    FULL("Full Liquid Glass", "زجاج سائل كامل"),
    RELAXED_8S("Smart Glass Relaxed (8s)", "تخفيف ذكي مؤقت (8 ثوانٍ)"),
    THERMAL_ECO("Thermal / Power Economy", "وضع حماية الحرارة والبطارية"),
    LIGHTWEIGHT("Lightweight / Non-Glass", "الوضع الخفيف / بدون زجاج"),
}

@Immutable
data class SmartGlassTelemetry(
    val mode: GlassBudgetMode = GlassBudgetMode.FULL,
    val fps: Int = 0,
    val refreshRateHz: Int = 60,
    val avgFrameMs: Float = 0f,
    val jankPercent: Float = 0f,
    val droppedInWindow: Int = 0,
    val severeStalls: Int = 0,
    val relaxRemainingSec: Int = 0,
    val thermalStatus: Int = 0,
    val ramUsedMb: Int = 0,
    val pssMb: Int = 0,
    val backdropActive: Boolean = false,
    val apiLevel: Int = Build.VERSION.SDK_INT,
    val hardwareAccelerated: Boolean = true,
) {
    val blurScale: Float
        get() = when (mode) {
            GlassBudgetMode.FULL -> 1.0f
            GlassBudgetMode.RELAXED_8S -> 0.55f
            GlassBudgetMode.THERMAL_ECO -> 0.35f
            GlassBudgetMode.LIGHTWEIGHT -> 0f
        }

    val refractionScale: Float
        get() = when (mode) {
            GlassBudgetMode.FULL -> 1.0f
            GlassBudgetMode.RELAXED_8S -> 0.50f
            GlassBudgetMode.THERMAL_ECO -> 0f
            GlassBudgetMode.LIGHTWEIGHT -> 0f
        }

    val allowCardBackdrop: Boolean get() = mode == GlassBudgetMode.FULL
}

/**
 * Low-frequency budget mode provided at the Scene root.
 * Changes ONLY when mode transitions (FULL <-> RELAXED_8S <-> THERMAL_ECO <-> LIGHTWEIGHT),
 * eliminating root recompositions from 1-second FPS/RAM telemetry ticks!
 */
@Immutable
data class GlassRenderPolicy(
    val mode: GlassBudgetMode = GlassBudgetMode.FULL,
    val hardwareAccelerated: Boolean = true,
    val backdropActive: Boolean = true,
) {
    val blurScale: Float
        get() = when (mode) {
            GlassBudgetMode.FULL -> 1.0f
            GlassBudgetMode.RELAXED_8S -> 0.55f
            GlassBudgetMode.THERMAL_ECO -> 0.35f
            GlassBudgetMode.LIGHTWEIGHT -> 0f
        }

    val refractionScale: Float
        get() = when (mode) {
            GlassBudgetMode.FULL -> 1.0f
            GlassBudgetMode.RELAXED_8S -> 0.50f
            GlassBudgetMode.THERMAL_ECO -> 0f
            GlassBudgetMode.LIGHTWEIGHT -> 0f
        }

    val allowCardBackdrop: Boolean get() = backdropActive && mode == GlassBudgetMode.FULL
}

val LocalGlassRenderPolicy = compositionLocalOf { GlassRenderPolicy() }

/**
 * Retained for backward compatibility where screens read current telemetry snapshot,
 * but NO LONGER updated every second at the Scene root!
 * Diagnostic screens (PerformanceLab, GlassLab) should observe [SmartGlassDiagnostics.collectTelemetry].
 */
val LocalSmartGlassTelemetry = compositionLocalOf { SmartGlassTelemetry() }

/**
 * Decoupled diagnostic telemetry channel so 1-second Choreographer counters are ONLY observed
 * by diagnostic screens (PerformanceLabPage / InteractiveLiquidPhysicsSandbox).
 */
object SmartGlassDiagnostics {
    private val _telemetry = MutableStateFlow(SmartGlassTelemetry())
    val telemetry: StateFlow<SmartGlassTelemetry> = _telemetry.asStateFlow()
    private val observerCount = AtomicInteger(0)

    internal fun publish(snapshot: SmartGlassTelemetry) {
        _telemetry.value = snapshot
    }

    internal fun hasDiagnosticObservers(): Boolean = observerCount.get() > 0

    @Composable
    fun collectTelemetry(): State<SmartGlassTelemetry> {
        DisposableEffect(Unit) {
            observerCount.incrementAndGet()
            onDispose { observerCount.decrementAndGet() }
        }
        return telemetry.collectAsState()
    }
}

/**
 * Pure JVM-testable refresh-rate-aware jank threshold (ms).
 * - 60Hz (16.67ms budget) -> ~22.5ms threshold
 * - 90Hz (11.11ms budget) -> ~15.0ms threshold
 * - 120Hz (8.33ms budget) -> ~11.5ms threshold
 */
internal fun jankThresholdMsForRefreshRate(refreshRateHz: Float): Float {
    val hz = refreshRateHz.takeIf { it.isFinite() && it in 30f..240f } ?: 60f
    return ((1000f / hz) * 1.35f).coerceIn(8.5f, 36f)
}

/**
 * Pure policy function (unit-testable on JVM) implementing MPV67's 8-second Smart Glass
 * temporary relaxation window using monotonic elapsed time.
 */
internal fun computeGlassBudgetMode(
    lightweight: Boolean,
    thermalOrEconomy: Boolean,
    nowElapsedMs: Long,
    relaxedUntilElapsedMs: Long,
): GlassBudgetMode = when {
    lightweight -> GlassBudgetMode.LIGHTWEIGHT
    thermalOrEconomy -> GlassBudgetMode.THERMAL_ECO
    nowElapsedMs < relaxedUntilElapsedMs -> GlassBudgetMode.RELAXED_8S
    else -> GlassBudgetMode.FULL
}

/**
 * Runs Smart Glass budget monitoring cleanly:
 * - Uses monotonic `SystemClock.elapsedRealtime()` (never affected by wall clock adjustments).
 * - Adapts jank threshold to actual display refresh rate (60Hz / 90Hz / 120Hz).
 * - Tracks long stalls (>500ms) explicitly in `severeStalls` rather than silently discarding them.
 * - Reports both JVM Heap MB and Process PSS MB separately.
 * - Returns ONLY low-frequency [GlassRenderPolicy] to `Scene` so normal screens NEVER recompose
 *   on 1-second FPS/RAM telemetry ticks!
 */
@Composable
fun rememberGlassRenderPolicy(
    lightweight: Boolean,
    usesBackdrop: Boolean,
    smartBudgetEnabled: Boolean = true,
): GlassRenderPolicy {
    val context = LocalContext.current.applicationContext
    val view = LocalView.current
    val hwAccel = view.isHardwareAccelerated
    val eco = rememberGlassEconomy(true)
    val effectiveLightweight = lightweight || !usesBackdrop
    val initialMode = computeGlassBudgetMode(effectiveLightweight, eco, 0L, 0L)
    val initialBackdrop = usesBackdrop &&
        initialMode != GlassBudgetMode.LIGHTWEIGHT &&
        initialMode != GlassBudgetMode.THERMAL_ECO &&
        Build.VERSION.SDK_INT >= 33 &&
        hwAccel

    val policyState = remember {
        mutableStateOf(GlassRenderPolicy(mode = initialMode, hardwareAccelerated = hwAccel, backdropActive = initialBackdrop))
    }

    LaunchedEffect(effectiveLightweight, eco, hwAccel, usesBackdrop) {
        val m = computeGlassBudgetMode(effectiveLightweight, eco, 0L, 0L)
        val b = usesBackdrop &&
            m != GlassBudgetMode.LIGHTWEIGHT &&
            m != GlassBudgetMode.THERMAL_ECO &&
            Build.VERSION.SDK_INT >= 33 &&
            hwAccel
        val nextPolicy = GlassRenderPolicy(mode = m, hardwareAccelerated = hwAccel, backdropActive = b)
        if (policyState.value != nextPolicy) policyState.value = nextPolicy
        SmartGlassDiagnostics.publish(
            SmartGlassDiagnostics.telemetry.value.copy(
                mode = m,
                backdropActive = b,
                hardwareAccelerated = hwAccel,
            )
        )
    }

    // Only run Choreographer loop when Smart Budget is active on a Glass scene OR a diagnostic lab is open.
    val shouldMonitor = (!effectiveLightweight && smartBudgetEnabled) || SmartGlassDiagnostics.hasDiagnosticObservers()

    DisposableEffect(effectiveLightweight, eco, smartBudgetEnabled, hwAccel, usesBackdrop, shouldMonitor) {
        if (!shouldMonitor) return@DisposableEffect onDispose {}

        val choreographer = Choreographer.getInstance()
        val power = context.getSystemService(PowerManager::class.java)

        var lastFrameNs = 0L
        var windowStartMs = SystemClock.elapsedRealtime()
        var frameCount = 0
        var jankCount = 0
        var severeStallCount = 0
        var totalMsAcc = 0f
        var relaxedUntilMs = 0L
        var active = true

        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!active) return
                val refreshHz = runCatching { view.display?.refreshRate ?: 60f }.getOrDefault(60f)
                val jankThresh = jankThresholdMsForRefreshRate(refreshHz)

                if (lastFrameNs != 0L) {
                    val dtMs = (frameTimeNanos - lastFrameNs) / 1_000_000f
                    if (dtMs >= 1f) {
                        frameCount++
                        if (dtMs > 500f) {
                            severeStallCount++
                            jankCount++
                        } else {
                            totalMsAcc += dtMs
                            if (dtMs > jankThresh) jankCount++
                        }
                    }
                }
                lastFrameNs = frameTimeNanos

                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - windowStartMs >= 1000L) {
                    if (smartBudgetEnabled && (jankCount >= 4 || severeStallCount >= 1)) {
                        relaxedUntilMs = nowMs + 8_000L
                    }
                    val mode = computeGlassBudgetMode(effectiveLightweight, eco, nowMs, relaxedUntilMs)
                    val backdropActive = usesBackdrop &&
                        mode != GlassBudgetMode.LIGHTWEIGHT &&
                        mode != GlassBudgetMode.THERMAL_ECO &&
                        Build.VERSION.SDK_INT >= 33 &&
                        hwAccel
                    val nextPolicy = GlassRenderPolicy(mode = mode, hardwareAccelerated = hwAccel, backdropActive = backdropActive)
                    // Update Scene root ONLY on actual mode/backdrop transitions (zero per-second recomposition!)
                    if (policyState.value != nextPolicy) {
                        policyState.value = nextPolicy
                    }

                    val remainSec = if (nowMs < relaxedUntilMs) ((relaxedUntilMs - nowMs + 999L) / 1000L).toInt() else 0
                    val thermal = if (Build.VERSION.SDK_INT >= 29) runCatching { power?.currentThermalStatus ?: 0 }.getOrDefault(0) else 0
                    val rt = Runtime.getRuntime()
                    val heapMb = ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)).toInt()
                    val pssMb = if (SmartGlassDiagnostics.hasDiagnosticObservers()) {
                        runCatching {
                            val mi = Debug.MemoryInfo()
                            Debug.getMemoryInfo(mi)
                            mi.totalPss / 1024
                        }.getOrDefault(0)
                    } else 0
                    val measuredFrames = (frameCount - severeStallCount).coerceAtLeast(1)
                    val avgMs = if (frameCount > 0) totalMsAcc / measuredFrames else 0f
                    val jankPct = if (frameCount > 0) (jankCount * 100f / frameCount) else 0f

                    SmartGlassDiagnostics.publish(
                        SmartGlassTelemetry(
                            mode = mode,
                            fps = frameCount.coerceAtMost(refreshHz.toInt().coerceIn(60, 240)),
                            refreshRateHz = refreshHz.toInt().coerceIn(30, 240),
                            avgFrameMs = avgMs,
                            jankPercent = jankPct,
                            droppedInWindow = jankCount,
                            severeStalls = severeStallCount,
                            relaxRemainingSec = remainSec,
                            thermalStatus = thermal,
                            ramUsedMb = heapMb,
                            pssMb = pssMb,
                            backdropActive = backdropActive,
                            apiLevel = Build.VERSION.SDK_INT,
                            hardwareAccelerated = hwAccel,
                        )
                    )
                    windowStartMs = nowMs
                    frameCount = 0
                    jankCount = 0
                    severeStallCount = 0
                    totalMsAcc = 0f
                }
                choreographer.postFrameCallback(this)
            }
        }
        choreographer.postFrameCallback(cb)
        onDispose {
            active = false
            choreographer.removeFrameCallback(cb)
        }
    }
    return policyState.value
}
