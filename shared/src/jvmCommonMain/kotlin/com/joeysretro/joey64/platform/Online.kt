package com.joeysretro.joey64.platform

import com.joeysretro.joey64.CoreFeatures
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.data.LibraryDb
import com.joeysretro.joey64.launcher.ports.NetworkState
import com.joeysretro.joey64.launcher.text.Words
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.FileSystems
import java.nio.file.StandardWatchEventKinds

/**
 * Item 12 seams (docs/linux/design/12-online.md section 1). The online
 * feature code is shared; each platform layer holds only the operating
 * system call behind one of these. [OnlineEnv] is the bundle the shared
 * objects take where Android code took a Context: Android builds it in
 * :app (AndroidOnline.kt), Linux in :linuxApp (LinuxOnline.kt), and the
 * Android Context overloads in :app keep every existing call site.
 */

/** What reports, netplay and the RA User-Agent say about this device. */
data class DeviceDetails(
    val maker: String? = null,
    val model: String? = null,
    val soc: String? = null,
    val board: String? = null,
    val hardware: String? = null,
    /** "Android 14" or "Linux 6.6.58". */
    val os: String = "",
    /** Android API level; null on Linux (the report's android field is then absent). */
    val androidSdk: Int? = null,
    val deviceName: String? = null,
    val speedModes: Map<String, String> = emptyMap(),
    val screenW: Int? = null,
    val screenH: Int? = null,
    val dpi: Int? = null,
    /** The process name sessions are recorded under (Android's package, "joey64" on Linux). */
    val processName: String = "joey64",
)

/** Unlock sounds: Android's MediaPlayer, Linux's host playEffect. */
interface SoundPlayer {
    /** Play [file] (the user's own) or the [bundled] sound ("unlock_chime"...) at [gain] 0..1. */
    fun play(file: File?, bundled: String?, gain: Float)
    fun stop()
    /** Whether [file] can be decoded here (the own-sound import's check). Blocks. */
    fun canPlay(file: File): Boolean
}

object NoSoundPlayer : SoundPlayer {
    override fun play(file: File?, bundled: String?, gain: Float) {}
    override fun stop() {}
    override fun canPlay(file: File) = false
}

/** Netplay's Wi-Fi locks: Android API; a no-op on Linux (broadcast needs no lock). */
interface NetLocks {
    fun multicast(on: Boolean)
    fun lowLatency(on: Boolean)
}

object NoNetLocks : NetLocks {
    override fun multicast(on: Boolean) {}
    override fun lowLatency(on: Boolean) {}
}

/** One earlier process end, as the reports' crash evidence reads it. */
data class ExitRecord(
    val pid: Int,
    val process: String,
    val at: Long,
    /** ReportJson.ENDED: crash, anr, killed, closed, signal, gone. */
    val ended: String,
    val category: String,
    val kind: String? = null,
    val status: Int? = null,
    val summary: String = "",
    val frames: JSONArray? = null,
    val stack: File? = null,
    val logName: String? = null,
    val fromHistory: Boolean = true,
)

/**
 * Where the OS records how a process ended: Android's
 * getHistoricalProcessExitReasons (with tombstones), Linux's exits.json
 * and crash markers. [stacks]/[receipts] are the kept Java-crash stacks
 * the Android actual matches against its records; [used] collects the
 * ones it claimed. [clean] scrubs a summary before it is kept.
 */
interface ExitHistory {
    fun exits(
        once: Boolean,
        seenFresh: (pid: Int, at: Long, kind: String?) -> Boolean,
        stacks: List<Pair<File, JSONObject>>,
        receipts: List<Pair<File, JSONObject>>,
        used: MutableSet<File>,
        now: Long,
        clean: (String) -> String,
    ): List<ExitRecord>
}

object NoExitHistory : ExitHistory {
    override fun exits(
        once: Boolean, seenFresh: (Int, Long, String?) -> Boolean,
        stacks: List<Pair<File, JSONObject>>, receipts: List<Pair<File, JSONObject>>,
        used: MutableSet<File>, now: Long, clean: (String) -> String,
    ): List<ExitRecord> = emptyList()
}

/** The update check's target (section 8): Android installs, Linux only notifies. */
interface UpdateTarget {
    val installed: String
    val installedCode: Long
    /** The release feed base: Android's repo, the fork's on Linux (build info). */
    val feed: String
    /** The asset this platform offers, version in group 1. */
    val assetPattern: Regex
    val canInstall: Boolean
    /** A downloaded asset is really this app (Android's package check); true where there is no download. */
    fun verifyDownload(file: File): Boolean = true
}

/** RAOfflineProxy (Android only, D6): its status provider, behind a seam so RaBridge is shared. */
interface ProxyHooks {
    fun query(): String?
    fun observe(onChange: () -> Unit)
}

/** Waiting for a file to be renamed into place (state requests' awaitQuit). */
interface FileWatch {
    /** True when [ready] holds, checked before the watch and after each create of [name] in [dir]. */
    fun awaitRename(dir: File, name: String, maxMs: Long, ready: () -> Boolean): Boolean
}

/**
 * The one shared FileWatch (section 1): java.nio.file.WatchService
 * (inotify on both platforms; Android has java.nio.file from API 26 and
 * minSdk is 29). The watch starts before the first [ready] read after it,
 * so a rename between the caller's first read and the watch is not missed:
 * [ready] is read again once the watch is registered.
 */
