package com.joeysretro.joey64.linux.cli

import com.joeysretro.joey64.RecentlyPlayed
import com.joeysretro.joey64.game.SessionEnd
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LaunchArgsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun rom(name: String): File = tmp.newFile(name).apply { writeBytes(byteArrayOf(1, 2, 3)) }

    @Test fun noArgsIsTheLibrary() {
        assertEquals(LaunchRequest.Library, LaunchArgs.parse(emptyArray()))
    }

    @Test fun aPathIsAFrontendStart() {
        val f = rom("Game One.z64")
        val r = LaunchArgs.parse(arrayOf(f.absolutePath)) as LaunchRequest.FrontendStart
        assertEquals(f.absolutePath, r.path.path)
        assertEquals("Game One", r.saveName)
        val launch = r.launch()
        assertTrue(launch.outsideStart)
        assertFalse(launch.trusted)
        assertEquals(f.absolutePath, launch.rom)
        // No extras a frontend could name: state, cart, netplay all absent.
        assertEquals(null, launch.loadState)
        assertEquals(null, launch.ddCart)
        assertEquals(null, launch.netplayJoin)
    }

    @Test fun relativeSpacesAndNonAscii() {
        val f = rom("Pokémon Snap (USA).n64")
        val r = LaunchArgs.parse(arrayOf(f.name), tmp.root) as LaunchRequest.FrontendStart
        assertEquals(f.absolutePath, r.path.path)
    }

    @Test fun missingFolderUnreadableAndWrongTypeGiveExit2() {
        for (args in listOf(
            arrayOf(File(tmp.root, "nope.z64").absolutePath),
            arrayOf(tmp.root.absolutePath),
            arrayOf(rom("notes.txt").absolutePath),
            arrayOf("--state=slot:1"),
            arrayOf("--cart", "x.z64"),
            arrayOf(rom("a.z64").absolutePath, rom("b.z64").absolutePath),
        )) {
            val r = LaunchArgs.parse(args)
            assertTrue("$args -> $r", r is LaunchRequest.Error)
            assertEquals(2, (r as LaunchRequest.Error).exitCode)
        }
        val unreadable = rom("locked.z64").apply { setReadable(false) }
        if (!unreadable.canRead()) // root can read anything; only assert where it bites
            assertTrue(LaunchArgs.parse(arrayOf(unreadable.absolutePath)) is LaunchRequest.Error)
    }

    @Test fun dashDashBeforeADashName() {
        val f = rom("-odd.z64")
        val r = LaunchArgs.parse(arrayOf("--", "-odd.z64"), tmp.root)
        assertTrue(r is LaunchRequest.FrontendStart)
        assertEquals(f.absolutePath, (r as LaunchRequest.FrontendStart).path.path)
    }

    @Test fun probeVersionHelp() {
        assertEquals(LaunchRequest.Probe, LaunchArgs.parse(arrayOf("--probe")))
        assertEquals(LaunchRequest.Version, LaunchArgs.parse(arrayOf("--version")))
        assertEquals(LaunchRequest.Help, LaunchArgs.parse(arrayOf("--help")))
        assertTrue(LaunchRequest.HELP.contains("not an official Joey64 release"))
    }

    @Test fun archivesAndDisksAcceptedDiskBootsAlone() {
        for (name in listOf("a.zip", "a.7z", "a.v64")) {
            assertTrue(name, LaunchArgs.parse(arrayOf(rom(name).absolutePath))
                is LaunchRequest.FrontendStart)
        }
        val disk = LaunchArgs.parse(arrayOf(rom("F-Zero X Expansion Kit.ndd").absolutePath))
            as LaunchRequest.FrontendStart
        assertTrue(disk.launch().isDisk)
        assertEquals(null, disk.launch().ddCart) // alone with the IPL, as on Android
    }

    @Test fun internalArgsStripped() {
        assertEquals(listOf("--probe"),
            LaunchArgs.stripInternal(arrayOf("--mode=launcher", "--home=/x", "--probe")).toList())
        assertEquals("/roms/a.z64",
            LaunchArgs.frontendPath(arrayOf("--mode=game", "--frontend=/roms/a.z64")))
    }
}

