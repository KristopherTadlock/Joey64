package com.joeysretro.joey64.linux

import com.joeysretro.joey64.linux.proof.GameProofApp
import com.joeysretro.joey64.linux.proof.ProofApp
import com.joeysretro.joey64.linux.proof.ProofFonts
import com.joeysretro.joey64.linux.proof.ProofScript
import com.joeysretro.joey64.linux.proof.ProofState
import com.joeysretro.joey64.linux.proof.loadProofGames
import com.joeysretro.joey64.linux.game.GameInputRouter
import com.joeysretro.joey64.linux.game.GameLifecycle
import com.joeysretro.joey64.linux.game.GameModeSequencer
import com.joeysretro.joey64.linux.game.NoOpLifecycleHooks
import com.joeysretro.joey64.linux.game.OverlayPacer
import com.joeysretro.joey64.linux.game.PaceDeadlineKms
import com.joeysretro.joey64.linux.game.UiLayerBridge
import com.joeysretro.joey64.linux.game.UiLayerProducer
import com.joeysretro.joey64.linux.run.RunContract
import com.joeysretro.joey64.linux.shell.EventKind
import com.joeysretro.joey64.linux.shell.FrameRenderer
import com.joeysretro.joey64.linux.shell.FrameStats
import com.joeysretro.joey64.linux.shell.KeyMapping
import com.joeysretro.joey64.linux.shell.SceneHost
import com.joeysretro.joey64.linux.shell.Sdl
import com.joeysretro.joey64.linux.shell.SdlEventSource
import com.joeysretro.joey64.linux.host.LinuxSevenZ
import com.joeysretro.joey64.linux.shell.ShellDisplay
import com.joeysretro.joey64.linux.shell.ShellEvent
import com.joeysretro.joey64.linux.shell.ShellLoop
import com.joeysretro.joey64.linux.shell.ShellMainDispatcherFactory
import com.joeysretro.joey64.linux.shell.SkiaTarget
import com.joeysretro.joey64.platform.PadKey
import java.io.File
import kotlin.system.exitProcess

/**
 * Entry point (design sections 1, 4, 9). One mode per process: the
 * supervisor (bin/joey64) starts --mode=launcher or --mode=game, this
 * process exits with the code asking for the next mode, and the start
 * file carries the extras. Never two JVMs resident.
 */
fun main(args: Array<String>) {
    val mode = args.firstOrNull { it.startsWith("--mode=") }?.substringAfter('=')
        ?: RunContract.MODE_LAUNCHER
    val exitCode = try {
        runShell(mode, args)
    } catch (t: Throwable) {
        System.err.println("joey64: $mode mode failed: ${t.message}")
        t.printStackTrace()
        1
    }
    exitProcess(exitCode)
}

private fun log(message: String) = println("joey64: $message")

