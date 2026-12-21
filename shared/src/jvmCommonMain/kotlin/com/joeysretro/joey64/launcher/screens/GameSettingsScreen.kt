package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.Drawables
import com.joeysretro.joey64.Plurals
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.components.PlatformBackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import com.joeysretro.joey64.launcher.text.resString
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.launcher.components.ControlsSink
import com.joeysretro.joey64.launcher.components.DescriptionLine
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.InfoChip
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyOption
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.LocalFocusLanding
import com.joeysretro.joey64.launcher.components.PopupDivider
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.RowTag
import com.joeysretro.joey64.launcher.components.SectionLabel
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.controls.Control
import com.joeysretro.joey64.launcher.controls.ControlBus
import com.joeysretro.joey64.launcher.gamesettings.GamePart
import com.joeysretro.joey64.launcher.gamesettings.GameRef
import com.joeysretro.joey64.launcher.gamesettings.GameSettingsModel
import com.joeysretro.joey64.launcher.gamesettings.GameSummary
import com.joeysretro.joey64.launcher.theme.JoeyTheme

/**
 * Game settings (approved mockup 2026-11-07: scratchpad build_gameset.py), one page per game.
 * Left, This game: Video, Audio and Controls with how many rows the game has of its own; All of it:
 * Reset to All games, Copy to another game. Right: every row it changed, with what All games uses;
 * A opens that row. Video and Audio open Settings' tabs set to the game (only those two tabs), Controls
 * the Controls page; B comes back here. Opened from the library (a game's options, [GameSettingsScreen])
 * and from the pause menu ([InGameGameSettings]). The Picture and Texture pack panels (approved
 * 2026-11-05) join This game when they're built.
 */
@Composable
fun GameSettingsScreen(game: GameRef, onHints: (List<Hint>) -> Unit, onClose: () -> Unit) {
    val sink = remember { ControlsSink() }
    PlatformBackHandler { if (!sink.onBack()) onClose() }
    DisposableEffect(Unit) {
        val handler: (Control) -> Boolean = { sink.onControl(it) }
        ControlBus.push(handler)
        onDispose { ControlBus.pop(handler) }
    }
    GameSettingsContent(game, inGame = false, sink = sink, onHints = onHints)
}

sealed interface GsView {
    data object Page : GsView
    /** Settings' Video or Audio tab set to the game; [start] is the changed row to open at. */
    data class Tabs(val part: GamePart, val start: String?) : GsView
    data class Controls(val player: Int) : GsView
}

sealed interface GsPopup {
    data object Reset : GsPopup
    data object Copy : GsPopup
    data object PickGame : GsPopup
    data class Replace(val to: String, val title: String) : GsPopup
}

/** The name in sentences: "Banjo-Kazooie" for "Banjo-Kazooie (USA)". */
private fun shortTitle(t: String) = t.substringBefore(" (").ifBlank { t }

