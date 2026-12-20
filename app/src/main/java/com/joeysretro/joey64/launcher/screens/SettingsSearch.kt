package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.theme.ConsoleColour
import com.joeysretro.joey64.audio.AudioChoices
import com.joeysretro.joey64.audio.AudioKey
import com.joeysretro.joey64.audio.AudioSettings
import com.joeysretro.joey64.emulation.EmuChoices
import com.joeysretro.joey64.emulation.EmuKey
import com.joeysretro.joey64.emulation.EmuSettings
import com.joeysretro.joey64.video.VideoChoices
import com.joeysretro.joey64.video.VideoKey
import com.joeysretro.joey64.video.VideoSettings
import androidx.annotation.StringRes
import com.joeysretro.joey64.R
import com.joeysretro.joey64.launcher.text.Words

/**
 * Settings search (approved setsearch mockup 2026-12-06, joey64-notes docs/img/setsearch.png, 
 * "Y is Search everywhere"): every row on the Settings tabs, found by its name or by one of its choices' names, with its
 * tab and section, and its value now where the row has one in a store.
 *
 * The list is kept by hand beside the tabs: rows and sections are the tabs' own string resources, and SettingsSearchTest
 * checks that each one is still used in its tab's source, so a renamed or moved row fails the build's tests instead of
 * going missing from search.
 */
class SearchRow(
    val tab: SettingsTab,
    /** The section's and the row's names as the tab writes them (0: above any section). */
    @StringRes val sectionRes: Int,
    @StringRes val labelRes: Int,
    /** [sectionRes] and [labelRes] read through the [Words] the list was made with. */
    val section: String,
    val label: String,
    val choices: List<String> = emptyList(),
    /** A game can have its own (Game settings lists only these). */
    val perGame: Boolean = false,
    val video: ((VideoSettings) -> String)? = null,
    val emu: ((EmuSettings) -> String)? = null,
    val audio: ((AudioSettings) -> String)? = null,
    /**
     * The row's other names on screen: a game's Video row is "Texture pack", a PAL game's "50 fps" (release audit 0.2.13,
     * S6). The jump lands on a row with any of them, and search finds them too.
     */
    val also: List<String> = emptyList(),
)

/** A result: the row, and where the words matched (in the label, or in [choice]). */
class SearchHit(val row: SearchRow, val labelMatch: IntRange?, val choice: String?, val choiceMatch: IntRange?, val rank: Int)

object SettingsSearch {
    private fun vk(words: Words, k: VideoKey) = VideoChoices.of(k).map { it.label(words) }
    private fun ek(words: Words, k: EmuKey) = EmuChoices.of(k).map { it.label(words) }
    private fun ak(words: Words, k: AudioKey) = AudioChoices.of(k).map { it.label(words) }

