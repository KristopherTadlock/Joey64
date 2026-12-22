package com.joeysretro.joey64.launcher.screens

import androidx.compose.runtime.Composable

/** Linux has no local-network permission to ask for. */
@Composable
actual fun LanPermissionAsk(asked: () -> Boolean, askedNow: () -> Unit, granted: () -> Unit) = Unit
