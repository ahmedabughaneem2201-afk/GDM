package com.abdallahaler.admglass.design

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch

/**
 * AGSL Signed-Distance-Field (SDF) Liquid Glass Metaball shader (Android 13+ / API 33+).
 * Uses polynomial smooth-minimum union `smin(d1, d2, k)` across up to 4 bubbles so bubbles
 * genuinely melt into a continuous glass surface with meniscus Fresnel rim, RGB chromatic
 * dispersion, and live touch-tracked specular lighting.
 */
private const val METABALL_LIQUID_GLASS_AGSL = """
    uniform float2 resolution;
    uniform float2 c0;
    uniform float2 c1;
    uniform float2 c2;
    uniform float2 c3;
    uniform float4 radii;
    uniform float smoothK;
    uniform float dispersion;
    uniform float2 lightPos;
    uniform float lightStrength;
    layout(color) uniform half4 tintColor;
    layout(color) uniform half4 accentColor;

    float smin(float a, float b, float k) {
        if (k <= 0.001) return min(a, b);
        float h = max(k - abs(a - b), 0.0) / k;
        return min(a, b) - h * h * k * 0.25;
    }

    float mapSdf(float2 p) {
        float d = 1e5;
        if (radii.x > 0.5) d = length(p - c0) - radii.x;
        if (radii.y > 0.5) d = smin(d, length(p - c1) - radii.y, smoothK);
        if (radii.z > 0.5) d = smin(d, length(p - c2) - radii.z, smoothK);
        if (radii.w > 0.5) d = smin(d, length(p - c3) - radii.w, smoothK);
        return d;
    }

    half4 main(float2 coord) {
        float d = mapSdf(coord);
        if (d > 4.0) return half4(0.0);

        // Analytical SDF normal via central differences for spherical meniscus lighting
        float eps = 1.75;
        float gx = mapSdf(coord + float2(eps, 0.0)) - mapSdf(coord - float2(eps, 0.0));
        float gy = mapSdf(coord + float2(0.0, eps)) - mapSdf(coord - float2(0.0, eps));
        float2 n = normalize(float2(gx, gy) + float2(0.0001));

        // Anti-aliased droplet mask
        float mask = smoothstep(1.6, -1.6, d);

        // Meniscus thickness near the rim (0 at edge, 1 inside core)
        float edgeDepth = clamp(-d / max(radii.x * 0.55, 16.0), 0.0, 1.0);
        float fresnel = pow(1.0 - edgeDepth, 2.35);

        // Directional top-left sky specular + opposite caustic rim
        float2 topLightDir = normalize(float2(-0.62, -0.78));
        float rimSpec = pow(max(dot(n, topLightDir), 0.0), 3.2) * fresnel;
        float oppCaustic = pow(max(dot(n, -topLightDir), 0.0), 4.0) * fresnel * 0.45;

        // Touch-tracked interactive highlight
        float touchDist = length(coord - lightPos);
        float touchGlow = smoothstep(max(radii.x * 2.4, 96.0), 0.0, touchDist) * lightStrength;

        // Subtle RGB chromatic dispersion band along meniscus rim
        float disp = clamp(dispersion, 0.0, 1.5) * fresnel;
        half3 chroma = half3(
            0.22 * disp * max(n.x, 0.0),
            0.14 * disp * max(-n.y, 0.0),
            0.26 * disp * max(-n.x + 0.35, 0.0)
        );

        // Translucent liquid glass body with inner luminous tint
        half3 body = mix(tintColor.rgb, accentColor.rgb, half(0.32 + 0.25 * fresnel));
        body += chroma;
        body += half3(1.0) * half(rimSpec * 0.85 + oppCaustic * 0.42 + touchGlow * 0.38);

        // Crisp 1.5px glass rim highlight
        float rimLine = smoothstep(2.4, 0.4, abs(d + 0.8));
        body += half3(0.95, 0.98, 1.0) * half(rimLine * (0.36 + 0.45 * max(dot(n, topLightDir), 0.0)));

        float alpha = clamp((0.36 + 0.44 * fresnel + 0.20 * rimLine + touchGlow * 0.14) * mask, 0.0, 0.96);
        return half4(body * half(alpha), half(alpha));
    }
"""

/**
 * AGSL Touch-Responsive Liquid Turbulence & Ripple RenderEffect (Android 13+ / API 33+).
 * Runs ONLY while `amplitude > 0.001f`; when settled the RenderEffect is completely detached
 * so idle GPU/battery cost is strictly zero.
 */
