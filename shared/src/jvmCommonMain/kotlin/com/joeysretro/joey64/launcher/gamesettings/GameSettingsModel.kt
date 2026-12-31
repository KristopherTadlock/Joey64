package com.joeysretro.joey64.launcher.gamesettings

import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.Plurals
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.audio.AudioChoices
import com.joeysretro.joey64.audio.AudioKey
import com.joeysretro.joey64.audio.AudioSettings
import com.joeysretro.joey64.audio.AudioStore
import com.joeysretro.joey64.controls.ControlsStore
import com.joeysretro.joey64.controls.InputNames
import com.joeysretro.joey64.controls.N64Button
import com.joeysretro.joey64.controls.PlayerSetup
import com.joeysretro.joey64.controls.StickFeel
import com.joeysretro.joey64.emulation.EmuChoices
import com.joeysretro.joey64.emulation.EmuKey
import com.joeysretro.joey64.emulation.EmuSettings
import com.joeysretro.joey64.emulation.EmuStore
import com.joeysretro.joey64.launcher.text.Words
import com.joeysretro.joey64.launcher.screens.feelLabel
import com.joeysretro.joey64.launcher.screens.feelValue
import com.joeysretro.joey64.launcher.screens.sharpenValue
import com.joeysretro.joey64.video.VideoChoices
import com.joeysretro.joey64.video.VideoKey
import com.joeysretro.joey64.video.VideoSettings
import com.joeysretro.joey64.video.VideoStore
import java.io.File

/** The parts a game can have its own settings in. */
enum class GamePart(val label: StrId) { Video(Str.settings_tab_video), Emulation(Str.settings_tab_emulation), Audio(Str.settings_tab_audio), Controls(Str.rail_controls) }

/**
 * One row a game changed (Game settings' right column, approved mockup 2026-11-07): [row] is where
 * A takes you: a Video tab row id ("res", "col", "adv:renderer", "filters:look"), an [EmuKey]'s or
 * [AudioKey]'s name, or "p<player>" for Controls.
 */
data class GameChange(val part: GamePart, val name: String, val value: String, val allGames: String, val row: String)

data class GameSummary(val changes: List<GameChange>, private val words: Words) {
    fun count(p: GamePart) = changes.count { it.part == p }
    val total get() = changes.size
    /** The library's and pause menu's value: "3 changed", or "Global" (2026-11-13: was "Same as All games"). */
    val label get() = changed(total)
    fun partLabel(p: GamePart) = changed(count(p))
    private fun changed(n: Int) = if (n == 0) words.get(Str.settings_global) else words.plural(Plurals.game_settings_changed, n, n)
}

/**
 * Game settings (approved mockup 2026-11-07: scratchpad build_gameset.py): what a game has of its own
 * in Video, Audio and Controls, Reset to All games, Copy to another game. Pure over the three
 * stores, so it's tested on the JVM. Cheats, saves and states are never touched.
 */
