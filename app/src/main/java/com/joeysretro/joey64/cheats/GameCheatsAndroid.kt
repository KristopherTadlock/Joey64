package com.joeysretro.joey64.cheats
import com.joeysretro.joey64.launcher.storage.openFd
import com.joeysretro.joey64.launcher.storage.of
import com.joeysretro.joey64.launcher.storage.treeUri
import android.content.Context
import com.joeysretro.joey64.launcher.storage.DataFolders
import com.joeysretro.joey64.launcher.storage.current
/** The Android [GameCheats] (item 7). */
fun GameCheats(context: Context, saveName: String): GameCheats = GameCheats(saveName, DataFolders.current(context).space)
