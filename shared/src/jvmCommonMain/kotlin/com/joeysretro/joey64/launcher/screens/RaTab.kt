package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.launcher.components.PlatformBackHandler

import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.Drawables
import com.joeysretro.joey64.Plurals
import com.joeysretro.joey64.Str
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import com.joeysretro.joey64.launcher.text.resPainter
import com.joeysretro.joey64.launcher.text.resPlural
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.launcher.text.Words
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joeysretro.joey64.achievements.OfflineBy
import com.joeysretro.joey64.achievements.OfflineRoute
import com.joeysretro.joey64.achievements.PopupSpot
import com.joeysretro.joey64.achievements.RaOptions
import com.joeysretro.joey64.achievements.RaSettings
import com.joeysretro.joey64.achievements.UnlockSoundChoice
import com.joeysretro.joey64.launcher.components.TwoColumns
import com.joeysretro.joey64.launcher.components.ControllerTextField
import com.joeysretro.joey64.launcher.components.PromptText
import com.joeysretro.joey64.launcher.components.PromptHeader
import com.joeysretro.joey64.launcher.components.JoeyOption
import com.joeysretro.joey64.launcher.components.DescriptionLine
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyButton
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.PopupNote
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.SectionLabel
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.components.rowTextColor
import com.joeysretro.joey64.launcher.components.rowValueColor
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import com.joeysretro.joey64.launcher.theme.PictureColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

/**
 * Settings › RetroAchievements (approved 2026-11-05: sign-in, scratchpad build_signin.py; the tab,
 * build_ratab.py; the pop-up rows and pickers, build_rapop.py).
 *
 * Signed out: a trophy, "Sign in to RetroAchievements", a line on what it does, [Sign in], which
 * opens the sign-in popup. Signed in: two columns that scroll together. Left: Account (picture,
 * name, points), Achievements, Sign out; Play: Hardcore (locked, "Not approved yet"), Encore mode,
 * Spectator mode, Unofficial achievements; More: Screenshot on unlock, Save badges for offline,
 * Rich presence. Right: Pop-ups: Unlocks, Progress, Challenge badges, Leaderboards (locked, "Needs
 * Hardcore"), Game start summary, Pop-up place, Badge place, Pop-ups stay for; Sound: Unlock sound
 * (a picker that plays each as focus reaches it, and Your own sound, a file Joey64 keeps a copy
 * of), Volume (Left / Right in 10% steps, playing the sound at each). Sign out asks first only when unlocks are still unsent (the offline queue,
 * RaUnlockQueue): Stay signed in, or Sign out anyway, which drops them.
 */
@Composable
fun RaTab(onHints: (List<Hint>) -> Unit, modifier: Modifier = Modifier) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val account by platform.ports.achievements.account.collectAsStateWithLifecycle()
    var signingIn by remember { mutableStateOf(false) }
    val signedIn = account != null
    val landing = com.joeysretro.joey64.launcher.components.LocalFocusLanding.current
    // Signed in from the popup: it closes by itself. Signed in or out, the button or rows that had
    // focus are gone, so focus lands on the new screen's first stop (not the rail).
    // Only on a change, not when the tab opens (A8 2026-11-12: A on the tab dropped focus into the list).
    val wasSignedIn = remember { mutableStateOf(signedIn) }
    LaunchedEffect(signedIn) {
        if (signedIn) signingIn = false
        if (signedIn != wasSignedIn.value) { wasSignedIn.value = signedIn; landing?.arm() }
    }

    if (account == null) SignedOut(onHints, modifier) { signingIn = true }
    else SignedIn(account!!, onHints, modifier)

    if (signingIn) SignInPopup(onDismiss = { signingIn = false })
}

/** The tab's own hints after a row's: B Back. */
@Composable
private fun tabHints() = listOf(Hint("B", resString(Str.hint_back)))

