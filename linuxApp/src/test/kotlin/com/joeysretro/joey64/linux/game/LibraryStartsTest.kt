package com.joeysretro.joey64.linux.game

import com.joeysretro.joey64.launcher.GameStartFailed
import com.joeysretro.joey64.launcher.library.GameStart
import com.joeysretro.joey64.launcher.library.NetplayStart
import com.joeysretro.joey64.launcher.library.Rom
import com.joeysretro.joey64.linux.run.RunContract
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A game the library starts: what game mode gets of it over next.json, and what the library hears of its end. */
class LibraryStartsTest {
    private val cache: File = Files.createTempDirectory("joey64-library-starts").toFile()

    @AfterTest fun clean() { GameStartFailed.take(); cache.deleteRecursively() }

    private fun start(s: GameStart): Map<String, Any> {
        var extras: Map<String, Any>? = null
        LibraryStarts(cache) { extras = it }.start(s)
        RunContract.writeNext(RunContract.Next(RunContract.MODE_GAME, extras = extras!!), cache)
        return RunContract.readAndDeleteNext(cache)!!.extras
    }

    private val whole = GameStart(rom = Rom.Picked("/roms/Zelda.z64"), loadState = "slot:4", isDisk = true, ddCart = "/roms/cart.z64",
        sourceRef = "/roms/Zelda.zip", sourceName = "Zelda.zip", title = "Zelda", md5 = "abc", gameCode = "NZLE", stateRing = true,
        casualState = true, playNote = "a note", netplay = NetplayStart(join = "10.0.0.2:4000:2", name = "Someone", keys = "k", key = "j"))

    @Test fun `game mode gets the whole start`() {
        val launch = assertNotNull(GameMode.launchOf(RunContract.Next(RunContract.MODE_GAME, extras = start(whole))))
        assertEquals("/roms/Zelda.z64", launch.rom)
        assertNull(launch.romPath)
        assertEquals("slot:4", launch.loadState)
        assertEquals("10.0.0.2:4000:2", launch.netplayJoin)
        assertEquals(false, launch.outsideStart)
        assertEquals(whole, LibraryStarts.startOf(launch))
    }

    @Test fun `an unpacked game is a path of Joey64's own`() {
        val file = File(cache, "current.rom")
        val launch = assertNotNull(GameMode.launchOf(RunContract.Next(RunContract.MODE_GAME,
            extras = start(whole.copy(rom = Rom.Unpacked(file), netplay = null)))))
        assertEquals(file.path, launch.romPath)
        assertNull(launch.rom)
    }

    @Test fun `a game that did not start comes back with why`() {
        for ((need, why) in listOf(
            GameStartFailed.Need.Bios to RunContract.WHY_DEVELOPMENT, GameStartFailed.Need.Bios to null,
            GameStartFailed.Need.Cart to null, GameStartFailed.Need.Rom to GameStartFailed.Why.Unreadable.name,
            GameStartFailed.Need.NetLost to null, GameStartFailed.Need.NetUnreachable to null, GameStartFailed.Need.NetTurnedDown to null,
            GameStartFailed.Need.NetMismatch to null, GameStartFailed.Need.NetHostClosed to null)) {
            start(whole)
            RunContract.writeResult(RunContract.Result(RunContract.Ended.START_FAILED, need = need.name, why = why), cache)
            LibraryStarts.back(cache)
            val failed = assertNotNull(GameStartFailed.failed.value, "$need")
            assertEquals(need, failed.need)
            assertEquals(whole, failed.start)
            assertEquals(why == RunContract.WHY_DEVELOPMENT, failed.development)
            assertEquals(if (need == GameStartFailed.Need.Rom) GameStartFailed.Why.Unreadable else null, failed.why)
            GameStartFailed.take()
        }
    }

    @Test fun `a start that can't be written down is said, and the library stays`() {
        val full = File(cache, "full").apply { writeText("") } // no folder can be made in it, as on a disk with no room
        LibraryStarts(full) { RunContract.writeNext(RunContract.Next(RunContract.MODE_GAME, extras = it), full) }.start(whole)
        val failed = assertNotNull(GameStartFailed.failed.value)
        assertEquals(GameStartFailed.Need.Rom, failed.need)
        assertEquals(whole, failed.start)
    }

    @Test fun `a game that ended well says nothing, and nothing is left for the next time`() {
        start(whole)
        RunContract.writeResult(RunContract.Result(RunContract.Ended.QUIT, framesDrawn = 100), cache)
        LibraryStarts.back(cache)
        assertNull(GameStartFailed.failed.value)
        // A frontend's game that failed next has no start of the library's to offer again.
        RunContract.writeResult(RunContract.Result(RunContract.Ended.START_FAILED, need = "Rom"), cache)
        LibraryStarts.back(cache)
        assertNull(GameStartFailed.failed.value)
    }
}
