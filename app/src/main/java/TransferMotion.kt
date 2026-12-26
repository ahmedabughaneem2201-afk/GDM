package com.abdallahaler.admglass

import android.animation.ValueAnimator
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abdallahaler.admglass.design.*
import com.abdallahaler.admglass.downloads.Formatters

/** Unified bounded notice model (ADV-01): deduplicates repeated keys & preserves persistent errors. */
data class AdmNotice(
    val key: String,
    val message: String,
    val persistentError: Boolean = false,
    val timestampMs: Long = 0L,
)

class AdmNoticeQueue(
    private val maxItems: Int = 4,
    private val dedupWindowMs: Long = 2_500L,
) {
    private val entries = ArrayDeque<AdmNotice>()

    @Synchronized
    fun enqueue(notice: AdmNotice): Boolean {
        val dup = entries.any {
            it.key == notice.key && (it.persistentError || (notice.timestampMs - it.timestampMs) in 0L..dedupWindowMs)
        }
        if (dup) return false
        while (entries.size >= maxItems) {
            val dropIdx = entries.indexOfFirst { !it.persistentError }
            if (dropIdx >= 0) entries.removeAt(dropIdx) else break
        }
        if (entries.size >= maxItems && !notice.persistentError) return false
        entries.addLast(notice)
        return true
    }

    @Synchronized
    fun dismiss(key: String) {
        entries.removeAll { it.key == key }
    }

    @Synchronized
    fun snapshot(): List<AdmNotice> = entries.toList()
}

/** Normalizes Eastern Arabic numerals (٠-٩ / ۰-۹) to ASCII digits for consistent local search. */
internal fun normalizeSearchText(raw: String): String {
    if (raw.isEmpty()) return ""
    val sb = StringBuilder(raw.length)
    for (ch in raw) {
        val mapped = when (ch) {
            in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
            in '۰'..'۹' -> ('0'.code + (ch.code - '۰'.code)).toChar()
            else -> ch.lowercaseChar()
        }
        sb.append(mapped)
    }
    return sb.toString()
}

/** Pure JVM local task filter (ADV-02) supporting Arabic/English & Eastern Arabic digits. */
internal fun filterTasksLocal(items: List<Pair<Long, String>>, query: String): List<Long> {
    val norm = normalizeSearchText(query.trim())
    if (norm.isEmpty()) return items.map { it.first }
    return items.filter { normalizeSearchText(it.second).contains(norm) }.map { it.first }
}

internal fun appendSample(history: List<Double>, rate: Double): List<Double> =
    if (rate.isFinite() && rate > 0) history.takeLast(23) + rate else emptyList()

@Composable
private fun allowLiveMotion(): Boolean {
    val effective = AdmMotionTokens.resolveEffectiveMode(
        requested = LocalAdmMotionMode.current,
        systemAnimatorsEnabled = ValueAnimator.areAnimatorsEnabled(),
        lowPowerOrEconomy = LocalGlassRenderPolicy.current.mode != GlassBudgetMode.FULL,
    )
    return effective == AdmMotionMode.FULL
}

// Animate the visual fill only. Bytes, percent, pause and resets always use the engine value.
@Composable
internal fun transferFill(id: Long, target: Float, running: Boolean): State<Float> = key(id) {
    val end = target.coerceIn(0f, 1f)
    val value = remember { Animatable(end) }
    val animate = allowLiveMotion() && running && end > 0f && end < 1f
    val speed = LocalLiquidPhysics.current.motionSpeed.coerceIn(.5f, 1.6f)
    LaunchedEffect(end, animate, speed) {
        if (!animate || end <= value.value) value.snapTo(end)
        else value.animateTo(end, tween((AdmMotionTokens.PROGRESS_MS / speed).toInt().coerceAtLeast(100), easing = LinearOutSlowInEasing))
    }
    if (animate) value.asState() else rememberUpdatedState(end)
}

/**
 * Verified progress indicator (MOT-03 / ADV-03):
 * - Presentation NEVER leads real committed bytes (`clampDisplayProgress`).
 * - Indeterminate when total is unknown and transfer is active.
 */
@Composable
internal fun VerifiedProgressBar(
    verifiedBytes: Long,
    totalBytes: Long?,
    active: Boolean,
    completed: Boolean,
    modifier: Modifier = Modifier,
) {
    val target = AdmMotionTokens.verifiedProgressFraction(verifiedBytes, totalBytes, completed)
    if (target == null) {
        if (active) LinearProgressIndicator(modifier = modifier, strokeCap = StrokeCap.Round)
        return
    }
    val animate = allowLiveMotion() && active && !completed
    val displayed by animateFloatAsState(
        targetValue = target,
        animationSpec = if (animate) tween(AdmMotionTokens.PROGRESS_MS, easing = LinearOutSlowInEasing) else snap(),
        label = "verifiedProgress",
    )
    LinearProgressIndicator(
        progress = { AdmMotionTokens.clampDisplayProgress(displayed, target) },
        modifier = modifier,
        strokeCap = StrokeCap.Round,
    )
}

