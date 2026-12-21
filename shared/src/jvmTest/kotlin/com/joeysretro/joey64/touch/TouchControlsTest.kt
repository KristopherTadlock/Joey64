package com.joeysretro.joey64.touch

import com.joeysretro.joey64.controls.N64Button
import com.joeysretro.joey64.game.Ticker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class ManualTicker(var now: Long = 0) : Ticker {
    private class Job(val at: Long, val run: () -> Unit) { var cancelled = false }
    private val jobs = mutableListOf<Job>()
    override fun after(delayMs: Long, run: () -> Unit): Ticker.Handle {
        val job = Job(now + delayMs, run)
        jobs += job
        return object : Ticker.Handle { override fun cancel() { job.cancelled = true } }
    }
    fun advanceTo(t: Long) {
        now = t
        while (true) {
            val job = jobs.filter { !it.cancelled && it.at <= now }.minByOrNull { it.at } ?: break
            jobs.remove(job)
            job.run()
        }
    }
}

class TouchControlsTest {
    private class Harness {
        val ticker = ManualTicker()
        val inputs = mutableListOf<Pair<Int, Pair<Float, Float>?>>()
        val actions = mutableListOf<Pair<TouchKind, Boolean>>()
        var presses = 0
        val controls = TouchControls(
            ticker = ticker,
            host = object : TouchControls.Host {
                override fun onTouchInput(bits: Int, stick: Pair<Float, Float>?) { inputs += bits to stick }
                override fun onTouchAction(c: TouchControl, down: Boolean) { actions += c.kind to down }
                override fun onPress() { presses++ }
            },
        )

        init { controls.resize(832f, 374f) }

        fun place(kind: TouchKind): Placed =
            TouchLayouts.place(controls.controls.first { it.kind == kind }, 832f, 374f, false)
    }

    @Test fun `show rules and controller used`() {
        val h = Harness()
        h.controls.apply(TouchSettings(show = TouchShow.NoController), controllerConnected = true)
        h.controls.setActive(true)
        assertTrue(h.controls.hidden)
        assertFalse(h.controls.showing)
        assertEquals(null, h.controls.frame)
        assertTrue(h.controls.touchedWhileHidden(down = true))
        assertTrue(h.controls.showing)
        h.controls.controllerUsed()
        assertTrue(h.controls.hidden)
        h.controls.apply(TouchSettings(show = TouchShow.Always), controllerConnected = true)
        assertTrue(h.controls.showing)
        h.controls.controllerUsed()
        assertTrue(h.controls.showing)
        h.controls.apply(TouchSettings(show = TouchShow.Never), controllerConnected = false)
        assertFalse(h.controls.showing)
        assertFalse(h.controls.touchedWhileHidden(down = true))
    }

    @Test fun `hide after fades only when no finger holds`() {
        val h = Harness()
        h.controls.apply(TouchSettings(show = TouchShow.Always, hideAfter = 5), controllerConnected = false)
        h.controls.setActive(true)
        h.ticker.advanceTo(4_999)
        assertTrue(h.controls.showing)
        h.ticker.advanceTo(5_000)
        assertTrue(h.controls.hidden)
        // Back on touch; a held button keeps them up past the fade.
        assertTrue(h.controls.touchedWhileHidden(down = true))
        val a = h.place(TouchKind.A)
        h.controls.fingerDown(1, a.cx, a.cy, first = true)
        h.ticker.advanceTo(20_000)
        assertTrue(h.controls.showing)
        h.controls.fingerUp(1, a.cx, a.cy, last = true)
        h.ticker.advanceTo(25_000)
        assertTrue(h.controls.hidden)
    }

    @Test fun `fingers give buttons stick actions and haptics`() {
        val h = Harness()
        h.controls.apply(TouchSettings(show = TouchShow.Always, haptics = true), controllerConnected = false)
        h.controls.setActive(true)
        val a = h.place(TouchKind.A)
        h.controls.fingerDown(1, a.cx, a.cy, first = true)
        assertEquals(1 shl N64Button.A.retroBit, h.inputs.last().first)
        assertEquals(1, h.presses)
        assertTrue(h.controls.drawState.pressed.isNotEmpty())
        val menu = h.place(TouchKind.Menu)
        h.controls.fingerDown(2, menu.cx, menu.cy, first = false)
        h.controls.fingerUp(2, menu.cx, menu.cy, last = false)
        assertEquals(listOf(TouchKind.Menu to true, TouchKind.Menu to false), h.actions)
        h.controls.fingerUp(1, a.cx, a.cy, last = true)
        assertEquals(0, h.inputs.last().first)
        // Inactive (pause menu up): everything is released.
        h.controls.fingerDown(1, a.cx, a.cy, first = true)
        h.controls.setActive(false)
        assertEquals(0, h.inputs.last().first)
        assertFalse(h.controls.showing)
    }

    @Test fun `haptics off means no press callback`() {
        val h = Harness()
        h.controls.apply(TouchSettings(show = TouchShow.Always, haptics = false), controllerConnected = false)
        h.controls.setActive(true)
        val a = h.place(TouchKind.A)
        h.controls.fingerDown(1, a.cx, a.cy, first = true)
        assertEquals(0, h.presses)
    }

    @Test fun `reapply keeps hidden unless show changed`() {
        val h = Harness()
        h.controls.apply(TouchSettings(show = TouchShow.NoController, opacity = 60), controllerConnected = true)
        h.controls.setActive(true)
        assertTrue(h.controls.hidden)
        h.controls.reapply(TouchSettings(show = TouchShow.NoController, opacity = 80))
        assertTrue(h.controls.hidden)
        h.controls.reapply(TouchSettings(show = TouchShow.Always, opacity = 80))
        assertFalse(h.controls.hidden)
        assertTrue(h.controls.showing)
    }
}

class TouchPainterTest {
    @Test fun `placed controls draw where Placed says`() {
        // The painter places through TouchLayouts.place; at the drawing's own size the A button is
        // at the mockup's centre, and its look is the mockup's blue at the default opacity.
        val a = TouchLayouts.LANDSCAPE.first { it.kind == TouchKind.A }
        val p = TouchLayouts.place(a, 832f, 374f, false)
        assertEquals(774f, p.cx, 0.01f)
        assertEquals(282f, p.cy, 0.01f)
        val look = TouchPainter.look(TouchKind.A)
        assertEquals(0x4678F0, look.rgb)
        assertEquals(1f, TouchPainter.multiplier(a, 60), 0.001f)
        assertEquals(0.5f, TouchPainter.multiplier(a, 30), 0.001f)
        assertEquals(0.35f, TouchPainter.multiplier(a.copy(hidden = true), 60), 0.001f)
        assertEquals(0xF9D036, TouchPainter.look(TouchKind.C).rgb)
        assertEquals(0xE24840, TouchPainter.look(TouchKind.Start).rgb)
    }

    @Test fun `net chip parts and slow threshold`() {
        val players = listOf(
            com.joeysretro.joey64.netplay.NetPlayer(1, "a", 18),
            com.joeysretro.joey64.netplay.NetPlayer(3, "b", 140),
        )
        assertEquals(
            listOf("P1 " to "18 ms", "P3 " to "140 ms"),
            com.joeysretro.joey64.launcher.ingame.netChipParts(players),
        )
        assertEquals(100, com.joeysretro.joey64.launcher.ingame.NET_CHIP_SLOW_MS)
        assertEquals(
            com.joeysretro.joey64.launcher.ingame.NET_CHIP_SLOW_MS,
            com.joeysretro.joey64.netplay.NetPlayers.SLOW_MS,
        )
    }
}
