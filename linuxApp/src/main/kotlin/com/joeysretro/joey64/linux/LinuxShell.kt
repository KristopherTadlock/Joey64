package com.joeysretro.joey64.linux

import com.joeysretro.joey64.linux.host.LinuxSevenZ
import com.joeysretro.joey64.linux.input.KeyLayouts
import com.joeysretro.joey64.platform.*
import java.io.File

/** Linux wiring (item 4 §1): builds Linux actuals, shared Platform.install does the rest. */
object LinuxShell {
    @Volatile var dirs: AppDirs? = null; private set
    @Volatile var hostReady: Boolean = false
    /** This process's log session name (item 12: reports/state records). */
    @Volatile var session: String = ""
        private set
    /** A game is running in this process (reports' GPU probe gate). */
    @Volatile var gameRunning: Boolean = false
    /** The panel size/dpi once SDL is up, for the report device block. */
    @Volatile var screen: Triple<Int, Int, Int>? = null
    /** Item 14's capability report for this process (probe at start). */
    @Volatile var probeReport: com.joeysretro.joey64.linux.probe.CapabilityReport? = null
    val clipboard = InAppClipboard()
    @Volatile var showAddress: (String) -> Unit = { System.err.println("joey64: open $it") }

    fun install(args: Array<String>) {
        val installDir = File(System.getProperty("joey64.install", "."))
        val d = JvmAppDirs.resolve(args, installLibs = File(installDir, "lib/native"))
        JvmAppDirs.prepare(d)
        dirs = d
        // sqlite native: unpacked in install lib when shipped (item 14), else cache.
        if (File(d.nativeLibs, "libsqlitejdbc.so").exists())
            System.setProperty("org.sqlite.lib.path", d.nativeLibs.absolutePath)
        // Item 11: the host library loads by path (item 2); librashader's
        // full path is handed over in LinuxGpu.ensureHost.
        val hostLib = File(d.nativeLibs, "libjoey64host.so")
        if (hostLib.isFile) com.joeysretro.joey64.host.HostLibrary.loader = {
            System.load(hostLib.absolutePath)
        }
        val session = LogSessions.sessionName(java.util.Date(), ProcessHandle.current().pid())
        this.session = session
        LogSessions.open(File(d.files, "logs"), session)
        // The supervisor reads this for exits.json's logName (item 12).
        runCatching {
            val run = File(d.cache, "run").apply { mkdirs() }
            File(run, "session").writeText(session + "\n")
        }
        Platform.install(PlatformParts(
            kind = PlatformKind.Linux, dirs = d,
            storage = PathStorage(),
            credentials = FileCredentialStore(d.noBackup),
            buildInfo = JvmBuildInfo.load(),
            deviceInfo = LinuxDeviceInfo(screen = { screen }),
            imageCodec = SkiaImageCodec(),
            assets = JvmBundledAssets.fromEnvironment(File(installDir, "share/joey64")),
            clipboard = clipboard,
            share = JvmShareService(dataFolder = {
                // Picked data folder (tree_linux) if set; own storage hides the row (design §11).
                JvmKeyValueStore(d.sharedPrefs, "data_folder").getString("tree_linux", null)?.let(::File)
            }, show = { showAddress(it) }),
            urlOpener = JvmUrlOpener(showAddress = { showAddress(it) }),
            logSink = NativeLogSink(JvmLogSink()) { hostReady },
            platformName = KeyLayouts::keyName,
            kvFactory = { name -> LinuxOnline.kv(name) },
            sevenZReader = LinuxSevenZ.reader(),
            imageBudget = when (System.getenv("JOEY64_TIER")?.lowercase()) {
                "constrained" -> 16L * 1024 * 1024
                "roomy" -> 96L * 1024 * 1024
                else -> 32L * 1024 * 1024
            },
        ))
        // Item 12: the online env (RA/netplay/reports/updater seams).
        LinuxOnline.env(args)
        // Item 11 section 6: the measured game borders, from bundled assets.
        runCatching {
            com.joeysretro.joey64.video.GameTrim.load(
                Platform.parts!!.assets.readText("gametrim.tsv"))
        }
    }
    fun flush() { KeyValueStores.flush() }
}
