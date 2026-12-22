package com.joeysretro.joey64

import com.joeysretro.joey64.launcher.host.PartsJoeyPlatform
import com.joeysretro.joey64.launcher.ports.FixedDeviceInfo
import com.joeysretro.joey64.launcher.ports.LibraryPorts
import com.joeysretro.joey64.platform.BuildInfo
import com.joeysretro.joey64.platform.BundledAssets
import com.joeysretro.joey64.platform.DeviceInfo
import com.joeysretro.joey64.platform.FileCredentialStore
import com.joeysretro.joey64.platform.ImageCodec
import com.joeysretro.joey64.platform.InAppClipboard
import com.joeysretro.joey64.platform.JvmAppDirs
import com.joeysretro.joey64.platform.JvmBuildInfo
import com.joeysretro.joey64.platform.JvmKeyValueStore
import com.joeysretro.joey64.platform.JvmLogSink
import com.joeysretro.joey64.platform.JvmShareService
import com.joeysretro.joey64.platform.JvmUrlOpener
import com.joeysretro.joey64.platform.KeyValueStore
import com.joeysretro.joey64.platform.PathStorage
import com.joeysretro.joey64.platform.PlatformKind
import com.joeysretro.joey64.platform.PlatformParts
import java.io.File
import java.lang.reflect.Proxy

/** Linux's own JoeyPlatform parts over a folder of a test's, with nothing installed process-wide. */
fun testJoeyPlatform(home: File, assets: Map<String, String> = emptyMap()): PartsJoeyPlatform {
    val dirs = JvmAppDirs.resolve(arrayOf("--home=${home.absolutePath}"))
    JvmAppDirs.prepare(dirs)
    val stores = HashMap<String, KeyValueStore>()
    val kv = { name: String -> synchronized(stores) { stores.getOrPut(name) { JvmKeyValueStore(dirs.sharedPrefs, name) } } }
    val build: BuildInfo = JvmBuildInfo.load()
    val parts = PlatformParts(
        kind = PlatformKind.Linux, dirs = dirs, storage = PathStorage(),
        credentials = FileCredentialStore(dirs.noBackup), buildInfo = build,
        deviceInfo = object : DeviceInfo { override fun model() = "test" },
        imageCodec = Proxy.newProxyInstance(ImageCodec::class.java.classLoader, arrayOf(ImageCodec::class.java)) { _, m, _ ->
            error("no pictures in this test: ${m.name}") } as ImageCodec,
        assets = object : BundledAssets {
            override fun open(name: String) = assets[name]?.byteInputStream() ?: throw java.io.FileNotFoundException(name)
        },
        clipboard = InAppClipboard(), share = JvmShareService({ null }), urlOpener = JvmUrlOpener(),
        logSink = JvmLogSink(), platformName = { "$it" }, kvFactory = kv,
    )
    return PartsJoeyPlatform(parts, TestWords, kv,
        ports = LibraryPorts(device = FixedDeviceInfo("test"),
            voice = com.joeysretro.joey64.voice.SharedVoice(dirs.files, build.debug)))
}
