package com.joeysretro.joey64.launcher.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.JoeyRow
import com.joeysretro.joey64.launcher.components.PickerTick
import com.joeysretro.joey64.launcher.components.PopupDivider
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.text.resString
import kotlinx.coroutines.launch

/**
 * The library's Sort by (Settings › Library's row, and the Library's Sort chip by the filter: approved as drawn
 * 2026-11-12, scratchpad build_sortchip.py / sortchip_mock.png, one setting in both places): the four sorts, the
 * one in use ticked (A picks it and closes), then Favourites first (A switches it).
 */
@Composable
fun LibrarySortPopup(onDismiss: () -> Unit) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val scope = rememberCoroutineScope()
    val store = remember { com.joeysretro.joey64.launcher.settings.SettingsStore(platform.dirs) }
    val s = store.settings.collectAsState(initial = com.joeysretro.joey64.launcher.settings.lastSettings).value ?: return
    fun set(block: suspend com.joeysretro.joey64.launcher.settings.SettingsStore.() -> Unit) { scope.launch { store.block() } }
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("A", resString(Str.hint_select)), Hint("B", resString(Str.hint_close))), width = 470.dp) {
        Column {
            PopupTitle(resString(Str.library_tab_row_sort))
            for (by in com.joeysretro.joey64.launcher.library.SortBy.entries) JoeyRow(resString(sortLabel(by)), Modifier.initialFocus(by == s.sortBy), detail = resString(by.detail),
                trailing = if (by == s.sortBy) { _ -> PickerTick() } else null) { set { setSortBy(by) }; onDismiss() }
            PopupDivider()
            JoeyRow(resString(Str.library_tab_favourites_first), detail = resString(Str.library_tab_favourites_first_detail),
                value = if (s.favouritesFirst) resString(Str.common_on) else resString(Str.common_off),
                sideways = true) { set { setFavouritesFirst(!s.favouritesFirst) } }
        }
    }
}

