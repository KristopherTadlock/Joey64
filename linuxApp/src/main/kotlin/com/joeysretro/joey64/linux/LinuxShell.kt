package com.joeysretro.joey64.linux

import com.joeysretro.joey64.linux.host.LinuxSevenZ
import com.joeysretro.joey64.linux.input.KeyLayouts
import com.joeysretro.joey64.platform.*
import java.io.File

/** Linux wiring (item 4 §1): builds Linux actuals, shared Platform.install does the rest. */
object LinuxShell {
    @Volatile var dirs: AppDirs? = null; private set
    @Volatile var hostReady: Boolean = false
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
        val session = LogSessions.sessionName(java.util.Date(), ProcessHandle.current().pid())
        LogSessions.open(File(d.files, "logs"), session)
        Platform.install(PlatformParts(
            kind = PlatformKind.Linux, dirs = d,
            storage = PathStorage(),
            credentials = FileCredentialStore(d.noBackup),
            buildInfo = JvmBuildInfo.load(),
            deviceInfo = LinuxDeviceInfo(),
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
            sevenZReader = LinuxSevenZ.reader(),
            imageBudget = when (System.getenv("JOEY64_TIER")?.lowercase()) {
                "constrained" -> 16L * 1024 * 1024
                "roomy" -> 96L * 1024 * 1024
                else -> 32L * 1024 * 1024
            },
        ))
    }
    fun flush() { KeyValueStores.flush() }
}
