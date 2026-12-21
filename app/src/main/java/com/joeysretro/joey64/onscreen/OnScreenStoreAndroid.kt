package com.joeysretro.joey64.onscreen

import android.content.Context
import java.io.File

/** The Android [OnScreenStore]: under the app's files dir, as before the move to :shared (item 8). */
fun OnScreenStore(context: Context): OnScreenStore = OnScreenStore(File(context.filesDir, "onscreen"))
