package com.joeysretro.joey64.linux.system

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.linux.input.Ev
import com.joeysretro.joey64.linux.shell.Sdl
import com.joeysretro.joey64.platform.Battery
import com.joeysretro.joey64.platform.DarkSystemTheme
import com.joeysretro.joey64.platform.DisplayState
import com.joeysretro.joey64.platform.FixedDisplays
import com.joeysretro.joey64.platform.GrantedMicAccess
import com.joeysretro.joey64.platform.KeepAwake
import com.joeysretro.joey64.platform.LinuxNetworkState
import com.joeysretro.joey64.platform.MemInfo
import com.joeysretro.joey64.platform.PowerInfo
import com.joeysretro.joey64.platform.ProcStats
import com.joeysretro.joey64.platform.StatsReadings
import com.joeysretro.joey64.platform.StatsSources
import com.joeysretro.joey64.platform.SystemEvent
import com.joeysretro.joey64.platform.SystemEvents
import com.joeysretro.joey64.platform.SystemServices
import com.joeysretro.joey64.platform.ThermalInfo
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Item 13 section 4: Linux's system-service actuals. Everything reads the
 * kernel's own files (power_supply, /proc, /sys) or the host library;
 * absent hardware reads as absent, never as a made-up value. Nothing here
 * grabs a device, writes a mixer or touches the backlight — that is
 * [SystemControls], and only when the firmware opts in by environment.
 */

/** Battery from /sys/class/power_supply (type=Battery), or null: no battery. */
class PowerSupplyReader(private val root: File = File("/sys/class/power_supply")) : PowerInfo {
    override fun battery(): Battery? {
        val supplies = root.listFiles().orEmpty().sortedBy { it.name }
        for (supply in supplies) {
            if (text(supply, "type") != "Battery") continue
            val percent = text(supply, "capacity")?.toIntOrNull()?.coerceIn(0, 100)
            val status = text(supply, "status")
            val charging = when (status) {
                "Charging", "Full" -> true
                "Discharging", "Not charging" -> false
                else -> null
            }
            // temp is tenths of a degree; some drivers report millidegrees
            // instead, which reads as an impossible battery temperature.
            val tempC = text(supply, "temp")?.toDoubleOrNull()
                ?.let { it / 10.0 }?.takeIf { it in -40.0..120.0 }
            if (percent == null && charging == null && tempC == null) continue
            return Battery(percent, charging, tempC)
        }
        return null
    }

    private fun text(dir: File, name: String): String? = runCatching {
        File(dir, name).readText().trim().takeIf { it.isNotEmpty() }
    }.getOrNull()
}

/**
 * Thermal through the host library's zone reader (thermal_zones.cpp, the
 * one reader); [read] is the JNI pair, faked in tests. Before the host
 * library loads, and on a device with no zones, this is unknown.
 */
class LinuxThermalInfo(
    private val read: () -> Pair<Double?, Int> = {
        val hottest = runCatching { com.joeysretro.joey64.NativeBridge.thermalHottestC() }
            .getOrDefault(Double.NaN)
        val status = runCatching { com.joeysretro.joey64.NativeBridge.thermalStatus() }
            .getOrDefault(-1)
        (hottest.takeIf { !it.isNaN() }) to status
    },
) : ThermalInfo {
    override fun hottestC(): Double? = read().first
    override fun status(): Int = read().second
}

/**
 * Stats from the shared readers: CPU /proc/stat, GPU the kgsl files then
 * devfreq `load` nodes (Panfrost's fdinfo is not read until a device check
 * shows it non-zero), RAM /proc/meminfo. [root] prefixes paths for tests.
 */
class LinuxStatsSources(root: File = File("/")) : StatsSources {
    private val proc = ProcStats(
        procStat = File(root, "proc/stat"),
        gpuPercentFiles = listOf(
            File(root, "sys/class/kgsl/kgsl-3d0/gpu_busy_percentage"),
            File(root, "sys/kernel/gpu/gpu_busy"),
        ),
        gpuDevfreqDirs = ProcStats.gpuDevfreqDirs(File(root, "sys/class/devfreq")),
    )
    private val meminfo = File(root, "proc/meminfo")

    override fun read(wantLoad: Boolean, wantRam: Boolean): StatsReadings {
        // CPU is a delta: read it every call, as StatsOverlay does.
        val cpu = proc.cpuBusy()
        val ram = if (wantRam) MemInfo.read(meminfo) else null
        return StatsReadings(
            cpuBusy = cpu,
            gpuBusy = if (wantLoad) proc.gpuBusy() else null,
            ramUsedGb = ram?.usedGb,
            ramTotalGb = ram?.totalGb,
        )
    }
}

