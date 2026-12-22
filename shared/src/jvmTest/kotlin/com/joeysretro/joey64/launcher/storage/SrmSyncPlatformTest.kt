package com.joeysretro.joey64.launcher.storage

import com.joeysretro.joey64.testJoeyPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * A picked data folder on Linux (a path, "data_folder"/"tree"): the core's working copy in files/saves goes to and from
 * it through the same SrmSync as Android's picked tree. The per-file rules are SrmSyncTest's (:app).
 */
class SrmSyncPlatformTest {
    @get:Rule val tmp = TemporaryFolder()
    private val platform by lazy { testJoeyPlatform(tmp.newFolder("home")) }
    private val picked by lazy { tmp.newFolder("card") }
    private val work get() = File(platform.dirs.files, "saves/Game.srm")
    private val theirs get() = File(picked, "saves/Game.srm")

    private fun pick() = assertTrue(DataFolders.set(platform, picked.absolutePath) { SrmSync.forget(platform::kv) })
    private fun File.put(text: String, at: Long) { parentFile.mkdirs(); writeText(text); assertTrue(setLastModified(at)) }

    @Test fun ownStorageNeedsNoSync() {
        work.put("mine", 1_000_000)
        SrmSync.pull(platform, "Game"); SrmSync.push(platform, "Game")
        assertEquals("mine", work.readText())
        assertNull(platform.kv("srm_sync").getString("|folder", null))
    }

    @Test fun theFoldersSaveComesInAndTheNewOneGoesBack() {
        pick(); theirs.put("from the card", 2_000_000)
        SrmSync.pull(platform, "Game")
        assertEquals("from the card", work.readText())
        work.put("played on", 3_000_000)
        SrmSync.push(platform, "Game")
        assertEquals("played on", theirs.readText())
    }

    @Test fun anEmptyWorkingCopyNeverReplacesTheFoldersSave() {
        pick(); theirs.put("good", 2_000_000)
        SrmSync.pull(platform, "Game")
        work.put("", 3_000_000)
        SrmSync.push(platform, "Game")
        assertEquals("good", theirs.readText())
        SrmSync.pull(platform, "Game")
        assertEquals("good", work.readText())
    }

    @Test fun aCardThatsOutKeepsTheProgressAndSendsItWhenItsBack() {
        pick(); theirs.put("first", 2_000_000)
        SrmSync.pull(platform, "Game")
        // The card goes: its bare mount point is there, empty.
        val away = File(tmp.root, "away"); assertTrue(File(picked, "saves").renameTo(away))
        work.put("played without the card", 3_000_000)
        SrmSync.push(platform, "Game")
        assertTrue("nothing is written on the disk under the mount point", picked.list()!!.isEmpty())
        assertFalse(SrmSync.pushAll(platform))
        assertTrue(away.renameTo(File(picked, "saves")))
        SrmSync.pull(platform, "Game")
        assertEquals("played without the card", work.readText())
        assertEquals("played without the card", theirs.readText())
    }

    @Test fun aFolderThatIsntThereAtAllDoesntThrowOrLoseAnything() {
        pick(); theirs.put("first", 2_000_000)
        SrmSync.pull(platform, "Game")
        val away = File(tmp.root, "away"); assertTrue(picked.renameTo(away))
        work.put("later", 3_000_000)
        SrmSync.pull(platform, "Game"); SrmSync.push(platform, "Game")
        assertEquals("later", work.readText()); assertFalse(picked.exists())
        assertTrue(away.renameTo(picked))
        SrmSync.push(platform, "Game")
        assertEquals("later", theirs.readText())
    }

    @Test fun aNewEmptyFolderIsFilled() {
        work.put("mine", 1_000_000); pick()
        SrmSync.push(platform, "Game")
        assertEquals("mine", theirs.readText())
    }

    @Test fun awayIsOnlyForFoldersSeenBefore() {
        val space = DirSpace(tmp.newFolder("empty"))
        assertFalse(SrmSync.awayIn(space, seen = false))
        assertTrue(SrmSync.awayIn(space, seen = true))
    }
}
