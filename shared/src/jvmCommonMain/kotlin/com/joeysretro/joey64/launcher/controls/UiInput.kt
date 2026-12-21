package com.joeysretro.joey64.launcher.controls

import com.joeysretro.joey64.controls.AxisRest
import com.joeysretro.joey64.controls.TriggerKeys
import com.joeysretro.joey64.platform.AxisValues
import com.joeysretro.joey64.platform.PadAxis
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PadMotionEvent
import com.joeysretro.joey64.platform.RepeatTiming
import com.joeysretro.joey64.platform.Scheduler

/**
 * Capture hooks (item 5 design section 6 stage 1): a popup capturing input
 * (remap, stick feel) sees key and motion events first and may consume
 * them, as a dialog window's callback does on Android. Item 8's
 * composables register through here on Linux; on Android the dialog
 * window's own callback still runs first.
 */
class InputHooks {
    private val keyHooks = ArrayList<(PadKeyEvent) -> Boolean>()
    private val motionHooks = ArrayList<(PadMotionEvent) -> Boolean>()

    fun register(
        key: (PadKeyEvent) -> Boolean = { false },
        motion: (PadMotionEvent) -> Boolean = { false },
    ): Scheduler.Handle {
        keyHooks += key
        motionHooks += motion
        return Scheduler.Handle {
            keyHooks -= key
            motionHooks -= motion
        }
    }

    fun key(e: PadKeyEvent): Boolean = keyHooks.asReversed().any { it(e) }
    fun motion(e: PadMotionEvent): Boolean = motionHooks.asReversed().any { it(e) }
}

/**
 * The shared UI input translator (item 5 design section 6): the stages
 * Android's framework runs in front of the launcher, as one tested
 * implementation for both platforms. In order: capture hooks, triggers as
 * keys, key repeat (only the most recent key held repeats, at
 * [RepeatTiming]), stick and hat to D-pad, then [KeyNormaliser] (or, with
 * [normalise] false for Android popups whose Compose code handles A/B
 * itself, straight to [sink]).
 *
 * Not thread-safe: feed it from the UI/shell thread, as window callbacks do.
 */
