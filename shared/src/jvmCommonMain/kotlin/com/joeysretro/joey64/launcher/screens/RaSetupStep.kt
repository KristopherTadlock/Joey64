package com.joeysretro.joey64.launcher.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.components.ControllerTextField
import com.joeysretro.joey64.launcher.components.JoeyButton
import com.joeysretro.joey64.launcher.components.PlatformBackHandler
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.launcher.theme.JoeyTheme

/**
 * First run's last page (D3 2026-11-11, rasetup1_mock.png): Username,
 * Password, Sign in and Skip on one page. Focus starts on Username; A types, Down goes on. Skip or B goes on to
 * the library; a right sign-in goes straight there too (the library's scan then looks every game's achievements
 * up with the box art and cheats, no progress page of its own); a wrong one says so under the fields with focus
 * back on Password. Someone already signed in never sees it. [debugOnly]: the SHOW broadcast's copy, which signs
 * nobody in (Sign in shows the wrong-password line).
 */
@Composable
fun RaSetupStep(debugOnly: Boolean = false, onDone: () -> Unit) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val c = JoeyTheme.colors
    val account by platform.ports.achievements.account.collectAsStateWithLifecycle()
    val state by platform.ports.achievements.signInState.collectAsStateWithLifecycle()
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var fakeWrong by remember { mutableStateOf(false) }
    // Issue #16: the same eye as the Settings popup; Y while Password has focus (the page's Y is Control.Search).
    var shown by remember { mutableStateOf(false) }
    var onPassword by remember { mutableStateOf(false) }
    val passwordFocus = remember { FocusRequester() }
    val busyFocus = remember { FocusRequester() }
    val busy = state == com.joeysretro.joey64.launcher.ports.Achievements.SignInState.Busy
    // The page lands on Username: the step before it (Import) had already landed, so nothing was pending and the real
    // first run showed no highlight until a D-pad press (Odin 3 Portal 2026-11-12).
    val landing = com.joeysretro.joey64.launcher.components.LocalFocusLanding.current
    LaunchedEffect(Unit) { platform.ports.achievements.clearSignInError(); landing?.arm() }
    LaunchedEffect(account) { if (account != null && !debugOnly) onDone() }
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val keyboardUp = com.joeysretro.joey64.launcher.keyboard.LocalTextEntry.current?.keyboardUp?.value == true
    LaunchedEffect(state, fakeWrong) {
        if (state == com.joeysretro.joey64.launcher.ports.Achievements.SignInState.Wrong || fakeWrong) { password = ""; runCatching { passwordFocus.requestFocus() } }
    }
    // As the Settings popup: the busy stop is there only once the keyboard is down.
    LaunchedEffect(state, keyboardUp) {
        if (state == com.joeysretro.joey64.launcher.ports.Achievements.SignInState.Busy && !keyboardUp) { androidx.compose.runtime.withFrameNanos { }; runCatching { busyFocus.requestFocus() } }
    }
    fun submit() {
        if (busy || user.isBlank() || password.isEmpty()) return
        if (debugOnly) fakeWrong = true else platform.ports.achievements.signIn(user, password)
    }
    fun skip() { platform.ports.achievements.cancelSignIn(); onDone() }
    PlatformBackHandler { if (busy) platform.ports.achievements.cancelSignIn() else skip() }
    val yHandler: (com.joeysretro.joey64.launcher.controls.Control) -> Boolean = remember {
        { ctl -> if (ctl == com.joeysretro.joey64.launcher.controls.Control.Search && onPassword) { shown = !shown; true } else false }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        com.joeysretro.joey64.launcher.controls.ControlBus.push(yHandler)
        onDispose { com.joeysretro.joey64.launcher.controls.ControlBus.pop(yHandler) }
    }

    com.joeysretro.joey64.launcher.components.SetupPage {
        com.joeysretro.joey64.launcher.components.SetupHeading(resString(Str.ra_sign_in_title))
        com.joeysretro.joey64.launcher.components.SetupBody(resString(Str.ra_setup_body))
        Column(Modifier.padding(top = 14.dp).widthIn(max = 360.dp).fillMaxWidth()) {
            FieldLabel(resString(Str.ra_username))
            if (busy) StaticField(user)
            else ControllerTextField(user, { user = it; fakeWrong = false; platform.ports.achievements.clearSignInError() }, placeholder = resString(Str.ra_username),
                modifier = Modifier.initialFocus())
            FieldLabel(resString(Str.ra_password))
            if (busy) StaticField("•".repeat(password.length))
            else ControllerTextField(password, { password = it; fakeWrong = false; platform.ports.achievements.clearSignInError() }, placeholder = resString(Str.ra_password),
                isPassword = true, showPassword = shown, onToggleShow = { shown = !shown }, onSubmit = ::submit,
                modifier = Modifier.focusRequester(passwordFocus).onFocusChanged { onPassword = it.hasFocus })
            val wrong = resString(Str.ra_setup_wrong_password)
            val problem = when (val s = state) {
                com.joeysretro.joey64.launcher.ports.Achievements.SignInState.Wrong -> wrong
                is com.joeysretro.joey64.launcher.ports.Achievements.SignInState.Failed -> s.message
                else -> if (fakeWrong) wrong else null
            }
            if (problem != null) Text(problem, style = JoeyTheme.type.note, color = c.error, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }
        // As the Settings popup: Sign in and Skip stay with the keyboard up (Fold 8, 2026-12-07).
        run {
            com.joeysretro.joey64.launcher.components.ButtonRow(Modifier.padding(top = com.joeysretro.joey64.launcher.components.SetupButtonsTop)) {
                // The focus stop while signing in, so B still reaches the page.
                if (busy) Row(
                    Modifier.focusRequester(busyFocus).focusable()
                        .background(c.buttonPrimary, RoundedCornerShape(8.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = c.onButtonPrimary, strokeWidth = 2.dp)
                    Text(resString(Str.ra_signing_in), style = JoeyTheme.type.button, color = c.onButtonPrimary, modifier = Modifier.padding(start = 8.dp))
                }
                else JoeyButton(resString(Str.ra_sign_in), primary = true, onClick = ::submit)
                JoeyButton(resString(Str.ra_setup_skip), primary = false, onClick = ::skip)
            }
            com.joeysretro.joey64.launcher.components.SetupSmall(resString(Str.ra_setup_later))
        }
    }
}


/** A field while the sign-in is under way: its text, dimmed, nothing to press. */
@Composable
private fun StaticField(text: String) {
    val c = JoeyTheme.colors
    val shape = RoundedCornerShape(JoeyTheme.spacing.rowCorner)
    Box(Modifier.fillMaxWidth().background(c.chip, shape).border(1.dp, c.border, shape).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(text, style = JoeyTheme.type.row, color = c.textDim, maxLines = 1)
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(text, style = JoeyTheme.type.small, color = JoeyTheme.colors.textDim, modifier = Modifier.padding(start = 2.dp, top = 6.dp, bottom = 4.dp))
}

