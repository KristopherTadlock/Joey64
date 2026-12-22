package com.joeysretro.joey64.platform

/**
 * The one key/motion/pointer event vocabulary shared code speaks (item 5
 * design section 3): Android's codes ([PadKey]/[PadAxis]), built by each
 * platform layer from its own OS events -- Android's KeyEvent/MotionEvent
 * adapter, Linux's evdev reader. Item 6's popup and list code reads
 * [PadKeyEvent] through padEvent() rather than defining a second type.
 */
class PadKeyEvent(
    /** Process-unique device id, never reused (Android InputDevice.getId's contract). */
    val device: Int,
    val code: Int,
    val down: Boolean,
    val repeatCount: Int = 0,
    /** When the press began (the platform's uptime clock, ms); repeats and the release carry it. */
    val downTime: Long = 0L,
    val time: Long = 0L,
    /** The kernel scan code, for logs and face-button identification; 0 when unknown/synthetic. */
    val scanCode: Int = 0,
    val canceled: Boolean = false,
    /** From a gamepad/joystick device, as Android's SOURCE_GAMEPAD. */
    val fromPad: Boolean = false,
    /** Modifier state, as Android's KeyEvent metaState bits; 0 on Linux until text entry (item 6). */
    val metaState: Int = 0,
    /** Android's FLAG_LONG_PRESS: the system marked this repeat a long press (item 6, RemoteKeys). */
    val longPress: Boolean = false,
) {
    fun copy(
        device: Int = this.device, code: Int = this.code, down: Boolean = this.down,
        repeatCount: Int = this.repeatCount, downTime: Long = this.downTime, time: Long = this.time,
        scanCode: Int = this.scanCode, canceled: Boolean = this.canceled,
        fromPad: Boolean = this.fromPad, metaState: Int = this.metaState,
        longPress: Boolean = this.longPress,
    ) = PadKeyEvent(device, code, down, repeatCount, downTime, time, scanCode, canceled, fromPad, metaState, longPress)

    override fun toString() =
        "PadKeyEvent(dev=$device code=$code ${if (down) "down" else "up"} repeat=$repeatCount" +
            (if (canceled) " canceled" else "") + ")"
}

/** Axis readings by [PadAxis] id; absent axes read 0. Immutable snapshot per motion event. */
class AxisValues(private val values: Map<Int, Float>) {
    operator fun get(axis: Int): Float = values[axis] ?: 0f
    fun asMap(): Map<Int, Float> = values
    override fun equals(other: Any?) = other is AxisValues && other.values == values
    override fun hashCode() = values.hashCode()
    override fun toString() = "AxisValues$values"

    companion object {
        val EMPTY = AxisValues(emptyMap())
        fun of(vararg pairs: Pair<Int, Float>) = AxisValues(mapOf(*pairs))
    }
}

class PadMotionEvent(
    val device: Int,
    val axes: AxisValues,
    val time: Long = 0L,
    val fromPad: Boolean = true,
)

enum class PointerAction { DOWN, POINTER_DOWN, MOVE, POINTER_UP, UP, CANCEL }

/** One touch pointer, in scene (logical) pixels, with a stable id for the gesture. */
data class Pointer(val id: Int, val x: Float, val y: Float)

class PointerEvent(
    val action: PointerAction,
    /** Index into [pointers] of the pointer that changed (DOWN/UP/POINTER_*), else 0. */
    val actionIndex: Int,
    val pointers: List<Pointer>,
    val time: Long = 0L,
    val device: Int = -1,
) {
    override fun toString() = "PointerEvent($action idx=$actionIndex $pointers)"
}

/**
 * Key-repeat timing (item 5 design section 6 stage 3): Android reads
 * ViewConfiguration (a user's accessibility touch-and-hold setting counts);
 * Linux pins [PINNED], measured against the framework.
 */
interface RepeatTiming {
    val firstMs: Long
    val everyMs: Long

    companion object {
        /** Android's defaults: long-press timeout 400 ms, then every 50 ms. */
        val PINNED: RepeatTiming = object : RepeatTiming {
            override val firstMs = 400L
            override val everyMs = 50L
        }
    }
}

/** Delayed work for the shared input stages: Android's Handler, the Linux shell clock. */
interface Scheduler {
    /** Run [task] after [delayMs]; the returned handle cancels it if not yet run. */
    fun postDelayed(delayMs: Long, task: () -> Unit): Handle

    fun interface Handle {
        fun cancel()
    }
}

/**
 * The Xbox/Nintendo layout toggle read (item 5 design section 4): Android
 * reads Settings.System; Linux answers false, since a Linux firmware applies
 * its own swap before Joey64 sees a code.
 */
fun interface LayoutToggle {
    fun isXbox(settingKey: String, xboxValue: String): Boolean

    companion object {
        val NEVER = LayoutToggle { _, _ -> false }
    }
}
