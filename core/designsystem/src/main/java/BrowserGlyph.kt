package com.abdallahaler.admglass.design

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Original 24-unit drawings. The accent moves independently of the outline.
 * Coordinates are physical, with directional glyphs chosen by the browser. */
enum class BrowserGlyph(val shell: String, val accent: String, val dx: Int, val dy: Int, val tilt: Int) {
    Home("M3 10Q3 9 4 8L10 3Q12 1.5 14 3L20 8Q21 9 21 10V18Q21 21 18 21H6Q3 21 3 18Z","M9 21V15Q9 13 11 13H13Q15 13 15 15V21",0,3,0),
    Bookmark("M5 6Q5 3 8 3H16Q19 3 19 6V20Q19 22 17 21L12 17.5L7 21Q5 22 5 20Z","M9 8H15",0,-3,-12),
    Share("M20.5 5.5A3 3 0 1 1 14.5 5.5A3 3 0 1 1 20.5 5.5ZM9 12A3 3 0 1 1 3 12A3 3 0 1 1 9 12ZM20.5 18.5A3 3 0 1 1 14.5 18.5A3 3 0 1 1 20.5 18.5Z","M8.6 10.5L14.9 7M8.6 13.5L14.9 17",-2,0,0),
    Copy("M7 15H6Q3 15 3 12V6Q3 3 6 3H12Q15 3 15 6V7","M8 11Q8 8 11 8H18Q21 8 21 11V18Q21 21 18 21H11Q8 21 8 18Z",-4,-4,0),
    External("M11 4H7Q3 4 3 8V17Q3 21 7 21H16Q20 21 20 17V13","M11 13L21 3M14 3H21V10",-3,3,0),
    Shield("M12 2L20 5V11Q20 18 12 22Q4 18 4 11V5Z","M8.5 11.5L11 14L16 9",0,2,-20),
    Block("M8 3H16L21 8V16L16 21H8L3 16V8Z","M8 12H16",0,0,90),
    Player("M6 4H18Q22 4 22 8V16Q22 20 18 20H6Q2 20 2 16V8Q2 4 6 4Z","M10 8.5L15.5 12L10 15.5Z",-3,0,0),
    Levels("M4 6H10M14 6H20M4 12H6M10 12H20M4 18H14M18 18H20","M12 4V8M8 10V14M16 16V20",2,0,0),
    Find("M16 10A6.5 6.5 0 1 1 3 10A6.5 6.5 0 1 1 16 10ZM14.5 15L21 21","M7 10H12",0,2,0),
    Script("M7 6L2 12L7 18M17 6L22 12L17 18","M14 4L10 20",0,0,30),
    Print("M6 7V3H18V7M6 17H3V10Q3 8 5 8H19Q21 8 21 10V17H18M17 11H18","M6 14H18V21H6Z",0,-4,0),
    Offline("M7 18H6A4 4 0 0 1 5 10A7 7 0 0 1 19 10A4 4 0 0 1 18 18H17","M12 11V21M8.5 17.5L12 21L15.5 17.5",0,-4,0),
    Source("M14 3H6Q4 3 4 5V19Q4 21 6 21H18Q20 21 20 19V9L14 3V9H20","M10 12L7.5 14.5L10 17M14 12L16.5 14.5L14 17",0,2,0),
    ClearHome("M3 10L12 2L21 10V18Q21 21 18 21H6Q3 21 3 18Z","M9 11L15 17M15 11L9 17",0,0,60),
    Desktop("M5 4H19Q22 4 22 7V14Q22 17 19 17H5Q2 17 2 14V7Q2 4 5 4ZM12 17V21M8 21H16","M6 13H18",0,-5,0),
    Moon("M21 14A9.5 9.5 0 1 1 10 3Q7 9 12 13Q16 16 21 14Z","M17 2L18 5L21 6L18 7L17 10L16 7L13 6L16 5Z",-2,2,-22),
    Star("M12 2L15 8L22 9L17 14L18 21L12 18L6 21L7 14L2 9L9 8Z","M10 11L12 10",0,-2,28),
    History("M3 10A9 9 0 1 1 5 18M3 5V10H8","M12 7V12L15.5 14",0,0,-95),
    Watch("M21.5 12A9.5 9.5 0 1 1 2.5 12A9.5 9.5 0 1 1 21.5 12Z","M10 8L16 12L10 16Z",-3,0,0),
    Private("M3 11L5 5Q6 3 9 4L12 5L15 4Q18 3 19 5L21 11ZM2 11H22","M10 17A3 3 0 1 1 4 17A3 3 0 1 1 10 17ZM14 17A3 3 0 1 0 20 17A3 3 0 1 0 14 17ZM10 17H14",0,-3,0),
    Duplicate("M7 16H6Q3 16 3 13V6Q3 3 6 3H13Q16 3 16 6V7M11 8H18Q21 8 21 11V18Q21 21 18 21H11Q8 21 8 18V11Q8 8 11 8Z","M14.5 11.5V17.5M11.5 14.5H17.5",0,0,65),
    Expand("M3 9V5Q3 3 5 3H9M21 15V19Q21 21 19 21H15","M15 3H21V9M21 3L15 9M3 15V21H9M3 21L9 15",0,0,-12),
    Search("M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10Z","M15 15L21 21",-2,-2,0),
    Campus("M2 8L12 3L22 8L12 13ZM6 10V17Q12 22 18 17V10","M22 9V16",-2,0,0),
    Pulse("M8 4H6Q3 4 3 7V17Q3 20 6 20H18Q21 20 21 17V7Q21 4 18 4H16","M2 12H7L10 7L14 17L17 12H22",-2,0,0),
    Tabs("M8 5H17Q21 5 21 9V17Q21 21 17 21H8Q4 21 4 17V9Q4 5 8 5Z","M3 7Q2 2 7 2H15M9 10H16",2,3,0),
    More("M4 4H10V10H4ZM14 4H20V10H14ZM4 14H10V20H4Z","M20 17A3 3 0 1 1 14 17A3 3 0 1 1 20 17Z",-3,-3,0),
    Add("M12 4V20","M4 12H20",0,0,90),
    Back("M4 12H21","M11 5L4 12L11 19",4,0,0),
    Forward("M3 12H20","M13 5L20 12L13 19",-4,0,0),
    Media("M3 5H21V19H3Z","M12 8V16M9 13L12 16L15 13",0,-3,0)
}

