package com.abdallahaler.admglass.design

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.*
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.highlight.Highlight
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Shared ambient background ripple state so foreground buttons/gestures can emit liquid ripples
 * into the aurora backdrop without ever distorting readable text or cards.
 */
val LocalSceneRipple = compositionLocalOf<LiquidRippleState?> { null }

/**
 * Authentic dual-layer Liquid Glass Scene:
 * 1. Luminous aurora orbs in [bgLayer] (with zero-idle AGSL turbulence ripple support) so cards
 *    visibly refract & disperse chroma.
 * 2. Live scrolling [content] captured into [contentLayer] so floating [overlay]
 *    (LiquidBottomBar, LiquidBubbleFabCluster, floating buttons) genuinely refracts scrolling cards.
 */
@Composable
fun Scene(
    lightweight: Boolean,
    blur: Float,
    amoled: Boolean = false,
    opacity: Float = GlassPreset.BALANCED.opacity,
    refractionHeight: Float = GlassPreset.BALANCED.refractionHeight,
    refractionAmount: Float = GlassPreset.BALANCED.refractionAmount,
    smartBudget: Boolean = true,
    designFamily: DesignFamily = DesignFamily.LIQUID_GLASS,
    physics: LiquidPhysicsConfig = LiquidPhysicsConfig(),
    suspendRipple: Boolean = false,
    overlay: @Composable BoxScope.(Backdrop?) -> Unit = {},
    content: @Composable (Backdrop?) -> Unit,
) {
    val safePhysics = remember(physics) { physics.clamped() }
    val policy = rememberGlassRenderPolicy(
        lightweight = lightweight,
        usesBackdrop = designFamily.usesBackdrop,
        smartBudgetEnabled = smartBudget,
    )
    val enabled = policy.backdropActive
    // Physically skip rememberLayerBackdrop allocation in non-glass DesignFamily modes!
    val bgLayer = if (enabled) rememberLayerBackdrop() else null
    val contentLayer = if (enabled) rememberLayerBackdrop() else null
    val sceneRipple = rememberLiquidRippleState()
    val colors = MaterialTheme.colorScheme
    val optics = LocalOptics.current.copy(
        opacity = opacity.coerceIn(0.15f, 0.85f),
        blur = (blur * policy.blurScale).coerceIn(0f, 32f),
        refractionHeight = (refractionHeight * policy.refractionScale).coerceIn(0f, 2.2f),
        refractionAmount = (refractionAmount * policy.refractionScale).coerceIn(0f, 2.5f),
        chromaticAberration = safePhysics.chromaticDispersion > 0.05f,
        adaptiveScene = enabled && policy.mode == GlassBudgetMode.FULL,
    )
    val usePureBlack = amoled || designFamily == DesignFamily.AMOLED_PERFORMANCE

    CompositionLocalProvider(
        LocalOptics provides optics,
        LocalDesignFamily provides designFamily,
        LocalLiquidPhysics provides safePhysics,
        LocalGlassEconomy provides !enabled,
        LocalGlassRenderPolicy provides policy,
        LocalSceneRipple provides sceneRipple,
    ) {
        Box(Modifier.fillMaxSize().background(if (usePureBlack) Color.Black else colors.background)) {
            Box(
                Modifier.matchParentSize()
                    .then(if (contentLayer == null) Modifier else Modifier.layerBackdrop(contentLayer))
            ) {
                if (designFamily.usesBackdrop) {
                    // Ambient aurora backdrop captured by bgLayer for Liquid Glass refraction.
                    // AGSL turbulence ripple runs ONLY on this ambient layer and is suspended when
                    // Browser Safe Rendering is active so WebView is never wrapped in shader ripples.
                    Box(
                        Modifier.matchParentSize()
                            .then(
                                if (!suspendRipple) Modifier.liquidTurbulenceRipple(state = sceneRipple, captureTouch = false)
                                else Modifier
                            )
                            .then(if (bgLayer == null) Modifier else Modifier.layerBackdrop(bgLayer))
                            .background(
                                Brush.linearGradient(
                                    if (usePureBlack) listOf(Color(0xFF040B14), Color.Black, Color(0xFF050D12))
                                    else listOf(
                                        colors.primaryContainer.copy(alpha = 0.55f),
                                        colors.background,
                                        colors.tertiaryContainer.copy(alpha = 0.45f),
                                    )
                                )
                            )
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val alphaScale = if (usePureBlack) 0.35f else 0.55f
                            drawCircle(
                                brush = Brush.radialGradient(
                                    listOf(colors.primary.copy(alpha = 0.42f * alphaScale), Color.Transparent),
                                    center = Offset(size.width * 0.18f, size.height * 0.14f),
                                    radius = size.width * 0.65f,
                                ),
                                center = Offset(size.width * 0.18f, size.height * 0.14f),
                                radius = size.width * 0.65f,
                            )
                            drawCircle(
                                brush = Brush.radialGradient(
                                    listOf(colors.tertiary.copy(alpha = 0.36f * alphaScale), Color.Transparent),
                                    center = Offset(size.width * 0.85f, size.height * 0.48f),
                                    radius = size.width * 0.6f,
                                ),
                                center = Offset(size.width * 0.85f, size.height * 0.48f),
                                radius = size.width * 0.6f,
                            )
                            drawCircle(
                                brush = Brush.radialGradient(
                                    listOf(colors.secondary.copy(alpha = 0.34f * alphaScale), Color.Transparent),
                                    center = Offset(size.width * 0.3f, size.height * 0.86f),
                                    radius = size.width * 0.58f,
                                ),
                                center = Offset(size.width * 0.3f, size.height * 0.86f),
                                radius = size.width * 0.58f,
                            )
                        }
                    }
                }

                content(bgLayer)
            }

            // Floating overlays (Bottom bar, Metaball FAB cluster, Mini-Pill) refract contentLayer only in Liquid Glass!
            overlay(contentLayer ?: bgLayer)
        }
    }
}

