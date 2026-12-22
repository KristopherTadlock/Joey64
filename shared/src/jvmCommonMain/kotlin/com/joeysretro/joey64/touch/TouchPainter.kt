package com.joeysretro.joey64.touch

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.controls.N64Button
import com.joeysretro.joey64.launcher.text.Words
import com.joeysretro.joey64.launcher.text.rememberWords
import com.joeysretro.joey64.launcher.theme.Rubik
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** What's held right now, for drawing: controls by index, the C buttons' and D-pad's four, sticks' knobs. */
data class TouchDrawState(
    val pressed: Set<Int> = emptySet(),
    val buttons: Set<N64Button> = emptySet(),
    /** Stick index to its knob's offset from the base's centre, in pixels. */
    val knobs: Map<Int, Pair<Float, Float>> = emptyMap(),
    /** Stick index to where its base is drawn while held (Anywhere on the left half). */
    val bases: Map<Int, Pair<Float, Float>> = emptyMap(),
)

/** The editor's marks: every control outlined, the picked one with handles, hidden ones faint. */
data class TouchEditMarks(val selected: Int = -1, val grid: Boolean = true)

/**
 * Draws touch controls as the approved mockup does (see-through, the N64's colours: A blue, B green, C yellow,
 * Start red, macros light blue; an octagon-gated stick), in shared Compose (item 10): the same drawing in
 * the game and the layout editor, on Android and Linux. At the page's default Opacity (60%) the colours
 * are the mockup's; other opacities scale them. Sizes, colours and layout are TouchDraw's, which this
 * replaces on Android too (design open question 1).
 */
object TouchPainter {
    internal class Look(val rgb: Int, val strokeA: Float, val fillA: Float, val textRgb: Int, val font: Float, val spacing: Float = 0f)

    internal fun look(k: TouchKind): Look = when (k) {
        TouchKind.A -> Look(0x4678F0, .95f, .28f, WHITE, 22f)
        TouchKind.B -> Look(0x2EAA5A, .95f, .28f, WHITE, 19f)
        TouchKind.C -> Look(0xF9D036, .95f, .20f, 0xF9D036, 12f)
        TouchKind.Start -> Look(0xE24840, .9f, .22f, WHITE, 11f, 1f)
        TouchKind.Macro -> Look(0x9FC4FF, .9f, .18f, 0xCFE0FF, 11f, .5f)
        TouchKind.SaveState, TouchKind.LoadState -> Look(0xF0F3FA, .42f, .10f, WHITE, 11f, 1f)
        else -> Look(0xF0F3FA, .42f, .10f, WHITE, 14f, .5f)
    }

    internal fun argb(rgb: Int, a: Float): Color =
        Color((rgb and 0xFFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24))

    /** The opacity multiplier a control draws at: its own or the page's, hidden ones faint in the editor. */
    internal fun multiplier(c: TouchControl, opacity: Int): Float =
        (c.opacity ?: opacity) / 60f * (if (c.hidden) 0.35f else 1f)

    /**
     * Draws [list] on a [w] x [h] screen. [opacity] is the page's; [marks] non-null in the editor;
     * hidden controls draw faintly only with [marks] (the editor).
     */
    fun DrawScope.draw(
        measurer: TextMeasurer, words: Words, list: List<TouchControl>, w: Float, h: Float,
        portrait: Boolean, opacity: Int, state: TouchDrawState = TouchDrawState(), marks: TouchEditMarks? = null,
    ) {
        val u = TouchLayouts.unit(w, h, portrait)
        if (marks?.grid == true) drawGrid(w, h, u)
        list.forEachIndexed { i, c ->
            if (c.hidden && marks == null) return@forEachIndexed
            var p = TouchLayouts.place(c, w, h, portrait)
            state.bases[i]?.let { (bx, by) -> p = p.copy(cx = bx, cy = by) }
            drawOne(measurer, words, p, u * TouchLayouts.detailScale(c), multiplier(c, opacity), i in state.pressed, state, i)
            if (marks != null) drawMark(p, u, i == marks.selected)
        }
    }

