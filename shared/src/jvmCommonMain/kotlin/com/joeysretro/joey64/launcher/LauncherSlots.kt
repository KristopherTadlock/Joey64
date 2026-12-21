package com.joeysretro.joey64.launcher

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.joeysretro.joey64.launcher.components.ControlsBack
import com.joeysretro.joey64.launcher.components.ControlsSink
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.gamesettings.GameRef
import com.joeysretro.joey64.launcher.screens.SettingsTab

/**
 * Item 7 section 2: the pages other items move, passed into the shared
 * router so it can be shared before they are. Android passes the :app
 * composables, so Android shows exactly what it shows now; on Linux a
 * null slot hides its place and the rows that open it. Each later item
 * fills its slot with the shared screen and deletes the slot.
 */
class LauncherSlots(
    val controls: (@Composable (ControlsArgs) -> Unit)? = null,
    val gameControls: (@Composable (GameControlsArgs) -> Unit)? = null,
    val paks: (@Composable (saveName: String, title: String, onClose: () -> Unit) -> Unit)? = null,
    val newControllerHost: (@Composable (enabled: Boolean) -> Unit)? = null,
    val netplayPage: (@Composable (NetplayArgs) -> Unit)? = null,
    val netplayPopups: (@Composable (LibraryModel) -> Unit)? = null,
) {
    class ControlsArgs(
        val onHints: (List<Hint>) -> Unit,
        val onSearchPick: (SettingsTab, String) -> Unit,
        val back: ControlsBack?,
        val onClose: () -> Unit,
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
