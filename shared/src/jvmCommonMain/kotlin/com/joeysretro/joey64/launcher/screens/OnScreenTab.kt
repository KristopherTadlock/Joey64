package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.launcher.components.PickerTick

import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.Plurals
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.components.TwoColumns
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.achievements.RaOptions
import com.joeysretro.joey64.achievements.RaSettings
import com.joeysretro.joey64.launcher.components.DescriptionLine
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.SectionLabel
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.controls.Control
import com.joeysretro.joey64.launcher.text.Words
import com.joeysretro.joey64.launcher.text.rememberWords
import com.joeysretro.joey64.launcher.text.resPlural
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import com.joeysretro.joey64.onscreen.OnScreen
import com.joeysretro.joey64.onscreen.OnScreenStore
import com.joeysretro.joey64.onscreen.StatsCorner
import com.joeysretro.joey64.onscreen.StatsGraph
import com.joeysretro.joey64.onscreen.StatsBackground
import com.joeysretro.joey64.onscreen.StatsLine
import com.joeysretro.joey64.onscreen.StatsMode
import com.joeysretro.joey64.onscreen.StatsSize

/**
 * Settings › On screen (approved Stats overlay mockup, 2026-11-07: scratchpad build_stats.py): what
 * shows over the game, the same for every game. Left, Stats overlay: Stats, Layout, Graph (Left / Right),
 * Position, Size (Left / Right), What it shows (Custom only); Layout and Graph from stats mockup 2 (approved
 * 2026-11-10, scratchpad build_stats2.py). Right, Pop-ups by type; the three achievement rows are
 * Settings › RetroAchievements' own (the same setting on both tabs). Y puts the focused row back. Queue 5m (approved
 * mockup popups5m 2026-11-28): Speed, Controller connected, Start-up notes and GPU driver notes switches, each panel
 * listing what it covers and what always shows, and an Always shown row whose panel is the list of kinds with no switch.
 */
