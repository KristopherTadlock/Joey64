package com.joeysretro.joey64.linux.game

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.game.GameLaunch
import com.joeysretro.joey64.launcher.GameStartFailed
import com.joeysretro.joey64.launcher.library.GameStart
import com.joeysretro.joey64.launcher.library.GameStarter
import com.joeysretro.joey64.launcher.library.NetplayStart
import com.joeysretro.joey64.launcher.library.Rom
import com.joeysretro.joey64.linux.run.RunContract
import java.io.File
import java.io.IOException
import org.json.JSONObject

/**
 * The library's games: [start] hands one to game mode, and [back] tells the
 * library how it ended. The library's process ends in between, so what
 * Android keeps in memory (the start, for a pop-up that offers it again)
 * is in a file of the cache's run folder.
 */
class LibraryStarts(
    private val cache: File,
    /** Ends the library and starts game mode with these extras; throws when that can't be written down for it. */
    private val toGame: (Map<String, Any>) -> Unit,
) : GameStarter {
    override fun start(s: GameStart) {
        val launch = launchOf(s)
        try {
            RunContract.runDir(cache).mkdirs()
            file(cache).writeText(launch.toJson())
        } catch (e: Exception) { JLog.w(TAG, "the start isn't kept, a failed one can't be offered again: $e") }
        try { toGame(GameMode.extrasOf(launch)) } catch (e: IOException) {
            JLog.e(TAG, "${s.title} can't start: $e")
            GameStartFailed.romFailed(s, if (cache.usableSpace < FULL) GameStartFailed.Why.NoSpace else GameStartFailed.Why.Refused)
        }
    }

    companion object {
        private const val TAG = "Joey64Library"
        private const val FULL = 1L shl 20
        private fun file(cache: File) = File(RunContract.runDir(cache), "started.json")

        fun launchOf(s: GameStart): GameLaunch = GameLaunch(
            rom = (s.rom as? Rom.Picked)?.ref, romPath = (s.rom as? Rom.Unpacked)?.file?.path,
            loadState = s.loadState, casualState = s.casualState, isDisk = s.isDisk, ddCart = s.ddCart, needsCart = s.needsCart,
            sourceUri = s.sourceRef, sourceName = s.sourceName, title = s.title, md5 = s.md5, gameCode = s.gameCode,
            stateRing = s.stateRing, playNote = s.playNote,
            netplayHost = s.netplay?.host, netplayJoin = s.netplay?.join, netplayName = s.netplay?.name,
            netplayKeys = s.netplay?.keys, netplayKey = s.netplay?.key, trusted = true,
        )

        internal fun startOf(l: GameLaunch): GameStart = GameStart(
            rom = l.romPath?.let { Rom.Unpacked(File(it)) } ?: Rom.Picked(l.rom.orEmpty()),
            loadState = l.loadState, isDisk = l.isDisk, ddCart = l.ddCart, needsCart = l.needsCart,
            sourceRef = l.sourceUri.orEmpty(), sourceName = l.sourceName.orEmpty(), title = l.title.orEmpty(), md5 = l.md5.orEmpty(),
            gameCode = l.gameCode, stateRing = l.stateRing, casualState = l.casualState, playNote = l.playNote,
            netplay = NetplayStart(l.netplayHost, l.netplayJoin, l.netplayName, l.netplayKeys, l.netplayKey)
                .takeIf { it.host != null || it.join != null },
        )

        /** The library is up again: a game it started that didn't play is said with the pop-ups Android has for it. */
        fun back(cache: File) {
            val result = RunContract.readAndDeleteResult(cache)
            val kept = file(cache)
            val start = try { if (kept.isFile) startOf(GameLaunch.fromJson(JSONObject(kept.readText()).toString())) else null }
                catch (e: Exception) { JLog.w(TAG, "the last start can't be read: $e"); null }
            kept.delete()
            if (result == null || start == null) return
            JLog.i(TAG, "back from ${start.title}: ${result.ended.wire}${result.need?.let { ", $it" }.orEmpty()}${result.why?.let { " ($it)" }.orEmpty()}")
            when (val need = GameStartFailed.Need.entries.firstOrNull { it.name == result.need }) {
                null -> {}
                GameStartFailed.Need.Bios -> GameStartFailed.diskNeedsBios(start, development = result.why == RunContract.WHY_DEVELOPMENT)
                GameStartFailed.Need.Cart -> GameStartFailed.diskNeedsCart(start)
                GameStartFailed.Need.Rom -> GameStartFailed.romFailed(start,
                    GameStartFailed.Why.entries.firstOrNull { it.name == result.why } ?: GameStartFailed.Why.Refused)
                else -> GameStartFailed.netEnded(start, NET_CODES.first { GameStartFailed.needOf(it) == need })
            }
        }

        private val NET_CODES = listOf(3, 4, 5, 8, 6)
    }
}
