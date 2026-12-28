package com.joeysretro.joey64.platform

import com.joeysretro.joey64.launcher.ports.NetworkState
import com.joeysretro.joey64.reports.CrashEvidence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Item 12 section 1 + item 13 section 4: Linux's network state, feeding
 * both the online features' [NetworkState] port and item 13's
 * [SystemNetworkState] flows from one poller. A background coroutine reads
 * /sys/class/net/<iface>/operstate and /proc/net/route every 2 s while a
 * Joey64 process runs. Online is "an interface other than lo is up and the
 * main table has a default route"; gateway() is that route's gateway.
 * Wifi is the wireless interfaces under /sys/class/net (a `wireless`
 * directory): up is Connected, present-but-down Disconnected, none is
 * [WifiState.None]. No netlink, no DNS probe: Android's capability flag
 * is not a reachability test either, and every caller already copes with
 * a failed request.
 */
class LinuxNetworkState(
    private val netDir: File = File("/sys/class/net"),
    private val routeFile: File = File("/proc/net/route"),
    private val pollMs: Long = 2_000,
    startPolling: Boolean = true,
) : NetworkState, SystemNetworkState {
    private val listeners = mutableListOf<() -> Unit>()
    private val _changes = MutableStateFlow(probe().first)
    override val changes: Flow<Boolean> = _changes
    override val online: MutableStateFlow<Boolean> = MutableStateFlow(_changes.value)
    override val wifi: MutableStateFlow<WifiState> = MutableStateFlow(probeWifi())

    init {
        if (startPolling) CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            while (true) {
                delay(pollMs)
                val now = probe().first
                online.value = now
                wifi.value = probeWifi()
                if (now != _changes.value) {
                    _changes.value = now
                    if (now) synchronized(listeners) { listeners.toList() }.forEach { runCatching { it() } }
                }
            }
        }
    }

    /** Wifi from the wireless interfaces' operstate (see the class doc). */
    fun probeWifi(): WifiState {
        val wireless = netDir.listFiles().orEmpty().filter { iface ->
            iface.name != "lo" && File(iface, "wireless").isDirectory
        }
        if (wireless.isEmpty()) return WifiState.None
        val up = wireless.any { iface ->
            runCatching { File(iface, "operstate").readText().trim() == "up" }
                .getOrDefault(false)
        }
        return if (up) WifiState.Connected else WifiState.Disconnected
    }

    override fun hasInternet(): Boolean = probe().first
    override fun gateway(): String? = probe().second
    override fun onAvailable(listener: () -> Unit) {
        synchronized(listeners) { listeners += listener }
    }

    /** (online, gateway) from one read of both files. */
    fun probe(): Pair<Boolean, String?> {
        val gateway = defaultGateway(routeText())
        val up = netDir.listFiles().orEmpty().any { iface ->
            iface.name != "lo" && runCatching {
                File(iface, "operstate").readText().trim() == "up"
            }.getOrDefault(false)
        }
        return (up && gateway != null) to gateway
    }

    private fun routeText(): String = runCatching { routeFile.readText() }.getOrDefault("")

    companion object {
        /**
         * The default route's gateway from /proc/net/route text: the row
         * whose Destination is 00000000 with the RTF_GATEWAY flag (0x2);
         * the Gateway field is hex, little-endian. Lowest metric wins.
         */
        fun defaultGateway(route: String): String? {
            var best: Pair<Long, String>? = null
            for (line in route.lineSequence().drop(1)) {
                val f = line.trim().split(Regex("\\s+"))
                if (f.size < 8) continue
                if (f[1] != "00000000") continue
                val flags = f[3].toIntOrNull(16) ?: continue
                if (flags and 0x2 == 0) continue
                val gw = hexIp(f[2]) ?: continue
                if (gw == "0.0.0.0") continue
                val metric = f[6].toLongOrNull() ?: Long.MAX_VALUE
                if (best == null || metric < best.first) best = metric to gw
            }
            return best?.second
        }

        fun hexIp(hex: String): String? {
            if (hex.length != 8) return null
            val v = hex.toLongOrNull(16) ?: return null
            return listOf(v and 0xff, (v shr 8) and 0xff, (v shr 16) and 0xff, (v shr 24) and 0xff)
                .joinToString(".")
        }
    }
}

