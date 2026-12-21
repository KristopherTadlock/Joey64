package com.joeysretro.joey64.controls

import com.joeysretro.joey64.platform.LayoutToggle
import com.joeysretro.joey64.platform.PadAxis
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PadMotionEvent

/**
 * The remap popup's "press a button" logic, moved from Android's PadCapture
 * (item 5 design section 4; the Compose wrappers stay in :app until item 8):
 * while a capture is on, the next button, D-pad direction, trigger or stick
 * push is taken raw. The button's release then reaches whichever window is
 * in front once the popup has closed, so [swallowRelease] keeps it from
 * landing as a B (Back) or an A there.
 */
object PadCaptureLogic {
    private var swallowUp = -1

    /** True when [e] is the release of a button a capture took; it's then consumed. */
    fun swallowRelease(e: PadKeyEvent): Boolean {
        if (e.down || e.code != swallowUp) return false
        swallowUp = -1
        return true
    }

    /** A key a capture takes: any pad button, the D-pad, Back, or a keyboard key. Volume and power stay the system's. */
    private fun takes(code: Int) = code != PadKey.VOLUME_UP && code != PadKey.VOLUME_DOWN &&
        code != PadKey.POWER && code != PadKey.HOME

    /** The input a key event names, or null (consumed either way while capturing). */
    fun keyInput(e: PadKeyEvent, dev: PadInfo?, toggle: LayoutToggle): PadInput? {
        if (!takes(e.code)) return null
        if (!e.down || e.repeatCount != 0) return null
        swallowUp = e.code
        // A pad with an Xbox/Nintendo toggle is saved as its Nintendo position sends it.
        return PadInput.Key(PadProfiles.faceKey(dev, e.code, toggle))
    }

    /** A hat D-pad press, as the D-pad key it is (no rest or release wait: it's a button). */
    fun hatInput(e: PadMotionEvent): PadInput? {
        val hx = e.axes[PadAxis.HAT_X]
        val hy = e.axes[PadAxis.HAT_Y]
        return when {
            hy < -0.5f -> PadInput.Key(PadKey.DPAD_UP)
            hy > 0.5f -> PadInput.Key(PadKey.DPAD_DOWN)
            hx < -0.5f -> PadInput.Key(PadKey.DPAD_LEFT)
            hx > 0.5f -> PadInput.Key(PadKey.DPAD_RIGHT)
            else -> null
        }
    }

    /** A stick or trigger reading, for [AxisPicker]. */
    fun feed(picker: AxisPicker, e: PadMotionEvent, nowMs: Long): PadInput? = picker.feed(
        STICK_AXES.associateWith { e.axes[it] },
        maxOf(e.axes[PadAxis.LTRIGGER], e.axes[PadAxis.BRAKE]),
        maxOf(e.axes[PadAxis.RTRIGGER], e.axes[PadAxis.GAS]),
        nowMs,
    )

    /** Every stick reading in [e] goes on record for the next capture's start ([AxisRest]). */
    fun note(e: PadMotionEvent) {
        if (!e.fromPad) return
        for (a in STICK_AXES) AxisRest.note(e.device, a, e.axes[a])
    }

    /** A picker for a capture opening now: stick directions on record as at rest count as seen at rest. */
    fun picker(keysOnly: Boolean) =
        AxisPicker(sticks = !keysOnly, restedAtStart = AxisRest.atRest(STICK_AXES))

    val STICK_AXES = listOf(PadAxis.X, PadAxis.Y, PadAxis.Z, PadAxis.RZ)
}
