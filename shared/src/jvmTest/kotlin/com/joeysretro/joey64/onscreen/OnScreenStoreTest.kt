package com.joeysretro.joey64.onscreen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Item 8: OnScreenStore in shared code, same file (`files/onscreen/onscreen.json`) as Android's. */
class OnScreenStoreTest {
    @Test fun roundTrip() {
        val dir = Files.createTempDirectory("joey64-onscreen").toFile()
        val store = OnScreenStore(File(dir, "onscreen"))
        assertEquals(OnScreen(), store.read())
        val changed = OnScreen(popGpu = false, popStates = false)
        store.save(changed)
        assertTrue(File(dir, "onscreen/onscreen.json").isFile)
        assertEquals(changed, OnScreenStore(File(dir, "onscreen")).read())
        assertEquals(false, store.update { it.copy(popGpu = true) }.popStates)
        assertEquals(true, store.read().popGpu)
    }

    @Test fun damagedFileReadsDefaults() {
        val dir = Files.createTempDirectory("joey64-onscreen-bad").toFile()
        File(dir, "onscreen.json").writeText("{nope")
        assertEquals(OnScreen(), OnScreenStore(dir).read())
    }
}