@Composable
fun GameSettingsContent(game: GameRef, inGame: Boolean, sink: ControlsSink, onHints: (List<Hint>) -> Unit,
                                startView: GsView = GsView.Page, onPicturePanel: ((String) -> Unit)? = null) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val model = remember { GameSettingsModel(platform) }
    var view by remember { mutableStateOf(startView) }
    var popup by remember { mutableStateOf<GsPopup?>(null) }
    var version by remember { mutableIntStateOf(0) }
    // "Copied to <game>" at the bottom for 3 s (2026-11-12, like the library's notes).
    var copied by remember { mutableStateOf<String?>(null) }
    copied?.let { LaunchedEffect(it) { kotlinx.coroutines.delay(3_000L); copied = null } }
    // The page's row with focus, kept so B from a part lands back on it: "Video", "Audio", "Controls", "reset", "copy", "ch<i>".
    var focused by remember { mutableStateOf(GamePart.Video.name) }
    val inner = remember(view) { ControlsSink() }
    var tabControl by remember { mutableStateOf<((Control) -> Boolean)?>(null) }
    // Settings search on a game's tabs (approved setsearch mockup 2026-12-06): Y searches the rows a game can have its own
    // of, Use global is on X; a result opens its tab with focus on the row.
    var searching by remember { mutableStateOf(false) }
    // Focus is inside a tab row's choices, where the hints have no Y: Y doesn't search there (release audit 0.2.13, M4).
    var tabsInsideChoices by remember { mutableStateOf(false) }
    val seek = remember { com.joeysretro.joey64.launcher.components.RowSeek() }
    LaunchedEffect(seek.lit) { if (seek.lit != null) { kotlinx.coroutines.delay(1200); seek.lit = null } }
    LaunchedEffect(seek.label) { if (seek.label != null) { kotlinx.coroutines.delay(1500); seek.label = null } }
    val landing = LocalFocusLanding.current
    // Each view lands focus on its first row, except a tab opened from the tab row, which keeps focus there.
    var tabsFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (!(view is GsView.Tabs && tabsFocused)) landing?.arm() }
    // Armed with the change, not after it (B1): armed only once the new view had composed, the old row was gone a frame
    // with nothing to land on, so focus fell to the top bar's Library for that frame.
    fun show(next: GsView) {
        if (!(next is GsView.Tabs && tabsFocused)) landing?.arm()
        view = next
    }

    sink.onControl = { ctl ->
        when (val v = view) {
            GsView.Page -> false
            is GsView.Tabs -> when (ctl) {
                // L2 / R2 as on Settings and Controls (2026-11-13).
                Control.TabPrev, Control.TabNext, Control.PagePrev, Control.PageNext -> {
                    val i = TAB_PARTS.indexOf(v.part) + if (ctl == Control.TabNext || ctl == Control.PageNext) 1 else TAB_PARTS.size - 1
                    show(GsView.Tabs(TAB_PARTS[i % TAB_PARTS.size], null)); true
                }
                Control.Search -> { if (!tabsInsideChoices) searching = true; true }
                Control.Extra -> tabControl?.invoke(Control.Search) ?: false
                else -> tabControl?.invoke(ctl) ?: false
            }
            is GsView.Controls -> { inner.onControl(ctl); true }
        }
    }
    sink.onBack = {
        when (view) {
            GsView.Page -> false
            is GsView.Tabs -> { show(GsView.Page); version++; true }
            is GsView.Controls -> { if (!inner.onBack()) { show(GsView.Page); version++ }; true }
        }
    }

    Box(Modifier.fillMaxSize()) {
    when (val v = view) {
        GsView.Page -> {
            val summary = remember(version) { model.summary(game.saveName) }
            GamePage(game, summary, inGame, focused, onFocused = { focused = it }, onHints = onHints,
                onOpen = { part, row ->
                    show(when (part) {
                        GamePart.Controls -> GsView.Controls(row?.removePrefix("p")?.toIntOrNull() ?: 0)
                        else -> GsView.Tabs(part, row)
                    })
                },
                onReset = { popup = GsPopup.Reset }, onCopy = { popup = GsPopup.Copy })
            GamePopupsFor(game, summary, model, popup, onPopup = { popup = it }, onChanged = { version++ }, onCopied = { copied = it })
        }
        is GsView.Tabs -> androidx.compose.runtime.CompositionLocalProvider(com.joeysretro.joey64.launcher.components.LocalRowSeek provides seek) {
            val slot = com.joeysretro.joey64.launcher.LocalLauncherSlots.current.gameSettingsTab
            if (slot != null) slot(com.joeysretro.joey64.launcher.LauncherSlots.GameSettingsTabArgs(
                game, v.part, v.start, onHints, { tabControl = it }, onPicturePanel,
                { tabsFocused = it }, { tabsInsideChoices = it }, inGame) { show(GsView.Tabs(it, null)) })
        }
        is GsView.Controls -> Column(Modifier.fillMaxSize()) {
            val slot = com.joeysretro.joey64.launcher.LocalLauncherSlots.current.gameControls
            if (slot != null) slot(com.joeysretro.joey64.launcher.LauncherSlots.GameControlsArgs(
                game.saveName, game.title, v.player, inner, onHints, inGame) { searching = true })
        }
    }
    if (searching) com.joeysretro.joey64.launcher.LocalLauncherSlots.current.settingsSearch?.invoke(game.saveName, { searching = false }) { tab, label, also ->
        searching = false
        seek.seek(label, also)
        val part = when (tab) { SettingsTab.Emulation -> GamePart.Emulation; SettingsTab.Audio -> GamePart.Audio; else -> GamePart.Video }
        val now = view
        if (now !is GsView.Tabs || now.part != part) view = GsView.Tabs(part, null)
    }
    copied?.let { title ->
        com.joeysretro.joey64.launcher.components.JoeyToast(com.joeysretro.joey64.Drawables.ic_circle_check, resString(Str.game_options_game_settings),
            resString(Str.game_settings_copied_to, com.joeysretro.joey64.launcher.components.gameName(title)), "",
            Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 12.dp))
    }
    }
}

/** The parts that are Settings tabs (Controls has its own page). */
val TAB_PARTS = listOf(GamePart.Video, GamePart.Emulation, GamePart.Audio)

