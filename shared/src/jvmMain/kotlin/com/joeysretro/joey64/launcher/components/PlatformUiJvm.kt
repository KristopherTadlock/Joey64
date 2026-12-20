package com.joeysretro.joey64.launcher.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

@Composable
actual fun rememberWindowToken(): Any = remember { Any() }

@Composable
actual fun rememberKeySender(): (Int) -> Unit = remember { { } }

@Composable
actual fun rememberLeaveTouchMode(): () -> Unit = remember { { } }

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // PR 2: the handheld shell's B press reaches the same handlers.
}
