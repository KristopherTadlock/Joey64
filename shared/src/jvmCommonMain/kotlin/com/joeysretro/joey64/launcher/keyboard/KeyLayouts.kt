package com.joeysretro.joey64.launcher.keyboard

/**
 * Item 6 section 6.3: the on-screen keyboard's layouts, plain data.
 * Latin letters, digits and symbols only (open question 2, decided);
 * word labels (Space, Done, New line) come from strings.xml at draw time.
 */
sealed interface OskKey {
    data class Char(val ch: kotlin.Char) : OskKey
    data object Shift : OskKey
    data object Backspace : OskKey
    data object Space : OskKey
    data object Done : OskKey
    data object NewLine : OskKey
    /** Switch to the other of Letters/Symbols; the label names the target. */
    data class Layout(val to: OskLayout) : OskKey
}

enum class OskLayout { Letters, Symbols, Code }

object KeyLayouts {
    private fun row(s: String): List<OskKey> = s.map { OskKey.Char(it) }

    val letters: List<List<OskKey>> = listOf(
        row("qwertyuiop"),
        row("asdfghjkl"),
        listOf(OskKey.Shift) + row("zxcvbnm") + OskKey.Backspace,
        listOf(OskKey.Layout(OskLayout.Symbols), OskKey.Space, OskKey.Char('.'), OskKey.Done),
    )

    val symbols: List<List<OskKey>> = listOf(
        row("1234567890"),
        row("@#\$%&*-+()"),
        row("!\"':;/?_,") + OskKey.Backspace,
        listOf(OskKey.Layout(OskLayout.Letters), OskKey.Space, OskKey.Char('.'), OskKey.Done),
    )

    /** GameShark codes: upper-case hex, space, new line (ControllerTextField keeps capitals). */
    val code: List<List<OskKey>> = listOf(
        row("0123456789"),
        row("ABCDEF"),
        listOf(OskKey.Space, OskKey.NewLine, OskKey.Backspace, OskKey.Done),
    )

    fun rows(layout: OskLayout): List<List<OskKey>> = when (layout) {
        OskLayout.Letters -> letters
        OskLayout.Symbols -> symbols
        OskLayout.Code -> code
    }

    fun startLayout(kind: TextSession.Kind): OskLayout =
        if (kind == TextSession.Kind.Code) OskLayout.Code else OskLayout.Letters
}

/**
 * The keyboard's state machine (item 6 section 6.4), pure so host tests
 * pin it: highlight movement with row wrap, Shift once / locked, typing
 * into the session at its cursor, X backspace, Y space, cursor moves.
 * It never records typed text anywhere (section 6.5): the session's value
 * is read and written through, nothing is kept or logged here.
 */
class OskController(private val session: TextSession) {
    var layout: OskLayout = KeyLayouts.startLayout(session.kind)
        private set
    var row: Int = 0
        private set
    var col: Int = 0
        private set
    /** 0 off, 1 once, 2 locked. */
    var shift: Int = 0
        private set

    val rows: List<List<OskKey>> get() = KeyLayouts.rows(layout)
    val highlighted: OskKey get() = rows[row][col.coerceIn(0, rows[row].lastIndex)]

    /** True when Up leaves the top row: the caller cancels (focus stays on the box). */
    fun move(dx: Int, dy: Int): Boolean {
        if (dy < 0 && row == 0) return true
        if (dy != 0) {
            val next = (row + dy).coerceIn(0, rows.lastIndex)
            // Keep the highlight's place across rows of different lengths.
            val frac = if (rows[row].size <= 1) 0f else col.toFloat() / rows[row].lastIndex
            row = next
            col = (frac * rows[row].lastIndex).toInt().coerceIn(0, rows[row].lastIndex)
        }
        if (dx != 0) {
            val n = rows[row].size
            col = ((col + dx) % n + n) % n
        }
        return false
    }

    fun pressHighlighted() = press(highlighted)

    fun press(key: OskKey) {
        when (key) {
            is OskKey.Char -> type(shifted(key.ch))
            OskKey.Space -> type(' ')
            OskKey.NewLine -> type('\n')
            OskKey.Backspace -> backspace()
            OskKey.Shift -> shift = when (shift) { 0 -> 1; 1 -> 2; else -> 0 }
            is OskKey.Layout -> { layout = key.to; row = row.coerceIn(0, rows.lastIndex); col = col.coerceIn(0, rows[row].lastIndex) }
            OskKey.Done -> session.onDone()
        }
    }

    private fun shifted(ch: Char): Char {
        if (shift == 0 || !ch.isLetter()) return ch
        if (shift == 1) shift = 0
        return ch.uppercaseChar()
    }

    fun type(ch: Char) {
        val v = session.value()
        val max = session.maxLength
        if (max != null && v.text.length >= max && v.selection.collapsed) return
        val start = v.selection.min
        val end = v.selection.max
        val text = v.text.replaceRange(start, end, ch.toString())
        session.onValueChange(v.copy(text = text, selection = androidx.compose.ui.text.TextRange(start + 1)))
    }

    fun backspace() {
        val v = session.value()
        val start = v.selection.min
        val end = v.selection.max
        when {
            start != end -> session.onValueChange(
                v.copy(text = v.text.replaceRange(start, end, ""), selection = androidx.compose.ui.text.TextRange(start)))
            start > 0 -> session.onValueChange(
                v.copy(text = v.text.replaceRange(start - 1, start, ""), selection = androidx.compose.ui.text.TextRange(start - 1)))
        }
    }

    fun cursor(delta: Int) {
        val v = session.value()
        val at = (v.selection.start + delta).coerceIn(0, v.text.length)
        session.onValueChange(v.copy(selection = androidx.compose.ui.text.TextRange(at)))
    }

    /** L2: next layout (Letters <-> Symbols; Code stays). */
    fun nextLayout() {
        layout = when (layout) {
            OskLayout.Letters -> OskLayout.Symbols
            OskLayout.Symbols -> OskLayout.Letters
            OskLayout.Code -> OskLayout.Code
        }
        row = row.coerceIn(0, rows.lastIndex)
        col = col.coerceIn(0, rows[row].lastIndex)
    }

    fun toggleShift() = press(OskKey.Shift)
}