/**
 * Keep-awake where logind runs: a `systemd-inhibit` child holding an
 * idle:sleep block lock until closed. thimsy-os has no logind (the
 * firmware owns sleep), so there — and anywhere the child fails to start —
 * this is a no-op handle, never an error.
 */
class LinuxKeepAwake(
    private val seatsDir: File = File("/run/systemd/seats"),
    private val start: (String) -> Process? = { why ->
        runCatching {
            ProcessBuilder(
                "systemd-inhibit", "--what=idle:sleep", "--who=Joey64",
                "--why=$why", "--mode=block", "sleep", "infinity",
            ).redirectErrorStream(true).start()
        }.getOrNull()
    },
) : KeepAwake {
    override fun hold(why: String): AutoCloseable {
        if (!seatsDir.isDirectory) return AutoCloseable {}
        val child = start(why) ?: return AutoCloseable {}
        return AutoCloseable {
            runCatching { child.destroy() }
            runCatching { child.waitFor(1, java.util.concurrent.TimeUnit.SECONDS) }
            runCatching { if (child.isAlive) child.destroyForcibly() }
        }
    }
}

/**
 * Screen/sleep events: power and lid from the evdev listener (no grab;
 * the firmware still owns what they do), resume from the /proc/uptime vs
 * nanoTime gap, SleepSoon only from logind's PrepareForSleep where it
 * exists. [prepareForSleepPoll] is the shell shim, faked in tests.
 */
class LinuxSystemEvents(
    private val uptimeFile: File = File("/proc/uptime"),
    private val prepareForSleepPoll: () -> Int = {
        runCatching { Sdl.prepareForSleepPoll() }.getOrDefault(-1)
    },
    startWatcher: Boolean = true,
) : SystemEvents {
    private val _events = MutableSharedFlow<SystemEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<SystemEvent> = _events

    @Volatile private var screenOff = false

    init {
        if (startWatcher) {
            runCatching { Sdl.prepareForSleepStart() }
            Thread({ watch() }, "j64-system-events").apply { isDaemon = true; start() }
        }
    }

    /** A system key (Android code) from the evdev listener. Power/sleep: ScreenOff. */
    fun systemKey(code: Int, down: Boolean) {
        if (!down) return
        if (code == 26 /* KEYCODE_POWER */ || code == 223 /* KEYCODE_SLEEP */) emitScreenOff()
        if (code == 224 /* KEYCODE_WAKEUP */) emitScreenOn()
    }

    /** An EV_SW switch from the evdev listener: SW_LID shut is ScreenOff. */
    fun switch(code: Int, value: Int) {
        if (code != Ev.SW_LID) return
        if (value != 0) emitScreenOff() else emitScreenOn()
    }

    /** A ScreenOff came to nothing, the device stayed awake: the next press of the key is news again. */
    fun stillAwake() { screenOff = false }

    private fun emitScreenOff() {
        if (screenOff) return
        screenOff = true
        _events.tryEmit(SystemEvent.ScreenOff)
    }

    private fun emitScreenOn() {
        if (!screenOff) return
        screenOff = false
        _events.tryEmit(SystemEvent.ScreenOn)
    }

    private fun watch() {
        var lastUptimeMs = uptimeMs()
        var lastNanoMs = System.nanoTime() / 1_000_000
        while (true) {
            try {
                Thread.sleep(1000)
            } catch (e: InterruptedException) {
                return
            }
            when (prepareForSleepPoll()) {
                1 -> _events.tryEmit(SystemEvent.SleepSoon)
                2 -> {
                    // logind said resumed; the gap check below may also
                    // fire, and consumers treat Resumed idempotently.
                    emitScreenOn()
                }
            }
            val uptime = uptimeMs()
            val nano = System.nanoTime() / 1_000_000
            if (uptime != null && lastUptimeMs != null) {
                val slept = resumeGapMs(lastUptimeMs!!, uptime, nano - lastNanoMs)
                if (slept > 0) {
                    JLog.i(TAG, "resumed after ${slept}ms (uptime gap)")
                    screenOff = false
                    _events.tryEmit(SystemEvent.Resumed(slept))
                }
            }
            if (uptime != null) lastUptimeMs = uptime
            lastNanoMs = nano
        }
    }

    private fun uptimeMs(): Long? = runCatching {
        uptimeFile.readText().trim().split(Regex("\\s+")).first().toDouble()
            .let { (it * 1000).toLong() }
    }.getOrNull()

    companion object {
        private const val TAG = "Joey64System"

        /**
         * How long the machine slept between two samples: uptime (which
         * counts suspend) advanced by more than the monotonic clock did.
         * Gaps of 2 s or less are scheduling, not sleep: 0.
         */
        fun resumeGapMs(lastUptimeMs: Long, uptimeMs: Long, nanoDeltaMs: Long): Long {
            val gap = (uptimeMs - lastUptimeMs) - nanoDeltaMs
            return if (gap > 2000) gap else 0
        }
    }
}

