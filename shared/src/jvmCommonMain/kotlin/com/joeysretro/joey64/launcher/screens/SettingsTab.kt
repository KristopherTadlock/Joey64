package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.Str

enum class SettingsTab(val label: StrId, /** The panel's help while the tab row has focus (2026-11-12, F5). */ val help: StrId) {
    Appearance(Str.settings_tab_appearance, Str.settings_tab_appearance_help),
    Video(Str.settings_tab_video, Str.settings_tab_video_help),
    Emulation(Str.settings_tab_emulation, Str.settings_tab_emulation_help),
    Audio(Str.settings_tab_audio, Str.settings_tab_audio_help),
    OnScreen(Str.settings_tab_onscreen, Str.settings_tab_onscreen_help),
    Saves(Str.settings_tab_saves, Str.settings_tab_saves_help),
    Library(Str.settings_tab_library, Str.settings_tab_library_help),
    RetroAchievements(Str.settings_tab_ra, Str.settings_tab_ra_help),
    About(Str.settings_tab_about, Str.settings_tab_about_help),
}