private const val TURBULENCE_RIPPLE_AGSL = """
    uniform shader content;
    uniform float2 resolution;
    uniform float2 origin;
    uniform float progress;
    uniform float amplitude;
    uniform float turbulence;
    uniform float dispersion;

    half4 main(float2 coord) {
        if (amplitude <= 0.0005) {
            return content.eval(coord);
        }
        float2 delta = coord - origin;
        float dist = length(delta);
        float maxRadius = max(resolution.x, resolution.y) * 1.15;
        float waveFront = progress * maxRadius;

        // Concentric damped liquid ring centered at touch origin
        float band = 68.0 + progress * 90.0;
        float ringEnv = exp(-pow((dist - waveFront) / band, 2.0));
        float wave = sin((dist - waveFront) * 0.095) * ringEnv * amplitude;

        // Subtle organic 2-octave liquid turbulence inside the wake
        float wake = smoothstep(waveFront + 32.0, max(0.0, waveFront - 180.0), dist);
        float tPhase = progress * 9.5;
        float turbX = sin(coord.y * 0.032 + tPhase) * cos(coord.x * 0.024 - tPhase * 0.7);
        float turbY = cos(coord.x * 0.030 - tPhase * 0.8) * sin(coord.y * 0.026 + tPhase * 0.6);
        float2 turbOffset = float2(turbX, turbY) * turbulence * amplitude * wake * 0.55;

        float2 dir = delta / max(dist, 1.0);
        float2 dispVec = dir * (wave * 18.0) + turbOffset;

        // Micro RGB chromatic dispersion along wave crest
        float chromaShift = dispersion * abs(wave) * 4.2;
        float2 samplePos = clamp(coord + dispVec, float2(0.0), resolution);
        if (chromaShift > 0.25) {
            float2 rPos = clamp(samplePos + dir * chromaShift, float2(0.0), resolution);
            float2 bPos = clamp(samplePos - dir * chromaShift, float2(0.0), resolution);
            half4 r = content.eval(rPos);
            half4 g = content.eval(samplePos);
            half4 b = content.eval(bPos);
            half crestGlow = half(clamp(ringEnv * amplitude * 0.10, 0.0, 0.14));
            return half4(
                min(r.r + crestGlow, half(1.0)),
                min(g.g + crestGlow, half(1.0)),
                min(b.b + crestGlow, half(1.0)),
                g.a
            );
        }
        return content.eval(samplePos);
    }
"""

@Immutable
data class LiquidBubbleNode(
    val center: Offset,
    val radius: Float,
)

/**
 * Renders up to 4 truly merging/splitting Liquid Glass metaball bubbles via AGSL SDF `smin`
 * on Android 13+ (API 33+) with clean Canvas glass fallback on API <33.
 */
@Composable
fun LiquidMetaballCanvas(
    bubbles: List<LiquidBubbleNode>,
    tintColor: Color,
    accentColor: Color,
    modifier: Modifier = Modifier,
    mergeRadiusPx: Float = 44f,
    dispersion: Float = 0.8f,
    lightPos: Offset = Offset.Zero,
    lightStrength: Float = 0f,
) {
    val shader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(METABALL_LIQUID_GLASS_AGSL) }.getOrNull()
        } else null
    }
    val brush = remember(shader) { shader?.let { ShaderBrush(it) } }

    Canvas(modifier = modifier) {
        if (bubbles.isEmpty() || size.width <= 1f || size.height <= 1f) return@Canvas
        val b0 = bubbles.getOrNull(0)
        val b1 = bubbles.getOrNull(1)
        val b2 = bubbles.getOrNull(2)
        val b3 = bubbles.getOrNull(3)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null && brush != null) {
            shader.setFloatUniform("resolution", size.width, size.height)
            shader.setFloatUniform("c0", b0?.center?.x ?: -9999f, b0?.center?.y ?: -9999f)
            shader.setFloatUniform("c1", b1?.center?.x ?: -9999f, b1?.center?.y ?: -9999f)
            shader.setFloatUniform("c2", b2?.center?.x ?: -9999f, b2?.center?.y ?: -9999f)
            shader.setFloatUniform("c3", b3?.center?.x ?: -9999f, b3?.center?.y ?: -9999f)
            shader.setFloatUniform(
                "radii",
                b0?.radius ?: 0f,
                b1?.radius ?: 0f,
                b2?.radius ?: 0f,
                b3?.radius ?: 0f,
            )
            shader.setFloatUniform("smoothK", mergeRadiusPx.coerceIn(0f, 140f))
            shader.setFloatUniform("dispersion", dispersion.coerceIn(0f, 1.5f))
            shader.setFloatUniform("lightPos", lightPos.x, lightPos.y)
            shader.setFloatUniform("lightStrength", lightStrength.coerceIn(0f, 1.2f))
            shader.setColorUniform("tintColor", tintColor.toArgb())
            shader.setColorUniform("accentColor", accentColor.toArgb())
            drawRect(brush = brush)
        } else {
            // Graceful fallback for API 26-32: translucent glass spheres with Fresnel rim
            bubbles.forEach { node ->
                if (node.radius > 1f) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.55f),
                                tintColor.copy(alpha = 0.45f),
                            ),
                            center = node.center,
                            radius = node.radius,
                        ),
                        radius = node.radius,
                        center = node.center,
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.55f),
                        radius = node.radius,
                        center = node.center,
                        style = Stroke(width = 2.2f),
                    )
                }
            }
        }
    }
}

