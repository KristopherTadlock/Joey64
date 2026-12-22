package com.joeysretro.joey64.launcher.theme

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Item 13 section 8: Match system follows LocalSystemTheme (the platform's
 * SystemTheme actual), and on the JVM target — Linux — the platform
 * default is Dark.
 */
@OptIn(ExperimentalTestApi::class)
class ThemeTest {
    @Test fun darkAndLightAreThemselves() = runComposeUiTest {
        var dark: Boolean? = null
        var light: Boolean? = null
        setContent {
            dark = isDark(ThemeChoice.Dark)
            light = isDark(ThemeChoice.Light)
        }
        waitForIdle()
        assertEquals(true, dark)
        assertEquals(false, light)
    }

    @Test fun matchSystemFollowsProvider() = runComposeUiTest {
        var provided: Boolean? = null
        setContent {
            CompositionLocalProvider(LocalSystemTheme provides false) {
                provided = isDark(ThemeChoice.MatchSystem)
            }
        }
        waitForIdle()
        assertFalse(provided!!)
    }

    @Test fun matchSystemDefaultsDarkOnJvm() = runComposeUiTest {
        var match: Boolean? = null
        setContent {
            match = isDark(ThemeChoice.MatchSystem)
        }
        waitForIdle()
        assertTrue(match!!)
    }
}