@Composable
private fun SignedOut(onHints: (List<Hint>) -> Unit, modifier: Modifier, onSignIn: () -> Unit) {
    val c = JoeyTheme.colors
    val signedOutHints = listOf(Hint("A", resString(Str.hint_sign_in))) + tabHints()
    LaunchedEffect(Unit) { onHints(signedOutHints) }
    Column(modifier.fillMaxSize().padding(horizontal = 40.dp).padding(bottom = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(56.dp).background(c.chip, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            Icon(resPainter(Drawables.ic_trophy), contentDescription = null, tint = c.gold, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text(resString(Str.ra_sign_in_title), style = JoeyTheme.type.heading, color = c.text)
        Text(resString(Str.ra_signed_out_text),
            style = JoeyTheme.type.body, color = c.textDim, textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 520.dp).padding(top = 7.dp))
        Spacer(Modifier.height(20.dp))
        JoeyButton(resString(Str.ra_sign_in), primary = true, modifier = Modifier.initialFocus(), onClick = onSignIn)
    }
}

/**
 * Username, Password, Sign in. The keyboard's Enter on the password signs in. While signing in the
 * fields are dimmed, the button spins and B cancels. A refused password is cleared and focused,
 * with "Wrong username or password" under it.
 */
@Composable
private fun SignInPopup(onDismiss: () -> Unit) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val ra = platform.ports.achievements
    val c = JoeyTheme.colors
    val state by ra.signInState.collectAsStateWithLifecycle()
    var user by remember { mutableStateOf(ra.account.value?.user ?: "") }
    var password by remember { mutableStateOf("") }
    // Issue #16 (showpw mockup A): hidden each time the popup opens; Y on Password or a tap on the eye.
    var shown by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf("user") }
    val passwordFocus = remember { FocusRequester() }
    val busyFocus = remember { FocusRequester() }
    val busy = state == com.joeysretro.joey64.launcher.ports.Achievements.SignInState.Busy
    LaunchedEffect(Unit) { ra.clearSignInError() }
    fun submit() { if (!busy && user.isNotBlank() && password.isNotEmpty()) ra.signIn(user, password) }
    fun close() { ra.cancelSignIn(); onDismiss() }
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val keyboardUp = com.joeysretro.joey64.launcher.keyboard.LocalTextEntry.current?.keyboardUp?.value == true
    LaunchedEffect(state) {
        if (state == com.joeysretro.joey64.launcher.ports.Achievements.SignInState.Wrong) { password = ""; runCatching { passwordFocus.requestFocus() } }
    }
    // "Signing in…" is drawn only once the keyboard is down: the keyboard's Done signs in with it still up (TV audit
    // 2026-11-29: the request ran then, failed in the runCatching, and nothing was focused).
    LaunchedEffect(state, keyboardUp) {
        if (state == com.joeysretro.joey64.launcher.ports.Achievements.SignInState.Busy && !keyboardUp) { androidx.compose.runtime.withFrameNanos { }; runCatching { busyFocus.requestFocus() } }
    }

    JoeyDialog(
        onDismiss = ::close,
        hints = when {
            busy -> listOf(Hint("B", resString(Str.hint_cancel)))
            keyboardUp && focus == "password" -> listOf(Hint("⏎", resString(Str.hint_sign_in)), Hint("B", resString(Str.hint_cancel)))
            keyboardUp -> listOf(Hint("⏎", resString(Str.hint_next)), Hint("B", resString(Str.hint_cancel)))
            focus == "button" -> listOf(Hint("A", resString(Str.hint_sign_in)), Hint("B", resString(Str.hint_cancel)))
            focus == "password" -> listOf(Hint("A", resString(Str.hint_type)), Hint("Y", if (shown) resString(Str.hint_hide_password) else resString(Str.hint_show_password)), Hint("B", resString(Str.hint_cancel)))
            else -> listOf(Hint("A", resString(Str.hint_type)), Hint("B", resString(Str.hint_cancel)))
        },
        onPadButton = { k -> if (k == com.joeysretro.joey64.platform.PadKey.BUTTON_Y && focus == "password" && !busy && !keyboardUp) shown = !shown },
        width = 420.dp,
        riseWithKeyboard = true,
    ) {
        Column {
            PopupTitle(resString(Str.ra_sign_in_title))
          Column(Modifier.padding(horizontal = JoeyTheme.spacing.rowPadH)) {
            FieldLabel(resString(Str.ra_username))
            if (busy) StaticField(user)
            else ControllerTextField(user, { user = it; ra.clearSignInError() }, placeholder = "",
                modifier = (if (user.isEmpty()) Modifier.initialFocus() else Modifier).onFocusChanged { if (it.hasFocus) focus = "user" })
            FieldLabel(resString(Str.ra_password))
            if (busy) StaticField("•".repeat(password.length))
            else ControllerTextField(password, { password = it; ra.clearSignInError() }, placeholder = "", isPassword = true,
                showPassword = shown, onToggleShow = { shown = !shown },
                onSubmit = ::submit,
                modifier = Modifier.focusRequester(passwordFocus).then(if (user.isNotEmpty()) Modifier.initialFocus() else Modifier)
                    .onFocusChanged { if (it.hasFocus) focus = "password" })
            val problem = when (val s = state) {
                com.joeysretro.joey64.launcher.ports.Achievements.SignInState.Wrong -> resString(Str.ra_wrong_password)
                is com.joeysretro.joey64.launcher.ports.Achievements.SignInState.Failed -> s.message
                else -> null
            }
            if (problem != null) Row(Modifier.padding(start = 2.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(resPainter(Drawables.ic_alert), contentDescription = null, tint = c.error, modifier = Modifier.size(15.dp))
                Text(problem, style = JoeyTheme.type.note, color = c.error, modifier = Modifier.padding(start = 7.dp))
            }
            // Drawn with the keyboard up too (Fold 8, 2026-12-07: on a touch phone the button vanished with nothing
            // else to tap); only the busy row's focus request waits for the keyboard to go (the LaunchedEffect above).
            run {
                Row(Modifier.padding(top = 12.dp)) {
                    // The focus stop while signing in, so B still reaches the popup.
                    if (busy) Row(
                        Modifier.focusRequester(busyFocus).focusable()
                            .background(c.buttonPrimary, RoundedCornerShape(8.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = c.onButtonPrimary, strokeWidth = 2.dp)
                        Text(resString(Str.ra_signing_in), style = JoeyTheme.type.button, color = c.onButtonPrimary, modifier = Modifier.padding(start = 8.dp))
                    }
                    else JoeyButton(resString(Str.ra_sign_in), primary = true, modifier = Modifier.onFocusChanged { if (it.hasFocus) focus = "button" }, onClick = ::submit)
                }
                if (busy || problem != null) Text(resString(Str.ra_key_note),
                    style = JoeyTheme.type.small, color = c.textDim, modifier = Modifier.padding(start = 2.dp, top = 10.dp))
            }
          }
        }
    }
}

/**
 * The same sign-in popup over the paused game (a tap on the Sign-in expired pop-up). It closes by
 * itself once signed in; the game's achievements then load (the host's loginDone).
 */
@Composable
fun InGameSignIn(onDone: () -> Unit) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val account by platform.ports.achievements.account.collectAsStateWithLifecycle()
    LaunchedEffect(account) { if (account != null) onDone() }
    SignInPopup(onDismiss = onDone)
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

@Composable
private fun SignedIn(account: com.joeysretro.joey64.launcher.ports.Achievements.Account, onHints: (List<Hint>) -> Unit, modifier: Modifier) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val ra = platform.ports.achievements
    val caps = com.joeysretro.joey64.platform.LocalPlatformCaps.current
    val o = RaSettings.options(platform::kv).collectAsStateWithLifecycle().value ?: RaOptions()
    var focused by remember { mutableStateOf("ach") }
    var picker by remember { mutableStateOf<String?>(null) }
    var volumeFocused by remember { mutableStateOf(false) }
    fun set(change: (RaOptions) -> RaOptions) = RaSettings.update(platform::kv, change)
    // Offline unlocks: RAOfflineProxy running or not, and Joey64's waiting unlocks, kept current while the tab is open.
    val proxyRunning = ra.proxyHost.collectAsStateWithLifecycle().value != null
    // The running line is RAOfflineProxy's own provider's answer, asked again every 2 s (a killed proxy says nothing).
    val waiting by produceState(ra.unsentCount()) {
        while (true) { ra.recheckProxy(); value = ra.unsentCount(); kotlinx.coroutines.delay(2_000L) }
    }

    // Hardcore (approved part B mockup 2026-11-16, screen 1): a choice once RetroAchievements approves Joey64 (until
    // then debug builds with files/dev_hardcore), else locked "Not approved yet" as before.
    val hcAvailable = remember { ra.hardcoreAvailable }
    val backHints = tabHints()
    val changeHint = listOf(Hint("A", resString(Str.hint_change)))
    val hints = when (focused) {
        "lb" -> if (hcAvailable) changeHint + backHints else backHints
        "hc" -> if (hcAvailable) changeHint + backHints else backHints
        "out" -> listOf(Hint("A", resString(Str.hint_sign_out))) + backHints
        else -> changeHint + backHints
    }
    val words = com.joeysretro.joey64.launcher.text.rememberWords()
    val onText = resString(Str.common_on)
    val offText = resString(Str.common_off)

    @Composable
    fun Toggle(key: String, label: String, on: Boolean, first: Boolean = false, change: (RaOptions, Boolean) -> RaOptions) =
        JoeyRow(label, value = if (on) onText else offText, sideways = true,
            // Up from a column's top row goes to the tab row (2026-11-09, D-pad tabs; it was kept from the other column's).
            modifier = if (first) Modifier.initialFocus() else Modifier,
            onFocused = { if (it) focused = key }) { set { change(it, !on) } }

    // One list with the panel beside it (approved 2026-11-11). The pickers here (places, how long, sounds, offline
    // unlocks) have pictures or previews of their own, so A opens them; the panel shows what's set.
    val panel = com.joeysretro.joey64.launcher.components.rememberListPanel()
    val (title, text) = if (focused == "off") resString(Str.ra_row_offline) to
        OfflineRoute.describe(if (caps.raOfflineProxy) o.offlineBy else OfflineBy.Joey64, proxyRunning, waiting)
        else describe(words, focused, account, hcAvailable, hcAvailable && o.hardcore, o.popWarning)
    val seconds = resPlural(Plurals.ra_seconds, o.popSeconds, o.popSeconds)
    val now = when (focused) {
        "place" -> words.get(o.popPlace.label); "bplace" -> words.get(o.badgePlace.label); "dur" -> seconds
        "snd" -> words.get(o.unlockSound.label)
        "off" -> OfflineRoute.rowValue(if (caps.raOfflineProxy) o.offlineBy else OfflineBy.Joey64, proxyRunning, waiting); else -> null
    }
    val info = if (focused == "hc" && hcAvailable) com.joeysretro.joey64.launcher.components.PanelInfo(resString(Str.ra_row_hardcore), resString(Str.ra_hardcore_text),
        listOf(com.joeysretro.joey64.launcher.components.PanelChoice(onText, resString(Str.ra_hardcore_on_detail), on = o.hardcore),
            com.joeysretro.joey64.launcher.components.PanelChoice(offText, resString(Str.ra_hardcore_off_detail), on = !o.hardcore))) { i ->
        RaSettings.setHardcore(platform::kv, i == 0)
    } else com.joeysretro.joey64.launcher.components.PanelInfo(title, text, lines = listOfNotNull(now?.let { words.get(Str.ra_now) to it }))
    com.joeysretro.joey64.launcher.components.ListPanel(panel, info, hints, onHints, modifier) {
        run {
                SectionLabel(resString(Str.ra_section_account))
                AccountBlock(account)
                Toggle("ach", resString(Str.ra_row_achievements), o.achievements, first = true) { x, v -> x.copy(achievements = v) }
                JoeyRow(resString(Str.ra_row_offline), sideways = true,
                    value = if (caps.raOfflineProxy) OfflineRoute.rowValue(o.offlineBy, proxyRunning, waiting) + "  ›"
                        else OfflineRoute.rowValue(OfflineBy.Joey64, false, waiting),
                    onFocused = { if (it) focused = "off" }) { if (caps.raOfflineProxy) picker = "off" }
                JoeyRow(resString(Str.ra_row_sign_out), sideways = true, onFocused = { if (it) focused = "out" }) {
                    if (ra.unsentCount() > 0) picker = "out" else ra.signOut()
                }
                SectionLabel(resString(Str.ra_section_play))
                if (hcAvailable) JoeyRow(resString(Str.ra_row_hardcore), sideways = true, value = if (o.hardcore) onText else offText,
                    onFocused = { if (it) focused = "hc" }) { if (!panel.enter()) picker = "hc" }
                else JoeyRow(resString(Str.ra_row_hardcore), sideways = true, value = resString(Str.ra_not_approved_yet), enabled = false, lock = true, onFocused = { if (it) focused = "hc" })
                Toggle("enc", resString(Str.ra_row_encore), o.encore) { x, v -> x.copy(encore = v) }
                Toggle("spec", resString(Str.ra_row_spectator), o.spectator) { x, v -> x.copy(spectator = v) }
                Toggle("unof", resString(Str.ra_row_unofficial), o.unofficial) { x, v -> x.copy(unofficial = v) }
                SectionLabel(resString(Str.ra_section_more))
                Toggle("shot", resString(Str.ra_row_screenshot), o.screenshotOnUnlock) { x, v -> x.copy(screenshotOnUnlock = v) }
                Toggle("badge", resString(Str.ra_row_badges), o.saveBadges) { x, v -> x.copy(saveBadges = v) }
                // Always on in Hardcore (RetroAchievements' rule B5), as Overclock's "Normal in Hardcore"
                if (hcAvailable && o.hardcore) JoeyRow(resString(Str.ra_row_rich_presence), sideways = true, value = resString(Str.ra_always_on_in_hardcore), enabled = false, lock = true, onFocused = { if (it) focused = "rp" })
                else Toggle("rp", resString(Str.ra_row_rich_presence), o.richPresence) { x, v -> x.copy(richPresence = v) }
                SectionLabel(resString(Str.ra_section_popups))
                Toggle("pun", resString(Str.ra_row_unlocks), o.popUnlocks) { x, v -> x.copy(popUnlocks = v) }
                Toggle("ppr", resString(Str.ra_row_progress), o.popProgress) { x, v -> x.copy(popProgress = v) }
                Toggle("pch", resString(Str.ra_row_challenge), o.popChallenges) { x, v -> x.copy(popChallenges = v) }
                if (hcAvailable) Toggle("lb", resString(Str.ra_row_leaderboards), o.popLeaderboards) { x, v -> x.copy(popLeaderboards = v) }
                else JoeyRow(resString(Str.ra_row_leaderboards), sideways = true, value = resString(Str.ra_needs_hardcore), enabled = false, lock = true, onFocused = { if (it) focused = "lb" })
                Toggle("psum", resString(Str.ra_row_start_summary), o.popSummary) { x, v -> x.copy(popSummary = v) }
                Toggle("pwarn", resString(Str.ra_row_warning), o.popWarning) { x, v -> x.copy(popWarning = v) }
                JoeyRow(resString(Str.ra_row_popup_place), sideways = true, value = words.get(o.popPlace.label), onFocused = { if (it) focused = "place" }) { picker = "place" }
                JoeyRow(resString(Str.ra_row_badge_place), sideways = true, value = words.get(o.badgePlace.label), onFocused = { if (it) focused = "bplace" }) { picker = "bplace" }
                JoeyRow(resString(Str.ra_row_stay), sideways = true, value = seconds, onFocused = { if (it) focused = "dur" }) { picker = "dur" }
                SectionLabel(resString(Str.ra_section_sound))
                JoeyRow(resString(Str.ra_row_unlock_sound), sideways = true, value = words.get(o.unlockSound.label), onFocused = { if (it) focused = "snd" }) { picker = "snd" }
                StepRow(resString(Str.ra_row_volume), "${o.soundVolume}%", com.joeysretro.joey64.achievements.UNLOCK_VOLUME_STEPS, o.soundVolume, volumeFocused, first = false,
                    enabled = o.unlockSound != UnlockSoundChoice.None,
                    onFocused = { volumeFocused = it; if (it) focused = "vol" }) { v ->
                    set { it.copy(soundVolume = v) }
                    ra.playUnlockSound(o.unlockSound, v)
                }
        }
    }

    when (picker) {
        "place" -> PlacePicker(resString(Str.ra_row_popup_place), resString(Str.ra_popup_place_subtitle), o.popPlace, taken = o.badgePlace, takenBy = resString(Str.ra_taken_by_badges),
            onDismiss = { picker = null }) { spot -> set { it.copy(popPlace = spot) }; picker = null }
        "bplace" -> PlacePicker(resString(Str.ra_row_badge_place), resString(Str.ra_badge_place_subtitle), o.badgePlace, taken = o.popPlace, takenBy = resString(Str.ra_taken_by_popups),
            badges = true, onDismiss = { picker = null }) { spot -> set { it.copy(badgePlace = spot) }; picker = null }
        "dur" -> StayPicker(o.popSeconds, onDismiss = { picker = null }) { s -> set { it.copy(popSeconds = s) }; picker = null }
        "snd" -> SoundPicker(o.unlockSound, o.soundVolume, onDismiss = { ra.stopUnlockSound(); picker = null }) { s ->
            set { it.copy(unlockSound = s) }; picker = null
        }
        "hc" -> com.joeysretro.joey64.launcher.components.JoeyDialog(onDismiss = { picker = null },
            hints = listOf(Hint("A", resString(Str.hint_select)), Hint("B", resString(Str.hint_close)))) {
            // A narrow screen has no panel: the same two choices as a popup.
            androidx.compose.foundation.layout.Column {
                com.joeysretro.joey64.launcher.components.PopupTitle(resString(Str.ra_row_hardcore), resString(Str.ra_hardcore_text))
                for (on in listOf(true, false)) com.joeysretro.joey64.launcher.components.JoeyRow(if (on) onText else offText,
                    if (on == o.hardcore) Modifier.initialFocus() else Modifier,
                    detail = if (on) resString(Str.ra_hardcore_on_detail) else resString(Str.ra_hardcore_off_detail)) {
                    RaSettings.setHardcore(platform::kv, on); picker = null
                }
            }
        }
        "out" -> SignOutPrompt(ra.unsentCount(), onDismiss = { picker = null }) { picker = null; ra.signOut() }
        "off" -> OfflinePicker(o.offlineBy, proxyRunning, onDismiss = { picker = null }) { by -> set { it.copy(offlineBy = by) }; picker = null }
    }
}

/**
 * Offline unlocks (approved mockup 2026-11-08, scratchpad build_proxy2.py): Joey64 or RAOfflineProxy, one at
 * a time; RAOfflineProxy's line says whether it's running right now. Applies from the next game.
 */
@Composable
private fun OfflinePicker(current: OfflineBy, proxyRunning: Boolean, onDismiss: () -> Unit, onPick: (OfflineBy) -> Unit) {
    val c = JoeyTheme.colors
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_pick)), Hint("B", resString(Str.hint_close))), width = 520.dp) {
        Column {
            PopupTitle(resString(Str.ra_row_offline), resString(Str.ra_offline_subtitle))
            for (by in OfflineBy.entries) {
                val on = by == current
                JoeyRow(by.label,
                    modifier = if (on) Modifier.initialFocus() else Modifier,
                    detail = when (by) {
                        OfflineBy.Joey64 -> resString(Str.ra_offline_joey64)
                        OfflineBy.Proxy -> resString(Str.ra_offline_proxy)
                    },
                    value = if (by == OfflineBy.Proxy) (if (proxyRunning) resString(Str.ra_offline_running) else resString(Str.ra_offline_not_running)) else null,
                    trailing = { f ->
                        if (on) Icon(resPainter(Drawables.ic_tick), contentDescription = resString(Str.collection_chosen), tint = rowValueColor(c, f), modifier = Modifier.size(16.dp))
                    }) { onPick(by) }
            }
            PopupNote(resString(Str.ra_offline_note))
        }
    }
}

