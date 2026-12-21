package com.joeysretro.joey64.launcher

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.joeysretro.joey64.launcher.components.ControlsBack
import com.joeysretro.joey64.launcher.components.ControlsSink
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.controls.Control
import com.joeysretro.joey64.launcher.gamesettings.GamePart
import com.joeysretro.joey64.launcher.gamesettings.GameRef
import com.joeysretro.joey64.launcher.screens.SettingsTab
import com.joeysretro.joey64.launcher.update.UpdateModel

/**
 * Item 7 section 2: the pages other items move, passed into the shared
 * router so it can be shared before they are. Android passes the :app
 * composables, so Android shows exactly what it shows now; on Linux a
 * null slot hides its place and the rows that open it. Each later item
 * fills its slot with the shared screen and deletes the slot.
 */
class LauncherSlots(
    val settings: (@Composable (SettingsArgs) -> Unit)? = null,
    val controls: (@Composable (ControlsArgs) -> Unit)? = null,
    val gameSettingsTab: (@Composable (GameSettingsTabArgs) -> Unit)? = null,
    val gameControls: (@Composable (GameControlsArgs) -> Unit)? = null,
    val paks: (@Composable (saveName: String, title: String, onClose: () -> Unit) -> Unit)? = null,
    val settingsSearch: (@Composable (gameSave: String?, onDismiss: () -> Unit, onPick: (SettingsTab, String, List<String>) -> Unit) -> Unit)? = null,
    val newControllerHost: (@Composable (enabled: Boolean) -> Unit)? = null,
    val netplayPage: (@Composable (NetplayArgs) -> Unit)? = null,
    val netplayPopups: (@Composable (LibraryModel) -> Unit)? = null,
) {
    class SettingsArgs(
        val updates: UpdateModel,
        val library: LibraryModel,
        val onHints: (List<Hint>) -> Unit,
        val onImport: () -> Unit,
        val onFzImport: () -> Unit,
        val startTab: SettingsTab,
        val startRow: String?,
        val startTarget: Pair<String, String>?,
        val startSeek: String?,
        val onClose: () -> Unit,
    )
    class ControlsArgs(
        val onHints: (List<Hint>) -> Unit,
        val onSearchPick: (SettingsTab, String) -> Unit,
        val back: ControlsBack?,
        val onClose: () -> Unit,
    )
    class GameSettingsTabArgs(
        val game: GameRef,
        val part: GamePart,
        val start: String?,
        val onHints: (List<Hint>) -> Unit,
        val onControl: (((Control) -> Boolean)?) -> Unit,
        val onPicturePanel: ((String) -> Unit)?,
        val onTabsFocused: (Boolean) -> Unit,
        val onInsideChoices: (Boolean) -> Unit,
        val inGame: Boolean,
        val onTab: (GamePart) -> Unit,
    )
    class GameControlsArgs(
        val saveName: String,
        val title: String,
        val player: Int,
        val sink: ControlsSink,
        val onHints: (List<Hint>) -> Unit,
        val inGame: Boolean,
        val onSearch: (() -> Unit)?,
    )
    class NetplayArgs(
        val model: LibraryModel,
        val onHints: (List<Hint>) -> Unit,
        val onClose: () -> Unit,
    )
}

val LocalLauncherSlots = staticCompositionLocalOf { LauncherSlots() }