object WatchFileWatch : FileWatch {
    override fun awaitRename(dir: File, name: String, maxMs: Long, ready: () -> Boolean): Boolean {
        if (ready()) return true
        val deadline = System.nanoTime() + maxMs * 1_000_000L
        val watcher = try {
            FileSystems.getDefault().newWatchService()
        } catch (e: Exception) {
            return poll(deadline, ready)
        }
        watcher.use { ws ->
            try {
                dir.toPath().register(ws, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY)
            } catch (e: Exception) {
                return poll(deadline, ready)
            }
            if (ready()) return true
            while (true) {
                val leftMs = (deadline - System.nanoTime()) / 1_000_000L
                if (leftMs <= 0) return ready()
                val key = try {
                    ws.poll(leftMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt(); return ready()
                } ?: return ready()
                var hit = false
                for (event in key.pollEvents()) {
                    if ((event.context() as? java.nio.file.Path)?.fileName?.toString() == name) hit = true
                    if (event.kind() == StandardWatchEventKinds.OVERFLOW) hit = true
                }
                key.reset()
                if (hit && ready()) return true
            }
        }
    }

    private fun poll(deadline: Long, ready: () -> Boolean): Boolean {
        while (System.nanoTime() < deadline) {
            if (ready()) return true
            try { Thread.sleep(50) } catch (e: InterruptedException) {
                Thread.currentThread().interrupt(); return ready()
            }
        }
        return ready()
    }
}

/** Debug dev switches (section 2): Android's files/dev_<name>, Linux's --dev / JOEY64_DEV. */
object DevSwitches {
    /** The switches named on a command line (`--dev hardcore`, `--dev=hardcore`) and in JOEY64_DEV. */
    fun parse(args: Array<String>, env: Map<String, String> = System.getenv()): Set<String> {
        val out = mutableSetOf<String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "--dev" && i + 1 < args.size -> { out += args[i + 1].split(','); i++ }
                a.startsWith("--dev=") -> out += a.substringAfter('=').split(',')
            }
            i++
        }
        env["JOEY64_DEV"]?.split(',')?.let { out += it }
        return out.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    }
}

/**
 * The online bundle. [parts] carries dirs/build/credentials/assets/share;
 * the rest is what item 12's seams add. Built once per process by each
 * shell; [Online.install] keeps the one the no-argument call sites read.
 */
class OnlineEnv(
    val parts: PlatformParts,
    val kv: (String) -> KeyValueStore,
    val network: NetworkState,
    val sound: SoundPlayer = NoSoundPlayer,
    val netLocks: NetLocks = NoNetLocks,
    val exitHistory: ExitHistory = NoExitHistory,
    val update: UpdateTarget,
    val libraryDb: () -> LibraryDb? = { null },
    /** A debug dev switch by name ("hardcore"); release builds answer false in the actuals. */
    val devSwitch: (String) -> Boolean = { false },
    val proxy: ProxyHooks? = null,
    val words: () -> Words? = { null },
    /** Open a picked file by stored ref (Android document URI, Linux path). */
    val openPicked: (String) -> InputStream? = { ref -> File(ref).takeIf { it.isFile }?.inputStream() },
    /** When this install first appeared (reports' exit floor in testing builds). */
    val installedAt: () -> Long = { System.currentTimeMillis() },
    val runningPids: () -> Set<Int> = { setOf(pid()) },
    val sessionName: () -> String = { "" },
    /** Which joey64-core extensions the bundled core has (netplay gating, section 3). */
    val coreFeatures: () -> CoreFeatures = { CoreFeatures.ALL },
    /** Set an environment variable for the native host/core (null unsets); Android's Os.setenv. */
    val setEnv: (String, String?) -> Unit = { _, _ -> },
    /** A game is running in this process (reports' GPU probe must not run then). */
    val gameRunning: () -> Boolean = { false },
    /** Extra path roots report text is scrubbed of (the data/ROM folders), beyond the built-in list. */
    val scrubRoots: () -> List<String> = { emptyList() },
) {
    val kind: PlatformKind get() = parts.kind
    val dirs: AppDirs get() = parts.dirs
    val files: File get() = parts.dirs.files
    val cache: File get() = parts.dirs.cache
    val build: BuildInfo get() = parts.buildInfo
    val device: DeviceDetails get() = parts.deviceInfo.details()

    companion object {
        fun pid(): Int = try {
            ProcessHandle.current().pid().toInt()
        } catch (e: Exception) { -1 }
    }
}

/** The installed [OnlineEnv], for the call sites that have no platform in hand (native callbacks). */
object Online {
    @Volatile var env: OnlineEnv? = null
        private set

    @Synchronized fun install(env: OnlineEnv) { this.env = env }
    fun require(): OnlineEnv = env ?: error("online env not installed")
}

/** A network state that never calls back and answers online (tests, early starts). */
object NetworkStateAlways : NetworkState {
    override fun hasInternet() = true
    override fun onAvailable(listener: () -> Unit) {}
}

/** A [NetworkState.changes] flow over the callback seam, for actuals without their own. */
fun changesFlowOf(network: NetworkState): Flow<Boolean> {
    val state = MutableStateFlow(network.hasInternet())
    network.onAvailable { state.value = true }
    return state
}

internal fun onlineLog(tag: String, msg: String) = JLog.i(tag, msg)
