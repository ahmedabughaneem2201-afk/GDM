package com.abdallahaler.admglass.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Dual-layer backdrop container for authentic Liquid Glass:
 * - [bgLayer]: ambient luminous aurora backdrop refracted by cards.
 * - [contentLayer]: live scrolling screen content refracted by floating nav bar & FABs.
 */
@Immutable
data class GlassLayers(
    val bgLayer: Backdrop?,
    val contentLayer: Backdrop?,
)

/**
 * True physical Gel Press + Touch-Tracked Interactive Specular Light modifier.
 * Strictly clips its specular highlight inside [clipShape] (using `drawOutline`) so circular and
 * capsule Liquid Glass buttons NEVER produce a square highlight box on tap or long-press.
 */
fun Modifier.gelPress(
    enabled: Boolean = true,
    scaleOnPress: Float = 0.96f,
    maxTiltDegrees: Float = 9.0f,
    hapticOnPress: Boolean = true,
    clipShape: Shape? = null,
    onTouchDown: ((Offset) -> Unit)? = null,
): Modifier = composed {
    val reduceMotion = AppMotion.shouldReduceMotion()
    if (!enabled || reduceMotion) return@composed this

    val physics = LocalLiquidPhysics.current
    val haptics = rememberLiquidHaptics()
    val scope = rememberCoroutineScope()
    val currentOnTouchDown by rememberUpdatedState(onTouchDown)

    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var touchPos by remember { mutableStateOf(Offset.Zero) }

    val pressAnim = remember { Animatable(0f) }
    val rotXAnim = remember { Animatable(0f) }
    val rotYAnim = remember { Animatable(0f) }
    val shiftXAnim = remember { Animatable(0f) }
    val shiftYAnim = remember { Animatable(0f) }

    val pressSpring = spring<Float>(
        dampingRatio = physics.springDamping(0.68f),
        stiffness = physics.springStiffness(Spring.StiffnessMedium),
    )
    val releaseSpring = spring<Float>(
        dampingRatio = physics.springDamping(Spring.DampingRatioMediumBouncy),
        stiffness = physics.springStiffness(Spring.StiffnessMediumLow),
    )

    this
        .onSizeChanged { boxSize = it }
        .graphicsLayer {
            val p = pressAnim.value
            if (p > 0.0005f || abs(rotXAnim.value) > 0.01f || abs(rotYAnim.value) > 0.01f) {
                val stretchBias = physics.jellyStretch
                val delta = (scaleOnPress - 1f) * p * stretchBias.coerceIn(0.6f, 1.45f)
                val nx = if (boxSize.width > 0) ((touchPos.x / boxSize.width) * 2f - 1f).coerceIn(-1f, 1f) else 0f
                val ny = if (boxSize.height > 0) ((touchPos.y / boxSize.height) * 2f - 1f).coerceIn(-1f, 1f) else 0f
                val asymX = 1f + delta + (abs(ny) - abs(nx)) * 0.025f * p * stretchBias
                val asymY = 1f + delta + (abs(nx) - abs(ny)) * 0.025f * p * stretchBias
                scaleX = asymX.coerceIn(0.84f, 1.24f)
                scaleY = asymY.coerceIn(0.84f, 1.24f)
                rotationX = rotXAnim.value
                rotationY = rotYAnim.value
                translationX = shiftXAnim.value
                translationY = shiftYAnim.value
                cameraDistance = 12f * density
            }
        }
        .drawWithContent {
            drawContent()
            val p = pressAnim.value
            if (physics.interactiveLightEnabled && p > 0.005f && size.width > 1f && size.height > 1f) {
                val center = Offset(
                    touchPos.x.coerceIn(0f, size.width),
                    touchPos.y.coerceIn(0f, size.height),
                )
                val radius = (size.maxDimension * 0.92f).coerceAtLeast(48f)
                val brush = Brush.radialGradient(
                    0.0f to Color.White.copy(alpha = 0.24f * p),
                    0.45f to Color.White.copy(alpha = 0.09f * p),
                    1.0f to Color.Transparent,
                    center = center,
                    radius = radius,
                )
                if (clipShape != null) {
                    drawOutline(
                        outline = clipShape.createOutline(size, layoutDirection, this),
                        brush = brush,
                        blendMode = BlendMode.Plus,
                    )
                } else {
                    drawRect(brush = brush, blendMode = BlendMode.Plus)
                }
            }
        }
        .pointerInput(enabled, maxTiltDegrees, hapticOnPress, physics.jellyBounce, physics.jellyStretch, physics.motionSpeed) {
            while (true) {
                awaitPointerEventScope {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    touchPos = down.position
                    currentOnTouchDown?.invoke(down.position)
                    if (hapticOnPress) haptics.trigger(LiquidHapticType.PRESS)

                    val (targetRotX, targetRotY) = LiquidPhysicsConfig.computeDirectionalTilt(
                        touchX = down.position.x,
                        touchY = down.position.y,
                        width = boxSize.width.toFloat(),
                        height = boxSize.height.toFloat(),
                        maxDegrees = maxTiltDegrees * physics.jellyStretch.coerceIn(0.5f, 1.4f),
                    )
                    val nx = if (boxSize.width > 0) ((down.position.x / boxSize.width) * 2f - 1f).coerceIn(-1f, 1f) else 0f
                    val ny = if (boxSize.height > 0) ((down.position.y / boxSize.height) * 2f - 1f).coerceIn(-1f, 1f) else 0f

                    scope.launch {
                        launch { pressAnim.animateTo(1f, pressSpring) }
                        launch { rotXAnim.animateTo(targetRotX, pressSpring) }
                        launch { rotYAnim.animateTo(targetRotY, pressSpring) }
                        launch { shiftXAnim.animateTo(nx * 4.5f * physics.jellyStretch, pressSpring) }
                        launch { shiftYAnim.animateTo(ny * 4.5f * physics.jellyStretch, pressSpring) }
                    }

                    // Track finger motion gently while pressed so specular light & gel tilt follow the finger
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val active = event.changes.firstOrNull { it.id == down.id }
                        if (active == null || !active.pressed) break
                        touchPos = active.position
                        val (dragRotX, dragRotY) = LiquidPhysicsConfig.computeDirectionalTilt(
                            touchX = active.position.x,
                            touchY = active.position.y,
                            width = boxSize.width.toFloat(),
                            height = boxSize.height.toFloat(),
                            maxDegrees = maxTiltDegrees * physics.jellyStretch.coerceIn(0.5f, 1.4f),
                        )
                        scope.launch {
                            rotXAnim.snapTo(dragRotX)
                            rotYAnim.snapTo(dragRotY)
                        }
                    }

                    if (hapticOnPress) haptics.trigger(LiquidHapticType.SETTLE)
                    scope.launch {
                        launch { pressAnim.animateTo(0f, releaseSpring) }
                        launch { rotXAnim.animateTo(0f, releaseSpring) }
                        launch { rotYAnim.animateTo(0f, releaseSpring) }
                        launch { shiftXAnim.animateTo(0f, releaseSpring) }
                        launch { shiftYAnim.animateTo(0f, releaseSpring) }
                    }
                }
            }
        }
}