class ExitCodeTest {
    @Test fun sessionEndsMapToCallerCodes() {
        assertEquals(0, ExitCode.caller(SessionEnd.Library, frontendStart = true))
        assertEquals(0, ExitCode.caller(SessionEnd.Exit, frontendStart = true))
        assertEquals(0, ExitCode.caller(SessionEnd.Library, frontendStart = false))
        assertEquals(3, ExitCode.caller(SessionEnd.Failed("no IPL"), frontendStart = true))
    }

    @Test fun internalCodesNeverCollideWithOom() {
        // Quit-to-library after a frontend start leaves; from the library it re-execs.
        assertEquals(0, ExitCode.internal(SessionEnd.Library, frontendStart = true))
        assertEquals(11, ExitCode.internal(SessionEnd.Library, frontendStart = false))
        assertEquals(13, ExitCode.internal(SessionEnd.Failed("x"), frontendStart = true))
        // The core stopped by itself: never a clean end.
        assertEquals(70, ExitCode.internal(SessionEnd.Stopped(7), frontendStart = true))
        assertEquals(70, ExitCode.caller(SessionEnd.Stopped(7), frontendStart = true))
        assertEquals(3, ExitCode.fromInternal(13))
        assertEquals(5, ExitCode.fromInternal(14))
        assertEquals(70, ExitCode.fromInternal(3)) // JVM out-of-memory is a crash
        assertEquals(70, ExitCode.fromInternal(70))
        assertEquals(137, ExitCode.signal(9))
    }
}

class InstanceLockTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun secondLockFailsWithFirstPid() {
        val file = File(tmp.root, "joey64.lock")
        val first = InstanceLock.tryAcquire(file) as InstanceLock.Result.Held
        val second = InstanceLock.tryAcquire(file)
        assertTrue(second is InstanceLock.Result.Busy)
        assertEquals(ProcessHandle.current().pid(), (second as InstanceLock.Result.Busy).pid)
        first.lock.close()
        assertTrue(InstanceLock.tryAcquire(file) is InstanceLock.Result.Held)
    }

    @Test fun killedHolderFreesTheLock() {
        val file = File(tmp.root, "joey64.lock")
        val java = File(System.getProperty("java.home"), "bin/java").absolutePath
        val proc = ProcessBuilder(
            java, "-cp", System.getProperty("java.class.path"),
            "com.joeysretro.joey64.linux.cli.LockHolderMain", file.absolutePath,
        ).redirectErrorStream(true).start()
        try {
            val ready = proc.inputStream.bufferedReader().readLine()
            assertEquals("locked", ready)
            assertTrue(InstanceLock.tryAcquire(file) is InstanceLock.Result.Busy)
            proc.destroyForcibly() // kill -9: no stale lock
            proc.waitFor()
            val after = InstanceLock.tryAcquire(file)
            assertTrue(after is InstanceLock.Result.Held)
            (after as InstanceLock.Result.Held).lock.close()
        } finally {
            proc.destroyForcibly()
        }
    }

    @Test fun lockFilePrefersRuntimeDir() {
        val f = InstanceLock.lockFile(mapOf("XDG_RUNTIME_DIR" to "/run/user/1000"), File("/cache"))
        assertEquals("/run/user/1000/joey64/joey64.lock", f.path)
        val g = InstanceLock.lockFile(emptyMap(), File("/cache/joey64"))
        assertEquals("/cache/joey64/run/joey64.lock", g.path)
    }
}

/** Holds the lock until killed (InstanceLockTest's subprocess). */
object LockHolderMain {
    @JvmStatic fun main(args: Array<String>) {
        val held = InstanceLock.tryAcquire(File(args[0]))
        check(held is InstanceLock.Result.Held)
        println("locked")
        System.out.flush()
        Thread.sleep(60_000)
    }
}

class FrontendStartTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun recentEntryIsFileUriAndPath() {
        val rom = tmp.newFile("Game One.z64")
        val entry = RecentlyPlayed.entryForFile(rom, at = 42)
        assertEquals("Game One", entry.title)
        assertEquals("Game One.z64", entry.file)
        assertEquals(rom.absolutePath, entry.path)
        assertTrue(entry.uri.startsWith("file://"))
        assertEquals(rom.absolutePath, java.net.URI(entry.uri).path)
        val dir = tmp.newFolder("files")
        assertTrue(RecentlyPlayed.record(dir, entry))
        val json = JSONArray(File(dir, "recent.json").readText())
        assertEquals(1, json.length())
        assertEquals(entry.uri, json.getJSONObject(0).getString("uri"))
        assertFalse(File(dir, "recent.json.part").exists())
    }
}
