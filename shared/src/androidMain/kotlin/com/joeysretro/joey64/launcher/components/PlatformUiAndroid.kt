package com.joeysretro.joey64.launcher.components

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

@Composable
actual fun rememberWindowToken(): Any = LocalView.current

@Composable
actual fun rememberKeySender(): (Int) -> Unit {
    val view = LocalView.current
    return remember(view) {
        { code ->
            val now = android.os.SystemClock.uptimeMillis()
            view.dispatchKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, code, 0))
            view.dispatchKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, code, 0))
        }
    }
}

@Composable
actual fun rememberLeaveTouchMode(): () -> Unit {
    val view = LocalView.current
    return remember(view) { { if (view.isInTouchMode) view.requestFocusFromTouch() } }
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    BackHandler(enabled = enabled, onBack = onBack)
}
