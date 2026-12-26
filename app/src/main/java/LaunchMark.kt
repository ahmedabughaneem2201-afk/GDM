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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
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

/** Shares its artwork with Android's adaptive launcher and system splash. */
@Composable
internal fun LaunchMark(
    modifier: Modifier = Modifier,
    finished: () -> Unit,
) {
    val ar = Locale.getDefault().language == "ar"
    val reduced = LocalAdmMotionMode.current in setOf(AdmMotionMode.REDUCED, AdmMotionMode.OFF) ||
        !android.animation.ValueAnimator.areAnimatorsEnabled()
    val windowInfo = LocalWindowInfo.current

    val tileProgress = remember { Animatable(if (reduced) 1f else 0f) }
    val arrowProgress = remember { Animatable(if (reduced) 1f else 0f) }
    val shockwave = remember { Animatable(0f) }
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
        launch { tileProgress.animateTo(1f, tween(240)) }
        launch { arrowProgress.animateTo(1f, spring(dampingRatio = .68f, stiffness = 210f)) }
        launch { delay(170L); shockwave.animateTo(1f, tween(420)) }
        launch { delay(120L); titleProgress.animateTo(1f, tween(300)) }
        delay(640L)
        exitAlpha.animateTo(0f, tween(150))
        dismissNow()
    }

    val skipInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = exitAlpha.value }
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF100F27), Color(0xFF191439), Color(0xFF100F27)),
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
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(164.dp).graphicsLayer {
                    alpha = tileProgress.value
                    val progress = arrowProgress.value
                    scaleX = .84f + progress * .16f
                    scaleY = scaleX
                    translationY = (progress - 1f) * 24.dp.toPx()
                }
            )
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
