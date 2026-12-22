package com.joeysretro.joey64.game

import com.joeysretro.joey64.controls.HotkeyAction
import com.joeysretro.joey64.controls.Hotkeys
import com.joeysretro.joey64.controls.QuitTo
import com.joeysretro.joey64.host.GameHost
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PadMotionEvent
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
        fun alreadySet(key: String): Boolean
        /** Core options before loadCore (video table, dev opts); through [CoreOptions]. */
        fun coreOptions(options: CoreOptions)
        fun loadCore(): Boolean
        /** Continue on Play for an outside start; [answer] resumes the start. */
        fun outsideStart(answer: (Boolean) -> Unit) { answer(true) }
        fun prepare()
        fun warmGate(done: () -> Unit) { done() }
        /** launchGame's file work and env phase 2 values; false refuses the start. */
        fun launch(env: GameEnv, options: CoreOptions): Boolean
        fun started()
        fun pause(paused: Boolean)
        fun releaseInputs() {}
        fun stopRecoveryTick() {}
        /** On the state thread: take/write the quit save per [QuitRules.QuitSave]; returns shot taken. */
        fun quitSave(save: QuitRules.QuitSave): Boolean = false
        fun recordRecentlyPlayed() {}
        fun saveRecovery(why: String): Boolean = false
        fun pushSaveRam() {}
        fun recordSession() {}
        fun stopHost(): Boolean = true
        fun awaitWrites() {}
        fun clearRecovery() {}
        fun releaseFolder() {}
        fun hotkey(action: HotkeyAction, down: Boolean, repeat: Boolean) {}
        fun openMenu() {}
        fun menuOpen(): Boolean = false
        fun saveOnQuit(): Boolean = true
        fun startLoadFailed(): Boolean = false
    }

    enum class Phase { New, Reserving, WaitingSurface, PickingStart, Preparing, Running, Quitting, Ended }

    var phase = Phase.New
        private set
    var started = false
        private set
    var quitting = false
        private set
    var menuHeld = false
    var pauseHotkeyHeld = false
    var keepRecovery = false
        private set

    val env = GameEnv(hooks.envSink, log)
    val options = CoreOptions(host, log = log)
    val settingsLive = GameSettingsLive()
    var hotkeys: Hotkeys = Hotkeys()
        set(value) { field = value; hotkeyInput.hotkeys = value }

    val router = PlayerRouter(hooks.pads, object : PlayerRouter.Events {})
    val hotkeyInput = HotkeyInput(hotkeys, object : HotkeyInput.Callbacks {
        override fun inGame() = started && phase == Phase.Running
        override fun quitting() = quitting
        override fun menuOpen() = work.menuOpen()
        override fun openMenu() = work.openMenu()
        override fun hotkeyEdge(action: HotkeyAction, down: Boolean, repeat: Boolean) {
            if (action == HotkeyAction.Pause) pauseHotkeyHeld = down
            work.hotkey(action, down, repeat)
        }
        override fun hotkeyButtonReleased() {
            work.hotkey(HotkeyAction.FastForward, false, false)
            work.hotkey(HotkeyAction.SlowMotion, false, false)
            work.hotkey(HotkeyAction.Rewind, false, false)
            work.hotkey(HotkeyAction.GameShark, false, false)
            work.hotkey(HotkeyAction.VolumeUp, false, false)
        }
        override fun gameSharkHeld() = false
        override fun gameSharkRelease() { work.hotkey(HotkeyAction.GameShark, false, false) }
        override fun volumeHeld() = false
        override fun volumeRelease() { work.hotkey(HotkeyAction.VolumeUp, false, false) }
        override fun macroKeyUp(code: Int) = false
        override fun macroKey(device: Int, code: Int, down: Boolean, withHotkey: Boolean) = false
        override fun playerFor(device: Int) = router.playerOf(device)
        override fun padHasNoBack(device: Int) =
            (0 until router.players).mapNotNull { router.padOf(it) }.firstOrNull { it.id == device }?.hasBack == false
    })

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
        val plan = GameEnv.phase1(launch, work.lastSettingsKeys(), settingsEnv, alreadySet = { work.alreadySet(it) },
            netplayRooms = com.joeysretro.joey64.platform.Online.env?.coreFeatures()?.netplay ?: true,
            log = log)
        env.apply(plan)
        val renderer = hooks.gpu.beforeCore()
        host.setRenderer(renderer == "parallel")
        if (platform == GamePlatform.Linux) com.joeysretro.joey64.host.HostLibrary.load()
        work.coreOptions(options)
        if (!work.loadCore()) { fail("load"); return }
        phase = Phase.WaitingSurface
        if (surfaceUp) surfaceReady(true)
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
            host.start()
            env.markStarted(); options.markStarted()
            started = true
            phase = Phase.Running
            hooks.gpu.afterStart(); hooks.gpu.watches()
            hooks.heldPicture.hide()
            work.started()
        }
    }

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
    fun quit(quitTo: QuitTo = hotkeys.quitTo) {
        checkThread()
        if (quitting) return
        if (!started) { quitWhilePreparing(); return }
        quitting = true
        phase = Phase.Quitting
        work.pause(true)
        work.releaseInputs()
        hotkeyInput.releaseAll()
        work.stopRecoveryTick()
        val save = QuitRules.quitSave(env.roomPlay(), host.coreStuckMs(), work.startLoadFailed(), work.saveOnQuit())
        val shot = work.quitSave(save)
        keepRecovery = QuitRules.keepRecovery(save, shot)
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

    /** Lifecycle (section 8): hidden writes one recovery state and pushes the save RAM. */
    fun hidden(): Future<Boolean>? {
        checkThread()
        work.pause(true)
        work.recordSession()
        hotkeyInput.releaseAll()
        for (p in 0 until router.players) hooks.rumble.set(p, false, 0)
        if (!started || quitting) return null
        val saved = work.saveRecovery("background")
        keepRecovery = keepRecovery || saved
        work.pushSaveRam()
        return java.util.concurrent.CompletableFuture.completedFuture(saved)
    }

    fun shown() {
        checkThread()
        if (started && !work.menuOpen() && !pauseHotkeyHeld && !menuHeld) work.pause(false)
    }

    /** onDestroy's logic (section 7), called by both shells on every ending path. */
    fun end(finishing: Boolean) {
        if (phase == Phase.Ended) return
        phase = Phase.Ended
        work.recordSession()
        if (started && !work.stopHost()) endStuckProcess()
        work.pushSaveRam()
        if (!keepRecovery) work.clearRecovery()
        work.releaseFolder()
    }

    fun endStuckProcess() {
        work.awaitWrites()
        hooks.exit.endProcess()
    }

    /** Core shut-down codes (MainActivity): 7 is GPU lost — pop-up, then close keeping recovery. */
    fun coreShutDown(code: Int) {
        if (code == 0 || quitting) return
        if (code == 7) {
            keepRecovery = true
            hooks.ui.popup("gpulost", "GPU lost", "")
            hooks.ticker.after(GPU_LOST_CLOSE_MS) { if (!quitting) quit() }
        } else {
            log("core shut down: code $code")
            quit()
        }
    }

    fun key(e: PadKeyEvent): Boolean = hotkeyInput.key(e)

    fun motion(e: PadMotionEvent): Boolean {
        // Trigger axes as L2/R2 hotkeys (PadAxis ids: LTRIGGER/RTRIGGER).
        val lt = e.axes[com.joeysretro.joey64.platform.PadAxis.LTRIGGER]
        val rt = e.axes[com.joeysretro.joey64.platform.PadAxis.RTRIGGER]
        return hotkeyInput.triggerAxes(e.device, lt, rt).isNotEmpty()
    }

    fun padAdded(pad: PadRef) { router.padConnected(pad) }
    fun padRemoved(id: Int) { router.padGone(id); hotkeyInput.padGone(id) }
    fun back() { if (started) quit() else quitWhilePreparing() }

    /** Rumble watcher result: a per-player mask to RumbleOut. */
    fun rumbleMask(mask: Int, strengthPct: Int = 100) {
        for (p in 0 until router.players) hooks.rumble.set(p, mask and (1 shl p) != 0, strengthPct)
    }

    companion object {
        const val GPU_LOST_CLOSE_MS = 3_000L
    }
}