/**
 * Sign out while unlocks still wait to reach RetroAchievements (the offline queue): they belong to
 * this account, so signing out drops them. Staying is first.
 */
@Composable
private fun SignOutPrompt(count: Int, onDismiss: () -> Unit, onSignOut: () -> Unit) {
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_select)), Hint("B", resString(Str.hint_close))), width = 440.dp) {
        Column {
            PromptHeader(Drawables.ic_wifi_off, resPlural(Plurals.ra_unsent_title, count, count))
            PromptText(androidx.compose.ui.text.AnnotatedString(resPlural(Plurals.ra_unsent_text, count)))
            JoeyOption(resString(Str.ra_stay_signed_in), modifier = Modifier.initialFocus()) { onDismiss() }
            JoeyOption(resString(Str.ra_sign_out_anyway)) { onSignOut() }
        }
    }
}

private fun describe(words: Words, key: String, account: com.joeysretro.joey64.launcher.ports.Achievements.Account, lbOpen: Boolean, hardcore: Boolean = false, warningOn: Boolean = true): Pair<String, String> {
    fun w(id: StrId) = words.get(id)
    return when (key) {
        "ach" -> w(Str.ra_row_achievements) to w(Str.ra_help_achievements)
        "out" -> w(Str.ra_row_sign_out) to words.get(Str.ra_help_sign_out, account.display)
        "hc" -> w(Str.ra_row_hardcore) to w(Str.ra_help_hardcore_locked)
        "enc" -> w(Str.ra_row_encore) to w(Str.ra_help_encore)
        "spec" -> w(Str.ra_row_spectator) to w(Str.ra_help_spectator)
        "unof" -> w(Str.ra_row_unofficial) to w(Str.ra_help_unofficial)
        "shot" -> w(Str.ra_row_screenshot) to w(Str.ra_help_screenshot)
        "badge" -> w(Str.ra_row_badges) to w(Str.ra_help_badges)
        "rp" -> w(Str.ra_row_rich_presence) to w(if (hardcore) Str.ra_help_rich_presence_hardcore else Str.ra_help_rich_presence)
        "pun" -> w(Str.ra_row_unlocks) to w(Str.ra_help_unlocks)
        "ppr" -> w(Str.ra_row_progress) to w(Str.ra_help_progress)
        "pch" -> w(Str.ra_row_challenge) to w(Str.ra_help_challenge)
        "lb" -> w(Str.ra_row_leaderboards) to w(if (lbOpen) Str.ra_help_leaderboards else Str.ra_help_leaderboards_locked)
        "psum" -> w(Str.ra_row_start_summary) to w(Str.ra_help_start_summary)
        "pwarn" -> w(Str.ra_row_warning) to w(if (warningOn) Str.ra_help_warning_on else Str.ra_help_warning_off)
        "place" -> w(Str.ra_row_popup_place) to w(Str.ra_help_popup_place)
        "bplace" -> w(Str.ra_row_badge_place) to w(Str.ra_help_badge_place)
        "snd" -> w(Str.ra_row_unlock_sound) to w(Str.ra_help_unlock_sound)
        "vol" -> w(Str.ra_row_volume) to w(Str.ra_help_volume)
        else -> w(Str.ra_row_stay) to w(Str.ra_help_stay)
    }
}

