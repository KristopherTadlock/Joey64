package com.joeysretro.joey64.launcher.keyboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.HintRow
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent

/**
 * Item 6 section 6.3/6.4: the shared on-screen keyboard. ScreenHost draws
 * it in its own topmost layer while a session is open and gives it every
 * key before the scene (the system IME's place in Android's order), except
 * B, which the field's intercept sees first. On Android it is reachable
 * only in debug builds (osk-on), so it can be checked on hardware; the
 * system keyboard stays the Android keyboard.
 */
class SharedTextEntry : TextEntry {
    private val up = mutableStateOf(false)
    override val keyboardUp: State<Boolean> = up

    var session: TextSession? by mutableStateOf(null)
        private set
    var controller: OskController? by mutableStateOf(null)
        private set
    /** Bumped on every key so the drawing follows the controller. */
    var revision by mutableIntStateOf(0)
        internal set

    override fun open(session: TextSession) {
        this.session = session
        controller = OskController(session)
        up.value = true
        revision++
    }

    override fun close(session: TextSession) {
        if (this.session === session) {
            this.session = null
            controller = null
            up.value = false
            revision++
        }
    }

    fun closeCurrent() { session?.let { close(it) } }

    /**
     * One key while the keyboard is up; true when taken. B is not taken
     * here: the field's intercept (ControllerTextField) sees it first and
     * cancels, exactly as onInterceptKeyBeforeSoftKeyboard does on Android.
     * Escape from a hardware keyboard is B.
     */
    fun handleKey(event: PadKeyEvent): Boolean {
        val c = controller ?: return false
        val s = session ?: return false
        if (!event.down) {
            // Swallow the ups of keys the keyboard owns, so a release left
            // over cannot act on the page under it.
            return event.code in OWNED
        }
        val taken = when (event.code) {
            PadKey.DPAD_UP -> { if (c.move(0, -1)) s.onCancel(); true }
            PadKey.DPAD_DOWN -> { c.move(0, 1); true }
            PadKey.DPAD_LEFT -> { c.move(-1, 0); true }
            PadKey.DPAD_RIGHT -> { c.move(1, 0); true }
            PadKey.BUTTON_A -> { c.pressHighlighted(); true }
            PadKey.BUTTON_X -> { c.backspace(); true }
            PadKey.BUTTON_Y -> { c.type(' '); true }
            PadKey.BUTTON_L1 -> { c.cursor(-1); true }
            PadKey.BUTTON_R1 -> { c.cursor(1); true }
            PadKey.BUTTON_L2 -> { c.nextLayout(); true }
            PadKey.BUTTON_SELECT -> { c.toggleShift(); true }
            PadKey.BUTTON_START -> {
                if (s.kind == TextSession.Kind.Code) c.type('\n') else s.onDone()
                true
            }
            PadKey.ESCAPE -> { s.onCancel(); true }
            PadKey.ENTER, PadKey.NUMPAD_ENTER -> { s.onDone(); true }
            KEYCODE_DEL -> { c.backspace(); true }
            KEYCODE_SPACE -> { c.type(' '); true }
            else -> hardwareChar(event)?.let { c.type(it); true } ?: false
        }
        if (taken) revision++
        return taken
    }

    private fun hardwareChar(event: PadKeyEvent): Char? {
        val shifted = event.metaState and (META_SHIFT_ON or META_SHIFT_LEFT_ON or META_SHIFT_RIGHT_ON) != 0
        val ch = when (event.code) {
            in KEYCODE_A..KEYCODE_Z -> ('a' + (event.code - KEYCODE_A))
            in KEYCODE_0..KEYCODE_9 -> ('0' + (event.code - KEYCODE_0))
            KEYCODE_PERIOD -> '.'
            KEYCODE_COMMA -> ','
            KEYCODE_MINUS -> '-'
            KEYCODE_EQUALS -> '='
            KEYCODE_SLASH -> '/'
            KEYCODE_AT -> '@'
            else -> return null
        }
        return if (shifted) ch.uppercaseChar() else ch
    }

    companion object {
        private const val KEYCODE_0 = 7
        private const val KEYCODE_9 = 16
        private const val KEYCODE_A = 29
        private const val KEYCODE_Z = 54
        private const val KEYCODE_COMMA = 55
        private const val KEYCODE_PERIOD = 56
        private const val KEYCODE_SPACE = 62
        private const val KEYCODE_DEL = 67
        private const val KEYCODE_MINUS = 69
        private const val KEYCODE_EQUALS = 70
        private const val KEYCODE_SLASH = 76
        private const val KEYCODE_AT = 77
        private const val META_SHIFT_ON = 0x1
        private const val META_SHIFT_LEFT_ON = 0x40
        private const val META_SHIFT_RIGHT_ON = 0x80
        private val OWNED = setOf(
            PadKey.DPAD_UP, PadKey.DPAD_DOWN, PadKey.DPAD_LEFT, PadKey.DPAD_RIGHT,
            PadKey.BUTTON_A, PadKey.BUTTON_X, PadKey.BUTTON_Y, PadKey.BUTTON_L1,
            PadKey.BUTTON_R1, PadKey.BUTTON_L2, PadKey.BUTTON_SELECT, PadKey.BUTTON_START,
        )
    }
}

/** The keyboard itself, docked to the bottom above its hint row (at most 45% of the height). */
@Composable
fun OnScreenKeyboard(entry: SharedTextEntry, modifier: Modifier = Modifier) {
    val controller = entry.controller ?: return
    entry.revision // read: redraw on every key
    val c = JoeyTheme.colors
    Column(modifier.fillMaxWidth().background(c.surface).padding(horizontal = 8.dp, vertical = 6.dp)) {
        for ((r, keys) in controller.rows.withIndex()) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for ((col, key) in keys.withIndex()) {
                    val lit = r == controller.row && col == controller.col
                    val wide = key is OskKey.Space
                    Box(
                        Modifier.weight(if (wide) 3f else 1f)
                            .heightIn(min = 40.dp)
                            .background(if (lit) c.accent else c.chip, RoundedCornerShape(6.dp))
                            .border(1.dp, if (lit) c.accent else c.border, RoundedCornerShape(6.dp))
                            .clickable { controller.press(key); entry.revision++ }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            keyLabel(key, controller.shift),
                            style = JoeyTheme.type.row,
                            color = if (lit) c.onButtonPrimary else c.text,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        HintRow(
            listOf(
                Hint("A", resString(Str.hint_type)),
                Hint("X", resString(Str.hint_delete)),
                Hint("Y", resString(Str.osk_space)),
                Hint("Start", resString(Str.hint_done)),
                Hint("B", resString(Str.hint_close)),
            ),
        )
    }
}

@Composable
private fun keyLabel(key: OskKey, shift: Int): String = when (key) {
    is OskKey.Char -> if (shift > 0 && key.ch.isLetter()) key.ch.uppercase() else key.ch.toString()
    OskKey.Shift -> resString(Str.osk_shift) + if (shift == 2) " ●" else ""
    OskKey.Backspace -> "⌫"
    OskKey.Space -> resString(Str.osk_space)
    OskKey.Done -> resString(Str.hint_done)
    OskKey.NewLine -> resString(Str.osk_new_line)
    is OskKey.Layout -> if (key.to == OskLayout.Symbols) "?123" else "ABC"
}
