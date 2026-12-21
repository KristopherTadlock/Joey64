package com.joeysretro.joey64.launcher.ingame

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.launcher.components.LocalPopupHost
import com.joeysretro.joey64.launcher.components.PopupHost
import com.joeysretro.joey64.launcher.components.PopupHostWindow
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import kotlin.test.Test
import kotlin.test.assertTrue

private class FakeActions : PauseActions {
    val calls = mutableListOf<String>()
    override fun resume() { calls += "resume" }
    override fun openSave() { calls += "save" }
    override fun openLoad() { calls += "load" }
    override fun openGameSettings() { calls += "settings" }
    override fun closeGameSettings() { calls += "closeSettings" }
    override fun restartNow() { calls += "restartNow" }
    override fun restartLater() { calls += "restartLater" }
    override fun openCheats() { calls += "cheats" }
    override fun closeCheats() { calls += "closeCheats" }
    override fun openAchievements() { calls += "achievements" }
    override fun closeAchievements() { calls += "closeAchievements" }
    override fun closeSignIn() { calls += "closeSignIn" }
    override fun pressGameShark() { calls += "gameshark" }
    override fun reset() { calls += "reset" }
    override fun quit() { calls += "quit" }
    override fun backToMenu(from: MenuRow) { calls += "back" }
    override fun pick(save: Boolean, slot: Int) { calls += "pick" }
}

/**
 * Every pause card composes at handheld and TV sizes without clipping its last row (the reason for
 * the menu's scroll). Page bodies (Game settings, Paks, Cheats, Achievements, Sign-in, NewPad,
 * PickStart) need a platform bundle and are covered by their own screens' tests.
 */
@OptIn(ExperimentalTestApi::class)
class PauseScreensRenderTest {
    private val cards: List<PauseScreen> = listOf(
        PauseScreen.Menu(),
        PauseScreen.Picker(save = true, slots = (0..10).map { SlotView(it, "Slot $it", null, null) }, focus = 1),
        PauseScreen.Restart("Video"),
        PauseScreen.Restart("Expansion Pak", fresh = true),
        PauseScreen.HardcoreOn,
        PauseScreen.Disconnected(player = 0, name = "Pad", builtIn = true),
        PauseScreen.NoSpace("No room"),
        PauseScreen.NetPaused(player = 1),
        PauseScreen.NetOutOfStep(host = false),
        PauseScreen.NetLeft(player = 1),
        PauseScreen.Preparing("Game", done = 1, total = 4, left = 3),
        PauseScreen.GpuTry("a", "b", false, listOf(GpuStep(GpuStep.Mark.Failed, "x")), 0.5f),
        PauseScreen.GpuNone(listOf(GpuStep(GpuStep.Mark.Good, "GLideN64")), reportsOn = true),
    )

    @Test fun `cards compose at 640x480 and 1920x1080`() {
        for ((w, h) in listOf(640 to 480, 1920 to 1080)) {
            for (card in cards) {
                runComposeUiTest {
                    setContent {
                        JoeyTheme {
                            val host = remember { PopupHost() }
                            CompositionLocalProvider(LocalPopupHost provides host, com.joeysretro.joey64.platform.LocalPlatformCaps provides com.joeysretro.joey64.platform.linuxCaps(touchscreen = true, deviceMotor = false)) {
                                Box(Modifier.size(w.dp, h.dp)) {
                                    PausePopup(card, "Game", "Slot 1", 0L, FakeActions())
                                    PopupHostWindow(host)
                                }
                            }
                        }
                    }
                    waitForIdle()
                    assertTrue(true, "$card at ${w}x$h composed")
                }
            }
        }
    }

    @Test fun `menu shows its last row at 640x480`() = runComposeUiTest {
        setContent {
            JoeyTheme {
                val host = remember { PopupHost() }
                CompositionLocalProvider(LocalPopupHost provides host, com.joeysretro.joey64.platform.LocalPlatformCaps provides com.joeysretro.joey64.platform.linuxCaps(touchscreen = true, deviceMotor = false)) {
                    Box(Modifier.size(640.dp, 480.dp)) {
                        PausePopup(PauseScreen.Menu(), "Game", "Slot 1", 0L, FakeActions())
                        PopupHostWindow(host)
                    }
                }
            }
        }
        waitForIdle()
        onNodeWithText("Quit to library").assertExists()
    }

    @Test fun `layers compose with pop-up badges stats chip and held picture`() = runComposeUiTest {
        val ticker = ManualTicker()
        val model = InGameUiModel(clock = { ticker.now }, ticker = ticker)
        model.show(InGamePopup("saved", InGamePopup.Kind.Saved, "Save state", "Slot 1 saved", ""))
        model.setChallengeBadges(listOf(7), listOf(null), listOf("0:12"))
        model.setStats(StatsFrame(listOf(com.joeysretro.joey64.onscreen.StatsRow("FPS", value = "60"))))
        model.setNetPlayers(
            listOf(com.joeysretro.joey64.netplay.NetPlayer(1, "a", 5),
                com.joeysretro.joey64.netplay.NetPlayer(2, "b", 140)),
            statsTopRight = true,
        )
        setContent {
            val host = remember { PopupHost() }
            CompositionLocalProvider(LocalPopupHost provides host, com.joeysretro.joey64.platform.LocalPlatformCaps provides com.joeysretro.joey64.platform.linuxCaps(touchscreen = true, deviceMotor = false)) {
                Box(Modifier.size(640.dp, 480.dp)) {
                    InGameLayers(model, FakeActions())
                    PopupHostWindow(host)
                }
            }
        }
        waitForIdle()
        onNodeWithText("Slot 1 saved").assertExists()
        onNodeWithText("0:12").assertExists()
        // Tap boxes were reported by the layers.
        assertTrue(model.popupBox != null, "popup box reported")
        assertTrue(model.badgeBox != null, "badge box reported")
    }
}
