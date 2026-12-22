package com.joeysretro.joey64.game

import com.joeysretro.joey64.controls.HotkeyAction
import com.joeysretro.joey64.host.GameHost
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.touch.TouchControl
import com.joeysretro.joey64.touch.TouchControls
import com.joeysretro.joey64.touch.TouchKind
import com.joeysretro.joey64.touch.TouchSettings
import com.joeysretro.joey64.touch.TouchShow

/**
 * The touch controls in a play: MainActivity's touchHost over the shared
 * [TouchControls]. Their buttons and stick are player 1's, their actions
 * the hotkeys'. Made only on a device with a touchscreen.
 */
internal class GameTouch(
    private val host: GameHost,
    private val controls: GameControls,
    ui: InGameUiModel,
    ticker: Ticker,
    private val quitting: () -> Boolean,
    private val openMenu: () -> Unit,
    private val hotkey: (HotkeyAction) -> Unit,
    /** Fast-forward waits until the player leaves the room; true when it was refused (and said). */
    private val ffBlocked: () -> Boolean,
    private val emptyTap: (Float, Float, Float, Float) -> Unit,
    log: (String) -> Unit,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private var ffDown = 0L
    private var ffWasOn = false

    val layer = TouchControls(ticker, object : TouchControls.Host {
        override fun onTouchInput(bits: Int, stick: Pair<Float, Float>?) = controls.touch(bits, stick)
        override fun onTouchAction(c: TouchControl, down: Boolean) {
            if (quitting()) return
            when (c.kind) {
                TouchKind.Menu -> if (!down) openMenu()
                TouchKind.FastForward -> fastForward(down)
                TouchKind.SaveState -> if (!down) hotkey(HotkeyAction.Save)
                TouchKind.LoadState -> if (!down) hotkey(HotkeyAction.Load)
                TouchKind.Screenshot -> if (down) hotkey(HotkeyAction.Screenshot)
                TouchKind.Macro -> controls.touchMacro(c.macro, down)
                else -> {}
            }
        }
        // A press taken away: the menu doesn't open, a fast-forward press goes back to what it was, a macro stops.
        override fun onTouchCancelled(c: TouchControl) {
            if (quitting()) return
            when (c.kind) {
                TouchKind.FastForward -> if (controls.fastForward != ffWasOn) controls.setFastForward(ffWasOn)
                TouchKind.Macro -> controls.touchMacro(c.macro, false)
                else -> {}
            }
        }
        override fun onEmptyTap(downX: Float, downY: Float, upX: Float, upY: Float) = emptyTap(downX, downY, upX, upY)
    }, log = log).also { ui.touchControls = it }

    /** A tap turns fast-forward on or off, a hold is for while held. */
    private fun fastForward(down: Boolean) {
        if (down) {
            ffWasOn = controls.fastForward
            if (ffBlocked()) return
            ffDown = clockMs()
            controls.setFastForward(!controls.fastForward)
        } else if (!ffWasOn && controls.fastForward && clockMs() - ffDown >= HOLD_MS) controls.setFastForward(false)
    }

    /** At the start ([fresh]), or after a change in the pause menu. */
    fun apply(s: TouchSettings, fresh: Boolean, padConnected: Boolean) {
        if (fresh) layer.apply(s, padConnected) else layer.reapply(s)
        // A portrait picture sits near the top, room for the controls under it, unless they're never shown.
        host.setPortraitTop(if (s.show == TouchShow.Never) -1 else PORTRAIT_TOP_PER_MILLE)
    }

    val ready: Boolean get() = layer.settings.show != TouchShow.Never

    /** The fingers on the screen were taken away: what they pressed never reaches the game. */
    fun takenBack() { host.forgetTaps(0, layer.takenBack()) }

    fun close(ui: InGameUiModel) { ui.touchControls = null; layer.destroy() }

    private companion object {
        const val HOLD_MS = 400L
        const val PORTRAIT_TOP_PER_MILLE = 48
    }
}
