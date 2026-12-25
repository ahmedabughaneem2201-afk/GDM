package com.abdallahaler.admglass.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Lightweight, crisp stroke icons for ADM Glass (no icon-font or extended-pack bloat). */
enum class AdmIcon {
    Downloads, Browser, Files, Settings,
    Add, Play, ResumeDownload, Pause, Stop, Retry, RefreshLink, More,
    Link, Folder, Check, Alert, Trash, Paste, Open,
    Palette, Droplet, Lab, Speed, Update, Shield,
    Video, Subtitle, Repair,
    Back, Forward, Home, Search, Share, Bookmark, Close, Tabs
}

@Composable
fun GlassIcon(
    icon: AdmIcon,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    tint: Color = LocalContentColor.current,
) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(x * w / 24f, y * h / 24f)

        when (icon) {
            AdmIcon.Downloads -> {
                drawLine(tint, p(12f, 3f), p(12f, 15f), stroke.width, StrokeCap.Round)
                val arrow = Path().apply {
                    moveTo(p(7f, 10f).x, p(7f, 10f).y)
                    lineTo(p(12f, 15f).x, p(12f, 15f).y)
                    lineTo(p(17f, 10f).x, p(17f, 10f).y)
                }
                drawPath(arrow, tint, style = stroke)
                val tray = Path().apply {
                    moveTo(p(4f, 17f).x, p(4f, 17f).y)
                    lineTo(p(4f, 20f).x, p(4f, 20f).y)
                    lineTo(p(20f, 20f).x, p(20f, 20f).y)
                    lineTo(p(20f, 17f).x, p(20f, 17f).y)
                }
                drawPath(tray, tint, style = stroke)
            }
            AdmIcon.Browser -> {
                drawCircle(tint, radius = w * 0.375f, center = p(12f, 12f), style = stroke)
                drawLine(tint, p(3f, 12f), p(21f, 12f), stroke.width, StrokeCap.Round)
                drawOval(tint, topLeft = p(8f, 3f), size = Size(w * 8f / 24f, h * 18f / 24f), style = stroke)
            }
            AdmIcon.Files -> {
                val path = Path().apply {
                    moveTo(p(3f, 7f).x, p(3f, 7f).y)
                    lineTo(p(3f, 19f).x, p(3f, 19f).y)
                    lineTo(p(21f, 19f).x, p(21f, 19f).y)
                    lineTo(p(21f, 9f).x, p(21f, 9f).y)
                    lineTo(p(11f, 9f).x, p(11f, 9f).y)
                    lineTo(p(9f, 6f).x, p(9f, 6f).y)
                    lineTo(p(3f, 6f).x, p(3f, 6f).y)
                    close()
                }
                drawPath(path, tint, style = stroke)
            }
            AdmIcon.Settings -> {
                drawCircle(tint, radius = w * 0.14f, center = p(12f, 12f), style = stroke)
                drawCircle(tint, radius = w * 0.34f, center = p(12f, 12f), style = stroke)
                for (a in 0 until 8) {
                    val rad = a * Math.PI / 4.0
                    val x1 = 12f + (8.2f * kotlin.math.cos(rad)).toFloat()
                    val y1 = 12f + (8.2f * kotlin.math.sin(rad)).toFloat()
                    val x2 = 12f + (10.5f * kotlin.math.cos(rad)).toFloat()
                    val y2 = 12f + (10.5f * kotlin.math.sin(rad)).toFloat()
                    drawLine(tint, p(x1, y1), p(x2, y2), stroke.width, StrokeCap.Round)
                }
            }
            AdmIcon.Add -> {
                drawLine(tint, p(12f, 5f), p(12f, 19f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(5f, 12f), p(19f, 12f), stroke.width, StrokeCap.Round)
            }
            AdmIcon.Play -> {
                val tri = Path().apply {
                    moveTo(p(7.5f, 5f).x, p(7.5f, 5f).y)
                    lineTo(p(19.5f, 12f).x, p(19.5f, 12f).y)
                    lineTo(p(7.5f, 19f).x, p(7.5f, 19f).y)
                    close()
                }
                drawPath(tri, tint, style = stroke)
            }
            AdmIcon.ResumeDownload -> {
                // Vertical start bar + forward triangle (distinct from media Play!)
                drawLine(tint, p(5.5f, 5.5f), p(5.5f, 18.5f), stroke.width * 1.15f, StrokeCap.Round)
                val tri = Path().apply {
                    moveTo(p(10f, 5.5f).x, p(10f, 5.5f).y)
                    lineTo(p(19.5f, 12f).x, p(19.5f, 12f).y)
                    lineTo(p(10f, 18.5f).x, p(10f, 18.5f).y)
                    close()
                }
                drawPath(tri, tint, style = stroke)
            }
            AdmIcon.Pause -> {
                drawLine(tint, p(8.5f, 5.5f), p(8.5f, 18.5f), stroke.width * 1.25f, StrokeCap.Round)
                drawLine(tint, p(15.5f, 5.5f), p(15.5f, 18.5f), stroke.width * 1.25f, StrokeCap.Round)
            }
            AdmIcon.Stop -> {
                drawRoundRect(
                    tint,
                    topLeft = p(6.5f, 6.5f),
                    size = Size(w * 11f / 24f, h * 11f / 24f),
                    cornerRadius = CornerRadius(w * 0.08f),
                    style = stroke,
                )
            }
            AdmIcon.Retry -> {
                drawArc(tint, startAngle = -60f, sweepAngle = 290f, useCenter = false, topLeft = p(4.5f, 4.5f), size = Size(w * 15f / 24f, h * 15f / 24f), style = stroke)
                val head = Path().apply {
                    moveTo(p(16f, 4f).x, p(16f, 4f).y)
                    lineTo(p(19.5f, 7.5f).x, p(19.5f, 7.5f).y)
                    lineTo(p(15.5f, 9f).x, p(15.5f, 9f).y)
                }
                drawPath(head, tint, style = stroke)
            }
            AdmIcon.RefreshLink -> {
                drawRoundRect(tint, topLeft = p(3f, 8.5f), size = Size(w * 8f / 24f, h * 7f / 24f), cornerRadius = CornerRadius(w * 0.14f), style = stroke)
                drawArc(tint, startAngle = -55f, sweepAngle = 260f, useCenter = false, topLeft = p(11.5f, 6.5f), size = Size(w * 10f / 24f, h * 10f / 24f), style = stroke)
                val arrow = Path().apply {
                    moveTo(p(19.5f, 5.5f).x, p(19.5f, 5.5f).y)
                    lineTo(p(21.5f, 8.5f).x, p(21.5f, 8.5f).y)
                    lineTo(p(18.5f, 9.5f).x, p(18.5f, 9.5f).y)
                }
                drawPath(arrow, tint, style = stroke)
            }
            AdmIcon.More -> {
                val r = w * 0.065f
                drawCircle(tint, r, p(12f, 5.5f))
                drawCircle(tint, r, p(12f, 12f))
                drawCircle(tint, r, p(12f, 18.5f))
            }
            AdmIcon.Link -> {
                drawRoundRect(tint, topLeft = p(3f, 8f), size = Size(w * 9f / 24f, h * 8f / 24f), cornerRadius = CornerRadius(w * 0.16f), style = stroke)
                drawRoundRect(tint, topLeft = p(12f, 8f), size = Size(w * 9f / 24f, h * 8f / 24f), cornerRadius = CornerRadius(w * 0.16f), style = stroke)
            }
            AdmIcon.Folder -> {
                val path = Path().apply {
                    moveTo(p(3f, 7f).x, p(3f, 7f).y)
                    lineTo(p(3f, 19f).x, p(3f, 19f).y)
                    lineTo(p(21f, 19f).x, p(21f, 19f).y)
                    lineTo(p(21f, 9f).x, p(21f, 9f).y)
                    lineTo(p(11f, 9f).x, p(11f, 9f).y)
                    lineTo(p(9f, 6f).x, p(9f, 6f).y)
                    lineTo(p(3f, 6f).x, p(3f, 6f).y)
                    close()
                }
                drawPath(path, tint, style = stroke)
            }
            AdmIcon.Check -> {
                val chk = Path().apply {
                    moveTo(p(5f, 12.5f).x, p(5f, 12.5f).y)
                    lineTo(p(10f, 17.5f).x, p(10f, 17.5f).y)
                    lineTo(p(19f, 7f).x, p(19f, 7f).y)
                }
                drawPath(chk, tint, style = stroke)
            }
            AdmIcon.Alert -> {
                drawCircle(tint, radius = w * 0.375f, center = p(12f, 12f), style = stroke)
                drawLine(tint, p(12f, 8f), p(12f, 13f), stroke.width, StrokeCap.Round)
                drawCircle(tint, w * 0.055f, p(12f, 16.5f))
            }
            AdmIcon.Trash -> {
                drawLine(tint, p(4f, 7f), p(20f, 7f), stroke.width, StrokeCap.Round)
                drawRoundRect(tint, topLeft = p(6f, 7f), size = Size(w * 12f / 24f, h * 13f / 24f), cornerRadius = CornerRadius(w * 0.08f), style = stroke)
                drawLine(tint, p(9f, 4f), p(15f, 4f), stroke.width, StrokeCap.Round)
            }
            AdmIcon.Paste -> {
                drawRoundRect(tint, topLeft = p(5f, 5f), size = Size(w * 14f / 24f, h * 16f / 24f), cornerRadius = CornerRadius(w * 0.1f), style = stroke)
                drawRoundRect(tint, topLeft = p(8.5f, 3f), size = Size(w * 7f / 24f, h * 3.5f / 24f), cornerRadius = CornerRadius(w * 0.06f), style = stroke)
            }
            AdmIcon.Open -> {
                drawRoundRect(tint, topLeft = p(4f, 6f), size = Size(w * 14f / 24f, h * 14f / 24f), cornerRadius = CornerRadius(w * 0.1f), style = stroke)
                drawLine(tint, p(11f, 13f), p(20f, 4f), stroke.width, StrokeCap.Round)
                val head = Path().apply {
                    moveTo(p(15f, 4f).x, p(15f, 4f).y)
                    lineTo(p(20f, 4f).x, p(20f, 4f).y)
                    lineTo(p(20f, 9f).x, p(20f, 9f).y)
                }
                drawPath(head, tint, style = stroke)
            }
            AdmIcon.Palette -> {
                drawCircle(tint, radius = w * 0.38f, center = p(12f, 12f), style = stroke)
                drawCircle(tint, radius = w * 0.06f, center = p(9f, 9.5f))
                drawCircle(tint, radius = w * 0.06f, center = p(14.5f, 8.5f))
                drawCircle(tint, radius = w * 0.06f, center = p(16f, 13.5f))
                drawCircle(tint, radius = w * 0.06f, center = p(9.5f, 15f))
            }
            AdmIcon.Droplet -> {
                val drop = Path().apply {
                    moveTo(p(12f, 3.5f).x, p(12f, 3.5f).y)
                    cubicTo(p(12f, 3.5f).x, p(12f, 3.5f).y, p(6f, 11.5f).x, p(6f, 11.5f).y, p(6f, 14.5f).x, p(6f, 14.5f).y)
                    cubicTo(p(6f, 18.2f).x, p(6f, 18.2f).y, p(8.7f, 20.5f).x, p(8.7f, 20.5f).y, p(12f, 20.5f).x, p(12f, 20.5f).y)
                    cubicTo(p(15.3f, 20.5f).x, p(15.3f, 20.5f).y, p(18f, 18.2f).x, p(18f, 18.2f).y, p(18f, 14.5f).x, p(18f, 14.5f).y)
                    cubicTo(p(18f, 11.5f).x, p(18f, 11.5f).y, p(12f, 3.5f).x, p(12f, 3.5f).y, p(12f, 3.5f).x, p(12f, 3.5f).y)
                    close()
                }
                drawPath(drop, tint, style = stroke)
            }
            AdmIcon.Lab -> {
                val flask = Path().apply {
                    moveTo(p(9f, 3.5f).x, p(9f, 3.5f).y)
                    lineTo(p(15f, 3.5f).x, p(15f, 3.5f).y)
                    moveTo(p(10f, 3.5f).x, p(10f, 3.5f).y)
                    lineTo(p(10f, 9.5f).x, p(10f, 9.5f).y)
                    lineTo(p(5f, 18.5f).x, p(5f, 18.5f).y)
                    lineTo(p(19f, 18.5f).x, p(19f, 18.5f).y)
                    lineTo(p(14f, 9.5f).x, p(14f, 9.5f).y)
                    lineTo(p(14f, 3.5f).x, p(14f, 3.5f).y)
                }
                drawPath(flask, tint, style = stroke)
                drawLine(tint, p(7.5f, 15f), p(16.5f, 15f), stroke.width, StrokeCap.Round)
            }
            AdmIcon.Speed -> {
                drawArc(tint, startAngle = 150f, sweepAngle = 240f, useCenter = false, topLeft = p(3.5f, 4.5f), size = Size(w * 17f / 24f, h * 17f / 24f), style = stroke)
                drawLine(tint, p(12f, 13.5f), p(16.5f, 8.5f), stroke.width, StrokeCap.Round)
                drawCircle(tint, w * 0.065f, p(12f, 13.5f))
            }
            AdmIcon.Update -> {
                drawArc(tint, startAngle = -45f, sweepAngle = 270f, useCenter = false, topLeft = p(4f, 4f), size = Size(w * 16f / 24f, h * 16f / 24f), style = stroke)
                drawLine(tint, p(12f, 8f), p(12f, 16f), stroke.width, StrokeCap.Round)
                val up = Path().apply {
                    moveTo(p(8.5f, 11.5f).x, p(8.5f, 11.5f).y)
                    lineTo(p(12f, 8f).x, p(12f, 8f).y)
                    lineTo(p(15.5f, 11.5f).x, p(15.5f, 11.5f).y)
                }
                drawPath(up, tint, style = stroke)
            }
            AdmIcon.Shield -> {
                val sh = Path().apply {
                    moveTo(p(12f, 3f).x, p(12f, 3f).y)
                    lineTo(p(19.5f, 6f).x, p(19.5f, 6f).y)
                    lineTo(p(19.5f, 12.5f).x, p(19.5f, 12.5f).y)
                    cubicTo(p(19.5f, 17f).x, p(19.5f, 17f).y, p(12f, 20.8f).x, p(12f, 20.8f).y, p(12f, 20.8f).x, p(12f, 20.8f).y)
                    cubicTo(p(12f, 20.8f).x, p(12f, 20.8f).y, p(4.5f, 17f).x, p(4.5f, 17f).y, p(4.5f, 12.5f).x, p(4.5f, 12.5f).y)
                    lineTo(p(4.5f, 6f).x, p(4.5f, 6f).y)
                    close()
                }
                drawPath(sh, tint, style = stroke)
            }
            AdmIcon.Video -> {
                drawRoundRect(tint, topLeft = p(3f, 6f), size = Size(w * 13f / 24f, h * 12f / 24f), cornerRadius = CornerRadius(w * 0.1f), style = stroke)
                val lens = Path().apply {
                    moveTo(p(16f, 10f).x, p(16f, 10f).y)
                    lineTo(p(21f, 7.5f).x, p(21f, 7.5f).y)
                    lineTo(p(21f, 16.5f).x, p(21f, 16.5f).y)
                    lineTo(p(16f, 14f).x, p(16f, 14f).y)
                    close()
                }
                drawPath(lens, tint, style = stroke)
            }
            AdmIcon.Subtitle -> {
                drawRoundRect(tint, topLeft = p(3f, 5.5f), size = Size(w * 18f / 24f, h * 13f / 24f), cornerRadius = CornerRadius(w * 0.1f), style = stroke)
                drawLine(tint, p(6.5f, 12.5f), p(11.5f, 12.5f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(14f, 12.5f), p(17.5f, 12.5f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(6.5f, 15.5f), p(15f, 15.5f), stroke.width, StrokeCap.Round)
            }
            AdmIcon.Repair -> {
                drawLine(tint, p(6f, 18f), p(14.5f, 9.5f), stroke.width * 1.1f, StrokeCap.Round)
                drawArc(tint, startAngle = -140f, sweepAngle = 250f, useCenter = false, topLeft = p(12f, 3.5f), size = Size(w * 8.5f / 24f, h * 8.5f / 24f), style = stroke)
            }
            AdmIcon.Back -> {
                val chev = Path().apply {
                    moveTo(p(15f, 5f).x, p(15f, 5f).y)
                    lineTo(p(8f, 12f).x, p(8f, 12f).y)
                    lineTo(p(15f, 19f).x, p(15f, 19f).y)
                }
                drawPath(chev, tint, style = stroke)
            }
            AdmIcon.Forward -> {
                val chev = Path().apply {
                    moveTo(p(9f, 5f).x, p(9f, 5f).y)
                    lineTo(p(16f, 12f).x, p(16f, 12f).y)
                    lineTo(p(9f, 19f).x, p(9f, 19f).y)
                }
                drawPath(chev, tint, style = stroke)
            }
            AdmIcon.Home -> {
                val roof = Path().apply {
                    moveTo(p(3.5f, 11f).x, p(3.5f, 11f).y)
                    lineTo(p(12f, 4f).x, p(12f, 4f).y)
                    lineTo(p(20.5f, 11f).x, p(20.5f, 11f).y)
                }
                drawPath(roof, tint, style = stroke)
                val body = Path().apply {
                    moveTo(p(6f, 10f).x, p(6f, 10f).y)
                    lineTo(p(6f, 19.5f).x, p(6f, 19.5f).y)
                    lineTo(p(18f, 19.5f).x, p(18f, 19.5f).y)
                    lineTo(p(18f, 10f).x, p(18f, 10f).y)
                }
                drawPath(body, tint, style = stroke)
            }
            AdmIcon.Search -> {
                drawCircle(tint, radius = w * 0.27f, center = p(10.5f, 10.5f), style = stroke)
                drawLine(tint, p(15.2f, 15.2f), p(20f, 20f), stroke.width * 1.1f, StrokeCap.Round)
            }
            AdmIcon.Share -> {
                drawCircle(tint, radius = w * 0.1f, center = p(18f, 5.5f), style = stroke)
                drawCircle(tint, radius = w * 0.1f, center = p(6f, 12f), style = stroke)
                drawCircle(tint, radius = w * 0.1f, center = p(18f, 18.5f), style = stroke)
                drawLine(tint, p(8.2f, 10.8f), p(15.8f, 6.7f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(8.2f, 13.2f), p(15.8f, 17.3f), stroke.width, StrokeCap.Round)
            }
            AdmIcon.Bookmark -> {
                val bm = Path().apply {
                    moveTo(p(6f, 4f).x, p(6f, 4f).y)
                    lineTo(p(18f, 4f).x, p(18f, 4f).y)
                    lineTo(p(18f, 20f).x, p(18f, 20f).y)
                    lineTo(p(12f, 15.5f).x, p(12f, 15.5f).y)
                    lineTo(p(6f, 20f).x, p(6f, 20f).y)
                    close()
                }
                drawPath(bm, tint, style = stroke)
            }
            AdmIcon.Close -> {
                drawLine(tint, p(6.5f, 6.5f), p(17.5f, 17.5f), stroke.width * 1.1f, StrokeCap.Round)
                drawLine(tint, p(17.5f, 6.5f), p(6.5f, 17.5f), stroke.width * 1.1f, StrokeCap.Round)
            }
            AdmIcon.Tabs -> {
                drawRoundRect(tint, topLeft = p(4.5f, 6.5f), size = Size(w * 12f / 24f, h * 12f / 24f), cornerRadius = CornerRadius(w * 0.12f), style = stroke)
                val back = Path().apply {
                    moveTo(p(8f, 4f).x, p(8f, 4f).y)
                    lineTo(p(19.5f, 4f).x, p(19.5f, 4f).y)
                    lineTo(p(19.5f, 15.5f).x, p(19.5f, 15.5f).y)
                }
                drawPath(back, tint, style = stroke)
            }
        }
    }
}