@Composable
fun OnScreenTab(onHints: (List<Hint>) -> Unit, onControl: (((Control) -> Boolean)?) -> Unit, modifier: Modifier = Modifier) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val caps = com.joeysretro.joey64.platform.LocalPlatformCaps.current
    val words = rememberWords()
    val store = remember { OnScreenStore(platform.dirs.files) }
    var o by remember { mutableStateOf(store.read()) }
    val ra by RaSettings.options(platform::kv).collectAsState()
    val r = ra ?: RaOptions()
    var focused by remember { mutableStateOf("stats") }
    var popup by remember { mutableStateOf<String?>(null) }
    val d = OnScreen()
    val dr = RaOptions()

    fun set(next: OnScreen) { store.save(next); o = next }
    fun setRa(change: (RaOptions) -> RaOptions) = RaSettings.update(platform::kv, change)
    fun reset(row: String) = when (row) {
        "stats" -> set(o.copy(stats = d.stats))
        "bg" -> set(o.copy(background = d.background))
        "graph" -> set(o.copy(graph = d.graph))
        "pos" -> set(o.copy(corner = d.corner))
        "size" -> set(o.copy(size = d.size))
        "what" -> set(o.copy(custom = d.custom))
        "st" -> set(o.copy(popStates = d.popStates))
        "sh" -> set(o.copy(popScreenshots = d.popScreenshots))
        "rs" -> set(o.copy(popReset = d.popReset))
        "hk" -> set(o.copy(popHotkeys = d.popHotkeys))
        "sp" -> set(o.copy(popSpeed = d.popSpeed))
        "pc" -> set(o.copy(popPads = d.popPads))
        "su" -> set(o.copy(popStartup = d.popStartup))
        "gd" -> set(o.copy(popGpu = d.popGpu))
        "always" -> Unit
        "ach" -> setRa { it.copy(popUnlocks = dr.popUnlocks) }
        "pr" -> setRa { it.copy(popProgress = dr.popProgress) }
        else -> setRa { it.copy(popSummary = dr.popSummary) }
    }
    val custom = o.stats == StatsMode.Custom

    // Set once; it calls this composition's Y through rememberUpdatedState (the first one's `custom` was stale; code audit 3, M26).
    val onY by rememberUpdatedState { if (popup == null) { if (focused != "what" || custom) reset(focused); true } else false }
    LaunchedEffect(Unit) {
        onControl { ctl -> if (ctl == Control.Search) onY() else false }
    }
    val y = Hint("Y", resString(Str.hint_reset_to_default))
    val hBack = resString(Str.hint_back)
    val hChange = resString(Str.hint_change)
    val hints = when {
        focused == "what" && !custom -> listOf(Hint("B", hBack))
        focused == "size" || focused == "graph" -> listOf(Hint("◀▶", hChange), y, Hint("B", hBack))
        focused == "always" -> listOf(Hint("B", hBack))
        focused in TOGGLES -> listOf(Hint("A", resString(Str.hint_on_off)), y, Hint("B", hBack))
        else -> listOf(Hint("A", hChange), y, Hint("B", hBack))
    }
    // One list with the panel beside it (approved 2026-11-11).
    val panel = com.joeysretro.joey64.launcher.components.rememberListPanel()
    val (title, text) = describe(words, focused)
    val help = if (focused == "what" && !custom) resString(Str.onscreen_lines_custom_only_help) else text
    val on = resString(Str.common_on)
    val off = resString(Str.common_off)
    val more = resString(Str.onscreen_value_more)
    fun <T> pick(all: List<T>, cur: T, label: (T) -> String, detail: (T) -> String?, set: (T) -> Unit) =
        com.joeysretro.joey64.launcher.components.PanelInfo(title, help,
            all.map { com.joeysretro.joey64.launcher.components.PanelChoice(label(it), detail(it), it == cur) }) { i -> set(all[i]) }
    val info = when (focused) {
        "stats" -> pick(StatsMode.entries, o.stats, { words.get(it.label) }, { words.get(it.detail) }) { set(o.copy(stats = it)) }
        "pos" -> pick(StatsCorner.entries, o.corner, { words.get(it.label) }, { null }) { set(o.copy(corner = it)) }
        "what" -> com.joeysretro.joey64.launcher.components.PanelInfo(title, help,
            lines = if (custom) StatsLine.entries.map { words.get(it.label) to (if (it in o.custom) on else off) } else emptyList())
        else -> covers(words, focused).let { (items, always) ->
            com.joeysretro.joey64.launcher.components.PanelInfo(title, help,
                bottom = if (items.isEmpty()) null else { { SwitchCovers(items, always, heading = focused != "always") } })
        }
    }

    com.joeysretro.joey64.launcher.components.ListPanel(panel, info, hints, onHints, modifier) {
        @Composable
        fun toggle(key: String, label: String, on: Boolean, change: () -> Unit) =
            JoeyRow(label, value = if (on) words.get(Str.common_on) else words.get(Str.common_off), sideways = true, onFocused = { if (it) focused = key }) { change() }
        run {
            SectionLabel(resString(Str.onscreen_section_stats))
            JoeyRow(resString(Str.onscreen_row_stats), Modifier.initialFocus(), value = String.format(more, words.get(o.stats.label)), sideways = true,
                onFocused = { if (it) focused = "stats" }) { if (!panel.enter()) popup = "stats" }
            val graphs = StatsGraph.entries
            StepRow(resString(Str.onscreen_row_graph), words.get(o.graph.label), graphs.indices.toList(), o.graph.ordinal, focused == "graph", first = false,
                onFocused = { if (it) focused = "graph" }) { set(o.copy(graph = graphs[it])) }
            JoeyRow(resString(Str.onscreen_row_position), value = String.format(more, words.get(o.corner.label)), sideways = true, onFocused = { if (it) focused = "pos" }) { if (!panel.enter()) popup = "pos" }
            val sizes = StatsSize.entries
            StepRow(resString(Str.onscreen_row_size), words.get(o.size.label), sizes.indices.toList(), o.size.ordinal, focused == "size", first = false,
                onFocused = { if (it) focused = "size" }) { set(o.copy(size = sizes[it])) }
            // Approved statsbg mockup 2026-12-14.
            val bgs = StatsBackground.entries
            StepRow(resString(Str.onscreen_row_background), words.get(o.background.label), bgs.indices.toList(), o.background.ordinal, focused == "bg", first = false,
                onFocused = { if (it) focused = "bg" }) { set(o.copy(background = bgs[it])) }
            JoeyRow(resString(Str.onscreen_row_lines), value = if (custom) resString(Str.onscreen_lines_count, o.custom.size, StatsLine.entries.size) else resString(Str.onscreen_custom_only),
                enabled = custom, sideways = true, onFocused = { if (it) focused = "what" }) { popup = "what" }
            SectionLabel(resString(Str.onscreen_section_popups))
            toggle("st", resString(Str.onscreen_row_save_states), o.popStates) { set(o.copy(popStates = !o.popStates)) }
            toggle("sh", resString(Str.onscreen_row_screenshots), o.popScreenshots) { set(o.copy(popScreenshots = !o.popScreenshots)) }
            toggle("rs", resString(Str.onscreen_row_reset), o.popReset) { set(o.copy(popReset = !o.popReset)) }
            toggle("hk", resString(Str.onscreen_row_hotkeys), o.popHotkeys) { set(o.copy(popHotkeys = !o.popHotkeys)) }
            toggle("sp", resString(Str.onscreen_row_speed), o.popSpeed) { set(o.copy(popSpeed = !o.popSpeed)) }
            toggle("pc", resString(Str.onscreen_row_controller), o.popPads) { set(o.copy(popPads = !o.popPads)) }
            toggle("su", resString(Str.onscreen_row_startup), o.popStartup) { set(o.copy(popStartup = !o.popStartup)) }
            if (RowGate.Drivers.shown(caps)) toggle("gd", resString(Str.onscreen_row_gpu_notes), o.popGpu) { set(o.copy(popGpu = !o.popGpu)) }
            toggle("ach", resString(Str.onscreen_row_ach_unlocks), r.popUnlocks) { setRa { it.copy(popUnlocks = !it.popUnlocks) } }
            toggle("pr", resString(Str.onscreen_row_ach_progress), r.popProgress) { setRa { it.copy(popProgress = !it.popProgress) } }
            toggle("gm", resString(Str.onscreen_row_start_banner), r.popSummary) { setRa { it.copy(popSummary = !it.popSummary) } }
            val always = com.joeysretro.joey64.onscreen.PopSwitch.always.size
            JoeyRow(resString(Str.onscreen_row_always), value = resPlural(Plurals.onscreen_kinds, always, always), sideways = true,
                onFocused = { if (it) focused = "always" }) { }
        }
    }

    when (popup) {
        "stats" -> ChoiceList(resString(Str.onscreen_row_stats), StatsMode.entries.map { Triple(words.get(it.label), words.get(it.detail), it == o.stats) }, { popup = null }, sub = describe(words, "stats").second) {
            set(o.copy(stats = StatsMode.entries[it])); popup = null
        }
        "pos" -> ChoiceList(resString(Str.onscreen_row_position), StatsCorner.entries.map { Triple(words.get(it.label), null, it == o.corner) }, { popup = null }, sub = describe(words, "pos").second) {
            set(o.copy(corner = StatsCorner.entries[it])); popup = null
        }
        "what" -> LinesPopup(o.custom, { popup = null }) { line ->
            set(o.copy(custom = if (line in o.custom) o.custom - line else o.custom + line))
        }
    }
}

