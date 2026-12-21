package com.joeysretro.joey64.launcher.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Item 6 section 1: [Words] for the composition. Android: ContextWords
 * over the composition's context (today's code, provided by ScreenHost
 * through LocalWords or built by the actual). JVM: ResJvm's words.
 */
@Composable
expect fun rememberWords(): Words

/** Words provided by ScreenHost from the platform bundle; null outside it. */
val LocalWords = staticCompositionLocalOf<Words?> { null }
