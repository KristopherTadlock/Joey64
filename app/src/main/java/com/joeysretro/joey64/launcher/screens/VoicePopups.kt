package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.text.resString
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joeysretro.joey64.launcher.LibraryModel
import com.joeysretro.joey64.launcher.LibraryModel.NeedsVoice.Phase
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyOption
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.theme.JoeyTheme

/**
 * Hey You, Pikachu!'s speech model (approved vrudl mockup 2026-12-01), over the library and
 * Search like the BIOS and cartridge cards: 1 "Talk to Pikachu" (Download and play · 40 MB, Play without voice; B back to
 * the library), 2 the download (a bar, "18 of 40 MB", Cancel or B; what came is kept), 5 "Couldn't download the speech
 * model" (Try again carries on, Play without voice). Card 3 is Android's own microphone question, card 4 the in-game
 * "Microphone off" pop-up (MainActivity).
 */
/** The download card's bar: "English speech model", "18 of 40 MB" (also Options › Speech model's, SpeechModelPopup). */
@Composable
internal fun VoiceProgress(m: com.joeysretro.joey64.launcher.ports.Voice.Model, done: Long) {
    Column(Modifier.padding(horizontal = JoeyTheme.spacing.rowPadH).padding(bottom = 10.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            Text(resString(Str.speech_bar_name, resString(m.label)), style = JoeyTheme.type.note, color = JoeyTheme.colors.text,
                modifier = Modifier.weight(1f))
            Text(resString(Str.speech_bar_of, done / 1_000_000, m.mb), style = JoeyTheme.type.note, color = JoeyTheme.colors.textSecondary)
        }
        val f = if (m.bytes > 0) (done.toFloat() / m.bytes).coerceIn(0f, 1f) else 0f
        Box(Modifier.fillMaxWidth().height(4.dp).background(JoeyTheme.colors.chip, RoundedCornerShape(2.dp))) {
            Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(JoeyTheme.colors.value, RoundedCornerShape(2.dp)))
        }
    }
}

@Composable
internal fun NeedsVoicePopup(model: LibraryModel, start: (com.joeysretro.joey64.launcher.library.GameStart) -> Unit) {
    val ask = model.needsVoice.collectAsStateWithLifecycle().value ?: return
    val m = ask.model
    // Densha de Go! 64 (issue #18) has the same cards, said for the game instead of Pikachu.
    val pikachu = ask.game.headerId?.let { it.length == 4 && it.substring(1, 3) == "PG" } == true
    val title = resString(if (pikachu) Str.voice_talk_pikachu else Str.voice_talk_game)
    val hints = if (ask.phase == Phase.Downloading) listOf(Hint("A", resString(Str.hint_cancel)), Hint("B", resString(Str.hint_cancel)))
        else listOf(Hint("A", resString(Str.hint_select)), Hint("B", resString(Str.hint_back)))
    JoeyDialog(onDismiss = { model.voiceCancelled() }, hints = hints, width = 460.dp) {
        // Built again when the card changes, so focus starts on its first option.
        key(ask.phase) { Column {
            LandAgain()
            when (ask.phase) {
                Phase.Ask -> {
                    // The game's name: "Hey You, Pikachu!" (a title, as the box has it) or the library's.
                    PopupTitle(title, resString(Str.voice_ask_text, if (pikachu) "Hey You, Pikachu!" else ask.game.title, resString(m.withArticle), m.mb))
                    // Audit 0.2.12 app 4 (2026-12-01): no "remove it in the game's options ›
                    // Speech model" line (the row is built since 2026-12-06, spoff mockup; the card wasn't redrawn).
                    JoeyOption(resString(Str.voice_download_and_play, m.mb), modifier = Modifier.initialFocus()) { model.voiceDownload(start) }
                    JoeyOption(resString(Str.voice_play_without)) { model.voiceSkipped(start) }
                }
                Phase.Downloading -> {
                    PopupTitle(title, resString(Str.voice_downloading, resString(m.label)))
                    VoiceProgress(m, ask.done)
                    JoeyOption(resString(Str.speech_cancel), modifier = Modifier.initialFocus()) { model.voiceCancelled() }
                }
                Phase.Failed -> {
                    PopupTitle(resString(Str.speech_failed_title), ask.why ?: resString(Str.speech_no_net))
                    JoeyOption(resString(Str.speech_try_again), modifier = Modifier.initialFocus()) { model.voiceDownload(start) }
                    JoeyOption(resString(Str.voice_play_without)) { model.voiceSkipped(start) }
                }
            }
        } }
    }
}
