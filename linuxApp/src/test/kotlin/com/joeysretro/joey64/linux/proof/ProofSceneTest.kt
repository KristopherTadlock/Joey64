package com.joeysretro.joey64.linux.proof

import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.text.font.FontFamily
import com.joeysretro.joey64.launcher.layout.ScreenLayout
import com.joeysretro.joey64.linux.shell.SceneHost
import com.joeysretro.joey64.linux.shell.ShellDisplay
import com.joeysretro.joey64.linux.shell.ShellMainDispatcher
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The proof screen composes in a real scene at panel sizes, the column
 * count matches ScreenLayout's rule, and scripted Down moves focus to
 * the next row (design Testing/Host).
 */
class ProofSceneTest {
    private class Harness(width: Int, height: Int) {
        val display = ShellDisplay.of(width, height, panelRotation = 0)
        val dispatcher = ShellMainDispatcher(Thread.currentThread()) {}
        val host = SceneHost(display, dispatcher) {}
        val state = ProofState()
        private val surface = Surface.makeRaster(
            ImageInfo(display.logicalWidth, display.logicalHeight,
                ColorType.RGBA_8888, ColorAlphaType.PREMUL))

        init {
            val games = (0 until 500).map { ProofGame("Proof Game %03d".format(it + 1), null) }
            host.setContent {
                ProofApp(games, ProofFonts(FontFamily.Default, FontFamily.Default), state,
                    onPlay = {}, onBack = {})
            }
        }

        fun frames(count: Int = 12) {
            repeat(count) {
                dispatcher.drain()
                host.render(surface.canvas.asComposeCanvas(), System.nanoTime())
                Thread.sleep(16)
            }
            dispatcher.drain()
        }

        fun key(key: Key) {
            host.sendKey(key, down = true)
            host.sendKey(key, down = false)
            frames()
        }

        fun close() = host.close()
    }

    /** Every start of the shipped program once made the 500 games and loaded their fonts, for nobody to see. */
    @Test
    fun `the program has no proof library`() {
        val main = java.io.File("src/main/kotlin")
        assertTrue(java.io.File(main, "com/joeysretro/joey64/linux/Main.kt").isFile)
        val found = main.walkTopDown().filter { it.extension == "kt" }
            .filter { Regex("ProofLibrary|ProofApp|ProofFonts|ProofState|ProofGame|PROOF_LIBRARY").containsMatchIn(it.readText()) }
        assertEquals(emptyList<String>(), found.map { it.name }.toList())
    }

    @Test
    fun `640x480 composes with 4 columns and Down moves a row`() {
        val h = Harness(640, 480)
        try {
            h.frames(20)
            assertEquals(ScreenLayout.of(640f, 480f).boxArtColumns, h.state.columns)
            assertEquals(4, h.state.columns)
            assertTrue(h.state.gridFocused, "grid should hold focus")
            assertEquals(0, h.state.focusedIndex)
            h.key(Key.DirectionDown)
            assertEquals(4, h.state.focusedIndex, "Down moves focus to the next row")
            h.key(Key.DirectionRight)
            assertEquals(5, h.state.focusedIndex)
            h.key(Key.DirectionUp)
            assertEquals(1, h.state.focusedIndex)
        } finally {
            h.close()
        }
    }

    @Test
    fun `1920x1080 composes with ScreenLayout columns`() {
        val h = Harness(1920, 1080)
        try {
            h.frames(20)
            val expected = ScreenLayout.of(h.display.widthDp, h.display.heightDp).boxArtColumns
            assertEquals(expected, h.state.columns)
            assertEquals(5, h.state.columns)
        } finally {
            h.close()
        }
    }
}
