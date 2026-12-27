package com.joeysretro.joey64.linux.shell

import androidx.compose.ui.input.key.Key
import com.joeysretro.joey64.launcher.layout.ScreenLayout
import com.joeysretro.joey64.platform.PadKey
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShellMainDispatcherTest {
    @Test
    fun `tasks from other threads run on the shell thread in order, one wake per batch`() {
        var wakes = 0
        val dispatcher = ShellMainDispatcher(Thread.currentThread()) { wakes++ }
        val pool = Executors.newSingleThreadExecutor()
        val ranOn = mutableListOf<String>()
        val order = mutableListOf<Int>()
        val futures = (1..5).map { i ->
            pool.submit {
                dispatcher.dispatch(kotlin.coroutines.EmptyCoroutineContext) {
                    synchronized(order) {
                        order += i
                        ranOn += Thread.currentThread().name
                    }
                }
            }
        }
        futures.forEach { it.get(5, TimeUnit.SECONDS) }
        pool.shutdown()
        assertEquals(5, dispatcher.drain())
        assertEquals(listOf(1, 2, 3, 4, 5), order)
        assertTrue(ranOn.all { it == Thread.currentThread().name })
        assertEquals(1, wakes, "one wake per batch")
    }

    @Test
    fun `isDispatchNeeded is false on the shell thread`() {
        val dispatcher = ShellMainDispatcher(Thread.currentThread()) {}
        assertFalse(dispatcher.isDispatchNeeded(kotlin.coroutines.EmptyCoroutineContext))
        val pool = Executors.newSingleThreadExecutor()
        val needed = pool.submit<Boolean> {
            dispatcher.isDispatchNeeded(kotlin.coroutines.EmptyCoroutineContext)
        }.get(5, TimeUnit.SECONDS)
        pool.shutdown()
        assertTrue(needed)
    }
}

class FrameLoopTest {
    private class FakeEvents(vararg batches: List<ShellEvent>) : EventSource {
        private val queue = ArrayDeque(batches.toList())
        val timeouts = mutableListOf<Int>()
        override fun waitEvents(timeoutMs: Int): List<ShellEvent> {
            timeouts += timeoutMs
            return if (queue.isEmpty()) emptyList() else queue.removeFirst()
        }
    }

    private class FakeRenderer(var wanted: Boolean = false) : FrameRenderer {
        var frames = 0
        override fun frameWanted(): Boolean = wanted
        override fun renderFrame() {
            frames++
            wanted = false
        }
    }

    @Test
    fun `no invalidation gives no frame`() {
        val events = FakeEvents(listOf(ShellEvent(EventKind.QUIT, 0, 0, 0)))
        val renderer = FakeRenderer(wanted = false)
        var stopped = false
        ShellLoop(events, renderer, { 0 },
            onEvent = { stopped = true },
            shouldStop = { stopped }, refreshHz = 0).run()
        assertEquals(0, renderer.frames)
        assertEquals(listOf(-1), events.timeouts, "idle loop blocks forever")
    }

    @Test
    fun `one invalidation gives one frame`() {
        val renderer = FakeRenderer(wanted = true)
        var checks = 0
        ShellLoop(FakeEvents(), renderer, { 0 }, onEvent = {},
            shouldStop = { ++checks > 3 }, refreshHz = 0).run()
        assertEquals(1, renderer.frames)
    }

    @Test
    fun `animation gives frames until it ends`() {
        var animationFramesLeft = 5
        val renderer = object : FrameRenderer {
            var frames = 0
            override fun frameWanted(): Boolean = animationFramesLeft > 0
            override fun renderFrame() {
                frames++
                animationFramesLeft--
            }
        }
        var checks = 0
        ShellLoop(FakeEvents(), renderer, { 0 }, onEvent = {},
            shouldStop = { ++checks > 20 }, refreshHz = 0).run()
        assertEquals(5, renderer.frames)
    }

    @Test
    fun `a frame's own time counts against the refresh interval`() {
        for (frameMs in listOf(0L, 10L, 16L, 25L)) {
            var now = 1_000_000_000L
            val starts = mutableListOf<Long>()
            val events = object : EventSource {
                override fun waitEvents(timeoutMs: Int): List<ShellEvent> {
                    now += timeoutMs * 1_000_000L
                    return emptyList()
                }
            }
            val renderer = object : FrameRenderer {
                override fun frameWanted(): Boolean = true
                override fun renderFrame() {
                    starts += now
                    now += frameMs * 1_000_000L
                }
            }
            ShellLoop(events, renderer, { 0 }, onEvent = {},
                shouldStop = { starts.size > 5 }, refreshHz = 60,
                nanoTime = { now }).run()
            val want = maxOf(17L, frameMs)   // 1000 / 60 in whole milliseconds, or as long as a frame takes
            assertEquals(List(5) { want }, starts.zipWithNext { a, b -> (b - a) / 1_000_000L }, "a $frameMs ms frame")
        }
    }