/**
 * Unified Optical Shape & Compositing Primitive (P0 Clipping Fix):
 *
 * Bytecode analysis of Kyant Backdrop 2.0.1 (`DrawBackdropNode.draw`) proved that `onDrawSurface`
 * executes directly on the unclipped `ContentDrawScope` after `drawBackdropLayer`. Calling
 * `drawRect(...)` without explicit `.clip(shape)` and `drawShapeTint(shape, ...)` paints an
 * unclipped rectangular tint box outside rounded corners / capsules (causing the gray rectangle
 * around MiniPill and rounded cards).
 *
 * Contract enforced here:
 * 1. Soft drop shadow (`outsideShadow`) is drawn strictly OUTSIDE [shape] via `ClipOp.Difference`
 *    so it is never clipped harshly.
 * 2. Optical backdrop surface is explicitly clipped with `.clip(shape)` AND tints strictly inside
 *    [shape] via `drawShapeTint(shape, ...)` (zero rectangular bleed at rest or during animations).
 * 3. Sharp foreground content is rendered cleanly inside the clipped container above the optics.
 */
@Composable
fun OpticalGlassSurface(
    source: Backdrop?,
    shape: Shape,
    baseColor: Color,
    modifier: Modifier = Modifier,
    shadowRadius: Dp = 10.dp,
    shadowAlpha: Float = 0.18f,
    blurDp: Dp = 16.dp,
    refractionHeightDp: Dp = 14.dp,
    refractionAmountDp: Dp = 20.dp,
    rimStrength: Float? = null,
    highlightStyle: Highlight = Highlight.Ambient,
    selectiveBackdrop: Boolean = false,
    isolationStage: OpticalIsolationStage = OpticalIsolationStage.STAGE_9_FULL_COMBINED,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val optics = LocalOptics.current
    val policy = LocalGlassRenderPolicy.current
    val family = LocalDesignFamily.current
    val effectiveRim = rimStrength ?: family.rimStrength

    val allowBackdropByPolicy = family.usesBackdrop && source != null && !selectiveBackdrop && policy.allowCardBackdrop
    val useBackdrop = allowBackdropByPolicy && isolationStage != OpticalIsolationStage.STAGE_1_SHAPE_ONLY
    val applyShadow = shadowRadius > 0.dp && shadowAlpha > 0f &&
        (isolationStage == OpticalIsolationStage.STAGE_7_RIM_SHADOW ||
            isolationStage == OpticalIsolationStage.STAGE_8_MOTION_SCALE ||
            isolationStage == OpticalIsolationStage.STAGE_9_FULL_COMBINED)
    val applyRim = effectiveRim > 0.01f &&
        (isolationStage == OpticalIsolationStage.STAGE_7_RIM_SHADOW ||
            isolationStage == OpticalIsolationStage.STAGE_8_MOTION_SCALE ||
            isolationStage == OpticalIsolationStage.STAGE_9_FULL_COMBINED)

    val stageOptics = when (isolationStage) {
        OpticalIsolationStage.STAGE_1_SHAPE_ONLY -> optics
        OpticalIsolationStage.STAGE_2_BACKDROP_RAW -> optics.copy(
            blur = 0f, refractionHeight = 0f, refractionAmount = 0f,
            vibrancy = false, chromaticAberration = false, adaptiveScene = false,
        )
        OpticalIsolationStage.STAGE_3_BLUR_ONLY -> optics.copy(
            refractionHeight = 0f, refractionAmount = 0f,
            vibrancy = false, chromaticAberration = false, adaptiveScene = false,
        )
        OpticalIsolationStage.STAGE_4_LENS_NO_CHROMA -> optics.copy(
            blur = 0f, vibrancy = false, chromaticAberration = false, adaptiveScene = false,
        )
        OpticalIsolationStage.STAGE_5_VIBRANCY_COLOR -> optics.copy(
            adaptiveScene = false,
        )
        OpticalIsolationStage.STAGE_6_ADAPTIVE_SCENE,
        OpticalIsolationStage.STAGE_7_RIM_SHADOW,
        OpticalIsolationStage.STAGE_8_MOTION_SCALE,
        OpticalIsolationStage.STAGE_9_FULL_COMBINED -> optics
    }

    val outerMod = if (useBackdrop && applyShadow) {
        modifier.outsideShadow(shape, radius = shadowRadius, color = Color.Black.copy(alpha = shadowAlpha))
    } else {
        modifier
    }

    val surfaceMod = if (!useBackdrop) {
        val fillAlpha = if (family.usesBackdrop) (optics.opacity + 0.36f).coerceIn(0.60f, 0.90f) else 1f
        outerMod
            .clip(shape)
            .background(baseColor.copy(alpha = fillAlpha), shape)
            .then(
                if (applyRim) Modifier.connectedGlassRim(shape, joinedAtTop = false, strength = effectiveRim * 0.72f)
                else Modifier
            )
    } else {
        outerMod
            .clip(shape)
            .drawBackdrop(
                backdrop = source!!,
                shape = { shape },
                effects = {
                    liquidGlassEffects(
                        settings = stageOptics,
                        blurRadius = blurDp.toPx(),
                        refractionHeight = refractionHeightDp.toPx(),
                        refractionAmount = refractionAmountDp.toPx(),
                        vibrant = isolationStage.index >= OpticalIsolationStage.STAGE_5_VIBRANCY_COLOR.index,
                        refractionEnabled = isolationStage.index >= OpticalIsolationStage.STAGE_4_LENS_NO_CHROMA.index,
                    )
                },
                highlight = {
                    if (applyRim) stageOptics.highlight(highlightStyle) else null
                },
                onDrawSurface = {
                    // CRITICAL: Paint tint strictly inside [shape], NEVER an unclipped drawRect!
                    drawShapeTint(shape, stageOptics.surfaceColor(baseColor))
                },
            )
            .then(
                if (applyRim) Modifier.connectedGlassRim(shape, joinedAtTop = false, strength = effectiveRim)
                else Modifier
            )
    }

    Box(modifier = surfaceMod, contentAlignment = contentAlignment, content = content)
}