/**
 * Apple-inspired elastic press modifier — backed by physical [gelPress] with strict shape clipping.
 */
fun Modifier.elasticPress(
    enabled: Boolean = true,
    pressedScale: Float = 0.95f,
    hapticOnPress: Boolean = false,
    clipShape: Shape? = CircleShape,
): Modifier = gelPress(
    enabled = enabled,
    scaleOnPress = pressedScale,
    maxTiltDegrees = 7.5f,
    hapticOnPress = hapticOnPress,
    clipShape = clipShape,
)

/**
 * Staggered spring entrance for stacked Liquid Glass cards.
 */
fun Modifier.staggeredGlassEnter(index: Int): Modifier = composed {
    val reduceMotion = AppMotion.shouldReduceMotion()
    if (reduceMotion) return@composed this
    val physics = LocalLiquidPhysics.current
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay((index.coerceIn(0, 6) * 38L))
        progress.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = physics.springDamping(0.76f),
                stiffness = physics.springStiffness(Spring.StiffnessMediumLow),
            ),
        )
    }
    val p = progress.value
    this.graphicsLayer {
        alpha = p.coerceIn(0f, 1f)
        val scale = 0.94f + 0.06f * p
        scaleX = scale
        scaleY = scale
        translationY = (1f - p) * 26f
    }
}

/**
 * Tactile spring pop for interactive checkboxes, filter chips, and selection toggles.
 */
fun Modifier.springPopSelection(selected: Boolean): Modifier = composed {
    val reduceMotion = AppMotion.shouldReduceMotion()
    if (reduceMotion) return@composed this
    val physics = LocalLiquidPhysics.current
    val scale = remember { Animatable(1f) }
    LaunchedEffect(selected) {
        if (selected) {
            scale.animateTo(
                1.09f,
                spring(
                    dampingRatio = physics.springDamping(0.55f),
                    stiffness = physics.springStiffness(Spring.StiffnessHigh),
                ),
            )
            scale.animateTo(
                1f,
                spring(
                    dampingRatio = physics.springDamping(Spring.DampingRatioMediumBouncy),
                    stiffness = physics.springStiffness(Spring.StiffnessMedium),
                ),
            )
        }
    }
    this.graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/**
 * iOS 26 Glass Bloom modifier — circular glass buttons inflate outward on touch-down
 * WITH directional gel tilt, circularly clipped specular highlight, and synchronized haptics.
 */
fun Modifier.glassBloomPress(
    enabled: Boolean = true,
    bloomScale: Float = 1.10f,
    hapticOnPress: Boolean = true,
    clipShape: Shape = CircleShape,
): Modifier = gelPress(
    enabled = enabled,
    scaleOnPress = bloomScale,
    maxTiltDegrees = 9.0f,
    hapticOnPress = hapticOnPress,
    clipShape = clipShape,
)
