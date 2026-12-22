package com.joeysretro.joey64.touch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Item 8: TouchStore's files (`controls/touch/all.json`, `games/<save>.json`) round-trip in shared code. */
class TouchStoreTest {
    @Test fun roundTrip() {
        val dir = Files.createTempDirectory("joey64-touch").toFile()
        val store = TouchStore(dir)
        assertEquals(TouchSettings(), store.all())
        val all = TouchSettings(opacity = 80, haptics = false)
        store.saveAll(all)
        assertTrue(File(dir, "all.json").isFile)
        assertEquals(all, TouchStore(dir).all())
        val game = all.copy(opacity = 40)
        store.saveGame("My Game", game)
        assertEquals(40, TouchStore(dir).forGame("My Game").opacity)
        assertEquals(false, TouchStore(dir).forGame("My Game").haptics)
        store.saveGame("My Game", all)
        assertNull(TouchStore(dir).game("My Game"))
    }
}