    @Test
    fun `scripted action sets the wait timeout`() {
        val script = com.joeysretro.joey64.linux.proof.ProofScript.parse("wait 5000\npress down\nquit")
        val events = FakeEvents(listOf(ShellEvent(EventKind.QUIT, 0, 0, 0)))
        var stopped = false
        var now = 1_000_000_000L
        ShellLoop(events, FakeRenderer(), { 0 },
            onEvent = { stopped = true },
            script = script, onScript = {},
            shouldStop = { stopped }, refreshHz = 0,
            nanoTime = { now }).run()
        assertTrue(events.timeouts.first() in 4990..5000,
            "timeout should be the script's next due time, was ${events.timeouts}")
    }
}

class ShellDisplayTest {
    @Test
    fun `640x480 is 640x480dp with 4 columns`() {
        val d = ShellDisplay.of(640, 480, panelRotation = 0)
        assertEquals(1.0f, d.density)
        assertEquals(640f, d.widthDp)
        assertEquals(480f, d.heightDp)
        assertEquals(4, ScreenLayout.of(d.widthDp, d.heightDp).boxArtColumns)
    }

    @Test
    fun `portrait panel with rotation 90 is landscape logical`() {
        val d = ShellDisplay.of(480, 640, panelRotation = 90)
        assertEquals(640, d.logicalWidth)
        assertEquals(480, d.logicalHeight)
        assertEquals(1.0f, d.density)
    }

    @Test
    fun `square and 16-9 panels`() {
        val square = ShellDisplay.of(720, 720, panelRotation = 0)
        assertEquals(1.5f, square.density)
        assertEquals(480f, square.widthDp)
        val hd = ShellDisplay.of(1280, 720, panelRotation = 0)
        assertEquals(1.5f, hd.density)
        assertEquals(853, hd.widthDp.toInt())
        val fhd = ShellDisplay.of(1920, 1080, panelRotation = 0)
        assertEquals(2.25f, fhd.density)
        assertEquals(853, fhd.widthDp.toInt())
        assertEquals(480f, fhd.heightDp)
    }

    @Test
    fun `overrides win and unknown rotation is 0`() {
        val d = ShellDisplay.of(640, 480, panelRotation = -1,
            rotationOverride = 270, densityOverride = 2f)
        assertEquals(270, d.rotation)
        assertEquals(480, d.logicalWidth)
        assertEquals(2f, d.density)
        assertEquals(0, ShellDisplay.normalizeRotation(-1))
        assertEquals(90, ShellDisplay.normalizeRotation(450))
    }
}

class KeyMappingTest {
    @Test
    fun `normalised pad and keyboard codes map to Compose keys`() {
        assertEquals(Key.DirectionUp, KeyMapping.composeKeyForPadKey(PadKey.DPAD_UP))
        assertEquals(Key.DirectionDown, KeyMapping.composeKeyForPadKey(PadKey.DPAD_DOWN))
        assertEquals(Key.DirectionLeft, KeyMapping.composeKeyForPadKey(PadKey.DPAD_LEFT))
        assertEquals(Key.DirectionRight, KeyMapping.composeKeyForPadKey(PadKey.DPAD_RIGHT))
        assertEquals(Key.Enter, KeyMapping.composeKeyForPadKey(PadKey.DPAD_CENTER))
        assertEquals(Key.Back, KeyMapping.composeKeyForPadKey(PadKey.BACK))
        assertEquals(Key.Escape, KeyMapping.composeKeyForPadKey(PadKey.ESCAPE))
        assertEquals(Key.A, KeyMapping.composeKeyForPadKey(29)) // KEYCODE_A
        assertEquals(Key.Z, KeyMapping.composeKeyForPadKey(54)) // KEYCODE_Z
        assertEquals(Key.Zero, KeyMapping.composeKeyForPadKey(7)) // KEYCODE_0
        assertEquals(Key.F1, KeyMapping.composeKeyForPadKey(PadKey.F1))
        assertEquals(Key.F12, KeyMapping.composeKeyForPadKey(PadKey.F12))
        assertEquals(Key.Spacebar, KeyMapping.composeKeyForPadKey(62))
        // Raw pad buttons map as themselves for popup layers (item 6);
        // the normaliser still turns them into DPAD centre/Back on a page.
        assertEquals(Key.ButtonA, KeyMapping.composeKeyForPadKey(PadKey.BUTTON_A))
        assertEquals(Key.ButtonB, KeyMapping.composeKeyForPadKey(PadKey.BUTTON_B))
        assertEquals(Key.ButtonStart, KeyMapping.composeKeyForPadKey(PadKey.BUTTON_START))
    }
}
