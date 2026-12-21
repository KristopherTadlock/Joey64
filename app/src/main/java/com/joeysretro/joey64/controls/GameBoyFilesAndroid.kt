package com.joeysretro.joey64.controls

import android.content.Context
import android.net.Uri
import com.joeysretro.joey64.platform.AndroidJoeyPlatform
import java.io.File

/** Android entry points for the shared [GameBoyFiles], for the game screen and save manager. */
fun GameBoyFiles.scan(context: Context, trees: List<Uri>, gbTrees: List<Uri> = emptyList()): GameBoyFiles.Scan =
    scan(AndroidJoeyPlatform(context), trees.map { it.toString() }, gbTrees.map { it.toString() })

fun GameBoyFiles.nameOf(context: Context, uri: Uri): String? = nameOf(AndroidJoeyPlatform(context), uri.toString())

fun GameBoyFiles.copyGame(context: Context, uri: String, name: String, outDir: File): File? =
    copyGame(AndroidJoeyPlatform(context), uri, name, outDir)

fun GameBoyFiles.keptTags(context: Context): Map<String, Int> = keptTags(AndroidJoeyPlatform(context))

fun GameBoyFiles.saveCopy(context: Context, saveName: String, gameName: String, save: String?, player: Int = 1,
                          tagAs: Int = player, moved: (String) -> Unit = {}): File? =
    saveCopy(AndroidJoeyPlatform(context), saveName, gameName, save, player, tagAs, moved)
