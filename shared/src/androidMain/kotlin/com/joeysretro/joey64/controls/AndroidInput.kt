package com.joeysretro.joey64.controls

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.platform.AxisValues
import com.joeysretro.joey64.platform.LayoutToggle
import com.joeysretro.joey64.platform.PadAxis
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PadMotionEvent
import com.joeysretro.joey64.platform.RepeatTiming
import com.joeysretro.joey64.platform.Scheduler

/**
 * The Android adapters for item 5's shared input core: InputDevice to
 * [PadInfo], KeyEvent/MotionEvent to the shared events and back, the
 * Settings.System layout toggle, ViewConfiguration repeat timing, a
 * Handler scheduler, Vibrator motors, and the one InputDeviceListener
 * feeding [ConnectedPads]. Everything that decides what input means is
 * shared; only these OS calls stay here.
 */

fun InputDevice.toPadInfo(): PadInfo {
    val pad = !isVirtual &&
        (sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK)
    val cls = when {
        pad -> PadClass.PAD
        sources and InputDevice.SOURCE_TOUCHSCREEN == InputDevice.SOURCE_TOUCHSCREEN -> PadClass.TOUCHSCREEN
        sources and InputDevice.SOURCE_KEYBOARD == InputDevice.SOURCE_KEYBOARD -> PadClass.KEYBOARD
        sources and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE -> PadClass.MOUSE
        else -> PadClass.OTHER
    }
    val vib = if (Build.VERSION.SDK_INT >= 31) vibratorManager?.defaultVibrator
        else @Suppress("DEPRECATION") vibrator
    return PadInfo(
        id = id,
        identity = descriptor ?: "",
        name = name ?: "",
        vendor = vendorId,
        product = productId,
        external = isExternal,
        virtual = isVirtual,
        pad = pad,
        hasKeys = { codes -> hasKeys(*codes) },
        axes = motionRanges.map { it.axis }.toSet(),
        vibrator = vib?.hasVibrator() == true,
        deviceClass = cls,
    )
}

fun KeyEvent.padEvent(): PadKeyEvent = PadKeyEvent(
    device = deviceId,
    code = keyCode,
    down = action == KeyEvent.ACTION_DOWN,
    repeatCount = repeatCount,
    downTime = downTime,
    time = eventTime,
    scanCode = scanCode,
    canceled = isCanceled,
    fromPad = source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
        source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK ||
        device?.let { it.toPadInfo().let { info -> info.pad && !info.virtual } } == true,
    metaState = metaState,
    longPress = isLongPress,
)

private val MOTION_AXES = intArrayOf(
    PadAxis.X, PadAxis.Y, PadAxis.Z, PadAxis.RX, PadAxis.RY, PadAxis.RZ,
    PadAxis.HAT_X, PadAxis.HAT_Y, PadAxis.LTRIGGER, PadAxis.RTRIGGER, PadAxis.GAS, PadAxis.BRAKE,
)

fun MotionEvent.padMotion(): PadMotionEvent = PadMotionEvent(
    device = deviceId,
    axes = AxisValues(MOTION_AXES.associateWith { getAxisValue(it) }),
    time = eventTime,
    fromPad = isFromSource(InputDevice.SOURCE_JOYSTICK) || isFromSource(InputDevice.SOURCE_GAMEPAD),
)

/** A shared key event back as an Android one, for the window sink. */
fun PadKeyEvent.toKeyEvent(): KeyEvent = KeyEvent(
    downTime, time,
    if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
    code, repeatCount, metaState, device, scanCode,
    (if (canceled) KeyEvent.FLAG_CANCELED else 0) or (if (longPress) KeyEvent.FLAG_LONG_PRESS else 0),
    if (fromPad) InputDevice.SOURCE_GAMEPAD else InputDevice.SOURCE_KEYBOARD,
)

/** [LidTouch]'s rule for a real event, with the log line. */
fun LidTouch.verdict(e: MotionEvent): LidTouch.Verdict {
    val kind = when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> LidTouch.Kind.DOWN
        MotionEvent.ACTION_POINTER_DOWN -> LidTouch.Kind.POINTER_DOWN
        MotionEvent.ACTION_MOVE -> LidTouch.Kind.MOVE
        MotionEvent.ACTION_POINTER_UP -> LidTouch.Kind.POINTER_UP
        MotionEvent.ACTION_UP -> LidTouch.Kind.UP
        MotionEvent.ACTION_CANCEL -> LidTouch.Kind.CANCEL
        else -> return LidTouch.Verdict.PASS
    }
    val i = e.actionIndex
    val v = verdict(kind, e.eventTime, e.getX(i), e.getY(i))
    if (v == LidTouch.Verdict.CANCEL) JLog.i("Joey64Input",
        "touch dropped: ${e.pointerCount} pointers on one spot within ${LidTouch.WINDOW_MS} ms, as a closing lid makes")
    return v
}

