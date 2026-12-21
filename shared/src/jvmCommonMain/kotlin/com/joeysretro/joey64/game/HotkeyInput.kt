package com.joeysretro.joey64.game

import com.joeysretro.joey64.controls.HotkeyAction
import com.joeysretro.joey64.controls.Hotkeys
import com.joeysretro.joey64.controls.TriggerKeys
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent

/**
 * Item 9 section 9: MainActivity.dispatchKeyEvent's hotkey dispatch as a
 * state machine with no platform types. The shell feeds [PadKeyEvent]s
 * (face-layout swap already applied, item 5) and the callbacks below are
 * the session's handlers; a key this returns false for is the game's.
 *
 * Rules kept from dispatchKeyEvent: the pause-menu button alone opens on
 * the press and swallows both edges; the hotkey button held makes the
 * next button a hotkey, and a release whose press went to the game stays
 * the game's; alone hotkeys win over the game's use of the button;
 * axis triggers act as L2/R2 hotkeys through [TriggerKeys]; a pad with
 * no Back opens the menu with hotkey button + Y while no hotkey has + Y.
 */
class HotkeyInput(
    var hotkeys: Hotkeys,
    private val cb: Callbacks,
) {
    interface Callbacks {
        fun inGame(): Boolean
        fun quitting(): Boolean
        fun menuOpen(): Boolean
        fun openMenu()
        /** A hotkey edge: [down] is a fresh press (no repeat). */
        fun hotkeyEdge(action: HotkeyAction, down: Boolean, repeat: Boolean)
        /** The hotkey button was released: held hotkeys (FF, slow, rewind, GameShark, volume) let go. */
        fun hotkeyButtonReleased()
        fun gameSharkHeld(): Boolean
        fun gameSharkRelease()
        fun volumeHeld(): Boolean
        fun volumeRelease()
        /** A macro's button let go; true when it was a macro's. */
        fun macroKeyUp(code: Int): Boolean
        /** A macro on this button (with or without the hotkey button); true when taken. */
        fun macroKey(device: Int, code: Int, down: Boolean, withHotkey: Boolean): Boolean
        /** Player for a device, -1 for none. */
        fun playerFor(device: Int): Int
        /** This pad has no Back key (pause by Y applies). */
        fun padHasNoBack(device: Int): Boolean
    }

    var hotkeyHeld = false
        private set
    private val hotkeyPresses = HashSet<Int>()
    private val triggerKeys = TriggerKeys()
    private val axisHotkeys = HashMap<Int, HotkeyAction>()
    /** Dev N64_HOTKEY_RELEASE=0: the old way, every release while held is the hotkey's. */
    var oldHotkeyRelease = false

    /** Returns true when the event was consumed (not the game's). */
    fun key(e: PadKeyEvent): Boolean {
        val code = e.code
        val down = e.down && e.repeatCount == 0
        val inGame = cb.inGame()
        // A pad on Both whose trigger axis came first already pressed this hotkey.
        if (triggerKeys.key(e.device, code) && axisHotkeys.remove(code) != null && e.down) return true
        if (inGame && hotkeys.isAlone(HotkeyAction.PauseMenu) && code == hotkeys.keys[HotkeyAction.PauseMenu]) {
            if (down && !cb.quitting() && !cb.menuOpen()) cb.openMenu()
            return true
        }
        if (!e.down && cb.macroKeyUp(code)) return true
        if (inGame && code == hotkeys.button) {
            if (e.down) {
                if (e.repeatCount == 0) hotkeyHeld = true
            } else {
                hotkeyHeld = false; hotkeyPresses.clear(); cb.hotkeyButtonReleased()
            }
            return true
        }
        if (inGame && cb.gameSharkHeld() && !e.down && code == hotkeys.keys[HotkeyAction.GameShark]) {
            cb.gameSharkRelease(); return true
        }
        if (cb.volumeHeld() && !e.down &&
            (code == hotkeys.keys[HotkeyAction.VolumeUp] || code == hotkeys.keys[HotkeyAction.VolumeDown])) cb.volumeRelease()
        if (hotkeyHeld && inGame) {
            hotkeys.actionFor(code, alone = false)?.let { action ->
                val gamesRelease = !e.down && !hotkeyPresses.remove(code) && !oldHotkeyRelease
                if (!gamesRelease) {
                    if (e.down) hotkeyPresses.add(code)
                    cb.hotkeyEdge(action, down, e.down && e.repeatCount > 0)
                    return true
                }
            }
            if (cb.playerFor(e.device) >= 0 && cb.macroKey(e.device, code, e.down, withHotkey = true)) return true
            if (code == PadKey.BUTTON_Y && down && pauseByY(e.device)) {
                if (!cb.quitting() && !cb.menuOpen()) cb.openMenu()
                return true
            }
        }
        if (inGame) hotkeys.actionFor(code, alone = true)?.let { action ->
            cb.hotkeyEdge(action, down, e.down && e.repeatCount > 0); return true
        }
        if (inGame && cb.playerFor(e.device) >= 0 && cb.macroKey(e.device, code, e.down, withHotkey = false)) return true
        return false
    }

    /** Hotkey button + Y opens the menu only while PauseMenu is Back alone and no hotkey has + Y. */
    fun pauseByY(device: Int): Boolean =
        cb.padHasNoBack(device) && hotkeys.isAlone(HotkeyAction.PauseMenu) &&
            hotkeys.keys[HotkeyAction.PauseMenu] == PadKey.BACK &&
            hotkeys.actionFor(PadKey.BUTTON_Y, alone = false) == null

    /**
     * Trigger depths from a motion event: axis presses/releases become
     * hotkey edges while the hotkey button is held (or alone), through
     * [TriggerKeys]. Returns the (code, down) pairs taken as hotkeys.
     */
    fun triggerAxes(device: Int, lt: Float, rt: Float): List<Pair<Int, Boolean>> {
        val taken = ArrayList<Pair<Int, Boolean>>()
        for ((code, down) in triggerKeys.axes(device, lt, rt)) {
            val action = when {
                hotkeyHeld -> hotkeys.actionFor(code, alone = false)
                else -> hotkeys.actionFor(code, alone = true)
            }
            if (action != null && cb.inGame()) {
                if (down) axisHotkeys[code] = action else axisHotkeys.remove(code)
                cb.hotkeyEdge(action, down, repeat = false)
                taken += code to down
            }
        }
        return taken
    }

    fun padGone(device: Int) { triggerKeys.forget(device) }

    fun releaseAll() {
        hotkeyHeld = false; hotkeyPresses.clear(); axisHotkeys.clear(); triggerKeys.clear()
    }
}
