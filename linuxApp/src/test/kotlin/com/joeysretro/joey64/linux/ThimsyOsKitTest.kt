package com.joeysretro.joey64.linux

import com.joeysretro.joey64.controls.ControlsSet
import com.joeysretro.joey64.controls.ControlsStore
import com.joeysretro.joey64.controls.DeviceChoice
import com.joeysretro.joey64.controls.HotkeyAction
import com.joeysretro.joey64.controls.QuitTo
import com.joeysretro.joey64.launcher.settings.SettingsStore
import com.joeysretro.joey64.platform.SimpleAppDirs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Item 15 (thimsy-os integration, Joey64 side): the first-run seed in
 * docs/linux/thimsy-os/first-run/ writes files Joey64's own shared core
 * reads back — the launcher DataStore through SettingsStore, the
 * controls and hotkeys through ControlsStore. This is the contract
 * thimsy-os's T1 seed relies on; if a seeded format changes, this test
 * and the kit change in the same release.
 */
class ThimsyOsKitTest {
    private fun repoFile(path: String): File {
        var dir = File(".").canonicalFile
        while (true) {
            val f = File(dir, path)
            if (f.isFile) return f
            dir = dir.parentFile ?: error("cannot find $path")
        }
    }

    @Test fun seedWritesWhatJoey64Reads() = runBlocking {
        val kit = repoFile("docs/linux/thimsy-os/first-run/first-run.sh").parentFile
        val tmp = Files.createTempDirectory("joey64-seed-test").toFile()
        val home = File(tmp, "storage"); val games = File(tmp, "games")
        val proc = ProcessBuilder("sh", File(kit, "first-run.sh").absolutePath)
            .redirectErrorStream(true)
            .apply {
                environment()["JOEY64_SEED_HOME"] = home.absolutePath
                environment()["JOEY64_SEED_GAMES"] = games.absolutePath
                environment()["JOEY64_SEED_LIB"] = kit.absolutePath
            }.start()
        val out = proc.inputStream.readBytes().decodeToString()
        assertEquals("seed output: $out", 0, proc.waitFor())

        val root = File(home, ".local/share/joey64")
        val dirs = SimpleAppDirs(File(root, "files"), File(root, "cache"),
            File(root, "no_backup"), File(root, "shared_prefs"),
            File(root, "databases"), File(root, "lib"))
        val settings = SettingsStore(dirs).settings.first()
        assertEquals(setOf(File(games, "ROMs/n64").absolutePath), settings.romFolders)
        assertEquals(File(games, "emulator_config/joey64").absolutePath, settings.dataFolder)
        assertTrue(settings.dataAsked)
        assertTrue(settings.importAsked)
        assertFalse("setup_done stays unset for the RA sign-in", settings.setupDone)

        val store = ControlsStore(File(root, "files/controls"))
        assertEquals(ControlsSet.defaults(), store.all())
        assertEquals(DeviceChoice.BuiltIn, store.all().players[0].device)
        assertTrue(store.toggleFaceDone())
        val hotkeys = store.hotkeys()
        assertEquals(132, hotkeys.keys[HotkeyAction.Save])
        assertEquals(134, hotkeys.keys[HotkeyAction.Load])
        assertEquals(136, hotkeys.keys[HotkeyAction.FastForward])
        assertEquals(138, hotkeys.keys[HotkeyAction.Quit])
        assertTrue(hotkeys.isAlone(HotkeyAction.Quit))
        assertEquals(QuitTo.Exit, hotkeys.quitTo)
        Unit
    }
}
