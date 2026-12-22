package com.joeysretro.joey64.linux.game

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.joeysretro.joey64.game.GameLaunch
import com.joeysretro.joey64.game.GamePlay
import com.joeysretro.joey64.game.StartPick
import com.joeysretro.joey64.launcher.components.LocalPopupHost
import com.joeysretro.joey64.launcher.components.PopupHost
import com.joeysretro.joey64.launcher.components.PopupHostWindow
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.screens.PickStartPopup
import com.joeysretro.joey64.launcher.settings.SettingsStore
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import com.joeysretro.joey64.states.GameStates

/**
 * "Pick where to start" for a game a frontend starts (Settings › Saves ›
 * Continue on Play: Ask). On Android it is a pop-up of the game screen;
 * here it has the shell's window to itself, before the game's is opened,
 * because the host shows nothing over a game that doesn't run yet.
 */
class AskStart private constructor(
    private val platform: JoeyPlatform,
    private val launch: GameLaunch,
    private val states: List<GameStates.SlotFile>,
) {
    /** What starts; null: B, or no answer: nothing does. */
    var answer: GameLaunch? = null
        private set

    @Composable
    fun Content(done: () -> Unit) {
        val settings by remember { SettingsStore(platform.dirs) }.settings.collectAsState(initial = null)
        val popups = remember { PopupHost() }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val s = settings ?: return@Box
            JoeyTheme(s.theme) {
                CompositionLocalProvider(LocalPopupHost provides popups) {
                    PickStartPopup(launch.title ?: GamePlay.saveNameOf(launch), states, null, null) { slot, always ->
                        answer = slot?.let { StartPick.answered(platform, launch, it, always) }
                        done()
                    }
                    PopupHostWindow(popups)
                }
            }
        }
    }

    companion object {
        /** The question [launch] has to be asked first; null when it needs none. */
        fun of(platform: JoeyPlatform, launch: GameLaunch): AskStart? =
            StartPick.toAsk(platform, launch)?.let { AskStart(platform, launch, it) }
    }
}
