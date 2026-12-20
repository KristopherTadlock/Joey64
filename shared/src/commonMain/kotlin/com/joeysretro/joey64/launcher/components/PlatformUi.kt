package com.joeysretro.joey64.launcher.components

import androidx.compose.runtime.Composable

/**
 * The window this composition lives in, as an opaque token: focus bookkeeping
 * (PressedFocus) is per window. Android: the composition's View. JVM: the
 * shell provides one token per window (LocalWindowToken); until PR 2 wires
 * that, every composition shares the one fallback token.
 */
@Composable
expect fun rememberWindowToken(): Any

/** Sends a key press (down then up) with a PadKey code into this window, as StepButton's tap does. */
@Composable
expect fun rememberKeySender(): (Int) -> Unit

/** Leaves touch mode if the window is in it, as a key press would (settings search landing). */
@Composable
expect fun rememberLeaveTouchMode(): () -> Unit

/** The platform back press (Android: BackHandler; the handheld shell feeds B in PR 2). */
@Composable
expect fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit)
