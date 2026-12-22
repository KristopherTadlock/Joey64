package com.joeysretro.joey64.game

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.FRESH
import com.joeysretro.joey64.launcher.alwaysSlot
import com.joeysretro.joey64.launcher.carryOnStates
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.saves.ContinueOnPlay
import com.joeysretro.joey64.saves.SavesOptions
import com.joeysretro.joey64.saves.SavesStore
import com.joeysretro.joey64.states.GameStates
import com.joeysretro.joey64.states.StateSlots
import java.io.File

/**
 * Settings › Saves › Continue on Play for a start from another app: whether
 * the player is asked, and what the game goes on from.
 */
object StartPick {
    private fun options(platform: JoeyPlatform) = SavesStore(File(platform.dirs.files, SavesStore.DIR))

    /**
     * The states to ask about ("Pick where to start"); null when the start needs no question: another setting, no state,
     * or a last play that didn't end with a quit, which goes on from its recovery state.
     */
    fun toAsk(platform: JoeyPlatform, launch: GameLaunch): List<GameStates.SlotFile>? {
        if (!launch.outsideStart || launch.loadState != null || launch.netplayHost != null || launch.netplayJoin != null || launch.hardcorePlay) return null
        if (options(platform).read().continueOnPlay != ContinueOnPlay.Ask) return null
        val name = GamePlay.saveNameOf(launch).ifEmpty { return null }
        return try {
            val all = GameStates(platform, name).slotFiles()
            carryOnStates(all).takeIf { it.isNotEmpty() && untriedRecovery(platform, name, all.maxOf { s -> s.savedAt ?: 0L }) == null }
        } catch (e: Exception) { JLog.w(TAG, "Continue on Play: can't read the states: $e"); null }
    }

    /** [launch] after the answer: a slot or [FRESH]; [always] (Y) makes it Continue on Play's setting, and the game says so. */
    fun answered(platform: JoeyPlatform, launch: GameLaunch, slot: Int, always: Boolean): GameLaunch {
        val fresh = slot == FRESH
        if (always) options(platform).let { it.save(it.read().alwaysFromPlay(fresh)) }
        val load = if (fresh) null else stateOf(slot)
        JLog.i(TAG, "Continue on Play: picked ${load ?: "start fresh"}${if (always) ", from now on" else ""}")
        // Answered: the start isn't asked, or picked for, again.
        return launch.copy(loadState = load, outsideStart = false,
            playNote = if (always) platform.words.get(if (fresh) Str.ingame_playnote_fresh else Str.ingame_playnote_auto) else launch.playNote)
    }

    /** The state a start that wasn't asked about loads; null: a fresh start. */
    internal fun goOn(platform: JoeyPlatform, opts: SavesOptions, saveName: String, states: GameStates): String? {
        if (opts.continueOnPlay == ContinueOnPlay.Never) { JLog.i(TAG, "Continue on Play: Never, a fresh start"); return null }
        val all = states.slotFiles()
        val slot = alwaysSlot(all, opts.continueFrom)
        untriedRecovery(platform, saveName, slot?.let { n -> all.firstOrNull { it.slot == n }?.savedAt } ?: 0L)?.let {
            JLog.i(TAG, "Continue on Play: the last play didn't end with a quit, going on from its recovery state")
            return GameLaunch.STATE_RECOVERY
        }
        JLog.i(TAG, "Continue on Play: ${opts.continueOnPlay}, ${if (slot == null) "no state, a fresh start" else "slot $slot"}")
        return slot?.let { stateOf(it) }
    }

    /** A recovery state means the last play didn't end with a quit (power off, a crash, a stop by the system). */
    private fun untriedRecovery(platform: JoeyPlatform, saveName: String, newerThan: Long): GameStates.Recovery? =
        GameStates.Recovery.find(platform.dirs, saveName)?.takeIf {
            it.savedAt > newerThan && it.savedAt != platform.kv("states").getLong("recovery_try/$saveName", 0L)
        }

    /** When the recovery state a start is about to load was saved; 0: there is none. */
    internal fun recoveryAt(platform: JoeyPlatform, saveName: String): Long = GameStates.Recovery.find(platform.dirs, saveName)?.savedAt ?: 0L

    /**
     * The recovery state of [savedAt] is being loaded. Written before it is: one that brings the game down with it would
     * otherwise start it that way every time. Until [recoveryGood], no other start is picked for it.
     */
    internal fun recoveryTried(platform: JoeyPlatform, saveName: String, savedAt: Long) {
        if (savedAt != 0L) platform.kv("states").edit().putLong("recovery_try/$saveName", savedAt).commit()
    }

    /** The game plays on from its recovery state: should this play be cut off too, it is still the place to go on from. */
    internal fun recoveryGood(platform: JoeyPlatform, saveName: String) {
        platform.kv("states").edit().remove("recovery_try/$saveName").apply()
    }

    private fun stateOf(slot: Int) = if (slot == StateSlots.AUTO) GameLaunch.STATE_AUTO else GameLaunch.STATE_SLOT + slot

    private const val TAG = "Joey64Play"
}
