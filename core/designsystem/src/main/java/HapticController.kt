package com.abdallahaler.admglass.design

import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * Semantic haptic events synchronized with ADM Glass liquid motion & physics.
 */
enum class LiquidHapticType {
    PRESS,
    DETENT,
    TAB_CROSS,
    BUBBLE_SPLIT,
    BUBBLE_MERGE,
    SETTLE,
    SUCCESS,
    ERROR,
}

/**
 * Pure JVM-testable rate-limiter ensuring continuous drags NEVER spam hardware haptics
 * every frame while preserving crisp semantic feedback on state transitions.
 */
class HapticThrottle(
    private val minContinuousIntervalMs: Long = 32L,
    private val minSameEventIntervalMs: Long = 24L,
) {
    private var lastAnyMs: Long = -10_000L
    private var lastEventMs: Long = -10_000L
    private var lastType: LiquidHapticType? = null

    fun shouldFire(type: LiquidHapticType, nowMs: Long, enabled: Boolean): Boolean {
        if (!enabled) return false
        val isHighPriority = type == LiquidHapticType.SUCCESS ||
            type == LiquidHapticType.ERROR ||
            type == LiquidHapticType.BUBBLE_MERGE ||
            type == LiquidHapticType.BUBBLE_SPLIT
        if (!isHighPriority && nowMs - lastAnyMs < minContinuousIntervalMs) return false
        if (type == lastType && nowMs - lastEventMs < minSameEventIntervalMs) return false
        lastAnyMs = nowMs
        lastEventMs = nowMs
        lastType = type
        return true
    }

    fun reset() {
        lastAnyMs = -10_000L
        lastEventMs = -10_000L
        lastType = null
    }
}

/**
 * Android View-backed synchronized haptic controller using platform HapticFeedbackConstants
 * (works on POCO F3 / Android 13+ with crisp linear motor impulses and zero extra permissions).
 */
@Stable
class LiquidHapticController(
    private val view: View,
    private val isEnabled: () -> Boolean,
) {
    private val throttle = HapticThrottle()

    fun trigger(type: LiquidHapticType) {
        val now = SystemClock.uptimeMillis()
        if (!throttle.shouldFire(type, now, isEnabled())) return
        val constant = when (type) {
            LiquidHapticType.PRESS -> HapticFeedbackConstants.VIRTUAL_KEY
            LiquidHapticType.DETENT -> HapticFeedbackConstants.CLOCK_TICK
            LiquidHapticType.TAB_CROSS ->
                if (Build.VERSION.SDK_INT >= 27) HapticFeedbackConstants.TEXT_HANDLE_MOVE
                else HapticFeedbackConstants.CLOCK_TICK
            LiquidHapticType.BUBBLE_SPLIT ->
                if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_START
                else HapticFeedbackConstants.CONTEXT_CLICK
            LiquidHapticType.BUBBLE_MERGE ->
                if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END
                else HapticFeedbackConstants.CONTEXT_CLICK
            LiquidHapticType.SETTLE -> HapticFeedbackConstants.CONTEXT_CLICK
            LiquidHapticType.SUCCESS ->
                if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM
                else HapticFeedbackConstants.VIRTUAL_KEY
            LiquidHapticType.ERROR ->
                if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT
                else HapticFeedbackConstants.LONG_PRESS
        }
        runCatching {
            view.performHapticFeedback(constant)
        }
    }
}

@Composable
fun rememberLiquidHaptics(): LiquidHapticController {
    val view = LocalView.current
    val physics = LocalLiquidPhysics.current
    val enabledState = androidx.compose.runtime.rememberUpdatedState(physics.hapticsEnabled)
    return remember(view) {
        LiquidHapticController(view) { enabledState.value }
    }
}