/**
 * State holder for triggering one-shot decaying AGSL Turbulence & Liquid Ripples.
 */
@Stable
class LiquidRippleState {
    var origin by mutableStateOf(Offset.Zero)
        private set
    val progress = Animatable(1f)
    val amplitude = Animatable(0f)

    val isActive: Boolean
        get() = amplitude.value > 0.001f

    suspend fun trigger(
        at: Offset,
        intensity: Float,
        durationMs: Int,
    ) {
        origin = at
        progress.snapTo(0f)
        amplitude.snapTo(intensity.coerceIn(0f, 1.5f))
        kotlinx.coroutines.coroutineScope {
            launch {
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = durationMs, easing = LinearEasing),
                )
            }
            launch {
                amplitude.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = durationMs, easing = LinearEasing),
                )
            }
        }
        amplitude.snapTo(0f)
    }
}

@Composable
fun rememberLiquidRippleState(): LiquidRippleState = remember { LiquidRippleState() }

/**
 * Attaches an Android 13+ AGSL Turbulence & Liquid Ripple RenderEffect that activates ONLY
 * while a touch ripple is propagating and detaches completely when amplitude reaches 0.
 * Never distorts foreground text when applied to background/glass layers.
 */
fun Modifier.liquidTurbulenceRipple(
    state: LiquidRippleState? = null,
    captureTouch: Boolean = true,
): Modifier = composed {
    val physics = LocalLiquidPhysics.current
    val policy = LocalGlassRenderPolicy.current
    val family = LocalDesignFamily.current
    val reduceMotion = AppMotion.shouldReduceMotion()
    val allowed = !reduceMotion &&
        family.usesBackdrop &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        LiquidPhysicsConfig.allowActivePhysicsShader(
            physics,
            SmartGlassTelemetry(mode = policy.mode, hardwareAccelerated = policy.hardwareAccelerated),
        )

    val rippleState = state ?: rememberLiquidRippleState()
    val scope = rememberCoroutineScope()
    val shader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(TURBULENCE_RIPPLE_AGSL) }.getOrNull()
        } else null
    }

    val touchMod = if (captureTouch && allowed) {
        Modifier.pointerInput(physics.rippleIntensity, physics.turbulenceDecay, physics.motionSpeed) {
            while (true) {
                awaitPointerEventScope {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val strength = physics.rippleIntensity
                    val duration = physics.rippleDurationMs()
                    if (strength > 0.01f) {
                        scope.launch { rippleState.trigger(down.position, strength, duration) }
                    }
                }
            }
        }
    } else Modifier

    val effectMod = if (allowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
        Modifier.graphicsLayer {
            val amp = rippleState.amplitude.value
            if (amp > 0.001f && size.width > 1f && size.height > 1f) {
                shader.setFloatUniform("resolution", size.width, size.height)
                shader.setFloatUniform("origin", rippleState.origin.x, rippleState.origin.y)
                shader.setFloatUniform("progress", rippleState.progress.value)
                shader.setFloatUniform("amplitude", amp)
                shader.setFloatUniform("turbulence", physics.turbulenceStrength * 14f)
                shader.setFloatUniform("dispersion", physics.chromaticDispersion)
                renderEffect = AndroidRenderEffect
                    .createRuntimeShaderEffect(shader, "content")
                    .asComposeRenderEffect()
            } else {
                // Strictly detach RenderEffect at rest for zero idle GPU/battery drain.
                renderEffect = null
            }
        }
    } else Modifier

    this.then(touchMod).then(effectMod)
}