@Composable
private fun GamePage(game: GameRef, summary: GameSummary, inGame: Boolean, focused: String, onFocused: (String) -> Unit,
                     onHints: (List<Hint>) -> Unit, onOpen: (GamePart, String?) -> Unit, onReset: () -> Unit, onCopy: () -> Unit) {
    val c = JoeyTheme.colors
    val s = JoeyTheme.spacing
    val name = shortTitle(com.joeysretro.joey64.launcher.components.gameName(game.title))
    val none = summary.total == 0
    val focusedPart = GamePart.entries.firstOrNull { it.name == focused }
    val (title, text) = when {
        focusedPart != null -> resString(focusedPart.label) to resString(when (focusedPart) {
            GamePart.Video -> when {
                summary.count(GamePart.Video) == 0 -> Str.game_settings_video_none
                inGame -> Str.game_settings_video_in_game
                else -> Str.game_settings_video_own
            }
            GamePart.Emulation -> when {
                summary.count(GamePart.Emulation) == 0 -> Str.game_settings_emulation_none
                inGame -> Str.game_settings_emulation_in_game
                else -> Str.game_settings_emulation_own
            }
            GamePart.Audio -> when {
                summary.count(GamePart.Audio) == 0 -> Str.game_settings_audio_none
                inGame -> Str.game_settings_audio_in_game
                else -> Str.game_settings_audio_own
            }
            GamePart.Controls -> when {
                summary.count(GamePart.Controls) == 0 -> Str.game_settings_controls_none
                inGame -> Str.game_settings_controls_in_game
                else -> Str.game_settings_controls_own
            }
        }, name)
        focused == "reset" -> resString(Str.game_settings_reset_row) to
            (if (none) resString(Str.game_settings_nothing_to_reset, name) else resString(Str.game_settings_reset_help))
        focused == "copy" -> resString(Str.game_settings_copy_row) to
            (if (none) resString(Str.game_settings_nothing_to_copy, name) else resString(Str.game_settings_copy_help))
        else -> summary.changes.getOrNull(focused.removePrefix("ch").toIntOrNull() ?: -1)?.let {
            it.name to resString(Str.game_settings_change_help, it.value, it.allGames)
        } ?: ("" to "")
    }
    // One list with the panel beside it (approved 2026-11-11): a part's row shows what's changed in it.
    val globalLine = resString(Str.game_settings_value_global)
    val info = com.joeysretro.joey64.launcher.components.PanelInfo(title, text,
        lines = focusedPart?.let { p -> summary.changes.filter { it.part == p }.map { it.name to String.format(globalLine, it.value, it.allGames) } } ?: emptyList())
    val panel = com.joeysretro.joey64.launcher.components.rememberListPanel()
    Column(Modifier.fillMaxSize().padding(horizontal = s.margin).padding(top = 14.dp, bottom = 8.dp)) {
        com.joeysretro.joey64.launcher.components.PageHeader(resString(Str.game_options_game_settings)) { InfoChip(com.joeysretro.joey64.launcher.components.gameName(game.title), Drawables.ic_rail_controls) }
        Spacer(Modifier.height(12.dp))
        com.joeysretro.joey64.launcher.components.ListPanel(panel, info, listOf(Hint("A", resString(Str.hint_open)), Hint("B", resString(Str.hint_back))), onHints, Modifier.weight(1f)) {
        run {
            SectionLabel(resString(Str.game_settings_section_this_game))
            for (p in GamePart.entries) {
                JoeyRow(resString(p.label), Modifier.initialFocus(focused == p.name), value = resString(Str.game_settings_value_more, summary.partLabel(p)), sideways = true,
                    onFocused = { if (it) onFocused(p.name) }) { onOpen(p, null) }
            }
            SectionLabel(resString(Str.game_settings_section_all_of_it))
            JoeyRow(resString(Str.game_settings_reset_row), Modifier.initialFocus(focused == "reset"), enabled = !none, sideways = true,
                onFocused = { if (it) onFocused("reset") }) { if (!none) onReset() }
            JoeyRow(resString(Str.game_settings_copy_row), Modifier.initialFocus(focused == "copy"), value = "›", enabled = !none, sideways = true,
                onFocused = { if (it) onFocused("copy") }) { if (!none) onCopy() }
            SectionLabel(resString(Str.game_settings_section_changed))
            if (none) Text(resString(Str.game_settings_nothing_yet, name), style = JoeyTheme.type.note, color = c.textDim,
                modifier = Modifier.padding(horizontal = s.rowPadH, vertical = 6.dp))
            summary.changes.forEachIndexed { i, ch ->
                JoeyRow(ch.name, Modifier.initialFocus(focused == "ch$i"), value = ch.value, detail = resString(Str.game_settings_global_is, ch.allGames), sideways = true,
                    onFocused = { if (it) onFocused("ch$i") },
                    leading = { _ -> RowTag(resString(ch.part.label), c.textSecondary, c.chip) }) { onOpen(ch.part, ch.row) }
            }
        }
        }
    }
}