/** Is this connector an external display (HDMI/DP and friends)? */
fun connectorExternal(connector: String?): Boolean {
    if (connector.isNullOrBlank()) return false
    val type = connector.substringBeforeLast('-')
    return type in setOf("HDMI-A", "HDMI-B", "DP", "DVI-I", "DVI-D", "DVI-A", "VGA", "USB")
}

/**
 * The display state decided at shell start (open question 4): the DRM
 * connector driving the drawable, JOEY64_CONNECTOR overriding for tests
 * and devices whose connector cannot be read. External is HDMI/DP;
 * canTurn only on the internal panel.
 */
fun linuxDisplayState(panelWidth: Int, panelHeight: Int, panelTurn: Int): DisplayState {
    val connector = System.getenv("JOEY64_CONNECTOR")?.takeIf { it.isNotBlank() }
        ?: runCatching { Sdl.displayConnector(panelWidth, panelHeight) }.getOrNull()
    val external = connectorExternal(connector)
    return DisplayState(
        external = external,
        connector = connector,
        panelTurn = panelTurn,
        canTurn = !external,
    )
}

/**
 * The IIO accelerometer, where the device has one: Auto orientation reads
 * it, and a device without one stays Landscape (section 10). Values are
 * raw counts times scale, in m/s^2, in the panel's landscape frame.
 */
class IioAccelerometer(private val root: File = File("/sys/bus/iio/devices")) {
    /** (x, y, z) in m/s^2, or null when no accelerometer reads. */
    fun read(): Triple<Double, Double, Double>? {
        for (device in root.listFiles().orEmpty().sortedBy { it.name }) {
            if (!device.name.startsWith("iio:device")) continue
            val scale = text(File(device, "in_accel_scale"))?.toDoubleOrNull() ?: 1.0
            val x = text(File(device, "in_accel_x_raw"))?.toDoubleOrNull() ?: continue
            val y = text(File(device, "in_accel_y_raw"))?.toDoubleOrNull() ?: continue
            val z = text(File(device, "in_accel_z_raw"))?.toDoubleOrNull() ?: 0.0
            return Triple(x * scale, y * scale, z * scale)
        }
        return null
    }

    /**
     * Portrait when gravity lies mostly along the panel's long axis in
     * landscape (y dominates x by half again); flat or ambiguous is
     * Landscape, so a device on a table does not turn.
     */
    fun portrait(): Boolean {
        val (x, y, _) = read() ?: return false
        return kotlin.math.abs(y) > kotlin.math.abs(x) * 1.5 && kotlin.math.abs(y) > 3.0
    }

    private fun text(file: File): String? = runCatching {
        file.readText().trim().takeIf { it.isNotEmpty() }
    }.getOrNull()
}

/** The process's Linux system services, built once by the shell. */
object LinuxSystem {
    @Volatile private var built: SystemServices? = null
    @Volatile var display: DisplayState = DisplayState(false, null, 0, canTurn = true)
        private set
    @Volatile var events: LinuxSystemEvents? = null
        private set
    @Volatile var controls: SystemControls? = null
        private set

    /**
     * Build (once) with the display decided at shell start and the online
     * env's network state, so item 12 and item 13 share one poller.
     */
    @Synchronized
    fun services(display: DisplayState, network: LinuxNetworkState): SystemServices {
        built?.let { return it }
        this.display = display
        val ev = LinuxSystemEvents()
        events = ev
        controls = SystemControls.fromEnvironment()
        val services = SystemServices(
            power = PowerSupplyReader(),
            thermal = LinuxThermalInfo(),
            stats = LinuxStatsSources(),
            network = network,
            keepAwake = LinuxKeepAwake(),
            events = ev,
            displays = FixedDisplays(display),
            theme = DarkSystemTheme,
            mic = GrantedMicAccess,
        )
        built = services
        JLog.i(
            "Joey64System",
            "display connector=${display.connector ?: "unknown"} external=${display.external} " +
                "panelTurn=${display.panelTurn} canTurn=${display.canTurn}; " +
                "battery=${services.power.battery()?.logLine() ?: "none"}; " +
                "system keys ${if (controls?.enabled == true) "joey64 (opt-in)" else "firmware"}",
        )
        return services
    }
}
