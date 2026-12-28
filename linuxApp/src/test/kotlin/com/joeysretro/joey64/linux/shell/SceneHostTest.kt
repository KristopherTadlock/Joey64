package com.joeysretro.joey64.linux.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.awt.EventQueue
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SceneHostTest {
    private class Harness {
        val dispatcher = ShellMainDispatcher(Thread.currentThread()) {}
        val host = SceneHost(ShellDisplay.of(640, 480, panelRotation = 0), dispatcher) {}
        private val surface = Surface.makeRaster(
            ImageInfo(640, 480, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
        var width by mutableStateOf(1)

        init { host.setContent { Box(Modifier.size(width.dp, 10.dp).background(Color.Red)) } }

        fun settle() {
            var frames = 0
            while (host.frameWanted()) {
                assertTrue(++frames < 20, "the scene never settles")
                dispatcher.drain()
                host.render(surface.canvas.asComposeCanvas(), System.nanoTime())
            }
        }

        fun close() { host.close(); surface.close() }
    }

    @Test fun `a write on the shell thread wants a frame without AWT's event thread`() {
        val h = Harness()
        EventQueue.invokeAndWait {}
        h.settle()
        val parked = CountDownLatch(1)
        val release = CountDownLatch(1)
        EventQueue.invokeLater { parked.countDown(); release.await() }
        assertTrue(parked.await(5, TimeUnit.SECONDS))
        try {
            repeat(10) { i ->
                assertFalse(h.host.frameWanted(), "nothing changed")
                h.width = i + 2
                assertTrue(h.host.frameWanted(), "write $i not seen on this turn")
                h.settle()
            }
        } finally {
            release.countDown()
            h.close()
        }
    }

    @Test fun `a page that throws is told, not left as a picture`() {
        val dispatcher = ShellMainDispatcher(Thread.currentThread()) {}
        val failures = mutableListOf<Throwable>()
        val host = SceneHost(ShellDisplay.of(640, 480, panelRotation = 0), dispatcher, onFailure = { failures += it }) {}
        val surface = Surface.makeRaster(ImageInfo(640, 480, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
        val broken = mutableStateOf(false)
        fun turns(n: Int) = repeat(n) {
            dispatcher.drain()
            host.frameWanted()
            host.render(surface.canvas.asComposeCanvas(), System.nanoTime())
        }
        try {
            host.setContent { if (broken.value) error("a broken page") else Box(Modifier.size(10.dp)) }
            turns(3)
            assertEquals(emptyList<Throwable>(), failures)
            broken.value = true
            turns(3)
            assertEquals(listOf<String?>("a broken page"), failures.map { it.message })
        } finally {
            runCatching { host.close() }
            surface.close()
        }
    }

    /** What InGameSceneUpdateTest's harness and frameWanted's comment rely on. */
    @Test fun `Compose delivers state writes from AWT's event thread`() {
        val h = Harness()
        EventQueue.invokeAndWait {}
        h.settle()
        val onEventThread = ArrayBlockingQueue<Boolean>(100)
        val observer = Snapshot.registerApplyObserver { _, _ ->
            onEventThread.offer(EventQueue.isDispatchThread())
        }
        try {
            h.width = 99
            assertEquals(true, onEventThread.poll(5, TimeUnit.SECONDS))
        } finally {
            observer.dispose()
            h.close()
        }
    }
}
