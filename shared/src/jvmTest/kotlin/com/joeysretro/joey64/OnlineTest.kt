package com.joeysretro.joey64

import com.joeysretro.joey64.achievements.OfflineBy
import com.joeysretro.joey64.achievements.RaHardcore
import com.joeysretro.joey64.achievements.RaProxyRules
import com.joeysretro.joey64.achievements.agentFor
import com.joeysretro.joey64.game.GameEnv
import com.joeysretro.joey64.game.GameLaunch
import com.joeysretro.joey64.launcher.update.Releases
import com.joeysretro.joey64.platform.DeviceDetails
import com.joeysretro.joey64.platform.DevSwitches
import com.joeysretro.joey64.platform.LinuxDeviceDetails
import com.joeysretro.joey64.platform.LinuxExitHistory
import com.joeysretro.joey64.platform.LinuxNetworkState
import com.joeysretro.joey64.platform.WatchFileWatch
import com.joeysretro.joey64.reports.ReportJson
import com.joeysretro.joey64.reports.ReportSender
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.concurrent.thread

/** Item 12 (online): the pure seams both platforms share. */
class OnlineTest {
    @get:Rule val tmp = TemporaryFolder()

    // ---- RA User-Agent (section 2) ----

    @Test fun agentAndroidUnchanged() {
        assertEquals(
            "Joey64/0.2.18 (Android 14) mupen64plus_next_libretro/dd 0ac9d17 rcheevos/12.5.0",
            agentFor("0.2.18", "Android 14", "dd 0ac9d17", "rcheevos/12.5.0"),
        )
    }

    @Test fun agentLinux() {
        assertEquals(
            "Joey64/0.2.18 (Linux 6.6.58) mupen64plus_next_libretro/dd 0ac9d17 rcheevos/12.5.0",
            agentFor("0.2.18", "Linux 6.6.58", "dd 0ac9d17", "rcheevos/12.5.0"),
        )
    }

    // ---- Hardcore gate (section 2) ----

    @Test fun hardcoreGate() {
        assertTrue(RaHardcore.available(approved = true, debug = false, devSwitch = false))
        assertTrue(RaHardcore.available(approved = false, debug = true, devSwitch = true))
        assertFalse(RaHardcore.available(approved = false, debug = true, devSwitch = false))
        // Release ignores the switch (Linux --dev / JOEY64_DEV included).
        assertFalse(RaHardcore.available(approved = false, debug = false, devSwitch = true))
    }

    @Test fun devSwitchParsing() {
        assertEquals(setOf("hardcore"), DevSwitches.parse(arrayOf("--dev", "hardcore"), emptyMap()))
        assertEquals(setOf("hardcore"), DevSwitches.parse(arrayOf("--dev=hardcore"), emptyMap()))
        assertEquals(setOf("hardcore", "x"), DevSwitches.parse(emptyArray(), mapOf("JOEY64_DEV" to "hardcore,x")))
        assertTrue(DevSwitches.parse(arrayOf("--mode=game"), emptyMap()).isEmpty())
    }

    // ---- Stored proxy choice on Linux (section 2) ----

    @Test fun offlineRouteLinux() {
        val route = RaProxyRules.routeOf(OfflineBy.Proxy, proxyHost = null, proxyAvailable = false)
        assertNull(route.host)
        assertFalse(route.blocked)
        assertTrue(route.queue)
        // On Android the same stored choice still routes to the proxy.
        val android = RaProxyRules.routeOf(OfflineBy.Proxy, "http://127.0.0.1:8080", proxyAvailable = true)
        assertEquals("http://127.0.0.1:8080", android.host)
        assertTrue(RaProxyRules.routeOf(OfflineBy.Proxy, null, proxyAvailable = true).blocked)
    }

    // ---- Linux network state (section 1) ----

    private fun netTree(interfaces: Map<String, String>, route: String): LinuxNetworkState {
        val net = tmp.newFolder()
        for ((name, state) in interfaces) {
            File(net, name).mkdirs()
            File(File(net, name), "operstate").writeText(state + "\n")
        }
        val routeFile = tmp.newFile()
        routeFile.writeText(route)
        return LinuxNetworkState(net, routeFile, startPolling = false)
    }

    private val routeHeader =
        "Iface\tDestination\tGateway\tFlags\tRefCnt\tUse\tMetric\tMask\tMTU\tWindow\tIRTT\n"

