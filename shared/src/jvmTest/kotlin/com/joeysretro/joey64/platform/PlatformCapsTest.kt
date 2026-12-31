package com.joeysretro.joey64.platform

import com.joeysretro.joey64.launcher.screens.RowGate
import com.joeysretro.joey64.launcher.screens.shown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 8 section 1: the caps builders reproduce each platform's rows exactly. */
class PlatformCapsTest {
    @Test fun androidPhone() {
        val c = androidCaps(tv = false, touch = true, motor = true, play = false)
        assertEquals(PlatformKind.Android, c.kind)
        assertFalse(c.tv); assertTrue(c.touchscreen); assertTrue(c.deviceMotor)
        assertTrue(c.displayCutout); assertTrue(c.screenTurn)
        assertTrue(c.updateCheck); assertTrue(c.selfInstall); assertTrue(c.userDrivers)
        assertTrue(c.audioFocus); assertTrue(c.thermalGovernor); assertTrue(c.raOfflineProxy); assertTrue(c.notificationAsk)
    }

    @Test fun androidTv() {
        val c = androidCaps(tv = true, touch = false, motor = false, play = false)
        assertTrue(c.tv); assertFalse(c.touchscreen); assertFalse(c.deviceMotor)
        assertFalse(c.displayCutout); assertFalse(c.screenTurn)
        assertTrue(c.updateCheck); assertTrue(c.userDrivers)
    }

    @Test fun androidPlay() {
        val c = androidCaps(tv = false, touch = true, motor = true, play = true)
        assertFalse(c.updateCheck); assertFalse(c.userDrivers)
        assertTrue(c.selfInstall); assertTrue(c.displayCutout); assertTrue(c.screenTurn)
    }

    @Test fun linux() {
        val c = linuxCaps(touchscreen = true, deviceMotor = false)
        assertEquals(PlatformKind.Linux, c.kind)
        assertFalse(c.tv); assertTrue(c.touchscreen); assertFalse(c.deviceMotor)
        assertFalse(c.displayCutout); assertFalse(c.screenTurn)
        assertTrue(c.updateCheck); assertFalse(c.selfInstall); assertFalse(c.userDrivers)
        assertFalse(c.audioFocus); assertFalse(c.thermalGovernor); assertFalse(c.raOfflineProxy); assertFalse(c.notificationAsk)
        val docked = linuxCaps(touchscreen = false, deviceMotor = true, tv = true, screenTurn = true)
        assertTrue(docked.tv); assertTrue(docked.screenTurn); assertFalse(docked.displayCutout)
    }

    @Test fun rowGatesReadCaps() {
        val linux = linuxCaps(touchscreen = false, deviceMotor = false)
        assertTrue(RowGate.Always.shown(linux))
        assertTrue(RowGate.UpdateCheck.shown(linux))
        for (g in listOf(RowGate.Turn, RowGate.Cutout, RowGate.Drivers, RowGate.AudioFocus, RowGate.Thermal, RowGate.NotificationAsk))
            assertFalse("$g hidden on Linux", g.shown(linux))
        val phone = androidCaps(tv = false, touch = true, motor = true, play = false)
        for (g in RowGate.entries - RowGate.AsyncShaders) assertTrue("$g shown on a phone", g.shown(phone))
    }
}
