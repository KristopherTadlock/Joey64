package com.joeysretro.joey64.touch
import android.content.Context
import java.io.File
/** The Android [TouchStore] (item 7). */
fun TouchStore(context: Context): TouchStore = TouchStore(File(File(context.filesDir, "controls"), "touch"))
