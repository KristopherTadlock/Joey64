package com.joeysretro.joey64.launcher.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.joeysretro.joey64.launcher.host.BackDispatcher
import com.joeysretro.joey64.launcher.host.BackDispatchers
import com.joeysretro.joey64.launcher.host.LocalBackDispatcher

/** Each popup window's own focus, the last one on top: Compose has no way to ask a scene for its top layer's. UI thread. */
object PopupFocus {
    internal val managers = ArrayList<FocusManager>()
    val top: FocusManager? get() = managers.lastOrNull()
}

/**
 * Item 6 section 2.3: a Compose Multiplatform Dialog layer of the one
 * scene, drawn above the layers under it with its own focus owner. No
 * window dim (JoeyDialog draws its own scrim), no blur (dim only, open
 * question 4 decided), no exit hold (the layer under recomposes in the
 * same frame the popup leaves). Inside the layer: a new window token per
 * layer, a BackDispatcher whose fallback is onDismissRequest, the popup
 * count and keyboard mode, as PopupWindowSetup does on Android.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
actual fun PopupWindow(onDismissRequest: () -> Unit, blur: Boolean, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            scrimColor = Color.Transparent,
        ),
    ) {
        val token = remember { Any() }
        val currentDismiss = androidx.compose.runtime.rememberUpdatedState(onDismissRequest)
        val backDispatcher = remember { BackDispatcher { currentDismiss.value() } }
        val inputMode = LocalInputModeManager.current
        val focus = LocalFocusManager.current
        DisposableEffect(backDispatcher) {
            PressedFocus.popupWindows++
            BackDispatchers.push(backDispatcher)
            PopupFocus.managers += focus
            onDispose {
                PopupFocus.managers -= focus
                PressedFocus.popupWindows--
                BackDispatchers.pop(backDispatcher)
            }
        }
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
        CompositionLocalProvider(
            LocalWindowToken provides token,
            LocalBackDispatcher provides backDispatcher,
        ) {
            content()
        }
    }
}

@Composable
actual fun rememberPopupFocused(): Boolean = LocalWindowInfo.current.isWindowFocused

@Composable
actual fun PopupDrawnEffect(onDrawn: () -> Unit) {
    LaunchedEffect(Unit) {
        // The first frame composes; the second has been drawn.
        withFrameNanos { }
        withFrameNanos { }
        onDrawn()
    }
}