class GameSettingsModel(private val video: VideoStore, private val emu: EmuStore, private val audio: AudioStore, private val controls: ControlsStore,
                        /** Touch controls are part of Controls (approved touch controls mockup 2026-11-09). */
                        private val touch: com.joeysretro.joey64.touch.TouchStore,
                        /** The words the change list is written in. */
                        private val words: Words) {
    constructor(platform: com.joeysretro.joey64.launcher.host.JoeyPlatform) : this(
        com.joeysretro.joey64.video.VideoStore(platform),
        EmuStore(java.io.File(platform.dirs.files, "emulation"), java.io.File(platform.dirs.files, "video")),
        AudioStore(java.io.File(platform.dirs.files, "audio")),
        ControlsStore(java.io.File(platform.dirs.files, "controls")),
        com.joeysretro.joey64.touch.TouchStore(java.io.File(java.io.File(platform.dirs.files, "controls"), "touch")),
        platform.words)
    constructor(dir: File, words: Words) : this(VideoStore(File(dir, "video")), EmuStore(File(dir, "emulation"), File(dir, "video")), AudioStore(File(dir, "audio")),
        ControlsStore(File(dir, "controls")), com.joeysretro.joey64.touch.TouchStore(File(File(dir, "controls"), "touch")), words)

    fun summary(saveName: String): GameSummary =
        GameSummary(videoChanges(saveName) + emuChanges(saveName) + audioChanges(saveName) + controlsChanges(saveName), words)

    /** The parts [saveName] has of its own. */
    fun parts(saveName: String): Set<GamePart> = buildSet {
        if (!video.game(saveName).isNullOrEmpty()) add(GamePart.Video)
        if (!emu.game(saveName).isNullOrEmpty()) add(GamePart.Emulation)
        if (!audio.game(saveName).isNullOrEmpty()) add(GamePart.Audio)
        if (controlsChanges(saveName).isNotEmpty()) add(GamePart.Controls)
    }

    /** Reset to All games: the game's own Video, Emulation, Audio and Controls files go. */
    fun reset(saveName: String) {
        video.removeGame(saveName); emu.removeGame(saveName); audio.removeGame(saveName); controls.removeGame(saveName); touch.removeGame(saveName)
    }

    /** Copy to another game: each part in [parts] replaces [to]'s (no mixing); a part [from] has none of clears [to]'s. */
    fun copy(from: String, to: String, parts: Set<GamePart>) {
        if (from == to) return
        if (GamePart.Video in parts) video.saveGame(to, video.game(from).orEmpty())
        if (GamePart.Emulation in parts) emu.saveGame(to, emu.game(from).orEmpty())
        if (GamePart.Audio in parts) audio.saveGame(to, audio.game(from).orEmpty())
        if (GamePart.Controls in parts) controls.game(from)?.let { controls.saveGame(to, it) } ?: controls.removeGame(to)
        if (GamePart.Controls in parts) touch.game(from)?.let { touch.saveGame(to, it) } ?: touch.removeGame(to)
    }

    // ---- what changed ----

    private fun videoChanges(save: String): List<GameChange> {
        val own = video.game(save).orEmpty()
        if (own.isEmpty()) return emptyList()
        val all = VideoSettings.resolve(video.all(), null)
        val g = VideoSettings.resolve(video.all(), own)
        val out = ArrayList<GameChange>()
        fun one(k: VideoKey, name: StrId, row: String) {
            if (k in own) out += GameChange(GamePart.Video, words.get(name), VideoChoices.label(words, k, g[k]), VideoChoices.label(words, k, all[k]), row)
        }
        one(VideoKey.Resolution, Str.video_row_resolution, "res")
        one(VideoKey.Aspect, Str.video_row_aspect, "asp")
        one(VideoKey.Crop, Str.video_row_crop, "crop")
        one(VideoKey.Trim, Str.crop_trim, "crop")
        one(VideoKey.CropHow, Str.crop_how, "crop")
        one(VideoKey.Zoom, Str.crop_how_zoom, "crop")
        one(VideoKey.Widescreen, Str.video_row_widescreen, "ws")
        one(VideoKey.Fps, Str.video_row_60fps, "fps")
        one(VideoKey.Integer, Str.video_row_integer, "int")
        one(VideoKey.Orientation, Str.video_row_orientation, "ori")
        one(VideoKey.Cutout, Str.video_row_cutout, "cut")
        if (COLOUR.any { it in own }) out += GameChange(GamePart.Video, words.get(Str.video_row_colour), colour(g), colour(all), "col")
        // The Picture rows (settings audit 2026-12-10: a game's own shader, sides or overlay wasn't listed, so the page
        // said Global and Reset / Copy were greyed while the game played with its own).
        if (SHADER.any { it in own }) out += GameChange(GamePart.Video, words.get(Str.video_row_shader),
            com.joeysretro.joey64.video.Picture.rowLabel(words, g), com.joeysretro.joey64.video.Picture.rowLabel(words, all), "sh")
        if (SIDES.any { it in own }) out += GameChange(GamePart.Video, words.get(Str.video_row_sides),
            com.joeysretro.joey64.video.Picture.sidesLabel(words, g, false), com.joeysretro.joey64.video.Picture.sidesLabel(words, all, false), "sd")
        if (OVERLAY.any { it in own }) out += GameChange(GamePart.Video, words.get(Str.video_row_overlay),
            com.joeysretro.joey64.video.Picture.overlayLabel(words, g), com.joeysretro.joey64.video.Picture.overlayLabel(words, all), "ov")
        if (VideoKey.Sharpen in own || VideoKey.SharpenStrength in own) out += GameChange(GamePart.Video, words.get(Str.video_row_sharpening), sharpenValue(words, g), sharpenValue(words, all), "shp")
        if (VideoKey.TexPack in own) out += GameChange(GamePart.Video, words.get(Str.texpack_title_one),
            words.get(when { g[VideoKey.TexPack] == "off" -> Str.texpack_none; g[VideoKey.TexPack] == "on" -> Str.texpack_auto; else -> Str.game_settings_pack_picked }),
            words.get(if (all[VideoKey.TexPack] == "off") Str.common_off else Str.common_on), "tex")
        one(VideoKey.Bfi, Str.video_row_bfi, "bfi")
        one(VideoKey.Renderer, Str.video_row_renderer, "adv:renderer")
        one(VideoKey.AsyncShaders, Str.video_row_async_shaders, "adv:async")
        one(VideoKey.Driver, Str.video_row_driver, "adv:driver")
        one(VideoKey.Pacing, Str.video_row_pacing, "adv:pacing")
        // Look is one row, though it sets several filters (approved mockup screen 2).
        if (VideoKey.LOOK_KEYS.any { it in own }) out += GameChange(GamePart.Video, words.get(Str.video_look), look(g), look(all), "filters:look")
        one(VideoKey.Deinterlace, Str.video_filter_di, "filters:di")
        one(VideoKey.Supersample, Str.video_filter_ss, "filters:ss")
        one(VideoKey.NativeTexLod, Str.video_filter_lod, "filters:lod")
        one(VideoKey.NativeTexRect, Str.video_filter_tr_row, "filters:tr")
        return out
    }

    private fun emuChanges(save: String): List<GameChange> {
        val own = emu.game(save).orEmpty()
        val all = EmuSettings.resolve(emu.all(), null)
        return EmuKey.entries.filter { it in own }.map { k ->
            GameChange(GamePart.Emulation, words.get(when (k) {
                EmuKey.Overclock -> Str.emulation_row_overclock; EmuKey.CpuCore -> Str.emulation_row_cpu_core
                EmuKey.ExpansionPak -> Str.emulation_row_expansion_pak; EmuKey.Thermal -> Str.emulation_row_thermal
                EmuKey.RunAhead -> Str.emulation_row_run_ahead; EmuKey.FrameSkip -> Str.emulation_row_frame_skip
                EmuKey.ViRefresh -> Str.emulation_row_vi_refresh
                EmuKey.SaveType -> Str.emulation_row_save_type
            }), EmuChoices.label(words, k, own.getValue(k)), EmuChoices.label(words, k, all[k]), k.name)
        }
    }

    private fun audioChanges(save: String): List<GameChange> {
        val own = audio.game(save).orEmpty()
        val all = AudioSettings.resolve(audio.all(), null)
        return AudioKey.PER_GAME.filter { it in own }.map { k ->
            GameChange(GamePart.Audio, words.get(if (k == AudioKey.Volume) Str.audio_row_volume else Str.audio_row_latency),
                AudioChoices.label(words, k, own.getValue(k)), AudioChoices.label(words, k, all[k]), k.name)
        }
    }

    private fun controlsChanges(save: String): List<GameChange> {
        val out = ArrayList<GameChange>()
        touch.game(save)?.let { t -> out += touchChanges(t, touch.all()) }
        val g = controls.game(save) ?: return out
        val all = controls.all()
        for (p in 0..3) {
            val mine = g.players[p].copy(device = all.players[p].device)
            val base = all.players[p]
            val rows = mine.differences(base)
            for (r in rows) out += GameChange(GamePart.Controls, words.get(Str.game_settings_player_row, p + 1, rowName(r)), rowValue(mine, r), rowValue(base, r), "p$p")
        }
        return out
    }

    private fun touchChanges(t: com.joeysretro.joey64.touch.TouchSettings, all: com.joeysretro.joey64.touch.TouchSettings): List<GameChange> {
        val ch = t.changedFrom(all)
        fun v(s: com.joeysretro.joey64.touch.TouchSettings, row: String) = when (row) {
            com.joeysretro.joey64.touch.TouchSettings.ROW_SHOW -> words.get(s.show.label)
            com.joeysretro.joey64.touch.TouchSettings.ROW_OPACITY -> pct(s.opacity)
            com.joeysretro.joey64.touch.TouchSettings.ROW_HAPTICS -> onOff(s.haptics)
            com.joeysretro.joey64.touch.TouchSettings.ROW_HIDE -> com.joeysretro.joey64.touch.TouchSettings.hideLabel(words, s.hideAfter)
            com.joeysretro.joey64.touch.TouchSettings.ROW_STICK -> words.get(s.stick.label)
            com.joeysretro.joey64.touch.TouchSettings.ROW_SENS -> pct(s.sensitivity)
            com.joeysretro.joey64.touch.TouchSettings.ROW_DEAD -> pct(s.deadZone)
            com.joeysretro.joey64.touch.TouchSettings.ROW_FULL -> pct(s.fullAt)
            com.joeysretro.joey64.touch.TouchSettings.ROW_SLIDE -> onOff(s.slide)
            else -> words.get(if (s === t) Str.picture_its_own else Str.settings_global)
        }
        val names = listOf(com.joeysretro.joey64.touch.TouchSettings.ROW_SHOW to Str.touch_row_show, com.joeysretro.joey64.touch.TouchSettings.ROW_OPACITY to Str.touch_row_opacity,
            com.joeysretro.joey64.touch.TouchSettings.ROW_HAPTICS to Str.touch_row_haptics, com.joeysretro.joey64.touch.TouchSettings.ROW_HIDE to Str.touch_row_hide,
            com.joeysretro.joey64.touch.TouchSettings.ROW_LANDSCAPE to Str.touch_row_landscape, com.joeysretro.joey64.touch.TouchSettings.ROW_PORTRAIT to Str.touch_row_portrait,
            com.joeysretro.joey64.touch.TouchSettings.ROW_STICK to Str.touch_row_stick, com.joeysretro.joey64.touch.TouchSettings.ROW_SENS to Str.touch_row_sensitivity,
            com.joeysretro.joey64.touch.TouchSettings.ROW_DEAD to Str.touch_row_dead_zone, com.joeysretro.joey64.touch.TouchSettings.ROW_FULL to Str.touch_row_full_speed,
            com.joeysretro.joey64.touch.TouchSettings.ROW_SLIDE to Str.touch_row_slide)
        return names.filter { it.first in ch }.map { (row, name) -> GameChange(GamePart.Controls, words.get(Str.game_settings_touch_row, words.get(name)), v(t, row), v(all, row), "p0") }
    }

    private fun rowName(r: String) = when (r) {
        "Stick" -> words.get(Str.controls_row_stick); "DeadZone" -> words.get(Str.controls_row_dead_zone); "Pak" -> words.get(Str.controls_row_pak)
        in StickFeel.ROWS -> words.get(Str.game_settings_stick_feel_row, feelLabel(words, r))
        else -> N64Button.entries.firstOrNull { it.name == r }?.let { b ->
            // The D-pad and C directions by their row's own word ("Up"), as before; the letters and Start are the N64's.
            when (b) {
                N64Button.DUp, N64Button.CUp -> words.get(Str.controls_dir_up); N64Button.DDown, N64Button.CDown -> words.get(Str.controls_dir_down)
                N64Button.DLeft, N64Button.CLeft -> words.get(Str.controls_dir_left); N64Button.DRight, N64Button.CRight -> words.get(Str.controls_dir_right)
                else -> b.label
            }
        } ?: r
    }

    private fun rowValue(s: PlayerSetup, r: String) = when (r) {
        "Stick" -> words.get(s.stick.label); "DeadZone" -> pct(s.deadZone); "Pak" -> words.get(s.pak.label)
        in StickFeel.ROWS -> feelValue(words, s.feel, r)
        else -> N64Button.entries.firstOrNull { it.name == r }?.let { InputNames.list(words, s.inputs(it), null) } ?: ""
    }

    private fun colour(v: VideoSettings) = words.get(if (COLOUR.all { v[it] == it.default }) Str.video_colour_default else Str.video_colour_changed)
    private fun pct(n: Int) = words.get(Str.game_settings_percent, n)
    private fun onOff(on: Boolean) = words.get(if (on) Str.common_on else Str.common_off)
    private fun look(v: VideoSettings) = v.lookLabel(words)

    private companion object {
        // Colour-blind help sits in the Colour row (VideoTab.COLOUR_ROW_KEYS).
        val COLOUR = listOf(VideoKey.Brightness, VideoKey.Contrast, VideoKey.Saturation, VideoKey.Gamma, VideoKey.ColourBlind)
        val SHADER = listOf(VideoKey.Shader, VideoKey.ShaderParams, VideoKey.ShaderScale, VideoKey.SlangParams)
        val SIDES = listOf(VideoKey.Sides, VideoKey.SidesImage, VideoKey.SidesPlace, VideoKey.SidesRa, VideoKey.SidesRaOther)
        val OVERLAY = listOf(VideoKey.Overlay, VideoKey.OverlayImage, VideoKey.OverlayOpacity)
    }
}

/** A game the Game settings page is for: its save name (the files' name) and the title shown. */
data class GameRef(val saveName: String, val title: String)

