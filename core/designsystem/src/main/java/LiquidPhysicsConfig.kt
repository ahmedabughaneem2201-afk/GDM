package com.abdallahaler.admglass.design

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Unified, user-tunable physics configuration for ADM Glass Liquid Glass effects.
 * Every field is clamped safely so spring physics and AGSL shaders stay numerically stable.
 */
@Immutable
data class LiquidPhysicsConfig(
    // Liquid Bubbles & Metaballs (AGSL SDF smooth union)
    val bubblesEnabled: Boolean = true,
    val bubbleMergeRadius: Float = 0.44f,      // 0.12f .. 0.85f (controls SDF smooth-union k)
    val bubbleElasticity: Float = 0.64f,       // 0.35f .. 0.95f (lower damping = bouncier bubbles)

    // Jelly Motion (BottomBar, Sliders, Toggles, Gel Press)
    val jellyBounce: Float = 0.62f,            // 0.35f .. 0.95f (higher = more bounce)
    val jellyStretch: Float = 1.0f,            // 0.40f .. 1.60f (velocity & directional stretch scale)

    // AGSL Turbulence & Liquid Ripples
    val turbulenceEnabled: Boolean = true,
    val turbulenceStrength: Float = 0.58f,     // 0.00f .. 1.20f
    val turbulenceDecay: Float = 1.0f,         // 0.50f .. 2.00f (higher = fades faster)
    val rippleIntensity: Float = 0.75f,        // 0.00f .. 1.40f

    // Optical Dispersion & Touch-Tracked Interactive Specular Light
    // Default 0.0f (Balanced/Clear preset): prevents unwanted rainbow bleed over cards/labels;
    // users can explicitly enable dispersion in Glass Lab / Liquid Physics.
    val chromaticDispersion: Float = 0.0f,     // 0.00f .. 1.50f
    val interactiveLightEnabled: Boolean = true,

    // Synchronized Haptics & Global Motion Speed
    val hapticsEnabled: Boolean = true,
    val motionSpeed: Float = 1.0f,             // 0.50f .. 1.60f
) {
    fun clamped(): LiquidPhysicsConfig = copy(
        bubbleMergeRadius = bubbleMergeRadius.coerceIn(0.12f, 0.85f),
        bubbleElasticity = bubbleElasticity.coerceIn(0.35f, 0.95f),
        jellyBounce = jellyBounce.coerceIn(0.35f, 0.95f),
        jellyStretch = jellyStretch.coerceIn(0.40f, 1.60f),
        turbulenceStrength = turbulenceStrength.coerceIn(0f, 1.20f),
        turbulenceDecay = turbulenceDecay.coerceIn(0.50f, 2.00f),
        rippleIntensity = rippleIntensity.coerceIn(0f, 1.40f),
        chromaticDispersion = chromaticDispersion.coerceIn(0f, 1.50f),
        motionSpeed = motionSpeed.coerceIn(0.50f, 1.60f),
    )

    /** Maps user bounce preference [0.35..0.95] to a stable Compose Spring damping ratio [0.38..0.88]. */
    fun springDamping(base: Float = 0.62f): Float {
        val bounceDelta = (jellyBounce.coerceIn(0.35f, 0.95f) - 0.62f) * 0.55f
        return (base - bounceDelta).coerceIn(0.38f, 0.90f)
    }

    /** Maps user bubble elasticity to spring damping for metaball split/merge springs. */
    fun bubbleDamping(): Float {
        val e = bubbleElasticity.coerceIn(0.35f, 0.95f)
        return (0.94f - e * 0.50f).coerceIn(0.40f, 0.86f)
    }

    /** Scales spring stiffness cleanly by [motionSpeed]. */
    fun springStiffness(base: Float): Float {
        val speed = motionSpeed.coerceIn(0.50f, 1.60f)
        return (base * speed * speed).coerceIn(110f, 1600f)
    }

    /** Scales ripple duration inversely with [turbulenceDecay] and [motionSpeed]. */
    fun rippleDurationMs(): Int {
        val rate = (turbulenceDecay.coerceIn(0.5f, 2.0f) * motionSpeed.coerceIn(0.5f, 1.6f)).coerceIn(0.4f, 2.6f)
        return (720f / rate).toInt().coerceIn(280, 1450)
    }

    companion object {
        /**
         * Polynomial Signed Distance Field smooth-union (smin) — exact mathematical equivalent
         * of the AGSL metaball shader's `smin(d1, d2, k)`.
         * When two bubbles approach within distance `k`, their zero-level set melts smoothly
         * into a single continuous liquid neck rather than two overlapping circles.
         */
        fun smoothMin(a: Float, b: Float, k: Float): Float {
            if (k <= 0.0001f) return min(a, b)
            val h = max(k - abs(a - b), 0f) / k
            return min(a, b) - h * h * k * 0.25f
        }

        /**
         * Computes physical 3D Gel Press tilt angles (rotationX, rotationY in degrees)
         * from the exact touch offset inside a surface of [width] x [height].
         * Pressing the top-left corner tilts the top-left inward and lifts bottom-right.
         */
        fun computeDirectionalTilt(
            touchX: Float,
            touchY: Float,
            width: Float,
            height: Float,
            maxDegrees: Float = 8.5f,
        ): Pair<Float, Float> {
            if (width <= 1f || height <= 1f) return 0f to 0f
            val nx = ((touchX / width) * 2f - 1f).coerceIn(-1f, 1f)
            val ny = ((touchY / height) * 2f - 1f).coerceIn(-1f, 1f)
            // Pressing bottom (ny > 0) pitches bottom inward -> negative rotationX in Compose camera space
            val rotX = (-ny * maxDegrees).coerceIn(-14f, 14f)
            val rotY = (nx * maxDegrees).coerceIn(-14f, 14f)
            return rotX to rotY
        }

        /**
         * Determines whether live AGSL ripple/turbulence shaders should run under current
         * Smart Glass budget telemetry.
         */
        fun allowActivePhysicsShader(
            config: LiquidPhysicsConfig,
            telemetry: SmartGlassTelemetry,
        ): Boolean =
            config.turbulenceEnabled &&
                (config.turbulenceStrength > 0.01f || config.rippleIntensity > 0.01f) &&
                telemetry.mode != GlassBudgetMode.LIGHTWEIGHT &&
                telemetry.mode != GlassBudgetMode.THERMAL_ECO &&
                telemetry.hardwareAccelerated
    }
}

val LocalLiquidPhysics = compositionLocalOf { LiquidPhysicsConfig() }
