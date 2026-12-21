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
    fun `dpad and face buttons map to PadKey and Compose Key`() {
        assertEquals(PadKey.DPAD_UP, KeyMapping.padKeyForButton(SdlButton.DPAD_UP))
        assertEquals(PadKey.DPAD_DOWN, KeyMapping.padKeyForButton(SdlButton.DPAD_DOWN))
        assertEquals(PadKey.DPAD_LEFT, KeyMapping.padKeyForButton(SdlButton.DPAD_LEFT))
        assertEquals(PadKey.DPAD_RIGHT, KeyMapping.padKeyForButton(SdlButton.DPAD_RIGHT))
        assertEquals(PadKey.BUTTON_A, KeyMapping.padKeyForButton(SdlButton.A))
        assertEquals(PadKey.BUTTON_B, KeyMapping.padKeyForButton(SdlButton.B))
        assertEquals(Key.DirectionUp, KeyMapping.composeKeyForButton(SdlButton.DPAD_UP))
        assertEquals(Key.DirectionDown, KeyMapping.composeKeyForButton(SdlButton.DPAD_DOWN))
        assertEquals(Key.DirectionLeft, KeyMapping.composeKeyForButton(SdlButton.DPAD_LEFT))
        assertEquals(Key.DirectionRight, KeyMapping.composeKeyForButton(SdlButton.DPAD_RIGHT))
        assertEquals(Key.Enter, KeyMapping.composeKeyForButton(SdlButton.A))
        assertEquals(Key.Back, KeyMapping.composeKeyForButton(SdlButton.B))
        assertNull(KeyMapping.padKeyForButton(2)) // X: not in the proof
    }

    @Test
    fun `stick past half travel is the dpad`() {
        assertEquals(PadKey.DPAD_LEFT, KeyMapping.stickDirection(SdlAxis.LEFT_X, -20000))
        assertEquals(PadKey.DPAD_RIGHT, KeyMapping.stickDirection(SdlAxis.LEFT_X, 20000))
        assertEquals(PadKey.DPAD_UP, KeyMapping.stickDirection(SdlAxis.LEFT_Y, -20000))
        assertEquals(PadKey.DPAD_DOWN, KeyMapping.stickDirection(SdlAxis.LEFT_Y, 20000))
        assertNull(KeyMapping.stickDirection(SdlAxis.LEFT_X, 1000))
        assertNull(KeyMapping.stickDirection(2, 30000)) // right stick: not in the proof
    }

    @Test
    fun `desktop keyboard fallback`() {
        assertEquals(PadKey.DPAD_UP, KeyMapping.padKeyForScancode(82))
        assertEquals(PadKey.BUTTON_A, KeyMapping.padKeyForScancode(40))
        assertEquals(PadKey.BUTTON_B, KeyMapping.padKeyForScancode(41))
        assertNull(KeyMapping.padKeyForScancode(4)) // A key
    }
}