private fun describe(words: Words, row: String): Pair<String, String> = when (row) {
    "stats" -> Str.onscreen_row_stats to Str.onscreen_stats_help
    "bg" -> Str.onscreen_row_background to Str.onscreen_background_help
    "graph" -> Str.onscreen_row_graph to Str.onscreen_graph_help
    "pos" -> Str.onscreen_row_position to Str.onscreen_position_help
    "size" -> Str.onscreen_row_size to Str.onscreen_size_help
    "what" -> Str.onscreen_row_lines to Str.onscreen_lines_help
    "st" -> Str.onscreen_row_save_states to Str.onscreen_save_states_help
    "sh" -> Str.onscreen_row_screenshots to Str.onscreen_screenshots_help
    "rs" -> Str.onscreen_row_reset to Str.onscreen_reset_help
    "hk" -> Str.onscreen_row_hotkeys to Str.onscreen_hotkeys_help
    "sp" -> Str.onscreen_row_speed to Str.onscreen_speed_help
    "pc" -> Str.onscreen_row_controller to Str.onscreen_controller_help
    "su" -> Str.onscreen_row_startup to Str.onscreen_startup_help
    "gd" -> Str.onscreen_row_gpu_notes to Str.onscreen_gpu_notes_help
    "always" -> Str.onscreen_row_always to Str.onscreen_always_help
    "ach" -> Str.onscreen_row_ach_unlocks to Str.onscreen_ach_unlocks_help
    "pr" -> Str.onscreen_row_ach_progress to Str.onscreen_ach_progress_help
    else -> Str.onscreen_row_start_banner to Str.onscreen_start_banner_help
}.let { (t, h) -> words.get(t) to words.get(h) }

