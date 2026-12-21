package com.joeysretro.joey64.audio

import android.content.Context
import java.io.File

/** The Android [AudioStore]: under the app's files dir, as before the move to :shared. */
fun AudioStore(context: Context): AudioStore = AudioStore(File(context.filesDir, "audio"))
