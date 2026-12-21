package com.joeysretro.joey64.linux.proof

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.launcher.components.BarFocus
import com.joeysretro.joey64.launcher.components.FocusLanding
import com.joeysretro.joey64.launcher.components.LocalFocusLanding
import com.joeysretro.joey64.launcher.components.LauncherRail
import com.joeysretro.joey64.launcher.components.RailLayout
import com.joeysretro.joey64.launcher.components.RailPlace
import com.joeysretro.joey64.launcher.layout.ProvideScreenLayout
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import com.joeysretro.joey64.launcher.theme.ThemeChoice

/**
 * The proof screen (design section 6): the real shared theme, layout and
 * rail, with the library grid prototype in the content box. A on a tile
 * starts the stand-in game mode; B in the grid is the shell's back (in
 * launcher mode: nothing, as Android's library root; the shell decides).
 *
 * Direction keys the grid does not consume (top row Up, edge Left/Right)
 * move focus through the focus manager, as Android's framework would.
 * Enter is left to pressable/clickable.
 */
@Composable
fun ProofApp(
    games: List<ProofGame>,
    fonts: ProofFonts,
    state: ProofState,
    onPlay: (ProofGame) -> Unit,
    onBack: () -> Unit,
) {
    JoeyTheme(ThemeChoice.Dark) {
        val c = JoeyTheme.colors
        val focusManager = LocalFocusManager.current
        // The landing initialFocus reads: without it nothing holds focus
        // and pad keys go nowhere (Android's pages provide it).
        CompositionLocalProvider(LocalFocusLanding provides remember { FocusLanding() }) {
        ProvideScreenLayout(Modifier.fillMaxSize().background(c.page)) {
            Box(
                Modifier.fillMaxSize().onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.key) {
                        Key.Back, Key.Escape -> { onBack(); true }
                        Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
                        Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                        Key.DirectionLeft -> focusManager.moveFocus(FocusDirection.Left)
                        Key.DirectionRight -> focusManager.moveFocus(FocusDirection.Right)
                        else -> false
                    }
                }
            ) {
                val barFocus = remember { BarFocus() }
                RailLayout(
                    rail = { bottom ->
                        LauncherRail(RailPlace.Library, barFocus, bottom = bottom)
                    },
                ) {
                    ProofLibrary(games, fonts, state, onPlay = onPlay)
                }
            }
        }
        }
    }
}

/**
 * The stand-in game mode (design section 9): one Compose frame, a title
 * over a dark background, waiting for B. The real host is item 2/3.
 */
@Composable
fun GameProofApp(title: String, fonts: ProofFonts, onBack: () -> Unit) {
    JoeyTheme(ThemeChoice.Dark) {
        val c = JoeyTheme.colors
        Box(
            Modifier.fillMaxSize().background(c.page)
                .onKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        (event.key == Key.Back || event.key == Key.Escape)
                    ) {
                        onBack(); true
                    } else false
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                title.ifBlank { "Joey64" },
                style = JoeyTheme.type.pageTitle.copy(fontFamily = fonts.title),
                color = c.text,
                modifier = Modifier.padding(24.dp),
            )
        }
    }
}
