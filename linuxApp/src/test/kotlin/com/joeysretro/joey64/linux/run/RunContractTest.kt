package com.joeysretro.joey64.linux.run

import com.joeysretro.joey64.linux.LinuxShell
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunContractTest {
    private fun tempCache(): File = Files.createTempDirectory("joey64-run-test").toFile()

    @Test
    fun `next json round trip and delete`() {
        val cache = tempCache()
        val next = RunContract.Next(
            mode = RunContract.MODE_GAME,
            extras = mapOf(
                RunContract.EXTRA_ROM_PATH to "/roms/Game.z64",
                RunContract.EXTRA_TITLE to "Game",
            ),
            returnTo = RunContract.ReturnTo.LIBRARY,
            t0 = 123456789L,
        )
        RunContract.writeNext(next, cache)
        assertEquals(next, RunContract.readAndDeleteNext(cache))
        assertNull(RunContract.readAndDeleteNext(cache), "start file is deleted after reading")
    }

    /** exits.json names the log of the mode that ended; a helper beside the library must not put its own there. */
    @Test
    fun `only a mode names the session`() {
        val cache = tempCache()
        RunContract.writeSession("20261228-190920-5775", cache)
        assertEquals("20261228-190920-5775\n", File(cache, "run/session").readText())
        assertEquals(setOf("--texconv", "--warm", "--warm2"), LinuxShell.HELPERS)
        val shell = File("src/main/kotlin/com/joeysretro/joey64/linux/LinuxShell.kt").readText()
        assertTrue("if (args.none { it in HELPERS }) runCatching { RunContract.writeSession(" in shell)
    }

    @Test
    fun `atomic replace leaves no temp file`() {
        val cache = tempCache()
        RunContract.writeNext(RunContract.Next("game", t0 = 1), cache)
        RunContract.writeNext(RunContract.Next("launcher", t0 = 2), cache)
        val files = RunContract.runDir(cache).listFiles()!!.map { it.name }
        assertEquals(listOf("next.json"), files)
        assertEquals("launcher", RunContract.readAndDeleteNext(cache)?.mode)
    }

    @Test
    fun `unknown version and malformed files are rejected`() {
        val cache = tempCache()
        RunContract.runDir(cache).mkdirs()
        RunContract.nextFile(cache).writeText("""{"v":99,"mode":"game","extras":{}}""")
        assertNull(RunContract.readAndDeleteNext(cache))
        RunContract.nextFile(cache).writeText("not json")
        assertNull(RunContract.readAndDeleteNext(cache))
        assertTrue(!RunContract.nextFile(cache).exists(), "rejected file is deleted")
    }

    @Test
    fun `exit code mapping`() {
        assertEquals(10, RunContract.exitCodeFor(RunContract.MODE_GAME))
        assertEquals(11, RunContract.exitCodeFor(RunContract.MODE_LAUNCHER))
        assertEquals(0, RunContract.exitCodeFor("anything else"))
        assertEquals(RunContract.MODE_GAME, RunContract.modeForExitCode(10))
        assertEquals(RunContract.MODE_LAUNCHER, RunContract.modeForExitCode(11))
        assertNull(RunContract.modeForExitCode(0))
        assertNull(RunContract.modeForExitCode(1))
        assertNull(RunContract.modeForExitCode(3))
    }
}