/**
 * Runs [e] through the lid rule and gives it to [deliver] when it passes; on the burst,
 * [deliver] gets an ACTION_CANCEL copy instead. Returns true when used up here, null to pass on.
 */
fun LidTouch.filter(e: MotionEvent, deliver: (MotionEvent) -> Boolean): Boolean? = when (verdict(e)) {
    LidTouch.Verdict.PASS -> null
    LidTouch.Verdict.DROP -> true
    LidTouch.Verdict.CANCEL -> {
        val c = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
        try { deliver(c) } finally { c.recycle() }
        true
    }
}

/** The Settings.System layout-toggle read, at most twice a second so a flip in game counts. */
class AndroidLayoutToggle(context: Context) : LayoutToggle {
    private val resolver = context.applicationContext.contentResolver
    @Volatile private var readAt = 0L
    @Volatile private var value: String? = null
    @Volatile private var key: String? = null

    override fun isXbox(settingKey: String, xboxValue: String): Boolean {
        val now = SystemClock.uptimeMillis()
        if (key != settingKey || now - readAt > 500) {
            key = settingKey
            readAt = now
            value = try { Settings.System.getString(resolver, settingKey) } catch (e: Exception) { null }
        }
        return value == xboxValue
    }
}

/** Repeat timing from ViewConfiguration, so a user's accessibility touch-and-hold setting counts. */
class AndroidRepeatTiming(context: Context) : RepeatTiming {
    // ViewConfiguration's repeat values are static (API 28); context kept for the call sites.
    override val firstMs: Long get() = ViewConfiguration.getKeyRepeatTimeout().toLong()
    override val everyMs: Long get() = ViewConfiguration.getKeyRepeatDelay().toLong()
}

/** A Scheduler on the main Handler. */
class HandlerScheduler(private val handler: Handler = Handler(Looper.getMainLooper())) : Scheduler {
    override fun postDelayed(delayMs: Long, task: () -> Unit): Scheduler.Handle {
        val runnable = Runnable { task() }
        handler.postDelayed(runnable, delayMs)
        return Scheduler.Handle { handler.removeCallbacks(runnable) }
    }
}

/** Android motors for [RumbleRouter]: each pad's own vibrator, else the device's. */
class AndroidVibrators(private val context: Context) : Vibrators {
    private fun wrap(v: Vibrator?): VibratorMotor? = v?.takeIf { it.hasVibrator() }?.let { vib ->
        object : VibratorMotor {
            override val hasAmplitudeControl: Boolean get() = vib.hasAmplitudeControl()
            override fun vibrate(ms: Long, amplitude: Int) {
                vib.vibrate(VibrationEffect.createOneShot(ms,
                    if (amplitude in 1..255) amplitude else VibrationEffect.DEFAULT_AMPLITUDE))
            }
            override fun cancel() = vib.cancel()
        }
    }

    override fun pad(deviceId: Int): VibratorMotor? {
        val pad = InputDevice.getDevice(deviceId) ?: return null
        return wrap(if (Build.VERSION.SDK_INT >= 31) pad.vibratorManager?.defaultVibrator
            else @Suppress("DEPRECATION") pad.vibrator)
    }

    override fun device(): VibratorMotor? = wrap(
        if (Build.VERSION.SDK_INT >= 31)
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
}

/**
 * Feeds [ConnectedPads] from Android's one InputDeviceListener (item 5
 * design section 4). Register in onCreate, [close] in onDestroy.
 */
class AndroidConnectedPads(context: Context, val pads: ConnectedPads = ConnectedPads()) {
    private val manager = context.getSystemService(InputManager::class.java)
    private val listener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) {
            InputDevice.getDevice(id)?.let { pads.upsert(it.toPadInfo()) }
        }
        override fun onInputDeviceRemoved(id: Int) = pads.remove(id)
        override fun onInputDeviceChanged(id: Int) {
            InputDevice.getDevice(id)?.let { pads.upsert(it.toPadInfo()) }
        }
    }

    init {
        pads.replaceAll(InputDevice.getDeviceIds().toList()
            .mapNotNull { InputDevice.getDevice(it)?.toPadInfo() })
        manager?.registerInputDeviceListener(listener, null)
    }

    fun close() {
        manager?.unregisterInputDeviceListener(listener)
    }
}
