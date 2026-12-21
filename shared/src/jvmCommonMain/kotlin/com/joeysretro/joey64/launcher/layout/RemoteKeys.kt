package com.joeysretro.joey64.launcher.layout

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent

/**
 * The TV remote (mockup screens 4-5), moved to shared code in item 6
 * section 1: which hints to show and Hold OK. [active] is true while the
 * last press came from a remote rather than a controller; only on a TV.
 * Hints then name the remote's buttons: A is OK, Start is Hold OK, B is
 * Back; the rest have no remote button and are left out (a controller
 * press brings them back). Reads item 5's [PadKeyEvent]; the Android
 * adapter fills fromPad/scanCode from the native event as before.
 */
object RemoteKeys {
    var active by mutableStateOf(false)
        private set

    /** Marks the confirm presses Joey64 makes itself (a pad's A as DPAD centre), so they aren't taken for the remote's OK. */
    const val SYNTH_SCAN = 0x4A36

    /** The synthesised DPAD-centre press, as a PadKeyEvent for the key sender. */
    fun synth(down: Boolean) = PadKeyEvent(
        device = -1, code = PadKey.DPAD_CENTER, down = down, scanCode = SYNTH_SCAN, fromPad = false,
    )

    /** A press from a controller, not a remote or keyboard. */
    fun fromPad(e: PadKeyEvent): Boolean = e.fromPad || PadKey.isGamepadButton(e.code)

    /** The remote's OK: DPAD centre or Enter that Joey64 didn't make itself, not from a controller. */
    fun isOk(e: PadKeyEvent): Boolean = e.scanCode != SYNTH_SCAN && !fromPad(e) &&
        (e.code == PadKey.DPAD_CENTER || e.code == PadKey.ENTER || e.code == PadKey.NUMPAD_ENTER)

    /** Each press says which hints to show (on a TV only). */
    fun note(e: PadKeyEvent, tv: Boolean) {
        if (!tv || !e.down || e.scanCode == SYNTH_SCAN) return
        val pad = fromPad(e)
        if (active == pad) active = !pad
    }

    /** A controller's stick moved: back to the controller's hints. */
    fun padMoved() { if (active) active = false }

    /**
     * The hint row for the remote: A, Start and B renamed, the D-pad's arrows kept, the rest left out. A row with X / Y
     * actions shows "Hold OK · Options" in Start's place (or before Back), since Hold OK opens its options popup
     * (`RowActions`, review sheet M30); 2026-11-29 (it read "Reset tab" there).
     */
    fun hints(hints: List<Hint>, optionsWord: String = "Options"): List<Hint> {
        val remote = plain(hints)
        if (com.joeysretro.joey64.launcher.components.RowActions.of(hints).none { it.key != "Start" }) return remote
        val options = Hint("Hold OK", optionsWord)
        val start = remote.indexOfFirst { it.key == "Hold OK" }
        if (start >= 0) return remote.toMutableList().also { it[start] = options }
        val back = remote.indexOfFirst { it.key == "Back" }
        return remote.toMutableList().also { it.add(if (back >= 0) back else it.size, options) }
    }

    private fun plain(hints: List<Hint>): List<Hint> = hints.mapNotNull { h ->
        when (h.key) {
            "A" -> h.copy(key = "OK")
            "Start" -> h.copy(key = "Hold OK")
            "B" -> h.copy(key = "Back")
            "", "◀▶", "◀ ▶", "▲▼", "D-pad" -> h
            else -> null
        }
    }

    /**
     * Hold OK = Start (mockup screen 4: "as a long-press does by touch"). The remote's OK is held back until it's let
     * go: a short press is then passed on as a press ([click]), a hold of the long-press time calls [hold] once.
     * [longMs] is Android's ViewConfiguration long-press timeout there (the
     * caller passes it), 400 ms elsewhere.
     */
    class OkHold(private val longMs: Long = 400L) {
        private var down = -1L
        private var held = false

        /** True when [e] was the remote's OK and has been taken care of. */
        fun handle(e: PadKeyEvent, click: () -> Unit, hold: () -> Unit): Boolean {
            if (!isOk(e)) return false
            when (step(e.down, e.repeatCount, e.downTime, e.time, longFlag = e.longPress, e.canceled)) {
                Step.Click -> click()
                Step.Hold -> hold()
                Step.Nothing -> {}
            }
            return true
        }

        enum class Step { Nothing, Click, Hold }

        /** One press edge of the OK key (pure, so TvTest checks it). */
        fun step(isDown: Boolean, repeat: Int, downTime: Long, eventTime: Long, longFlag: Boolean, canceled: Boolean): Step {
            if (isDown) {
                if (repeat == 0) { down = downTime; held = false; return Step.Nothing }
                if (!held && downTime == down && (longFlag || eventTime - downTime >= longMs)) { held = true; return Step.Hold }
                return Step.Nothing
            }
            val click = downTime == down && !held && !canceled
            down = -1L
            return if (click) Step.Click else Step.Nothing
        }
    }
}
