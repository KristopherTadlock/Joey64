package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.Str
import com.joeysretro.joey64.controls.StickFeel
import com.joeysretro.joey64.launcher.text.Words
import com.joeysretro.joey64.video.VideoChoices
import com.joeysretro.joey64.video.VideoKey
import com.joeysretro.joey64.video.VideoSettings

/** Row value labels GameSettingsModel shares with the Settings tabs (item 7; the tabs are item 8). */
fun feelValue(words: Words, f: StickFeel, row: String): String = when (row) {
    StickFeel.RANGE -> "${f.range}%"
    StickFeel.CURVE -> words.get(f.curve.label)
    StickFeel.GATE -> words.get(if (f.gate) Str.common_on else Str.common_off)
    StickFeel.INVERT -> words.get(f.invert.label)
    StickFeel.SWAP -> words.get(if (f.swap) Str.common_on else Str.common_off)
    StickFeel.ANTI -> "${f.antiDeadZone}%"
    else -> "${f.triggerThreshold}%"
}

fun feelLabel(words: Words, row: String) = words.get(when (row) {
    StickFeel.RANGE -> Str.stickfeel_row_range
    StickFeel.CURVE -> Str.stickfeel_row_curve
    StickFeel.GATE -> Str.stickfeel_row_gate
    StickFeel.INVERT -> Str.stickfeel_row_invert
    StickFeel.SWAP -> Str.stickfeel_row_swap
    StickFeel.ANTI -> Str.stickfeel_row_anti
    else -> Str.stickfeel_row_trigger
})

fun sharpenValue(words: Words, v: VideoSettings) = if (v[VideoKey.Sharpen] == "off") words.get(Str.common_off)
    else "${VideoChoices.label(words, VideoKey.Sharpen, v[VideoKey.Sharpen])} · ${v.int(VideoKey.SharpenStrength)}%"