private fun runShell(mode: String, args: Array<String> = emptyArray()): Int {
    val next = RunContract.readAndDeleteNext()
    // The press that asked for this mode (next.json t0), else supervisor start.
    val t0 = next?.t0?.takeIf { it > 0 }
        ?: System.getenv("JOEY64_T0")?.toLongOrNull() ?: 0L
    if (next != null && next.mode != mode) {
        log("next.json asked for ${next.mode}, supervisor started $mode; continuing as $mode")
    }
    val stats = FrameStats(mode)
    val raster = System.getenv("JOEY64_RENDER")?.lowercase() == "raster"
    val allowDesktop = System.getenv("JOEY64_ALLOW_DESKTOP") == "1"
    val window = System.getenv("JOEY64_WINDOW")?.split('x')?.mapNotNull { it.toIntOrNull() }
    val flags = (if (allowDesktop) Sdl.FLAG_ALLOW_DESKTOP else 0)

    LinuxShell.install(args)   // platform actuals (item 4); also installs the 7z reader
    Sdl.open(flags, window?.getOrNull(0) ?: 0, window?.getOrNull(1) ?: 0)
    ShellMainDispatcherFactory.install { Sdl.wake() }
    val dispatcher = ShellMainDispatcherFactory.dispatcher

    var exitCode = RunContract.EXIT_LEAVE
    var target: SkiaTarget? = null
    var host: SceneHost? = null
    try {
        val (panelW, panelH) = Sdl.drawableSize().let { it[0] to it[1] }
        val display = ShellDisplay.fromEnvironment(panelW, panelH, Sdl.panelRotation())
        log("driver=${Sdl.driverName()} gl=${Sdl.glVersion()} renderer=${Sdl.glRenderer()}")
        log("panel=${panelW}x$panelH rotation=${display.rotation} density=${display.density} " +
            "logical=${display.logicalWidth}x${display.logicalHeight} " +
            "(${display.widthDp.toInt()}x${display.heightDp.toInt()}dp) render=${if (raster) "raster" else "gl"}")
        Sdl.setSwapInterval(1)

        val skia = SkiaTarget(display, raster).also { it.open() }
        target = skia
        val shellThread = Thread.currentThread()
        val sceneHost = SceneHost(display, dispatcher) {
            // A state change from another thread must wake the loop;
            // on the shell thread the loop is already awake.
            if (Thread.currentThread() !== shellThread) Sdl.wake()
        }
        host = sceneHost

        val fonts = ProofFonts.load()
        val state = ProofState()
        var stop = false

        // Game mode (design 03): sequencer/lifecycle/router/pacer seams around
        // the proof scene until item 9's session and item 10's UI content land.
        // The producer stays invisible (no in-game UI yet), so nothing renders
        // or composites; the proof scene still presents through SkiaTarget.
        var gameSequencer: GameModeSequencer? = null
        var gameRouter: GameInputRouter<Int>? = null
        var quitGame: () -> Unit = {}
        if (mode == RunContract.MODE_GAME) {
            PaceDeadlineKms.log(Sdl.refreshHz().takeIf { it > 0 }?.toDouble() ?: 60.0) { log(it) }
            val producer = if (UiLayerBridge.available) {
                UiLayerProducer(display.logicalWidth, display.logicalHeight,
                    { canvas, ns -> sceneHost.render(canvas, ns) })
                    .also { if (it.open()) it.setVisible(false) }
            } else {
                log("game: no host library in this dist; UI layer unavailable (proof only)")
                null
            }
            val pacer = OverlayPacer(Sdl.refreshHz().takeIf { it > 0 } ?: 60)
            pacer.invalidate() // item 10 drives this from scene invalidations
            val sequencer = GameModeSequencer(
                object : GameModeSequencer.Hooks {
                    override fun stopUiProduction() { producer?.close() }
                    // Session/audio/controller/window steps are item 9's; the
                    // finally below still owns window + SDL_Quit for the proof.
                },
                log = { log(it) },
            )
            gameSequencer = sequencer
            sequencer.startProgress { stats.framesPresented.toLong() }
            val lifecycle = GameLifecycle(NoOpLifecycleHooks, onTeardown = {
                sequencer.teardown(GameModeSequencer.Exit.LEAVE)
                exitCode = RunContract.EXIT_LEAVE
                stop = true
                Sdl.wake()
            }, log = { log(it) })
            // SIGTERM/SIGINT: background (no quit save), teardown, exit 0 --
            // inside the supervisor's 5-second grace (design 03 section 8).
            for (signal in listOf("TERM", "INT")) {
                runCatching {
                    sun.misc.Signal.handle(sun.misc.Signal(signal)) {
                        lifecycle.terminate("SIG$signal")
                    }
                }
            }
            quitGame = {
                exitCode = sequencer.teardown(
                    GameModeSequencer.Exit.QUIT_TO_LIBRARY,
                    result = RunContract.Result(
                        RunContract.Ended.QUIT,
                        framesDrawn = stats.framesPresented.toLong(),
                    ),
                )
                stop = true
            }
            gameRouter = GameInputRouter(
                hotkeys = { padKey ->
                    if (padKey == PadKey.BUTTON_B) {
                        quitGame()
                        true
                    } else {
                        false
                    }
                },
                uiCaptures = { false }, // item 10's UI captures when up
                toUi = {},
                toGame = { padKey -> sceneHost.sendKey(
                    KeyMapping.composeKeyForPadKey(padKey) ?: return@GameInputRouter, true) },
            )
        }

        fun switchTo(nextMode: String, extras: Map<String, Any>) {
            RunContract.writeNext(
                RunContract.Next(nextMode, extras = extras, t0 = System.nanoTime()))
            exitCode = RunContract.exitCodeFor(nextMode)
            stop = true
        }

        when (mode) {
            RunContract.MODE_GAME -> {
                val title = next?.extras?.get(RunContract.EXTRA_TITLE) as? String ?: ""
                sceneHost.setContent {
                    GameProofApp(title, fonts) { quitGame() }
                }
            }
            else -> {
                val games = loadProofGames()
                log("proof library: ${games.size} games " +
                    if (System.getenv("JOEY64_PROOF_LIBRARY") != null) "(fixture)" else "(synthetic)")
                sceneHost.setContent {
                    ProofApp(games, fonts, state,
                        onPlay = { game ->
                            switchTo(RunContract.MODE_GAME, mapOf(
                                RunContract.EXTRA_ROM_PATH to (game.coverFile?.path ?: ""),
                                RunContract.EXTRA_TITLE to game.title,
                            ))
                        },
                        onBack = { /* library root: B does nothing, as on Android */ })
                }
            }
        }

        val stickHeld = mutableSetOf<Int>()
        fun injectPadKey(padKey: Int, down: Boolean) {
            val key = KeyMapping.composeKeyForPadKey(padKey) ?: return
            if (mode == RunContract.MODE_GAME && down) {
                gameRouter?.padEvent(padKey) // hotkey, UI, or game: router decides
                return
            }
            sceneHost.sendKey(key, down)
        }

        fun onEvent(event: ShellEvent) {
            when (event.kind) {
                EventKind.QUIT -> { exitCode = RunContract.EXIT_LEAVE; stop = true }
                EventKind.AUDIO_REMOVED ->
                    // Item 9/13 reopen on the default device; log the seam now.
                    log("audio device removed (id=${event.code}, capture=${event.value})")
                EventKind.AUDIO_ADDED ->
                    log("audio device added (id=${event.code}, capture=${event.value})")
                EventKind.BUTTON_DOWN, EventKind.BUTTON_UP -> {
                    KeyMapping.padKeyForButton(event.code)?.let {
                        injectPadKey(it, event.kind == EventKind.BUTTON_DOWN)
                    }
                }
                EventKind.KEY_DOWN, EventKind.KEY_UP -> {
                    KeyMapping.padKeyForScancode(event.code)?.let {
                        injectPadKey(it, event.kind == EventKind.KEY_DOWN)
                    }
                }
                EventKind.AXIS -> {
                    val direction = KeyMapping.stickDirection(event.code, event.value)
                    val axisKeys = if (event.code == 0)
                        setOf(PadKey.DPAD_LEFT, PadKey.DPAD_RIGHT)
                    else setOf(PadKey.DPAD_UP, PadKey.DPAD_DOWN)
                    for (key in axisKeys) {
                        if (key == direction && key !in stickHeld) {
                            stickHeld += key
                            injectPadKey(key, down = true)
                        } else if (key != direction && key in stickHeld) {
                            stickHeld -= key
                            injectPadKey(key, down = false)
                        }
                    }
                }
            }
        }

        val maxFrames = System.getenv("JOEY64_PROOF_FRAMES")?.toIntOrNull() ?: 0
        // Scripted scroll for smoke/measurement runs: Down repeated on a
        // timer, because an idle launcher correctly presents no frames
        // for a frame-count limit to count.
        val autoScroll = System.getenv("JOEY64_PROOF_SCROLL") == "1"

        var frameCheck = false
        val renderer = object : FrameRenderer {
            override fun frameWanted(): Boolean = sceneHost.frameWanted()
            override fun renderFrame() {
                val startNs = System.nanoTime()
                sceneHost.render(skia.canvas(), startNs)
                // Check before present: after swap the back buffer is
                // undefined, so a post-swap snapshot can read black.
                if (stats.framesPresented == 9) {
                    frameCheck = runCatching { skia.frameNonEmpty() }.getOrDefault(false)
                    System.getenv("JOEY64_PROOF_PNG")?.let { path ->
                        runCatching { skia.dumpPng(File(path)) }
                    }
                }
                val swapUs = skia.present()
                val endNs = System.nanoTime()
                stats.recordFrame((endNs - startNs) / 1e6, swapUs / 1000.0, endNs)
                if (stats.framesPresented == 1) {
                    log("first frame presented")
                    stats.sampleMilestone("first-frame")
                }
                stats.samplePeriodic(endNs)
                if (state.gridFocused || mode == RunContract.MODE_GAME) {
                    stats.markInteractive(endNs)
                }
            }
        }

        val proofTimeoutMs = System.getenv("JOEY64_PROOF_TIMEOUT_MS")?.toLongOrNull() ?: 0L
        val loopStartNs = System.nanoTime()
        val loop = ShellLoop(
            events = SdlEventSource(),
            renderer = renderer,
            drainMain = { dispatcher.drain() },
            onEvent = ::onEvent,
            script = ProofScript.fromEnvironment(mode)
                ?: if (autoScroll && mode != RunContract.MODE_GAME)
                    ProofScript.parse("hold down 3600000") else null,
            onScript = { injection ->
                if (injection.quit) {
                    exitCode = RunContract.EXIT_LEAVE
                    stop = true
                } else {
                    injectPadKey(injection.padKey, injection.down)
                }
            },
            shouldStop = {
                stop || (proofTimeoutMs > 0 &&
                    (System.nanoTime() - loopStartNs) / 1_000_000L >= proofTimeoutMs)
            },
            maxFrames = maxFrames,
            refreshHz = Sdl.refreshHz().takeIf { it > 0 } ?: 60,
            wakeInMs = {
                if (proofTimeoutMs > 0)
                    (proofTimeoutMs - (System.nanoTime() - loopStartNs) / 1_000_000L)
                        .coerceAtLeast(0)
                else null
            },
        )
        loop.run()

        stats.sampleMilestone("end")
        val nonEmpty = frameCheck ||
            runCatching { skia.frameNonEmpty() }.getOrDefault(false)
        val extra = mapOf(
            "FRAMECHECK" to "nonEmpty=$nonEmpty",
            "FOCUSED_INDEX" to state.focusedIndex.toString(),
            "COLUMNS" to state.columns.toString(),
            "DRIVER" to Sdl.driverName(),
        )
        stats.reportLines(t0, skia.modeName, extra).forEach { log(it) }
        System.getenv("JOEY64_REPORT")?.let { path ->
            stats.writeReport(File(path), t0, skia.modeName, extra)
        }
        if (maxFrames > 0 && !nonEmpty) {
            System.err.println("joey64: proof run drew an empty frame")
            exitCode = 1
        }
        return exitCode
    } finally {
        runCatching { host?.close() }
        runCatching { target?.close() }
        runCatching { Sdl.close() }
    }
}
