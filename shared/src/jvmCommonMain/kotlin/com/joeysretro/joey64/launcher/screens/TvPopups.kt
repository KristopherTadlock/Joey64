package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.text.resString
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.LibraryModel
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.initialFocus

/**
 * Play on a TV with only the remote (approved Android TV mockup 2026-11-09, scratchpad build_tv.py / tv_mock.png,
 * screen 6): "Connect a controller", Bluetooth settings (the TV's own pairing page) or Not now. A controller that
 * connects while it's up starts the game; one paired in the TV's settings starts it when Joey64 is back in front
 * (Android doesn't let an app start a screen from behind another app's).
 */
@Composable
fun NeedsControllerPopup(model: LibraryModel) {
    val ask = model.needsController.collectAsStateWithLifecycle().value ?: return
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val start by rememberUpdatedState<(com.joeysretro.joey64.launcher.library.GameStart) -> Unit> { platform.games.start(it) }
    fun check() { if (platform.ports.device.controllerConnected()) model.controllerConnected(start) }
    DisposableEffect(Unit) {
        val off = platform.ports.video.onControllerChanged { check() }
        onDispose { off() }
    }
    LifecycleResumeEffect(Unit) { check(); onPauseOrDispose { } }
    JoeyDialog(onDismiss = { model.controllerCancelled() }, hints = listOf(Hint("A", resString(Str.hint_select)), Hint("B", resString(Str.hint_close))), width = 520.dp) {
        Column {
            PopupTitle(resString(Str.tv_connect_title), resString(Str.tv_connect_text, ask.game.title))
            if (platform.ports.video.bluetoothSettingsAvailable) JoeyRow(resString(Str.tv_bluetooth_settings), Modifier.initialFocus(), detail = resString(Str.tv_bluetooth_settings_detail)) {
                if (!platform.ports.video.openBluetoothSettings()) JLog.w("Joey64Library", "no settings page to open for Bluetooth")
            }
            JoeyRow(resString(Str.tv_not_now)) { model.controllerCancelled() }
        }
    }
}
