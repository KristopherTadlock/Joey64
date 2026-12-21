package com.joeysretro.joey64.launcher.keyboard

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalSoftwareKeyboardController

/**
 * Item 6 section 6.2: the system keyboard stays the Android keyboard.
 * open is show(), close is hide(), keyboardUp is the IME inset. The
 * controller and insets are composition reads, so ScreenHost's Android
 * wiring binds them through [bind] from a composable; before that (and
 * outside ScreenHost) open/close fall back to ControllerTextField's own
 * keyboard controller calls, which it keeps for exactly this.
 */
class SystemTextEntry : TextEntry {
    private val up = mutableStateOf(false)
    override val keyboardUp: State<Boolean> = up
    private var show: () -> Unit = {}
    private var hide: () -> Unit = {}

    @Composable
    fun bind() {
        val keyboard = LocalSoftwareKeyboardController.current
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        val ime = WindowInsets.isImeVisible
        androidx.compose.runtime.SideEffect {
            show = { keyboard?.show() }
            hide = { keyboard?.hide() }
            up.value = ime
        }
    }

    override fun open(session: TextSession) = show()
    override fun close(session: TextSession) = hide()
}