/** Reset's question, Copy's parts, the game picker and Replace's question (mockup screens 5-7). */
@Composable
private fun GamePopupsFor(game: GameRef, summary: GameSummary, model: GameSettingsModel, popup: GsPopup?,
                          onPopup: (GsPopup?) -> Unit, onChanged: () -> Unit, onCopied: (String) -> Unit) {
    val own = remember(summary) { GamePart.entries.filter { summary.count(it) > 0 }.toSet() }
    var picked by remember(summary) { mutableStateOf(own) }
    val words = com.joeysretro.joey64.launcher.text.rememberWords()
    fun rows(n: Int) = words.plural(Plurals.game_settings_rows, n, n)
    fun label(p: GamePart) = words.get(p.label)
    val and = words.get(Str.controls_list_and)
    val selectClose = listOf(Hint("A", words.get(Str.hint_select)), Hint("B", words.get(Str.hint_close)))
    fun copyTo(to: String, title: String) { model.copy(game.saveName, to, picked); onPopup(null); onChanged(); onCopied(title) }
    when (popup) {
        null -> {}
        GsPopup.Reset -> JoeyDialog(onDismiss = { onPopup(null) }, hints = selectClose, width = 470.dp) {
            Column {
                PopupTitle(resString(Str.game_settings_reset_title), resString(Str.game_settings_reset_text, com.joeysretro.joey64.launcher.components.gameName(game.title)))
                JoeyOption(resString(Str.game_settings_reset)) { model.reset(game.saveName); onPopup(null); onChanged() }
                JoeyOption(resString(Str.hint_cancel), Modifier.initialFocus()) { onPopup(null) }
            }
        }
        GsPopup.Copy -> JoeyDialog(onDismiss = { onPopup(null) }, hints = selectClose, width = 470.dp) {
            val fromPick = remember { PickReturn.take() }
            Column {
                PopupTitle(resString(Str.game_settings_copy_row), resString(Str.game_settings_copy_text, com.joeysretro.joey64.launcher.components.gameName(game.title)))
                GamePart.entries.forEachIndexed { i, p ->
                    val has = p in own
                    JoeyRow(label(p), if (i == 0 && !fromPick) Modifier.initialFocus() else Modifier,
                        value = resString(if (has && p in picked) Str.common_on else Str.common_off), enabled = has,
                        detail = if (has) rows(summary.count(p)) else resString(Str.game_settings_nothing_to_copy_part)) {
                        if (has) picked = if (p in picked) picked - p else picked + p
                    }
                }
                PopupDivider()
                JoeyOption(resString(Str.games_for_pick_game), Modifier.initialFocus(fromPick), value = "›", enabled = picked.isNotEmpty()) {
                    if (picked.isNotEmpty()) { PickReturn.armed = true; onPopup(GsPopup.PickGame) } }
            }
        }
        GsPopup.PickGame -> PickGamePopup(resString(Str.game_settings_pick_gets, shortTitle(com.joeysretro.joey64.launcher.components.gameName(game.title)), picked.sortedBy { it.ordinal }.joinToString(and) { label(it) }),
            onDismiss = { onPopup(GsPopup.Copy) }, excludeSave = game.saveName, excludeTitle = game.title) { save, title ->
            when {
                save == game.saveName -> onPopup(GsPopup.Copy)
                model.parts(save).any { it in picked } -> onPopup(GsPopup.Replace(save, title))
                else -> copyTo(save, title)
            }
        }
        is GsPopup.Replace -> {
            val theirs = remember(popup.to) { model.summary(popup.to) }
            val clash = picked.filter { theirs.count(it) > 0 || it in model.parts(popup.to) }.sortedBy { it.ordinal }
            val rest = picked.filter { it !in clash }.sortedBy { it.ordinal }
            val counts = clash.joinToString(and) { words.get(Str.game_settings_count_part, theirs.count(it).coerceAtLeast(1), label(it)) }
            val rowWord = words.get(if (clash.size == 1 && theirs.count(clash[0]) <= 1) Str.game_settings_row_word else Str.game_settings_rows_word)
            JoeyDialog(onDismiss = { onPopup(null) }, hints = selectClose, width = 470.dp) {
                Column {
                    PopupTitle(resString(Str.game_settings_replace_title, popup.title, clash.joinToString(and) { label(it) }),
                        resString(Str.game_settings_replace_text, com.joeysretro.joey64.launcher.components.gameName(popup.title), counts, rowWord, com.joeysretro.joey64.launcher.components.gameName(game.title)) +
                            if (rest.isEmpty()) "" else resString(if (rest.size == 1) Str.game_settings_replace_also_one else Str.game_settings_replace_also_more,
                                rest.joinToString(and) { label(it) }))
                    // Cancel focused: Replace overwrites another game's own settings (code audit 3, p2 L4), as Reset and Delete focus Keep.
                    JoeyOption(resString(Str.game_settings_replace_and_copy)) { copyTo(popup.to, popup.title) }
                    JoeyOption(resString(Str.hint_cancel), Modifier.initialFocus()) { onPopup(null) }
                }
            }
        }
    }
}
