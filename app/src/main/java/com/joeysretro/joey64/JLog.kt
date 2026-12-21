package com.joeysretro.joey64

import android.util.Log
import com.joeysretro.joey64.launcher.library.read
import com.joeysretro.joey64.platform.kv

/** Logcat fallback; the shared NativeLogSink tries the native session sink first. */
object AndroidLogSink : LogSink {
    override fun line(prio: Int, tag: String, msg: String) {
        try { Log.println(prio, tag, msg) } catch (e: RuntimeException) { println("$tag: $msg") }
    }
}

/**
 * What every Android entry point installs before anything logs or shows words: the native
 * session-log sink for JLog, and the ResTable translation from shared resource ids to R ids.
 * Activities and the service call it from attachBaseContext, the receiver from onReceive.
 */
object AndroidShell {
    fun install(context: android.content.Context) {
        val app = context.applicationContext
        com.joeysretro.joey64.platform.Platform.install(
            com.joeysretro.joey64.platform.PlatformParts(
                kind = com.joeysretro.joey64.platform.PlatformKind.Android,
                dirs = com.joeysretro.joey64.platform.AndroidAppDirs(app),
                storage = com.joeysretro.joey64.platform.AndroidStorage(app),
                credentials = com.joeysretro.joey64.launcher.settings.KeystoreBox,
                buildInfo = com.joeysretro.joey64.platform.BuildInfo(
                    play = BuildConfig.PLAY, debug = BuildConfig.DEBUG,
                    versionName = BuildConfig.VERSION_NAME, versionCode = BuildConfig.VERSION_CODE,
                    gitCommit = BuildConfig.GIT_COMMIT, gitDirty = BuildConfig.GIT_DIRTY,
                    buildTime = BuildConfig.BUILD_TIME,
                    translations = BuildConfig.TRANSLATIONS.split(',').filter { it.isNotEmpty() },
                    ssDevId = BuildConfig.SS_DEV_ID, ssDevPassword = BuildConfig.SS_DEV_PASSWORD,
                    platform = "android", sdkInt = android.os.Build.VERSION.SDK_INT),
                deviceInfo = com.joeysretro.joey64.platform.AndroidDeviceInfo(app),
                imageCodec = com.joeysretro.joey64.platform.AndroidImageCodec(),
                imageBudget = Runtime.getRuntime().maxMemory() / 8,
                assets = com.joeysretro.joey64.platform.AndroidBundledAssets(app),
                clipboard = com.joeysretro.joey64.platform.AndroidClipboard(app),
                share = com.joeysretro.joey64.platform.AndroidShareService(app),
                urlOpener = com.joeysretro.joey64.platform.AndroidUrlOpener(app),
                logSink = com.joeysretro.joey64.platform.NativeLogSink(AndroidLogSink) { true },
                platformName = android.view.KeyEvent::keyCodeToString,
                installResources = { ResTable.install() },
                kvFactory = { name -> app.kv(name) },
                sevenZReader = { file, take ->
                    when (val o = com.joeysretro.joey64.launcher.library.NativeSevenZ.read(file, take)) {
                        is com.joeysretro.joey64.launcher.library.NativeSevenZ.Outcome.Read ->
                            com.joeysretro.joey64.launcher.library.NativeSevenZReader.Outcome.Read(o.value)
                        is com.joeysretro.joey64.launcher.library.NativeSevenZ.Outcome.Unavailable ->
                            com.joeysretro.joey64.launcher.library.NativeSevenZReader.Outcome.Unavailable(o.why)
                    }
                },
            ))
    }
}
