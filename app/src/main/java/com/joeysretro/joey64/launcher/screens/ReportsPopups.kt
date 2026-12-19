package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.Str
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyOption
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.PopupDivider
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.PromptText
import com.joeysretro.joey64.launcher.components.initialFocus
import androidx.compose.ui.res.stringResource
import com.joeysretro.joey64.launcher.text.Words

/*
 * Reports (approved reports mockup, version A, 2026-11-08): Settings › About › Send reports
 * (screens 1, 2 and 4) and the question asked once over the library (screen 5).
 */

/** Screen 4: every field a report holds, and what never goes (server/reports/README.md). */
@Composable
fun WhatsSentPopup(onDismiss: () -> Unit) {
    val words = com.joeysretro.joey64.launcher.text.rememberWords()
    TextBoxPopup(stringResource(Str.reports_whats_sent_title), null, whatsSent(words, com.joeysretro.joey64.BuildConfig.VERSION_NAME), onDismiss)
}

/** What's sent, and in a testing build (ReportSender sends every session's log there) the line that says so. */
internal fun whatsSent(words: Words, version: String): String =
    words.get(Str.reports_whats_sent_1) +
        (if (com.joeysretro.joey64.launcher.update.Releases.isTesting(version)) words.get(Str.reports_whats_sent_testing) else "") +
        words.get(Str.reports_whats_sent_2)

