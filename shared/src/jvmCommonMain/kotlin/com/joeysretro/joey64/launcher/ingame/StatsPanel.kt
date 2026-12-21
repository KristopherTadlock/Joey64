package com.joeysretro.joey64.launcher.ingame

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.joeysretro.joey64.launcher.theme.Rubik
import com.joeysretro.joey64.onscreen.StatsRow
import com.joeysretro.joey64.onscreen.StatsText

/**
 * One stats reading for [StatsPanel]: [rows] from StatsText, the frame-time [bars] (first [barCount]
 * count) for the graph row, [contentFps] for its refresh line. [side]: down the side (name left,
 * number right) rather than the corner's one-line rows. [sideRoomPx]: the black bar's room, 0 when
 * the picture fills the width; the text shrinks to fit it as StatsView.fitSide did.
 */
data class StatsFrame(
    val rows: List<StatsRow>,
    val bars: List<Float> = emptyList(),
    val barCount: Int = 0,
    val contentFps: Double = 60.0,
    val side: Boolean = true,
    val alignRight: Boolean = true,
    val textSp: Float = 13f,
    val lineGraph: Boolean = true,
    /** AMOLED black in the black bar: no panel behind the stats. */
    val black: Boolean = false,
    val sideRoomPx: Float = 0f,
)

/**
 * The stats panel (item 10 section 10), shared Compose replacing StatsView's Canvas on both platforms:
 * the corner and side-bar layouts, text size, panel, line graph and THIS GAME section, with StatsView's
 * sizes, colours and layout rules. A field that can't be measured is left out by StatsText, not zero.
 */
@Composable
fun StatsPanel(frame: StatsFrame, modifier: Modifier = Modifier) {
    if (frame.rows.isEmpty()) return
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    // Side fit: shrink in steps to no smaller than Small's side text, then narrow the padding (tight).
    // The size only shrinks during a play (StatsView.sideScale); a new size/room starts again.
    var scaleCap by remember(frame.textSp, frame.sideRoomPx) { mutableFloatStateOf(1f) }
    val fit = remember(frame.rows, frame.textSp, frame.side, frame.sideRoomPx, density, scaleCap) {
        if (!frame.side || frame.sideRoomPx <= 0f) SideFit(1f, tight = false, fits = false)
        else fitSide(frame, measurer, density.density, scaleCap)
    }
    LaunchedEffect(fit.scale) { if (fit.scale < scaleCap) scaleCap = fit.scale }
    val black = frame.black && fit.fits
    val panel = if (black) Modifier else Modifier.background(Color(8, 12, 28, 140), RoundedCornerShape(8.dp))
    // The corner panel only grows for these rows (StatsView.cornerW), so its padding stays even.
    var cornerW by remember(frame.textSp, frame.alignRight, frame.rows.size) { mutableFloatStateOf(0f) }
    val cornerMin = if (frame.side || cornerW <= 0f) Modifier
        else Modifier.width(with(density) { cornerW.toDp() })
    Box(modifier.then(panel).padding(horizontal = if (frame.side && fit.tight) 4.dp else if (frame.side) 7.dp else 8.dp, vertical = 6.dp)) {
        if (frame.side) SideRows(frame, fit.scale)
        else Box(cornerMin.onSizeChanged { if (it.width > cornerW) cornerW = it.width.toFloat() }) {
            CornerRows(frame)
        }
    }
}

private data class SideFit(val scale: Float, val tight: Boolean, val fits: Boolean)

private fun sideStyles(textSp: Float, scale: Float): Triple<TextStyle, TextStyle, TextStyle> {
    val base = textSp * 12f / 13f * scale
    val name = TextStyle(fontFamily = Rubik, fontSize = base.sp, color = DIM, fontFeatureSettings = "tnum")
    val value = name.copy(fontWeight = FontWeight.Bold, color = Color.White)
    val head = TextStyle(fontFamily = Rubik, fontSize = (base * 10.5f / 12f).sp, color = HEAD, letterSpacing = (base * 0.03f).sp)
    return Triple(name, value, head)
}

private fun fitSide(frame: StatsFrame, measurer: androidx.compose.ui.text.TextMeasurer, density: Float, cap: Float): SideFit {
    fun width(scale: Float, tight: Boolean): Float {
        val (name, value, head) = sideStyles(frame.textSp, scale)
        val quiet = name.copy(fontSize = (frame.textSp * 12f / 13f * scale * 11f / 12f).sp)
        var w = if (frame.rows.any { it.graph }) frame.textSp * 12f / 13f * scale * density * 7f else 0f
        for (r in frame.rows) {
            val rw = when {
                r.value != null -> measurer.measure(r.text, name, softWrap = false).size.width +
                    (if (tight) 4 else 6) * density + measurer.measure(r.value, value, softWrap = false).size.width
                r.heading -> measurer.measure(r.text, head, softWrap = false).size.width
                r.dim -> measurer.measure(r.text, quiet, softWrap = false).size.width
                else -> 0f
            }
            w = maxOf(w, rw.toFloat())
        }
        // Spare, so a number growing a digit doesn't move the panel each tick; padding both sides.
        return w + (if (tight) 0 else 4) * density + 2 * (if (tight) 4 else 7) * density
    }
    val room = frame.sideRoomPx
    if (width(cap, tight = false) <= room) return SideFit(cap, tight = false, fits = true)
    // No smaller than Small's side text, or the size picked when that is smaller (Extra small).
    val min = minOf(11f, frame.textSp) / frame.textSp
    var s = cap
    while (s > min) {
        s = maxOf(min, s - 0.04f)
        if (width(s, tight = false) <= room) return SideFit(s, tight = false, fits = true)
    }
    return SideFit(min, tight = true, fits = width(min, tight = true) <= room)
}