@Composable
internal fun SpeedReadout(rate: Double, running: Boolean, ar: Boolean) {
    val latest by rememberUpdatedState(rate.takeIf { it.isFinite() && it > 0 } ?: 0.0)
    val color = MaterialTheme.colorScheme.primary
    Text(Formatters.speed(latest), style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
        fontWeight = FontWeight.Bold, color = color)
    if (!running) return
    var data by remember { mutableStateOf(emptyList<Double>()) }
    LaunchedEffect(Unit) {
        while (true) {
            data = (data.takeLast(29) + latest)
            kotlinx.coroutines.delay(1000)
        }
    }
    if (data.isEmpty()) return
    val peak = data.maxOrNull() ?: 0.0
    val avg = data.average()
    val summary = if (ar) "المتوسط ${Formatters.speed(avg)} · الذروة ${Formatters.speed(peak)}"
        else "Average ${Formatters.speed(avg)} · Peak ${Formatters.speed(peak)}"
    if (allowLiveMotion()) {
        val fill = androidx.compose.ui.graphics.Brush.verticalGradient(
            listOf(color.copy(alpha = .32f), color.copy(alpha = .015f)))
        Canvas(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(56.dp)) {
            val scale = peak.coerceAtLeast(1.0)
            val pad = 4.dp.toPx()
            fun y(value: Double) = pad + (size.height - pad * 2) * (1f - (value / scale).toFloat())
            val right = size.width - pad
            val step = (right - pad) / 29f
            val start = right - data.lastIndex * step
            val line = Path()
            val baseline = y(avg)
            drawLine(color.copy(alpha = .35f), Offset(0f, baseline), Offset(size.width, baseline), 1.dp.toPx())
            data.forEachIndexed { i, sample ->
                val x = start + step * i
                if (i == 0) line.moveTo(x, y(sample)) else line.lineTo(x, y(sample))
            }
            drawPath(line, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
            line.lineTo(right, size.height)
            line.lineTo(start, size.height)
            line.close()
            drawPath(line, fill)
            drawCircle(color, 3.dp.toPx(), Offset(right, y(data.last())))
        }
    }
    Text(summary, style = MaterialTheme.typography.labelMedium)
    Text(if (ar) "آخر ${data.size} ث" else "Last ${data.size} s",
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
}



/** Pure-JVM smart clipboard URL detector (ADM-030-C31, non-intrusive single-URL check). */
internal object ClipboardUrlDetector {
    fun extractNewUrl(rawClip: String?, lastDismissed: String?): String? {
        val text = rawClip?.trim().orEmpty()
        if (text.isEmpty() || text.length > 4096 || text.any { it.isWhitespace() }) return null
        val lower = text.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        val host = text.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        if (host.isBlank() || !host.contains('.')) return null
        if (lastDismissed != null && text == lastDismissed.trim()) return null
        return text
    }
}

/** Pure-JVM slice describing one HTTP connection's range & verified progress. */
internal data class SegmentVisualSlice(
    val startFraction: Float,
    val endFraction: Float,
    val doneFraction: Float,
)

internal fun computeSegmentSlices(
    segments: List<com.abdallahaler.admglass.db.Segment>,
    totalBytes: Long,
): List<SegmentVisualSlice> {
    if (segments.isEmpty() || totalBytes <= 0L) return emptyList()
    val denom = totalBytes.toDouble()
    return segments.sortedBy { it.start }.mapNotNull { seg ->
        val segLen = (seg.endExclusive - seg.start).coerceAtLeast(1L)
        val sFrac = (seg.start.toDouble() / denom).toFloat().coerceIn(0f, 1f)
        val eFrac = (seg.endExclusive.toDouble() / denom).toFloat().coerceIn(sFrac, 1f)
        val dFrac = (seg.saved.toDouble() / segLen.toDouble()).toFloat().coerceIn(0f, 1f)
        if (eFrac <= sFrac) null else SegmentVisualSlice(sFrac, eFrac, dFrac)
    }
}

/** AB Download Manager / Motrix-style multi-connection segment progress map. */
@Composable
internal fun SegmentProgressMap(
    segments: List<com.abdallahaler.admglass.db.Segment>,
    totalBytes: Long?,
    modifier: Modifier = Modifier,
) {
    val total = totalBytes?.takeIf { it > 0L } ?: return
    val slices = remember(segments, total) { computeSegmentSlices(segments, total) }
    if (slices.isEmpty()) return
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val divider = MaterialTheme.colorScheme.surfaceContainerHigh
    Canvas(modifier.fillMaxWidth().height(8.dp)) {
        val h = size.height
        val w = size.width
        drawRoundRect(track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2f, h / 2f))
        slices.forEach { sl ->
            val x0 = sl.startFraction * w
            val span = ((sl.endFraction - sl.startFraction) * w).coerceAtLeast(1f)
            val fillW = (span * sl.doneFraction).coerceIn(0f, span)
            if (fillW > 0.5f) {
                drawRect(
                    color = primary,
                    topLeft = Offset(x0, 0f),
                    size = androidx.compose.ui.geometry.Size(fillW, h),
                )
            }
            if (x0 > 1f) {
                drawLine(divider, Offset(x0, 0f), Offset(x0, h), strokeWidth = 1.dp.toPx())
            }
        }
    }
}

/** Compact live speed sparkline for active TaskCard rows (44×18dp). */
@Composable
internal fun MiniSpeedSparkline(
    rate: Double,
    modifier: Modifier = Modifier,
) {
    val latest = rate.takeIf { it.isFinite() && it > 0 } ?: 0.0
    val enabled = allowLiveMotion() && latest > 0
    if (!enabled) return
    val samples = remember { mutableStateOf(listOf<Double>()) }
    LaunchedEffect(latest) {
        samples.value = appendSample(samples.value, latest)
    }
    val data = samples.value
    if (data.size < 2) return
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier.size(width = 44.dp, height = 16.dp)) {
        val peak = data.maxOrNull()?.toFloat()?.coerceAtLeast(1f) ?: 1f
        val path = Path()
        val step = size.width / (data.size - 1).coerceAtLeast(1)
        data.forEachIndexed { idx, s ->
            val x = idx * step
            val y = size.height * (1f - (s.toFloat() / peak).coerceIn(0f, 1f))
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color.copy(alpha = 0.85f), style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round))
    }
}

