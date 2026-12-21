package com.joeysretro.joey64.touch

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.joeysretro.joey64.game.Ticker

/** One frame of the touch layer for [TouchControlsLayer]: the controls, what's held, and whether they show. */
data class TouchFrame(
    val controls: List<TouchControl>,
    val portrait: Boolean,
    val opacity: Int,
    val state: TouchDrawState,
    val visible: Boolean,
)

/**
 * The touch controls' show/hide rules (item 10 section 10), shared: Android's TouchLayer hosts this in
 * its touchable window, Linux's InGameScene as a layer. Show rules (Always, When no controller, Never),
 * hide after, controller used, and the hidden-touch rule (a touch while hidden shows them and goes no
 * further) live here; windows, MotionEvents, finger events and haptics stay per platform.
 *
 * [ticker] schedules the hide-after fade; [onInput] hears Player 1's bits/stick when they change;
 * [onVisibility] hears the layer wanting its window/scene shown or not.
 */
class TouchControls(
    private val ticker: Ticker,
    private val host: Host,
    private val onVisibility: (Boolean) -> Unit = {},
    private val log: (String) -> Unit = {},
) {
    interface Host {
        /** Player 1's buttons and stick from touch changed (bits: RetroPad; stick: null when no finger is on it). */
        fun onTouchInput(bits: Int, stick: Pair<Float, Float>?)
        fun onTouchAction(c: TouchControl, down: Boolean)
        /** [c]'s press was taken away (TouchInput.Listener.onCancelled). */
        fun onTouchCancelled(c: TouchControl) = onTouchAction(c, false)
        /** Something new is held: haptics (Android's vibrator, Linux item 5's rumble, or none). */
        fun onPress() {}
        /** One finger came down and went up on no control, at these screen points (tap-to-open). */
        fun onEmptyTap(downX: Float, downY: Float, upX: Float, upY: Float) {}
    }

    var settings = TouchSettings()
        private set
    /** Hidden by a controller's press or by Hide when not touched; the next touch shows them. */
    var hidden by mutableStateOf(false)
        private set
    /** Off while the pause menu or another screen is over the game. */
    private var _active by mutableStateOf(false)
    val active: Boolean get() = _active
    var controls by mutableStateOf<List<TouchControl>>(emptyList())
        private set
    var drawState by mutableStateOf(TouchDrawState())
        private set
    private var width = 0f
    private var height = 0f
    private var lastBits = 0
    private var lastStick: Pair<Float, Float>? = null
    private var fade: Ticker.Handle? = null
    /** A lone finger that came down on no control: where, for [Host.onEmptyTap]. */
    private var emptyDown: Pair<Float, Float>? = null

    val input = TouchInput(object : TouchInput.Listener {
        override fun onAction(c: TouchControl, down: Boolean) = host.onTouchAction(c, down)
        override fun onCancelled(c: TouchControl) = host.onTouchCancelled(c)
        override fun onPress() { if (settings.haptics) host.onPress() }
    })

    /** The layer is up: active, not hidden, and not Never. */
    val showing: Boolean get() = _active && !hidden && settings.show != TouchShow.Never

    val frame: TouchFrame?
        get() = if (!showing) null else TouchFrame(controls, portrait(), settings.opacity, drawState, visible = true)

    fun portrait(): Boolean = height > width

    /** The panel/window size; a turn or resize lets every finger go and the game hears it now. */
    fun resize(w: Float, h: Float) {
        if (w == width && h == height) return
        width = w; height = h
        setupInput()
    }

    private fun setupInput() {
        controls = settings.resolved(portrait(), width, height)
        input.setup(controls, width, height, portrait(), settings)
        send()
        refreshDraw()
    }

    /** The settings for this play (All games, or the game's own); shown at once unless for when no controller is in use. */
    fun apply(s: TouchSettings, controllerConnected: Boolean) {
        settings = s
        hidden = s.show == TouchShow.NoController && controllerConnected
        setupInput()
        update()
        log("touch controls: ${s.show.name}${if (hidden) ", hidden until the screen is touched" else ""}")
    }

    /** Changed settings (the pause menu's Controls): shown or hidden as they were, unless Show changed. */
    fun reapply(s: TouchSettings) {
        val was = settings
        settings = s
        if (s.show != was.show) hidden = false
        setupInput()
        update()
    }

    /** Shown now, whatever hid them (Use touch controls when a controller disconnects). */
    fun showNow() {
        hidden = false
        update()
    }

    /** The game is playing (true) or something is over it (false: the pause menu, a page). */
    fun setActive(on: Boolean) {
        if (_active == on) return
        _active = on
        if (!on) release()
        update()
    }

    /** A controller was used: When no controller hides them. */
    fun controllerUsed() {
        if (settings.show == TouchShow.NoController && !hidden && showing) hide("a controller was used")
    }

    /**
     * A touch on the game's own surface, so the controls are hidden: they come back, and the touch
     * presses nothing. True when it was taken (the caller sends it no further).
     */
    fun touchedWhileHidden(down: Boolean): Boolean {
        if (!_active || settings.show == TouchShow.Never) return false
        if (down && hidden) {
            hidden = false
            update()
            touched()
            log("touch controls back")
        }
        return true
    }

    // ---- fingers (platform-neutral; Android converts MotionEvents, Linux item 5's finger events) ----

    /** [first] is the gesture's first finger (Android ACTION_DOWN, as opposed to a later pointer). */
    fun fingerDown(id: Int, x: Float, y: Float, first: Boolean, rawX: Float = x, rawY: Float = y) {
        input.down(id, x, y)
        emptyDown = if (first && input.holdsNothing(id)) rawX to rawY else null
        afterFinger()
    }

    fun fingerMove(id: Int, x: Float, y: Float) {
        input.move(id, x, y)
        afterFinger()
    }

    /** [last] is the gesture's last finger going up. */
    fun fingerUp(id: Int, x: Float, y: Float, last: Boolean, rawX: Float = x, rawY: Float = y) {
        val tap = emptyDown?.takeIf { last && input.holdsNothing(id) }
        input.up(id)
        emptyDown = null
        if (tap != null) {
            send(); refreshDraw()
            host.onEmptyTap(tap.first, tap.second, rawX, rawY)
            return
        }
        afterFinger()
    }

    fun fingerCancel() {
        input.cancel()
        emptyDown = null
        afterFinger()
    }

    /** A closing lid's touch taken back: returns the bits it had pressed, which must not reach the game. */
    fun takenBack(): Int {
        val was = input.buttonBits()
        input.cancel()
        emptyDown = null
        send(); refreshDraw()
        return was
    }

    private fun afterFinger() {
        touched()
        send()
        refreshDraw()
    }

    private fun refreshDraw() { drawState = input.drawState() }

    private fun hide(why: String) {
        hidden = true
        release()
        update()
        log("touch controls hidden: $why")
    }

    private fun touched() {
        fade?.cancel(); fade = null
        if (settings.hideAfter > 0) fade = ticker.after(settings.hideAfter * 1000L) {
            if (!input.holding) hide("not touched") else touched()
        }
    }

    private fun release() {
        input.cancel()
        send()
        refreshDraw()
    }

    private fun send() {
        val bits = input.buttonBits(); val stick = input.stick()
        if (bits == lastBits && stick == lastStick) return
        lastBits = bits; lastStick = stick
        host.onTouchInput(bits, stick)
    }

    private var wasShowing = false
    private fun update() {
        val want = showing
        if (want) touched() else { fade?.cancel(); fade = null }
        if (want != wasShowing) {
            wasShowing = want
            onVisibility(want)
        }
    }

    fun destroy() {
        _active = false
        release()
        update()
    }
}
