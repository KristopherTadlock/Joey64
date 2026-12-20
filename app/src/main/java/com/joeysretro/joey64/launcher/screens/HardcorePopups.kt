package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.Str
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.initialFocus

/** How a game picked to start from a state starts with Hardcore wanted: in Casual from the state, or fresh in Hardcore. */
enum class HardcoreStart { Casual, Fresh }

/**
 * "Play from this state?" (approved part B mockup 2026-11-16, screen 5): Hardcore is wanted and the user picked a state to
 * start from (Saves › Play from here, or a slot in Play's "Pick where to start"). Hardcore doesn't load states, so it
 * asks: Play from here in Casual (focused; this play only), Start fresh in Hardcore, Cancel (null, B too).
 * [state]: "Slot 3 · Today, 2:02 pm". It takes the place of the popup it came from.
 */
@Composable
fun PlayFromStateCard(state: String, onAnswer: (HardcoreStart?) -> Unit) {
    JoeyDialog(onDismiss = { onAnswer(null) }, hints = listOf(Hint("A", stringResource(Str.hint_select)), Hint("B", stringResource(Str.hint_cancel))), width = 470.dp) {
        Column {
            PopupTitle(stringResource(Str.hcstate_title), stringResource(Str.hcstate_sub, state))
            JoeyRow(stringResource(Str.hcstate_casual), Modifier.initialFocus(), detail = stringResource(Str.hcstate_casual_detail)) {
                onAnswer(HardcoreStart.Casual)
            }
            JoeyRow(stringResource(Str.hcstate_fresh), detail = stringResource(Str.hcstate_fresh_detail)) { onAnswer(HardcoreStart.Fresh) }
            JoeyRow(stringResource(Str.hcstate_cancel)) { onAnswer(null) }
        }
    }
}
