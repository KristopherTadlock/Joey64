package com.joeysretro.joey64.controls

import android.content.Context
import java.io.File

/** The Android [ControlsStore]: under the app's files dir, as before the move to :shared. */
fun ControlsStore(context: Context): ControlsStore = ControlsStore(File(context.filesDir, "controls"))