/** The pop-up switches (A flips them). */
private val TOGGLES = setOf("st", "sh", "rs", "hk", "sp", "pc", "su", "gd", "ach", "pr", "gm")

/** What a pop-up switch covers, with an example of each, and what shows even with it off (approved mockup popups5m, screens 1-5). */
private fun covers(words: Words, row: String): Pair<List<Pair<String, String>>, String?> {
    fun w(k: StrId, v: StrId) = words.get(k) to words.get(v)
    return when (row) {
    "hk" -> listOf(w(Str.onscreen_cover_volume, Str.onscreen_cover_volume_eg), w(Str.onscreen_cover_resolution, Str.onscreen_cover_resolution_eg),
        w(Str.onscreen_cover_turbo, Str.onscreen_cover_turbo_eg), w(Str.onscreen_cover_stats, Str.onscreen_cover_stats_eg),
        w(Str.onscreen_cover_swap_dpad, Str.onscreen_cover_swap_dpad_eg)) to words.get(Str.onscreen_hotkeys_always)
    "sp" -> listOf(w(Str.onscreen_cover_slow, Str.onscreen_cover_slow_eg), w(Str.onscreen_cover_ff, Str.onscreen_cover_ff_eg),
        w(Str.onscreen_cover_rewinding, Str.onscreen_cover_rewinding_eg)) to words.get(Str.onscreen_speed_always)
    "pc" -> listOf(w(Str.onscreen_row_controller, Str.onscreen_cover_controller_eg)) to null
    "su" -> listOf(w(Str.onscreen_cover_texture, Str.onscreen_cover_texture_eg), w(Str.onscreen_cover_sides, Str.onscreen_cover_sides_eg),
        w(Str.onscreen_cover_continue, Str.onscreen_cover_continue_eg), w(Str.onscreen_cover_no_sticks, Str.onscreen_cover_no_sticks_eg)) to
        words.get(Str.onscreen_startup_always)
    "gd" -> listOf(w(Str.onscreen_cover_driver_found, Str.onscreen_cover_driver_found_eg), w(Str.onscreen_cover_trying, Str.onscreen_cover_trying_eg),
        w(Str.onscreen_cover_faster, Str.onscreen_cover_faster_eg), w(Str.onscreen_cover_back, Str.onscreen_cover_back_eg)) to
        words.get(Str.onscreen_gpu_always)
    "always" -> listOf(w(Str.onscreen_cover_problems, Str.onscreen_cover_problems_eg), w(Str.onscreen_cover_paused, Str.onscreen_cover_paused_eg),
        w(Str.onscreen_cover_held, Str.onscreen_cover_held_eg), w(Str.onscreen_cover_netplay, Str.onscreen_cover_netplay_eg),
        w(Str.onscreen_cover_hardcore, Str.onscreen_cover_hardcore_eg), w(Str.onscreen_cover_achievements, Str.onscreen_cover_achievements_eg),
        w(Str.onscreen_cover_driver_pack, Str.onscreen_cover_driver_pack_eg), w(Str.onscreen_cover_microphone, Str.onscreen_cover_microphone_eg)) to null
    else -> emptyList<Pair<String, String>>() to null
    }
}

