package com.joeysretro.joey64.launcher.storage
import android.content.Context
import com.joeysretro.joey64.platform.AndroidAppDirs
import java.io.File
/** Android's BiosSync entry points (item 7). */
fun BiosSync.systemDir(context: Context): File = systemDir(AndroidAppDirs(context))
fun BiosSync.refresh(context: Context): Int = refresh(DataFolders.current(context).space, systemDir(context))
