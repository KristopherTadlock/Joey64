package com.joeysretro.joey64.launcher.controls

import androidx.compose.runtime.Composable
import com.joeysretro.joey64.controls.PadInput

/**
 * Item 8: the remap popup's "press a button" and Stick feel's stick watch,
 * shared. Android's actuals hook the popup's own window as before; Linux's
 * register in [CaptureHooks], which the shell forwards into UiInput's hooks
 * after the screen router's, so a capture sees events first (hooks run
 * reverse-registration). The logic is PadCaptureLogic's on both.
 */
object CaptureHooks {
    val hooks = InputHooks()
}

/**
 * Inside a popup: the sticks' axes (X, Y, Z, RZ) as they move, for Stick
 * feel's preview. Stick moves stay in the popup; a hat D-pad still moves focus.
 */
@Composable
expect fun StickWatch(onAxes: (FloatArray) -> Unit)

/**
 * Inside a popup: while [active], every key and stick move goes to [onInput]
 * before anything else sees it ([keysOnly]: stick pushes are ignored, as for
 * the hotkeys, which are buttons; a hat D-pad and triggers still count).
 * Sticks and triggers go through AxisPicker, so the popup stays until the
 * picked one is let go.
 */
@Composable
expect fun CaptureInput(active: Boolean, keysOnly: Boolean = false, onInput: (PadInput) -> Unit)
