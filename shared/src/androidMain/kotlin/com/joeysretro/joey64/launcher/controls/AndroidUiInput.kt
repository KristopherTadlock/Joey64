package com.joeysretro.joey64.launcher.controls

import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import com.joeysretro.joey64.controls.AndroidRepeatTiming
import com.joeysretro.joey64.controls.HandlerScheduler
import com.joeysretro.joey64.controls.LidTouch
import com.joeysretro.joey64.controls.TriggerKeys
import com.joeysretro.joey64.controls.filter
import com.joeysretro.joey64.controls.padEvent
import com.joeysretro.joey64.controls.padMotion
import com.joeysretro.joey64.controls.toKeyEvent

/**
 * The Android adapter decisions (item 5 design section 6, open question 2
 * decided): the framework's repeated keys are dropped before the shared
 * stages (stage 3 repeats), and joystick/hat motion is consumed before the
 * framework turns it into focus moves (stage 4 makes the D-pad presses).
 * Pure int decisions so the unit test needs no Android objects.
 */
object UiInputAdapterRules {
    fun dropKey(repeatCount: Int): Boolean = repeatCount > 0

    fun consumeMotion(source: Int, action: Int): Boolean =
        source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK &&
            action == MotionEvent.ACTION_MOVE
}

/**
 * A popup window's callback running the shared [UiInput] stages in front of
 * [inner]: capture hooks are the dialog's own wrappers outside this, the
 * normaliser stays off (the popup's Compose code handles A/B itself), and
 * the sink dispatches back into the window as Android key events.
 */
class AndroidUiInputCallback(
    private val inner: Window.Callback,
    context: Context,
) : Window.Callback by inner {
    private val ui = UiInput(
        scheduler = HandlerScheduler(),
        clock = { SystemClock.uptimeMillis() },
        timing = { AndroidRepeatTiming(context) },
        triggerKeys = TriggerKeys.ui,
        normalise = false,
        sink = { inner.dispatchKeyEvent(it.toKeyEvent()) },
    )

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (UiInputAdapterRules.dropKey(event.repeatCount)) return true
        return ui.key(event.padEvent())
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (UiInputAdapterRules.consumeMotion(event.source, event.action)) {
            return ui.motion(event.padMotion())
        }
        return inner.dispatchGenericMotionEvent(event)
    }
}

/** A popup window's callback with the lid-touch rule in front of its touches. */
class LidTouchCallback(private val inner: Window.Callback) : Window.Callback by inner {
    private val lid = LidTouch()
    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        lid.filter(event, inner::dispatchTouchEvent) ?: inner.dispatchTouchEvent(event)
}
