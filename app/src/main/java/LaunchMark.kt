package com.abdallahaler.admglass

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abdallahaler.admglass.design.AdmMotionMode
import com.abdallahaler.admglass.design.LocalAdmMotionMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/** Preserved bounded spring helper used by TransferMotionTest (returns 1f at endpoints, within 0.8f..1.2f). */
internal fun launchScale(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return 1f + 0.14f * sin(PI * 2.0 * x).toFloat() * (1f - x)
}

/**
 * Choreographed Canvas-Drawn Sculpted Liquid Glass Intro (ADM-031-C32):
 * Waits for window focus + first frame + brief settle so the Android 12/13 system splash
 * is completely gone before drawing begins, guaranteeing the animation is always visible.
 */
@Composable
internal fun LaunchMark(
    modifier: Modifier = Modifier,
    finished: () -> Unit,
) {
    val ar = Locale.getDefault().language == "ar"
    val reduced = LocalAdmMotionMode.current == AdmMotionMode.REDUCED
    val windowInfo = LocalWindowInfo.current

    val tileProgress = remember { Animatable(if (reduced) 1f else 0f) }
    val arrowProgress = remember { Animatable(if (reduced) 1f else 0f) }
    val dockProgress = remember { Animatable(if (reduced) 1f else 0f) }
    val shockwave = remember { Animatable(0f) }
    val glareSweep = remember { Animatable(0f) }
    val titleProgress = remember { Animatable(0f) }
    val exitAlpha = remember { Animatable(1f) }
    var dismissed by remember { mutableStateOf(false) }

    fun dismissNow() {
        if (!dismissed) {
            dismissed = true
            finished()
        }
    }

    LaunchedEffect(reduced) {
        if (reduced) {
            titleProgress.animateTo(1f, tween(140))
            delay(160L)
            exitAlpha.animateTo(0f, tween(120))
            dismissNow()
            return@LaunchedEffect
        }
        // Wait until the app window is actually visible & focused after Android 12/13 system splash.
        if (!windowInfo.isWindowFocused) {
            kotlinx.coroutines.withTimeoutOrNull(450L) {
                snapshotFlow { windowInfo.isWindowFocused }.first { it }
            }
        }
        withFrameNanos { }
        delay(140L)

        // Stage 1 (0–380ms): Frosted glass tile rises & settles
        launch {
            tileProgress.animateTo(
                1f,
                tween(380, easing = CubicBezierEasing(0.18f, 0.96f, 0.28f, 1f)),
            )
        }
        // Stage 2 (260–760ms): Bold crystal arrow glides down + spring settle + dock shockwave
        launch {
            delay(190L)
            dockProgress.animateTo(1f, tween(340, easing = CubicBezierEasing(0.2f, 0.9f, 0.2f, 1f)))
        }
        launch {
            delay(260L)
            arrowProgress.animateTo(
                1f,
                spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
            )
        }
        launch {
            delay(500L)
            shockwave.animateTo(1f, tween(480, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)))
        }
        // Stage 3 (620–1060ms): Diagonal specular glass beam sweeps + title rises
        launch {
            delay(620L)
            glareSweep.animateTo(1f, tween(440, easing = FastOutSlowInEasing))
        }
        launch {
            delay(580L)
            titleProgress.animateTo(1f, tween(420, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)))
        }
        // Stage 4 (1360–1620ms): Brief confident hold, then silky fade out
        delay(1360L)
        exitAlpha.animateTo(0f, tween(260, easing = FastOutLinearInEasing))
        dismissNow()
    }

    val skipInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = exitAlpha.value }
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF0A1538), Color(0xFF132B6B), Color(0xFF241459)),
                    start = Offset.Zero,
                    end = Offset(1080f, 2200f),
                ),
            )
            .clickable(interactionSource = skipInteraction, indication = null) { dismissNow() },
        contentAlignment = Alignment.Center,
    ) {
        // Volumetric cobalt/cyan/violet ambient halos + dock shockwave ring
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f - 28.dp.toPx()
            val tp = tileProgress.value.coerceIn(0f, 1f)
            val orb1 = Offset(cx - 88.dp.toPx() + tp * 18.dp.toPx(), cy - 118.dp.toPx())
            val orb2 = Offset(cx + 88.dp.toPx() - tp * 18.dp.toPx(), cy + 98.dp.toPx())

            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color(0x5238BDF8).copy(alpha = 0.32f * (0.4f + 0.6f * tp)), Color.Transparent),
                    orb1,
                    250.dp.toPx(),
                ),
                center = orb1,
                radius = 250.dp.toPx(),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color(0x487C3AED).copy(alpha = 0.30f * (0.4f + 0.6f * tp)), Color.Transparent),
                    orb2,
                    255.dp.toPx(),
                ),
                center = orb2,
                radius = 255.dp.toPx(),
            )

            // Cyan impact shockwave expanding from dock center on arrow landing
            val sw = shockwave.value
            if (!reduced && sw > 0f && sw < 1f) {
                val dockCenter = Offset(cx, cy + 32.dp.toPx())
                drawCircle(
                    color = Color(0xFF67E8F9).copy(alpha = (1f - sw) * 0.45f),
                    radius = 24.dp.toPx() + sw * 116.dp.toPx(),
                    center = dockCenter,
                    style = Stroke(width = (2.4f - sw * 1.6f).coerceAtLeast(0.7f).dp.toPx()),
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 32.dp),
        ) {
            // Live Canvas-drawn Sculpted Liquid Glass Tile + Bold Arrow + Curved Dock (108×108 coords)
            Canvas(modifier = Modifier.size(164.dp)) {
                val scale = size.width / 108f
                fun sx(x: Float) = x * scale
                fun sy(y: Float) = y * scale

                val tp = tileProgress.value.coerceIn(0f, 1f)
                val tileScale = 0.78f + 0.22f * tp
                val tileLift = (1f - tp) * 14f * scale
                val cx = sx(54f)
                val cy = sy(54f)

                // Exact sculpted tile rectangle scaled around center
                val half = 25f * scale * tileScale
                val tileLeft = cx - half
                val tileTop = cy - half + tileLift
                val tileSize = half * 2f
                val corner = 14f * scale * tileScale
                val rr = RoundRect(tileLeft, tileTop, tileLeft + tileSize, tileTop + tileSize, CornerRadius(corner, corner))
                val tilePath = Path().apply { addRoundRect(rr) }

                if (tp > 0.01f) {
                    // Ambient drop shadow behind tile
                    drawRoundRect(
                        color = Color(0x38040A1E).copy(alpha = 0.28f * tp),
                        topLeft = Offset(tileLeft - 1f * scale, tileTop + 3.5f * scale),
                        size = Size(tileSize + 2f * scale, tileSize + 2f * scale),
                        cornerRadius = CornerRadius(corner + 1f * scale, corner + 1f * scale),
                    )
                    // Frosted translucent glass tile fill
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color(0x4DFFFFFF).copy(alpha = 0.30f * tp),
                                Color(0x2460A5FA).copy(alpha = 0.16f * tp),
                                Color(0x338B5CF6).copy(alpha = 0.22f * tp),
                            ),
                            start = Offset(tileLeft, tileTop),
                            end = Offset(tileLeft + tileSize, tileTop + tileSize),
                        ),
                        topLeft = Offset(tileLeft, tileTop),
                        size = Size(tileSize, tileSize),
                        cornerRadius = CornerRadius(corner, corner),
                    )

                    clipPath(tilePath) {
                        // Upper curved glass sheen
                        val sheen = Path().apply {
                            moveTo(tileLeft, tileTop)
                            lineTo(tileLeft + tileSize, tileTop)
                            lineTo(tileLeft + tileSize, tileTop + tileSize * 0.42f)
                            cubicTo(
                                tileLeft + tileSize * 0.65f, tileTop + tileSize * 0.54f,
                                tileLeft + tileSize * 0.32f, tileTop + tileSize * 0.45f,
                                tileLeft, tileTop + tileSize * 0.57f,
                            )
                            close()
                        }
                        drawPath(
                            sheen,
                            brush = Brush.linearGradient(
                                listOf(Color(0x3DFFFFFF).copy(alpha = 0.26f * tp), Color.Transparent),
                                start = Offset(tileLeft, tileTop),
                                end = Offset(tileLeft + tileSize * 0.65f, tileTop + tileSize * 0.52f),
                            ),
                        )

                        // Curved Liquid Glass dock/tray
                        val dp = dockProgress.value.coerceIn(0f, 1f)
                        if (dp > 0.01f) {
                            val dAlpha = dp
                            val dLift = (1f - dp) * 6f * scale
                            val dockPath = buildDockPath(scale, dLift)
                            // Shadow
                            drawPath(
                                buildDockPath(scale, dLift + 1.9f * scale),
                                color = Color(0x3A07122D).copy(alpha = 0.24f * dAlpha),
                            )
                            drawPath(
                                dockPath,
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color(0xFF67E8F9).copy(alpha = dAlpha),
                                        Color(0xFF38BDF8).copy(alpha = dAlpha),
                                        Color(0xFF818CF8).copy(alpha = dAlpha),
                                    ),
                                    start = Offset(sx(35.8f), sy(63.3f) + dLift),
                                    end = Offset(sx(72.2f), sy(71.8f) + dLift),
                                ),
                            )
                            drawLine(
                                color = Color(0xD0FFFFFF).copy(alpha = 0.82f * dAlpha),
                                start = Offset(sx(44.5f), sy(67.25f) + dLift),
                                end = Offset(sx(63.5f), sy(67.25f) + dLift),
                                strokeWidth = 0.9f * scale,
                                cap = StrokeCap.Round,
                            )
                        }

                        // Bold solid crystal Download Arrow (glides downward with spring settle)
                        val ap = arrowProgress.value
                        if (ap > 0.01f) {
                            val aAlpha = ap.coerceIn(0f, 1f)
                            val dy = (1f - ap) * -22f * scale
                            // Arrow shadow
                            drawPath(
                                buildArrowPath(scale, dy + 1.7f * scale),
                                color = Color(0x3A07122D).copy(alpha = 0.24f * aAlpha),
                            )
                            drawPath(
                                buildArrowPath(scale, dy),
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = aAlpha),
                                        Color(0xFFE0F2FE).copy(alpha = aAlpha),
                                        Color(0xFF7DD3FC).copy(alpha = aAlpha),
                                    ),
                                    startY = sy(33.6f) + dy,
                                    endY = sy(60.6f) + dy,
                                ),
                            )
                            // Left bevel crystal facet
                            val bevelPath = Path().apply {
                                moveTo(sx(54f), sy(33.6f) + dy)
                                lineTo(sx(51.4f), sy(33.6f) + dy)
                                cubicTo(sx(49.3f), sy(33.6f) + dy, sx(47.6f), sy(35.3f) + dy, sx(47.6f), sy(37.4f) + dy)
                                lineTo(sx(47.6f), sy(44.5f) + dy)
                                lineTo(sx(42.2f), sy(44.5f) + dy)
                                cubicTo(sx(40.06f), sy(44.5f) + dy, sx(38.98f), sy(47.12f) + dy, sx(40.5f), sy(48.64f) + dy)
                                lineTo(sx(51.34f), sy(59.48f) + dy)
                                cubicTo(sx(52.05f), sy(60.2f) + dy, sx(53.0f), sy(60.6f) + dy, sx(54f), sy(60.6f) + dy)
                                close()
                            }
                            drawPath(
                                bevelPath,
                                brush = Brush.linearGradient(
                                    colors = listOf(Color(0x52FFFFFF).copy(alpha = 0.34f * aAlpha), Color(0x08FFFFFF)),
                                    start = Offset(sx(40f), sy(34f) + dy),
                                    end = Offset(sx(54f), sy(60f) + dy),
                                ),
                            )
                        }

                        // Diagonal prismatic glass glare beam sweeping across completed tile
                        val gs = glareSweep.value
                        if (!reduced && gs > 0f && gs < 1f) {
                            val sweepX = tileLeft + (gs * 1.9f - 0.45f) * tileSize
                            val glareAlpha = sin(gs * PI).toFloat() * 0.44f
                            rotate(degrees = 24f, pivot = Offset(cx, cy)) {
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        listOf(Color.Transparent, Color.White.copy(alpha = glareAlpha), Color.Transparent),
                                        startX = sweepX - 13f * scale,
                                        endX = sweepX + 13f * scale,
                                    ),
                                    topLeft = Offset(sweepX - 13f * scale, tileTop - 20f * scale),
                                    size = Size(26f * scale, tileSize + 40f * scale),
                                )
                            }
                        }
                    }

                    // Crisp beveled glass tile border rim
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color(0xD9FFFFFF).copy(alpha = 0.85f * tp),
                                Color(0x407DD3FC).copy(alpha = 0.25f * tp),
                                Color(0xA6818CF8).copy(alpha = 0.65f * tp),
                            ),
                            start = Offset(tileLeft, tileTop),
                            end = Offset(tileLeft + tileSize, tileTop + tileSize),
                        ),
                        topLeft = Offset(tileLeft + 0.6f * scale, tileTop + 0.6f * scale),
                        size = Size(tileSize - 1.2f * scale, tileSize - 1.2f * scale),
                        cornerRadius = CornerRadius(corner, corner),
                        style = Stroke(width = 1.35f * scale),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Text(
                text = "ADM Glass",
                color = Color.White,
                fontSize = 27.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
                modifier = Modifier.graphicsLayer {
                    val tp = titleProgress.value
                    alpha = tp
                    translationY = (1f - tp) * 14.dp.toPx()
                },
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (ar) "محرّك التنزيل السائل" else "Liquid Download Engine",
                color = Color(0xFFBAE6FD).copy(alpha = 0.90f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.6.sp,
                modifier = Modifier.graphicsLayer {
                    val tp = ((titleProgress.value - 0.16f) / 0.84f).coerceIn(0f, 1f)
                    alpha = tp
                    translationY = (1f - tp) * 10.dp.toPx()
                },
            )
        }
    }
}

