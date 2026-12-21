package com.joeysretro.joey64.launcher.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.Plurals
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.controls.PlayerSetup
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.PageChip
import com.joeysretro.joey64.launcher.components.PageHeader
import com.joeysretro.joey64.launcher.components.SectionLabel
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.text.Words
import com.joeysretro.joey64.launcher.text.rememberWords
import com.joeysretro.joey64.launcher.text.resPlural
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.padEvent
import com.joeysretro.joey64.touch.TouchSettings

/*
 * Touch controls' settings page (approved mockup 2026-11-09, screen 8),
 * shared by item 8; the layout editor (screens 3-6) stays in :app until
 * item 10, reached through the page's onEdit.
 */

/** The page's rows (screen 8). [changed]: a game's rows that differ from All games (the yellow dot). */
@Composable
internal fun TouchControlsPage(
    t: TouchSettings,
    player1: PlayerSetup,
    targetTitle: String?,
    changed: Set<String>,
    extrasChanged: Set<String>,
    focused: String,
    onFocused: (String) -> Unit,
    onGames: () -> Unit,
    onEdit: (portrait: Boolean) -> Unit,
    onPopup: (String) -> Unit,
    onSet: (TouchSettings) -> Unit,
    hints: List<Hint>,
    onHints: (List<Hint>) -> Unit,
    modifier: Modifier = Modifier,
) {
    // One list with the panel beside it (approved 2026-11-11): the focused row's help and what it's set to.
    val panel = com.joeysretro.joey64.launcher.components.rememberListPanel()
    val words = rememberWords()
    val (title, help) = touchRowHelp(words, focused)
    val now = when (focused) {
        TouchSettings.ROW_SHOW -> resString(t.show.label); TouchSettings.ROW_HIDE -> TouchSettings.hideLabel(words, t.hideAfter)
        TouchSettings.ROW_STICK -> resString(t.stick.label); TouchSettings.ROW_OPACITY -> "${t.opacity}%"; TouchSettings.ROW_SENS -> "${t.sensitivity}%"
        TouchSettings.ROW_DEAD -> "${t.deadZone}%"; TouchSettings.ROW_FULL -> "${t.fullAt}%"; else -> null
    }
    val info = com.joeysretro.joey64.launcher.components.PanelInfo(title, help, lines = listOfNotNull(now?.let { words.get(Str.touch_panel_now) to it }))
    Column(modifier) {
        PageHeader(resString(Str.touch_header_controls), sub = resString(Str.touch_header_sub)) {
            PageChip((targetTitle?.let { com.joeysretro.joey64.launcher.components.gameName(it) } ?: resString(Str.touch_global)) + "  ›", com.joeysretro.joey64.Drawables.ic_sliders, on = targetTitle != null,
                modifier = Modifier.initialFocus(focused == "tChipGame"), onFocused = { if (it) onFocused("tChipGame") }) { onGames() }
            Spacer(Modifier.width(8.dp))
            PageChip(resString(Str.touch_row_edit_layout), com.joeysretro.joey64.Drawables.ic_hand_click, modifier = Modifier.initialFocus(focused == "tChipEdit"),
                onFocused = { if (it) onFocused("tChipEdit") }) { onEdit(false) }
        }
        com.joeysretro.joey64.launcher.components.ListPanel(panel, info, hints, onHints, Modifier.weight(1f).padding(top = 6.dp)) {
            val on = resString(Str.common_on)
            val off = resString(Str.common_off)
            val edit = resString(Str.touch_value_edit) + "  ›"
            SectionLabel(resString(Str.touch_section_showing))
            TRow(resString(Str.touch_row_show), TouchSettings.ROW_SHOW, resString(t.show.label) + "  ›", focused, changed, onFocused) { onPopup(TouchSettings.ROW_SHOW) }
            TStepRow(resString(Str.touch_row_opacity), TouchSettings.ROW_OPACITY, "${t.opacity}%", focused, changed, onFocused) { d ->
                onSet(t.copy(opacity = TouchSettings.step(TouchSettings.OPACITY_STEPS, t.opacity, d))) }
            TRow(resString(Str.touch_row_haptics), TouchSettings.ROW_HAPTICS, if (t.haptics) on else off, focused, changed, onFocused) { onSet(t.copy(haptics = !t.haptics)) }
            TRow(resString(Str.touch_row_hide), TouchSettings.ROW_HIDE, TouchSettings.hideLabel(words, t.hideAfter) + "  ›", focused, changed, onFocused) { onPopup(TouchSettings.ROW_HIDE) }
            SectionLabel(resString(Str.touch_section_layouts))
            TRow(resString(Str.touch_preset_land), "tPresetLand", resString(t.preset(false).label) + "  ›", focused, changed, onFocused) { onPopup("tPresetLand") }
            TRow(resString(Str.touch_preset_port), "tPresetPort", resString(t.preset(true).label) + "  ›", focused, changed, onFocused) { onPopup("tPresetPort") }
            TRow(resString(Str.touch_row_landscape), TouchSettings.ROW_LANDSCAPE, edit, focused, changed, onFocused) { onEdit(false) }
            TRow(resString(Str.touch_row_portrait), TouchSettings.ROW_PORTRAIT, edit, focused, changed, onFocused) { onEdit(true) }
            TRow(resString(Str.touch_row_reset_layouts), "tResetLayouts", null, focused, changed, onFocused) { onPopup("tResetLayouts") }
            SectionLabel(resString(Str.touch_section_stick))
            TRow(resString(Str.touch_row_stick), TouchSettings.ROW_STICK, resString(t.stick.label) + "  ›", focused, changed, onFocused) { onPopup(TouchSettings.ROW_STICK) }
            TStepRow(resString(Str.touch_row_sensitivity), TouchSettings.ROW_SENS, "${t.sensitivity}%", focused, changed, onFocused) { d ->
                onSet(t.copy(sensitivity = TouchSettings.step(TouchSettings.SENS_STEPS, t.sensitivity, d))) }
            TStepRow(resString(Str.touch_row_dead_zone), TouchSettings.ROW_DEAD, "${t.deadZone}%", focused, changed, onFocused) { d ->
                onSet(t.copy(deadZone = TouchSettings.step(TouchSettings.DEAD_STEPS, t.deadZone, d))) }
            TStepRow(resString(Str.touch_row_full_speed), TouchSettings.ROW_FULL, "${t.fullAt}%", focused, changed, onFocused) { d ->
                onSet(t.copy(fullAt = TouchSettings.step(TouchSettings.FULL_STEPS, t.fullAt, d))) }
            SectionLabel(resString(Str.touch_section_buttons))
            TRow(resString(Str.touch_row_slide), TouchSettings.ROW_SLIDE, if (t.slide) on else off, focused, changed, onFocused) { onSet(t.copy(slide = !t.slide)) }
            // Player 1's own Controls rows, shared with the controller (mockup screen 8's note).
            TRow(resString(Str.touch_row_tap), "Tap", com.joeysretro.joey64.controls.latchLabel(words, player1.latch) + "  ›", focused, extrasChanged, onFocused) { onPopup("Tap") }
            TRow(resString(Str.touch_row_macros), "Macros", when (player1.macros.size) { 0 -> resString(Str.touch_macros_none)
                else -> resPlural(Plurals.touch_macros_count, player1.macros.size, player1.macros.size) } + "  ›",
                focused, extrasChanged, onFocused) { onPopup("Macros") }
        }
    }
}