/** A switch's panel under its help: THIS SWITCH COVERS, each kind in gold with its example, then the Always shows box. */
@Composable
private fun SwitchCovers(items: List<Pair<String, String>>, always: String?, heading: Boolean) {
    val c = JoeyTheme.colors
    val alwaysShows = resString(Str.onscreen_always_shows)
    Column(Modifier.padding(horizontal = JoeyTheme.spacing.rowPadH)) {
        if (heading) Text(resString(Str.onscreen_switch_covers), style = JoeyTheme.type.small, color = c.textDim, maxLines = 1,
            modifier = Modifier.padding(top = 2.dp, bottom = 4.dp))
        for ((k, v) in items) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            Text(k, style = JoeyTheme.type.note, color = c.gold, modifier = Modifier.weight(0.4f).padding(end = 8.dp))
            Text(v, style = JoeyTheme.type.note, color = c.text, modifier = Modifier.weight(0.6f))
        }
        always?.let { a ->
            Text(androidx.compose.ui.text.buildAnnotatedString {
                pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)); append(alwaysShows); pop()
                append(a)
            }, style = JoeyTheme.type.note, color = c.text,
                modifier = Modifier.padding(top = 10.dp).fillMaxWidth()
                    .background(c.chip, androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 8.dp))
        }
    }
}

/** The approved small popup: a title and the choices with their lines, the tick on the one in use. */
@Composable
internal fun ChoiceList(title: String, choices: List<Triple<String, String?, Boolean>>, onDismiss: () -> Unit, sub: String? = null, onPick: (Int) -> Unit) {
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_select)), Hint("B", resString(Str.hint_close))), width = 470.dp) {
        Column {
            PopupTitle(title, sub)
            choices.forEachIndexed { i, (label, detail, on) ->
                JoeyRow(label, Modifier.initialFocus(on), detail = detail,
                    trailing = if (on) { _ -> PickerTick() } else null) { onPick(i) }
            }
        }
    }
}

/** What it shows (mockup screen 5; Game settings from mockup 2): the eleven lines in two columns, A turns one on or off. */
@Composable
private fun LinesPopup(on: Set<StatsLine>, onDismiss: () -> Unit, onToggle: (StatsLine) -> Unit) {
    val c = JoeyTheme.colors
    val onText = resString(Str.common_on)
    val offText = resString(Str.common_off)
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_on_off)), Hint("B", resString(Str.hint_close))), width = 640.dp) {
        Column {
            PopupTitle(resString(Str.onscreen_row_lines))
            Text(resString(Str.onscreen_lines_popup_note), style = JoeyTheme.type.note, color = c.textDim,
                modifier = Modifier.padding(start = 8.dp, bottom = 6.dp))
            val lines = StatsLine.entries
            val half = (lines.size + 1) / 2
            @Composable
            fun line(l: StatsLine) = JoeyRow(resString(l.label), Modifier.initialFocus(l == lines.first()), value = if (l in on) onText else offText,
                sideways = true) { onToggle(l) }
            TwoColumns(Modifier.weight(1f, fill = false), gap = 18.dp, left = { for (l in lines.take(half)) line(l) }) { for (l in lines.drop(half)) line(l) }
        }
    }
}
