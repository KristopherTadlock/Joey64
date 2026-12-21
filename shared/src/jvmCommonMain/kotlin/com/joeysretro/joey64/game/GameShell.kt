package com.joeysretro.joey64.game

import com.joeysretro.joey64.controls.QuitTo

/** Which platform's shell drives the session; read only where Android has a flow Linux does not. */
enum class GamePlatform { Android, Linux }

/** How a session ends (item 9 section 7). */
sealed interface SessionEnd {
    /** Back to the library (Android finish(); Linux re-exec to launcher, or quit-to-frontend for an outside start). */
    data object Library : SessionEnd
    /** Out of Joey64 altogether (Android finishAffinity(); Linux quit-to-frontend). */
    data object Exit : SessionEnd
    /** The start failed; the library shows its start-failed card. */
    data class Failed(val why: String) : SessionEnd
}

/** Exits and restarts: activities on Android, processes and exit codes on Linux (item 3). */
interface SessionExit {
    fun close(end: SessionEnd)
    fun restart(next: GameLaunch)
    /** The core is stuck: end the process after writes, for the launcher to re-exec. */
    fun endProcess()
}

/** Renderer/driver choice before the core loads; the trial and speed check are Android-only (D6). */
interface GpuSetup {
    /** Returns the renderer name ("parallel" or "gliden64"), as MainActivity.setupGpu does. */
    fun beforeCore(): String
    fun afterStart() {}
    fun watches() {}
}

fun interface RumbleOut {
    fun set(player: Int, on: Boolean, strengthPct: Int)
}

/** Android system services; Linux no-ops all but keep-awake (item 13). */
interface SystemHooks {
    fun keepAwake(on: Boolean) {}
    fun audioFocus(gain: Boolean) {}
    fun wifiLock(on: Boolean) {}
    fun gameState(playing: Boolean) {}
    fun refreshVote() {}
    fun cutout() {}
}

/** A pad as the session sees it (item 5's PadRef shape). */
data class PadRef(
    val id: Int,
    val identityKey: String,
    val name: String,
    val vendor: Int = 0,
    val product: Int = 0,
    val builtIn: Boolean = false,
    val hasBack: Boolean = true,
)

interface PadIdentity {
    fun seenBefore(pad: PadRef): Boolean
    fun markSeen(pad: PadRef)
    /** The identity key of the pad [player]'s saved choice names, or null. */
    fun savedChoice(player: Int): String?
}

interface DeviceStats {
    /** Device figures for the stats rows (CPU, GPU, battery, RAM, temperature); empty when unknown. */
    fun sample(): Map<String, String> = emptyMap()
}

interface MicAccess {
    fun askForVoice() {}
    fun silencedWatch() {}
}

/**
 * What the session shows; item 10's shared model (InGameUiModel) implements it on both platforms.
 * The typed calls are the real surface; the string calls are item 9's first shape, kept for callers
 * that only have words.
 */
interface InGameUi {
    fun popup(id: String, title: String, body: String) {}
    fun menu(open: Boolean) {}
    fun stats(rows: List<String>) {}
    fun netChip(players: List<String>) {}
    fun showPopup(p: com.joeysretro.joey64.launcher.ingame.InGamePopup) {}
    fun hidePopup(key: String, waiting: Boolean = false) {}
    fun setChallengeBadges(ids: List<Int>, files: List<java.io.File?>, timers: List<String> = emptyList()) {}
    fun setStats(frame: com.joeysretro.joey64.launcher.ingame.StatsFrame?) {}
    fun setNetPlayers(players: List<com.joeysretro.joey64.netplay.NetPlayer>, statsTopRight: Boolean) {}
    fun setHeld(frame: com.joeysretro.joey64.launcher.ingame.HeldPictureFrame?) {}
}

interface HeldPictureOut {
    fun show() {}
    fun hide() {}
}

/** Timers on the session thread; tests replace it with a manual clock. */
interface Ticker {
    interface Handle { fun cancel() }
    fun after(delayMs: Long, run: () -> Unit): Handle
}

/** The hooks a shell injects into [GameSession]; each is small so Linux can no-op what it lacks. */
class GameHooks(
    val exit: SessionExit,
    val envSink: EnvSink,
    val gpu: GpuSetup,
    val rumble: RumbleOut = RumbleOut { _, _, _ -> },
    val system: SystemHooks = object : SystemHooks {},
    val pads: PadIdentity? = null,
    val stats: DeviceStats = object : DeviceStats {},
    val mic: MicAccess = object : MicAccess {},
    val ui: InGameUi = object : InGameUi {},
    val heldPicture: HeldPictureOut = object : HeldPictureOut {},
    val ticker: Ticker,
)

/** Quit-save rules (MainActivity.quitToLibrary), as a decision both shells share. */
object QuitRules {
    const val STUCK_MS = 2_000L

    enum class QuitSave { Take, Room, Stuck, StartLoadFailed, SaveOnQuitOff }

    fun quitSave(room: Boolean, stuckMs: Long, startLoadFailed: Boolean, saveOnQuit: Boolean): QuitSave = when {
        room -> QuitSave.Room
        stuckMs > STUCK_MS -> QuitSave.Stuck
        startLoadFailed -> QuitSave.StartLoadFailed
        !saveOnQuit -> QuitSave.SaveOnQuitOff
        else -> QuitSave.Take
    }

    /** Recovery is kept when no quit save replaced it in a room or a stuck core, and until a taken one is written. */
    fun keepRecovery(save: QuitSave, shotTaken: Boolean): Boolean =
        shotTaken || save == QuitSave.Room || save == QuitSave.Stuck

    fun endFor(quitTo: QuitTo): SessionEnd = if (quitTo == QuitTo.Exit) SessionEnd.Exit else SessionEnd.Library
}

/** The GameLaunch a restart carries (MainActivity restartForSettings/restartInHardcore), as shared rules. */
object RestartRules {
    fun forSettings(current: GameLaunch, romPath: String, saveName: String, knownMd5: String?,
                    fresh: Boolean, saved: Boolean, hardcoreOn: Boolean,
                    sourceUri: String? = current.sourceUri, sourceName: String? = current.sourceName): GameLaunch =
        current.copy(
            romPath = romPath, saveName = saveName, knownMd5 = knownMd5,
            loadState = if (saved) GameLaunch.STATE_RECOVERY else null,
            outsideStart = if (fresh) false else current.outsideStart,
            casualState = saved, wasHardcore = saved && hardcoreOn,
            sourceUri = sourceUri, sourceName = sourceName, rom = null, trusted = true,
        )

    fun inHardcore(current: GameLaunch, romPath: String, saveName: String, knownMd5: String?,
                   sourceUri: String? = current.sourceUri, sourceName: String? = current.sourceName): GameLaunch =
        current.copy(
            romPath = romPath, saveName = saveName, knownMd5 = knownMd5,
            loadState = null, playNote = null, casualState = false, wasHardcore = false,
            hardcorePlay = true, sourceUri = sourceUri, sourceName = sourceName, rom = null, trusted = true,
        )

    /** Whether restartForSettings writes the recovery state first. */
    fun savesForRestart(fresh: Boolean, startLoadFailed: Boolean, room: Boolean): Boolean =
        !fresh && !startLoadFailed && !room
}
