package com.joeysretro.joey64.launcher.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember

/**
 * The JVM window token: one per window, provided by the shell (PR 2) through
 * [LocalWindowToken]. Until then every composition shares the one fallback
 * token — the handheld shell has one window, and PressedFocus bookkeeping
 * only works if pressable elements and their window root agree on the token.
 * (The first version remembered a fresh Any() per composable, so no two
 * callers ever matched and focus restore could never fire.)
 */
val LocalWindowToken = compositionLocalOf<Any> { FallbackWindowToken }

private object FallbackWindowToken

@Composable
actual fun rememberWindowToken(): Any = LocalWindowToken.current

@Composable
actual fun rememberKeySender(): (Int) -> Unit = remember { { } }

@Composable
actual fun rememberLeaveTouchMode(): () -> Unit = remember { { } }

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // PR 2: the handheld shell's B press reaches the same handlers.
}