    @Test fun linuxNetworkOnlineAndGateway() {
        // Gateway 0101A8C0 little-endian = 192.168.1.1.
        val state = netTree(
            mapOf("lo" to "unknown", "wlan0" to "up"),
            routeHeader + "wlan0\t00000000\t0101A8C0\t0003\t0\t0\t100\t00000000\t0\t0\t0\n",
        )
        assertTrue(state.hasInternet())
        assertEquals("192.168.1.1", state.gateway())
    }

    @Test fun linuxNetworkOfflineCases() {
        val noDefault = netTree(
            mapOf("wlan0" to "up"),
            routeHeader + "wlan0\t0001A8C0\t00000000\t0001\t0\t0\t100\t00FFFFFF\t0\t0\t0\n",
        )
        assertFalse(noDefault.hasInternet())
        val onlyLo = netTree(
            mapOf("lo" to "unknown"),
            routeHeader + "lo\t00000000\t0101A8C0\t0003\t0\t0\t100\t00000000\t0\t0\t0\n",
        )
        assertFalse(onlyLo.hasInternet())
        val down = netTree(
            mapOf("lo" to "unknown", "wlan0" to "down"),
            routeHeader + "wlan0\t00000000\t0101A8C0\t0003\t0\t0\t100\t00000000\t0\t0\t0\n",
        )
        assertFalse(down.hasInternet())
    }

    @Test fun linuxGatewayMetricAndFlags() {
        val route = routeHeader +
            "wlan0\t00000000\t0101A8C0\t0003\t0\t0\t600\t00000000\t0\t0\t0\n" +
            "eth0\t00000000\t0201A8C0\t0003\t0\t0\t100\t00000000\t0\t0\t0\n" +
            "eth0\t00000000\t0301A8C0\t0001\t0\t0\t50\t00000000\t0\t0\t0\n"
        // Lowest metric with RTF_GATEWAY wins; the flagless route is not a gateway.
        assertEquals("192.168.1.2", LinuxNetworkState.defaultGateway(route))
    }

    // ---- Linux device details (sections 1, 5) ----

    private fun write(root: File, path: String, text: String) {
        val f = File(root, path)
        f.parentFile.mkdirs()
        f.writeText(text)
    }

    @Test fun linuxDeviceTree() {
        val root = tmp.newFolder()
        write(root, "sys/firmware/devicetree/base/model", "Anbernic RG Cube\u0000")
        File(root, "proc/device-tree").mkdirs()
        File(File(root, "proc/device-tree"), "compatible")
            .writeBytes("anbernic,rg-cube\u0000rockchip,rk3566\u0000".encodeToByteArray())
        write(root, "proc/sys/kernel/osrelease", "6.6.58\n")
        write(root, "sys/devices/system/cpu/cpufreq/policy0/scaling_governor", "schedutil\n")
        val d = LinuxDeviceDetails.read(root)
        assertEquals("Anbernic", d.maker)
        assertEquals("Anbernic RG Cube", d.model)
        assertEquals("rockchip,rk3566", d.soc)
        assertEquals("anbernic,rg-cube", d.board)
        assertNull(d.hardware)
        assertNull(d.androidSdk)
        assertEquals("Linux 6.6.58", d.os)
        assertEquals("schedutil", d.speedModes["cpu_governor"])
    }

    @Test fun linuxDeviceUnknownMakerAndDmi() {
        val root = tmp.newFolder()
        write(root, "sys/firmware/devicetree/base/model", "Some Handheld\u0000")
        var d = LinuxDeviceDetails.read(root)
        assertNull(d.maker)
        assertEquals("Some Handheld", d.model)

        val dmi = tmp.newFolder()
        write(dmi, "sys/class/dmi/id/sys_vendor", "Valve\n")
        write(dmi, "sys/class/dmi/id/product_name", "Jupiter\n")
        d = LinuxDeviceDetails.read(dmi)
        assertEquals("Valve", d.maker)
        assertEquals("Valve Jupiter", d.model)

        val bare = tmp.newFolder()
        d = LinuxDeviceDetails.read(bare)
        assertEquals("Linux handheld", d.model)
        assertEquals("Linux", d.os)
    }

    // ---- Report device block + scrubbing (section 5) ----

