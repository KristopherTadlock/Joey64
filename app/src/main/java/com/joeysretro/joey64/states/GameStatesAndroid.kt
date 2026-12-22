package com.joeysretro.joey64.states
import android.content.Context
import com.joeysretro.joey64.launcher.storage.FileSpace
import com.joeysretro.joey64.platform.AndroidAppDirs
import com.joeysretro.joey64.platform.AndroidJoeyPlatform
/** Android's GameStates entry points (item 7). */
fun GameStates(context: Context, saveName: String): GameStates = GameStates(AndroidJoeyPlatform(context), saveName)
fun GameStates(context: Context, saveName: String, space: FileSpace): GameStates =
    GameStates(AndroidJoeyPlatform(context), saveName, space)
fun GameStates.Companion.commitLater(context: Context, saveName: String) =
    commitLater(AndroidJoeyPlatform(context), saveName)
fun GameStates.Companion.commitAllLater(context: Context) = commitAllLater(AndroidJoeyPlatform(context))
fun GameStates.Companion.commitAllNow(context: Context) = commitAllNow(AndroidJoeyPlatform(context))
fun GameStates.Recovery.Companion.find(context: Context) = find(AndroidAppDirs(context))
fun GameStates.Recovery.Companion.find(context: Context, saveName: String) = find(AndroidAppDirs(context), saveName)
fun GameStates.Recovery.Companion.clear(context: Context, saveName: String) = clear(AndroidAppDirs(context), saveName)