@Composable
fun GlassCard(
    source: Backdrop?,
    modifier: Modifier = Modifier,
    shape: Shape? = null,
    padding: Dp = 16.dp,
    selectiveBackdrop: Boolean = false,
    isolationStage: OpticalIsolationStage = OpticalIsolationStage.STAGE_9_FULL_COMBINED,
    content: @Composable ColumnScope.() -> Unit,
) {
    val family = LocalDesignFamily.current
    val effectiveShape = shape ?: RoundedCornerShape(family.cardCornerDp.dp)
    val base = when (family) {
        DesignFamily.AMOLED_PERFORMANCE -> Color(0xFF0A0C10)
        DesignFamily.MATERIAL_EXPRESSIVE -> MaterialTheme.colorScheme.surfaceContainerHigh
        DesignFamily.CUPERTINO_CLASSIC -> MaterialTheme.colorScheme.surfaceContainerLow
        DesignFamily.LIQUID_GLASS -> MaterialTheme.colorScheme.surfaceContainer
    }
    OpticalGlassSurface(
        source = source,
        shape = effectiveShape,
        baseColor = base,
        modifier = modifier,
        shadowRadius = 10.dp,
        shadowAlpha = 0.18f,
        blurDp = 16.dp,
        refractionHeightDp = 14.dp,
        refractionAmountDp = 20.dp,
        selectiveBackdrop = selectiveBackdrop,
        isolationStage = isolationStage,
    ) {
        Column(Modifier.padding(padding), content = content)
    }
}

