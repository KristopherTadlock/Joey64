package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.platform.androidCaps
import com.joeysretro.joey64.platform.linuxCaps
import org.junit.Assert.assertEquals
import org.junit.Test

/** Item 8 section 3: each RowGate reads exactly its one capability. */
class SettingsRowsTest {
    private fun shown(caps: com.joeysretro.joey64.platform.PlatformCaps) =
        RowGate.entries.filter { it.shown(caps) }.toSet()

    @Test fun phoneShowsEveryGate() {
        assertEquals(RowGate.entries.toSet(),
            shown(androidCaps(tv = false, touch = true, motor = true, play = false)))
    }

    @Test fun tvHidesTurnAndCutoutOnly() {
        assertEquals(RowGate.entries.toSet() - RowGate.Turn - RowGate.Cutout,
            shown(androidCaps(tv = true, touch = false, motor = false, play = false)))
    }

    @Test fun playHidesUpdateCheckAndDriversOnly() {
        assertEquals(RowGate.entries.toSet() - RowGate.UpdateCheck - RowGate.Drivers,
            shown(androidCaps(tv = false, touch = true, motor = true, play = true)))
    }

    @Test fun linuxShowsAlwaysAndUpdateCheckOnly() {
        assertEquals(setOf(RowGate.Always, RowGate.UpdateCheck),
            shown(linuxCaps(touchscreen = true, deviceMotor = true)))
    }

    @Test fun linuxDockedTurnShowsTurnRow() {
        assertEquals(setOf(RowGate.Always, RowGate.UpdateCheck, RowGate.Turn),
            shown(linuxCaps(touchscreen = false, deviceMotor = false, tv = true, screenTurn = true)))
    }
}
