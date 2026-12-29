package com.joeysretro.joey64.linux.menus

import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.ingame.PauseScreen
import com.joeysretro.joey64.launcher.screens.SettingsTab
import com.joeysretro.joey64.platform.PadKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Settings, opened and walked on Linux's own parts with a pad and by touch: every page, every row and what it opens.
 *
 * 0.2.18-linux2 stood still when Emulation was opened (RG ARC-D): the page fills "%1$s ›" in itself, and Compose's
 * lookup threw for it, which ended the recomposer.
 */
class SettingsMenusTest {
    private val emulation = word(Str.settings_tab_emulation)
    /** The rows Emulation has here, top to bottom (Thermal fallback is Android's). */
    private val emulationRows = listOf(Str.emulation_row_expansion_pak, Str.emulation_row_save_type,
        Str.emulation_row_ff_speed, Str.emulation_row_ff_mode, Str.emulation_row_slow_speed, Str.emulation_row_slow_mode,
        Str.emulation_row_rewind, Str.emulation_row_rewind_back,
        Str.emulation_row_run_ahead, Str.emulation_row_frame_skip, Str.emulation_row_overclock, Str.emulation_row_cpu_core,
        Str.emulation_row_vi_refresh).map(::word)

    /** The page is up and the library still answers: Down moves, the picture changes with it, and R2 opens the next page. */
    private fun LibraryMenus.emulationAnswers() {
        until("the page") { reader.openTab == emulation && word(Str.emulation_row_ff_mode) in reader.texts }
        go(PadKey.DPAD_DOWN, emulationRows.first())
        val before = picture()
        press(PadKey.DPAD_DOWN)
        assertEquals(emulationRows[1], reader.focused?.name())
        assertNotEquals(before, picture(), "the picture stands still")
        press(PadKey.BUTTON_R2)
        until("the next page") { reader.openTab == word(Str.settings_tab_audio) }
    }

    @Test fun `A on the Emulation tab opens it, and the library goes on`() = LibraryMenus(640, 480).use { m ->
        m.openSettings()
        m.press(PadKey.DPAD_UP)
        repeat(2) { m.press(PadKey.DPAD_RIGHT) }
        assertEquals(emulation, m.reader.focused?.name())
        m.at = "A on Emulation"
        m.press(PadKey.BUTTON_A)
        m.emulationAnswers()
    }

    @Test fun `a tap on the Emulation tab opens it, and the library goes on`() = LibraryMenus(640, 480).use { m ->
        m.openSettings()
        val tab = m.reader.middleOfTab(emulation)!!
        m.at = "a tap on Emulation"
        m.tap(tab.x, tab.y)
        m.emulationAnswers()
    }

    @Test fun `every row of Emulation takes every choice, for all games and for one`() {
        for ((w, h) in listOf(640 to 480, 1280 to 720)) LibraryMenus(w, h).use { m ->
            m.openSettings()
            m.toTab(emulation)
            assertEquals(emulationRows, m.walkRows("$w x $h, Emulation", pickAll = true))
            // Up past the tabs to the game chip, and the game picked in it: its rows have choices the global ones don't.
            m.at = "Emulation for one game"
            m.go(PadKey.DPAD_UP, word(Str.settings_global))
            m.press(PadKey.BUTTON_A)
            m.go(PadKey.DPAD_DOWN, word(Str.games_for_pick_game))
            m.press(PadKey.BUTTON_A)
            m.go(PadKey.DPAD_DOWN, "Walk")
            m.press(PadKey.BUTTON_A)
            m.until("the game's page") { m.reader.popups == 0 && m.reader.texts.any { it.startsWith("Walk") } && emulation == m.reader.openTab }
            m.go(PadKey.DPAD_DOWN, emulationRows.first())
            assertEquals(emulationRows, m.walkRows("$w x $h, Emulation for a game", pickAll = true))
        }
    }

    @Test fun `every page of Settings, and what each row opens`() {
        for ((w, h) in listOf(640 to 480, 1280 to 720)) LibraryMenus(w, h).use { m ->
            m.openSettings()
            assertEquals(SettingsTab.entries.map { word(it.label) }, m.reader.tabNames)
            for (tab in SettingsTab.entries) {
                m.toTab(word(tab.label))
                val rows = m.walkRows("$w x $h, ${word(tab.label)}")
                println("${m.at}: $rows")
                assertTrue(rows.isNotEmpty(), "${m.at}: no rows")
                assertEquals(word(tab.label), m.reader.openTab)
            }
        }
    }

    @Test fun `every page of the in-game Game settings, and what each row opens`() {
        for ((w, h) in listOf(640 to 480, 1280 to 720)) GameMenus(w, h).use { m ->
            m.openGameSettings()
            for (part in listOf(Str.settings_tab_video, Str.settings_tab_emulation, Str.settings_tab_audio, Str.rail_controls)) {
                val name = word(part)
                m.at = "Game settings › $name"
                repeat(8) { if (m.page.focused?.name() != name) m.press(PadKey.DPAD_UP) }
                repeat(8) { if (m.page.focused?.name() != name) m.press(PadKey.DPAD_DOWN) }
                assertEquals(name, m.page.focused?.name())
                m.press(PadKey.BUTTON_A)
                m.until("the page") { m.page.focused != null && m.page.focused?.name() != name }
                val rows = m.walkRows("$w x $h, Game settings › $name", pickAll = part == Str.settings_tab_emulation,
                    press = { part != Str.rail_controls }) // A there waits for a button to give it
                println("${m.at}: $rows")
                if (part == Str.settings_tab_emulation) assertEquals(emulationRows, rows) else assertTrue(rows.size > 1, "$rows")
                m.press(PadKey.BUTTON_B)
                m.until("the page of parts") { m.model.screen is PauseScreen.GameSettings && word(Str.game_settings_copy_row) in m.page.texts }
            }
        }
    }
}