/**
 * Liquid Glass Gen-2 animated fluid progress capsule (ADM-032-C33 Ultra):
 * Renders a sleek rounded glass track with a dual-phase cyan→blue→indigo liquid wave crest,
 * specular highlight rim, and glowing leading edge while active. Falls back cleanly to a
 * static gradient capsule when paused or in REDUCED motion mode.
 */
@Composable
internal fun LiquidWaveProgressBar(
    progress: Float,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val clamped = progress.coerceIn(0f, 1f)
    val animate = active && allowLiveMotion() && clamped > 0.002f && clamped < 0.999f
    val phase = if (animate) {
        val infinite = rememberInfiniteTransition(label = "liquid_wave")
        val p by infinite.animateFloat(
            initialValue = 0f,
            targetValue = (kotlin.math.PI * 2.0).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "wave_phase",
        )
        p
    } else 0f

    val track = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
    val c1 = androidx.compose.ui.graphics.Color(0xFF38BDF8)
    val c2 = androidx.compose.ui.graphics.Color(0xFF6366F1)
    val c3 = androidx.compose.ui.graphics.Color(0xFF67E8F9)

    Canvas(modifier.fillMaxWidth().height(8.dp).clip(CircleShape)) {
        val w = size.width
        val h = size.height
        val radius = h / 2f
        drawRoundRect(color = track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius))
        val fillW = (w * clamped).coerceIn(0f, w)
        if (fillW <= 1f) return@Canvas

        val brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
            colors = listOf(c2, c1, c3),
            startX = 0f,
            endX = fillW.coerceAtLeast(16f),
        )
        if (animate) {
            // Subtle traveling shimmer wave inside the filled capsule
            val waveShift = ((kotlin.math.sin(phase.toDouble()).toFloat() + 1f) * 0.5f) * fillW
            val clip = Path().apply {
                addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, fillW, h, androidx.compose.ui.geometry.CornerRadius(radius, radius)))
            }
            drawContext.canvas.save()
            drawContext.canvas.clipPath(clip)
            drawRect(brush = brush, size = androidx.compose.ui.geometry.Size(fillW, h))
            drawRect(
                brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
                    colors = listOf(
                        androidx.compose.ui.graphics.Color.Transparent,
                        androidx.compose.ui.graphics.Color.White.copy(alpha = 0.36f),
                        androidx.compose.ui.graphics.Color.Transparent,
                    ),
                    startX = waveShift - 28.dp.toPx(),
                    endX = waveShift + 28.dp.toPx(),
                ),
                size = androidx.compose.ui.geometry.Size(fillW, h),
            )
            // Soft top specular rim
            drawLine(
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.52f),
                start = androidx.compose.ui.geometry.Offset(radius, h * 0.24f),
                end = androidx.compose.ui.geometry.Offset((fillW - radius).coerceAtLeast(radius), h * 0.24f),
                strokeWidth = 1.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawContext.canvas.restore()
            // Glowing leading edge orb
            if (fillW > radius * 2f) {
                drawCircle(
                    color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f),
                    radius = h * 0.30f,
                    center = androidx.compose.ui.geometry.Offset(fillW - radius * 0.85f, h * 0.5f),
                )
            }
        } else {
            drawRoundRect(
                brush = brush,
                size = androidx.compose.ui.geometry.Size(fillW, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
            )
            drawLine(
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.38f),
                start = androidx.compose.ui.geometry.Offset(radius, h * 0.24f),
                end = androidx.compose.ui.geometry.Offset((fillW - radius).coerceAtLeast(radius), h * 0.24f),
                strokeWidth = 0.9.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}