private fun buildArrowPath(s: Float, dy: Float): Path = Path().apply {
    moveTo(54f * s, 60.6f * s + dy)
    cubicTo(53.0f * s, 60.6f * s + dy, 52.05f * s, 60.2f * s + dy, 51.34f * s, 59.48f * s + dy)
    lineTo(40.5f * s, 48.64f * s + dy)
    cubicTo(38.98f * s, 47.12f * s + dy, 40.06f * s, 44.5f * s + dy, 42.2f * s, 44.5f * s + dy)
    lineTo(47.6f * s, 44.5f * s + dy)
    lineTo(47.6f * s, 37.4f * s + dy)
    cubicTo(47.6f * s, 35.3f * s + dy, 49.3f * s, 33.6f * s + dy, 51.4f * s, 33.6f * s + dy)
    lineTo(56.6f * s, 33.6f * s + dy)
    cubicTo(58.7f * s, 33.6f * s + dy, 60.4f * s, 35.3f * s + dy, 60.4f * s, 37.4f * s + dy)
    lineTo(60.4f * s, 44.5f * s + dy)
    lineTo(65.8f * s, 44.5f * s + dy)
    cubicTo(67.94f * s, 44.5f * s + dy, 69.02f * s, 47.12f * s + dy, 67.5f * s, 48.64f * s + dy)
    lineTo(56.66f * s, 59.48f * s + dy)
    cubicTo(55.95f * s, 60.2f * s + dy, 55.0f * s, 60.6f * s + dy, 54f * s, 60.6f * s + dy)
    close()
}

