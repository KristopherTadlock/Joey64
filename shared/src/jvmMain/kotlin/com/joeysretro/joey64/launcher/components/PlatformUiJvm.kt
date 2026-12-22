package com.joeysretro.joey64.launcher.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import com.joeysretro.joey64.launcher.host.LocalBackDispatcher

/**
 * The JVM window token: one per layer, provided by ScreenHost for the
 * screen layer and by PopupWindow per popup layer (item 6 section 2.3),
 * so PressedFocus bookkeeping is per layer as it is per window on
 * Android. The fallback is one shared token for compositions outside a
 * ScreenHost (the proof app), where pressable elements and their root
 * must still agree.
 */
val LocalWindowToken = compositionLocalOf<Any> { FallbackWindowToken }

private object FallbackWindowToken

/**
 * The shell's key injection hook (item 5 section 6 stage 6), provided by
 * the Linux scene host: a press (down then up) into the scene, posted
 * after the current dispatch as view.post does on Android.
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
    val inputMode = LocalInputModeManager.current
    return remember(leave, inputMode) {
        {
            // Leaving touch mode in Compose is asking for keyboard mode
            // (item 6 section 5); the shell hook does the same for its
            // own input-mode state.
            inputMode.requestInputMode(InputMode.Keyboard)
            leave()
        }
    }
}

/**
 * Item 6 section 3.2: register with the current layer's BackDispatcher,
 * updating enabled and the lambda on every recomposition (as BackHandler
 * does with rememberUpdatedState), removing on dispose.
 */
@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val dispatcher = LocalBackDispatcher.current
    val currentOnBack by rememberUpdatedState(onBack)
    val handler = remember(dispatcher) {
        dispatcher?.register(enabled) { currentOnBack() }
    }
    androidx.compose.runtime.SideEffect { handler?.enabled = enabled }
    DisposableEffect(dispatcher, handler) {
        onDispose { if (handler != null) dispatcher?.unregister(handler) }
    }
}
