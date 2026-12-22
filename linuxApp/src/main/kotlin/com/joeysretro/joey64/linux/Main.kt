package com.joeysretro.joey64.linux

import com.joeysretro.joey64.controls.ConnectedPads
import com.joeysretro.joey64.controls.LidTouch
import com.joeysretro.joey64.controls.PadRules
import com.joeysretro.joey64.controls.RumbleRouter
import com.joeysretro.joey64.controls.TriggerKeys
import com.joeysretro.joey64.launcher.controls.UiInput
import com.joeysretro.joey64.linux.input.EvdevDevices
import com.joeysretro.joey64.linux.input.EvdevReader
import com.joeysretro.joey64.linux.input.InputAction
import com.joeysretro.joey64.linux.input.LinuxVibrators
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
import com.joeysretro.joey64.linux.cli.ExitCode
import com.joeysretro.joey64.linux.cli.LaunchArgs
import com.joeysretro.joey64.linux.cli.LaunchRequest
import com.joeysretro.joey64.linux.probe.CapabilityProbe
import com.joeysretro.joey64.linux.probe.NativeFacts
import com.joeysretro.joey64.linux.probe.ScalingTier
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
import com.joeysretro.joey64.linux.shell.ShellScheduler
import com.joeysretro.joey64.linux.shell.SkiaTarget
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PointerAction
import com.joeysretro.joey64.platform.PointerEvent
import java.io.File
import kotlin.system.exitProcess

/**
 * Entry point (design sections 1, 4, 9). One mode per process: the
 * supervisor (bin/joey64) starts --mode=launcher or --mode=game, this
 * process exits with the code asking for the next mode, and the start
 * file carries the extras. Never two JVMs resident.
 */
fun main(args: Array<String>) {
    // Item 11 sections 8-9: helper modes never open SDL/Compose/Skia.
    val helper = args.firstOrNull { it in setOf("--texconv", "--warm", "--warm2") }
    if (helper != null) {
        val code = try {
            when (helper) {
                "--texconv" -> com.joeysretro.joey64.linux.video.TexConvMain.run(args)
                "--warm" -> com.joeysretro.joey64.linux.video.WarmMain.run(args, second = false)
                else -> com.joeysretro.joey64.linux.video.WarmMain.run(args, second = true)
            }
        } catch (t: Throwable) {
            System.err.println("joey64: $helper failed: ${t.message}")
            t.printStackTrace()
            1
        }
        exitProcess(code)
    }
    // Item 14 section 1: the public command line. The supervisor owns the
    // same parse for --help/--version and the file checks; a JVM started
    // directly answers them here. --frontend is the supervisor's hand-off.
    val frontend = LaunchArgs.frontendPath(args)?.let { path ->
        when (val r = LaunchArgs.validate(File(path))) {
            is LaunchRequest.FrontendStart -> r
            is LaunchRequest.Error -> {
                System.err.println(r.message)
                exitProcess(r.exitCode)
            }
            else -> null
        }
    }
    if (frontend == null) {
        when (val request = LaunchArgs.parse(LaunchArgs.stripInternal(args))) {
            is LaunchRequest.Help -> { println(LaunchRequest.HELP); return }
            is LaunchRequest.Version -> { println(versionText()); return }
            is LaunchRequest.Probe -> { println(probeJson(args)); return }
            is LaunchRequest.Error -> {
                System.err.println(request.message)
                exitProcess(request.exitCode)
            }
            is LaunchRequest.FrontendStart -> {
                // A ROM named on the JVM's own command line (no supervisor):
                // start game mode with it, as the supervisor would.
                System.err.println("joey64: start games through bin/joey64 (the supervisor)")
                exitProcess(ExitCode.BAD_ARGS)
            }
            LaunchRequest.Library -> Unit
        }
    }
    val mode = args.firstOrNull { it.startsWith("--mode=") }?.substringAfter('=')
        ?: RunContract.MODE_LAUNCHER
    val exitCode = try {
        runShell(mode, args, frontend)
    } catch (t: Throwable) {
        // Item 14 section 6: no usable display/GL path is exit 5, said
        // plainly on stderr and the console, never a black screen.
        val msg = t.message ?: ""
        if (listOf("SDL", "GLES", "EGL", "kmsdrm", "libjoey64shell")
                .any { msg.contains(it, ignoreCase = true) }) {
            val why = "joey64: no usable display: ${t.message}"
            System.err.println(why)
            runCatching { File("/dev/console").appendText(why + "\n") }
            ExitCode.INTERNAL_NO_DISPLAY
        } else {
            System.err.println("joey64: $mode mode failed: ${t.message}")
            t.printStackTrace()
            ExitCode.CRASH
        }
    }
    exitProcess(exitCode)
}

