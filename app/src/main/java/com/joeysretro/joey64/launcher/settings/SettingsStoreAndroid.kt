package com.joeysretro.joey64.launcher.settings
import android.content.Context
import com.joeysretro.joey64.platform.AndroidAppDirs
/** The Android [SettingsStore] (item 7: the store moved to shared code). */
fun SettingsStore(context: Context): SettingsStore = SettingsStore(AndroidAppDirs(context))
