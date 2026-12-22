package com.joeysretro.joey64.launcher.controls

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import com.joeysretro.joey64.controls.AxisPicker
import com.joeysretro.joey64.controls.padEvent
import com.joeysretro.joey64.controls.padMotion
import com.joeysretro.joey64.controls.toPadInfo
import com.joeysretro.joey64.controls.PadInput

/**
 * The remap popup's "press a button" (approved mockup 5: any button counts, even B): while a capture
 * is on, the next button, D-pad direction, trigger or stick push is taken raw, before the launcher's
 * A / B / Start handling turns it into a press, Back or Options.
 *
 * [CaptureInput] hooks the popup's own window (keys go to the focused window first). The button's
 * release then reaches whichever window is in front once the popup has closed, so [swallowRelease]
 * keeps it from landing as a B (Back) or an A there: the launcher's [KeyNormaliser] and the game
 * screen ask it first.
 */
object PadCapture {
    /** True when [e] is the release of a button a capture took; it's then consumed. */
    fun swallowRelease(e: KeyEvent): Boolean =
        com.joeysretro.joey64.controls.PadCaptureLogic.swallowRelease(e.padEvent())

    /** The input a key event names, or null (consumed either way while capturing). */
    fun keyInput(e: KeyEvent, toggle: com.joeysretro.joey64.platform.LayoutToggle): PadInput? =
        com.joeysretro.joey64.controls.PadCaptureLogic.keyInput(e.padEvent(), e.device?.toPadInfo(), toggle)

    /** A hat D-pad press, as the D-pad key it is (no rest or release wait: it's a button). */
    fun hatInput(e: MotionEvent): PadInput? =
        com.joeysretro.joey64.controls.PadCaptureLogic.hatInput(e.padMotion())

    /** A stick or trigger reading, for [AxisPicker] (its guards: seen at rest first, biggest move, given on release). */
    fun feed(picker: AxisPicker, e: MotionEvent): PadInput? =
        com.joeysretro.joey64.controls.PadCaptureLogic.feed(picker, e.padMotion(), android.os.SystemClock.uptimeMillis())

    /** Every stick reading in [e] goes on record for the next capture's start ([com.joeysretro.joey64.controls.AxisRest]). */
    fun note(e: MotionEvent) {
        if (!e.isFromSource(InputDevice.SOURCE_JOYSTICK)) return
        com.joeysretro.joey64.controls.PadCaptureLogic.note(e.padMotion())
    }

    /** A picker for a capture opening now: stick directions on record as at rest count as seen at rest. */
    fun picker(keysOnly: Boolean) = com.joeysretro.joey64.controls.PadCaptureLogic.picker(keysOnly)

    val STICK_AXES = com.joeysretro.joey64.controls.PadCaptureLogic.STICK_AXES
}

/**
 * Inside a popup: the sticks' axes (X, Y, Z, RZ) as they move, for Stick feel's preview. Stick moves
 * stay in the popup (they no longer move focus); a hat D-pad still does.
 */
@Composable
actual fun StickWatch(onAxes: (FloatArray) -> Unit) {
    val view = LocalView.current
    val current = rememberUpdatedState(onAxes)
    DisposableEffect(view) {
        val window = (view.parent as? DialogWindowProvider)?.window
        val original = window?.callback
        if (window != null && original != null) {
            window.callback = object : Window.Callback by original {
                override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
                    if (event.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK) return original.dispatchGenericMotionEvent(event)
                    PadCapture.note(event)
                    current.value(floatArrayOf(event.getAxisValue(MotionEvent.AXIS_X), event.getAxisValue(MotionEvent.AXIS_Y),
                        event.getAxisValue(MotionEvent.AXIS_Z), event.getAxisValue(MotionEvent.AXIS_RZ)))
                    val hat = event.getAxisValue(MotionEvent.AXIS_HAT_X) != 0f || event.getAxisValue(MotionEvent.AXIS_HAT_Y) != 0f
                    return if (hat || hatHeld) { hatHeld = hat; original.dispatchGenericMotionEvent(event) } else true
                }
                private var hatHeld = false
            }
        }
        onDispose { if (window != null && original != null) window.callback = original }
    }
}

/**
 * Inside a popup ([com.joeysretro.joey64.launcher.components.JoeyDialog]): while [active], the popup's
 * window hands every key and stick move to [onInput] before anything else sees it ([keysOnly]: stick
 * pushes are ignored, as for the hotkeys, which are buttons; a hat D-pad and triggers still count).
 * Sticks and triggers go through [AxisPicker], so the popup stays until the picked one is let go.
 */
@Composable
actual fun CaptureInput(active: Boolean, keysOnly: Boolean, onInput: (PadInput) -> Unit) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current
    val view = LocalView.current
    val current = rememberUpdatedState(onInput)
    DisposableEffect(view, active, keysOnly) {
        val window = (view.parent as? DialogWindowProvider)?.window
        val original = window?.callback
        val picker = PadCapture.picker(keysOnly)
        // A stick held still sends no events: time moves the pick on (window, release wait).
        val ticker = object : Runnable {
            override fun run() {
                picker.tick(android.os.SystemClock.uptimeMillis())?.let { current.value(it) }
                if (picker.waiting) view.postDelayed(this, 25)
            }
        }
        if (window != null && original != null && active) {
            window.callback = object : Window.Callback by original {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    if (PadCapture.swallowRelease(event)) return true
                    val dev = event.device?.toPadInfo()
                    val input = platform?.padRules?.captureKey(event.padEvent(), dev)
                        ?: PadCapture.keyInput(event, com.joeysretro.joey64.platform.LayoutToggle.NEVER)
                    input?.let { current.value(it); return true }
                    return if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
                        original.dispatchKeyEvent(event) else true
                }
                override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
                    if (event.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK) return true
                    PadCapture.hatInput(event)?.let { current.value(it); return true }
                    val wasWaiting = picker.waiting
                    PadCapture.note(event)
                    PadCapture.feed(picker, event)?.let { current.value(it) }
                    if (picker.waiting && !wasWaiting) view.postDelayed(ticker, 25)
                    return true
                }
            }
        }
        onDispose {
            view.removeCallbacks(ticker)
            if (window != null && original != null && active) window.callback = original
        }
    }
}
