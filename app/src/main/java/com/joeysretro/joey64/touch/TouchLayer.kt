package com.joeysretro.joey64.touch

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.OverlayOwner
import com.joeysretro.joey64.controls.verdict
import com.joeysretro.joey64.game.HandlerTicker
import com.joeysretro.joey64.overlayComposeView

/**
 * The Android host of the touch controls (item 10 section 11): the shared [TouchControls] rules and
 * [TouchControlsLayer] drawing in a panel window of their own over the game (the game draws straight
 * into the activity's window) that takes touches but never focus, so the pad still goes to the game.
 * While they're hidden the window is removed, and the next touch on the game's window
 * ([touchedWhileHidden]) brings them back without pressing. Haptics are the vibrator here; Linux
 * uses item 5's rumble.
 */
class TouchLayer(private val activity: Activity, private val host: Host) {
    interface Host {
        /** Player 1's buttons and stick from touch changed (bits: RetroPad; stick: null when no finger is on it). */
        fun onTouchInput(bits: Int, stick: Pair<Float, Float>?)
        fun onTouchAction(c: TouchControl, down: Boolean)
        /** [c]'s press was taken away (TouchInput.Listener.onCancelled). */
        fun onTouchCancelled(c: TouchControl) = onTouchAction(c, false)
        /** A closing lid's touch was taken back (LidTouch): [bits], the buttons it pressed, must not reach the game. */
        fun onTouchTakenBack(bits: Int)
        /** One finger came down and went up on no control, at these screen points. */
        fun onEmptyTap(downX: Float, downY: Float, upX: Float, upY: Float)
    }

    private val owner = OverlayOwner()
    private var added = false

    private val vibrator: Vibrator? = try {
        if (Build.VERSION.SDK_INT >= 31) (activity.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        else @Suppress("DEPRECATION") (activity.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
    } catch (e: Exception) { null }

    /** The shared rules/state; MainActivity's InGameTouch reads them for the hidden-touch rule. */
    val controls = TouchControls(
        ticker = HandlerTicker(),
        host = object : TouchControls.Host {
            override fun onTouchInput(bits: Int, stick: Pair<Float, Float>?) = host.onTouchInput(bits, stick)
            override fun onTouchAction(c: TouchControl, down: Boolean) = host.onTouchAction(c, down)
            override fun onTouchCancelled(c: TouchControl) = host.onTouchCancelled(c)
            override fun onPress() {
                try { vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)) } catch (e: Exception) {}
            }
            override fun onEmptyTap(downX: Float, downY: Float, upX: Float, upY: Float) =
                host.onEmptyTap(downX, downY, upX, upY)
        },
        onVisibility = { want -> update(want) },
        log = { JLog.i(TAG, it) },
    )

    private val lid = com.joeysretro.joey64.controls.LidTouch()

    @SuppressLint("ClickableViewAccessibility")
    private val view: ComposeView = activity.overlayComposeView(owner).apply {
        setContent {
            val frame = controls.frame
            if (frame != null) TouchControlsLayer(
                frame.controls, frame.portrait, frame.opacity, frame.state,
                modifier = Modifier.fillMaxSize(),
            )
        }
        addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            controls.resize((r - l).toFloat(), (b - t).toFloat())
        }
        setOnTouchListener { _, e -> onTouch(e) }
    }

    private fun onTouch(e: MotionEvent): Boolean {
        when (lid.verdict(e)) {
            com.joeysretro.joey64.controls.LidTouch.Verdict.DROP -> return true
            com.joeysretro.joey64.controls.LidTouch.Verdict.CANCEL -> {
                host.onTouchTakenBack(controls.takenBack())
                return true
            }
            com.joeysretro.joey64.controls.LidTouch.Verdict.PASS -> {}
        }
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                controls.fingerDown(
                    e.getPointerId(i), e.getX(i), e.getY(i),
                    first = e.actionMasked == MotionEvent.ACTION_DOWN,
                    rawX = e.rawX, rawY = e.rawY,
                )
            MotionEvent.ACTION_MOVE -> for (k in 0 until e.pointerCount)
                controls.fingerMove(e.getPointerId(k), e.getX(k), e.getY(k))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                controls.fingerUp(
                    e.getPointerId(i), e.getX(i), e.getY(i),
                    last = e.actionMasked == MotionEvent.ACTION_UP,
                    rawX = e.rawX, rawY = e.rawY,
                )
            MotionEvent.ACTION_CANCEL -> controls.fingerCancel()
        }
        return true
    }

    /** The settings for this play; shown at once unless they're for when no controller is in use. */
    fun apply(s: TouchSettings, controllerConnected: Boolean) = controls.apply(s, controllerConnected)

    /** Changed settings (the pause menu's Controls): shown or hidden as they were, unless Show changed. */
    fun reapply(s: TouchSettings) = controls.reapply(s)

    /** Shown now, whatever hid them (Use touch controls when a controller disconnects). */
    fun showNow() = controls.showNow()

    /** The game is playing (true) or something is over it (false: the pause menu, a page). */
    fun setActive(on: Boolean) = controls.setActive(on)

    /** A controller was used: When no controller hides them. */
    fun controllerUsed() = controls.controllerUsed()

    /**
     * A touch on the game's own window, so the controls are hidden: they come back, and the touch
     * presses nothing. True when it was taken.
     */
    fun touchedWhileHidden(e: MotionEvent): Boolean =
        controls.touchedWhileHidden(e.actionMasked == MotionEvent.ACTION_DOWN)

    val showing: Boolean get() = added

    private fun update(want: Boolean) {
        if (want == added) return
        if (want) {
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_SPLIT_TOUCH,
                PixelFormat.TRANSLUCENT,
            ).apply {
                token = activity.window.decorView.windowToken
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                title = "Joey64 touch controls"
            }
            try {
                activity.windowManager.addView(view, lp)
                added = true
                controls.resize(view.width.toFloat(), view.height.toFloat())
            } catch (e: Exception) { JLog.e(TAG, "touch controls: can't add their window: $e") }
        } else {
            try { activity.windowManager.removeView(view) } catch (e: Exception) {}
            added = false
        }
    }

    fun destroy() {
        controls.destroy()
        if (added) {
            try { activity.windowManager.removeViewImmediate(view) } catch (e: Exception) {}
            added = false
        }
        owner.destroy()
    }

    companion object { private const val TAG = "Joey64" }
}
