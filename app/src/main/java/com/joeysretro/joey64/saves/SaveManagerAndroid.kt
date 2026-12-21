package com.joeysretro.joey64.saves
import android.content.Context
import com.joeysretro.joey64.controls.ControlsStore
import com.joeysretro.joey64.controls.GameBoyFiles
import com.joeysretro.joey64.launcher.storage.SrmSync
import com.joeysretro.joey64.platform.AndroidJoeyPlatform
/** Android's SaveManager/GameScreenshots (item 7): SrmSync and the Transfer Pak picks stay Android's until item 9. */
fun SaveManager(context: Context, saveName: String): SaveManager = SaveManager(
    AndroidJoeyPlatform(context), saveName,
    SaveManager.Hooks(
        push = { SrmSync.push(context, it) },
        forgetFile = { SrmSync.forgetFile(context, it) },
        picks = { name ->
            val players = ControlsStore(java.io.File(context.filesDir, "controls")).forGame(name).players
            GameBoyFiles.copyNames(players, GameBoyFiles.keptTags(AndroidJoeyPlatform(context))).mapIndexedNotNull { index, path ->
                path?.let { TransferBackups.Pick(it, players[index].gbSave?.uri ?: "new") }
            }
        },
        lock = SrmSync,
    ),
)
fun GameScreenshots(context: Context, saveName: String): GameScreenshots =
    GameScreenshots(AndroidJoeyPlatform(context), saveName)