/** The touch page's panel title and help (approved list + panel, 2026-11-11). */
private fun touchRowHelp(words: Words, row: String): Pair<String, String> = when (row) {
    TouchSettings.ROW_SHOW -> Str.touch_row_show to Str.touch_help_show
    TouchSettings.ROW_OPACITY -> Str.touch_row_opacity to Str.touch_help_opacity
    TouchSettings.ROW_HAPTICS -> Str.touch_row_haptics to Str.touch_help_haptics
    TouchSettings.ROW_HIDE -> Str.touch_row_hide to Str.touch_help_hide
    "tPresetLand" -> Str.touch_preset_land to Str.touch_preset_help
    "tPresetPort" -> Str.touch_preset_port to Str.touch_preset_help
    TouchSettings.ROW_LANDSCAPE -> Str.touch_row_landscape to Str.touch_help_landscape
    TouchSettings.ROW_PORTRAIT -> Str.touch_row_portrait to Str.touch_help_portrait
    "tResetLayouts" -> Str.touch_row_reset_layouts to Str.touch_help_reset_layouts
    TouchSettings.ROW_STICK -> Str.touch_row_stick to Str.touch_help_stick
    TouchSettings.ROW_SENS -> Str.touch_row_sensitivity to Str.touch_help_sensitivity
    TouchSettings.ROW_DEAD -> Str.touch_row_dead_zone to Str.touch_help_dead_zone
    TouchSettings.ROW_FULL -> Str.touch_row_full_speed to Str.touch_help_full_speed
    TouchSettings.ROW_SLIDE -> Str.touch_row_slide to Str.touch_help_slide
    "Tap" -> Str.touch_row_tap to Str.touch_help_tap
    "Macros" -> Str.touch_row_macros to Str.touch_help_macros
    "tChipGame" -> Str.touch_row_global_or_game to Str.touch_help_global_or_game
    "tChipEdit" -> Str.touch_row_edit_layout to Str.touch_help_edit_layout
    else -> Str.touch_title to null
}.let { (t, h) -> words.get(t) to (h?.let { words.get(it) } ?: "") }

