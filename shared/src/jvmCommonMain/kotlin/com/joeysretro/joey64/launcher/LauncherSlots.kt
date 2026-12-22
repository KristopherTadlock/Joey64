package com.joeysretro.joey64.launcher

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.joeysretro.joey64.controls.Macro
import com.joeysretro.joey64.touch.TouchControl
import com.joeysretro.joey64.touch.TouchSettings

/**
 * The pages other items move, passed into the shared router so it can be
 * shared before they are (item 7 section 2). Android passes the :app
 * composables, so Android shows exactly what it shows now; on Linux a
 * null slot hides its place and the rows that open it. Each later item
 * fills its slot with the shared screen and deletes the slot.
 *
 * Item 8 deleted the controls/gameControls/paks/newControllerHost slots
 * (those screens are shared now). Left: netplay (item 12) and the touch
 * layout editor (item 10; the touch settings page is shared, its edit
 * rows do nothing on Linux until the editor moves).
 */
class LauncherSlots(
    val touchEditor: (@Composable (TouchEditorArgs) -> Unit)? = null,
    val netplayPage: (@Composable (NetplayArgs) -> Unit)? = null,
    val netplayPopups: (@Composable (LibraryModel) -> Unit)? = null,
) {
    class TouchEditorArgs(
        val portrait: Boolean,
        val start: TouchSettings,
        val resetTo: TouchSettings,
        val opacity: Int,
        val macros: List<Macro>,
        val inGame: Boolean,
        val macrosPopup: @Composable (onClose: () -> Unit) -> Unit,
        val onDone: (List<TouchControl>?, Boolean) -> Unit,
    )
    class NetplayArgs(
        val model: LibraryModel,
        val onHints: (List<com.joeysretro.joey64.launcher.components.Hint>) -> Unit,
        val onClose: () -> Unit,
    )
}

val LocalLauncherSlots = staticCompositionLocalOf { LauncherSlots() }