/**
 * Item 12 section 1: Linux's device details. Maker/model from the device
 * tree (split at the first space when the first word is a known maker,
 * else maker null), falling back to DMI; SoC/board from
 * /proc/device-tree/compatible (last entry is the SoC, first the board);
 * hardware null; os from the kernel release; speed modes are the CPU and
 * GPU governors, read only. [root] prefixes every path for tests.
 */
object LinuxDeviceDetails {
    private val MAKERS = setOf(
        "Anbernic", "AYN", "Retroid", "Powkiddy", "Miyoo", "Trimui", "Hardkernel",
        "Raspberry", "Orange", "Radxa", "Pine64", "Valve", "Lenovo", "ASUS", "MSI",
    )

    fun read(root: File = File("/")): DeviceDetails {
        fun text(path: String): String? = runCatching {
            File(root, path).readBytes().decodeToString().trim('\u0000', ' ', '\n', '\r', '\t')
                .takeIf { it.isNotEmpty() }
        }.getOrNull()

        var maker: String? = null
        var model: String? = null
        val dtModel = text("sys/firmware/devicetree/base/model") ?: text("proc/device-tree/model")
        if (dtModel != null) {
            val first = dtModel.substringBefore(' ')
            if (first in MAKERS && dtModel.contains(' ')) {
                maker = first; model = dtModel
            } else model = dtModel
        }
        if (model == null) {
            maker = text("sys/class/dmi/id/sys_vendor")
            model = text("sys/class/dmi/id/product_name")
            if (model != null && maker != null && !model.startsWith(maker, ignoreCase = true))
                model = "$maker $model"
        }
        val compatible = runCatching {
            File(root, "proc/device-tree/compatible").readBytes().decodeToString()
                .split('\u0000').map { it.trim() }.filter { it.isNotEmpty() }
        }.getOrDefault(emptyList())
        val board = compatible.firstOrNull()
        val soc = compatible.lastOrNull()?.takeIf { compatible.size > 1 }
        val release = text("proc/sys/kernel/osrelease")
        return DeviceDetails(
            maker = maker,
            model = model ?: "Linux handheld",
            soc = soc,
            board = board,
            hardware = null,
            os = if (release != null) "Linux $release" else "Linux",
            androidSdk = null,
            deviceName = null,
            speedModes = governors(root),
            processName = "joey64",
        )
    }

    fun governors(root: File = File("/")): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val cpu = File(root, "sys/devices/system/cpu/cpufreq").listFiles().orEmpty()
            .filter { it.name.startsWith("policy") }.sortedBy { it.name }
            .firstNotNullOfOrNull { policy ->
                runCatching { File(policy, "scaling_governor").readText().trim() }
                    .getOrNull()?.takeIf { it.isNotEmpty() }
            }
        if (cpu != null) out["cpu_governor"] = cpu
        val gpu = File(root, "sys/class/devfreq").listFiles().orEmpty()
            .sortedBy { it.name }
            .firstNotNullOfOrNull { dev ->
                runCatching { File(dev, "governor").readText().trim() }
                    .getOrNull()?.takeIf { it.isNotEmpty() }
            }
        if (gpu != null) out["gpu_governor"] = gpu
        return out
    }
}

/**
 * Item 12 section 5: Linux's exit history. The supervisor appends one
 * record per child end to files/logs/exits.json (pid, log name, time,
 * exit code or signal); item 3's crash guard may leave
 * files/logs/<log name>-crash.txt (signal, fault address, backtrace),
 * which fills summary and frames the way Tombstone.summary does.
 * Categories: a signal is native crash; exit code 137 or SIGKILL with
 * the kernel's OOM line in the marker is low memory; a planned restart
 * exit code (10/11/12, RunContract) is planned and never a crash event.
 */
