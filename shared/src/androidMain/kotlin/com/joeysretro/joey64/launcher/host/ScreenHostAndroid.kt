package com.joeysretro.joey64.launcher.host

import com.joeysretro.joey64.launcher.files.PickRequest
import com.joeysretro.joey64.launcher.files.StorageRoot
import com.joeysretro.joey64.launcher.keyboard.SystemTextEntry
import com.joeysretro.joey64.launcher.keyboard.TextEntry

actual fun defaultTextEntry(): TextEntry = SystemTextEntry()

/** Android picks through DocumentsUI; the browser never opens there. */
actual fun browserRoots(platform: JoeyPlatform): List<StorageRoot> = emptyList()
actual fun browserStart(request: PickRequest, roots: List<StorageRoot>): String? = null