@Composable
private fun ColumnScope.TRow(label: String, key: String, value: String?, focused: String, changed: Set<String>, onFocused: (String) -> Unit, onClick: () -> Unit) {
    JoeyRow(label, Modifier.initialFocus(focused == key), value = value, sideways = true, dot = key in changed,
        onFocused = { if (it) onFocused(key) }, onClick = onClick)
}

/** A row ◀ ▶ adjusts (as Dead zone on the Controls page). */
@Composable
private fun ColumnScope.TStepRow(label: String, key: String, value: String, focused: String, changed: Set<String>, onFocused: (String) -> Unit, onStep: (Int) -> Unit) {
    JoeyRow(label, Modifier.initialFocus(focused == key).onPreviewKeyEvent { e ->
        val n = e.padEvent()
        val step = when (n.code) { PadKey.DPAD_LEFT -> -1; PadKey.DPAD_RIGHT -> 1; else -> 0 }
        if (step == 0) return@onPreviewKeyEvent false
        if (n.down) onStep(step)
        true
    }, value = "◀  $value  ▶", sideways = true, dot = key in changed, onFocused = { if (it) onFocused(key) })
}

/** The page's hints (screen 8): A Change, X Reset to default (a game: Use All games; it was Y until queue 39), Start Reset page, B Back. */
@Composable
internal fun touchPageHints(focused: String, game: Boolean, backLabel: String): List<Hint> {
    val useGlobal = resString(Str.hint_use_global)
    val change = resString(Str.hint_change)
    val select = resString(Str.hint_select)
    val resetPage = Hint("Start", resString(Str.touch_hint_reset_page))
    val y = Hint("X", if (game) useGlobal else resString(Str.hint_reset_to_default))
    return when (focused) {
        "tChipGame", "tChipEdit" -> listOf(Hint("A", select), Hint("B", backLabel))
        TouchSettings.ROW_OPACITY, TouchSettings.ROW_SENS, TouchSettings.ROW_DEAD, TouchSettings.ROW_FULL ->
            listOf(Hint("◀▶", change), y, resetPage, Hint("B", backLabel))
        "tResetLayouts" -> listOf(Hint("A", select), resetPage, Hint("B", backLabel))
        TouchSettings.ROW_LANDSCAPE, TouchSettings.ROW_PORTRAIT -> listOf(Hint("A", resString(Str.touch_hint_edit)), y, resetPage, Hint("B", backLabel))
        "Tap", "Macros" -> listOfNotNull(Hint("A", change), if (game) Hint("X", useGlobal) else null, resetPage, Hint("B", backLabel))
        else -> listOf(Hint("A", change), y, resetPage, Hint("B", backLabel))
    }
}