private fun log(message: String) = println("joey64: $message")

/** --version: version, fork commit and core commit, not-official notice. */
private fun versionText(): String {
    val install = File(System.getProperty("joey64.install", "."))
    File(install, "share/joey64/VERSION").takeIf { it.isFile }?.let {
        return it.readText().trim()
    }
    val build = com.joeysretro.joey64.platform.JvmBuildInfo.load()
    val core = File(install, "share/joey64/core-version-linux.txt")
        .takeIf { it.isFile }?.readLines()
        ?.firstOrNull { it.startsWith("commit:") }?.substringAfter(':')?.trim()
        ?.substringBefore(' ') ?: "unknown"
    return "Joey64 for Linux ${build.versionName}, built from the KristopherTadlock fork; " +
        "not an official Joey64 release\ncommit: ${build.gitCommit}\ncore: $core"
}

/** --probe: the capability report as JSON, exit 0 even when it is fatal. */
private fun probeJson(args: Array<String>): String {
    val install = File(System.getProperty("joey64.install", "."))
    val dirs = com.joeysretro.joey64.platform.JvmAppDirs.resolve(
        args, installLibs = File(install, "lib/native"))
    val native = runCatching { NativeFacts.parse(Sdl.probeFacts()) }
        .getOrDefault(NativeFacts())
    val report = CapabilityProbe.collect(
        configDir = ScalingTier.configDir(),
        dataDir = dirs.files, cacheDir = dirs.cache, native = native)
    return report.toJson().toString(2)
}

