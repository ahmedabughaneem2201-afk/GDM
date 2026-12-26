package com.abdallahaler.admglass.browser

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abdallahaler.admglass.design.*

internal data class BrowserAction(
    val glyph: BrowserGlyph, val label: String, val count: Int? = null,
    val enabled: Boolean = true, val selected: Boolean? = null, val run: () -> Unit
)

internal fun browserColumns(width: Float, fontScale: Float): Int =
    if (width >= 288f * fontScale.coerceAtLeast(1f)) 2 else 1

@Composable
private fun symbolColors(glyph: BrowserGlyph): Pair<Color, Color> {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .36f
    return when (glyph) {
        BrowserGlyph.Shield, BrowserGlyph.Block, BrowserGlyph.Levels, BrowserGlyph.Private,
        BrowserGlyph.History, BrowserGlyph.Copy, BrowserGlyph.Pulse ->
            if (dark) Color(0xFF78DFCC) to Color(0xFFB0F5E5) else Color(0xFF00665C) to Color(0xFF008174)
        BrowserGlyph.Bookmark, BrowserGlyph.Star, BrowserGlyph.Moon, BrowserGlyph.Campus ->
            if (dark) Color(0xFFFFC17F) to Color(0xFFFFDC9B) else Color(0xFF945000) to Color(0xFFA85A00)
        BrowserGlyph.Share, BrowserGlyph.Desktop, BrowserGlyph.Duplicate, BrowserGlyph.Watch,
        BrowserGlyph.Offline, BrowserGlyph.Print ->
            if (dark) Color(0xFF8DBFFF) to Color(0xFFBCE0FF) else Color(0xFF1F55AC) to Color(0xFF1566AD)
        else -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onSurface
    }
}

@Composable
internal fun ActionSection(title: String, entries: List<BrowserAction>, quick: Boolean = false,
                           dismiss: () -> Unit) {
    val palette = MaterialTheme.colorScheme
    if (!quick) Text(title, color = palette.onSurfaceVariant, fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fontScale = LocalDensity.current.fontScale
        val columns = if (quick) entries.size else browserColumns(maxWidth.value, fontScale)
        val compact = quick && (maxWidth.value < entries.size * 58 * fontScale || fontScale > 1.25f)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            entries.chunked(columns).forEachIndexed { row, actions ->
                Row(Modifier.fillMaxWidth().then(if (compact) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                    .height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(if (quick) 4.dp else 8.dp)) {
                    actions.forEachIndexed { index, item ->
                        key(item.glyph) {
                            val source = remember { MutableInteractionSource() }
                            val pressed by source.collectIsPressedAsState()
                            val (ink, detail) = symbolColors(item.glyph)
                            val opacity = if (item.enabled) 1f else .5f
                            val selected = item.selected == true
                            val shape = RoundedCornerShape(18.dp)
                            val tile = (if (compact) Modifier.widthIn(min = 68.dp) else Modifier.weight(1f))
                                .fillMaxHeight().heightIn(min = 56.dp).clip(shape)
                                .background(when {
                                    quick -> Color.Transparent
                                    selected -> ink.copy(alpha = .14f)
                                    else -> palette.surfaceContainerHigh
                                })
                                .then(if (selected && !quick) Modifier.border(1.dp, ink.copy(alpha=.45f), shape) else Modifier)
                                .semantics(mergeDescendants = true) { item.selected?.let { this.selected = it } }
                                .clickable(interactionSource = source, indication = LocalIndication.current,
                                    role = Role.Button, enabled = item.enabled) { dismiss(); item.run() }
                            @Composable fun symbol() {
                                BrowserSymbol(item.glyph, ink.copy(alpha = opacity), detail.copy(alpha = opacity),
                                    pressed, 90 + (row * columns + index).coerceAtMost(6) * 35,
                                    size = if (quick) 25.dp else 23.dp)
                            }
                            if (quick) {
                                Column(tile.padding(horizontal = 2.dp, vertical = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(Modifier.size(48.dp).clip(CircleShape)
                                        .background(ink.copy(alpha = if (selected) .25f else .115f))
                                        .border(1.dp, ink.copy(alpha = .20f), CircleShape),
                                        contentAlignment = Alignment.Center) { symbol() }
                                    Text(item.label, color = palette.onSurface.copy(alpha = opacity),
                                        style = MaterialTheme.typography.labelMedium)
                                }
                            } else {
                                Row(tile.padding(horizontal = 11.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                    symbol()
                                    Text(item.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                                        color = palette.onSurface)
                                    if (item.count != null || selected) {
                                        Box(Modifier.clip(CircleShape).background(ink.copy(alpha = .13f))
                                            .padding(horizontal = 6.dp, vertical = 3.dp)) {
                                            if (item.count != null) Text(item.count.toString(), color = ink,
                                                style = MaterialTheme.typography.labelSmall)
                                            else GlassIcon(AdmIcon.Check, size = 14.dp, tint = ink)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (actions.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