/** Screen 2: Off or On, Send now, What's sent, Report ID (shown, A copies it) and Make a new ID. */
@Composable
fun SendReportsPopup(on: Boolean, onDismiss: () -> Unit, onSet: (Boolean) -> Unit, onResetId: () -> Unit) {
    var whatsSent by remember { mutableStateOf(false) }
    // B on What's sent comes back to its row (A8 2026-11-12; it landed on On).
    var fromSent by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    if (whatsSent) { WhatsSentPopup { whatsSent = false; fromSent = true }; return }
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", stringResource(Str.hint_select)), Hint("B", stringResource(Str.hint_close))), width = 470.dp) {
        Column {
            PopupTitle(stringResource(Str.reports_title), stringResource(Str.reports_subtitle))
            JoeyRow(stringResource(Str.common_off), Modifier.initialFocus(!fromSent && !on), detail = stringResource(Str.reports_off_detail),
                trailing = if (!on) { _ -> PickerTick() } else null) { onSet(false) }
            JoeyRow(stringResource(Str.common_on), Modifier.initialFocus(!fromSent && on), detail = stringResource(Str.reports_on_detail),
                trailing = if (on) { _ -> PickerTick() } else null) { onSet(true) }
            // Send now (approved feedback1 screen 7): what's waiting goes at once, even if a report already went today.
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            var result by remember { mutableStateOf<String?>(null) }
            var sentAt by remember { mutableStateOf(com.joeysretro.joey64.reports.ReportPrefs.lastSentAt(ctx)) }
            val sentDay = remember(sentAt) { com.joeysretro.joey64.reports.ReportPrefs.sentDayLabel(com.joeysretro.joey64.reports.ReportPrefs.lastSentDay(ctx)) }
            // The day limit's second half goes on the grey line: the value is one line of 220 dp at most (the Duo cut
            // "Sent enough for today · the rest go tomorrow" at "the rest g…").
            var resultLine by remember { mutableStateOf<String?>(null) }
            val sending = stringResource(Str.reports_sending)
            val words = com.joeysretro.joey64.launcher.text.rememberWords()
            androidx.compose.runtime.LaunchedEffect(result) { if (result != null && result != sending) { kotlinx.coroutines.delay(4_000L); result = null; resultLine = null } }
            JoeyRow(stringResource(Str.reports_send_now), enabled = on, value = result,
                detail = if (!on) stringResource(Str.reports_turn_on_first) else resultLine ?: if (sentAt == 0L) sentDay?.let { stringResource(Str.reports_last_sent, it) } ?: stringResource(Str.reports_nothing_sent_yet)
                    else stringResource(Str.reports_last_sent, com.joeysretro.joey64.launcher.ingame.SlotDates.withTime(words, sentAt, System.currentTimeMillis())
                        .replaceFirstChar { it.lowercase() })) {
                if (on && result != sending) {
                    result = sending
                    scope.launch {
                        val out = com.joeysretro.joey64.reports.ReportSender.maybeSend(ctx, force = true)
                        sentAt = com.joeysretro.joey64.reports.ReportPrefs.lastSentAt(ctx)
                        resultLine = when (out) {
                            com.joeysretro.joey64.reports.ReportSender.Outcome.DayLimit -> words.get(Str.reports_rest_tomorrow)
                            com.joeysretro.joey64.reports.ReportSender.Outcome.SlowDown -> words.get(Str.reports_try_in_a_minute)
                            else -> null
                        }
                        result = when (out) {
                            com.joeysretro.joey64.reports.ReportSender.Outcome.Sent -> words.get(Str.reports_sent)
                            com.joeysretro.joey64.reports.ReportSender.Outcome.NothingToSend -> words.get(Str.reports_nothing_to_send)
                            com.joeysretro.joey64.reports.ReportSender.Outcome.Failed -> words.get(Str.reports_no_internet)
                            // 2026-11-17
                            com.joeysretro.joey64.reports.ReportSender.Outcome.DayLimit -> words.get(Str.reports_day_limit)
                            // The per-minute 429 (2026-11-17).
                            com.joeysretro.joey64.reports.ReportSender.Outcome.SlowDown -> words.get(Str.reports_too_often)
                            null -> words.get(Str.reports_already_sending)
                        }
                    }
                }
            }
            PopupDivider()
            JoeyOption(stringResource(Str.reports_whats_sent_title), Modifier.initialFocus(fromSent), value = "›") { whatsSent = true }
            // Report ID (approved reportid mockup 2026-12-07): the ID itself, A copies it
            // ("Copied" for 3 s, as About's Copy device info); Make a new ID is the old Reset.
            var shown by remember { mutableStateOf(com.joeysretro.joey64.reports.ReportPrefs.shownId(ctx)) }
            var copied by remember { mutableStateOf(false) }
            androidx.compose.runtime.LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(3_000L); copied = false } }
            JoeyRow(stringResource(Str.reports_report_id), value = if (copied) stringResource(Str.about_copied) else shown,
                detail = stringResource(Str.reports_id_line)) {
                val clip = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clip.setPrimaryClip(android.content.ClipData.newPlainText(words.get(Str.reports_report_id), shown))
                copied = true
            }
            JoeyRow(stringResource(Str.reports_make_new_id), value = if (reset) stringResource(Str.reports_new_id_made) else "›",
                detail = stringResource(Str.reports_make_new_id_line)) {
                onResetId(); reset = true; copied = false
                shown = com.joeysretro.joey64.reports.ReportPrefs.shownId(ctx)
            }
        }
    }
}

/** Screen 5: asked once, when the library first shows (2026-11-11); focus on No thanks, B is No thanks. */
@Composable
fun AskReportsPopup(onAnswer: (Boolean) -> Unit) {
    var whatsSent by remember { mutableStateOf(false) }
    var fromSent by remember { mutableStateOf(false) }
    if (whatsSent) { WhatsSentPopup { whatsSent = false; fromSent = true }; return }
    JoeyDialog(onDismiss = { onAnswer(false) }, hints = listOf(Hint("A", stringResource(Str.hint_select)), Hint("B", stringResource(Str.hint_no_thanks))), width = 470.dp) {
        Column {
            PopupTitle(stringResource(Str.reports_ask_title))
            PromptText(AnnotatedString(stringResource(Str.reports_ask_text)))
            JoeyOption(stringResource(Str.reports_title)) { onAnswer(true) }
            JoeyOption(stringResource(Str.reports_no_thanks), modifier = Modifier.initialFocus(!fromSent)) { onAnswer(false) }
            PopupDivider()
            JoeyOption(stringResource(Str.reports_whats_sent_title), Modifier.initialFocus(fromSent), value = "›") { whatsSent = true }
        }
    }
}
