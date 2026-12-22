package com.joeysretro.joey64.launcher.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember

/**
 * The JVM window token: one per window, provided by the shell through
 * [LocalWindowToken]. Until then every composition shares the one fallback
 * token — the handheld shell has one window, and PressedFocus bookkeeping
 * only works if pressable elements and their window root agree on the token.
 * (The first version remembered a fresh Any() per composable, so no two
 * callers ever matched and focus restore could never fire.)
 */
val LocalWindowToken = compositionLocalOf<Any> { FallbackWindowToken }

private object FallbackWindowToken

/**
 * The shell's key injection and touch-mode hooks (item 5 design section 6
 * stage 6), provided by the Linux scene host: [rememberKeySender] injects
 * a press into the scene, [rememberLeaveTouchMode] switches the scene's
 * input mode to keyboard.
 */
val LocalKeySender = compositionLocalOf<(Int) -> Unit> { {} }
val LocalLeaveTouchMode = compositionLocalOf<() -> Unit> { {} }

@Composable
actual fun rememberWindowToken(): Any = LocalWindowToken.current

@Composable
actual fun rememberKeySender(): (Int) -> Unit {
    val sender = LocalKeySender.current
    return remember(sender) { sender }
}

@Composable
actual fun rememberLeaveTouchMode(): () -> Unit {
    val leave = LocalLeaveTouchMode.current
    return remember(leave) { leave }
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // The shell feeds B as Back through the shared translator (item 5);
    // item 6's back seam routes it to these handlers.
}
