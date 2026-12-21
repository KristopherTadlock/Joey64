package com.joeysretro.joey64.linux.game

/**
 * The input order in game mode (design 03 section 4): hotkeys see every pad
 * event first; if the in-game UI captures input the scene gets it; otherwise
 * the game does. Pointer goes to the UI hit test first and reaches the touch
 * controls only on a miss. The hotkey set, the UI and the player mapping are
 * items 5/9/10; item 3 holds the order and the seam.
 */
class GameInputRouter<E>(
    private val hotkeys: (E) -> Boolean,
    private val uiCaptures: () -> Boolean,
    private val toUi: (E) -> Unit,
    private val toGame: (E) -> Unit,
    private val uiHitTest: (x: Float, y: Float) -> Boolean = { _, _ -> false },
    private val pointerToUi: (x: Float, y: Float, down: Boolean) -> Unit = { _, _, _ -> },
    private val pointerToTouchControls: (x: Float, y: Float, down: Boolean) -> Unit =
        { _, _, _ -> },
) {
    /** Returns true when a hotkey consumed the event. */
    fun padEvent(event: E): Boolean {
        if (hotkeys(event)) return true
        if (uiCaptures()) toUi(event) else toGame(event)
        return false
    }

    /** Returns true when the UI took the pointer event. */
    fun pointer(x: Float, y: Float, down: Boolean): Boolean {
        if (uiCaptures() && uiHitTest(x, y)) {
            pointerToUi(x, y, down)
            return true
        }
        pointerToTouchControls(x, y, down)
        return false
    }
}
