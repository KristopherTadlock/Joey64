package com.joeysretro.joey64.launcher.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.Drawables
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.audio.AudioKey
import com.joeysretro.joey64.launcher.LauncherSlots
import com.joeysretro.joey64.launcher.components.ControlsSink
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.InfoChip
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.gameName
import com.joeysretro.joey64.launcher.controls.Control
import com.joeysretro.joey64.launcher.gamesettings.GamePart
import com.joeysretro.joey64.launcher.gamesettings.GameRef
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.launcher.theme.JoeyTheme

/** Android's Game settings pieces that stay in :app until items 8 and 10 (item 7 slots). */

/** Game settings over the paused game (mockup screen 9): the same page without the rail. B on the page goes back to the pause menu. */
@Composable
fun InGameGameSettings(game: GameRef, onPictureChanged: () -> Unit = {}, onClose: () -> Unit) {
    val sink = remember { ControlsSink() }
    var hints by remember { mutableStateOf(emptyList<Hint>()) }
    // Video's Shader, Sides or Overlay row: the Picture panel over the game instead of this page; back on its row.
    var panel by remember { mutableStateOf<String?>(null) }
    var back by remember { mutableStateOf<String?>(null) }
    panel?.let { row ->
        if (row == "crop") CropPanel(game.saveName) { back = row; panel = null }
        else if (row == "tex") TexPanel(game.saveName) { back = row; panel = null }
        else PicturePanel(game.saveName, row, onPictureChanged) { back = row; panel = null }
        return
    }
    JoeyDialog(
        onDismiss = onClose,
        hints = hints,
        fullScreen = true,
        interceptBack = { sink.onBack() },
        onPadButton = { code -> com.joeysretro.joey64.launcher.controls.Controls.intentFor(code)?.let { sink.onControl(it) } },
    ) {
        GameSettingsContent(game, inGame = true, sink = sink, onHints = { hints = it },
            startView = back?.let { GsView.Tabs(GamePart.Video, it) } ?: GsView.Page, onPicturePanel = { panel = it })
    }
}


/** Settings' Video, Emulation and Audio tabs, set to the game: no other tabs, the game's name in the header. */
@Composable
fun GameSettingsTabSlot(args: LauncherSlots.GameSettingsTabArgs) {
    val game = args.game
    val v = GsView.Tabs(args.part, args.start)
    val onHints = args.onHints
    val onControl = args.onControl
    val onPicturePanel = args.onPicturePanel
    val onTabsFocused = args.onTabsFocused
    val onInsideChoices = args.onInsideChoices
    val inGame = args.inGame
    val onTab = args.onTab
    val c = JoeyTheme.colors
    val s = JoeyTheme.spacing
    val parts = TAB_PARTS
    Column(Modifier.fillMaxSize().padding(horizontal = s.margin).padding(top = 14.dp, bottom = 8.dp)) {
        com.joeysretro.joey64.launcher.components.PageHeader(resString(Str.rail_settings)) { InfoChip(com.joeysretro.joey64.launcher.components.gameName(game.title), Drawables.ic_sliders, on = true) }
        // The tab row has focus: its own hints; the tab's come back when focus goes down (2026-11-09, D-pad tabs).
        var onTabs by remember { mutableStateOf(false) }
        val words = com.joeysretro.joey64.launcher.text.rememberWords()
        var pageHints by remember { mutableStateOf(listOf(Hint("B", words.get(Str.hint_back)))) }
        LaunchedEffect(onTabs, pageHints, words) {
            onHints(if (onTabs) listOf(Hint("A", words.get(Str.hint_open)), Hint("B", words.get(Str.hint_back))) else withSearchHint(words, pageHints))
            onInsideChoices(!onTabs && insideChoices(words, pageHints))
        }
        var focusedPart by remember { mutableStateOf(v.part) }
        SettingsTabs(parts.map { resString(it.label) }, parts.indexOf(v.part), onFocused = { onTabs = it; onTabsFocused(it) },
            onTabFocused = { focusedPart = parts[it] }) { onTab(parts[it]) }
        // The tab row has focus: the panel shows the tab's own help (F5), as Settings' tab row does.
        val tabHelp = if (onTabs) com.joeysretro.joey64.launcher.components.PanelInfo(resString(focusedPart.label), resString(Str.settings_help_and_tab_row, resString(when (focusedPart) {
            GamePart.Emulation -> Str.game_settings_tab_emulation_help
            GamePart.Audio -> Str.game_settings_tab_audio_help
            else -> Str.game_settings_tab_video_help
        }), resString(TAB_ROW_HELP))) else com.joeysretro.joey64.launcher.components.LocalPanelHelp.current
        androidx.compose.runtime.CompositionLocalProvider(com.joeysretro.joey64.launcher.components.LocalPanelHelp provides tabHelp) {
        key(v) {
            val onHints: (List<Hint>) -> Unit = { pageHints = it }
            when (v.part) {
                GamePart.Emulation -> EmulationTab(game.saveName, onHints, onControl, Modifier.weight(1f),
                    start = v.start?.let { r -> com.joeysretro.joey64.emulation.EmuKey.entries.firstOrNull { it.name == r } }, inGame = inGame)
                GamePart.Audio -> AudioTab(game.saveName, onHints, onControl, Modifier.weight(1f),
                    start = v.start?.let { r -> AudioKey.entries.firstOrNull { it.name == r } })
                else -> VideoTab(game.saveName, onHints, onControl, Modifier.weight(1f), start = v.start, onPicturePanel = onPicturePanel)
            }
        }
        }
    }
}