@Composable
fun BrowserSymbol(glyph: BrowserGlyph, ink: Color, accent: Color, pressed: Boolean = false,
                  delayMs: Int = 0, size: Dp = 24.dp, enter: Boolean = true) {
    val reduce = AppMotion.shouldReduceMotion()
    val shell = remember(glyph) { PathParser().parsePathString(glyph.shell).toPath() }
    val detail = remember(glyph) { PathParser().parsePathString(glyph.accent).toPath() }
    val phase = remember(glyph) { Animatable(if (enter && !reduce) 1f else 0f) }
    LaunchedEffect(glyph, pressed, reduce) {
        when {
            reduce -> phase.snapTo(0f)
            pressed -> phase.animateTo(.72f, tween(90))
            phase.value != 0f -> {
                if (phase.value == 1f) kotlinx.coroutines.delay(delayMs.toLong())
                phase.animateTo(0f, spring(dampingRatio = .67f, stiffness = 230f))
            }
        }
    }
    Canvas(Modifier.size(size)) {
        val v = phase.value
        val stroke = Stroke(1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(this.size.width / 24f * (1f - .09f*v), pivot = Offset.Zero) {
            translate(1.08f*v, 1.08f*v) {
                drawPath(shell, ink.copy(alpha = ink.alpha * .11f))
                drawPath(shell, ink, style = stroke)
                translate(glyph.dx*v, glyph.dy*v) {
                    rotate(glyph.tilt*v, Offset(12f, 12f)) {
                        drawPath(detail, accent.copy(alpha = accent.alpha * .24f))
                        drawPath(detail, accent, style = stroke)
                    }
                }
            }
        }
    }
}
