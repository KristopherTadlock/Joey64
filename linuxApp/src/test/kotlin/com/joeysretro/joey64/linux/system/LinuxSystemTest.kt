package com.joeysretro.joey64.linux.system

import com.joeysretro.joey64.controls.PadClass
import com.joeysretro.joey64.linux.input.Ev
import com.joeysretro.joey64.linux.input.NodeCaps
import com.joeysretro.joey64.linux.input.classify
import com.joeysretro.joey64.platform.JvmKeyValueStore
import com.joeysretro.joey64.platform.LinuxNetworkState
import com.joeysretro.joey64.platform.WifiState
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder

/** Item 13 section 4-5, 9-10: Linux's system actuals against fixture trees. */
class LinuxSystemTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun write(path: String, text: String): File =
        File(tmp.root, path).apply { parentFile.mkdirs(); writeText(text) }

    // ---- PowerSupplyReader ----

    @Test fun batteryFromPowerSupply() {
        write("power_supply/AC/type", "Mains\n")
        write("power_supply/AC/online", "1\n")
        write("power_supply/BAT0/type", "Battery\n")
        write("power_supply/BAT0/capacity", "73\n")
        write("power_supply/BAT0/status", "Charging\n")
        write("power_supply/BAT0/temp", "312\n")
        val battery = PowerSupplyReader(File(tmp.root, "power_supply")).battery()!!
        assertEquals(73, battery.percent)
        assertEquals(true, battery.charging)
        assertEquals(31.2, battery.tempC!!, 0.001)
        assertEquals("battery: 73%, charging, 31.2 C", battery.logLine())
    }

    @Test fun noBatteryIsNull() {
        write("power_supply/AC/type", "Mains\n")
        assertNull(PowerSupplyReader(File(tmp.root, "power_supply")).battery())
        assertNull(PowerSupplyReader(File(tmp.root, "absent")).battery())
    }

    @Test fun batteryStatesAndBadTemp() {
        write("ps/BAT0/type", "Battery\n")
        write("ps/BAT0/capacity", "40\n")
        write("ps/BAT0/status", "Discharging\n")
        write("ps/BAT0/temp", "31200\n") // millidegrees: not a battery temperature
        val battery = PowerSupplyReader(File(tmp.root, "ps")).battery()!!
        assertEquals(false, battery.charging)
        assertNull(battery.tempC)
    }

    // ---- LinuxThermalInfo ----

    @Test fun thermalThroughBridge() {
        val info = LinuxThermalInfo { 62.5 to 2 }
        assertEquals(62.5, info.hottestC())
        assertEquals(2, info.status())
        val none = LinuxThermalInfo { null to -1 }
        assertNull(none.hottestC())
        assertEquals(-1, none.status())
    }

    // ---- LinuxStatsSources ----

    @Test fun statsFromFixtureRoot() {
        write("proc/stat", "cpu  100 0 100 800 0 0 0 0 0 0\n")
        write("proc/meminfo", "MemTotal: 4194304 kB\nMemAvailable: 2097152 kB\n")
        write("sys/class/devfreq/ff9a0000.gpu/load", "52@600000000\n")
        val stats = LinuxStatsSources(tmp.root)
        val first = stats.read(wantLoad = true, wantRam = true)
        assertNull(first.cpuBusy) // delta needs a second read
        assertEquals(52, first.gpuBusy)
        assertEquals(2.0, first.ramUsedGb!!, 0.001)
        assertEquals(4.0, first.ramTotalGb!!, 0.001)
        write("proc/stat", "cpu  200 0 200 1600 0 0 0 0 0 0\n")
        assertEquals(20, stats.read(wantLoad = true, wantRam = false).cpuBusy)
    }

    @Test fun statsAbsentIsOmitted() {
        val readings = LinuxStatsSources(File(tmp.root, "empty")).read(true, true)
        assertNull(readings.cpuBusy)
        assertNull(readings.gpuBusy)
        assertNull(readings.ramUsedGb)
    }

    // ---- Network (NetRoute) ----

    private fun netState(ifaces: Map<String, Pair<String, Boolean>>, route: String): LinuxNetworkState {
        val net = File(tmp.root, "net-${System.nanoTime()}").apply { mkdirs() }
        for ((name, state) in ifaces) {
            val dir = File(net, name).apply { mkdirs() }
            File(dir, "operstate").writeText(state.first + "\n")
            if (state.second) File(dir, "wireless").mkdirs()
        }
        val routeFile = File(tmp.root, "route-${System.nanoTime()}").apply { writeText(route) }
        return LinuxNetworkState(net, routeFile, startPolling = false)
    }

    private val routeHeader = "Iface\tDestination\tGateway\tFlags\tRefCnt\tUse\tMetric\tMask\n"
    private val defaultRoute = routeHeader +
        "wlan0\t00000000\t0101A8C0\t0003\t0\t0\t600\t00000000\n"

    @Test fun onlineNeedsDefaultRouteAndUpInterface() {
        val up = netState(mapOf("wlan0" to ("up" to true)), defaultRoute)
        assertEquals(true to "192.168.1.1", up.probe())
        assertEquals(WifiState.Connected, up.probeWifi())
        val down = netState(mapOf("wlan0" to ("down" to true)), defaultRoute)
        assertEquals(false, down.probe().first)
        assertEquals(WifiState.Disconnected, down.probeWifi())
        val noRoute = netState(mapOf("wlan0" to ("up" to true)), routeHeader)
        assertEquals(false, noRoute.probe().first)
    }

    @Test fun wifiNoneWithoutWireless() {
        val wired = netState(mapOf("eth0" to ("up" to false)), defaultRoute)
        assertEquals(WifiState.None, wired.probeWifi())
        assertEquals(true, wired.probe().first)
    }

    @Test fun defaultGatewayLowestMetric() {
        val route = routeHeader +
            "eth0\t00000000\t0101A8C0\t0003\t0\t0\t100\t00000000\n" +
            "wlan0\t00000000\t0201A8C0\t0003\t0\t0\t600\t00000000\n" +
            "wlan0\t0001A8C0\t00000000\t0001\t0\t0\t600\t00FFFFFF\n"
        assertEquals("192.168.1.1", LinuxNetworkState.defaultGateway(route))
        assertNull(LinuxNetworkState.defaultGateway(routeHeader))
    }

    // ---- SystemControls ----

    @Test fun controlsOffByDefault() {
        var stepped = false
        val controls = SystemControls(enabled = false, stepVolume = { stepped = true; 50 },
            backlightRoot = File(tmp.root, "backlight"))
        assertFalse(controls.handleKey(24, down = true)) // VOLUME_UP
        assertFalse(controls.handleKey(221, down = true)) // BRIGHTNESS_UP
        assertFalse(stepped)
        assertFalse(SystemControls.fromEnvironment(emptyMap()).enabled)
        assertFalse(SystemControls.fromEnvironment(mapOf("JOEY64_SYSTEM_KEYS" to "firmware")).enabled)
        assertTrue(SystemControls.fromEnvironment(mapOf("JOEY64_SYSTEM_KEYS" to "joey64")).enabled)
    }

    @Test fun controlsOptInStepsVolumeAndBrightnessNeverPower() {
        write("backlight/panel/max_brightness", "1000\n")
        val brightness = write("backlight/panel/brightness", "500\n")
        val deltas = mutableListOf<Int>()
        var popup: Int? = null
        val controls = SystemControls(enabled = true, stepVolume = { d -> deltas += d; 55 },
            backlightRoot = File(tmp.root, "backlight"))
        controls.onVolume = { popup = it }
        assertTrue(controls.handleKey(24, down = true))
        assertEquals(listOf(5), deltas)
        assertEquals(55, popup)
        assertTrue(controls.handleKey(25, down = true))
        assertEquals(listOf(5, -5), deltas)
        assertFalse(controls.handleKey(24, down = false)) // press only
        assertFalse(controls.handleKey(26, down = true)) // power: never
        assertFalse(controls.handleKey(223, down = true)) // sleep: never
        assertFalse(controls.handleKey(164, down = true)) // mute: left to firmware
        assertTrue(controls.handleKey(221, down = true))
        assertEquals("550", brightness.readText())
        assertTrue(controls.handleKey(220, down = true))
        assertEquals("500", brightness.readText())
    }

    @Test fun brightnessClampsAndUnwritableIsIgnored() {
        write("bl/panel/max_brightness", "100\n")
        val brightness = write("bl/panel/brightness", "98\n")
        val controls = SystemControls(enabled = true, stepVolume = { -1 },
            backlightRoot = File(tmp.root, "bl"))
        assertTrue(controls.handleKey(221, down = true))
        assertEquals("100", brightness.readText())
        // No ALSA element: volume is ignored, not faked.
        assertFalse(controls.handleKey(24, down = true))
    }

    // ---- Resume gap ----

    @Test fun resumeGap() {
        // 60 s of uptime in 1 s of monotonic time: slept ~59 s.
        assertEquals(59_000, LinuxSystemEvents.resumeGapMs(100_000, 160_000, 1_000))
        // Ordinary scheduling jitter is not sleep.
        assertEquals(0, LinuxSystemEvents.resumeGapMs(100_000, 101_500, 1_000))
        assertEquals(0, LinuxSystemEvents.resumeGapMs(100_000, 101_000, 1_000))
        assertEquals(0, LinuxSystemEvents.resumeGapMs(100_000, 100_000, 1_000))
    }

    @Test fun systemEventsFromKeysAndLid() {
        val events = LinuxSystemEvents(startWatcher = false)
        val seen = mutableListOf<String>()
        val thread = Thread {
            kotlinx.coroutines.runBlocking {
                events.events.collect { seen += it.toString() }
            }
        }.apply { isDaemon = true; start() }
        Thread.sleep(100)
        events.systemKey(26, down = true) // power
        events.systemKey(26, down = true) // again: still off, no repeat
        events.switch(Ev.SW_LID, 0) // lid open
        events.switch(Ev.SW_LID, 1) // lid shut
        events.systemKey(224, down = true) // wakeup
        events.systemKey(24, down = true) // volume: not a system event
        events.systemKey(26, down = true) // power, and the device stays awake
        events.stillAwake()
        events.systemKey(26, down = true) // the press that does put it to sleep
        Thread.sleep(200)
        assertEquals(listOf("ScreenOff", "ScreenOn", "ScreenOff", "ScreenOn", "ScreenOff", "ScreenOff"), seen)
    }

    // ---- Input caps classification ----

    private fun caps(keys: Set<Int>, switches: Set<Int> = emptySet()) = NodeCaps(
        path = "/dev/input/event0", name = "node", bus = 0, vendor = 0, product = 0,
        version = 0, uniq = "", parent = "", keys = keys, abs = emptyMap(),
        rel = emptySet(), props = emptySet(), ff = emptySet(), switches = switches,
    )

    @Test fun powerLidAndBrightnessNodesAreSystemKeysGamepadIsNot() {
        assertEquals(PadClass.SYSTEM_KEYS, classify(caps(setOf(Ev.KEY_POWER))))
        assertEquals(PadClass.SYSTEM_KEYS, classify(caps(emptySet(), setOf(Ev.SW_LID))))
        assertEquals(PadClass.SYSTEM_KEYS,
            classify(caps(setOf(Ev.KEY_BRIGHTNESSUP, Ev.KEY_BRIGHTNESSDOWN, Ev.KEY_VOLUMEUP))))
        assertEquals(PadClass.PAD, classify(caps(setOf(0x130, 0x131, Ev.KEY_POWER))))
    }

    // ---- Connector / display ----

    @Test fun connectorExternal() {
        assertTrue(connectorExternal("HDMI-A-1"))
        assertTrue(connectorExternal("DP-1"))
        assertTrue(connectorExternal("VGA-1"))
        assertFalse(connectorExternal("eDP-1"))
        assertFalse(connectorExternal("DSI-1"))
        assertFalse(connectorExternal("LVDS-1"))
        assertFalse(connectorExternal(null))
        assertFalse(connectorExternal(""))
    }

    // ---- IIO accelerometer ----

    @Test fun iioPortrait() {
        write("iio/iio:device0/in_accel_scale", "0.01\n")
        write("iio/iio:device0/in_accel_x_raw", "10\n")
        write("iio/iio:device0/in_accel_y_raw", "980\n")
        write("iio/iio:device0/in_accel_z_raw", "0\n")
        assertTrue(IioAccelerometer(File(tmp.root, "iio")).portrait())
        write("iio/iio:device0/in_accel_x_raw", "980\n")
        write("iio/iio:device0/in_accel_y_raw", "10\n")
        assertFalse(IioAccelerometer(File(tmp.root, "iio")).portrait())
        assertFalse(IioAccelerometer(File(tmp.root, "absent")).portrait())
        assertNull(IioAccelerometer(File(tmp.root, "absent")).read())
    }

    // ---- LinuxAppLanguage (PosixLocale) ----

    @Test fun languageMatchSystemAndChoose() {
        val previous = Locale.getDefault()
        try {
            var rebuilt = 0
            val language = LinuxAppLanguage(
                kv = { name -> JvmKeyValueStore(tmp.root, name) },
                translations = listOf("zh-CN", "zh-TW"),
                env = mapOf("LANG" to "zh_TW.UTF-8"),
            )
            language.rebuild = { rebuilt++ }
            assertEquals("zh-TW", language.applyAtStart())
            assertEquals("zh-TW", Locale.getDefault().toLanguageTag())
            assertEquals(0, rebuilt) // start does not rebuild
            language.choose("zh-CN")
            assertEquals("zh-CN", language.currentTag())
            assertEquals(1, rebuilt)
            assertTrue(language.rules.takeReopen())
            language.choose("")
            assertEquals("zh-TW", language.currentTag()) // back to Match system
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test fun languageUntranslatedSystemIsEnglish() {
        val previous = Locale.getDefault()
        try {
            val language = LinuxAppLanguage(
                kv = { name -> JvmKeyValueStore(tmp.root, name) },
                translations = listOf("zh-CN"),
                env = mapOf("LC_ALL" to "fr_FR.UTF-8", "LANG" to "zh_CN.UTF-8"),
            )
            assertEquals("en", language.applyAtStart())
            assertEquals("en", Locale.getDefault().language)
        } finally {
            Locale.setDefault(previous)
        }
    }
}
