package com.joeysretro.joey64.launcher.ingame

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.achievements.PopupSpot
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import com.joeysretro.joey64.launcher.theme.ThemeChoice
import com.joeysretro.joey64.onscreen.StatsCorner
import com.joeysretro.joey64.touch.TouchControlsLayer

/**
 * Every layer over the game in Android's stacking order (item 10 section 3), as one composable with
 * no platform type: Linux draws it as the root of its one scene; Android composes the same pieces
 * in its separate panel windows instead (GameOverlay), because SurfaceFlinger composites them.
 *
 * z (bottom to top): held picture, touch controls, badges/chip/stats, pop-ups, pause menu.
 * Layers 1, 3 and 4 take no pointer input; their bounds are reported to the model for tap-to-open.
 * The caller provides the popup host (item 6) and ScreenHost around this, and draws
 * PopupHostWindow above it. Pop-ups and badges follow Settings › Appearance › Pop-ups
 * ([popupTheme]); the pause menu follows Theme ([theme]).
 */
@Composable
fun InGameLayers(
    model: InGameUiModel,
    actions: PauseActions,
    theme: ThemeChoice = ThemeChoice.Dark,
    popupTheme: ThemeChoice = ThemeChoice.Dark,
    now: () -> Long = { System.currentTimeMillis() },
) {
    Box(Modifier.fillMaxSize()) {
        // 1: held picture, under everything (it stands in for the game picture).
        model.held.value?.let { HeldPictureLayer(it) }

        // 2: touch controls, only where a touchscreen exists (the host only sets them up there).
        model.touch.value?.let { frame ->
            if (frame.visible) TouchControlsLayer(
                frame.controls, frame.portrait, frame.opacity, frame.state,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 3: badges, net chip, stats.
        val badges = model.badges.value
        if (badges.shown) JoeyTheme(popupTheme) {
            SpotBox(model.badgeSpot) {
                Box(Modifier.onGloballyPositioned { model.badgeBox = it.boundsInWindow() }) {
                    ChallengeBadges(badges.files, badges.timers) { r -> model.timerBox = r }
                }
            }
            DisposableEffect(Unit) { onDispose { model.badgeBox = null; model.timerBox = null } }
        }
        val players = model.netPlayers.value
        if (players.isNotEmpty()) Box(
            Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 10.dp),
            contentAlignment = if (model.statsTopRight) Alignment.BottomEnd else Alignment.TopEnd,
        ) { NetChipView(players) }
        model.stats.value?.let { frame ->
            Box(
                Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 2.dp),
                contentAlignment = when (model.onScreen.corner) {
                    StatsCorner.TopRight -> Alignment.TopEnd
                    StatsCorner.TopLeft -> Alignment.TopStart
                    StatsCorner.BottomRight -> Alignment.BottomEnd
                    StatsCorner.BottomLeft -> Alignment.BottomStart
                },
            ) { StatsPanel(frame) }
        }

        // 4: pop-ups.
        model.popup.value?.let { p ->
            JoeyTheme(popupTheme) {
                SpotBox(model.popupSpot) {
                    Box(Modifier.onGloballyPositioned { model.popupBox = it.boundsInWindow() }) {
                        InGamePopupCard(p)
                    }
                }
                DisposableEffect(Unit) { onDispose { model.popupBox = null } }
            }
        }

        // 5: pause menu and its cards, in item 6's popup host (provided by the caller).
        model.screen?.let { s ->
            JoeyTheme(theme) {
                PausePopup(s, model.title, model.saveSlotName, now(), actions)
            }
        }
    }
}

/** [content] at a Pop-up/Badge place (GameOverlay.Across, full-panel: no cutout or TV safe area). */
@Composable
private fun SpotBox(spot: PopupSpot?, content: @Composable () -> Unit) {
    val align = when (spot) {
        PopupSpot.TopLeft -> Alignment.TopStart
        PopupSpot.TopMiddle -> Alignment.TopCenter
        PopupSpot.TopRight -> Alignment.TopEnd
        PopupSpot.BottomLeft -> Alignment.BottomStart
        PopupSpot.BottomMiddle -> Alignment.BottomCenter
        PopupSpot.BottomRight -> Alignment.BottomEnd
        null -> Alignment.TopStart
    }
    Box(Modifier.fillMaxSize(), contentAlignment = align) { content() }
}