class UiInput(
    private val scheduler: Scheduler,
    private val clock: () -> Long,
    private val timing: () -> RepeatTiming = { RepeatTiming.PINNED },
    leaveTouchMode: () -> Unit = {},
    deviceName: (Int) -> String = { "unknown device" },
    private val triggerKeys: TriggerKeys = TriggerKeys(),
    normalise: Boolean = true,
    private val sink: (PadKeyEvent) -> Boolean,
) {
    val hooks = InputHooks()
    private val normaliser = if (normalise) KeyNormaliser(scheduler, leaveTouchMode, deviceName, sink) else null

    // Repeat stage: keys currently down (device to code to the press), and the one repeating.
    private val held = HashMap<Pair<Int, Int>, PadKeyEvent>()
    private var repeating: Pair<Int, Int>? = null
    private var repeatCount = 0
    private var repeatHandle: Scheduler.Handle? = null
    // Stick/hat stage: D-pad keys each device's stick/hat currently holds.
    private val stickHeld = HashMap<Int, MutableSet<Int>>()
    private val motionDevices = HashSet<Int>()

    /** A key event in. True when consumed (hooks, triggers, normaliser, or the sink). */
    fun key(e: PadKeyEvent): Boolean {
        if (hooks.key(e)) return true
        // Triggers as keys: a key whose axis already gave the press is dropped.
        if (triggerKeys.key(e.device, e.code) && e.down) return true
        return keyStage(e)
    }

    /** Stages 3+5 for a key already past hooks/triggers (synthetic trigger and stick keys). */
    private fun keyStage(e: PadKeyEvent): Boolean {
        if (e.down && e.repeatCount == 0) {
            held[e.device to e.code] = e
            startRepeat(e)
        } else if (!e.down) {
            held.remove(e.device to e.code)
            if (repeating == (e.device to e.code)) stopRepeat()
        }
        return normaliser?.dispatch(e) ?: sink(e)
    }

    private fun startRepeat(e: PadKeyEvent) {
        stopRepeat()
        repeating = e.device to e.code
        repeatCount = 0
        val t = timing()
        fun tick() {
            val key = repeating ?: return
            val press = held[key] ?: return
            repeatCount++
            val repeat = press.copy(down = true, repeatCount = repeatCount, time = clock())
            normaliser?.dispatch(repeat) ?: sink(repeat)
            // The sink may have released/replaced the key (focus loss, a newer press).
            if (repeating == key && held.containsKey(key)) {
                repeatHandle = scheduler.postDelayed(t.everyMs) { tick() }
            }
        }
        repeatHandle = scheduler.postDelayed(t.firstMs) { tick() }
    }

    private fun stopRepeat() {
        repeatHandle?.cancel()
        repeatHandle = null
        repeating = null
        repeatCount = 0
    }

    /**
     * A motion event in. Pad motion is always consumed (the Android adapter
     * returns true so the framework makes no focus moves of its own);
     * non-pad motion returns false for the caller to pass on.
     */
    fun motion(e: PadMotionEvent): Boolean {
        if (hooks.motion(e)) return true
        if (!e.fromPad) return false
        motionDevices += e.device
        for (a in listOf(PadAxis.X, PadAxis.Y, PadAxis.Z, PadAxis.RZ)) AxisRest.note(e.device, a, e.axes[a])
        // Triggers as keys, before stick navigation: L2/R2 page.
        val lt = maxOf(e.axes[PadAxis.LTRIGGER], e.axes[PadAxis.BRAKE])
        val rt = maxOf(e.axes[PadAxis.RTRIGGER], e.axes[PadAxis.GAS])
        for ((code, down) in triggerKeys.axes(e.device, lt, rt)) {
            keyStage(PadKeyEvent(e.device, code, down, downTime = e.time, time = e.time, fromPad = true))
        }
        // Stick and hat to D-pad.
        val want = HashSet<Int>()
        if (e.axes[PadAxis.X] <= -STICK_LINE || e.axes[PadAxis.HAT_X] <= -0.5f) want += PadKey.DPAD_LEFT
        if (e.axes[PadAxis.X] >= STICK_LINE || e.axes[PadAxis.HAT_X] >= 0.5f) want += PadKey.DPAD_RIGHT
        if (e.axes[PadAxis.Y] <= -STICK_LINE || e.axes[PadAxis.HAT_Y] <= -0.5f) want += PadKey.DPAD_UP
        if (e.axes[PadAxis.Y] >= STICK_LINE || e.axes[PadAxis.HAT_Y] >= 0.5f) want += PadKey.DPAD_DOWN
        val have = stickHeld.getOrPut(e.device) { HashSet() }
        for (code in (have - want).toList()) {
            have -= code
            keyStage(PadKeyEvent(e.device, code, down = false, downTime = e.time, time = e.time, fromPad = true))
        }
        for (code in (want - have).toList()) {
            have += code
            keyStage(PadKeyEvent(e.device, code, down = true, downTime = e.time, time = e.time, fromPad = true))
        }
        return true
    }

    /**
     * Focus loss (DRM master lost, suspend, window unfocused): every held
     * key gets a canceled up, axes return to 0 for hooks, repeats stop.
     */
    fun focusLost(time: Long = clock()) {
        val keys = held.values.toList()
        held.clear()
        stopRepeat()
        stickHeld.clear()
        triggerKeys.clear()
        normaliser?.reset()
        for (press in keys) {
            val up = press.copy(down = false, repeatCount = 0, time = time, canceled = true)
            normaliser?.dispatch(up) ?: sink(up)
        }
        for (device in motionDevices) hooks.motion(PadMotionEvent(device, AxisValues.EMPTY, time))
        motionDevices.clear()
    }

    /** One device went away: its held keys cancel, its stick/trigger state is forgotten. */
    fun deviceGone(device: Int, time: Long = clock()) {
        val keys = held.entries.filter { it.key.first == device }.map { it.value }
        held.entries.removeAll { it.key.first == device }
        if (repeating?.first == device) stopRepeat()
        stickHeld.remove(device)
        triggerKeys.forget(device)
        motionDevices.remove(device)
        for (press in keys) {
            val up = press.copy(down = false, repeatCount = 0, time = time, canceled = true)
            normaliser?.dispatch(up) ?: sink(up)
        }
    }

    companion object {
        /** Past half its reach a stick presses that D-pad key (design section 6 stage 4). */
        const val STICK_LINE = 0.5f
    }
}