/** The account's picture, name and points (points come when the server answers). */
@Composable
private fun AccountBlock(account: com.joeysretro.joey64.launcher.ports.Achievements.Account) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val c = JoeyTheme.colors
    val picture by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, account.avatar, account.avatar?.lastModified()) {
        value = account.avatar?.let { f -> withContext(Dispatchers.IO) { runCatching { platform.codec.decode(com.joeysretro.joey64.platform.ImageSource.OfFile(f)) }.getOrNull() } }
    }
    Row(Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        val shape = CircleShape
        if (picture != null) Image(picture!!, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp).clip(shape))
        else Box(Modifier.size(44.dp).background(Brush.linearGradient(listOf(PictureColors.avatarFrom, PictureColors.avatarTo)), shape))
        Column(Modifier.padding(start = 12.dp)) {
            Text(account.display, style = JoeyTheme.type.row.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = c.text)
            val n = NumberFormat.getIntegerInstance()
            if (account.score != null) Text(resString(Str.ra_points, n.format(account.score), n.format(account.softcore ?: 0)),
                style = JoeyTheme.type.small, color = c.textDim)
        }
    }
}

/** A popup choice with the tick on the one in use; [note] greys it out with a word on why (the badges' spot). */
@Composable
internal fun TickOption(label: String, on: Boolean, modifier: Modifier = Modifier, note: String? = null, onFocused: ((Boolean) -> Unit)? = null, onClick: () -> Unit) {
    val c = JoeyTheme.colors
    JoeyRow(label, modifier = modifier, enabled = note == null, onFocused = onFocused, trailing = { f ->
        if (note != null) Text(note, style = JoeyTheme.type.small, color = c.textFaint)
        else if (on) Icon(resPainter(Drawables.ic_tick), contentDescription = resString(Str.collection_chosen), tint = rowValueColor(c, f), modifier = Modifier.size(16.dp))
    }, onClick = onClick)
}

