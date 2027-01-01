package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.Str
import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.TestWords
import com.joeysretro.joey64.launcher.components.Hint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SettingsSearchTest {
    // A phone (not TV, not Play): every gated row shows, as before item 8.
    private val phone = com.joeysretro.joey64.platform.androidCaps(tv = false, touch = true, motor = true, play = false)
    private val rows = SettingsSearch.rows(TestWords, phone)
    private fun w(id: StrId) = TestWords.get(id)
    private fun name(id: StrId) = Str::class.java.declaredFields.first {
        it.type == Int::class.javaPrimitiveType && it.apply { isAccessible = true }.getInt(Str) == id.value
    }.name
    private fun src(tab: SettingsTab): String {
        val name = when (tab) {
            SettingsTab.Appearance -> "AppearanceTab"
            SettingsTab.Video -> "VideoTab"
            SettingsTab.Emulation -> "EmulationTab"
            SettingsTab.Audio -> "AudioTab"
            SettingsTab.OnScreen -> "OnScreenTab"
            SettingsTab.Saves -> "SavesTab"
            SettingsTab.Library -> "LibraryTab"
            SettingsTab.RetroAchievements -> "RaTab"
            SettingsTab.About -> "SettingsScreen"
        }
        // Gradle runs unit tests in the module folder (shared/); the tabs are shared since item 8.
        val f = listOf(File("src/jvmCommonMain/kotlin/com/joeysretro/joey64/launcher/screens/$name.kt"),
            File("shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/launcher/screens/$name.kt")).first { it.isFile }
        return f.readText()
    }

    @Test fun everyRowIsStillOnItsTab() {
        // A renamed or moved row fails here instead of going missing from search.
        // Each row's and section's name is the same string resource the tab writes it with.
        val missing = rows.filter { r ->
            val s = src(r.tab)
            "Str.${name(r.labelRes)}" !in s || (r.sectionRes != null && "SectionLabel(resString(Str.${name(r.sectionRes)}))" !in s)
        }.map { "${it.tab} › ${it.section} › ${it.label}" }
        assertEquals(emptyList<String>(), missing)
    }

    /**
     * The reverse check (options gap audit 2026-12-11, settings audit 2026-12-10): every row a Settings tab draws
     * (its Str.<tab>_row_ names) is in the search list, so a new row without its line fails here. Left out on
     * purpose: rows drawn only under another row's choice, where a jump would land nowhere.
     */
    @Test fun everyTabRowIsSearchable() {
        val notListed = setOf(
            "saves_row_continue_from", // only with Continue on Play = Always
            "video_row_50fps", // the 60 fps row's name on a PAL game, found as its SearchRow.also
        )
        // And the rows only the Linux fork's core has, which no phone shows.
        val fork = phone.copy(video = phone.video.copy(glide64 = true))
        val listed = (rows + SettingsSearch.rows(TestWords, fork)).map { name(it.labelRes) }.toSet()
        val missing = SettingsTab.entries.flatMap { tab ->
            Regex("""Str\.([a-z0-9]+_row_[a-z0-9_]+)""").findAll(src(tab)).map { it.groupValues[1] }
                .filter { it !in listed && it !in notListed }.distinct().map { "$tab › $it" }.toList()
        }
        assertEquals(emptyList<String>(), missing)
    }

    /**
     * Release audit 0.2.13, S6: a game's Video tab names two rows differently ("Texture pack"; "50 fps" on a PAL game), and
     * the jump only found a row named exactly as the result, so it landed nowhere.
     */
    @Test fun jumpFindsAGamesOwnRowNames() {
        val tex = rows.first { it.label == "Texture packs" }
        val fps = rows.first { it.label == "60 fps" }
        val seek = com.joeysretro.joey64.launcher.components.RowSeek()
        seek.seek(tex.label, tex.also)
        assertTrue(seek.wants("Texture pack"))
        assertTrue(seek.wants("Texture packs"))
        assertTrue(!seek.wants("Shader"))
        seek.seek(fps.label, fps.also)
        assertTrue(seek.wants("50 fps"))
        assertTrue(!seek.wants("Texture pack"))
        // A PAL game's own name is found too, shown as the matched name.
        val pal = SettingsSearch.search("50 fps", rows, gameOnly = true)
        assertEquals(listOf("60 fps"), pal.map { it.row.label })
        assertEquals("50 fps", pal.first().choice)
        assertTrue(!com.joeysretro.joey64.launcher.components.RowSeek().wants("60 fps"))
    }

    /** The rows' other names ([SearchRow.also]) are the ones the game's Video tab writes (lost in the main merge, review 2026-12-06). */
    @Test fun otherNamesAreOnTheVideoTab() {
        val video = src(SettingsTab.Video)
        assertTrue("Str.video_row_50fps" in video)
        assertTrue("Str.texpack_title_one" in video)
        assertEquals(listOf(w(Str.video_row_50fps)), rows.first { it.labelRes == Str.video_row_60fps }.also)
        assertEquals(listOf(w(Str.texpack_title_one)), rows.first { it.labelRes == Str.video_row_texture_packs }.also)
    }

    @Test fun findsByNameAndChoice() {
        val hits = SettingsSearch.search("sha", rows)
        val names = hits.map { it.row.label }
        assertEquals(listOf(w(Str.video_row_sharpening), w(Str.video_row_shader)), names.take(2))
        assertTrue(w(Str.video_row_filters) in names)
        assertTrue(w(Str.about_row_share_logs) in names)
        val filters = hits.first { it.row.labelRes == Str.video_row_filters }
        assertEquals("Sharp", filters.choice)
        assertEquals(0..2, filters.choiceMatch)
        assertEquals(0..2, hits.first().labelMatch)
        assertTrue(names.indexOf(w(Str.video_row_filters)) < names.indexOf(w(Str.about_row_share_logs))) // tab order, as drawn
    }

    @Test fun emptyAndGameOnly() {
        assertTrue(SettingsSearch.search("   ", rows).isEmpty())
        val game = SettingsSearch.search("e", rows, gameOnly = true)
        assertTrue(game.isNotEmpty())
        assertTrue(game.all { it.row.perGame })
        assertTrue(SettingsSearch.search("thermal", rows, gameOnly = true).isEmpty())
        assertTrue(SettingsSearch.search("latency", rows, gameOnly = true).isNotEmpty())
    }

    /** Release audit 0.2.13, M2: a game on Settings' chip leaves out the game tabs' rows it can't have; other tabs stay. */
    @Test fun chipGameKeepsOtherTabs() {
        val chip = SettingsSearch.search("e", rows, gameOnly = true, otherTabs = true)
        assertTrue(chip.none { it.row.tab in SettingsSearch.GAME_TABS && !it.row.perGame })
        assertTrue(SettingsSearch.search("thermal", rows, gameOnly = true, otherTabs = true).isEmpty())
        assertTrue(SettingsSearch.search("mute", rows, gameOnly = true, otherTabs = true).isEmpty())
        assertEquals(listOf("Theme"), SettingsSearch.search("theme", rows, gameOnly = true, otherTabs = true).map { it.row.label })
        assertTrue(SettingsSearch.search("theme", rows, gameOnly = true).isEmpty())
        assertTrue(SettingsSearch.search("latency", rows, gameOnly = true, otherTabs = true).isNotEmpty())
    }

    /** Release audit 0.2.13, M4: inside a row's choices Y is neither shown nor taken. */
    @Test fun noSearchInsideChoices() {
        assertTrue(insideChoices(TestWords, listOf(Hint("A", w(Str.hint_pick)), Hint("◀", w(Str.hint_back_to_the_list)), Hint("B", w(Str.hint_back)))))
        assertTrue(!insideChoices(TestWords, listOf(Hint("A", w(Str.hint_change)), Hint("B", w(Str.hint_back)))))
    }

    @Test fun placeNamesTabAndSection() {
        val shader = rows.first { it.labelRes == Str.video_row_shader }
        assertEquals("Video › Look", SettingsSearch.place(TestWords, shader))
        assertEquals("About", SettingsSearch.place(TestWords, rows.first { it.labelRes == Str.about_row_share_logs }))
    }

    /** Item 8 section 3: search is gated by the same caps as the tabs, on Android too (decided 2026-12-21). */
    @Test fun searchGatedByCaps() {
        val tv = SettingsSearch.rows(TestWords, com.joeysretro.joey64.platform.androidCaps(tv = true, touch = false, motor = false, play = false))
        assertTrue(tv.none { it.labelRes == Str.video_row_orientation })
        assertTrue(tv.none { it.labelRes == Str.video_row_cutout })
        assertTrue(tv.any { it.labelRes == Str.video_row_driver })
        val play = SettingsSearch.rows(TestWords, com.joeysretro.joey64.platform.androidCaps(tv = false, touch = true, motor = true, play = true))
        assertTrue(play.none { it.labelRes == Str.video_row_driver })
        assertTrue(play.none { it.labelRes == Str.onscreen_row_gpu_notes })
        assertTrue(play.none { it.labelRes == Str.about_row_check })
        val linux = SettingsSearch.rows(TestWords, com.joeysretro.joey64.platform.linuxCaps(touchscreen = true, deviceMotor = true))
        for (hidden in listOf(Str.video_row_orientation, Str.video_row_cutout, Str.video_row_driver,
                Str.onscreen_row_gpu_notes, Str.emulation_row_thermal, Str.audio_row_apps))
            assertTrue("$hidden hidden on Linux", linux.none { it.labelRes == hidden })
        assertTrue(linux.any { it.labelRes == Str.about_row_check })
        // Every gated row's gate is named beside the row in its tab, so tab and search cannot drift.
        val ungated = rows.filter { it.gate != RowGate.Always && "RowGate.${it.gate.name}" !in src(it.tab) }
            .map { "${it.tab} › ${it.label} (${it.gate})" }
        assertEquals(emptyList<String>(), ungated)
    }

    @Test fun hintsMoveResetToX() {
        val change = Hint("A", w(Str.hint_change))
        val back = Hint("B", w(Str.hint_back))
        val search = Hint("Y", w(Str.hint_search_settings))
        assertEquals(listOf(change, search, Hint("X", w(Str.hint_reset_to_default)), back),
            withSearchHint(TestWords, listOf(change, Hint("Y", w(Str.hint_reset_to_default)), back)))
        assertEquals(listOf(search, back), withSearchHint(TestWords, listOf(back)))
        val inside = listOf(Hint("A", w(Str.hint_pick)), Hint("◀", w(Str.hint_back_to_the_list)), back)
        assertEquals(inside, withSearchHint(TestWords, inside))
    }
}
