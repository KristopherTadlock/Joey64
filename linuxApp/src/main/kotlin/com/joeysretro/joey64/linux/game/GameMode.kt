package com.joeysretro.joey64.linux.game

import com.joeysretro.joey64.GpuRules
import com.joeysretro.joey64.NativeBridge
import com.joeysretro.joey64.controls.ConnectedPads
import com.joeysretro.joey64.controls.PadInfo
import com.joeysretro.joey64.achievements.RaSettings
import com.joeysretro.joey64.launcher.GameStartFailed
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.game.GameLaunch
import com.joeysretro.joey64.game.GamePlatform
import com.joeysretro.joey64.game.GamePlay
import com.joeysretro.joey64.game.GameSession
import com.joeysretro.joey64.game.GpuSetup
import com.joeysretro.joey64.game.SessionEnd
import com.joeysretro.joey64.game.Ticker
import com.joeysretro.joey64.linux.LinuxJoeyPlatform
import com.joeysretro.joey64.linux.LinuxOnline
import com.joeysretro.joey64.linux.LinuxShell
import com.joeysretro.joey64.linux.LinuxSystemServicesHolder
import com.joeysretro.joey64.linux.cli.ExitCode
import com.joeysretro.joey64.linux.input.Ev
import com.joeysretro.joey64.linux.input.EvdevDevices
import com.joeysretro.joey64.linux.input.EvdevReader
import com.joeysretro.joey64.linux.input.InputAction
import com.joeysretro.joey64.linux.input.LinuxVibrators
import com.joeysretro.joey64.linux.run.RunContract
import com.joeysretro.joey64.linux.shell.EventKind
import com.joeysretro.joey64.linux.shell.Sdl
import com.joeysretro.joey64.linux.shell.ShellDisplay
import com.joeysretro.joey64.linux.shell.ShellFailure
import com.joeysretro.joey64.linux.shell.ShellScheduler
import com.joeysretro.joey64.linux.system.LinuxSystem
import com.joeysretro.joey64.linux.system.linuxDisplayState
import com.joeysretro.joey64.linux.video.LinuxGpu
import com.joeysretro.joey64.platform.LinuxNetworkState
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PadMotionEvent
import com.joeysretro.joey64.platform.PointerEvent
import com.joeysretro.joey64.platform.SystemEvent
import com.joeysretro.joey64.video.ScreenTurn
import com.joeysretro.joey64.video.VideoStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/**
 * Game mode (design 03): one process, one game. It opens the game's window,
 * reads the controllers, listens to the system, and drives the shared
 * [GameSession] and [GamePlay]; every exit goes through [finish].
 *
 * The thread that calls [run] is the session thread. While the game runs it
 * sleeps in [SessionLoop]. What is over the game (the menu, pop-ups, cards,
 * stats) is [InGameHost]'s, which loads what draws it when it first has to.
 */
