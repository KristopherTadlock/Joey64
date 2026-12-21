package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.Str
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.SectionLabel
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import kotlinx.coroutines.launch
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.launcher.ports.OssEntry

/** An entry's text: its files one after the other, line endings made plain. */
fun ossText(platform: com.joeysretro.joey64.launcher.host.JoeyPlatform, entry: OssEntry): String =
    entry.files.joinToString("\n\n\n") { f ->
        try { platform.assets.open("licenses/$f")!!.bufferedReader().use { it.readText() }.replace("\r\n", "\n").replace("\t", "    ").trimEnd() }
        catch (e: Exception) { platform.words.get(Str.licences_missing, f) }
    }

/** The list popup: Emulator on the left, App and Data on the right; A opens an entry's text. */
@Composable
fun OssListPopup(onDismiss: () -> Unit) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val entries = platform.licences
    var reading by remember { mutableStateOf<OssEntry?>(null) }
    // The text takes the list's place (one card at a time, F2) and B comes back to the entry read (A8 2026-11-12:
    // it opened over the list, and B landed on the first entry).
    var lastRead by remember { mutableStateOf<OssEntry?>(null) }
    reading?.let { LicenceTextPopup(it) { lastRead = it; reading = null }; return }
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_read_licence)), Hint("D-pad", resString(Str.hint_move)), Hint("B", resString(Str.hint_close))), width = 600.dp) {
        Column {
            PopupTitle(resString(Str.licences_title), resString(Str.licences_subtitle))
            val groups = entries.groupBy { it.group }
            @Composable
            fun group(g: String) {
                SectionLabel(resString(when (g) { "Emulator" -> Str.licences_group_emulator; "App" -> Str.licences_group_app; else -> Str.licences_group_data }))
                for (e in groups[g].orEmpty()) {
                    JoeyRow(e.name, Modifier.initialFocus(e === (lastRead ?: entries.firstOrNull())), value = e.licence, detail = e.note?.let { resString(it) },
                        sideways = true) { reading = e }
                }
            }
            com.joeysretro.joey64.launcher.components.TwoColumns(Modifier.heightIn(max = 330.dp).weight(1f, fill = false), gap = 16.dp,
                left = { group("Emulator") }) { group("App"); group("Data") }
        }
    }
}

/** One licence: the notice and licence text in a box the D-pad scrolls (approved mockup). */
@Composable
fun LicenceTextPopup(entry: OssEntry, onDismiss: () -> Unit) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val text = remember(entry) { ossText(platform, entry) }
    TextBoxPopup(entry.name, resString(Str.licences_text_subtitle, entry.licenceLong, entry.url), text, onDismiss)
}
