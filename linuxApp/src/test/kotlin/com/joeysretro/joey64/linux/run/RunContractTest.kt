package com.joeysretro.joey64.linux.run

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
            returnTo = "library",
            t0 = 123456789L,
        )
        RunContract.writeNext(next, cache)
        assertEquals(next, RunContract.readAndDeleteNext(cache))
        assertNull(RunContract.readAndDeleteNext(cache), "start file is deleted after reading")
    }

    @Test
    fun `atomic replace leaves no temp file`() {
        val cache = tempCache()
        RunContract.writeNext(RunContract.Next("game", emptyMap(), "library", 1), cache)
        RunContract.writeNext(RunContract.Next("launcher", emptyMap(), "library", 2), cache)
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
