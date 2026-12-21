package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.Str
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.controls.AskWhen
import com.joeysretro.joey64.controls.BuiltInTaken
import com.joeysretro.joey64.controls.ConnectSettings
import com.joeysretro.joey64.controls.ControlsStore
import com.joeysretro.joey64.controls.NewPadCard
import com.joeysretro.joey64.controls.NewPads
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.SectionLabel
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.padEvent

/**
 * The new controller card (approved newpad3 mockup 2026-11-17, joey64-notes docs/img/newpad3.png, "Approve as drawn"),
 * in the launcher and over the paused game: Players 1-4 with who has each and what a pick does, the focused one first,
 * Not now, and Controls › Connecting's two rows at the foot, changed with ◀ ▶ (saved for the device at once; the rows
 * above follow). B is Not now.
 */
@Composable
fun NewControllerCard(card: NewPadCard, onSettings: (ConnectSettings) -> Unit, inGame: Boolean = true, onPick: (Int) -> Unit) {
    var settings by remember { mutableStateOf(card.settings) }
    val view = remember(settings) { NewPadCard(card.set, card.pad, card.seen, card.layout, settings) }
    fun change(s: ConnectSettings) { settings = s; onSettings(s) }
    JoeyDialog(onDismiss = { onPick(-1) }, hints = listOf(Hint("A", resString(Str.hint_select)), Hint("◀▶", resString(Str.hint_change)), Hint("B", resString(Str.hint_not_now))), width = 540.dp) {
        Column {
            val cardWords = com.joeysretro.joey64.launcher.text.rememberWords()
            PopupTitle(view.title(cardWords), if (card.seen) resString(Str.newpad_seen_subtitle)
                else card.layout?.let { resString(Str.newpad_known_subtitle, it) } ?: resString(Str.newpad_by_position_subtitle))
            val c = JoeyTheme.colors
            view.rows(cardWords).forEachIndexed { i, r ->
                JoeyRow(r.label, if (i == 0) Modifier.initialFocus() else Modifier, detail = r.detail,
                    trailing = { _ -> Text(r.who, style = JoeyTheme.type.note, color = c.textDim) }) { onPick(r.player) }
            }
            JoeyRow(resString(Str.newpad_not_now), detail = view.notNowDetail(cardWords, inGame)) { onPick(-1) }
            SectionLabel(resString(Str.newpad_section_every))
            CycleRow(resString(Str.newpad_row_when), null, com.joeysretro.joey64.launcher.text.resString(settings.ask.label)) { step ->
                change(settings.copy(ask = AskWhen.entries[(settings.ask.ordinal + step + AskWhen.entries.size) % AskWhen.entries.size]))
            }
            CycleRow(resString(Str.newpad_row_built_in), resString(Str.newpad_row_built_in_detail), com.joeysretro.joey64.launcher.text.resString(settings.builtIn.label)) { step ->
                change(settings.copy(builtIn = BuiltInTaken.entries[(settings.builtIn.ordinal + step + BuiltInTaken.entries.size) % BuiltInTaken.entries.size]))
            }
        }
    }
}

/** A row whose value ◀ ▶ step through (A steps forward). */
@Composable
private fun CycleRow(label: String, detail: String?, value: String, onStep: (Int) -> Unit) {
    JoeyRow(label, Modifier.onPreviewKeyEvent { e ->
        val n = e.padEvent()
        val step = when (n.code) { PadKey.DPAD_LEFT -> -1; PadKey.DPAD_RIGHT -> 1; else -> 0 }
        if (step == 0) return@onPreviewKeyEvent false
        if (n.down) onStep(step)
        true
    }, value = "◀ $value ▶", detail = detail, sideways = true) { onStep(1) }
}

/**
 * The launcher's side (approved newpad3 mockup, screens 3, 5 and 6): a controller that connects while the launcher is up,
 * or one never seen that was already connected when it opened, gets the card, one at a time, once no other card is open.
 * Not while [enabled] is false (first run, the Controls page or Game settings: their editor holds All games and would
 * write over the answer).
 */
@Composable
internal fun NewControllerHost(enabled: Boolean) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val store = remember { ControlsStore(java.io.File(platform.dirs.files, "controls")) }
    val cardsOpen = com.joeysretro.joey64.launcher.components.LocalPopupHost.current?.openCount ?: 0
    // Device ids waiting, with whether each connected while the launcher was up.
    var queue by remember { mutableStateOf(listOf<Pair<Int, Boolean>>()) }
    var shown by remember { mutableStateOf<Pair<Int, NewPadCard>?>(null) }
    fun offer(id: Int, event: Boolean) {
        if (queue.none { it.first == id } && shown?.first != id) queue = queue + (id to event)
    }
    DisposableEffect(platform) {
        // Item 8: item 5's connected-pads feed, not an InputManager listener of its own.
        // Not while a game is up (the launcher stays under it in this process): the game's own
        // card asks, and this one asked again over the library on the way back (settings audit
        // round 2, P4).
        val listener = object : com.joeysretro.joey64.controls.ConnectedPads.Listener {
            override fun added(info: com.joeysretro.joey64.controls.PadInfo) {
                if (!platform.ports.video.gameRunning) offer(info.id, true)
            }
            override fun removed(info: com.joeysretro.joey64.controls.PadInfo) {
                queue = queue.filter { it.first != info.id }
                if (shown?.first == info.id) shown = null
            }
            override fun changed(info: com.joeysretro.joey64.controls.PadInfo) {}
        }
        platform.connectedPads.addListener(listener)
        for (info in platform.connectedPads.devices.value) offer(info.id, false)
        onDispose { platform.connectedPads.removeListener(listener) }
    }
    LaunchedEffect(queue, cardsOpen, enabled, shown) {
        if (shown != null || !enabled || cardsOpen > 0) return@LaunchedEffect
        while (queue.isNotEmpty()) {
            val (id, event) = queue.first()
            // A controller that just connected settles first: AYN's input service adds a short-lived copy of it (another
            // descriptor, gone ~80 ms later) before the one that stays, and that copy got a "New controller" card
            // (Odin 3 Portal, 2026-11-26). Its removal takes it off the queue and restarts this.
            if (event) kotlinx.coroutines.delay(NewPads.SETTLE_MS)
            queue = queue.drop(1)
            val d = platform.connectedPads.byId(id) ?: continue
            val card = NewPads.cardFor(platform.padRules, d, event,
                seen = store.padSeen(d.identity), settings = store.connecting(), all = store.all(),
                builtInPresent = platform.padRules.builtIn() != null) ?: continue
            JLog.i(TAG, "controls: ${card.logTitle}, asking which player (focus Player ${card.focus + 1})")
            shown = id to card
            break
        }
    }
    val (id, card) = shown ?: return
    androidx.compose.runtime.key(id) {
        NewControllerCard(card, { store.saveConnecting(it) }, inGame = false) { p ->
            val answer = NewPads.answer(platform.padRules, card, platform.connectedPads.byId(id), p, store.connecting())
            answer.markSeen?.let { store.markPadSeen(it) }
            answer.set?.let { store.saveAll(it) }
            JLog.i(TAG, "controls: ${card.pad.name} " + if (p < 0) "not now" else "is player ${p + 1}")
            shown = null
        }
    }
}

private const val TAG = "Joey64Controls"
