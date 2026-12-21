package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.Plurals
import com.joeysretro.joey64.Str
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.launcher.components.ControllerTextField
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.PopupRows
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import com.joeysretro.joey64.launcher.text.resPlural
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.launcher.text.rememberWords

/**
 * Search settings (approved setsearch mockup 2026-12-06, screens 2-4): Y on a Settings tab opens it typing at once.
 * Results as you type, each with its tab and section and its value now, the matched words lit; a match in a choice's
 * name shows that choice. Down (or the keyboard's Done) moves into the results, Up from the first is the field again;
 * on a result A goes there ([onPick]), Y is back to typing, B closes.
 *
 * [gameSave]: a game's Settings: only rows a game can have its own of, and its own values. [otherTabs]: Settings with a
 * game on its chip, where the tabs with no chip (Appearance, Saves...) are still searched.
 */
@Composable
fun SettingsSearchPopup(onDismiss: () -> Unit, gameSave: String? = null, otherTabs: Boolean = false, onPick: (SearchRow) -> Unit) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    var query by remember { mutableStateOf("") }
    // Y on a result: a fresh field that starts typing again (as the Library's Search does).
    var edit by remember { mutableIntStateOf(0) }
    var onResult by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val firstResult = remember { FocusRequester() }
    // The values as they are now, read once as it opens.
    val values = remember {
        val video = com.joeysretro.joey64.video.VideoStore(java.io.File(platform.dirs.files, "video")).let { s ->
            com.joeysretro.joey64.video.VideoSettings.resolve(s.all(), gameSave?.let { s.game(it) }) }
        val emu = com.joeysretro.joey64.emulation.EmuStore(java.io.File(platform.dirs.files, "emulation"), java.io.File(platform.dirs.files, "video")).let { s ->
            com.joeysretro.joey64.emulation.EmuSettings.resolve(s.all(), gameSave?.let { s.game(it) }) }
        val audio = com.joeysretro.joey64.audio.AudioStore(java.io.File(platform.dirs.files, "audio")).let { s ->
            com.joeysretro.joey64.audio.AudioSettings.resolve(s.all(), gameSave?.let { s.game(it) }) }
        Triple(video, emu, audio)
    }
    val words = rememberWords()
    val caps = com.joeysretro.joey64.platform.LocalPlatformCaps.current
    val rows = remember(words, caps) { SettingsSearch.rows(words, caps, platform.language) }
    val hints = if (onResult) listOf(Hint("A", resString(Str.hint_go_there)), Hint("Y", resString(Str.hint_edit_search), search = true), Hint("B", resString(Str.hint_close)))
        else listOf(Hint("A", resString(Str.hint_type)), Hint("▼", resString(Str.hint_results)), Hint("B", resString(Str.hint_close)))
    val c = JoeyTheme.colors
    JoeyDialog(onDismiss = onDismiss, hints = hints, width = 560.dp, atTop = true,
        onPadButton = { code -> if (code == com.joeysretro.joey64.platform.PadKey.BUTTON_Y && onResult) { onResult = false; edit++ } }) {
        // The results are worked out here, inside the popup's own window, from the same query the field shows. Worked
        // out outside, they reached this window a frame after the field's text did, so each letter showed the last
        // letter's results first, the lit part jumping, and a first letter "No settings match" for a frame
        // (2026-12-06; RG477M recording).
        val hits = remember(query, rows) { SettingsSearch.search(query, rows, gameOnly = gameSave != null, otherTabs = otherTabs) }
        if (hits.isEmpty() && onResult) androidx.compose.runtime.SideEffect { onResult = false }
        Column {
            PopupTitle(resString(Str.settings_search_title))
            key(edit) {
                ControllerTextField(query, { query = it }, resString(Str.settings_search_field),
                    Modifier.focusRequester(field).onFocusChanged { if (it.hasFocus) onResult = false }
                        .focusProperties { if (hits.isNotEmpty()) down = firstResult }
                        .padding(horizontal = JoeyTheme.spacing.rowPadH),
                    startTyping = true,
                    onDone = { hits.isNotEmpty() && runCatching { firstResult.requestFocus() }.isSuccess })
            }
            if (query.isNotBlank()) {
                Text(if (hits.isEmpty()) resString(Str.settings_search_no_match) else resPlural(Plurals.settings_search_count, hits.size, hits.size),
                    style = JoeyTheme.type.small, color = c.textDim,
                    modifier = Modifier.padding(horizontal = JoeyTheme.spacing.rowPadH + 4.dp).padding(top = 8.dp, bottom = 2.dp))
            }
            if (hits.isNotEmpty()) PopupRows {
                hits.forEachIndexed { i, h ->
                    val place = SettingsSearch.place(words, h.row)
                    // A match in one of the row's other names ([SearchRow.also]) shows that name, without "choice".
                    val detail = when {
                        h.choice == null -> place
                        h.choice in h.row.also -> words.get(Str.settings_search_also_detail, place, h.choice)
                        else -> words.get(Str.settings_search_choice_detail, place, h.choice)
                    }
                    val detailMatch = h.choiceMatch?.let { r -> val at = detail.lastIndexOf(h.choice!!); (r.first + at)..(r.last + at) }
                    JoeyRow(h.row.label,
                        (if (i == 0) Modifier.focusRequester(firstResult).focusProperties { up = field } else Modifier),
                        value = SettingsSearch.value(h.row, values.first, values.second, values.third),
                        detail = detail, labelMatch = h.labelMatch, detailMatch = detailMatch,
                        onFocused = { if (it) onResult = true }) { onPick(h.row) }
                }
            }
        }
    }
}