class GameMode(
    private val launch: GameLaunch,
    /** Started by a frontend or a shell with a file: the end goes back to it, never to the library. */
    private val frontend: Boolean,
    private val args: Array<String>,
    private val failure: ShellFailure,
    private val log: (String) -> Unit,
) {
    private val scheduler = ShellScheduler()
    private val loop = SessionLoop(scheduler, drawInMs = { overlay?.wakeInMs() })
    private val dirs = LinuxShell.dirs!!
    private val name = launch.title ?: File(launch.rom ?: launch.romPath ?: "the game").name

    private val connected = ConnectedPads()
    private val platform = LinuxJoeyPlatform(connected)
    private val reader = EvdevReader(loop::wake)
    private var readerUp = false

    private var window = false
    private var logical = 640 to 480
    private var panel: ShellDisplay? = null
    /** What is drawn over the game; made with the window. */
    private var overlay: InGameHost? = null
    private var ending: SessionEnd? = null
    private var next: GameLaunch? = null
    private var nextKind = RunContract.Kind.SWITCH
    private var stuck = false
    private var terminated = false
    @Volatile private var over = false

    private val states = Executors.newSingleThreadExecutor { Thread(it, "joey64-states").apply { isDaemon = true } }
    private val io = Executors.newSingleThreadExecutor { Thread(it, "joey64-io").apply { isDaemon = true } }

    private val ticker = object : Ticker {
        override fun after(delayMs: Long, run: () -> Unit): Ticker.Handle {
            val h = scheduler.postDelayed(delayMs, run)
            return object : Ticker.Handle { override fun cancel() = h.cancel() }
        }
    }

    private val devices: EvdevDevices = EvdevDevices(scheduler, { panel?.let { Triple(it.panelWidth, it.panelHeight, it.rotation) } ?: Triple(logical.first, logical.second, 0) },
        connected, object : EvdevDevices.Listener {
            // Those there from the start are no news: the game asks for them when it is up (padsRead).
            override fun added(info: PadInfo) { if (session.started && padsRead()) play.controls.padConnected(info.id) }
            override fun removed(info: PadInfo) { overlay?.deviceGone(info.id); play.controls.padGone(info.id) }
            override fun key(e: PadKeyEvent) {
                if (overlay?.key(e) != true && connected.byId(e.device) != null) play.controls.key(e)
            }
            override fun motion(e: PadMotionEvent) {
                if (overlay?.motion(e) != true && connected.byId(e.device) != null) play.controls.motion(e)
            }
            override fun pointer(e: PointerEvent) { if (session.started) overlay?.pointer(e) }
            // The firmware sees these keys too: nothing is grabbed.
            override fun systemKey(e: PadKeyEvent) {
                LinuxSystem.events?.systemKey(e.code, e.down)
                LinuxSystem.controls?.handleKey(e.code, e.down)
            }
            override fun switch(device: Int, code: Int, value: Int) {
                LinuxSystem.events?.switch(code, value)
                if (code == Ev.SW_LID) { lidShut = value != 0; goOn() }
            }
        })

    private val ui = InGameUiModel(
        clock = { System.nanoTime() / 1_000_000L }, ticker = ticker,
        raOptions = { RaSettings.current { LinuxOnline.kv(it) } }, allowGpuTrial = false,
    )

    private val play: GamePlay = GamePlay(
        platform, launch, NativeBridge,
        object : GamePlay.Shell {
            override fun core(): File? = LinuxGpu.coreFile(dirs)
            override fun screen() = logical
            override fun post(run: () -> Unit) = loop.post(run)
            override fun quit() = session.quit(play.controls.hotkeys.quitTo)
            override fun restart(next: GameLaunch) { nextKind = RunContract.Kind.SETTINGS; session.restart(next) }
            override fun rendererOnTrial() = LinuxGpu.cachedProbe()?.trial?.open == true
            override fun about() = LinuxGpu.cachedProbe().let { p ->
                GamePlay.About(p?.vk?.name ?: p?.gl?.renderer.orEmpty(), p?.vk?.driver?.takeIf { play.picture.parallel } ?: p?.gl?.version.orEmpty(),
                    panel?.density ?: 1f)
            }
            override fun padsRead() = this@GameMode.padsRead()
        },
        ticker, states, io, LinuxVibrators(devices, platform.padRules), LinuxOnline.env(args), ui,
    )

    private val gpu = object : GpuSetup {
        private var parallel = false
        /** The renderer, and at once the window it draws on: the display's rate is one of the switches' inputs. */
        override fun beforeCore(): String {
            val pick = LinuxGpu.resolveRenderer(dirs, LinuxOnline.kv("device"), play.rendererPick(), play.knownMd5)
            parallel = pick.value == "parallel"
            if (parallel) try {
                openWindow(true)
                return pick.value
            } catch (e: IllegalStateException) {
                log("game window: ${e.message}: GLideN64 instead")
                vulkanFailed()
                parallel = false
                Sdl.close()
            }
            openWindow(false)
            return "gliden64"
        }
        override fun settings() = LinuxGpu.cachedProbe()?.let { LinuxGpu.settings(dirs, it, play.upscale()) } ?: emptyList()
        override fun upscaleCap(factor: Int): Int? = LinuxGpu.cachedProbe()?.takeIf { parallel }?.let {
            GpuRules.effectiveUpscale(factor, it.family, custom = false, driver = null, it.vk?.storageRangeMb ?: 0)
        }
    }

    private val shell = LinuxGameShell(
        envSink = LinuxEnvSink(), gpu = gpu, ticker = ticker, ui = ui,
        onClose = { end -> if (ending == null) ending = end; loop.stop() },
        onRestart = { n -> next = n; if (ending == null) ending = SessionEnd.Library; loop.stop() },
        onEndProcess = { stuck = true },
        log = log, gameCode = { launch.gameCode },
    )
    private val session: GameSession = GameSession(launch, GamePlatform.Linux, NativeBridge, shell.hooks(), play, log)

    private val lifecycle = GameLifecycle(object : GameLifecycle.Hooks {
        override fun hidden() = session.hidden()
        override fun shown() = session.shown()
    }, onTeardown = {
        terminated = true
        if (ending == null) ending = SessionEnd.Exit
        loop.stop()
    }, log = log)

    /** Plays the game; the process's exit code for the supervisor. */
    fun run(): Int {
        signals()
        failure.wake = loop::wake
        failure.leaveMs = ShellFailure.GAME_LEAVE_MS
        readerUp = try { reader.start() } catch (e: Throwable) { log("input: $e"); false }
        if (!readerUp) log("input: no controller can be read")
        // The game's setup asks for them: which one is built in, and what buttons it has.
        readPads(PADS_FIRST_MS)
        LinuxShell.gameRunning = true
        try {
            session.begin()
            if (ending == null) {
                readPads(PADS_WAIT_MS)
                session.surfaceReady(true)
            }
        } catch (t: Throwable) {
            session.end()
            throw t // main says why, by what broke: no display is 5
        }
        if (session.started) {
            sequencer.startProgress({ play.framesDrawn }) {
                LinuxGpu.cachedProbe()?.trial?.shows()
                play.rendererWorks()
                // Since the supervisor started this mode: its monotonic clock is nanoTime's.
                System.getenv("JOEY64_T0")?.toLongOrNull()?.let {
                    log("game: first picture ${(System.nanoTime() - it) / 1_000_000} ms after the start")
                }
            }
            shell.keepAwake(true)
            if (play.picture.parallel) vulkanWatch()
            rumbleWatch()
            systemEvents()
            log("game: running")
        }
        val events = ByteBuffer.allocateDirect(16 * 64).order(ByteOrder.nativeOrder())
        try {
            loop.run(pump = { pumpSdl(events) }, work = {
                drainInput()
                overlay?.turn()
                failure.thrown?.let { throw it }
            })
        } catch (t: Throwable) {
            // Whatever broke here, the game itself still runs: save it as a stop by the system would.
            log("game: the session failed: $t")
            failure.failed(t)
            failed = true
            try { session.hidden() } catch (e: Throwable) { log("game: $e") }
        }
        return finish()
    }
    private var failed = false

    /**
     * Vulkan that starts and never shows a picture, because no swapchain can be made: the game starts again on GLideN64
     * ([VulkanTrial.failed]). Until the first picture only; a driver that ends the process is found by the next start.
     */
    private fun vulkanWatch() {
        if (session.quitting || play.framesDrawn > 0) return
        if (NativeBridge.swapchainFails() >= SWAP_FAIL_TRIES) {
            log("Vulkan can show nothing on this display: starting again with GLideN64")
            withoutVulkan { session.restart(play.again()) }
        } else ticker.after(VULKAN_POLL_MS) { vulkanWatch() }
    }

    private fun withoutVulkan(again: () -> Unit) {
        vulkanFailed()
        nextKind = RunContract.Kind.FALLBACK
        again()
    }

    private fun vulkanFailed() { LinuxGpu.cachedProbe()?.trial?.failed(picked = play.rendererPick() == "parallel") }

    /** The controllers there at the start are known (with no reader there are none to wait for). */
    private fun padsRead(): Boolean = !readerUp || devices.isListed

    /**
     * Waits for the reader's list of the controllers that are there, [ms] at most from now. It takes the reader some
     * milliseconds. One that takes longer costs the start no more than that: the cards about controllers wait for the
     * list then ([GamePlay.padsRead]), so a slow look is never taken for a missing controller.
     */
    private fun readPads(ms: Long) {
        if (padsRead()) return
        var late = false
        val timer = scheduler.postDelayed(ms) { late = true }
        loop.run(work = ::drainInput, until = { late || padsRead() })
        timer.cancel()
        if (!padsRead()) log("input: which controllers are here isn't known after $ms ms, the start goes on")
    }

    private fun drainInput() {
        while (true) when (val a = reader.queue.poll() ?: return) {
            is InputAction.Added -> devices.nodeAdded(a.caps)
            is InputAction.Removed -> devices.nodeRemoved(a.path)
            is InputAction.Batch -> devices.rawEvents(a.path, a.events)
            InputAction.Listed -> { devices.listed(); play.padsRead() }
        }
    }

    // ---- the window ----------------------------------------------------------------------------------------

    private fun openWindow(vulkan: Boolean) {
        val size = System.getenv("JOEY64_WINDOW")?.split('x')?.mapNotNull { it.toIntOrNull() }
        val flags = if (System.getenv("JOEY64_ALLOW_DESKTOP") == "1") Sdl.FLAG_ALLOW_DESKTOP else 0
        Sdl.openGame(flags, size?.getOrNull(0) ?: 0, size?.getOrNull(1) ?: 0, vulkan)
        window = true
        val (w, h) = Sdl.drawableSize().let { it[0] to it[1] }
        val turned = Sdl.panelRotation()
        val state = linuxDisplayState(w, h, turned.coerceAtLeast(0))
        LinuxSystemServicesHolder.services = LinuxSystem.services(state,
            LinuxOnline.env(args).network as? LinuxNetworkState ?: LinuxNetworkState())
        LinuxSystem.controls?.onVolume = { percent -> log("volume $percent%"); loop.post { shell.showVolume(percent) } }
        val video = VideoStore(File(dirs.files, "video"), preservePlatformOwned = true)
        // The game's own Screen orientation, else All games'. A TV stays as it is.
        val turn = if (state.canTurn && !state.external && System.getenv("JOEY64_ROTATION") == null)
            ScreenTurn.linuxRotation(ScreenTurn.game(video.all(), video.game(play.saveName))) else 0
        val d = ShellDisplay.fromEnvironment(w, h, turned).let { it.copy(rotation = (it.rotation + turn) % 360) }
        logical = d.logicalWidth to d.logicalHeight
        panel = d
        devices.displayChanged()
        LinuxShell.screen = Triple(w, h, (d.density * 160).toInt())
        LinuxGpu.updateDisplayModes(gameMode = true)
        val handle = GameWindow.create(Sdl.windowPtr(), d.rotation, vulkan)
        check(handle != 0L) { "SDL gave no window for the game" }
        NativeBridge.setSurfaceHandle(handle) // the host's from here on: it lets go of it
        PaceDeadlineKms.log(Sdl.refreshHz().takeIf { it > 0 }?.toDouble() ?: 60.0, log)
        overlay = InGameHost(d, platform, ui, play.actions!!, scheduler, Sdl.refreshHz().takeIf { it > 0 } ?: 60, play::openTap,
            play::touchTakenBack, loop::wake) { id -> devices.deviceById(id)?.name }
        log("game window: ${w}x$h rotation=${d.rotation} ${if (vulkan) "vulkan" else "gles"} " +
            "driver=${Sdl.driverName()} ${Sdl.refreshHz()} Hz")
    }

    /** SDL's few events a game cares for; its own input events are left out (evdev is the input). */
    private fun pumpSdl(buf: ByteBuffer) {
        val n = Sdl.waitEvents(0, buf)
        for (i in 0 until n) when (buf.getInt(i * 16)) {
            EventKind.QUIT -> lifecycle.terminate("the window was closed")
            // The host's sound opens the default device again by itself.
            EventKind.AUDIO_REMOVED -> log("audio: a device went")
            EventKind.AUDIO_ADDED -> log("audio: a device came")
        }
    }

    // ---- the system ----------------------------------------------------------------------------------------

    /**
     * SIGTERM and SIGINT: paused, saved as when a phone puts the game in the background, ended, exit 0; inside the
     * supervisor's grace. Before a game runs there is nothing to save, and the start may be deep in a file or a
     * driver: the process goes at once.
     */
    private fun signals() {
        for (s in listOf("TERM", "INT")) try {
            sun.misc.Signal.handle(sun.misc.Signal(s)) {
                if (over) return@handle
                play.closeWithin(CLOSE_MS)
                if (session.cancelStart()) {
                    log("SIG$s before the game ran: leaving")
                    LinuxGpu.cachedProbe()?.trial?.ends()
                    LinuxShell.flush()
                    endNow(RunContract.EXIT_LEAVE)
                }
                loop.post { lifecycle.terminate("SIG$s") }
            }
        } catch (e: Throwable) { log("SIG$s can't be handled: $e") }
    }

    private var lidShut = false
    private var awake: com.joeysretro.joey64.platform.Scheduler.Handle? = null

    private fun systemEvents() {
        val events = LinuxSystemServicesHolder.services?.events ?: return
        Thread({ runBlocking { events.events.collect { e -> loop.post { systemEvent(e) } } } }, "joey64-system")
            .apply { isDaemon = true; start() }
    }

    private fun systemEvent(e: SystemEvent) {
        log("system event: $e")
        when (e) {
            SystemEvent.SleepSoon -> { awake?.cancel(); lifecycle.suspendNotice("going to sleep") }
            // The power key or the lid: what happens next is the firmware's. The game is paused and saved now; should
            // the device stay awake with the lid open, it goes on after a moment (this clock stands still in a sleep).
            SystemEvent.ScreenOff -> {
                lifecycle.suspendNotice(if (lidShut) "lid shut" else "power key")
                awake?.cancel()
                awake = scheduler.postDelayed(AWAKE_MS) { if (!lidShut) LinuxSystem.events?.stillAwake(); goOn() }
            }
            SystemEvent.ScreenOn, is SystemEvent.Resumed -> goOn()
        }
    }

    /** The device is awake: the game goes on, unless the lid is shut (its opening asks again). */
    private fun goOn() { if (!lidShut) lifecycle.resumedNotice() }

    private fun rumbleWatch() = Thread({
        var was = 0
        while (!over) {
            val now = NativeBridge.waitRumble(was, 1000)
            if (now == was) continue
            was = now
            loop.post { play.controls.rumbleChanged(now) }
        }
    }, "joey64-rumble").apply { isDaemon = true; start() }

    // ---- the end -------------------------------------------------------------------------------------------

    private val sequencer = GameModeSequencer(object : GameModeSequencer.Hooks {
        override fun sessionEnd() = session.end().also { over = true }
        override fun stopUiProduction() { overlay?.close(); ui.destroy() }
        override fun detachSurface() { if (window && !stuck) NativeBridge.setSurfaceHandle(0) }
        override fun closeControllers() { if (readerUp) reader.stop() }
        // A core that is stuck may be inside the driver: the process ends without asking it for more.
        override fun quitSdl() { if (window && !stuck) Sdl.close() }
    }, log)

    /** Every way out: the session saves and stops first, then the devices and the window, then the contract files. */
    private fun finish(): Int {
        val end = ending ?: SessionEnd.Exit
        val drawn = if (session.started) play.framesDrawn else 0L
        val refused = (end as? SessionEnd.Failed)?.let { play.refused ?: it.why }
        // Vulkan gave no device, or lost it before the first picture: the game plays on the other renderer.
        if (refused != null && next == null && !terminated && (NativeBridge.vulkanFailed() || drawn == 0L && session.stopCode == GameSession.GPU_LOST)) {
            log("Vulkan has no device for the game: starting again with GLideN64")
            withoutVulkan { next = play.again() }
        }
        if (refused != null) System.err.println("joey64: $name did not start: $refused")
        val n = next
        val exit = when {
            terminated || failed -> GameModeSequencer.Exit.LEAVE
            n != null -> GameModeSequencer.Exit.RESTART_GAME
            frontend || end == SessionEnd.Exit -> GameModeSequencer.Exit.LEAVE
            else -> GameModeSequencer.Exit.QUIT_TO_LIBRARY
        }
        val ended = when (end) {
            is SessionEnd.Failed -> RunContract.Ended.START_FAILED
            is SessionEnd.Stopped -> RunContract.Ended.CRASH
            else -> RunContract.Ended.QUIT
        }
        val code = sequencer.teardown(exit,
            next = n?.let { RunContract.Next(RunContract.MODE_GAME, nextKind,
                if (frontend) RunContract.ReturnTo.FRONTEND else RunContract.ReturnTo.LIBRARY, extrasOf(it)) },
            result = RunContract.Result(ended, md5 = play.md5, framesDrawn = drawn, need = needOf(end, drawn), why = whyOf(end, drawn) ?: refused))
        shell.keepAwake(false)
        LinuxGpu.cachedProbe()?.trial?.let { if (drawn > 0) it.shows() else if (!stuck) it.ends() }
        LinuxShell.gameRunning = false
        LinuxShell.flush()
        val exitCode = when {
            failed -> ExitCode.CRASH
            frontend && !terminated && code == RunContract.EXIT_LEAVE -> ExitCode.internal(end, frontendStart = true)
            else -> code
        }
        log("game: over after $drawn frames, exit $exitCode")
        if (stuck) endNow(if (exitCode == RunContract.EXIT_LEAVE) ExitCode.CRASH else exitCode)
        return exitCode
    }

    /** The process goes with threads still inside the core or the driver. */
    private fun endNow(code: Int) {
        try { Sdl.endProcess(code) } catch (e: Throwable) { log("game: $e") } // no shell library: the JVM's own way
        Runtime.getRuntime().halt(code)
    }

    // ---- what the library says about it (GameStartFailed, as on Android) ------------------------------------

    private fun stopCode() = if (play.netEnded != 0) play.netEnded else session.stopCode

    private fun needOf(end: SessionEnd, drawn: Long): String? {
        val code = stopCode()
        return when {
            play.refusedNeed == GamePlay.Need.Bios || code == 2 || code == 9 -> GameStartFailed.Need.Bios
            play.refusedNeed == GamePlay.Need.Cart -> GameStartFailed.Need.Cart
            code in 3..6 || code == 8 -> GameStartFailed.needOf(code)
            end is SessionEnd.Failed || end is SessionEnd.Stopped && code != GameSession.GPU_LOST -> GameStartFailed.Need.Rom
            else -> null
        }?.name
    }

    private fun whyOf(end: SessionEnd, drawn: Long): String? = when {
        needOf(end, drawn) == GameStartFailed.Need.Bios.name -> if (session.stopCode == 9) RunContract.WHY_DEVELOPMENT else null
        needOf(end, drawn) != GameStartFailed.Need.Rom.name -> null
        play.refusedNeed == GamePlay.Need.Unreadable -> GameStartFailed.Why.Unreadable.name
        session.stopCode != 0 -> GameStartFailed.stopped(0, drawn.toInt()).name
        else -> GameStartFailed.Why.Refused.name
    }

    companion object {
        /** Failed swapchain creates in a row (one every 250 ms, so 5 s), as Android counts a picked driver's. */
        private const val SWAP_FAIL_TRIES = 20
        private const val VULKAN_POLL_MS = 500L
        private const val PADS_FIRST_MS = 100L
        private const val PADS_WAIT_MS = 800L
        private const val AWAKE_MS = 3_000L
        /** The supervisor's grace after a close signal is 12 s (joey64_run.c's CLOSE_GRACE_S); the window and the rest take the last of it. */
        private const val CLOSE_MS = 10_500L

        /** next.json's extras are GameLaunch's own JSON keys; the file is Joey64's own, so the launch is trusted. */
        fun launchOf(next: RunContract.Next): GameLaunch? =
            if (next.extras.isEmpty()) null
            else GameLaunch.fromJson(JSONObject(next.extras).put("trusted", true).toString())

        fun extrasOf(launch: GameLaunch): Map<String, Any> = JSONObject(launch.forBuild(false).toJson()).toMap()

        /** Why no game can start in this install at all; null when one can. */
        fun missing(): String? = when {
            LinuxGpu.coreFile(LinuxShell.dirs!!) == null -> "no core in this install"
            !LinuxGpu.ensureHost(LinuxShell.dirs!!) -> "the host library can't be loaded"
            else -> null
        }
    }
}