    @Test fun reportDeviceLinux() {
        val details = DeviceDetails(
            maker = "Anbernic", model = "Anbernic RG Cube", soc = "rockchip,rk3566",
            board = "anbernic,rg-cube", hardware = null, os = "Linux 6.6.58",
            androidSdk = null, screenW = 720, screenH = 720, dpi = 160,
        )
        val block = ReportSender.deviceBlock(details, "" to "", "Mali-G52", "OpenGL ES 3.2")
        val json = ReportJson.report("install", "0.2.18", null, block, emptyList())
            .getJSONObject("device")
        assertEquals("Anbernic", json.getString("maker"))
        assertFalse(json.has("android"))
        assertFalse(json.has("hardware"))
        assertEquals("Mali-G52", json.getString("gl"))
        // With a Vulkan GPU the GL fields stay out.
        val vk = ReportSender.deviceBlock(details, "Mali-G52" to "driver", "Mali-G52", "OpenGL ES 3.2")
        val vkJson = ReportJson.report("install", "0.2.18", null, vk, emptyList()).getJSONObject("device")
        assertFalse(vkJson.has("gl"))
        assertEquals("Mali-G52", vkJson.getString("gpu"))
    }

    @Test fun reportScrubLinuxRoots() {
        val scrubbed = ReportSender.scrub(
            "open /media/sdcard/ROMs/Zelda.z64 and /userdata/roms/Mario.z64 " +
                "and /run/media/user/disk/x and /opt/joey64/lib and /home/user/secret",
        )
        assertFalse(scrubbed.contains("Zelda"))
        assertFalse(scrubbed.contains("Mario"))
        assertFalse(scrubbed.contains("secret"))
        assertFalse(scrubbed.contains("/opt/joey64"))
        // The data folder's own path goes first, wherever it is.
        val rooted = ReportSender.scrub(
            "at /mnt/data/My Games/Zelda.z64 end", listOf("/mnt/data/My Games"),
        )
        assertFalse(rooted.contains("Zelda"))
        assertFalse(rooted.contains("My Games"))
    }

    // ---- Linux crash evidence (section 5) ----

    @Test fun crashEvidenceLinux() {
        val logs = tmp.newFolder()
        File(logs, "20261221-120000-4242-crash.txt")
            .writeText("signal 11\n#00 pc 0001234 /opt/joey64/lib/libjoey64host.so\nfault addr 0x0\n")
        File(logs, "exits.json").writeText(
            """[
              {"pid":4242,"process":"joey64","logName":"20261221-120000-4242","at":1000,"signal":11},
              {"pid":4243,"process":"joey64","logName":"a","at":2000,"exitCode":10},
              {"pid":4244,"process":"joey64","logName":"b","at":3000,"exitCode":137,"oom":true},
              {"pid":4245,"process":"joey64","logName":"c","at":4000,"exitCode":3,"oom":true},
              {"pid":4246,"process":"joey64","logName":"d","at":5000,"exitCode":0}
            ]""",
        )
        val exits = LinuxExitHistory.read(logs)
        assertEquals(5, exits.size)
        assertEquals("crash", exits[0].ended)
        assertEquals("native", exits[0].kind)
        assertTrue(exits[0].summary.contains("signal 11"))
        assertEquals(1, exits[0].frames!!.length())
        assertEquals("closed", exits[1].ended)
        assertEquals("planned", exits[1].category)
        assertEquals("killed", exits[2].ended)
        assertEquals("memory", exits[2].category)
        assertEquals("java", exits[3].kind)
        assertEquals("closed", exits[4].ended)
    }

    /** An uncaught exception is one crash: the record the supervisor wrote, with the stack the program kept. */
    @Test fun uncaughtExceptionLinux() {
        val files = tmp.newFolder()
        val stackFile = File(files, "kept.json")
        File(files, "logs").mkdirs()
        File(files, "logs/exits.json").writeText(
            """[{"pid":70,"process":"joey64","logName":"a","at":100000,"exitCode":70},
                {"pid":70,"process":"joey64","logName":"b","at":900000,"exitCode":70}]""")
        val kept = JSONObject().put("pid", 70).put("at", 99000L).put("logName", "a")
            .put("stack", "java.lang.IllegalStateException: Zelda\nat com.joeysretro.joey64.Page.show(Page.kt:3)")
        fun read(stacks: List<Pair<File, JSONObject>>, used: MutableSet<File>) = LinuxExitHistory(files)
            .exits(false, { _, _, _ -> true }, stacks, emptyList(), used, 1_000_000L) { it }
        val used = mutableSetOf<File>()
        val exits = read(listOf(stackFile to kept), used)
        assertEquals(setOf(stackFile), used)
        assertEquals(stackFile, exits[0].stack)
        assertTrue(exits[0].summary, exits[0].summary.contains("Page.show(Page.kt:3)"))
        assertFalse(exits[0].summary.contains("Zelda"))
        assertNull(exits[1].stack)
        assertEquals("the same crash to the reports with and without its stack",
            exits.map { it.kind }, read(emptyList(), mutableSetOf()).map { it.kind })

        // A menu page that failed ended nothing; the core's crash moments later is another one.
        File(files, "logs/exits.json").writeText(
            """[{"pid":70,"process":"joey64","logName":"a","at":100000,"signal":6}]""")
        val none = mutableSetOf<File>()
        val native = read(listOf(stackFile to kept), none).single()
        assertTrue(none.isEmpty())
        assertNull(native.stack)
        assertEquals("native crash, signal 6", native.summary)
    }

