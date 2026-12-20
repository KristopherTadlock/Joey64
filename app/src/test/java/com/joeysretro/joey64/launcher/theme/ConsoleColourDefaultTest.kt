package com.joeysretro.joey64.launcher.theme

import com.joeysretro.joey64.launcher.settings.LauncherSettings
import org.junit.Assert.assertEquals
import org.junit.Test

/** Split from ConsoleColourTest (now in :shared jvmTest): LauncherSettings is :app's. */
class ConsoleColourDefaultTest {
    @Test fun existingInstallsKeepTheirTheme() {
        assertEquals(ConsoleColour.Joey64, LauncherSettings().consoleColour)
    }
}
