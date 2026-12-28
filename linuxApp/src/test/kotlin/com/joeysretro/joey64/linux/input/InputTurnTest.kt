package com.joeysretro.joey64.linux.input

import com.joeysretro.joey64.launcher.controls.UiInput
import com.joeysretro.joey64.linux.shell.ShellScheduler
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals

/** The library's input after a frame that took longer than the repeat delay. */
class InputTurnTest {
    private var now = 1_000L
    private val scheduler = ShellScheduler { now }
    private val queue = ConcurrentLinkedQueue<InputAction>()
    private var moves = 0
    private val ui = UiInput(scheduler, clock = { now }, sink = { e ->
        if (e.down && e.code == PadKey.DPAD_DOWN) moves++
        true
    })
    // The paths stand for the key's two ways; EvdevDevices' own reading is InputTest's.
    private val turn = InputTurn(queue, scheduler) { action ->
        val down = (action as InputAction.Removed).path == "down"
        ui.key(PadKeyEvent(device = 1, code = PadKey.DPAD_DOWN, down = down, downTime = now, time = now, fromPad = true))
    }

    @Test fun `a short press during a long frame moves once`() {
        queue += InputAction.Removed("down")
        turn.run()
        assertEquals(1, moves)
        now += 500 // a slow frame; the release waited in the queue
        queue += InputAction.Removed("up")
        turn.run()
        assertEquals(1, moves)
        now += 1_000
        turn.run()
        assertEquals(1, moves)
    }

    @Test fun `a held key still repeats`() {
        queue += InputAction.Removed("down")
        turn.run()
        now += 400
        turn.run()
        assertEquals(2, moves)
        now += 50
        turn.run()
        assertEquals(3, moves)
    }
}
