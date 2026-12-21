package com.joeysretro.joey64

import android.util.Log
import com.joeysretro.joey64.launcher.library.read

/** Android's sink: the native session-log sink first, logcat when there is no native library. */
object AndroidLogSink : LogSink {
    override fun line(prio: Int, tag: String, msg: String) {
        // LinkageError: no native library (UnsatisfiedLinkError), or NativeBridge couldn't load it (NoClassDefFoundError
        // in JVM unit tests, where android.util.Log is a stub that throws too).
        try { NativeBridge.log(prio, tag, msg) } catch (e: LinkageError) {
            try { Log.println(prio, tag, msg) } catch (e: RuntimeException) { println("$tag: $msg") }
        }
    }
}

/**
 * What every Android entry point installs before anything logs or shows words: the native
 * session-log sink for JLog, and the ResTable translation from shared resource ids to R ids.
 * Activities and the service call it from attachBaseContext, the receiver from onReceive.
 */
object AndroidShell {
    fun install() {
        JLog.sink = AndroidLogSink
        ResTable.install()
        com.joeysretro.joey64.controls.InputNames.platformName = android.view.KeyEvent::keyCodeToString
        com.joeysretro.joey64.launcher.boxart.ScreenScraper.scrambledDevId = BuildConfig.SS_DEV_ID
        com.joeysretro.joey64.launcher.boxart.ScreenScraper.scrambledDevPassword = BuildConfig.SS_DEV_PASSWORD
        com.joeysretro.joey64.launcher.boxart.ScreenScraper.versionName = BuildConfig.VERSION_NAME
        com.joeysretro.joey64.launcher.library.NativeSevenZReader.reader = { file, take ->
            when (val o = com.joeysretro.joey64.launcher.library.NativeSevenZ.read(file, take)) {
                is com.joeysretro.joey64.launcher.library.NativeSevenZ.Outcome.Read ->
                    com.joeysretro.joey64.launcher.library.NativeSevenZReader.Outcome.Read(o.value)
                is com.joeysretro.joey64.launcher.library.NativeSevenZ.Outcome.Unavailable ->
                    com.joeysretro.joey64.launcher.library.NativeSevenZReader.Outcome.Unavailable(o.why)
            }
        }
    }
}