    /** Every row, in tab order, with its names read through [words] (the tabs' own string resources). */
    fun rows(words: Words): List<SearchRow> {
        fun t(@StringRes id: Int) = words.get(id)
        val onOff = listOf(t(Str.common_on), t(Str.common_off))
        fun row(tab: SettingsTab, section: Int, label: Int, choices: List<String> = emptyList(), perGame: Boolean = false,
                      video: ((VideoSettings) -> String)? = null, emu: ((EmuSettings) -> String)? = null, audio: ((AudioSettings) -> String)? = null,
                      also: List<String> = emptyList()) =
            SearchRow(tab, section, label, if (section == 0) "" else t(section), t(label), choices, perGame, video, emu, audio, also)
        fun v(section: Int, label: Int, k: VideoKey, choices: List<String> = vk(words, k)) =
            row(SettingsTab.Video, section, label, choices, perGame = true, video = { VideoChoices.label(words, k, it[k]) })
        fun e(section: Int, label: Int, k: EmuKey, perGame: Boolean = true) =
            row(SettingsTab.Emulation, section, label, ek(words, k), perGame = perGame, emu = { EmuChoices.label(words, k, it[k]) })
        fun a(section: Int, label: Int, k: AudioKey) =
            row(SettingsTab.Audio, section, label, ak(words, k), perGame = k in AudioKey.PER_GAME, audio = { AudioChoices.label(words, k, it[k]) })
        fun r(tab: SettingsTab, section: Int, label: Int, choices: List<String> = emptyList()) = row(tab, section, label, choices)

        return listOf(
            r(SettingsTab.Appearance, Str.appearance_section_language, Str.appearance_row_language,
                listOf(t(Str.appearance_choice_language_system)) +
                    com.joeysretro.joey64.launcher.text.AppLanguage.choices().drop(1).map { com.joeysretro.joey64.launcher.text.AppLanguage.name(it) }),
            r(SettingsTab.Appearance, Str.appearance_section_theme, Str.appearance_row_theme, com.joeysretro.joey64.launcher.theme.ThemeChoice.entries.map { t(it.label) }),
            r(SettingsTab.Appearance, Str.appearance_section_theme, Str.appearance_row_colours, ConsoleColour.entries.map { it.title }),
            r(SettingsTab.Appearance, Str.appearance_section_during_play, Str.appearance_row_popups),

            v(Str.video_section_picture, Str.video_row_resolution, VideoKey.Resolution),
            v(Str.video_section_picture, Str.video_row_aspect, VideoKey.Aspect),
            row(SettingsTab.Video, Str.video_section_picture, Str.video_row_crop, listOf(t(Str.common_off), t(Str.settings_search_choice_thin), t(Str.settings_search_choice_normal), t(Str.settings_search_choice_wide), t(Str.settings_search_choice_widest), t(Str.crop_exact), t(Str.crop_how_zoom)), perGame = true),
            row(SettingsTab.Video, Str.video_section_picture, Str.video_row_widescreen, perGame = true),
            row(SettingsTab.Video, Str.video_section_picture, Str.video_row_60fps, perGame = true, also = listOf(t(Str.video_row_50fps))),
            v(Str.video_section_picture, Str.video_row_integer, VideoKey.Integer),
            v(Str.video_section_picture, Str.video_row_orientation, VideoKey.Orientation),
            v(Str.video_section_picture, Str.video_row_cutout, VideoKey.Cutout),
            row(SettingsTab.Video, Str.video_section_look, Str.video_row_colour, listOf(t(Str.video_brightness), t(Str.video_contrast), t(Str.video_saturation), t(Str.video_gamma), t(Str.video_colour_blind)), perGame = true,
                video = { s -> t(if (COLOUR_ROW_KEYS.all { s[it] == it.default }) Str.video_colour_default else Str.video_colour_changed) }),
            row(SettingsTab.Video, Str.video_section_look, Str.video_row_sharpening, vk(words, VideoKey.Sharpen), perGame = true, video = { VideoChoices.label(words, VideoKey.Sharpen, it[VideoKey.Sharpen]) }),
            row(SettingsTab.Video, Str.video_section_look, Str.video_row_shader, listOf(t(Str.settings_search_choice_sharp_pixels), t(Str.settings_search_choice_smooth), t(Str.settings_search_choice_crt_light), t(Str.settings_search_choice_crt_heavy), t(Str.settings_search_choice_lcd_grid), t(Str.settings_search_choice_ntsc),
                t(Str.picture_your_presets), t(Str.picture_your_own_preset)), perGame = true, video = { com.joeysretro.joey64.video.Picture.rowLabel(words, it, emptySet()) }),
            row(SettingsTab.Video, Str.video_section_look, Str.video_row_texture_packs, perGame = true, also = listOf(t(Str.texpack_title_one))),
            row(SettingsTab.Video, Str.video_section_look, Str.video_row_sides, listOf(t(Str.picture_sides_blur), t(Str.picture_sides_frame), t(Str.picture_your_own_image), t(Str.picture_sides_retroarch)), perGame = true,
                video = { com.joeysretro.joey64.video.Picture.sidesLabel(words, it, false) }),
            row(SettingsTab.Video, Str.video_section_look, Str.video_row_overlay, perGame = true, video = { com.joeysretro.joey64.video.Picture.overlayLabel(words, it) }),
            v(Str.video_section_look, Str.video_row_bfi, VideoKey.Bfi),
            v(Str.video_section_advanced, Str.video_row_renderer, VideoKey.Renderer),
            v(Str.video_section_advanced, Str.video_row_driver, VideoKey.Driver),
            v(Str.video_section_advanced, Str.video_row_pacing, VideoKey.Pacing),
            row(SettingsTab.Video, Str.video_section_advanced, Str.video_row_filters, VideoChoices.look.map { it.label(words) } + listOf(t(Str.settings_search_choice_deinterlace), t(Str.video_filter_ss)),
                perGame = true, video = { it.lookLabel(words) }),

            e(Str.emulation_section_console, Str.emulation_row_expansion_pak, EmuKey.ExpansionPak),
            e(Str.emulation_section_console, Str.emulation_row_save_type, EmuKey.SaveType),
            r(SettingsTab.Emulation, Str.emulation_section_speed, Str.emulation_row_ff_speed),
            r(SettingsTab.Emulation, Str.emulation_section_speed, Str.emulation_row_ff_mode, com.joeysretro.joey64.controls.FastForwardMode.entries.map { t(it.label) }),
            r(SettingsTab.Emulation, Str.emulation_section_speed, Str.emulation_row_slow_speed),
            r(SettingsTab.Emulation, Str.emulation_section_speed, Str.emulation_row_slow_mode, com.joeysretro.joey64.controls.SlowMode.entries.map { t(it.label) }),
            r(SettingsTab.Emulation, Str.emulation_section_speed, Str.emulation_row_rewind, onOff),
            r(SettingsTab.Emulation, Str.emulation_section_speed, Str.emulation_row_rewind_back),
            e(Str.emulation_section_speed, Str.emulation_row_thermal, EmuKey.Thermal, perGame = false),
            e(Str.emulation_section_advanced, Str.emulation_row_run_ahead, EmuKey.RunAhead),
            e(Str.emulation_section_advanced, Str.emulation_row_frame_skip, EmuKey.FrameSkip),
            e(Str.emulation_section_advanced, Str.emulation_row_overclock, EmuKey.Overclock),
            e(Str.emulation_section_advanced, Str.emulation_row_cpu_core, EmuKey.CpuCore),
            e(Str.emulation_section_advanced, Str.emulation_row_vi_refresh, EmuKey.ViRefresh),

            row(SettingsTab.Audio, Str.audio_section_sound, Str.audio_row_volume, perGame = true, audio = { "${it.volume}%" }),
            a(Str.audio_section_sound, Str.audio_row_mute, AudioKey.Mute),
            a(Str.audio_section_sound, Str.audio_row_mono, AudioKey.Mono),
            a(Str.audio_section_sound, Str.audio_row_apps, AudioKey.Apps),
            a(Str.audio_section_fast_forward, Str.audio_row_ff_sound, AudioKey.FfSound),
            a(Str.audio_section_advanced, Str.audio_row_latency, AudioKey.Latency),

            r(SettingsTab.OnScreen, Str.onscreen_section_stats, Str.onscreen_row_stats, com.joeysretro.joey64.onscreen.StatsMode.entries.map { t(it.label) }),
            r(SettingsTab.OnScreen, Str.onscreen_section_stats, Str.onscreen_row_background, com.joeysretro.joey64.onscreen.StatsBackground.entries.map { t(it.label) }),
            r(SettingsTab.OnScreen, Str.onscreen_section_stats, Str.onscreen_row_graph, com.joeysretro.joey64.onscreen.StatsGraph.entries.map { t(it.label) }),
            r(SettingsTab.OnScreen, Str.onscreen_section_stats, Str.onscreen_row_position, com.joeysretro.joey64.onscreen.StatsCorner.entries.map { t(it.label) }),
            r(SettingsTab.OnScreen, Str.onscreen_section_stats, Str.onscreen_row_size, com.joeysretro.joey64.onscreen.StatsSize.entries.map { t(it.label) }),
            r(SettingsTab.OnScreen, Str.onscreen_section_stats, Str.onscreen_row_lines),
            r(SettingsTab.OnScreen, Str.onscreen_section_popups, Str.onscreen_row_save_states, onOff),
            r(SettingsTab.OnScreen, Str.onscreen_section_popups, Str.onscreen_row_screenshots, onOff),
            r(SettingsTab.OnScreen, Str.onscreen_section_popups, Str.onscreen_row_reset, onOff),
            r(SettingsTab.OnScreen, Str.onscreen_section_popups, Str.onscreen_row_hotkeys, onOff),
            r(SettingsTab.OnScreen, Str.onscreen_section_popups, Str.onscreen_row_speed, onOff),
            r(SettingsTab.OnScreen, Str.onscreen_section_popups, Str.onscreen_row_controller, onOff),
            r(SettingsTab.OnScreen, Str.onscreen_section_popups, Str.onscreen_row_startup, onOff),
            r(SettingsTab.OnScreen, Str.onscreen_section_popups, Str.onscreen_row_gpu_notes, onOff),
            r(SettingsTab.OnScreen, Str.onscreen_section_popups, Str.onscreen_row_ach_unlocks, onOff),
            r(SettingsTab.OnScreen, Str.onscreen_section_popups, Str.onscreen_row_ach_progress, onOff),
            r(SettingsTab.OnScreen, Str.onscreen_section_popups, Str.onscreen_row_start_banner, onOff),
            r(SettingsTab.OnScreen, Str.onscreen_section_popups, Str.onscreen_row_always),

            r(SettingsTab.Saves, Str.saves_section_quit, Str.saves_row_auto_state, onOff),
            r(SettingsTab.Saves, Str.saves_section_quit, Str.saves_row_continue, com.joeysretro.joey64.saves.ContinueOnPlay.entries.map { t(it.label) }),
            r(SettingsTab.Saves, Str.saves_section_quit, Str.saves_row_keep),
            r(SettingsTab.Saves, Str.saves_section_states, Str.saves_row_increment, onOff),
            r(SettingsTab.Saves, Str.saves_section_states, Str.saves_row_increment_keep),
            r(SettingsTab.Saves, Str.saves_section_backups, Str.saves_row_back_up_saves, com.joeysretro.joey64.saves.BackupWhen.entries.map { t(it.label) }),
            r(SettingsTab.Saves, Str.saves_section_data, Str.saves_row_back_up_joey64),
            r(SettingsTab.Saves, Str.saves_section_data, Str.saves_row_restore),
            r(SettingsTab.Saves, Str.saves_section_data, Str.saves_row_import_ra),
            r(SettingsTab.Saves, Str.saves_section_data, Str.saves_row_import_fz),
            r(SettingsTab.Saves, Str.saves_section_data, Str.saves_row_data_folder),
            r(SettingsTab.Saves, Str.saves_section_advanced, Str.saves_row_recovery),

            r(SettingsTab.Library, Str.library_tab_section_show, Str.library_tab_row_sort, listOf(t(Str.library_sort_name), t(Str.library_sort_recently_played), t(Str.library_sort_most_played), t(Str.library_sort_recently_added), t(Str.library_tab_favourites_first))),
            r(SettingsTab.Library, Str.library_tab_section_show, Str.library_tab_row_regions, listOf(t(Str.settings_search_choice_usa), t(Str.settings_search_choice_europe), t(Str.settings_search_choice_japan), t(Str.library_tab_one_version), t(Str.library_tab_betas))),
            r(SettingsTab.Library, Str.library_tab_section_show, Str.library_tab_row_hidden),
            r(SettingsTab.Library, Str.library_tab_section_covers, Str.library_tab_row_cover_size, listOf(t(Str.settings_search_choice_small), t(Str.settings_search_choice_medium), t(Str.settings_search_choice_large))),
            r(SettingsTab.Library, Str.library_tab_section_covers, Str.library_tab_row_names),
            r(SettingsTab.Library, Str.library_tab_section_covers, Str.library_tab_row_name_style, listOf(t(Str.settings_search_choice_short), t(Str.settings_search_choice_full))),
            r(SettingsTab.Library, Str.library_tab_section_covers, Str.library_tab_row_tidy, onOff),
            r(SettingsTab.Library, Str.library_tab_section_games, Str.library_tab_row_rom_folders),
            r(SettingsTab.Library, Str.library_tab_section_games, Str.library_tab_row_look_for),
            r(SettingsTab.Library, Str.library_tab_section_games, Str.library_tab_row_look_now),
            r(SettingsTab.Library, Str.library_tab_section_bios, Str.library_tab_row_bios_64dd),
            r(SettingsTab.Library, Str.library_tab_section_downloads, Str.library_tab_row_dl_box_art, onOff),
            r(SettingsTab.Library, Str.library_tab_section_downloads, Str.library_tab_row_box_art_quality, listOf(t(Str.library_tab_quality_high), t(Str.library_tab_quality_low))),
            r(SettingsTab.Library, Str.library_tab_section_downloads, Str.library_tab_row_dl_cheats, onOff),

            r(SettingsTab.RetroAchievements, Str.ra_section_account, Str.ra_row_achievements, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_account, Str.ra_row_offline, listOf("Joey64", "RAOfflineProxy")),
            r(SettingsTab.RetroAchievements, Str.ra_section_account, Str.ra_row_sign_out),
            r(SettingsTab.RetroAchievements, Str.ra_section_play, Str.ra_row_hardcore, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_play, Str.ra_row_encore, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_play, Str.ra_row_spectator, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_play, Str.ra_row_unofficial, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_more, Str.ra_row_screenshot, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_more, Str.ra_row_badges, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_more, Str.ra_row_rich_presence, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_popups, Str.ra_row_unlocks, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_popups, Str.ra_row_progress, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_popups, Str.ra_row_challenge, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_popups, Str.ra_row_leaderboards, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_popups, Str.ra_row_start_summary, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_popups, Str.ra_row_warning, onOff),
            r(SettingsTab.RetroAchievements, Str.ra_section_popups, Str.ra_row_popup_place),
            r(SettingsTab.RetroAchievements, Str.ra_section_popups, Str.ra_row_badge_place),
            r(SettingsTab.RetroAchievements, Str.ra_section_popups, Str.ra_row_stay),
            r(SettingsTab.RetroAchievements, Str.ra_section_sound, Str.ra_row_unlock_sound, listOf(t(Str.settings_search_choice_sound_none), t(Str.settings_search_choice_chime), t(Str.settings_search_choice_soft_ping), t(Str.settings_search_choice_coin), t(Str.settings_search_choice_own_sound))),
            r(SettingsTab.RetroAchievements, Str.ra_section_sound, Str.ra_row_volume),

            r(SettingsTab.About, 0, Str.about_row_check),
            r(SettingsTab.About, 0, Str.about_row_copy),
            r(SettingsTab.About, 0, Str.about_row_share_logs),
            r(SettingsTab.About, Str.about_section_reports, Str.about_row_send_reports, onOff),
            r(SettingsTab.About, Str.about_section_reports, Str.about_row_ask_states, onOff),
            r(SettingsTab.About, Str.about_section_licence, Str.about_row_source),
            r(SettingsTab.About, Str.about_section_credits, Str.about_row_oss),

        )
    }

