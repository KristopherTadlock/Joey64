package com.joeysretro.joey64.video

import android.content.Context
import java.io.File

/** The Android [VideoStore]: under the app's files dir, as before the move to :shared. */
fun VideoStore(context: Context): VideoStore = VideoStore(File(context.filesDir, "video"))

/** The Android [PictureStore]: under the app's files dir, as before the move to :shared. */
fun PictureStore(context: Context): PictureStore = PictureStore(File(context.filesDir, "video"))
