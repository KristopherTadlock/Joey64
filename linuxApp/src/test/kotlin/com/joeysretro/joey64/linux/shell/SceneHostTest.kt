package com.joeysretro.joey64.linux.shell

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SceneHostTest {
    @Test fun `a write on the shell thread wants a frame at once, every time`() {
        val display = ShellDisplay.of(640, 480, panelRotation = 0)
        val dispatcher = ShellMainDispatcher(Thread.currentThread()) {}
        val host = SceneHost(display, dispatcher) {}
        val surface = Surface.makeRaster(ImageInfo(640, 480, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
        var width by mutableStateOf(1)
        host.setContent { Box(Modifier.size(width.dp, 10.dp).background(Color.Red)) }
        fun settle() {
            var frames = 0
            while (host.frameWanted()) {
                assertTrue(++frames < 20, "the scene never settles")
                dispatcher.drain()
                host.render(surface.canvas.asComposeCanvas(), System.nanoTime())
            }
        }
        try {
            settle()
            repeat(50) { i ->
                assertFalse(host.frameWanted(), "nothing changed")
                width = i + 2
                assertTrue(host.frameWanted(), "write $i not seen on this turn")
                settle()
            }
        } finally {
            host.close()
            surface.close()
        }
    }
}