    /** The tabs a game can have its own of (the chip's tabs). */
    val GAME_TABS = setOf(SettingsTab.Video, SettingsTab.Emulation, SettingsTab.Audio)

    /** "Video › Look", or the tab alone for rows above any section. */
    fun place(words: Words, row: SearchRow) = if (row.section.isEmpty()) words.get(row.tab.label)
        else words.get(Str.settings_search_place, words.get(row.tab.label), row.section)

    /**
     * The rows whose name, or one of whose choices, holds [query] (any case, spaces at the ends dropped), in tab order (as
     * the mockup lists them), and in each tab best first: a name starting with it, a word in the name starting with it,
     * the name holding it, then a choice starting with it (a word of it), then a choice holding it; row order after that. [gameOnly]: only rows a game can have its own of.
     * [otherTabs] with [gameOnly]: only the game tabs' (Video, Emulation, Audio) rows are held to that; the rest are all
     * listed (Settings with a game on its chip, release audit 0.2.13, M2).
     */
    fun search(query: String, rows: List<SearchRow>, gameOnly: Boolean = false, otherTabs: Boolean = false): List<SearchHit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val hits = ArrayList<SearchHit>()
        for ((i, row) in rows.withIndex()) {
            if (gameOnly && !row.perGame && (!otherTabs || row.tab in GAME_TABS)) continue
            val at = row.label.indexOf(q, ignoreCase = true)
            if (at >= 0) {
                val rank = when { at == 0 -> 0; row.label[at - 1] == ' ' -> 1; else -> 2 }
                hits.add(SearchHit(row, at until at + q.length, null, null, row.tab.ordinal * 100_000 + rank * 1000 + i))
                continue
            }
            var best: SearchHit? = null
            // Another name the row has on screen (a PAL game's "50 fps"): ranked as a name, shown as a choice line is.
            for (name in row.also) {
                val c = name.indexOf(q, ignoreCase = true)
                if (c < 0) continue
                val rank = if (c == 0 || name[c - 1] == ' ') 1 else 2
                val score = row.tab.ordinal * 100_000 + rank * 1000 + i
                if (best == null || score < best.rank) best = SearchHit(row, null, name, c until c + q.length, score)
            }
            if (best != null) { hits.add(best); continue }
            for (ch in row.choices) {
                val c = ch.indexOf(q, ignoreCase = true)
                if (c < 0) continue
                val rank = if (c == 0 || ch[c - 1] == ' ') 3 else 4
                val score = row.tab.ordinal * 100_000 + rank * 1000 + i
                if (best == null || score < best.rank) best = SearchHit(row, null, ch, c until c + q.length, score)
            }
            best?.let(hits::add)
        }
        return hits.sortedBy { it.rank }
    }

    /** The row's value now (null for rows with none kept in a store). */
    fun value(row: SearchRow, video: VideoSettings?, emu: EmuSettings?, audio: AudioSettings?): String? = when {
        row.video != null && video != null -> row.video.invoke(video)
        row.emu != null && emu != null -> row.emu.invoke(emu)
        row.audio != null && audio != null -> row.audio.invoke(audio)
        else -> null
    }
}
