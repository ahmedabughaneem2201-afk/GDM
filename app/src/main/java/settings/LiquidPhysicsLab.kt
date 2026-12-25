package com.abdallahaler.admglass.settings

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.edit
import com.abdallahaler.admglass.design.*
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Interactive Liquid Physics Sandbox embedded in Glass Lab:
 * 1. Draggable AGSL SDF Metaball Bubbles (drag bubble B into A to melt & split with haptics).
 * 2. Touch-responsive AGSL Turbulence & Liquid Ripple canvas behind a floating refracting GlassCard.
 * 3. Directional Gel Press + Interactive Specular Light + Synchronized Haptics test pad.
 */
@Composable
fun InteractiveLiquidPhysicsSandbox(
    layer: Backdrop?,
    ar: Boolean,
    ap: AppearancePrefs,
) {
    val palette = MaterialTheme.colorScheme
    val telemetry by SmartGlassDiagnostics.collectTelemetry()
    val physics = LocalLiquidPhysics.current
    val haptics = rememberLiquidHaptics()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    // Stage 1: Interactive Draggable AGSL Metaball Sandbox
    var stageSize by remember { mutableStateOf(IntSize.Zero) }
    val dragBubbleOffset = remember { Animatable(Offset(130f, 0f), Offset.VectorConverter) }
    var mergedState by remember { mutableStateOf(false) }
    var activeFingerPos by remember { mutableStateOf(Offset.Zero) }
    var touchingMetaball by remember { mutableStateOf(false) }

    // Stage 2: Dedicated live colorful backdrop with touch-triggered AGSL Turbulence Ripple
    val labBackdrop = if (Build.VERSION.SDK_INT >= 33 && !ap.lightweight) rememberLayerBackdrop() else null
    val labRipple = rememberLiquidRippleState()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. Live AGSL SDF Metaball Drag & Merge Stage
        GlassCard(layer, Modifier.fillMaxWidth(), padding = 14.dp) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (ar) "مختبر دمج الفقاعات (AGSL SDF Metaballs)" else "AGSL SDF Metaball Bubble Lab",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (ar) "اسحب الفقاعة لتقريبها وفصلها — لاحظ الاندماج السائل الحقيقي"
                        else "Drag the bubble to melt & split via smooth-union SDF",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.onSurfaceVariant,
                    )
                }
                FilledTonalButton(
                    onClick = {
                        scope.launch {
                            val target = if (mergedState) Offset(145f, 0f) else Offset(18f, 0f)
                            haptics.trigger(if (mergedState) LiquidHapticType.BUBBLE_SPLIT else LiquidHapticType.BUBBLE_MERGE)
                            mergedState = !mergedState
                            dragBubbleOffset.animateTo(
                                target,
                                spring(
                                    dampingRatio = physics.bubbleDamping(),
                                    stiffness = physics.springStiffness(260f),
                                ),
                            )
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(if (ar) (if (mergedState) "فصل" else "دمج") else (if (mergedState) "Split" else "Merge"), maxLines = 1, softWrap = false)
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(155.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                palette.primaryContainer.copy(alpha = 0.65f),
                                palette.surfaceContainerLowest,
                                palette.tertiaryContainer.copy(alpha = 0.55f),
                            )
                        )
                    )
                    .border(1.dp, palette.outlineVariant, RoundedCornerShape(20.dp))
                    .onSizeChanged { stageSize = it }
                    .pointerInput(physics.bubbleMergeRadius, physics.bubbleElasticity) {
                        detectDragGestures(
                            onDragStart = { pos ->
                                touchingMetaball = true
                                activeFingerPos = pos
                                haptics.trigger(LiquidHapticType.PRESS)
                            },
                            onDragEnd = {
                                touchingMetaball = false
                                haptics.trigger(LiquidHapticType.SETTLE)
                            },
                            onDragCancel = { touchingMetaball = false },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                activeFingerPos = change.position
                                val maxX = (stageSize.width * 0.36f).coerceAtLeast(80f)
                                val maxY = (stageSize.height * 0.30f).coerceAtLeast(36f)
                                val next = Offset(
                                    (dragBubbleOffset.value.x + dragAmount.x).coerceIn(-maxX, maxX),
                                    (dragBubbleOffset.value.y + dragAmount.y).coerceIn(-maxY, maxY),
                                )
                                scope.launch { dragBubbleOffset.snapTo(next) }
                                val dist = hypot(next.x, next.y)
                                val mergeThresh = with(density) { (78f * physics.bubbleMergeRadius + 46f).dp.toPx() }
                                val nowMerged = dist < mergeThresh
                                if (nowMerged != mergedState) {
                                    mergedState = nowMerged
                                    haptics.trigger(if (nowMerged) LiquidHapticType.BUBBLE_MERGE else LiquidHapticType.BUBBLE_SPLIT)
                                }
                            },
                        )
                    },
            ) {
                val cx = (stageSize.width / 2f).coerceAtLeast(100f)
                val cy = (stageSize.height / 2f).coerceAtLeast(60f)
                val anchor = Offset(cx - with(density) { 46.dp.toPx() }, cy)
                val movable = Offset(anchor.x + dragBubbleOffset.value.x, anchor.y + dragBubbleOffset.value.y)
                val rMain = with(density) { 36.dp.toPx() }
                val rMove = with(density) { 30.dp.toPx() }
                LiquidMetaballCanvas(
                    bubbles = listOf(
                        LiquidBubbleNode(anchor, rMain),
                        LiquidBubbleNode(movable, rMove),
                    ),
                    tintColor = palette.surfaceContainerHigh,
                    accentColor = palette.primary,
                    mergeRadiusPx = with(density) { (72f * physics.bubbleMergeRadius).dp.toPx() },
                    dispersion = physics.chromaticDispersion,
                    lightPos = if (touchingMetaball) activeFingerPos else movable,
                    lightStrength = if (physics.interactiveLightEnabled) (if (touchingMetaball) 1.0f else 0.45f) else 0f,
                    modifier = Modifier.matchParentSize(),
                )
                Text(
                    text = if (mergedState) {
                        if (ar) "الحالة: فقاعة مدمجة (Smooth Union)" else "State: Merged (SDF Smooth Union)"
                    } else {
                        if (ar) "الحالة: فقاعتان منفصلتان" else "State: Separate Droplets"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                )
            }
        }

        // 2. Live AGSL Turbulence Ripple + Real Backdrop Refraction Stage
        Box(
            Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(24.dp))
                .border(1.dp, palette.outlineVariant, RoundedCornerShape(24.dp)),
        ) {
            Row(
                Modifier.matchParentSize()
                    .liquidTurbulenceRipple(state = labRipple, captureTouch = true)
                    .then(if (labBackdrop != null) Modifier.layerBackdrop(labBackdrop) else Modifier)
                    .horizontalScroll(rememberScrollState())
                    .background(Brush.horizontalGradient(listOf(Color(0xFF0EA5E9), Color(0xFF8B5CF6), Color(0xFFEC4899), Color(0xFF10B981), Color(0xFFF59E0B)))),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                repeat(6) { idx ->
                    Box(
                        Modifier.padding(14.dp).size(110.dp).clip(RoundedCornerShape(20.dp))
                            .background(Color.White.copy(alpha = 0.25f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("4K #$idx", color = Color.White, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
            // Floating Sample Liquid Glass Card refracting the live rippling tiles behind it
            GlassCard(
                source = labBackdrop ?: layer,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp).fillMaxWidth()
                    .gelPress(scaleOnPress = 0.97f, maxTiltDegrees = 7f, hapticOnPress = true),
                shape = RoundedCornerShape(22.dp),
                padding = 14.dp,
            ) {
                Text(
                    if (ar) "المس الخلفية لتموج AGSL واسحبها للمعاينة" else "Tap bg for AGSL Ripple · Drag for Refraction",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    "${if (ar) "الحالة" else "Budget"}: ${if (ar) telemetry.mode.labelAr else telemetry.mode.labelEn} · ${telemetry.fps} FPS · API ${telemetry.apiLevel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.primary,
                )
            }
        }

        // 3. Directional Gel Press + Synchronized Haptics Pad
        GlassCard(layer, Modifier.fillMaxWidth(), padding = 14.dp) {
            Text(
                if (ar) "اختبار Gel Press والإضاءة التفاعلية والاهتزاز" else "Gel Press, Interactive Light & Haptics Pad",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                if (ar) "اضغط على زوايا الزر لترى الميل الموضعي والإضاءة التي تتبع إصبعك"
                else "Press button edges/corners to feel directional 3D gel tilt & touch-tracked light",
                style = MaterialTheme.typography.labelSmall,
                color = palette.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton(
                    source = layer,
                    onClick = { haptics.trigger(LiquidHapticType.SUCCESS) },
                    modifier = Modifier.weight(1f),
                    tint = palette.primaryContainer,
                ) { Text(if (ar) "نجاح (Gel)" else "Success", maxLines = 1) }
                GlassButton(
                    source = layer,
                    onClick = { haptics.trigger(LiquidHapticType.TAB_CROSS) },
                    modifier = Modifier.weight(1f),
                    tint = palette.secondaryContainer,
                ) { Text(if (ar) "تبويب (Tick)" else "Tab Tick", maxLines = 1) }
                GlassButton(
                    source = layer,
                    onClick = { haptics.trigger(LiquidHapticType.ERROR) },
                    modifier = Modifier.weight(1f),
                    tint = palette.errorContainer,
                    contentColor = palette.onErrorContainer,
                ) { Text(if (ar) "تنبيه" else "Reject", maxLines = 1) }
            }
        }

        // 4. 9-Stage High-Contrast Checkerboard Clipping & Refraction Diagnostic (Spec A.3 & GLASS-01)
        CheckerboardOpticalIsolationLab(ar = ar, ap = ap)
    }
}

@Composable
private fun CheckerboardOpticalIsolationLab(
    ar: Boolean,
    ap: AppearancePrefs,
) {
    val palette = MaterialTheme.colorScheme
    var stage by remember { mutableStateOf(OpticalIsolationStage.STAGE_9_FULL_COMBINED) }
    var testShapeKind by remember { mutableIntStateOf(0) } // 0=Capsule MiniPill, 1=Circle 1:1, 2=Card
    var scaleFactor by remember { mutableFloatStateOf(1.0f) }
    val checkerBackdrop = if (Build.VERSION.SDK_INT >= 33 && !ap.lightweight && ap.designFamily.usesBackdrop) {
        rememberLayerBackdrop()
    } else null

    GlassCard(source = null, Modifier.fillMaxWidth(), padding = 14.dp) {
        Text(
            if (ar) "مختبر عزل القص والانكسار (Checkerboard — 9 مراحل)"
            else "Optical Clipping & Refraction Isolation Lab (9 Stages)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
        )
        Text(
            if (ar) "اسحب الخلفية المربعة خلف الكبسولة أو الدائرة وتبدّل بين المراحل 1–9 للتحقق من اختفاء أي مستطيل رمادي خارج الحدود."
            else "Scroll checkerboard behind Capsule/Circle/Card and step stages 1–9 to verify zero rectangular bleed.",
            style = MaterialTheme.typography.labelSmall,
            color = palette.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                0 to (if (ar) "كبسولة (MiniPill)" else "Capsule (MiniPill)"),
                1 to (if (ar) "دائرة 1:1 (Lens)" else "Circle 1:1 (Lens)"),
                2 to (if (ar) "بطاقة (Card)" else "Rounded Card"),
            ).forEach { (idx, label) ->
                FilterChip(
                    selected = testShapeKind == idx,
                    onClick = { testShapeKind = idx },
                    label = { Text(label) },
                )
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OpticalIsolationStage.entries.forEach { s ->
                FilterChip(
                    selected = stage == s,
                    onClick = { stage = s },
                    label = { Text(if (ar) s.labelAr else s.labelEn) },
                )
            }
        }
        if (stage == OpticalIsolationStage.STAGE_8_MOTION_SCALE || stage == OpticalIsolationStage.STAGE_9_FULL_COMBINED) {
            Text(
                "${if (ar) "تمدد الحركة (Scale)" else "Motion Scale"}: ${(scaleFactor * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelSmall,
            )
            Slider(value = scaleFactor, onValueChange = { scaleFactor = it }, valueRange = 0.85f..1.20f)
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(18.dp))
                .border(1.dp, palette.outlineVariant, RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) {
            // High-contrast scrollable checkerboard + vivid diagonal band to expose any refraction or rectangular bleed
            Box(
                Modifier.matchParentSize()
                    .then(if (checkerBackdrop != null) Modifier.layerBackdrop(checkerBackdrop) else Modifier)
                    .horizontalScroll(rememberScrollState()),
            ) {
                androidx.compose.foundation.Canvas(Modifier.width(720.dp).height(150.dp)) {
                    val cell = 24.dp.toPx()
                    val cols = (size.width / cell).toInt() + 1
                    val rows = (size.height / cell).toInt() + 1
                    for (r in 0 until rows) {
                        for (c in 0 until cols) {
                            val dark = (r + c) % 2 == 0
                            drawRect(
                                color = if (dark) Color(0xFF1E293B) else Color(0xFFF8FAFC),
                                topLeft = Offset(c * cell, r * cell),
                                size = androidx.compose.ui.geometry.Size(cell, cell),
                            )
                        }
                    }
                    drawRect(
                        brush = Brush.horizontalGradient(
                            listOf(
                                Color(0xFF0EA5E9).copy(alpha = 0.45f),
                                Color(0xFFEC4899).copy(alpha = 0.45f),
                                Color(0xFF10B981).copy(alpha = 0.45f),
                            )
                        ),
                    )
                }
            }
            val effectiveScale = if (stage == OpticalIsolationStage.STAGE_8_MOTION_SCALE || stage == OpticalIsolationStage.STAGE_9_FULL_COMBINED) scaleFactor else 1f
            when (testShapeKind) {
                0 -> OpticalGlassSurface(
                    source = checkerBackdrop,
                    shape = CircleShape,
                    baseColor = palette.surfaceContainer,
                    isolationStage = stage,
                    modifier = Modifier
                        .fillMaxWidth(0.84f)
                        .height(54.dp)
                        .graphicsLayer {
                            scaleX = effectiveScale
                            scaleY = effectiveScale
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (ar) "كبسولة نظيفة — نص حاد بلا تسرب" else "Clean Capsule · Sharp Text",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                1 -> OpticalGlassSurface(
                    source = checkerBackdrop,
                    shape = CircleShape,
                    baseColor = palette.primaryContainer,
                    isolationStage = stage,
                    modifier = Modifier
                        .size(72.dp)
                        .aspectRatio(1f)
                        .graphicsLayer {
                            scaleX = effectiveScale
                            scaleY = effectiveScale
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("1:1", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                }
                else -> OpticalGlassSurface(
                    source = checkerBackdrop,
                    shape = RoundedCornerShape(22.dp),
                    baseColor = palette.surfaceContainer,
                    isolationStage = stage,
                    modifier = Modifier
                        .fillMaxWidth(0.80f)
                        .height(84.dp)
                        .graphicsLayer {
                            scaleX = effectiveScale
                            scaleY = effectiveScale
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (ar) "بطاقة زجاجية مقصوصة بدقة" else "Precisely Clipped Glass Card",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

/**
 * Dedicated Settings Page covering ALL 10 Liquid Physics & Motion parameters requested:
 * Bubbles (merge/elasticity), Jelly (bounce/stretch), Turbulence (strength/decay),
 * Ripple intensity, Chromatic Dispersion, Interactive Light, Haptics, and Motion Speed.
 */
@Composable
fun LiquidPhysicsSettingsPage(
    layer: Backdrop?,
    ar: Boolean,
    ap: AppearancePrefs,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var bubbleMerge by remember(ap.bubbleMergeRadius) { mutableFloatStateOf(ap.bubbleMergeRadius) }
    var bubbleElast by remember(ap.bubbleElasticity) { mutableFloatStateOf(ap.bubbleElasticity) }
    var jellyBounce by remember(ap.jellyBounce) { mutableFloatStateOf(ap.jellyBounce) }
    var jellyStretch by remember(ap.jellyStretch) { mutableFloatStateOf(ap.jellyStretch) }
    var turbStrength by remember(ap.turbulenceStrength) { mutableFloatStateOf(ap.turbulenceStrength) }
    var turbDecay by remember(ap.turbulenceDecay) { mutableFloatStateOf(ap.turbulenceDecay) }
    var rippleInt by remember(ap.rippleIntensity) { mutableFloatStateOf(ap.rippleIntensity) }
    var chromaDisp by remember(ap.chromaticDispersion) { mutableFloatStateOf(ap.chromaticDispersion) }
    var motionSpeed by remember(ap.motionSpeed) { mutableFloatStateOf(ap.motionSpeed) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 122.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlassButton(layer, onClick = onBack) {
                    Text(if (ar) "→ رجوع" else "← Back", maxLines = 1)
                }
                Text(
                    if (ar) "فيزياء الزجاج والفقاعات" else "Liquid Physics & Bubbles",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = {
                        val d = LiquidPhysicsConfig()
                        bubbleMerge = d.bubbleMergeRadius
                        bubbleElast = d.bubbleElasticity
                        jellyBounce = d.jellyBounce
                        jellyStretch = d.jellyStretch
                        turbStrength = d.turbulenceStrength
                        turbDecay = d.turbulenceDecay
                        rippleInt = d.rippleIntensity
                        chromaDisp = d.chromaticDispersion
                        motionSpeed = d.motionSpeed
                        scope.launch {
                            ctx.appearanceStore.edit {
                                it[AppearanceKeys.bubblesEnabled] = d.bubblesEnabled
                                it[AppearanceKeys.bubbleMergeRadius] = d.bubbleMergeRadius
                                it[AppearanceKeys.bubbleElasticity] = d.bubbleElasticity
                                it[AppearanceKeys.jellyBounce] = d.jellyBounce
                                it[AppearanceKeys.jellyStretch] = d.jellyStretch
                                it[AppearanceKeys.turbulenceEnabled] = d.turbulenceEnabled
                                it[AppearanceKeys.turbulenceStrength] = d.turbulenceStrength
                                it[AppearanceKeys.turbulenceDecay] = d.turbulenceDecay
                                it[AppearanceKeys.rippleIntensity] = d.rippleIntensity
                                it[AppearanceKeys.chromaticDispersion] = d.chromaticDispersion
                                it[AppearanceKeys.interactiveLight] = d.interactiveLightEnabled
                                it[AppearanceKeys.hapticsEnabled] = d.hapticsEnabled
                                it[AppearanceKeys.motionSpeed] = d.motionSpeed
                            }
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(if (ar) "إعادة ضبط" else "Reset", maxLines = 1, softWrap = false)
                }
            }
        }

        // 1. Bubbles & Metaballs
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(if (ar) "الفقاعات السائلة (Metaball Bubbles)" else "Liquid Bubbles & Metaballs", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                PhysicsToggleRow(if (ar) "تفعيل دمج الفقاعات (AGSL Smooth Union)" else "Enable Metaball Bubble Merging", ap.bubblesEnabled, layer) { v ->
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.bubblesEnabled] = v } }
                }
                Text("${if (ar) "مسافة الاندماج (Smooth-K)" else "Merge Distance"}: ${(bubbleMerge * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
                GlassSeekSlider(bubbleMerge, { bubbleMerge = it }, 0.12f..0.85f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.bubbleMergeRadius] = bubbleMerge } }
                })
                Text("${if (ar) "مرونة وتمدد الفقاعات" else "Bubble Elasticity"}: ${(bubbleElast * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
                GlassSeekSlider(bubbleElast, { bubbleElast = it }, 0.35f..0.95f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.bubbleElasticity] = bubbleElast } }
                })
            }
        }

        // 2. Jelly Motion & Gel Press
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(if (ar) "الحركة الهلامية (Jelly & Gel Press)" else "Jelly Motion & Gel Press", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("${if (ar) "قوة الارتداد (Bounce)" else "Jelly Bounce"}: ${(jellyBounce * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
                GlassSeekSlider(jellyBounce, { jellyBounce = it }, 0.35f..0.95f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.jellyBounce] = jellyBounce } }
                })
                Text("${if (ar) "الاستطالة والتشوه الموضعي (Stretch)" else "Jelly Stretch & Tilt"}: ${"%.2f".format(jellyStretch)}x", style = MaterialTheme.typography.bodySmall)
                GlassSeekSlider(jellyStretch, { jellyStretch = it }, 0.40f..1.60f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.jellyStretch] = jellyStretch } }
                })
            }
        }

        // 3. Turbulence & Liquid Ripples
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(if (ar) "الاضطراب والتموجات (AGSL Turbulence & Ripples)" else "Turbulence & Liquid Ripples", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                PhysicsToggleRow(if (ar) "تفعيل تموجات AGSL التفاعلية (صفر استهلاك خامل)" else "Enable AGSL Ripples (Zero Idle Cost)", ap.turbulenceEnabled, layer) { v ->
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.turbulenceEnabled] = v } }
                }
                Text("${if (ar) "قوة الاضطراب السائل" else "Turbulence Strength"}: ${(turbStrength * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
                GlassSeekSlider(turbStrength, { turbStrength = it }, 0f..1.20f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.turbulenceStrength] = turbStrength } }
                })
                Text("${if (ar) "سرعة تلاشي الموجة" else "Ripple Decay Speed"}: ${"%.2f".format(turbDecay)}x", style = MaterialTheme.typography.bodySmall)
                GlassSeekSlider(turbDecay, { turbDecay = it }, 0.50f..2.00f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.turbulenceDecay] = turbDecay } }
                })
                Text("${if (ar) "شدة التموج عند اللمس" else "Ripple Intensity"}: ${(rippleInt * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
                GlassSeekSlider(rippleInt, { rippleInt = it }, 0f..1.40f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.rippleIntensity] = rippleInt } }
                })
            }
        }

        // 4. Dispersion, Interactive Light, Haptics & Motion Speed
        item {
            GlassCard(layer, Modifier.fillMaxWidth()) {
                Text(if (ar) "الانحراف اللوني والإضاءة والاهتزاز" else "Dispersion, Light, Haptics & Speed", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("${if (ar) "الانحراف اللوني (Chromatic Dispersion)" else "Chromatic Dispersion"}: ${(chromaDisp * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
                GlassSeekSlider(chromaDisp, { chromaDisp = it }, 0f..1.50f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.chromaticDispersion] = chromaDisp } }
                })
                PhysicsToggleRow(if (ar) "الإضاءة التفاعلية التي تتبع الإصبع" else "Touch-Tracked Interactive Light", ap.interactiveLightEnabled, layer) { v ->
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.interactiveLight] = v } }
                }
                PhysicsToggleRow(if (ar) "الاهتزاز اللمسي المتزامن (Haptics)" else "Synchronized Haptic Feedback", ap.hapticsEnabled, layer) { v ->
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.hapticsEnabled] = v } }
                }
                Spacer(Modifier.height(4.dp))
                Text("${if (ar) "سرعة الحركات العامة" else "Global Motion Speed"}: ${"%.2f".format(motionSpeed)}x", style = MaterialTheme.typography.bodySmall)
                GlassSeekSlider(motionSpeed, { motionSpeed = it }, 0.50f..1.60f, layer, onValueChangeFinished = {
                    scope.launch { ctx.appearanceStore.edit { it[AppearanceKeys.motionSpeed] = motionSpeed } }
                })
            }
        }
    }
}

@Composable
private fun PhysicsToggleRow(label: String, checked: Boolean, layer: Backdrop?, onChecked: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        GlassSwitch(checked = checked, onCheckedChange = onChecked, source = layer)
    }
}
