package com.joeysretro.joey64.game

import com.joeysretro.joey64.GpuRules
import com.joeysretro.joey64.controls.QuitTo
import com.joeysretro.joey64.host.GameHost
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Future

/**
 * Item 9: the shared game-session controller. One session runs a game as
 * MainActivity does today; the Android activity and Linux game mode drive
 * it through [GameHooks] and the [Work] callbacks for the parts that still
 * touch platform types (stores, files, the overlay). All fields are
 * mutated only on the session thread (section 12): Android's main looper,
 * Linux item 1's UI thread.
 *
 * Start order (section 4): reserve, stores, env phase 1, GPU, host load
 * (Linux), core options, loadCore, surface, outside-start pick, prepare,
 * warm gate, launch (env phase 2, loadGame, start). Failure at any step
 * closes with [SessionEnd.Failed].
 */
class GameSession(
    val launch: GameLaunch,
    val platform: GamePlatform,
    private val host: GameHost,
    private val hooks: GameHooks,
    private val work: Work,
    private val log: (String) -> Unit = {},
) {
    /** The shell's hands: everything that still touches an OS type or a store. */
    interface Work {
        /** DataFolderMove.openGame; false closes with the wait-for-the-move message. */
        fun reserve(): Boolean
        fun stores()
        /** Settings env for phase 1 (VideoApply + EmuApply env) and the last start's keys. */
        fun settingsEnv(): Map<String, String>
        fun lastSettingsKeys(): Collection<String> = emptyList()
        /** Core options before loadCore (video table, dev opts); through [CoreOptions]. [parallel]: the renderer picked. */
        fun coreOptions(options: CoreOptions, env: GameEnv, parallel: Boolean)
        fun loadCore(): Boolean
        /** Continue on Play for an outside start; [answer] resumes the start. */
        fun outsideStart(answer: (Boolean) -> Unit) { answer(true) }
        fun prepare()
        fun warmGate(done: () -> Unit) { done() }
        /** launchGame's file work and env phase 2 values; false refuses the start. */
        fun launch(env: GameEnv, options: CoreOptions): Boolean
        fun started()
        fun pause(paused: Boolean)
        /** Back on the screen, and the game stays stopped: by its own menu or the Pause hotkey. */
        fun shownPaused() {}
        fun releaseInputs() {}
        fun stopRecoveryTick() {}
        /** On the state thread: take/write the quit save per [QuitRules.QuitSave]; returns shot taken. */
        fun quitSave(save: QuitRules.QuitSave): Boolean = false
        fun recordRecentlyPlayed() {}
        fun saveRecovery(why: String): Boolean = false
        /** The data folder's copy of the save RAM; [last]: nothing comes after it, so it is waited for. */
        fun pushSaveRam(last: Boolean = false) {}
        fun recordSession() {}
        /** Stops the host; false when the core didn't stop or the save RAM's last write failed. */
        fun stopHost(): Boolean = true
        /** Waits for the states still being written; false when one that had to be isn't on disk. */
        fun awaitWrites(): Boolean = true
        fun clearRecovery() {}
        fun releaseFolder() {}
        fun menuOpen(): Boolean = false
        /** The game stopped by a hotkey, which a return to the screen leaves stopped. */
        fun pauseHeld(): Boolean = false
        fun saveOnQuit(): Boolean = true
        fun startLoadFailed(): Boolean = false
        /** The GPU stopped answering: said for [GPU_LOST_CLOSE_MS], then the play closes. */
        fun gpuLost() {}
    }

    enum class Phase { New, Reserving, WaitingSurface, PickingStart, Preparing, Running, Quitting, Ended }

    var phase = Phase.New
        private set
    @Volatile var started = false
        private set
    var quitting = false
        private set
    var menuHeld = false
    var pauseHotkeyHeld = false
    var keepRecovery = false
        private set
    /** NativeBridge.coreShutDown's code when the core stopped by itself; 0: it didn't. */
    var stopCode = 0
        private set

    val env = GameEnv(hooks.envSink, log)
    val options = CoreOptions(host, hooks.gpu::upscaleCap, log)
    val settingsLive = GameSettingsLive()

    private var surfaceUp = false
    private val sessionThread = Thread.currentThread()

    private fun checkThread() {
        check(Thread.currentThread() === sessionThread) { "GameSession mutated off the session thread" }
    }

    fun begin() {
        checkThread()
        if (phase != Phase.New) return
        phase = Phase.Reserving
        if (!work.reserve()) { fail("move"); return }
        work.stores()
        val settingsEnv = work.settingsEnv()
        val plan = GameEnv.phase1(launch, work.lastSettingsKeys(), settingsEnv, alreadySet = { env.view(it) != null },
            netplayRooms = com.joeysretro.joey64.platform.Online.env?.coreFeatures()?.netplay ?: true,
            log = log)
        env.apply(plan)
        val renderer = hooks.gpu.beforeCore()
        if (platform == GamePlatform.Linux) com.joeysretro.joey64.host.HostLibrary.load()
        host.setRenderer(renderer == "parallel")
        gpuSettings(hooks.gpu.settings())
        work.coreOptions(options, env, renderer == "parallel")
        if (!work.loadCore()) { fail("load"); return }
        phase = Phase.WaitingSurface
        if (surfaceUp) surfaceReady(true)
    }

    /** GpuRules' switches (MainActivity.applyGpuSettings): what the dev env or the settings already set stays. */
    private fun gpuSettings(list: List<GpuRules.Setting>) {
        for (st in list) if (st.coreOption) options.set(st.key, st.value)
        val toSet = GpuRules.envToSet(list) { env.view(it) != null }
        env.apply(toSet.flatMap { st ->
            // The chip table's present lead, marked so the dev switch N64_PACE_DEADLINE=1 can set it aside.
            listOf(EnvWrite(st.key, st.value)) + if (st.key == "N64_PACE_BASE_US") listOf(EnvWrite("N64_PACE_LEAD_TABLE", "1")) else emptyList()
        })
        if (list.isNotEmpty()) log("GPU settings: " + list.filter { it.coreOption || it in toSet }.joinToString { "${it.key}=${it.value}" })
    }

    fun surfaceReady(up: Boolean) {
        checkThread()
        surfaceUp = up
        if (!up) return
        if (started) { host.showAgain(); return }
        if (phase != Phase.WaitingSurface) return
        if (launch.outsideStart) {
            phase = Phase.PickingStart
            work.outsideStart { go -> if (phase == Phase.PickingStart) { if (go) beginStart() else quitWhilePreparing() } }
        } else beginStart()
    }

    private fun beginStart() {
        phase = Phase.Preparing
        hooks.heldPicture.show()
        work.prepare()
        work.warmGate {
            if (phase != Phase.Preparing) return@warmGate
            if (!work.launch(env, options)) { fail("refused"); return@warmGate }
            synchronized(startGate) {
                if (cancelled) return@warmGate
                host.start()
                started = true
            }
            env.markStarted(); options.markStarted()
            phase = Phase.Running
            hooks.gpu.afterStart(); hooks.gpu.watches()
            hooks.heldPicture.hide()
            work.started()
            hooks.ticker.after(CORE_POLL_MS) { watchCore() }
        }
    }

    private val startGate = Any()
    private var cancelled = false

    /**
     * Any thread: the process is asked to end. True when no game runs and none will start from here on, so there is
     * nothing to save; false when one runs, and [hidden] and [end] have to save it on the session thread.
     */
    fun cancelStart(): Boolean = synchronized(startGate) { cancelled = true; !started }

    private fun fail(why: String) {
        phase = Phase.Ended
        hooks.exit.close(SessionEnd.Failed(why))
    }

    fun quitWhilePreparing() {
        if (quitting) return
        quitting = true
        phase = Phase.Quitting
        hooks.exit.close(SessionEnd.Library)
    }

    /** Quit (section 7): pause, release, quit-save rules on the state thread, then close. */
    fun quit(quitTo: QuitTo = QuitTo.Library) {
        checkThread()
        if (quitting) return
        if (!started) { quitWhilePreparing(); return }
        quitting = true
        phase = Phase.Quitting
        work.pause(true)
        work.releaseInputs()
        work.stopRecoveryTick()
        val save = QuitRules.quitSave(env.roomPlay(), host.coreStuckMs(), work.startLoadFailed(), work.saveOnQuit())
        work.quitSave(save)
        keepRecovery = QuitRules.keepRecovery(save)
        if (!keepRecovery) work.clearRecovery()
        work.recordRecentlyPlayed()
        hooks.exit.close(QuitRules.endFor(quitTo))
    }

    fun restart(next: GameLaunch) {
        if (quitting) return
        quitting = true
        phase = Phase.Quitting
        work.pause(true)
        work.stopRecoveryTick()
        hooks.exit.restart(next)
    }

    /** A ROM arriving while a game is loaded (Android's switchGame trigger; the shared hand-over). */
    fun handOver(next: GameLaunch) {
        work.awaitWrites()
        work.pushSaveRam()
        restart(next)
    }

    /**
     * Lifecycle (section 8): hidden writes one recovery state and pushes the save RAM. What a play that ends from here
     * without a quit leaves is that state: only a quit clears it.
     */
    fun hidden(): Future<Boolean> {
        checkThread()
        work.pause(true)
        work.recordSession()
        work.releaseInputs()
        if (!started || quitting) return CompletableFuture.completedFuture(true)
        val saved = work.saveRecovery("background")
        work.pushSaveRam()
        return CompletableFuture.completedFuture(saved)
    }

    fun shown() {
        checkThread()
        if (!started || quitting) return
        if (!work.menuOpen() && !work.pauseHeld() && !pauseHotkeyHeld && !menuHeld) work.pause(false)
        else { work.shownPaused(); host.showAgain() }
    }

    private var ended = false
    private var clean = true

    /**
     * onDestroy's logic (section 7), called by both shells on every ending path, once. True when everything this play
     * had to save is on disk: only then may the shell call it a clean end. A step that fails doesn't stop the others.
     */
    fun end(finishing: Boolean = true): Boolean {
        if (ended) return clean
        ended = true
        phase = Phase.Ended
        fun step(what: String, job: () -> Boolean) {
            val ok = try { job() } catch (e: Exception) { log("ending: $what: ${e.stackTraceToString()}"); false }
            if (!ok) { clean = false; log("ending: $what FAILED") }
        }
        step("the session's record") { work.recordSession(); true }
        var stopped = true
        if (started) step("stopping the game") { stopped = false; stopped = work.stopHost(); stopped }
        step("the data folder's save") { work.pushSaveRam(last = true); true }
        step("the states") { work.awaitWrites() }
        step("the folder") { work.releaseFolder(); true }
        if (!stopped) hooks.exit.endProcess()
        return clean
    }

    private fun watchCore() {
        if (quitting || ended) return
        val code = host.coreShutDown()
        if (code != 0) coreShutDown(code) else hooks.ticker.after(CORE_POLL_MS) { watchCore() }
    }

    /**
     * The core stopped by itself (MainActivity.shutdownWatch): 7 is the GPU lost, said first; the others close at once.
     * No state can be taken any more, so the recovery state from before stays to go on from.
     */
    fun coreShutDown(code: Int) {
        if (code == 0 || quitting) return
        stopCode = code
        quitting = true
        keepRecovery = true
        phase = Phase.Quitting
        work.releaseInputs()
        work.stopRecoveryTick()
        log("the core stopped by itself: code $code")
        val end = if (host.framesDrawn() == 0) SessionEnd.Failed("stopped: $code") else SessionEnd.Stopped(code)
        if (code == GPU_LOST) {
            work.gpuLost()
            hooks.ticker.after(GPU_LOST_CLOSE_MS) { hooks.exit.close(end) }
        } else hooks.exit.close(end)
    }

    fun back() { if (started) quit() else quitWhilePreparing() }

    companion object {
        const val GPU_LOST_CLOSE_MS = 3_000L
        const val GPU_LOST = 7
        const val CORE_POLL_MS = 500L
    }
}
