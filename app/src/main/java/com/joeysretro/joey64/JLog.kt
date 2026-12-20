package com.joeysretro.joey64

import android.util.Log

/**
 * Where log lines go (docs/linux-port-design.md section 4.4, seam 9): the session
 * log and logcat on Android, stderr and the session log on Linux. The format is
 * the callers'; a sink only carries the line.
 */
interface LogSink {
    fun line(prio: Int, tag: String, msg: String)
}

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

/** Logging from the Kotlin side, through the same native sink as the host's lines. */
object JLog {
    /** The sink lines go to; each shell installs its own at start. */
    @Volatile var sink: LogSink = AndroidLogSink

    fun i(tag: String, msg: String) = line(Log.INFO, tag, msg)
    fun w(tag: String, msg: String) = line(Log.WARN, tag, msg)
    fun e(tag: String, msg: String) = line(Log.ERROR, tag, msg)
    private fun line(prio: Int, tag: String, msg: String): Int {
        sink.line(prio, tag, msg)
        return 0
    }
}
