package com.joeysretro.joey64.launcher.ports

import com.joeysretro.joey64.launcher.library.GameStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Item 7: the Linux stand-ins are listed, so an item that lands its actual must delete one. */
class UnavailablePortsTest {
    @Test fun standInsAreNamedAndListed() {
        assertEquals(
            listOf(
                "NetworkStateUnavailable", "PickerStartsUnavailable", "AchievementsUnavailable",
                "NetplayUnavailable", "VoiceUnavailable", "StateRequestsUnavailable",
                "ReportsUnavailable", "CheatDownloadsUnavailable", "AppUpdaterUnavailable",
                "VideoHooksUnavailable",
            ),
            LibraryPorts.UNAVAILABLE,
        )
        // Signed out / idle / off: the rows they gate stay hidden, as on Android.
        assertNull(AchievementsUnavailable.account.value)
        assertTrue(NetplayUnavailable.idle)
        assertTrue(!ReportsUnavailable.on && ReportsUnavailable.asked)
        assertTrue(!CheatDownloadsUnavailable.available)
        assertTrue(!AppUpdaterUnavailable.available)
        assertTrue(NetworkStateUnavailable.hasInternet())
        assertTrue(!StateRequestsUnavailable.ringFor("abc"))
    }

    @Test fun deviceTreeModelStripsNul() {
        assertEquals("Anbernic RG ARC-D", deviceTreeModel("Anbernic RG ARC-D\u0000".encodeToByteArray()))
        assertNull(deviceTreeModel(byteArrayOf(0)))
        assertEquals(
            "Anbernic RG ARC-D",
            linuxModel(
                deviceTree = File.createTempFile("model", "").apply { writeBytes("Anbernic RG ARC-D\u0000".encodeToByteArray()) },
                dmi = File("/nonexistent/product_name"),
            ),
        )
    }

    /** Every GameStart field maps to the extra name Android sets (MainActivity's constants, pinned). */
    @Test fun gameStartExtraNames() {
        assertEquals("com.joeysretro.joey64.LOAD_STATE", GameStart.EXTRA_LOAD_STATE)
        assertEquals("com.joeysretro.joey64.CASUAL_STATE", GameStart.EXTRA_CASUAL_STATE)
        assertEquals("com.joeysretro.joey64.SOURCE_URI", GameStart.EXTRA_SOURCE_URI)
        assertEquals("com.joeysretro.joey64.SOURCE_NAME", GameStart.EXTRA_SOURCE_NAME)
        assertEquals("com.joeysretro.joey64.TITLE", GameStart.EXTRA_TITLE)
        assertEquals("com.joeysretro.joey64.MD5", GameStart.EXTRA_MD5)
        assertEquals("com.joeysretro.joey64.GAME_CODE", GameStart.EXTRA_GAME_CODE)
        assertEquals("com.joeysretro.joey64.STATE_RING", GameStart.EXTRA_STATE_RING)
        assertEquals("com.joeysretro.joey64.DD_CART", GameStart.EXTRA_DD_CART)
        assertEquals("com.joeysretro.joey64.PLAY_NOTE", GameStart.EXTRA_PLAY_NOTE)
        assertEquals("com.joeysretro.joey64.NETPLAY_HOST", GameStart.EXTRA_NETPLAY_HOST)
        assertEquals("com.joeysretro.joey64.NETPLAY_JOIN", GameStart.EXTRA_NETPLAY_JOIN)
        assertEquals("com.joeysretro.joey64.NETPLAY_NAME", GameStart.EXTRA_NETPLAY_NAME)
        assertEquals("com.joeysretro.joey64.NETPLAY_KEYS", GameStart.EXTRA_NETPLAY_KEYS)
        assertEquals("com.joeysretro.joey64.NETPLAY_KEY", GameStart.EXTRA_NETPLAY_KEY)
        assertEquals("com.joeysretro.joey64.launcher.IS_DISK", GameStart.EXTRA_IS_DISK)
        assertEquals("com.joeysretro.joey64.launcher.NEEDS_CART", GameStart.EXTRA_NEEDS_CART)
    }
}
