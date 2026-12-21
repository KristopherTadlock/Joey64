package com.joeysretro.joey64.launcher.ingame

import com.joeysretro.joey64.touch.TouchControls

/**
 * The one touch router over a game (item 10 section 6), shared instead of a Linux copy of
 * MainActivity.dispatchTouchEvent: platform-neutral finger events in, the decision out.
 *
 * - A screen up: touches go to the scene (Linux) / pass to the card's window (Android).
 * - Otherwise, where one scene receives every finger (Linux), each finger goes to the touch
 *   controls when they are shown and active; a finger on no control is an empty tap checked
 *   against the pop-up/badge boxes ([emptyTap], fed by TouchControls.Host.onEmptyTap).
 * - A touch while the controls are hidden shows them and goes no further.
 * - A down and an up on the same pop-up/badge/timer opens Achievements (or Sign-in for the
 *   Sign-in expired pop-up), exactly as dispatchTouchEvent did.
 *
 * Android keeps only the LidTouch filter and the MotionEvent conversion, and its touch window
 * still receives its own fingers (FLAG_SPLIT_TOUCH), so [routeToTouchControls] is false there.
 */
class InGameTouch(
    private val model: InGameUiModel,
    private val touchControls: () -> TouchControls?,
    /** The game is playing and touch may act (MainActivity.touchActive). */
    private val touchActive: () -> Boolean,
    private val hasTouchscreen: () -> Boolean = { true },
    private val routeToTouchControls: Boolean = true,
    /** A tap opened Achievements/Sign-in: the session opens the menu at it. */
    private val openTap: (InGameUiModel.Tap) -> Unit,
    /** A finger for the pause scene while a screen is up (Linux; Android's window takes it). */
    private val toScene: (Finger) -> Unit = {},
    /** Tap lookup; Android passes GameOverlay.tapAt so stale window boxes are cleared first. */
    private val tapAt: (Float, Float) -> InGameUiModel.Tap? = model::tapAt,
) {
    enum class Action { Down, Move, Up, Cancel }

    /** One finger event in panel pixels; [first]/[last] mark the gesture's first down / last up. */
    data class Finger(
        val id: Int, val action: Action, val x: Float, val y: Float,
        val first: Boolean = false, val last: Boolean = false,
        val rawX: Float = x, val rawY: Float = y,
    )

    enum class Result {
        /** To the pause scene / its window; the caller passes it on there. */
        Scene,
        /** Fed to the touch controls. */
        Touch,
        /** A tap on a pop-up/badge opened Achievements or Sign-in. */
        TapOpened,
        /** Taken by the hidden-controls rule (shown again, or swallowed while hidden). */
        HiddenShown,
        /** Not taken: the caller's normal dispatch. */
        Pass,
    }

    private var tapDown: InGameUiModel.Tap? = null
    /** The gesture that brought hidden controls back: swallowed whole, as Android's window misses it. */
    private var hiddenGesture = false

    /** A closing lid retracted the gesture: the pending tap is dropped. */
    fun retract() { tapDown = null; hiddenGesture = false }

    fun finger(f: Finger): Result {
        if (model.screen != null) {
            tapDown = null
            toScene(f)
            return Result.Scene
        }
        if (!hasTouchscreen()) return Result.Pass
        if (hiddenGesture) {
            if ((f.action == Action.Up && f.last) || f.action == Action.Cancel) hiddenGesture = false
            return Result.HiddenShown
        }
        val controls = touchControls()
        if (routeToTouchControls && controls != null && controls.showing && touchActive()) {
            when (f.action) {
                Action.Down -> controls.fingerDown(f.id, f.x, f.y, f.first, f.rawX, f.rawY)
                Action.Move -> controls.fingerMove(f.id, f.x, f.y)
                Action.Up -> controls.fingerUp(f.id, f.x, f.y, f.last, f.rawX, f.rawY)
                Action.Cancel -> controls.fingerCancel()
            }
            return Result.Touch
        }
        when (f.action) {
            Action.Down -> if (f.first) tapDown = tapAt(f.rawX, f.rawY)?.takeIf { opensAchievements(it) }
            Action.Up -> if (f.last) {
                val down = tapDown
                tapDown = null
                if (down != null && tapAt(f.rawX, f.rawY) == down) {
                    openTap(down)
                    return Result.TapOpened
                }
            }
            Action.Cancel -> tapDown = null
            Action.Move -> {}
        }
        if (tapDown != null) return Result.TapOpened
        if (controls?.touchedWhileHidden(f.action == Action.Down && f.first) == true) {
            if (f.action == Action.Down && f.first && routeToTouchControls) hiddenGesture = true
            return Result.HiddenShown
        }
        return Result.Pass
    }

    /**
     * A lone finger came down and went up on no touch control (TouchControls.Host.onEmptyTap):
     * checked against the pop-up/badge boxes. True when it opened something.
     */
    fun emptyTap(downX: Float, downY: Float, upX: Float, upY: Float): Boolean {
        if (model.screen != null) return false
        val down = tapAt(downX, downY)?.takeIf { opensAchievements(it) } ?: return false
        if (tapAt(upX, upY) != down) return false
        openTap(down)
        return true
    }

    companion object {
        fun opensAchievements(t: InGameUiModel.Tap): Boolean = when (t) {
            is InGameUiModel.Tap.Badges, InGameUiModel.Tap.Timer -> true
            is InGameUiModel.Tap.Popup -> t.popup.kind in setOf(
                InGamePopup.Kind.Achievement, InGamePopup.Kind.Progress,
                InGamePopup.Kind.Leaderboard, InGamePopup.Kind.LeaderboardResult,
                InGamePopup.Kind.ChallengeFailed, InGamePopup.Kind.Game,
            ) || signsIn(t)
        }

        fun signsIn(t: InGameUiModel.Tap): Boolean =
            t is InGameUiModel.Tap.Popup && t.popup.key == "ra" && t.popup.kind == InGamePopup.Kind.Account
    }
}
