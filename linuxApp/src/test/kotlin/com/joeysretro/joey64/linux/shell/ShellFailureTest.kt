package com.joeysretro.joey64.linux.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShellFailureTest {
    private val before = Thread.getDefaultUncaughtExceptionHandler()
    @AfterTest fun restore() = Thread.setDefaultUncaughtExceptionHandler(before)

    private val told = java.util.Collections.synchronizedList(mutableListOf<String?>())
    private fun failure(halt: (Int) -> Unit = {}) = ShellFailure({ _, e -> told += e.message }, halt)

    /** The library's loop as Main runs it, without a window: how many turns it took to end, at most [max]. */
    private fun turns(failure: ShellFailure, dispatcher: ShellMainDispatcher, renderer: FrameRenderer, max: Int, each: (Int) -> Unit): Int {
        var turns = 0
        ShellLoop(
            events = object : EventSource { override fun waitEvents(timeoutMs: Int) = emptyList<ShellEvent>() },
            renderer = renderer,
            drainMain = { each(++turns); dispatcher.drain() },
            onEvent = {},
            shouldStop = { failure.happened || turns >= max },
            refreshHz = 0,
        ).run()
        return turns
    }

    private val nothing = object : FrameRenderer {
        override fun frameWanted() = false
        override fun renderFrame() {}
    }

    @Test fun `a page that throws ends the loop`() {
        val failure = failure().also { it.install() }
        val dispatcher = ShellMainDispatcher(Thread.currentThread()) {}
        val host = SceneHost(ShellDisplay.of(640, 480, panelRotation = 0), dispatcher, onFailure = failure::failed) {}
        val surface = Surface.makeRaster(ImageInfo(640, 480, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
        val broken = mutableStateOf(false)
        try {
            host.setContent { if (broken.value) error("a broken page") else Box(Modifier.size(10.dp)) }
            val renderer = object : FrameRenderer {
                override fun frameWanted() = host.frameWanted()
                override fun renderFrame() = host.render(surface.canvas.asComposeCanvas(), System.nanoTime())
            }
            val turns = turns(failure, dispatcher, renderer, max = 200) { if (it == 5) broken.value = true }
            assertTrue(turns in 5..50, "ended after $turns turns")
            assertEquals(listOf<String?>("a broken page"), told)
        } finally {
            runCatching { host.close() }
            surface.close()
        }
    }

    @Test fun `a coroutine on the main dispatcher that throws ends the loop`() {
        val failure = failure().also { it.install() }
        val dispatcher = ShellMainDispatcher(Thread.currentThread()) {}
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val worker = thread(start = false) { scope.launch { error("a model's work") } }
        val turns = turns(failure, dispatcher, nothing, max = 200) { if (it == 3) { worker.start(); worker.join() } }
        assertEquals(3, turns)
        assertEquals("a model's work", failure.thrown?.message)
        assertEquals(listOf<String?>("a model's work"), told)
    }

    @Test fun `another thread is told and ends nothing`() {
        val failure = failure().also { it.install() }
        thread { error("a download") }.join()
        assertEquals(listOf<String?>("a download"), told)
        assertFalse(failure.happened)
    }

    @Test fun `the first failure counts and the loop is woken`() {
        val failure = failure()
        var woken = 0
        failure.wake = { woken++ }
        failure.failed(IllegalStateException("first"))
        failure.failed(IllegalStateException("second"))
        assertEquals("first", failure.thrown?.message)
        assertEquals(listOf<String?>("first"), told)
        assertEquals(1, woken)
    }

    @Test fun `a way out that hangs is ended with the crash code`() {
        val halted = CountDownLatch(1)
        var code = 0
        val failure = failure { code = it; halted.countDown() }
        failure.leaveMs = 20
        failure.failed(IllegalStateException("stuck"))
        assertTrue(halted.await(5, TimeUnit.SECONDS), "never stopped")
        assertEquals(70, code)
    }
}
