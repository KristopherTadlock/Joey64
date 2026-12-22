package com.joeysretro.joey64.launcher.text

import androidx.compose.runtime.Composable

@Composable
actual fun rememberWords(): Words = LocalWords.current ?: JvmWords
