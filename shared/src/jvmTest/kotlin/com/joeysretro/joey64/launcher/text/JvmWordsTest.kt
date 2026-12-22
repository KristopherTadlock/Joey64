package com.joeysretro.joey64.launcher.text

import com.joeysretro.joey64.Plurals
import com.joeysretro.joey64.Str
import java.awt.GraphicsEnvironment
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Strings outside composition on the JVM target, headless as on the handheld. */
class JvmWordsTest {
    private val locale = Locale.getDefault()

    @AfterTest fun restoreLocale() = Locale.setDefault(locale)

    @Test fun `strings plurals and floats without a screen`() {
        assertTrue(GraphicsEnvironment.isHeadless(), "the shipped setting")
        Locale.setDefault(Locale.US)
        assertEquals("Quit to library", JvmWords.get(Str.hotkeys_quit_to_library_row))
        assertEquals("1.5 MB", JvmWords.get(Str.saves_page_size_mb, 1.46))
        assertEquals("1 frame", JvmWords.plural(Plurals.macro_frames, 1, 1))
        assertEquals("3 frames", JvmWords.plural(Plurals.macro_frames, 3, 3))
    }

    @Test fun `follows the language in use`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        assertEquals("退出到游戏库", JvmWords.get(Str.hotkeys_quit_to_library_row))
        Locale.setDefault(Locale.US)
        assertEquals("Quit to library", JvmWords.get(Str.hotkeys_quit_to_library_row))
    }
}