    // ---- Updater assets (section 8) ----

    private fun releaseJson(asset: String, version: String = "0.3.0"): String =
        """{"tag_name":"v$version","body":"notes","draft":false,"prerelease":false,
            "assets":[{"name":"$asset","browser_download_url":"https://example.invalid/$asset","size":1234}]}"""

    @Test fun releasesAssets() {
        val apk = releaseJson("Joey64-0.3.0.apk")
        assertEquals("0.3.0", Releases.newer(apk, "0.2.18", testing = false)?.version)
        assertNull(Releases.newer(apk, "0.2.18", testing = false, asset = Releases.LINUX_ASSET))
        for (asset in listOf("joey64-0.3.0-linux-aarch64.tar.gz", "Joey64-0.3.0-linux-aarch64.tar.zst")) {
            val json = releaseJson(asset)
            assertEquals(asset, "0.3.0",
                Releases.newer(json, "0.2.18", testing = false, asset = Releases.LINUX_ASSET)?.version)
            assertNull(Releases.newer(json, "0.2.18", testing = false))
        }
    }

    /** The fork's Linux version, "<versionName>-linux<n>": offered when newer, by number, then by revision. */
    @Test fun linuxReleaseVersions() {
        fun offered(version: String, installed: String) = Releases.newer(
            releaseJson("joey64-$version-linux-aarch64.tar.gz", version), installed, testing = false,
            asset = Releases.LINUX_ASSET)?.version
        assertNull(offered("0.2.18-linux1", "0.2.18-linux1"))
        assertEquals("0.2.18-linux2", offered("0.2.18-linux2", "0.2.18-linux1"))
        assertEquals("0.2.18-linux10", offered("0.2.18-linux10", "0.2.18-linux9"))
        assertNull(offered("0.2.18-linux1", "0.2.18-linux2"))
        assertEquals("0.2.19-linux1", offered("0.2.19-linux1", "0.2.18-linux3"))
        assertNull(offered("0.2.17-linux9", "0.2.18-linux1"))
        assertTrue(Releases.compare("0.2.18-linux1", "0.2.18") > 0)
        assertFalse(Releases.isTesting("0.2.18-linux1"))
        assertTrue(Releases.isTesting("0.2.18.1-linux1"))
    }

    // ---- Netplay gate (section 3) ----

    @Test fun netplayGateEnv() {
        val launch = GameLaunch(trusted = true, netplayHost = "9:2:auto", netplayName = "Michael")
        val logs = mutableListOf<String>()
        val stock = GameEnv.phase1(launch, emptyList(), emptyMap(),
            netplayRooms = false, log = { logs += it })
        assertTrue(stock.none { it.key.startsWith("N64_NETPLAY") && it.value != null })
        assertEquals(listOf("this core has no netplay rooms"), logs)
        val rooms = GameEnv.phase1(launch, emptyList(), emptyMap(), netplayRooms = true)
        assertTrue(rooms.any { it.key == "N64_NETPLAY_SERVE" && it.value == "9:2:auto" })
    }

    // ---- FileWatch (section 1) ----

    @Test fun fileWatchRename() {
        val dir = tmp.newFolder()
        val writer = thread {
            Thread.sleep(150)
            val part = File(dir, "meta.json.part")
            part.writeText("{}")
            part.renameTo(File(dir, "meta.json"))
        }
        val found = WatchFileWatch.awaitRename(dir, "meta.json", 5_000) {
            File(dir, "meta.json").isFile
        }
        writer.join()
        assertTrue(found)
    }

    @Test fun fileWatchTimeout() {
        val dir = tmp.newFolder()
        val start = System.currentTimeMillis()
        assertFalse(WatchFileWatch.awaitRename(dir, "meta.json", 300) { false })
        assertTrue(System.currentTimeMillis() - start >= 250)
    }

    @Test fun fileWatchAlreadyThere() {
        val dir = tmp.newFolder()
        File(dir, "meta.json").writeText("{}")
        assertTrue(WatchFileWatch.awaitRename(dir, "meta.json", 100) {
            File(dir, "meta.json").isFile
        })
    }
}
