package com.joeysretro.joey64.launcher.controls

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.controls.PadCaptureLogic
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.Scheduler

/**
 * The launcher's key layer over shared events (item 5 design section 6
 * stage 5), moved from Android's KeyNormaliser: A / Select become DPAD
 * centre on a release whose press was seen, B (and a keyboard's Escape)
 * becomes Back, Start/X/Y/L1/R1/L2/R2 become [Control]s on the
 * [ControlBus] with the L2/R2 hold repeat, any pad button's press leaves
 * touch mode, unknown pad buttons are logged once, everything else passes
 * to [sink] (Compose key events into the scene). The TV remote branch
 * stays Android's: its adapter intercepts before this runs; Linux passes
 * no TV hook.
 */
class KeyNormaliser(
    private val scheduler: Scheduler,
    private val leaveTouchMode: () -> Unit = {},
    private val deviceName: (Int) -> String = { "unknown device" },
    private val sink: (PadKeyEvent) -> Boolean,
) {
    private val centerDownTime = HashMap<Int, Long>()
    private val loggedUnknownKeys = mutableSetOf<Int>()
    // L2 / R2 held: after HOLD_START_MS the bus's repeat every HOLD_EVERY_MS until the release
    // (our own timer: a pad whose triggers are only an axis gets no key repeats, TriggerKeys
    // gives one press).
    private var holdKey = 0
    private var holdHandle: Scheduler.Handle? = null

    private fun stopHold() {
        holdHandle?.cancel()
        holdHandle = null
        holdKey = 0
    }

    private fun startHold(keyCode: Int, control: Control) {
        stopHold()
        holdKey = keyCode
        fun tick() {
            if (ControlBus.repeat(control)) {
                holdHandle = scheduler.postDelayed(HOLD_EVERY_MS) { tick() }
            } else stopHold()
        }
        holdHandle = scheduler.postDelayed(HOLD_START_MS) { tick() }
    }

    fun dispatch(event: PadKeyEvent): Boolean {
        if (PadCaptureLogic.swallowRelease(event)) return true // a remap popup took this button
        if (event.down && event.repeatCount == 0 && PadKey.isGamepadButton(event.code)) leaveTouchMode()
        Controls.translate(event.code)?.let { keyCode ->
            if (keyCode == PadKey.DPAD_CENTER) {
                if (event.down && event.repeatCount == 0) centerDownTime[event.device] = event.downTime
                if (!event.down && !event.canceled && centerDownTime[event.device] == event.downTime) {
                    centerDownTime.remove(event.device)
                    sink(event.copy(code = keyCode, down = true, repeatCount = 0))
                    sink(event.copy(code = keyCode, down = false, repeatCount = 0))
                } else if (!event.down) {
                    centerDownTime.remove(event.device)
                }
            } else {
                sink(event.copy(code = keyCode))
            }
            return true
        }
        if (event.code == PadKey.ESCAPE) {
            sink(event.copy(code = PadKey.BACK))
            return true
        }
        if (event.down && event.repeatCount == 0 && holdKey != 0 && event.code != holdKey) stopHold()
        if (!event.down && event.code == holdKey) stopHold()
        Controls.intentFor(event.code)?.let { control ->
            if (event.down && event.repeatCount == 0) {
                ControlBus.dispatch(control)
                if (control == Control.PagePrev || control == Control.PageNext) startHold(event.code, control)
            }
            return true
        }
        if (event.down && event.repeatCount == 0 &&
            PadKey.isGamepadButton(event.code) && loggedUnknownKeys.add(event.code)) {
            JLog.i("Joey64Controls", "Unmapped gamepad button ${event.code} from ${deviceName(event.device)}")
        }
        return sink(event)
    }

    /** Focus loss: no hold repeat survives, no A release acts after. */
    fun reset() {
        stopHold()
        centerDownTime.clear()
    }

    companion object {
        const val HOLD_START_MS = 400L
        const val HOLD_EVERY_MS = 160L
    }
}
