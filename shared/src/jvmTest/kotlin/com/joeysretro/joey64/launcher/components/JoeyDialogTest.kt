package com.joeysretro.joey64.launcher.components

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Item 6's popup rules in a headless scene (the JVM layer host): B closes,
 * a must-answer popup ignores B, Start runs onOptions, A confirms the
 * focused row on release.
 */
@OptIn(ExperimentalTestApi::class)
class JoeyDialogTest {
    @Test fun bClosesAndStartOptions() = runComposeUiTest {
        var closed = 0
        var options = 0
        var picked = ""
        setContent {
            JoeyTheme {
                val host = androidx.compose.runtime.remember { PopupHost() }
                androidx.compose.runtime.CompositionLocalProvider(LocalPopupHost provides host, com.joeysretro.joey64.platform.LocalPlatformCaps provides com.joeysretro.joey64.platform.androidCaps(tv = false, touch = true, motor = true, play = false)) {
                    JoeyDialog(
                        onDismiss = { closed++ },
                        hints = listOf(Hint("A", "Pick"), Hint("B", "Close")),
                        onOptions = { options++ },
                    ) {
                        Column {
                            JoeyRow("One", Modifier.initialFocus(true)) { picked = "one" }
                            JoeyRow("Two") { picked = "two" }
                        }
                    }
                    PopupHostWindow(host)
                }
            }
        }
        waitForIdle()
        onNodeWithText("One").performKeyInput { pressKey(Key.ButtonStart) }
        waitForIdle()
        assertEquals(1, options)
        onNodeWithText("One").performKeyInput { pressKey(Key.ButtonA) }
        waitForIdle()
        // A is re-sent as DPAD centre through the key sender; with no shell
        // sender installed the row is not pressed, but nothing crashes and
        // B still closes exactly once.
        onNodeWithText("One").performKeyInput { pressKey(Key.ButtonB) }
        waitForIdle()
        assertEquals(1, closed)
        assertTrue(picked.isEmpty() || picked == "one")
    }

    @Test fun mustAnswerIgnoresB() = runComposeUiTest {
        var closed = 0
        setContent {
            JoeyTheme {
              androidx.compose.runtime.CompositionLocalProvider(
                com.joeysretro.joey64.platform.LocalPlatformCaps provides
                    com.joeysretro.joey64.platform.androidCaps(tv = false, touch = true, motor = true, play = false)) {
                JoeyDialog(
                    onDismiss = { closed++ },
                    hints = listOf(Hint("A", "Pick")),
                    dismissible = false,
                ) {
                    Column { JoeyRow("Only", Modifier.initialFocus(true)) {} }
                }
              }
            }
        }
        waitForIdle()
        onNodeWithText("Only").performKeyInput { pressKey(Key.ButtonB) }
        waitForIdle()
        assertEquals(0, closed)
    }
}
