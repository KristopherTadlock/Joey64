package com.joeysretro.joey64.platform

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/**
 * JVM: the PadKeyEvent the shell attached (PadKeyAttachment), else the
 * Compose key mapped back to Android's code. The scene host sends pad
 * buttons as Compose Button* keys, so the fallback covers the shell as
 * item 5 left it; downTime is tracked per code so a release carries its
 * press's time, as the popup rules require.
 */
private val downTimes = HashMap<Int, Long>()

actual fun KeyEvent.padEvent(): PadKeyEvent {
    val code = padCodeFor(key)
    val down = type == KeyEventType.KeyDown
    PadKeyAttachment.claim(code, down)?.let { return it }
    val now = System.nanoTime() / 1_000_000L
    val downTime = if (down) {
        downTimes.getOrPut(code) { now }
    } else {
        downTimes.remove(code) ?: now
    }
    var meta = 0
    if (isShiftPressed) meta = meta or 0x1
    if (isAltPressed) meta = meta or 0x2
    if (isCtrlPressed) meta = meta or 0x1000
    if (isMetaPressed) meta = meta or 0x10000
    return PadKeyEvent(
        device = -1, code = code, down = down, downTime = downTime, time = now,
        fromPad = PadKey.isGamepadButton(code), metaState = meta,
    )
}

internal fun padCodeFor(key: Key): Int = when (key) {
    Key.DirectionUp -> PadKey.DPAD_UP
    Key.DirectionDown -> PadKey.DPAD_DOWN
    Key.DirectionLeft -> PadKey.DPAD_LEFT
    Key.DirectionRight -> PadKey.DPAD_RIGHT
    Key.DirectionCenter -> PadKey.DPAD_CENTER
    Key.Enter -> PadKey.ENTER
    Key.NumPadEnter -> PadKey.NUMPAD_ENTER
    Key.Back -> PadKey.BACK
    Key.Escape -> PadKey.ESCAPE
    Key.Menu -> PadKey.MENU
    Key.PageUp -> PadKey.PAGE_UP
    Key.PageDown -> PadKey.PAGE_DOWN
    Key.ButtonA -> PadKey.BUTTON_A
    Key.ButtonB -> PadKey.BUTTON_B
    Key.ButtonC -> PadKey.BUTTON_C
    Key.ButtonX -> PadKey.BUTTON_X
    Key.ButtonY -> PadKey.BUTTON_Y
    Key.ButtonZ -> PadKey.BUTTON_Z
    Key.ButtonL1 -> PadKey.BUTTON_L1
    Key.ButtonR1 -> PadKey.BUTTON_R1
    Key.ButtonL2 -> PadKey.BUTTON_L2
    Key.ButtonR2 -> PadKey.BUTTON_R2
    Key.ButtonThumbLeft -> PadKey.BUTTON_THUMBL
    Key.ButtonThumbRight -> PadKey.BUTTON_THUMBR
    Key.ButtonStart -> PadKey.BUTTON_START
    Key.ButtonSelect -> PadKey.BUTTON_SELECT
    Key.ButtonMode -> PadKey.BUTTON_MODE
    Key.Spacebar -> 62
    Key.Backspace -> 67
    Key.Tab -> 61
    Key.Delete -> 112
    Key.Period -> 56
    Key.Comma -> 55
    Key.Minus -> 69
    Key.Equals -> 70
    Key.Slash -> 76
    Key.At -> 77
    else -> {
        val letters = listOf(
            Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J,
            Key.K, Key.L, Key.M, Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S, Key.T,
            Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z,
        )
        val digits = listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four,
            Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)
        val fkeys = listOf(Key.F1, Key.F2, Key.F3, Key.F4, Key.F5, Key.F6,
            Key.F7, Key.F8, Key.F9, Key.F10, Key.F11, Key.F12)
        when {
            key in letters -> 29 + letters.indexOf(key)
            key in digits -> 7 + digits.indexOf(key)
            key in fkeys -> PadKey.F1 + fkeys.indexOf(key)
            else -> 0
        }
    }
}

actual fun elapsedRealtimeMs(): Long = System.nanoTime() / 1_000_000L

actual fun uptimeMs(): Long = try {
    java.io.File("/proc/uptime").readText().trim().substringBefore(" ").toDouble().times(1000).toLong()
} catch (e: Exception) { System.nanoTime() / 1_000_000L }