class LinuxExitHistory(private val filesDir: File) : ExitHistory {
    override fun exits(
        once: Boolean,
        seenFresh: (Int, Long, String?) -> Boolean,
        stacks: List<Pair<File, JSONObject>>,
        receipts: List<Pair<File, JSONObject>>,
        used: MutableSet<File>,
        now: Long,
        clean: (String) -> String,
    ): List<ExitRecord> = read(File(filesDir, "logs")).map { x ->
        // An uncaught exception ends the program with a code of its own, and ReportSender.keepJavaCrash kept the stack:
        // that is this record's, not a second crash. The kind stays what the record alone says, so that the crash is
        // still known as reported once its stack is gone. Only that code's: a page of the in-game menu that fails is kept
        // too and ends nothing, and a signal soon after it is a crash of its own.
        val stack = if (x.status != UNCAUGHT) null else stacks.singleOrNull { (_, o) -> CrashEvidence.near(o, x.pid, x.at) }
        stack?.let { used += it.first }
        val summary = when {
            x.kind == null || once || !seenFresh(x.pid, x.at, x.kind) || x.at > now -> ""
            stack != null -> clean("crash (Java)\n" + CrashEvidence.javaStack(stack.second.optString("stack")))
            else -> clean(x.summary)
        }
        x.copy(summary = summary, stack = stack?.first)
    }

    companion object {
        /** Planned supervisor exit codes: leave, already running, start game, back to library, restart game. */
        val PLANNED = setOf(0, 4, 10, 11, 12)

        /** The program's own code for an uncaught exception (ExitCode.CRASH). No signal has this number. */
        const val UNCAUGHT = 70

        /** When the program first ended at or after [time]; null: no record says. */
        fun endAfter(logsDir: File, time: Long): Long? = read(logsDir).firstOrNull { it.at >= time }?.at

        fun read(logsDir: File): List<ExitRecord> {
            val file = File(logsDir, "exits.json")
            if (!file.isFile) return emptyList()
            val rows = try {
                val text = file.readText().trim()
                if (text.startsWith("[")) JSONArray(text)
                else JSONObject(text).optJSONArray("exits") ?: JSONArray()
            } catch (e: Exception) { return emptyList() }
            val out = mutableListOf<ExitRecord>()
            for (i in 0 until rows.length()) {
                val o = rows.optJSONObject(i) ?: continue
                parse(o, logsDir)?.let { out += it }
            }
            return out.sortedBy { it.at }
        }

        fun parse(o: JSONObject, logsDir: File): ExitRecord? {
            val pid = o.optInt("pid", -1)
            val at = o.optLong("at", 0)
            if (pid <= 0 || at <= 0) return null
            val logName = o.optString("logName").takeIf { it.isNotEmpty() }
            val signal = if (o.has("signal") && !o.isNull("signal")) o.optInt("signal") else null
            val code = if (o.has("exitCode") && !o.isNull("exitCode")) o.optInt("exitCode") else null
            val marker = logName?.let { File(logsDir, "$it-crash.txt") }?.takeIf { it.isFile }
                ?.let { runCatching { it.readText() }.getOrNull() }
            val oom = marker?.contains("Out of memory", ignoreCase = true) == true ||
                marker?.contains("oom-kill", ignoreCase = true) == true ||
                o.optBoolean("oom", false)
            val (ended, category, kind) = when {
                code != null && code in PLANNED && signal == null ->
                    Triple("closed", "planned", null)
                (code == 137 || signal == 9) && oom ->
                    Triple("killed", "memory", "native")
                signal != null && signal != 0 ->
                    Triple("crash", "crash", "native")
                code == 3 -> Triple("crash", "crash", "java") // ExitOnOutOfMemoryError
                code != null && code != 0 -> Triple("crash", "crash", "native")
                else -> Triple("gone", "unknown", null)
            }
            val frames = JSONArray()
            val summary = buildString {
                when {
                    category == "memory" -> append("killed for low memory")
                    kind == "native" && signal != null -> append("native crash, signal $signal")
                    kind != null -> append("native crash")
                    else -> append(category)
                }
                if (marker != null) {
                    for (line in marker.lineSequence()) {
                        val t = line.trim()
                        if (t.isEmpty()) continue
                        // Backtrace lines ("#00 pc ... /path") become frames, paths scrubbed by the caller.
                        if (t.startsWith("#")) frames.put(t) else append("\n").append(t)
                    }
                }
            }
            return ExitRecord(
                pid = pid,
                process = o.optString("process", "joey64"),
                at = at,
                ended = ended,
                category = category,
                kind = kind,
                status = signal ?: code,
                summary = summary,
                frames = frames.takeIf { it.length() > 0 },
                logName = logName,
            )
        }
    }
}
