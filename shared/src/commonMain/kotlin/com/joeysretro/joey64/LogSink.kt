package com.joeysretro.joey64

/**
 * Where log lines go (docs/linux-port-design.md section 4.4, seam 9): the session
 * log and logcat on Android, stderr and the session log on Linux. The format is
 * the callers'; a sink only carries the line. Priorities are Android's Log
 * constants (INFO 4, WARN 5, ERROR 6), kept canonical so lines match across shells.
 */
fun interface LogSink {
    fun line(prio: Int, tag: String, msg: String)
}
