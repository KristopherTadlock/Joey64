package com.joeysretro.joey64.onscreen

import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.Str

enum class StatsLine(val label: StrId) {
    Fps(Str.onscreen_choice_line_fps), Vps(Str.onscreen_choice_line_vps), Speed(Str.onscreen_choice_line_speed), Graph(Str.onscreen_choice_line_graph), Load(Str.onscreen_choice_line_load),
    Battery(Str.onscreen_choice_line_battery), Ram(Str.onscreen_choice_line_ram), Device(Str.onscreen_choice_line_device), Driver(Str.onscreen_choice_line_driver),
    Renderer(Str.onscreen_choice_line_renderer), Game(Str.onscreen_choice_line_game);

    companion object {
        /** Custom's lines until changed, as the approved mockups show them (9 of 11). */
        val CUSTOM_DEFAULT: Set<StatsLine> = entries.toSet() - Ram - Driver
    }
}
