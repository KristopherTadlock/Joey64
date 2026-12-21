package com.joeysretro.joey64.linux.game

import com.joeysretro.joey64.NativeBridge
import com.joeysretro.joey64.game.DevCommand
import com.joeysretro.joey64.game.DevControl
import com.joeysretro.joey64.game.EnvSink
import com.joeysretro.joey64.game.GameHooks
import com.joeysretro.joey64.game.GameLaunch
import com.joeysretro.joey64.game.GamePlatform
import com.joeysretro.joey64.game.GameSession
import com.joeysretro.joey64.game.GpuSetup
import com.joeysretro.joey64.game.RumbleOut
import com.joeysretro.joey64.game.SessionEnd
import com.joeysretro.joey64.game.SessionExit
import com.joeysretro.joey64.game.Ticker
import java.io.File
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.ServerSocketChannel
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Item 9's Linux layer: the hooks [GameSession] needs on Linux, fed by
 * item 3's game-mode edges. Exits are item 3's exit codes / re-exec
 * (through [onClose]/[onRestart] the game mode owns), env goes through
 * item 1's JNI shim, GPU is item 11's Linux profile (no trial, D6),
 * rumble is item 5's, the UI is item 10's shared model (hosted by
 * InGameScene); system hooks are item 13's Linux actuals (keep-awake,
 * stats, the no-microphone pop-up).
 */
class LinuxGameShell(
    private val envSink: EnvSink,
    private val renderer: () -> String = {
        // Item 11 section 1: Auto from the probe (features only, no trial).
        val dirs = com.joeysretro.joey64.linux.LinuxShell.dirs
        if (dirs == null) "gliden64" else {
            val device = com.joeysretro.joey64.platform.JvmKeyValueStore(dirs.sharedPrefs, "device")
            val video = com.joeysretro.joey64.video.VideoStore(
                java.io.File(dirs.files, "video"), preservePlatformOwned = true).forGame(null)
            com.joeysretro.joey64.linux.video.LinuxGpu.resolveRenderer(
                dirs, device, video[com.joeysretro.joey64.video.VideoKey.Renderer], md5 = null).value
        }
    },
    private val rumble: RumbleOut = RumbleOut { _, _, _ -> },
    private val onClose: (SessionEnd) -> Unit,
    private val onRestart: (GameLaunch) -> Unit,
    private val onEndProcess: () -> Unit,
    private val log: (String) -> Unit = {},
    /** Item 10's shared in-game UI model, hosted by InGameScene; null keeps the no-op UI. */
    private val ui: com.joeysretro.joey64.game.InGameUi? = null,
    /** The game's code, for the VRU pop-up's wording (Pikachu or the game). */
    private val gameCode: () -> String? = { null },
) {
    private var keepAwakeHandle: AutoCloseable? = null
    private var micNoneShown = false
    private var micWatching = false
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "joey64-ticker").apply { isDaemon = true }
    }

    val ticker = object : Ticker {
        override fun after(delayMs: Long, run: () -> Unit): Ticker.Handle {
            val f = scheduler.schedule(run, delayMs, TimeUnit.MILLISECONDS)
            return object : Ticker.Handle { override fun cancel() { f.cancel(false) } }
        }
    }

    fun hooks(): GameHooks {
        val services = com.joeysretro.joey64.linux.LinuxSystemServicesHolder.services
        // Item 13 section 5: the opt-in volume keys show Joey64's pop-up.
        com.joeysretro.joey64.linux.system.LinuxSystem.controls?.onVolume = { percent ->
            val words = com.joeysretro.joey64.launcher.text.JvmWords
            ui?.showPopup(com.joeysretro.joey64.launcher.ingame.InGamePopup(
                "volume", com.joeysretro.joey64.launcher.ingame.InGamePopup.Kind.Volume,
                words.get(com.joeysretro.joey64.Str.ingame_volume_label),
                words.get(com.joeysretro.joey64.Str.ingame_percent, percent),
                "", bar = percent / 100f))
        }
        return GameHooks(
            exit = object : SessionExit {
                override fun close(end: SessionEnd) = onClose(end)
                override fun restart(next: GameLaunch) = onRestart(next)
                override fun endProcess() = onEndProcess()
            },
            envSink = envSink,
            gpu = object : GpuSetup {
                override fun beforeCore(): String = renderer()
            },
            rumble = rumble,
            system = object : com.joeysretro.joey64.game.SystemHooks {
                override fun keepAwake(on: Boolean) {
                    if (on) {
                        if (keepAwakeHandle == null)
                            keepAwakeHandle = services?.keepAwake?.hold("a game is running")
                    } else {
                        runCatching { keepAwakeHandle?.close() }
                        keepAwakeHandle = null
                    }
                }
                // Audio focus, wifi lock, game state, refresh vote and
                // cutout have no Linux counterpart (caps say so); the
                // firmware owns them.
            },
            stats = object : com.joeysretro.joey64.game.DeviceStats {
                override fun sample(): Map<String, String> {
                    if (services == null) return emptyMap()
                    val readings = services.stats.read(wantLoad = true, wantRam = true)
                    val battery = services.power.battery()
                    val out = LinkedHashMap<String, String>()
                    readings.cpuBusy?.let { out["cpu"] = "$it%" }
                    readings.gpuBusy?.let { out["gpu"] = "$it%" }
                    battery?.percent?.let { out["battery"] = "$it%" }
                    battery?.tempC?.let { out["batteryTemp"] = "%.0f C".format(it) }
                    services.thermal.hottestC()?.let { out["temp"] = "%.0f C".format(it) }
                    if (readings.ramUsedGb != null && readings.ramTotalGb != null)
                        out["ram"] = "%.1f/%.1f GB".format(readings.ramUsedGb, readings.ramTotalGb)
                    return out
                }
            },
            mic = object : com.joeysretro.joey64.game.MicAccess {
                // Linux has no microphone permission to ask for; whether a
                // capture device exists is the host's answer.
                override fun askForVoice() {}
                override fun silencedWatch() {
                    if (micWatching || micNoneShown) return
                    micWatching = true
                    fun poll() {
                        if (micNoneShown) { micWatching = false; return }
                        val failed = runCatching { NativeBridge.vruMicFailed() }.getOrDefault(0)
                        if (failed > 0) {
                            micNoneShown = true
                            micWatching = false
                            val words = com.joeysretro.joey64.launcher.text.JvmWords
                            val pikachu = com.joeysretro.joey64.voice.SpeechModels
                                .isPikachu(gameCode())
                            log("voice: the game listened but this device has no microphone")
                            ui?.showPopup(com.joeysretro.joey64.launcher.ingame.InGamePopup(
                                "micnone",
                                com.joeysretro.joey64.launcher.ingame.InGamePopup.Kind.MicOff,
                                words.get(com.joeysretro.joey64.Str.ingame_mic_none_label),
                                words.get(if (pikachu) com.joeysretro.joey64.Str.ingame_mic_none_pikachu
                                    else com.joeysretro.joey64.Str.ingame_mic_none_game),
                                "", stayMs = 6_000))
                            return
                        }
                        ticker.after(500) { poll() }
                    }
                    poll()
                }
            },
            ui = ui ?: object : com.joeysretro.joey64.game.InGameUi {},
            ticker = ticker,
        )
    }

    companion object {
        /**
         * Item 13 section 2: the N64_VRU_MODEL value for [code] — the
         * downloaded model's directory under the shared
         * files/system/vru/<lang>/, or null (unset) when none is ready,
         * as MainActivity sets it on Android.
         */
        fun vruModelEnv(code: String?, filesDir: File): String? {
            val model = com.joeysretro.joey64.voice.SpeechModels.forCode(code) ?: return null
            return if (com.joeysretro.joey64.voice.SpeechModels.ready(filesDir, model))
                com.joeysretro.joey64.voice.SpeechModels.dir(filesDir, model).path
            else null
        }
    }

    fun session(launch: GameLaunch, work: GameSession.Work): GameSession =
        GameSession(launch, GamePlatform.Linux, NativeBridge, hooks(), work, log)
}