private fun runShell(mode: String, args: Array<String> = emptyArray(),
                     frontend: LaunchRequest.FrontendStart? = null): Int {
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
    // Item 14 section 6: the capability probe at every start, logged as one
    // block; a fatal writable-roots result exits 5 before any frame.
    run {
        val dirs0 = LinuxShell.dirs!!
        val native = runCatching { NativeFacts.parse(Sdl.probeFacts()) }
            .getOrDefault(NativeFacts())
        val report = CapabilityProbe.collect(
            configDir = ScalingTier.configDir(), dataDir = dirs0.files,
            cacheDir = dirs0.cache, native = native)
        report.logLines().forEach { log(it) }
        LinuxShell.probeReport = report
        report.fatal?.let {
            System.err.println("joey64: $it")
            return ExitCode.INTERNAL_NO_DISPLAY
        }
    }
    // Item 14: a frontend start whose game cannot start (no core in this
    // install) closes with exit 3 and a one-line reason, as Android's
    // notStarted closes the game screen instead of leaving it black.
    if (frontend != null && mode == RunContract.MODE_GAME) {
        val launch = frontend.launch()
        log("frontend start: ${frontend.path.path} outside=true saveName=${frontend.saveName} " +
            "disk=${launch.isDisk} (Continue on Play is item 9's session controller)")
        if (com.joeysretro.joey64.linux.video.LinuxGpu.coreFile(LinuxShell.dirs!!) == null) {
            val why = "joey64: ${frontend.path.name} did not start: no core in this install"
            System.err.println(why)
            log(why)
            runCatching {
                RunContract.writeResult(RunContract.Result(
                    RunContract.Ended.START_FAILED, why = "no core"))
            }
            return ExitCode.INTERNAL_NOT_STARTED
        }
        // Recently played at start (and again at quit, below).
        runCatching {
            com.joeysretro.joey64.RecentlyPlayed.record(
                LinuxShell.dirs!!.files,
                com.joeysretro.joey64.RecentlyPlayed.entryForFile(frontend.path))
        }
    }
    // Item 13 section 7: the language before any scene is built.
    LinuxSystemServicesHolder.language().applyAtStart()
    // Item 12: RA sign-in/queue in both modes, as Android's activities do.
    com.joeysretro.joey64.achievements.RaBridge.init(LinuxOnline.env(args))
    Sdl.open(flags, window?.getOrNull(0) ?: 0, window?.getOrNull(1) ?: 0)
    ShellMainDispatcherFactory.install { Sdl.wake() }
    val dispatcher = ShellMainDispatcherFactory.dispatcher

    var exitCode = RunContract.EXIT_LEAVE
    var keepAwake: AutoCloseable? = null
    var target: SkiaTarget? = null
    var host: SceneHost? = null
    var inputReader: EvdevReader? = null
    try {
        val (panelW, panelH) = Sdl.drawableSize().let { it[0] to it[1] }
        // Item 13 sections 4/9: system services, display decided at start.
        val panelTurn = Sdl.panelRotation().takeIf { it >= 0 } ?: 0
        val displayState = com.joeysretro.joey64.linux.system.linuxDisplayState(
            panelW, panelH, panelTurn)
        val network = LinuxOnline.env(args).network
            as? com.joeysretro.joey64.platform.LinuxNetworkState
            ?: com.joeysretro.joey64.platform.LinuxNetworkState()
        val systemServices = com.joeysretro.joey64.linux.system.LinuxSystem
            .services(displayState, network)
        LinuxSystemServicesHolder.services = systemServices
        var display = ShellDisplay.fromEnvironment(panelW, panelH, Sdl.panelRotation())
        // Item 13 section 10: the library's turn at shell start (launcher
        // only; a game's turn is item 11's). A change applies next start.
        if (mode != RunContract.MODE_GAME && displayState.canTurn && !displayState.external &&
            System.getenv("JOEY64_ROTATION") == null) {
            val turn = runCatching {
                val store = com.joeysretro.joey64.video.VideoStore(
                    File(LinuxShell.dirs!!.files, "video"), preservePlatformOwned = true)
                when (com.joeysretro.joey64.video.ScreenTurn.library(store.all())) {
                    com.joeysretro.joey64.video.ScreenTurn.Turn.PORTRAIT ->
                        com.joeysretro.joey64.video.ScreenTurn.PORTRAIT_DEGREES
                    com.joeysretro.joey64.video.ScreenTurn.Turn.LANDSCAPE -> 0
                    else -> if (com.joeysretro.joey64.linux.system.IioAccelerometer().portrait())
                        com.joeysretro.joey64.video.ScreenTurn.PORTRAIT_DEGREES else 0
                }
            }.getOrDefault(0)
            if (turn != 0) {
                display = display.copy(rotation = (display.rotation + turn) % 360)
                log("library turn ${turn} degrees (rotation ${display.rotation})")
            }
        }
        // Item 13: keep-awake for the game process; the launcher lets the
        // firmware's idle policy run.
        keepAwake = if (mode == RunContract.MODE_GAME)
            systemServices.keepAwake.hold("a game is running") else null
        // System events are logged and wake the loop; the firmware owns
        // what power/lid/sleep actually do.
        Thread({
            kotlinx.coroutines.runBlocking {
                systemServices.events.events.collect { event ->
                    log("system event: $event")
                    Sdl.wake()
                }
            }
        }, "j64-system-log").apply { isDaemon = true; start() }
        com.joeysretro.joey64.linux.system.LinuxSystem.controls?.onVolume = { percent ->
            log("volume $percent% (JOEY64_SYSTEM_KEYS=joey64)")
        }
        LinuxShell.screen = Triple(panelW, panelH, (display.density * 160).toInt())
        log("driver=${Sdl.driverName()} gl=${Sdl.glVersion()} renderer=${Sdl.glRenderer()}")
        // The probe's display half, now SDL is up: tier with reasons, and
        // the Device info summary (Settings > About).
        runCatching {
            val gl = com.joeysretro.joey64.video.GlProbe(Sdl.glRenderer(), Sdl.glVersion(), emptyList())
            val dirs1 = LinuxShell.dirs!!
            val report = CapabilityProbe.collect(
                configDir = ScalingTier.configDir(), dataDir = dirs1.files,
                cacheDir = dirs1.cache,
                native = runCatching { NativeFacts.parse(Sdl.probeFacts()) }
                    .getOrDefault(NativeFacts()),
                sdlDriver = Sdl.driverName(),
                glesMajor = gl.esMajor, glesMinor = gl.esMinor, glRenderer = gl.renderer,
                vulkanDisplay = runCatching { Sdl.vulkanSurface() }.getOrDefault(false),
                sdlVulkan = runCatching { Sdl.vulkanSurface() }.getOrDefault(false),
                panelWidth = panelW, panelHeight = panelH)
            report.logLines().forEach { log(it) }
            LinuxShell.probeReport = report
            com.joeysretro.joey64.launcher.ports.LinuxCapabilityHolder.summary =
                "tier ${report.tier}, GLES ${report.glesMajor}.${report.glesMinor}, " +
                "driver ${report.sdlDriver ?: "?"}, " +
                if (report.vulkanLoader) "Vulkan loader present" else "no Vulkan"
        }
        log("panel=${panelW}x$panelH rotation=${display.rotation} density=${display.density} " +
            "logical=${display.logicalWidth}x${display.logicalHeight} " +
            "(${display.widthDp.toInt()}x${display.heightDp.toInt()}dp) render=${if (raster) "raster" else "gl"}")
        Sdl.setSwapInterval(1)
        // Item 11 section 11: modes/refresh/BFI from item 3's seam; game
        // mode also asks for the top mode.
        com.joeysretro.joey64.linux.video.LinuxGpu.updateDisplayModes(
            gameMode = mode == RunContract.MODE_GAME)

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
            // inside the supervisor's close grace (12 s) (design 03 section 8).
            for (signal in listOf("TERM", "INT")) {
                runCatching {
                    sun.misc.Signal.handle(sun.misc.Signal(signal)) {
                        lifecycle.terminate("SIG$signal")
                    }
                }
            }
            quitGame = {
                if (frontend != null) {
                    // Quit after a frontend start returns to the caller with
                    // 0; the library never opens (item 14 section 2).
                    runCatching {
                        com.joeysretro.joey64.RecentlyPlayed.record(
                            LinuxShell.dirs!!.files,
                            com.joeysretro.joey64.RecentlyPlayed.entryForFile(frontend.path))
                    }
                    exitCode = sequencer.teardown(
                        GameModeSequencer.Exit.LEAVE,
                        result = RunContract.Result(
                            RunContract.Ended.QUIT,
                            framesDrawn = stats.framesPresented.toLong(),
                        ),
                    )
                } else {
                    exitCode = sequencer.teardown(
                        GameModeSequencer.Exit.QUIT_TO_LIBRARY,
                        result = RunContract.Result(
                            RunContract.Ended.QUIT,
                            framesDrawn = stats.framesPresented.toLong(),
                        ),
                    )
                }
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

        val screenTextEntry = com.joeysretro.joey64.launcher.keyboard.SharedTextEntry()
        val screenLifecycle = com.joeysretro.joey64.launcher.host.ShellLifecycleOwner()
        val screenViewModels = com.joeysretro.joey64.launcher.host.ScreenViewModelStoreOwner()
        // Item 8: one connected-pads feed for the platform's caps and the evdev reader.
        val connectedPads = ConnectedPads()
        val screenRouter = com.joeysretro.joey64.launcher.host.ScreenKeyRouter(
            keyboard = { screenTextEntry },
            backDispatcher = { com.joeysretro.joey64.launcher.host.BackDispatchers.top },
        )

        fun switchTo(nextMode: String, extras: Map<String, Any>) {
            // Item 6 section 4.2/4.4: hand-off pauses/stops the launcher
            // lifecycle, writes saved state, then destroys it.
            if (nextMode == RunContract.MODE_GAME) {
                screenLifecycle.finish { SavedStateFile.write() }
                screenViewModels.clear()
            }
            RunContract.writeNext(
                RunContract.Next(nextMode, extras = extras, t0 = System.nanoTime()))
            exitCode = RunContract.exitCodeFor(nextMode)
            stop = true
        }
        when (mode) {
            RunContract.MODE_GAME -> {
                val title = frontend?.saveName ?: next?.extras?.get(RunContract.EXTRA_TITLE) as? String ?: ""
                sceneHost.setContent {
                    GameProofApp(title, fonts) { quitGame() }
                }
            }
            else -> {
                val games = loadProofGames()
                log("proof library: ${games.size} games " +
                    if (System.getenv("JOEY64_PROOF_LIBRARY") != null) "(fixture)" else "(synthetic)")
                // Item 6: the screen host (popup layers, back, lifecycle,
                // keyboard, browser) around the launcher composition.
                SavedStateFile.readAndDelete()
                screenLifecycle.create()
                val screenPlatform = LinuxJoeyPlatform(connectedPads)
                val launcherContent: @androidx.compose.runtime.Composable () -> Unit = {
                    com.joeysretro.joey64.launcher.host.ScreenHost(
                        platform = screenPlatform,
                        textEntry = screenTextEntry,
                        lifecycleOwner = screenLifecycle,
                        viewModelStoreOwner = screenViewModels,
                        onRootBack = { /* library root: B does nothing, as on Android */ },
                    ) {
                    // The real shared launcher; Settings/Controls are
                    // shared (item 8), Netplay hides until item 12, and game
                    // start is items 3+9 (NoGameStarter logs).
                    val model = com.joeysretro.joey64.launcher.host.joeyViewModel { platform, saved ->
                        com.joeysretro.joey64.launcher.LibraryModel(platform, saved) }
                    val importModel = com.joeysretro.joey64.launcher.host.joeyViewModel { platform, _ ->
                        com.joeysretro.joey64.launcher.ImportModel(platform) }
                    val fzModel = com.joeysretro.joey64.launcher.host.joeyViewModel { platform, _ ->
                        com.joeysretro.joey64.launcher.FzImportModel(platform) }
                    val updates = com.joeysretro.joey64.launcher.host.joeyViewModel { platform, _ ->
                        com.joeysretro.joey64.launcher.update.UpdateModel(platform) }
                    com.joeysretro.joey64.launcher.LauncherApp(model, importModel, fzModel, updates)
                    }
                }
                sceneHost.setContent(launcherContent)
                // Item 13 section 7: a language pick rebuilds the scene
                // (ViewModels are retained; the reopen flag opens Settings).
                LinuxSystemServicesHolder.language().rebuild = {
                    dispatcher.dispatch(kotlin.coroutines.EmptyCoroutineContext, Runnable {
                        sceneHost.setContent(launcherContent)
                    })
                }
                screenLifecycle.presented()
            }
        }

        // Kernel input (item 5): evdev reader thread -> queue -> this shell
        // thread -> registry -> shared UiInput -> scene. SDL is video only;
        // its input events are drained and ignored in shell_jni.c.
        val inputScheduler = ShellScheduler()
        val padRules = PadRules({ connectedPads.devices.value })
        val lidTouch = LidTouch()
        var evdevDevices: EvdevDevices? = null
        val uiInput = UiInput(
            scheduler = inputScheduler,
            clock = { System.nanoTime() / 1_000_000L },
            leaveTouchMode = { sceneHost.leaveTouchMode() },
            deviceName = { id -> evdevDevices?.deviceById(id)?.name ?: connectedPads.byId(id)?.name ?: "unknown device" },
            triggerKeys = TriggerKeys.ui,
            sink = { e ->
                val consumed = sceneHost.sendPadKey(e.code, e.down)
                if (!consumed) screenRouter.unconsumedBack(e)
                consumed
            },
        )
        // Item 6 sections 2.5/6.4: keyboard first, raw codes in popup layers.
        uiInput.hooks.register(key = { e -> screenRouter.hook(e) { sceneHost.sendPadEvent(it) } })
        // Item 8: a capture popup sees input before the router (hooks run reverse-registration).
        uiInput.hooks.register(
            key = { e -> com.joeysretro.joey64.launcher.controls.CaptureHooks.hooks.key(e) },
            motion = { e -> com.joeysretro.joey64.launcher.controls.CaptureHooks.hooks.motion(e) })
        val devices = EvdevDevices(
            scheduler = inputScheduler,
            display = { Triple(panelW, panelH, display.rotation) },
            connected = connectedPads,
            listener = object : EvdevDevices.Listener {
                override fun removed(info: com.joeysretro.joey64.controls.PadInfo) {
                    uiInput.deviceGone(info.id)
                }
                override fun key(e: PadKeyEvent) {
                    if (mode == RunContract.MODE_GAME) {
                        // Item 9 wires game input onto PadRoster; until then
                        // preserve the proof path (B quits) on raw codes.
                        if (e.down) gameRouter?.padEvent(e.code)
                        else sceneHost.sendPadKey(e.code, false)
                    } else {
                        uiInput.key(e)
                    }
                }
                override fun motion(e: com.joeysretro.joey64.platform.PadMotionEvent) {
                    if (mode != RunContract.MODE_GAME) uiInput.motion(e)
                }
                override fun pointer(e: PointerEvent) {
                    when (lidTouch.verdict(e)) {
                        LidTouch.Verdict.PASS -> sceneHost.sendPointer(e)
                        LidTouch.Verdict.CANCEL -> sceneHost.sendPointer(
                            PointerEvent(PointerAction.CANCEL, 0, e.pointers, e.time, e.device))
                        LidTouch.Verdict.DROP -> Unit
                    }
                }
                override fun systemKey(e: PadKeyEvent) {
                    // Item 13: power/sleep/wakeup become system events;
                    // volume/brightness step only under the opt-in. The
                    // firmware still sees every key (nothing is grabbed).
                    com.joeysretro.joey64.linux.system.LinuxSystem.events
                        ?.systemKey(e.code, e.down)
                    val acted = com.joeysretro.joey64.linux.system.LinuxSystem.controls
                        ?.handleKey(e.code, e.down) ?: false
                    log("system key device=${e.device} code=${e.code} down=${e.down}" +
                        if (acted) " (joey64 stepped it)" else "")
                }
                override fun switch(device: Int, code: Int, value: Int) {
                    com.joeysretro.joey64.linux.system.LinuxSystem.events?.switch(code, value)
                    log("input switch device=$device code=$code value=$value")
                }
            },
        )
        evdevDevices = devices
        // Constructed here so the Linux rumble seam is wired to the same
        // registry/rules; item 9's session calls setRumbling/stopAll.
        val rumbleRouter = RumbleRouter(LinuxVibrators(devices, padRules))
        val reader = EvdevReader { Sdl.wake() }
        inputReader = reader
        runCatching { reader.start() }
            .onFailure { log("evdev reader unavailable: ${it.message}; proof input only") }
        fun drainInput() {
            inputScheduler.runDue()
            while (true) {
                val action = reader.queue.poll() ?: break
                when (action) {
                    is InputAction.Added -> devices.nodeAdded(action.caps)
                    is InputAction.Removed -> devices.nodeRemoved(action.path)
                    is InputAction.Batch -> devices.rawEvents(action.path, action.events)
                }
            }
            inputScheduler.runDue()
        }

        val proofDownTimes = HashMap<Int, Long>()
        fun injectPadKey(padKey: Int, down: Boolean) {
            if (mode == RunContract.MODE_GAME && down) {
                gameRouter?.padEvent(padKey) // hotkey, UI, or game: router decides
                return
            }
            if (mode == RunContract.MODE_GAME) {
                sceneHost.sendPadKey(padKey, down)
                return
            }
            val now = System.nanoTime() / 1_000_000L
            val downTime = if (down) now.also { proofDownTimes[padKey] = it }
                else proofDownTimes.remove(padKey) ?: now
            uiInput.key(PadKeyEvent(
                device = -1, code = padKey, down = down,
                downTime = downTime, time = now, fromPad = true,
            ))
        }

        fun onEvent(event: ShellEvent) {
            when (event.kind) {
                EventKind.QUIT -> { exitCode = RunContract.EXIT_LEAVE; stop = true }
                EventKind.WAKE -> drainInput()
                EventKind.FOCUS_LOST -> {
                    drainInput()
                    uiInput.focusLost()
                }
                EventKind.AUDIO_REMOVED ->
                    // Item 9/13 reopen on the default device; log the seam now.
                    log("audio device removed (id=${event.code}, capture=${event.value})")
                EventKind.AUDIO_ADDED ->
                    log("audio device added (id=${event.code}, capture=${event.value})")
                // SDL button/key/axis events are not emitted any more:
                // pads, keyboards and touch come from evdev (item 5).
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
            drainMain = {
                val drained = dispatcher.drain()
                drainInput()
                drained
            },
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
                val proofDue = if (proofTimeoutMs > 0)
                    (proofTimeoutMs - (System.nanoTime() - loopStartNs) / 1_000_000L)
                        .coerceAtLeast(0)
                else null
                listOfNotNull(proofDue, inputScheduler.nextDueInMs()).minOrNull()
            },
        )
        loop.run()
        rumbleRouter.stopAll()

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
        // Item 11 sections 8-9: no helper beside a game. Before the
        // supervisor re-execs into game mode, stop --texconv/--warm
        // (stop file, wait for the lock, SIGKILL).
        if (exitCode == RunContract.EXIT_START_GAME || exitCode == RunContract.EXIT_RESTART_GAME) {
            LinuxShell.dirs?.let {
                com.joeysretro.joey64.linux.video.LinuxVideoHooks.stopHelpersForGame(it.files)
            }
        }
        return exitCode
    } finally {
        runCatching { keepAwake?.close() }
        runCatching { inputReader?.stop() }
        runCatching { host?.close() }
        runCatching { target?.close() }
        runCatching { Sdl.close() }
    }
}
