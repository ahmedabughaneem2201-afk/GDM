package com.abdallahaler.admglass.design

import org.junit.Assert.*
import org.junit.Test

class LiquidPhysicsTest {

    @Test
    fun smoothMin_mergesBubblesContinuouslyAndNeverExceedsHardMin() {
        val a = 10f
        val b = 12f
        val hardMin = minOf(a, b)
        val merged = LiquidPhysicsConfig.smoothMin(a, b, k = 20f)
        // Smooth union must produce a smaller (more interior) distance than hard min inside blending radius k
        assertTrue("Expected smoothMin ($merged) < hardMin ($hardMin)", merged < hardMin)
        // When k == 0, smoothMin reduces exactly to min(a, b)
        assertEquals(hardMin, LiquidPhysicsConfig.smoothMin(a, b, k = 0f), 0.0001f)
        // When separated far beyond k, smoothMin equals hard min
        assertEquals(5f, LiquidPhysicsConfig.smoothMin(5f, 100f, k = 20f), 0.0001f)
    }

    @Test
    fun directionalGelTilt_respondsToExactTouchQuadrant() {
        val w = 200f
        val h = 100f
        // Center touch produces ~0 tilt
        val (cx, cy) = LiquidPhysicsConfig.computeDirectionalTilt(100f, 50f, w, h, 8f)
        assertEquals(0f, cx, 0.01f)
        assertEquals(0f, cy, 0.01f)

        // Top-left touch (x=0, y=0): ny = -1 -> +rotX, nx = -1 -> -rotY
        val (tlX, tlY) = LiquidPhysicsConfig.computeDirectionalTilt(0f, 0f, w, h, 8f)
        assertTrue("Top touch should pitch positively on X: $tlX", tlX > 5f)
        assertTrue("Left touch should pitch negatively on Y: $tlY", tlY < -5f)

        // Bottom-right touch (x=200, y=100): ny = +1 -> -rotX, nx = +1 -> +rotY
        val (brX, brY) = LiquidPhysicsConfig.computeDirectionalTilt(200f, 100f, w, h, 8f)
        assertTrue("Bottom touch should pitch negatively on X: $brX", brX < -5f)
        assertTrue("Right touch should pitch positively on Y: $brY", brY > 5f)
    }

    @Test
    fun physicsConfig_clampsExtremeInputsAndStaysStable() {
        val wild = LiquidPhysicsConfig(
            bubbleMergeRadius = 99f,
            bubbleElasticity = -5f,
            jellyBounce = 5f,
            jellyStretch = 0.01f,
            turbulenceStrength = 10f,
            turbulenceDecay = 0.01f,
            rippleIntensity = -2f,
            chromaticDispersion = 9f,
            motionSpeed = 10f,
        ).clamped()

        assertEquals(0.85f, wild.bubbleMergeRadius, 0.001f)
        assertEquals(0.35f, wild.bubbleElasticity, 0.001f)
        assertEquals(0.95f, wild.jellyBounce, 0.001f)
        assertEquals(0.40f, wild.jellyStretch, 0.001f)
        assertEquals(1.20f, wild.turbulenceStrength, 0.001f)
        assertEquals(0.50f, wild.turbulenceDecay, 0.001f)
        assertEquals(0.0f, wild.rippleIntensity, 0.001f)
        assertEquals(1.50f, wild.chromaticDispersion, 0.001f)
        assertEquals(1.60f, wild.motionSpeed, 0.001f)

        // Spring damping must never drop into unstable oscillation (< 0.35)
        assertTrue(wild.springDamping() >= 0.38f)
        assertTrue(wild.bubbleDamping() >= 0.40f)
        assertTrue(wild.rippleDurationMs() in 280..1450)
    }

    @Test
    fun hapticThrottle_blocksPerFrameSpamButAllowsDistinctTransitions() {
        val throttle = HapticThrottle(minContinuousIntervalMs = 32L, minSameEventIntervalMs = 24L)
        // Disabled -> never fires
        assertFalse(throttle.shouldFire(LiquidHapticType.PRESS, 100L, enabled = false))

        // First drag tick fires
        assertTrue(throttle.shouldFire(LiquidHapticType.DETENT, 100L, enabled = true))
        // Next frame (+16ms) is suppressed (no per-frame buzz!)
        assertFalse(throttle.shouldFire(LiquidHapticType.DETENT, 116L, enabled = true))
        // After interval (+40ms) fires again
        assertTrue(throttle.shouldFire(LiquidHapticType.DETENT, 140L, enabled = true))

        // Distinct high-priority transition (BUBBLE_MERGE) fires immediately after a detent
        assertTrue(throttle.shouldFire(LiquidHapticType.BUBBLE_MERGE, 148L, enabled = true))
        // Duplicate same-event within 10ms still suppressed
        assertFalse(throttle.shouldFire(LiquidHapticType.BUBBLE_MERGE, 155L, enabled = true))
    }

    @Test
    fun smartGlassBudget_disablesPhysicsShadersInEcoAndLightweightModes() {
        val cfg = LiquidPhysicsConfig()
        assertTrue(LiquidPhysicsConfig.allowActivePhysicsShader(cfg, SmartGlassTelemetry(mode = GlassBudgetMode.FULL, hardwareAccelerated = true)))
        assertTrue(LiquidPhysicsConfig.allowActivePhysicsShader(cfg, SmartGlassTelemetry(mode = GlassBudgetMode.RELAXED_8S, hardwareAccelerated = true)))
        assertFalse(LiquidPhysicsConfig.allowActivePhysicsShader(cfg, SmartGlassTelemetry(mode = GlassBudgetMode.THERMAL_ECO, hardwareAccelerated = true)))
        assertFalse(LiquidPhysicsConfig.allowActivePhysicsShader(cfg, SmartGlassTelemetry(mode = GlassBudgetMode.LIGHTWEIGHT, hardwareAccelerated = true)))
        assertFalse(LiquidPhysicsConfig.allowActivePhysicsShader(cfg.copy(turbulenceEnabled = false), SmartGlassTelemetry(mode = GlassBudgetMode.FULL, hardwareAccelerated = true)))
    }
}