@Composable
private fun SideRows(frame: StatsFrame, scale: Float) {
    val (name, value, head) = sideStyles(frame.textSp, scale)
    val base = frame.textSp * 12f / 13f * scale
    val quiet = name.copy(fontSize = (base * 11f / 12f).sp)
    // The graph spans the panel's content width (StatsView.drawSide), at least the mockup's 84 at 12.
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current.density
    val contentW = remember(frame.rows, scale, density) {
        var w = if (frame.rows.any { it.graph }) base * density * 7f else 0f
        for (r in frame.rows) {
            val rw = when {
                r.value != null -> measurer.measure(r.text, name, softWrap = false).size.width + 6 * density +
                    measurer.measure(r.value, value, softWrap = false).size.width
                r.heading -> measurer.measure(r.text, head, softWrap = false).size.width
                r.dim -> measurer.measure(r.text, quiet, softWrap = false).size.width
                else -> 0f
            }
            w = maxOf(w, rw.toFloat())
        }
        w / density
    }
    Column {
        for (r in frame.rows) {
            when {
                r.graph -> Box(Modifier.padding(vertical = 3.5.dp)) {
                    StatsGraph(frame, Modifier.size(width = contentW.dp, height = (base * 3f).dp))
                }
                r.gap -> Spacer(Modifier.height((base * 7f / 12f).dp))
                r.value != null -> Row(Modifier.height((base * 1.38f).dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(r.text, style = name, maxLines = 1, softWrap = false)
                    Spacer(Modifier.weight(1f).width(6.dp))
                    Text(r.value, style = value, maxLines = 1, softWrap = false)
                }
                else -> Box(Modifier.height((base * 1.38f).dp), contentAlignment = Alignment.CenterStart) {
                    Text(r.text, style = if (r.heading) head else quiet, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun CornerRows(frame: StatsFrame) {
    val shadow = Shadow(Color.Black, Offset.Zero, blurRadius = 3f)
    val paint = TextStyle(fontFamily = Rubik, fontWeight = FontWeight.Bold, fontSize = frame.textSp.sp,
        color = Color.White, fontFeatureSettings = "tnum", shadow = shadow)
    val dim = paint.copy(fontWeight = FontWeight.Normal, color = DIM)
    Column(horizontalAlignment = if (frame.alignRight) Alignment.End else Alignment.Start) {
        for (r in frame.rows) {
            if (r.graph) Box(Modifier.padding(vertical = 3.dp)) {
                StatsGraph(frame, Modifier.size(width = (150f / 13f * frame.textSp).dp, height = (26f / 13f * frame.textSp).dp))
            } else Text(r.text, style = if (r.dim) dim else paint, maxLines = 1, softWrap = false)
        }
    }
}

/** The frame times as a line (green, red where a frame was slow) or bars; dashed: one refresh; top: two. */
@Composable
private fun StatsGraph(frame: StatsFrame, modifier: Modifier = Modifier) {
    val density = LocalDensity.current.density
    Canvas(modifier) {
        val bars = frame.bars
        val count = frame.barCount.coerceIn(0, bars.size)
        if (count == 0 || bars.isEmpty()) return@Canvas
        val refreshMs = if (frame.contentFps > 0) 1000.0 / frame.contentFps else 1000.0 / 60
        val top33 = refreshMs * 2 // the graph's full height: two refreshes
        drawRect(Color(0, 0, 0, 90), size = size)
        // Newest on the right; a short run (game just started) fills from the right.
        val start = bars.size - count
        if (frame.lineGraph) {
            val dx = size.width / (bars.size - 1).coerceAtLeast(1)
            fun yOf(v: Float) = size.height - (v / top33).toFloat().coerceIn(0f, 1f) * size.height
            for (i in 1 until count) {
                val slow = StatsText.slow(bars[i], refreshMs) || StatsText.slow(bars[i - 1], refreshMs)
                drawLine(if (slow) SLOW else ON_TIME,
                    Offset((start + i - 1) * dx, yOf(bars[i - 1])), Offset((start + i) * dx, yOf(bars[i])),
                    strokeWidth = 1.6f * density, cap = StrokeCap.Round)
            }
        } else {
            val w = size.width / bars.size.coerceAtLeast(1)
            for (i in 0 until count) {
                val v = bars[i]
                val bh = (v / top33).toFloat().coerceIn(0.05f, 1f) * size.height
                drawRect(if (StatsText.slow(v, refreshMs)) SLOW else ON_TIME,
                    Offset((start + i) * w, size.height - bh),
                    androidx.compose.ui.geometry.Size(w - 0.6f * density.coerceAtMost(1f), bh))
            }
        }
        val y = size.height - (refreshMs / top33).toFloat() * size.height
        drawLine(Color.White.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), strokeWidth = density,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * density, 2 * density)))
    }
}

// The mockup's colours: grey lines #C9CFE4, heading #8C96B8, on time #9FE0A8, slow #F28B82.
private val DIM = Color(0xC9, 0xCF, 0xE4)
private val HEAD = Color(0x8C, 0x96, 0xB8)
private val ON_TIME = Color(0x9F, 0xE0, 0xA8)
private val SLOW = Color(0xF2, 0x8B, 0x82)