/**
 * Pop-up place / Badge place: the six spots, the other one's spot greyed ("Badges"), and a live
 * 16:9 preview with a 4:3 game showing where the focused choice puts it.
 */
@Composable
private fun PlacePicker(
    title: String, subtitle: String, current: PopupSpot, taken: PopupSpot, takenBy: String,
    badges: Boolean = false, onDismiss: () -> Unit, onPick: (PopupSpot) -> Unit,
) {
    var shown by remember { mutableStateOf(current) }
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_pick)), Hint("B", resString(Str.hint_close))), width = 600.dp) {
        Column {
            PopupTitle(title, subtitle)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.width(230.dp)) {
                    for (spot in PopupSpot.entries) {
                        TickOption(resString(spot.label), spot == current, note = if (spot == taken) takenBy else null,
                            modifier = if (spot == current) Modifier.initialFocus() else Modifier,
                            onFocused = { if (it) shown = spot }) { onPick(spot) }
                    }
                }
                Column(Modifier.weight(1f)) {
                    PlacePreview(if (badges) taken else shown, if (badges) shown else taken)
                    PopupNote(resString(Str.ra_place_note))
                }
            }
        }
    }
}

@Composable
private fun PlacePreview(popup: PopupSpot, badges: PopupSpot) {
    val c = JoeyTheme.colors
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(PictureColors.screen, RoundedCornerShape(4.dp)).border(1.dp, c.border, RoundedCornerShape(4.dp))) {
        // The 4:3 game in the middle.
        Box(Modifier.fillMaxHeight().aspectRatio(4f / 3f).align(Alignment.Center)
            .background(Brush.verticalGradient(listOf(PictureColors.gameSky, PictureColors.gameGround))))
        Box(Modifier.align(popup.alignment()).padding(6.dp).width(64.dp).height(16.dp)
            .background(c.surface, RoundedCornerShape(3.dp)).border(1.dp, c.gold, RoundedCornerShape(3.dp)))
        Row(Modifier.align(badges.alignment()).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.size(11.dp).background(PictureColors.badgeBlue, RoundedCornerShape(2.dp)))
            Box(Modifier.size(11.dp).background(PictureColors.badgeGreen, RoundedCornerShape(2.dp)))
        }
    }
}