    private fun DrawScope.drawGrid(w: Float, h: Float, u: Float) {
        val step = TouchLayouts.GRID * u
        if (step <= 0f) return
        val colour = argb(0xF0F3FA, .07f)
        var x = 0f; while (x < w) { drawLine(colour, Offset(x, 0f), Offset(x, h), 1f); x += step }
        var y = 0f; while (y < h) { drawLine(colour, Offset(0f, y), Offset(w, y), 1f); y += step }
    }

    private fun DrawScope.drawMark(p: Placed, u: Float, selected: Boolean) {
        val o = 5 * u
        val left = p.cx - p.w / 2 - o; val top = p.cy - p.h / 2 - o
        val rectW = p.w + 2 * o; val rectH = p.h + 2 * o
        val round = p.c.shape != TouchShape.Pill
        // The C buttons: each of the four outlined (mockup screen 3), the handles round the four.
        if (p.c.shape == TouchShape.Diamond && !selected) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(5 * u, 4 * u))
            val r = TouchLayouts.cRadius(p) + o
            for ((_, xy) in TouchLayouts.cCentres(p))
                drawCircle(argb(0xF0F3FA, .55f), r, Offset(xy.first, xy.second), style = Stroke(1.5f * u, pathEffect = dash))
            return
        }
        val colour = if (selected) argb(0xF9D036, 1f) else argb(0xF0F3FA, .55f)
        val stroke = Stroke((if (selected) 2.5f else 1.5f) * u,
            pathEffect = if (selected) null else PathEffect.dashPathEffect(floatArrayOf(5 * u, 4 * u)))
        if (round) drawOval(colour, Offset(left, top), Size(rectW, rectH), style = stroke)
        else drawRoundRect(colour, Offset(left, top), Size(rectW, rectH), CornerRadius(rectH / 2, rectH / 2), style = stroke)
        if (selected) {
            val s = 4.5f * u
            for ((x, y) in listOf(left to top, left + rectW to top, left to top + rectH, left + rectW to top + rectH))
                drawRoundRect(argb(0xF9D036, 1f), Offset(x - s, y - s), Size(2 * s, 2 * s), CornerRadius(u * 2, u * 2))
        }
    }

    private fun DrawScope.drawOne(measurer: TextMeasurer, words: Words, p: Placed, u: Float, m: Float, on: Boolean, state: TouchDrawState, i: Int) {
        val c = p.c
        val lk = look(c.kind)
        when (c.shape) {
            TouchShape.Stick -> drawStick(p, u, m, state.knobs[i])
            TouchShape.Diamond -> for ((b, xy) in TouchLayouts.cCentres(p)) {
                val r = TouchLayouts.cRadius(p)
                face(xy.first, xy.second, r * 2, r * 2, true, lk, m, u, b in state.buttons)
                arrow(xy.first, xy.second, r * 0.42f, b, argb(lk.textRgb, min(1f, m)))
            }
            TouchShape.Cross -> drawCross(p, u, m, state.buttons)
            TouchShape.Circle -> {
                face(p.cx, p.cy, p.w, p.h, true, lk, m, u, on)
                when (c.kind) {
                    TouchKind.Menu -> menuIcon(p, u, m)
                    TouchKind.FastForward -> ffIcon(p, m)
                    TouchKind.Screenshot -> cameraIcon(p, u, m)
                    else -> label(measurer, p, c.kind.button?.label ?: "", lk, u, m)
                }
            }
            TouchShape.Pill -> {
                face(p.cx, p.cy, p.w, p.h, false, lk, m, u, on)
                label(measurer, p, when (c.kind) {
                    TouchKind.Start -> words.get(Str.touch_draw_start); TouchKind.SaveState -> words.get(Str.touch_draw_save)
                    TouchKind.LoadState -> words.get(Str.touch_draw_load)
                    TouchKind.Macro -> (c.macro ?: words.get(Str.touch_kind_macro)).uppercase()
                    else -> c.kind.button?.label ?: ""
                }, lk, u, m)
            }
        }
    }

    /** A button's body: the see-through fill and its rim; held, brighter with a glow (mockup screen 1's A). */
    private fun DrawScope.face(cx: Float, cy: Float, w: Float, h: Float, round: Boolean, lk: Look, m: Float, u: Float, on: Boolean, corner: Float? = null) {
        val rr = corner ?: if (round) min(w, h) / 2 else h / 2
        if (on) drawRoundRect(argb(lk.rgb, 0.35f * min(1f, m * 1.4f)),
            Offset(cx - w / 2 - 6 * u, cy - h / 2 - 6 * u), Size(w + 12 * u, h + 12 * u), CornerRadius(rr + 6 * u, rr + 6 * u))
        drawRoundRect(argb(lk.rgb, (if (on) 0.6f else lk.fillA) * m),
            Offset(cx - w / 2, cy - h / 2), Size(w, h), CornerRadius(rr, rr))
        drawRoundRect(argb(lk.rgb, lk.strokeA * m),
            Offset(cx - w / 2, cy - h / 2), Size(w, h), CornerRadius(rr, rr), style = Stroke(2 * u))
    }

    private fun DrawScope.label(measurer: TextMeasurer, p: Placed, s: String, lk: Look, u: Float, m: Float) {
        if (s.isEmpty()) return
        var fontPx = lk.font * u
        fun style(px: Float) = TextStyle(
            fontFamily = Rubik, fontWeight = FontWeight.Bold,
            fontSize = with(this) { px.toSp() },
            letterSpacing = with(this) { (lk.spacing * u).toSp() },
            color = argb(lk.textRgb, min(1f, m * 1.4f)),
            shadow = Shadow(argb(0, 0.6f * min(1f, m)), Offset(0f, u), 2 * u),
        )
        // Fit long macro names inside the pill.
        val room = p.w - 12 * u
        var layout = measurer.measure(s, style(fontPx), softWrap = false, maxLines = 1)
        if (layout.size.width > room && layout.size.width > 0) {
            fontPx *= room / layout.size.width
            layout = measurer.measure(s, style(fontPx), softWrap = false, maxLines = 1)
        }
        drawText(layout, topLeft = Offset(p.cx - layout.size.width / 2f, p.cy - layout.size.height / 2f))
    }

    private fun DrawScope.drawStick(p: Placed, u: Float, m: Float, knob: Pair<Float, Float>?) {
        val r = p.w / 2
        drawCircle(argb(0xF0F3FA, .07f * m), r, Offset(p.cx, p.cy))
        drawCircle(argb(0xF0F3FA, .30f * m), r, Offset(p.cx, p.cy), style = Stroke(2 * u))
        // The octagon gate, 12 units in from the rim.
        val gr = r - 12 * u
        val path = Path()
        for (k in 0..7) {
            val a = Math.PI / 8 + k * Math.PI / 4
            val x = p.cx + gr * cos(a).toFloat(); val y = p.cy + gr * sin(a).toFloat()
            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, argb(0xF0F3FA, .28f * m), style = Stroke(1.5f * u))
        val kr = 30 * u
        val (kx, ky) = knob ?: (0f to 0f)
        drawCircle(argb(0xF0F3FA, .30f * m), kr, Offset(p.cx + kx, p.cy + ky))
        drawCircle(argb(0xF0F3FA, .6f * m), kr - u, Offset(p.cx + kx, p.cy + ky), style = Stroke(2 * u))
    }

    /** A plus-shaped D-pad: the arm held lights. */
    private fun DrawScope.drawCross(p: Placed, u: Float, m: Float, held: Set<N64Button>) {
        val lk = look(TouchKind.L)
        val a = p.w / 3
        val arms = listOf(N64Button.DUp to (p.cx to p.cy - a), N64Button.DDown to (p.cx to p.cy + a),
            N64Button.DLeft to (p.cx - a to p.cy), N64Button.DRight to (p.cx + a to p.cy))
        drawRect(argb(lk.rgb, lk.fillA * m), Offset(p.cx - a / 2, p.cy - a / 2), Size(a, a))
        for ((b, xy) in arms) {
            face(xy.first, xy.second, a, a, false, lk, m, u, b in held, corner = a * 0.22f)
            arrow(xy.first, xy.second, a * 0.2f, b, argb(WHITE, min(1f, m * 1.4f)))
        }
    }

    private fun DrawScope.arrow(cx: Float, cy: Float, s: Float, b: N64Button, color: Color) {
        val path = Path()
        when (b) {
            N64Button.CUp, N64Button.DUp -> { path.moveTo(cx, cy - s); path.lineTo(cx + s, cy + s * .8f); path.lineTo(cx - s, cy + s * .8f) }
            N64Button.CDown, N64Button.DDown -> { path.moveTo(cx, cy + s); path.lineTo(cx + s, cy - s * .8f); path.lineTo(cx - s, cy - s * .8f) }
            N64Button.CLeft, N64Button.DLeft -> { path.moveTo(cx - s, cy); path.lineTo(cx + s * .8f, cy - s); path.lineTo(cx + s * .8f, cy + s) }
            else -> { path.moveTo(cx + s, cy); path.lineTo(cx - s * .8f, cy - s); path.lineTo(cx - s * .8f, cy + s) }
        }
        path.close()
        drawPath(path, color)
    }

    private fun DrawScope.menuIcon(p: Placed, u: Float, m: Float) {
        val hw = 6f * u
        for (dy in listOf(-3.75f, 0f, 3.75f))
            drawLine(argb(WHITE, min(1f, m * 1.4f)), Offset(p.cx - hw, p.cy + dy * u), Offset(p.cx + hw, p.cy + dy * u), 1.65f * u, StrokeCap.Round)
    }

    private fun DrawScope.ffIcon(p: Placed, m: Float) {
        val s = p.r * 0.32f
        for (off in listOf(-s * 0.9f, s * 0.9f)) {
            val path = Path()
            path.moveTo(p.cx + off - s, p.cy - s); path.lineTo(p.cx + off + s * 0.8f, p.cy); path.lineTo(p.cx + off - s, p.cy + s); path.close()
            drawPath(path, argb(WHITE, min(1f, m * 1.4f)))
        }
    }

    private fun DrawScope.cameraIcon(p: Placed, u: Float, m: Float) {
        val s = p.r * 0.5f
        val colour = argb(WHITE, min(1f, m * 1.4f))
        val stroke = Stroke(1.6f * u)
        drawRoundRect(colour, Offset(p.cx - s, p.cy - s * 0.65f), Size(2 * s, s * 1.4f), CornerRadius(2 * u, 2 * u), style = stroke)
        drawCircle(colour, s * 0.38f, Offset(p.cx, p.cy + s * 0.05f), style = stroke)
        drawLine(colour, Offset(p.cx - s * 0.35f, p.cy - s * 0.65f), Offset(p.cx - s * 0.15f, p.cy - s * 0.9f), 1.6f * u)
        drawLine(colour, Offset(p.cx - s * 0.15f, p.cy - s * 0.9f), Offset(p.cx + s * 0.3f, p.cy - s * 0.9f), 1.6f * u)
        drawLine(colour, Offset(p.cx + s * 0.3f, p.cy - s * 0.9f), Offset(p.cx + s * 0.45f, p.cy - s * 0.65f), 1.6f * u)
    }

    private const val WHITE = 0xF2F4FA
}

/** The touch controls over the game (item 10 layer 2): [TouchPainter] in a full-size canvas. */
@Composable
fun TouchControlsLayer(
    list: List<TouchControl>, portrait: Boolean, opacity: Int,
    state: TouchDrawState = TouchDrawState(), marks: TouchEditMarks? = null, modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val words = rememberWords()
    Canvas(modifier) {
        with(TouchPainter) { draw(measurer, words, list, size.width, size.height, portrait, opacity, state, marks) }
    }
}
