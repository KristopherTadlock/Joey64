package com.joeysretro.joey64

/**
 * Logging from the Kotlin side. Priorities are Android's Log constants (INFO 4, WARN 5, ERROR 6),
 * which the native host's sink also takes. Each shell installs its sink at start (Android:
 * AndroidShell.install, the native session-log sink with a logcat fallback); until then lines go
 * to stdout, which is what JVM tests and a shell that has not installed yet get.
 */
object JLog {
    const val INFO = 4
    const val WARN = 5
    const val ERROR = 6

    @Volatile var sink: LogSink = LogSink { _, tag, msg -> println("$tag: $msg") }

    fun i(tag: String, msg: String) = line(INFO, tag, msg)
    fun w(tag: String, msg: String) = line(WARN, tag, msg)
    fun e(tag: String, msg: String) = line(ERROR, tag, msg)
    private fun line(prio: Int, tag: String, msg: String): Int {
        sink.line(prio, tag, msg)
        return 0
    }
}
