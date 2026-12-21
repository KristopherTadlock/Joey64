package com.joeysretro.joey64.launcher.host

import androidx.compose.runtime.Composable
import com.joeysretro.joey64.launcher.keyboard.SystemTextEntry
import com.joeysretro.joey64.launcher.keyboard.TextEntry

@Composable
actual fun BindTextEntry(entry: TextEntry) {
    (entry as? SystemTextEntry)?.bind()
}
