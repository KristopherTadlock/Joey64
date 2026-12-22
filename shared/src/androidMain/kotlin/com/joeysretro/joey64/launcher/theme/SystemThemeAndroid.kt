package com.joeysretro.joey64.launcher.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable

/** Item 13 section 8: Android's Match system follows the device, as before. */
@Composable
actual fun platformSystemDark(): Boolean = isSystemInDarkTheme()
