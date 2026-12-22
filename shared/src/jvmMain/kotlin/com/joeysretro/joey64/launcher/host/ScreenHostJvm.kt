package com.joeysretro.joey64.launcher.host

import com.joeysretro.joey64.launcher.files.PickMode
import com.joeysretro.joey64.launcher.files.PickRequest
import com.joeysretro.joey64.launcher.files.StorageRoot
import com.joeysretro.joey64.launcher.files.StorageRoots
import com.joeysretro.joey64.launcher.keyboard.SharedTextEntry
import com.joeysretro.joey64.launcher.keyboard.TextEntry
import java.io.File

actual fun defaultTextEntry(): TextEntry = SharedTextEntry()

actual fun browserRoots(platform: JoeyPlatform): List<StorageRoot> =
    StorageRoots.roots(dataFolder = platform.dirs.files)

actual fun browserStart(request: PickRequest, roots: List<StorageRoot>): String? {
    val start = request.start
    if (!start.isNullOrBlank() && start.startsWith("/") && File(start).isDirectory) return start
    // A stored file ref opens at its folder.
    if (!start.isNullOrBlank() && start.startsWith("/")) {
        File(start).parentFile?.takeIf { it.isDirectory }?.let { return it.absolutePath }
    }
    return if (request.mode == PickMode.Folder) StorageRoots.startFolder(roots) else roots.firstOrNull()?.path
}