@Composable
fun GlassButton(
    source: Backdrop?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = CircleShape
    val optics = LocalOptics.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val effectiveTint = if (enabled) tint else MaterialTheme.colorScheme.surfaceVariant
    val effectiveContent = if (enabled) contentColor else MaterialTheme.colorScheme.onSurfaceVariant
    val glassBg = if (source == null) {
        Modifier
            .clip(shape)
            .background(effectiveTint.copy(alpha = if (pressed) 0.96f else 0.88f), shape)
            .connectedGlassRim(shape, joinedAtTop = false, strength = if (pressed) 0.85f else 0.5f)
    } else {
        Modifier
            .clip(shape)
            .drawBackdrop(
                backdrop = source,
                shape = { shape },
                effects = { liquidGlassEffects(optics, 12.dp.toPx(), 10.dp.toPx(), 12.dp.toPx(), true) },
                highlight = { optics.highlight(Highlight.Default) },
                onDrawSurface = { drawCapsuleTint(optics.surfaceColor(effectiveTint)) },
            )
            .connectedGlassRim(shape, joinedAtTop = false, strength = if (pressed) 1f else 0.85f)
    }
    CompositionLocalProvider(LocalContentColor provides effectiveContent) {
        Row(
            modifier
                .defaultMinSize(minHeight = 44.dp)
                .gelPress(enabled = enabled, scaleOnPress = 0.96f, maxTiltDegrees = 6.5f, hapticOnPress = true, clipShape = shape)
                .clip(shape)
                .then(glassBg)
                .clickable(
                    interactionSource = interactionSource,
                    indication = androidx.compose.material3.ripple(bounded = true, color = effectiveContent),
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/**
 * Unified Liquid Glass Circular Icon Button (Section 5 Geometry Repair):
 * Strictly separates:
 * 1. Touchable area (`touchSize`, >= 48dp accessible hit target with ZERO square Material ripple outside circle).
 * 2. Visual circular glass container (`buttonSize`, 40-44dp exact 1:1 `CircleShape`).
 * 3. Circularly clipped backdrop, pressed specular glow, bounded circular ripple, focus ring, and glass rim.
 * 4. Centered crisp vector glyph (`iconSize`, 20-24dp).
 */
@Composable
fun GlassIconButton(
    source: Backdrop?,
    icon: AdmIcon,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    buttonSize: Dp = 42.dp,
    iconSize: Dp = 20.dp,
    touchSize: Dp = 48.dp,
    contentDescription: String? = null,
    tint: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val shape = CircleShape
    val optics = LocalOptics.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val effectiveTint = if (enabled) tint else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    val effectiveContent = if (enabled) contentColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val safeTouch = maxOf(touchSize, buttonSize)

    // Outer accessible touch target (no square background, no square ripple!)
    Box(
        modifier = modifier
            .size(safeTouch)
            .semantics {
                role = Role.Button
                if (contentDescription != null) this.contentDescription = contentDescription
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Inner 1:1 circular Liquid Glass container with strictly circular clip, ripple, press & focus ring
        val visualSurface = if (source == null) {
            Modifier
                .size(buttonSize)
                .aspectRatio(1f)
                .glassBloomPress(enabled = enabled, bloomScale = 1.07f, clipShape = shape)
                .clip(shape)
                .background(effectiveTint.copy(alpha = if (pressed) 0.96f else 0.86f), shape)
                .indication(interactionSource, androidx.compose.material3.ripple(bounded = true, radius = buttonSize / 2, color = effectiveContent))
                .connectedGlassRim(shape, joinedAtTop = false, strength = if (pressed || focused) 1f else 0.72f)
        } else {
            Modifier
                .size(buttonSize)
                .aspectRatio(1f)
                .glassBloomPress(enabled = enabled, bloomScale = 1.07f, clipShape = shape)
                .clip(shape)
                .drawBackdrop(
                    backdrop = source,
                    shape = { shape },
                    effects = { liquidGlassEffects(optics, 12.dp.toPx(), 8.dp.toPx(), 10.dp.toPx(), true) },
                    highlight = { optics.highlight(Highlight.Default) },
                    onDrawSurface = { drawCapsuleTint(optics.surfaceColor(effectiveTint)) },
                )
                .indication(interactionSource, androidx.compose.material3.ripple(bounded = true, radius = buttonSize / 2, color = effectiveContent))
                .connectedGlassRim(shape, joinedAtTop = false, strength = if (pressed || focused) 1f else 0.92f)
        }
        Box(
            modifier = visualSurface.then(
                if (focused) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, shape)
                else Modifier
            ),
            contentAlignment = Alignment.Center,
        ) {
            GlassIcon(icon = icon, size = iconSize, tint = effectiveContent)
        }
    }
}

/**
 * Detached circular Liquid Glass FAB designed to sit beside LiquidBottomBar.
 * Enforces exact 1:1 circular geometry at rest and on press with outside drop shadow,
 * circularly clipped optical lens, circular bounded ripple, and directional Gel Press tilt.
 */
@Composable
fun GlassFabButton(
    source: Backdrop?,
    icon: AdmIcon,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 62.dp,
    tint: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.primary,
) {
    val shape = CircleShape
    val optics = LocalOptics.current
    val interactionSource = remember { MutableInteractionSource() }
    val surface = if (source == null) {
        modifier
            .size(size)
            .aspectRatio(1f)
            .glassBloomPress(bloomScale = 1.09f, clipShape = shape)
            .clip(shape)
            .background(tint.copy(alpha = 0.92f), shape)
            .connectedGlassRim(shape, joinedAtTop = false, strength = 0.85f)
    } else {
        modifier
            .size(size)
            .aspectRatio(1f)
            .glassBloomPress(bloomScale = 1.09f, clipShape = shape)
            .outsideShadow(shape, radius = 14.dp, color = Color.Black.copy(alpha = 0.30f))
            .clip(shape)
            .drawBackdrop(
                backdrop = source,
                shape = { shape },
                effects = { liquidGlassEffects(optics, 16.dp.toPx(), 10.dp.toPx(), 14.dp.toPx(), true) },
                highlight = { optics.highlight(Highlight.Default) },
                onDrawSurface = { drawCapsuleTint(optics.surfaceColor(tint)) },
            )
            .connectedGlassRim(shape, joinedAtTop = false, strength = 1f)
    }
    Box(
        surface.clickable(
            interactionSource = interactionSource,
            indication = androidx.compose.material3.ripple(bounded = true, radius = size / 2, color = contentColor),
            role = Role.Button,
            onClick = onClick,
        ),
        contentAlignment = Alignment.Center,
    ) {
        GlassIcon(icon = icon, size = 24.dp, tint = contentColor)
    }
}

@Immutable
data class BubbleClusterAction(
    val icon: AdmIcon,
    val label: String,
    val onClick: () -> Unit,
)

/**
 * True AGSL SDF Metaball Bubble Cluster FAB!
 * When tapped, smoothly stretches and splits up to 3 liquid glass action bubbles out of the
 * primary `+` sphere using polynomial smooth-union (`smin`), then melts them seamlessly back
 * into one sphere on collapse. Synchronizes `BUBBLE_SPLIT` and `BUBBLE_MERGE` haptics.
 */
@Composable
fun LiquidBubbleFabCluster(
    source: Backdrop?,
    expanded: Boolean,
    onToggle: () -> Unit,
    actions: List<BubbleClusterAction>,
    modifier: Modifier = Modifier,
    mainSize: Dp = 64.dp,
) {
    val physics = LocalLiquidPhysics.current
    val haptics = rememberLiquidHaptics()
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val reduceMotion = AppMotion.shouldReduceMotion()

    // If user disabled liquid bubbles, delegate directly to single GlassFabButton
    if (!physics.bubblesEnabled || actions.isEmpty()) {
        GlassFabButton(
            source = source,
            icon = AdmIcon.Add,
            onClick = { actions.firstOrNull()?.onClick?.invoke() ?: onToggle() },
            modifier = modifier,
            size = mainSize,
        )
        return
    }

    val clampedActions = actions.take(3)
    val expansion = remember { Animatable(if (expanded) 1f else 0f) }

    LaunchedEffect(expanded, physics.bubbleElasticity, physics.motionSpeed, reduceMotion) {
        val target = if (expanded) 1f else 0f
        if (reduceMotion) {
            expansion.snapTo(target)
        } else {
            if (expanded) haptics.trigger(LiquidHapticType.BUBBLE_SPLIT)
            else if (expansion.value > 0.1f) haptics.trigger(LiquidHapticType.BUBBLE_MERGE)
            expansion.animateTo(
                targetValue = target,
                animationSpec = spring(
                    dampingRatio = physics.bubbleDamping(),
                    stiffness = physics.springStiffness(340f),
                ),
            )
        }
    }

    val p = expansion.value.coerceIn(0f, 1.25f)
    val stepDp = 62.dp
    val canvasHeightDp = mainSize + stepDp * clampedActions.size + 20.dp
    val canvasWidthDp = mainSize + 18.dp
    val mainRadiusPx = with(density) { (mainSize / 2).toPx() }
    val childRadiusPx = with(density) { 24.dp.toPx() }
    val stepPx = with(density) { stepDp.toPx() }
    val canvasHeightPx = with(density) { canvasHeightDp.toPx() }
    val canvasWidthPx = with(density) { canvasWidthDp.toPx() }
    val baseCenterX = canvasWidthPx / 2f
    val baseCenterY = canvasHeightPx - mainRadiusPx - with(density) { 4.dp.toPx() }

    Box(
        modifier = modifier.width(canvasWidthDp).height(canvasHeightDp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        // Live AGSL SDF Metaball liquid envelope — renders ONLY while expanding/expanded so idle cost is 0!
        if (p > 0.01f) {
            val nodes = buildList {
                add(LiquidBubbleNode(Offset(baseCenterX, baseCenterY), mainRadiusPx * (1f - 0.06f * p.coerceIn(0f, 1f))))
                clampedActions.forEachIndexed { idx, _ ->
                    val rise = stepPx * (idx + 1) * p
                    val r = childRadiusPx * (0.42f + 0.58f * p.coerceIn(0f, 1f))
                    add(LiquidBubbleNode(Offset(baseCenterX, baseCenterY - rise), r))
                }
            }
            LiquidMetaballCanvas(
                bubbles = nodes,
                tintColor = colors.surfaceContainerHigh,
                accentColor = colors.primary,
                mergeRadiusPx = with(density) { (58f * physics.bubbleMergeRadius).dp.toPx() },
                dispersion = physics.chromaticDispersion,
                lightPos = Offset(baseCenterX, baseCenterY - stepPx * p),
                lightStrength = if (physics.interactiveLightEnabled) 0.72f * p.coerceIn(0f, 1f) else 0f,
                modifier = Modifier.matchParentSize(),
            )
        }

        // Interactive action icons positioned inside each emerging liquid bubble
        if (p > 0.25f) {
            clampedActions.forEachIndexed { idx, action ->
                val offsetDp = stepDp * (idx + 1) * p.coerceIn(0f, 1.15f)
                val alphaFactor = ((p - 0.25f) / 0.55f).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = offsetDp + 10.dp)
                        .size(48.dp)
                        .graphicsLayer {
                            alpha = alphaFactor
                            scaleX = 0.65f + 0.35f * alphaFactor
                            scaleY = 0.65f + 0.35f * alphaFactor
                        }
                        .clip(CircleShape)
                        .gelPress(scaleOnPress = 1.14f, maxTiltDegrees = 10f, hapticOnPress = true)
                        .clickable {
                            action.onClick()
                            onToggle()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    GlassIcon(icon = action.icon, size = 21.dp, tint = colors.onPrimaryContainer)
                }
            }
        }

        // Primary `+` bubble (rotates smoothly into `×` when split open)
        GlassFabButton(
            source = if (p < 0.05f) source else null,
            icon = AdmIcon.Add,
            onClick = onToggle,
            size = mainSize,
            tint = if (expanded) colors.primaryContainer else colors.surfaceContainerHigh,
            contentColor = colors.primary,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 4.dp)
                .graphicsLayer {
                    rotationZ = 45f * p.coerceIn(0f, 1f)
                },
        )
    }
}

@Composable
fun GlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    source: Backdrop?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val haptics = rememberLiquidHaptics()
    val wrappedChange: (Boolean) -> Unit = { next ->
        haptics.trigger(LiquidHapticType.DETENT)
        onCheckedChange(next)
    }
    if (source != null) {
        LiquidToggle(
            selected = { checked },
            onSelect = wrappedChange,
            backdrop = source,
            modifier = modifier,
            enabled = enabled,
        )
    } else {
        androidx.compose.material3.Switch(
            checked = checked,
            onCheckedChange = wrappedChange,
            modifier = modifier,
            enabled = enabled,
        )
    }
}

@Composable
fun GlassSeekSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    source: Backdrop?,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val haptics = rememberLiquidHaptics()
    var lastBucket by remember { mutableIntStateOf(-1) }
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val onChangeWithHaptic: (Float) -> Unit = { v ->
        val bucket = (((v - valueRange.start) / span) * 14f).roundToInt()
        if (bucket != lastBucket) {
            lastBucket = bucket
            haptics.trigger(LiquidHapticType.DETENT)
        }
        onValueChange(v)
    }
    val onFinishedWithHaptic: () -> Unit = {
        haptics.trigger(LiquidHapticType.SETTLE)
        onValueChangeFinished?.invoke()
    }
    if (source != null) {
        LiquidSlider(
            value = { value },
            onValueChange = onChangeWithHaptic,
            valueRange = valueRange,
            visibilityThreshold = span / 200f,
            backdrop = source,
            modifier = modifier.fillMaxWidth(),
            accentColor = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f),
            steps = steps,
            enabled = enabled,
            onValueChangeFinished = onFinishedWithHaptic,
        )
    } else {
        androidx.compose.material3.Slider(
            value = value,
            onValueChange = onChangeWithHaptic,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            onValueChangeFinished = onFinishedWithHaptic,
            modifier = modifier.fillMaxWidth(),
        )
    }
}

