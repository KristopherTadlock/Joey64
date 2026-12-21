package com.joeysretro.joey64.launcher.storage
import android.content.Context
import android.net.Uri
import com.joeysretro.joey64.platform.AndroidJoeyPlatform
/** Android's BiosImport entry points (item 7). */
fun BiosImport.installed(context: Context) = installed(AndroidJoeyPlatform(context))
fun BiosImport.readyForRetail(context: Context): Boolean = readyForRetail(AndroidJoeyPlatform(context))
fun BiosImport.readyForDevelopment(context: Context): Boolean = readyForDevelopment(AndroidJoeyPlatform(context))
fun BiosImport.ready(context: Context): Boolean = ready(AndroidJoeyPlatform(context))
fun BiosImport.importFolder(context: Context, tree: Uri, progress: (Int, Int) -> Unit = { _, _ -> }): List<BiosImport.Ipl> =
    importFolder(AndroidJoeyPlatform(context), tree.toString(), progress)
fun BiosImport.import(context: Context, uris: List<Uri>): List<BiosImport.Ipl> =
    import(AndroidJoeyPlatform(context), uris.map { it.toString() })
