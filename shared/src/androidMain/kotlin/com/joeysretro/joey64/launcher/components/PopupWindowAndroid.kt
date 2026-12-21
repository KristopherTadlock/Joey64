package com.joeysretro.joey64.launcher.components

import android.os.Build
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.joeysretro.joey64.launcher.controls.AndroidUiInputCallback
import com.joeysretro.joey64.launcher.controls.LidTouchCallback
import com.joeysretro.joey64.launcher.theme.JoeyTheme

/**
 * Item 6 section 2.2: today's Dialog and PopupWindowSetup, moved verbatim
 * behind the expect. Nothing an Android user sees or does changes.
 */
@Composable
actual fun PopupWindow(onDismissRequest: () -> Unit, blur: Boolean, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            // The window fills the screen, so "outside" is our own dim: handled in PopupFrame.
            dismissOnClickOutside = false,
        ),
    ) {
        PopupWindowSetup(blur)
        content()
    }
}

/**
 * A popup window's own setup. A dialog is its own window with its own bar state. Set while the popup is first
 * composed, before its window draws, so it is never born showing the navigation bar for a frame (found in JoeyOS
 * and Chameleon: read as the screen flashing). remember runs it during that first composition, once per window,
 * and keeps the window it set up.
 */
@Composable
private fun PopupWindowSetup(blur: Boolean) {
    val view = LocalView.current
    val blurPx = with(LocalDensity.current) { JoeyTheme.spacing.popupBlur.roundToPx() }
    remember(view) {
        (view.parent as? DialogWindowProvider)?.window?.also { window ->
            // The shared input stages in popups and the pause menu too (item 5): analog-only
            // triggers press L2 / R2, repeats and stick navigation are shared, lid touch first.
            if (window.callback !is AndroidUiInputCallback)
                window.callback = AndroidUiInputCallback(LidTouchCallback(window.callback), view.context)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            window.setDimAmount(0f)
            window.setWindowAnimations(com.joeysretro.joey64.shared.R.style.JoeyPopupWindow)
            if (blur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && window.windowManager.isCrossWindowBlurEnabled) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply { blurBehindRadius = blurPx }
            }
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                    android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
            WindowInsetsControllerCompat(window, view).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    // A new dialog window starts in touch mode, where Compose won't focus a clickable, so
    // nothing looked selected until a second press (found on device in JoeyOS and Chameleon).
    // Launched ahead of the content's effects, so it's in place before an item asks for focus.
    val inputMode = LocalInputModeManager.current
    // Counted before the keyboard-mode request, so the windows under it keep their pressed element ([PressedFocus]).
    DisposableEffect(Unit) {
        PressedFocus.popupWindows++
        onDispose { PressedFocus.popupWindows-- }
    }
    LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
}

@Composable
actual fun rememberPopupFocused(): Boolean = LocalWindowInfo.current.isWindowFocused

@Composable
actual fun PopupDrawnEffect(onDrawn: () -> Unit) {
    val view = LocalView.current
    DisposableEffect(view) {
        var done = false
        val listener = ViewTreeObserver.OnDrawListener {
            if (!done) { done = true; onDrawn() }
        }
        view.viewTreeObserver.addOnDrawListener(listener)
        onDispose { view.viewTreeObserver.removeOnDrawListener(listener) }
    }
}