data class NavTabItem(val icon: AdmIcon, val label: String)

/**
 * Authentic MPV67-parity Floating Liquid Glass bottom navigation bar:
 * 1. Unified single gesture controller (`awaitEachGesture` + `PointerEventPass.Initial`):
 *    passes cumulative displacement `(change.position - down.position)` in dp to
 *    `NavigationJellyMotion.drag(...)` (NEVER absolute X!), handles touch slop, single-pointer
 *    lock, multi-touch cancel restoring prior tab, and TalkBack semantics with zero tap/drag conflict.
 * 2. Strict optical layer separation (Section A.2 & B.7):
 *    - Layer 0: Base capsule track (`drawBackdrop` + `drawCapsuleTint`, zero rectangular bleed).
 *    - Layer 1: Independent moving refracting lens (`drawBackdrop` sampling live [source] ONLY —
 *      supports both `NavLensStyle.CIRCLE` true 1:1 circle and `NavLensStyle.CAPSULE`, with dynamic
 *      blur/refraction/highlight scaling with `travelProgress` and jelly stretch only during motion).
 *    - Layer 2: Sharp foreground icons & Arabic/English labels rendered ABOVE the lens so text is
 *      NEVER refracted, duplicated, or rainbow-split.
 */
@Composable
fun LiquidBottomBar(
    source: Backdrop?,
    tabs: List<NavTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    iconSize: Dp = 24.dp,
    lensStyle: NavLensStyle = NavLensStyle.CAPSULE,
    showLabels: Boolean = true,
) {
    val count = tabs.size.coerceAtLeast(1)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    fun logicalToVisual(i: Int) = if (rtl) (count - 1 - i).coerceIn(0, count - 1) else i.coerceIn(0, count - 1)
    fun visualToLogical(v: Int) = if (rtl) (count - 1 - v).coerceIn(0, count - 1) else v.coerceIn(0, count - 1)

    val visualSelected = logicalToVisual(selectedIndex)
    val motion = remember(count) { NavigationJellyMotion(visualSelected, count) }
    val density = LocalDensity.current
    val haptics = rememberLiquidHaptics()
    val optics = LocalOptics.current
    val physics = LocalLiquidPhysics.current
    val family = LocalDesignFamily.current
    val reduceMotion = AppMotion.shouldReduceMotion()
    val colors = MaterialTheme.colorScheme
    val shape = CircleShape
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentVisualSelected by rememberUpdatedState(visualSelected)
    var lastCrossedVisual by remember { mutableIntStateOf(visualSelected) }
    var barWidthPx by remember { mutableFloatStateOf(0f) }

    val useGlassBackdrop = family.usesBackdrop && source != null && Build.VERSION.SDK_INT >= 33

    LaunchedEffect(visualSelected) {
        if (!motion.dragging) {
            lastCrossedVisual = visualSelected
            motion.select(visualSelected)
        }
    }
    LaunchedEffect(motion.running, physics.motionSpeed) {
        var last = 0L
        while (motion.running) {
            withFrameNanos { now ->
                val rawDt = if (last == 0L) 0.016 else ((now - last) / 1e9).coerceIn(0.001, 0.05)
                last = now
                motion.advance(rawDt * physics.motionSpeed.toDouble())
            }
        }
    }

    val rawFrame = motion.frame
    val stretchScale = physics.jellyStretch
    val frame = rawFrame.copy(
        pillScaleX = 1f + (rawFrame.pillScaleX - 1f) * stretchScale,
        pillScaleY = 1f + (rawFrame.pillScaleY - 1f) * stretchScale,
    )

    val barSurface = if (!useGlassBackdrop || source == null) {
        val bg = when (family) {
            DesignFamily.AMOLED_PERFORMANCE -> Color(0xFF0C0E12)
            DesignFamily.MATERIAL_EXPRESSIVE -> colors.surfaceContainerHigh
            else -> colors.surfaceContainerHigh.copy(alpha = 0.94f)
        }
        modifier.clip(shape).background(bg, shape)
            .connectedGlassRim(shape, joinedAtTop = false, strength = family.rimStrength)
    } else {
        modifier.outsideShadow(shape, radius = 14.dp, color = Color.Black.copy(alpha = 0.28f))
            .clip(shape)
            .drawBackdrop(
                backdrop = source,
                shape = { shape },
                effects = { liquidGlassEffects(optics, 20.dp.toPx(), 7.dp.toPx(), 9.dp.toPx(), true) },
                highlight = { optics.highlight(Highlight.Ambient) },
                onDrawSurface = {
                    val legibleAlpha = maxOf(optics.opacity, 0.56f).coerceIn(0.45f, 0.86f)
                    drawCapsuleTint(colors.surfaceContainerHigh.copy(alpha = legibleAlpha))
                },
            )
            .connectedGlassRim(shape, joinedAtTop = false, strength = 1f)
    }

    val insetDp = 4.dp
    val insetPx = with(density) { insetDp.toPx() }
    val tabWidthPx = ((barWidthPx - 2f * insetPx) / count).coerceAtLeast(1f)
    val tabWidthDp = with(density) { tabWidthPx.toDp() }
    val barHeightDp = if (showLabels) 72.dp else 62.dp

    Box(
        barSurface
            .fillMaxWidth()
            .height(barHeightDp)
            .graphicsLayer {
                scaleX = frame.trackScaleX
                scaleY = frame.trackScale
                translationY = frame.trackOffsetY.dp.toPx()
            }
            .onSizeChanged { sz ->
                barWidthPx = sz.width.toFloat()
                with(density) { motion.resize(sz.width.toDp().value, sz.height.toDp().value) }
            }
            // Single unified MPV67 pointer gesture controller (cumulative displacement from down!)
            .pointerInput(count, rtl) {
                val slop = viewConfiguration.touchSlop
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val downPos = down.position
                        val pointerId = down.id
                        var exceededSlop = false
                        var cancelled = false

                        haptics.trigger(LiquidHapticType.PRESS)
                        motion.begin(downPos.x / density.density, downPos.y / density.density)
                        lastCrossedVisual = motion.frame.position.roundToInt().coerceIn(0, count - 1)

                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount > 1) {
                                    // Multi-touch cancels drag cleanly & restores prior selection (NAV-04)
                                    cancelled = true
                                    motion.cancel(currentVisualSelected)
                                    break
                                }
                                val change = event.changes.firstOrNull { it.id == pointerId }
                                if (change == null || !change.pressed) {
                                    break
                                }
                                // CRITICAL FIX (MPV67 parity): pass CUMULATIVE DISPLACEMENT from downPos, NEVER absolute X!
                                val delta = change.position - downPos
                                if (!exceededSlop && delta.getDistance() > slop) {
                                    exceededSlop = true
                                }
                                if (exceededSlop) {
                                    change.consume()
                                }
                                motion.drag(delta.x / density.density, delta.y / density.density)
                                val hovered = motion.frame.position.roundToInt().coerceIn(0, count - 1)
                                if (hovered != lastCrossedVisual) {
                                    lastCrossedVisual = hovered
                                    haptics.trigger(LiquidHapticType.TAB_CROSS)
                                }
                            }
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            motion.cancel(currentVisualSelected)
                            throw ce
                        }

                        if (!cancelled) {
                            val visualResult = motion.finish()
                            val nextLogical = visualToLogical(visualResult)
                            haptics.trigger(LiquidHapticType.SETTLE)
                            currentOnSelect(nextLogical)
                        }
                    }
                }
            }
            .drawBehind {
                if (physics.interactiveLightEnabled) {
                    drawNavigationJellyGlow(frame, colors.primary)
                }
            }
            .padding(horizontal = insetDp),
    ) {
        // Layer 1 (Optical): Independent Moving Refracting Glass Lens — BEHIND sharp foreground labels!
        if (barWidthPx > 0f) {
            val lensTravel = frame.travelProgress.coerceIn(0f, 1f)
            val lensHeightDp = if (showLabels) 60.dp else 52.dp
            val lensWidthDp = when (lensStyle) {
                NavLensStyle.CIRCLE -> minOf(lensHeightDp, (tabWidthDp - 2.dp).coerceAtLeast(46.dp))
                NavLensStyle.CAPSULE -> (tabWidthDp - 4.dp).coerceAtLeast(48.dp)
            }
            val lensWidthPx = with(density) { lensWidthDp.toPx() }
            val lensShape = CircleShape
            val lensMod = Modifier
                .align(Alignment.CenterStart)
                .width(lensWidthDp)
                .height(if (lensStyle == NavLensStyle.CIRCLE) lensWidthDp else lensHeightDp)
                .graphicsLayer {
                    translationX = computeCenteredLensTranslationXPx(
                        visualPosition = frame.position,
                        tabCount = count,
                        tabWidthPx = tabWidthPx,
                        lensWidthPx = lensWidthPx,
                        rtl = rtl,
                    )
                    scaleX = frame.pillScaleX
                    scaleY = frame.pillScaleY
                }
            if (useGlassBackdrop && source != null) {
                Box(
                    lensMod
                        .clip(lensShape)
                        .drawBackdrop(
                            backdrop = source,
                            shape = { lensShape },
                            effects = {
                                // Dynamic MPV67 lens optics: refraction & clarity intensify as droplet slides!
                                val dynBlur = (4.dp.toPx() * (1f - 0.65f * lensTravel)).coerceAtLeast(0.5f)
                                val dynHeight = (7.dp.toPx() + 8.dp.toPx() * lensTravel)
                                val dynAmount = (10.dp.toPx() + 12.dp.toPx() * lensTravel)
                                liquidGlassEffects(
                                    settings = optics,
                                    blurRadius = dynBlur,
                                    refractionHeight = dynHeight,
                                    refractionAmount = dynAmount,
                                    vibrant = true,
                                    refractionEnabled = !reduceMotion,
                                )
                            },
                            highlight = {
                                optics.highlight(
                                    Highlight.Default.copy(
                                        alpha = (0.36f + 0.50f * lensTravel).coerceIn(0f, 1f),
                                    )
                                )
                            },
                            onDrawSurface = {
                                drawCapsuleTint(
                                    colors.primaryContainer.copy(alpha = 0.24f + 0.14f * lensTravel)
                                )
                            },
                        )
                        .connectedGlassRim(lensShape, joinedAtTop = false, strength = 0.92f)
                )
            } else {
                // Crisp non-glass indicator pill/circle for Material 3 Expressive / Cupertino / AMOLED Performance
                Box(
                    lensMod
                        .clip(lensShape)
                        .background(colors.primaryContainer.copy(alpha = 0.30f), lensShape)
                        .connectedGlassRim(lensShape, joinedAtTop = false, strength = family.rimStrength)
                )
            }
        }

        // Layer 2 (Foreground): Sharp, un-refracted icons & Arabic/English labels cleanly above the lens
        Row(
            Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { index, item ->
                val visualPos = logicalToVisual(index).toFloat()
                val lensFocus = (1f - abs(frame.position - visualPos)).coerceIn(0f, 1f)
                val selected = index == selectedIndex
                val fg = androidx.compose.ui.graphics.lerp(
                    colors.onSurfaceVariant,
                    colors.primary,
                    lensFocus,
                )
                val iconScale = 1f + (0.09f * lensFocus * frame.contentScale.coerceIn(1f, 1.15f))
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics {
                            role = Role.Tab
                            this.selected = selected
                            contentDescription = item.label
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier.graphicsLayer {
                            scaleX = iconScale
                            scaleY = iconScale
                        }
                    ) {
                        GlassIcon(icon = item.icon, size = iconSize, tint = fg)
                    }
                    if (showLabels) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = item.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected || lensFocus > 0.55f) FontWeight.Bold else FontWeight.Medium,
                            color = fg,
                        )
                    }
                }
            }
        }
    }
}

