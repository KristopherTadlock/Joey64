package com.joeysretro.joey64.linux.game

import com.joeysretro.joey64.linux.run.RunContract
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Design 03 Testing/Host: next.json kinds, Android extra names, result.json, exit codes. */
class RunContractGameTest {
    private fun tempCache(): File = Files.createTempDirectory("joey64-game-test").toFile()

    @Test
    fun `next json for each kind round trips with Android extra names`() {
        val cache = tempCache()
        for (kind in RunContract.Kind.entries) {
            val next = RunContract.Next(
                mode = RunContract.MODE_GAME,
                kind = kind,
                returnTo = RunContract.ReturnTo.FRONTEND,
                extras = mapOf(
                    RunContract.EXTRA_ROM_PATH to "/roms/Game.z64",
                    RunContract.EXTRA_SAVE_NAME to "Game",
                    RunContract.EXTRA_LOAD_STATE to "recovery",
                    RunContract.EXTRA_KNOWN_MD5 to "0123456789abcdef0123456789abcdef",
                    RunContract.EXTRA_OUTSIDE_START to true,
                    RunContract.EXTRA_CASUAL_STATE to false,
                    "com.joeysretro.joey64.COUNT" to 3,
                ),
                t0 = 99L,
            )
            RunContract.writeNext(next, cache)
            // The wire names are Android's, verbatim.
            val wire = RunContract.nextFile(cache).readText()
            assertTrue("\"com.joeysretro.joey64.ROM_PATH\"" in wire, wire)
            assertTrue("\"kind\":\"${kind.wire}\"" in wire, wire)
            assertTrue("\"returnTo\":\"frontend\"" in wire, wire)
            val read = RunContract.readAndDeleteNext(cache)!!
            assertEquals(kind, read.kind)
            assertEquals(RunContract.ReturnTo.FRONTEND, read.returnTo)
            assertEquals("/roms/Game.z64", read.extras[RunContract.EXTRA_ROM_PATH])
            assertEquals(true, read.extras[RunContract.EXTRA_OUTSIDE_START])
            assertEquals(false, read.extras[RunContract.EXTRA_CASUAL_STATE])
            assertEquals(3, (read.extras["com.joeysretro.joey64.COUNT"] as Number).toInt())
            assertEquals(99L, read.t0)
        }
    }

    @Test
    fun `item 1 skeleton next json still reads`() {
        val cache = tempCache()
        RunContract.runDir(cache).mkdirs()
        RunContract.nextFile(cache).writeText(
            """{"v":1,"mode":"game","extras":{"com.joeysretro.joey64.TITLE":"Game"},"returnTo":"library","t0":5}""")
        val read = RunContract.readAndDeleteNext(cache)!!
        assertEquals(RunContract.Kind.START, read.kind)
        assertEquals("Game", read.extras[RunContract.EXTRA_TITLE])
    }

    @Test
    fun `unknown kind returnTo mode and nested extras are rejected`() {
        val cache = tempCache()
        RunContract.runDir(cache).mkdirs()
        for (bad in listOf(
            """{"v":1,"mode":"game","kind":"bogus","extras":{}}""",
            """{"v":1,"mode":"game","returnTo":"bogus","extras":{}}""",
            """{"v":1,"mode":"bogus","extras":{}}""",
            """{"v":1,"mode":"game","extras":{"x":{"nested":1}}}""",
            """{"v":1,"mode":"game","extras":{"x":[1,2]}}""",
            """{"v":1,"mode":"game","extras":{"x":null}}""",
        )) {
            RunContract.nextFile(cache).writeText(bad)
            assertNull(RunContract.readAndDeleteNext(cache), bad)
        }
        assertFailsWith<IllegalArgumentException> {
            RunContract.Next(RunContract.MODE_GAME, extras = mapOf("x" to listOf(1)))
        }
    }

    @Test
    fun `result json for quit stuck crash and start failure`() {
        val cache = tempCache()
        for (ended in RunContract.Ended.entries) {
            val result = RunContract.Result(
                ended = ended, md5 = "abc", framesDrawn = 1234,
                need = "Rom", why = "Stopped",
            )
            RunContract.writeResult(result, cache)
            assertEquals(result, RunContract.readAndDeleteResult(cache))
            assertNull(RunContract.readAndDeleteResult(cache), "deleted after reading")
        }
        // The supervisor's crash shape: no md5/need/why.
        RunContract.runDir(cache).mkdirs()
        RunContract.resultFile(cache).writeText("""{"v":1,"ended":"crash","framesDrawn":42}""")
        val crash = RunContract.readAndDeleteResult(cache)!!
        assertEquals(RunContract.Ended.CRASH, crash.ended)
        assertEquals(42L, crash.framesDrawn)
        assertNull(crash.md5)
        RunContract.resultFile(cache).writeText("""{"v":1,"ended":"bogus"}""")
        assertNull(RunContract.readAndDeleteResult(cache))
    }

    @Test
    fun `progress round trip and torn reads`() {
        val cache = tempCache()
        assertEquals(0L, RunContract.readProgress(cache))
        RunContract.writeProgress(777, cache)
        assertEquals(777L, RunContract.readProgress(cache))
        RunContract.progressFile(cache).writeText("not a number")
        assertEquals(0L, RunContract.readProgress(cache))
        RunContract.progressFile(cache).writeText("-5")
        assertEquals(0L, RunContract.readProgress(cache))
    }

    @Test
    fun `exit code table`() {
        assertEquals(0, RunContract.EXIT_LEAVE)
        assertEquals(10, RunContract.exitCodeFor(RunContract.MODE_GAME))
        assertEquals(12, RunContract.exitCodeFor(RunContract.MODE_GAME, restart = true))
        assertEquals(11, RunContract.exitCodeFor(RunContract.MODE_LAUNCHER))
        assertEquals(RunContract.MODE_GAME, RunContract.modeForExitCode(12))
        assertFalse(RunContract.isCrash(0))
        assertFalse(RunContract.isCrash(10))
        assertFalse(RunContract.isCrash(11))
        assertFalse(RunContract.isCrash(12))
        assertTrue(RunContract.isCrash(3), "OOM is a crash")
        assertTrue(RunContract.isCrash(1))
        assertTrue(RunContract.isCrash(127))
    }
}