private fun buildDockPath(s: Float, dy: Float): Path = Path().apply {
    moveTo(39.0f * s, 63.3f * s + dy)
    cubicTo(37.23f * s, 63.3f * s + dy, 35.8f * s, 64.73f * s + dy, 35.8f * s, 66.5f * s + dy)
    cubicTo(35.8f * s, 69.95f * s + dy, 38.7f * s, 71.8f * s + dy, 42.6f * s, 71.8f * s + dy)
    lineTo(65.4f * s, 71.8f * s + dy)
    cubicTo(69.3f * s, 71.8f * s + dy, 72.2f * s, 69.95f * s + dy, 72.2f * s, 66.5f * s + dy)
    cubicTo(72.2f * s, 64.73f * s + dy, 70.77f * s, 63.3f * s + dy, 69.0f * s, 63.3f * s + dy)
    cubicTo(67.5f * s, 63.3f * s + dy, 66.4f * s, 64.35f * s + dy, 65.98f * s, 65.5f * s + dy)
    cubicTo(65.65f * s, 66.42f * s + dy, 64.82f * s, 66.92f * s + dy, 63.5f * s, 66.92f * s + dy)
    lineTo(44.5f * s, 66.92f * s + dy)
    cubicTo(43.18f * s, 66.92f * s + dy, 42.35f * s, 66.42f * s + dy, 42.02f * s, 65.5f * s + dy)
    cubicTo(41.6f * s, 64.35f * s + dy, 40.5f * s, 63.3f * s + dy, 39.0f * s, 63.3f * s + dy)
    close()
}