/**
 * Item 9 section 13: the debug-build dev socket, the Linux twin of
 * Android's debug broadcast receivers. Listens on
 * $XDG_RUNTIME_DIR/joey64-dev.sock (mode 0600), one command per line,
 * parsed by the shared [DevControl]. Release builds open nothing: the
 * caller only constructs this when build info says debug.
 */
class DevSocket(
    private val runtimeDir: File,
    private val handle: (DevCommand) -> Unit,
    private val log: (String) -> Unit = {},
    /** Item 10's shared in-game UI model, hosted by InGameScene; null keeps the no-op UI. */
    private val ui: com.joeysretro.joey64.game.InGameUi? = null,
    /** The game's code, for the VRU pop-up's wording (Pikachu or the game). */
    private val gameCode: () -> String? = { null },
) {
    private var keepAwakeHandle: AutoCloseable? = null
    private var micNoneShown = false
    private var micWatching = false
    @Volatile private var server: ServerSocketChannel? = null
    private var thread: Thread? = null

    val socketFile: File get() = File(runtimeDir, "joey64-dev.sock")

    fun start() {
        runtimeDir.mkdirs()
        socketFile.delete()
        val ch = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
        ch.bind(UnixDomainSocketAddress.of(socketFile.toPath()))
        try {
            Files.setPosixFilePermissions(socketFile.toPath(), PosixFilePermissions.fromString("rw-------"))
        } catch (e: Exception) {
            log("dev socket: cannot set 0600 on $socketFile: $e")
        }
        server = ch
        thread = Thread({
            while (server != null) {
                val client = try { ch.accept() } catch (e: Exception) { break }
                Thread({
                    client.use { c ->
                        val buf = java.nio.ByteBuffer.allocate(4096)
                        val text = StringBuilder()
                        while (c.read(buf) > 0) {
                            buf.flip(); text.append(String(buf.array(), 0, buf.remaining())); buf.clear()
                            var nl = text.indexOf("\n")
                            while (nl >= 0) {
                                val line = text.substring(0, nl); text.delete(0, nl + 1)
                                DevControl.parse(line)?.let(handle) ?: log("dev socket: unknown command: $line")
                                nl = text.indexOf("\n")
                            }
                        }
                        if (text.isNotBlank()) DevControl.parse(text.toString())?.let(handle)
                    }
                }, "joey64-dev-client").apply { isDaemon = true }.start()
            }
        }, "joey64-dev-socket").apply { isDaemon = true; start() }
        log("dev socket: listening on $socketFile")
    }

    fun stop() {
        val ch = server; server = null
        try { ch?.close() } catch (e: Exception) { /* already closed */ }
        socketFile.delete()
    }
}
