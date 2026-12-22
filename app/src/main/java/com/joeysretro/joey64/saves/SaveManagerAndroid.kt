package com.joeysretro.joey64.saves
import android.content.Context
import com.joeysretro.joey64.platform.AndroidJoeyPlatform
/** Android's SaveManager/GameScreenshots over the shared ones (item 7). */
fun SaveManager(context: Context, saveName: String): SaveManager = syncedSaveManager(AndroidJoeyPlatform(context), saveName)
fun GameScreenshots(context: Context, saveName: String): GameScreenshots =
    GameScreenshots(AndroidJoeyPlatform(context), saveName)