private fun PopupSpot.alignment(): Alignment = when (this) {
    PopupSpot.TopLeft -> Alignment.TopStart
    PopupSpot.TopMiddle -> Alignment.TopCenter
    PopupSpot.TopRight -> Alignment.TopEnd
    PopupSpot.BottomLeft -> Alignment.BottomStart
    PopupSpot.BottomMiddle -> Alignment.BottomCenter
    PopupSpot.BottomRight -> Alignment.BottomEnd
}

@Composable
private fun StayPicker(current: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_pick)), Hint("B", resString(Str.hint_close)))) {
        Column {
            PopupTitle(resString(Str.ra_row_stay), resString(Str.ra_stay_subtitle))
            for (s in RaOptions.STAY_SECONDS) {
                TickOption(resPlural(Plurals.ra_seconds, s, s), s == current, modifier = if (s == current) Modifier.initialFocus() else Modifier) { onPick(s) }
            }
            PopupNote(resString(Str.ra_stay_note))
        }
    }
}

/**
 * Unlock sound: None, Joey64's three, Your own sound ›. Each plays as focus moves to it (not the
 * one focused when it opens). Your own sound opens Android's file picker; a file that goes in is
 * picked and played, one that doesn't says why under the list.
 */
@Composable
private fun SoundPicker(current: UnlockSoundChoice, volume: Int, onDismiss: () -> Unit, onPick: (UnlockSoundChoice) -> Unit) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val ra = platform.ports.achievements
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf(false) }
    val files = com.joeysretro.joey64.launcher.files.rememberFilePicker(
        com.joeysretro.joey64.launcher.files.FileFilter(
            listOf("audio/wav", "audio/x-wav", "audio/ogg", "audio/mpeg", "audio/*"),
            setOf("ogg", "mp3", "wav", "flac"))) { ref ->
        val uri = ref?.value ?: return@rememberFilePicker
        scope.launch {
            val err = withContext(Dispatchers.IO) { ra.importOwnUnlockSound(uri) }
            problem = err
            if (err == null) { ra.playUnlockSound(UnlockSoundChoice.Own, volume); onPick(UnlockSoundChoice.Own) }
        }
    }
    fun focusedOn(s: UnlockSoundChoice, has: Boolean) {
        if (!has) return
        if (!opened) { opened = true; return }
        if (s != UnlockSoundChoice.Own || ra.hasOwnUnlockSound()) ra.playUnlockSound(s, volume) else ra.stopUnlockSound()
    }
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_pick)), Hint("B", resString(Str.hint_close)))) {
        Column {
            PopupTitle(resString(Str.ra_row_unlock_sound), resString(Str.ra_sound_subtitle))
            for (s in UnlockSoundChoice.entries) {
                val own = s == UnlockSoundChoice.Own
                TickOption(if (own) resString(Str.ra_sound_own) else resString(s.label), s == current,
                    modifier = if (s == current) Modifier.initialFocus() else Modifier,
                    onFocused = { focusedOn(s, it) }) {
                    if (own) files.launch()
                    else onPick(s)
                }
            }
            problem?.let { msg ->
                Row(Modifier.padding(start = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(resPainter(Drawables.ic_alert), contentDescription = null, tint = JoeyTheme.colors.error, modifier = Modifier.size(15.dp))
                    Text(msg, style = JoeyTheme.type.note, color = JoeyTheme.colors.error, modifier = Modifier.padding(start = 7.dp))
                }
            }
            PopupNote(resString(Str.ra_sound_note))
        }
    }
}
