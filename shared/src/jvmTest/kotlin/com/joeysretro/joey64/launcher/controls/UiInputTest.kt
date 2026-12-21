package com.joeysretro.joey64.launcher.controls

import com.joeysretro.joey64.platform.AxisValues
import com.joeysretro.joey64.platform.PadAxis
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PadMotionEvent
import com.joeysretro.joey64.platform.RepeatTiming
import com.joeysretro.joey64.platform.Scheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UiInputTest {
    private class FakeScheduler : Scheduler {
        var now = 0L
        private data class Task(val due: Long, val run: () -> Unit) { var canceled = false }
        private val tasks = ArrayList<Task>()
        override fun postDelayed(delayMs: Long, task: () -> Unit): Scheduler.Handle {
            val t = Task(now + delayMs, task)
            tasks += t
            return Scheduler.Handle { t.canceled = true }
        }
        fun advance(ms: Long) {
            val target = now + ms
            while (true) {
                val next = tasks.filter { !it.canceled && it.due <= target }.minByOrNull { it.due } ?: break
                tasks.remove(next)
                now = next.due
                next.run()
            }
            now = target
        }
    }

    private class Harness(timing: RepeatTiming = RepeatTiming.PINNED) {
        val scheduler = FakeScheduler()
        val sent = ArrayList<PadKeyEvent>()
        val controls = ArrayList<Control>()
        var leftTouch = 0
        val handler: (Control) -> Boolean = { controls += it; true }
        val ui = UiInput(
            scheduler = scheduler,
            clock = { scheduler.now },
            timing = { timing },
            leaveTouchMode = { leftTouch++ },
            sink = { sent += it; true },
        )
        init { ControlBus.setHandler(handler) }
        fun close() = ControlBus.clearHandler(handler)
        fun key(code: Int, down: Boolean, device: Int = 1, downTime: Long = scheduler.now) =
            ui.key(PadKeyEvent(device, code, down, downTime = downTime, time = scheduler.now, fromPad = true))
        fun codes() = sent.map { it.code to it.down }
    }

    @Test fun aConfirmsOnReleaseOnlyWhenPressWasSeen() {
        val h = Harness()
        try {
            h.key(PadKey.BUTTON_A, true, downTime = 10)
            assertEquals(emptyList<Pair<Int, Boolean>>(), h.codes())
            assertEquals(1, h.leftTouch)
            h.scheduler.now = 20
            h.key(PadKey.BUTTON_A, false, downTime = 10)
            assertEquals(listOf(PadKey.DPAD_CENTER to true, PadKey.DPAD_CENTER to false), h.codes())
            h.sent.clear()
            h.key(PadKey.BUTTON_A, false, downTime = 99)
            assertEquals(emptyList<Pair<Int, Boolean>>(), h.codes())
        } finally { h.close() }
    }

    @Test fun bAndEscapeBecomeBackAndStartBecomesOptions() {
        val h = Harness()
        try {
            h.key(PadKey.BUTTON_B, true); h.key(PadKey.BUTTON_B, false)
            h.key(PadKey.ESCAPE, true); h.key(PadKey.ESCAPE, false)
            h.key(PadKey.BUTTON_START, true); h.key(PadKey.BUTTON_START, false)
            assertEquals(
                listOf(PadKey.BACK to true, PadKey.BACK to false, PadKey.BACK to true, PadKey.BACK to false),
                h.codes(),
            )
            assertEquals(listOf(Control.Options), h.controls)
        } finally { h.close() }
    }

    @Test fun onlyMostRecentHeldKeyRepeatsAtPinnedTiming() {
        val h = Harness()
        try {
            h.key(PadKey.DPAD_DOWN, true)
            h.scheduler.advance(399)
            assertEquals(1, h.sent.size)
            h.scheduler.advance(1)
            assertEquals(2, h.sent.size)
            assertEquals(1, h.sent.last().repeatCount)
            h.key(PadKey.DPAD_RIGHT, true)
            h.sent.clear()
            h.scheduler.advance(400)
            assertEquals(listOf(PadKey.DPAD_RIGHT), h.sent.map { it.code })
            h.key(PadKey.DPAD_RIGHT, false)
            h.sent.clear()
            h.scheduler.advance(1000)
            assertTrue(h.sent.isEmpty())
        } finally { h.close() }
    }

    @Test fun customRepeatTimingIsUsed() {
        val timing = object : RepeatTiming {
            override val firstMs = 600L
            override val everyMs = 25L
        }
        val h = Harness(timing)
        try {
            h.key(PadKey.DPAD_DOWN, true)
            h.scheduler.advance(599)
            assertEquals(1, h.sent.size)
            h.scheduler.advance(1)
            assertEquals(2, h.sent.size)
            h.scheduler.advance(25)
            assertEquals(3, h.sent.size)
        } finally { h.close() }
    }

    @Test fun stickAndHatBecomeDpad() {
        val h = Harness()
        try {
            h.ui.motion(PadMotionEvent(1, AxisValues.of(PadAxis.X to 0.75f), 0))
            h.ui.motion(PadMotionEvent(1, AxisValues.of(PadAxis.X to 0f, PadAxis.HAT_Y to -1f), 10))
            h.ui.motion(PadMotionEvent(1, AxisValues.EMPTY, 20))
            assertEquals(
                listOf(
                    PadKey.DPAD_RIGHT to true,
                    PadKey.DPAD_RIGHT to false,
                    PadKey.DPAD_UP to true,
                    PadKey.DPAD_UP to false,
                ),
                h.codes(),
            )
        } finally { h.close() }
    }

    @Test fun triggerAxisPagesOnceAndHoldRepeats() {
        val h = Harness()
        val repeats = ArrayList<Control>()
        try {
            ControlBus.setRepeat(h.handler) { repeats += it }
            h.ui.motion(PadMotionEvent(1, AxisValues.of(PadAxis.RTRIGGER to 1f), 0))
            h.ui.motion(PadMotionEvent(1, AxisValues.of(PadAxis.RTRIGGER to 1f), 10))
            assertEquals(listOf(Control.PageNext), h.controls)
            h.scheduler.advance(400)
            h.scheduler.advance(160)
            assertEquals(listOf(Control.PageNext, Control.PageNext), repeats)
            h.ui.motion(PadMotionEvent(1, AxisValues.EMPTY, 600))
            h.scheduler.advance(1000)
            assertEquals(2, repeats.size)
        } finally {
            ControlBus.clearRepeat(h.handler)
            h.close()
        }
    }

    @Test fun captureHookSeesEventsFirst() {
        val h = Harness()
        try {
            val seen = ArrayList<Int>()
            val handle = h.ui.hooks.register(key = { seen += it.code; true })
            h.key(PadKey.BUTTON_A, true)
            assertEquals(listOf(PadKey.BUTTON_A), seen)
            assertTrue(h.sent.isEmpty())
            handle.cancel()
            h.key(PadKey.BUTTON_B, true)
            assertEquals(listOf(PadKey.BACK to true), h.codes())
        } finally { h.close() }
    }

    @Test fun focusLossCancelsHeldKeysAndStopsRepeat() {
        val h = Harness()
        try {
            h.key(PadKey.DPAD_DOWN, true)
            h.sent.clear()
            h.ui.focusLost(100)
            assertEquals(1, h.sent.size)
            assertEquals(false, h.sent.single().down)
            assertTrue(h.sent.single().canceled)
            h.sent.clear()
            h.scheduler.advance(1000)
            assertTrue(h.sent.isEmpty())
        } finally { h.close() }
    }
}
