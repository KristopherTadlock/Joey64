package com.joeysretro.joey64.video

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Item 11 section 5: Linux edits keep Android's driver entry verbatim and never write their own. */
class VideoStorePlatformTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun seed(dir: File, driver: String) {
        File(dir, "games").mkdirs()
        File(dir, "all.json").writeText(JSONObject().put("driver", driver).toString())
        File(dir, "games/Game.json").writeText(JSONObject().put("driver", driver).toString())
    }

    @Test fun linuxEditKeepsUserDriver() {
        val dir = tmp.newFolder("video")
        seed(dir, "user:abc")
        val store = VideoStore(dir, preservePlatformOwned = true)
        store.saveAll(mapOf(VideoKey.Resolution to "2"))
        store.saveGame("Game", mapOf(VideoKey.Resolution to "3"))
        assertEquals("user:abc", JSONObject(File(dir, "all.json").readText()).getString("driver"))
        assertEquals("user:abc", JSONObject(File(dir, "games/Game.json").readText()).getString("driver"))
    }

    @Test fun linuxEditKeepsLegacyDriverVerbatim() {
        val dir = tmp.newFolder("video")
        seed(dir, "armsx2")
        val store = VideoStore(dir, preservePlatformOwned = true)
        store.saveAll(mapOf(VideoKey.Driver to "auto", VideoKey.Resolution to "2"))
        assertEquals("armsx2", JSONObject(File(dir, "all.json").readText()).getString("driver"))
    }

    @Test fun linuxResetKeepsDriverOnlyFile() {
        val dir = tmp.newFolder("video")
        seed(dir, "user:abc")
        val store = VideoStore(dir, preservePlatformOwned = true)
        store.removeGame("Game")
        val f = File(dir, "games/Game.json")
        assertTrue(f.isFile)
        assertEquals("user:abc", JSONObject(f.readText()).getString("driver"))
    }

    @Test fun linuxNeverWritesItsOwnDriver() {
        val dir = tmp.newFolder("video")
        val store = VideoStore(dir, preservePlatformOwned = true)
        store.saveAll(mapOf(VideoKey.Driver to "turnip", VideoKey.Resolution to "2"))
        assertFalse(JSONObject(File(dir, "all.json").readText()).has("driver"))
    }

    @Test fun androidStillWritesDriver() {
        val dir = tmp.newFolder("video")
        val store = VideoStore(dir)
        store.saveAll(mapOf(VideoKey.Driver to "turnip"))
        assertEquals("turnip", JSONObject(File(dir, "all.json").readText()).getString("driver"))
        store.saveGame("Game", mapOf(VideoKey.Driver to "system"))
        store.removeGame("Game")
        assertFalse(File(dir, "games/Game.json").exists())
    }
}
