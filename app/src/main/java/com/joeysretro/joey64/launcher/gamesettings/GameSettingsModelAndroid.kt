package com.joeysretro.joey64.launcher.gamesettings
import android.content.Context
import com.joeysretro.joey64.launcher.text.ContextWords
/** The Android [GameSettingsModel] (item 7). */
fun GameSettingsModel(context: Context): GameSettingsModel = GameSettingsModel(context.filesDir, ContextWords(context))
