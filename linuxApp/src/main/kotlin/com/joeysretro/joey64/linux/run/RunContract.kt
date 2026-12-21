package com.joeysretro.joey64.linux.run

import org.json.JSONObject
import java.io.File

/**
 * The re-exec contract skeleton (design section 9): modes, the start file
 * and exit codes, only as far as the launcher/game round trip needs.
 * Item 3 completes it (restart code, crash-loop guard, full extras).
 *
 * The start file lives in the cache, not the data folder, because Android
 * has no such file and the data folder layout stays identical (D7).
 * `extras` carries the same keys MainActivity takes as Intent extras.
 */
object RunContract {
    const val MODE_LAUNCHER = "launcher"
    const val MODE_GAME = "game"

    /** JVM -> supervisor exit codes. Anything else (or a signal) is a crash. */
    const val EXIT_LEAVE = 0
    const val EXIT_START_GAME = 10
    const val EXIT_START_LAUNCHER = 11

    /** Supervisor's own refusal when another instance holds the lock (item 14). */
    const val EXIT_ALREADY_RUNNING = 4

    const val VERSION = 1

    // MainActivity's extra keys (app/.../MainActivity.kt:5963).
    const val EXTRA_ROM_PATH = "com.joeysretro.joey64.ROM_PATH"
    const val EXTRA_TITLE = "com.joeysretro.joey64.TITLE"

    data class Next(
        val mode: String,
        val extras: Map<String, String>,
        val returnTo: String,
        /** CLOCK_MONOTONIC nanoseconds of the press that asked for the switch. */
        val t0: Long,
    )

    fun cacheDir(): File {
        val xdg = System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }
        val base = if (xdg != null) File(xdg) else File(System.getProperty("user.home"), ".cache")
        return File(base, "joey64")
    }

    fun runDir(cache: File = cacheDir()): File = File(cache, "run")
    fun nextFile(cache: File = cacheDir()): File = File(runDir(cache), "next.json")
    fun lockFile(cache: File = cacheDir()): File = File(runDir(cache), "joey64.lock")

    /** Atomic write: temp file in the same directory, then rename over. */
    fun writeNext(next: Next, cache: File = cacheDir()) {
        val dir = runDir(cache).apply { mkdirs() }
        val json = JSONObject()
            .put("v", VERSION)
            .put("mode", next.mode)
            .put("extras", JSONObject(next.extras))
            .put("returnTo", next.returnTo)
            .put("t0", next.t0)
        val tmp = File(dir, "next.json.tmp")
        tmp.writeText(json.toString())
        check(tmp.renameTo(nextFile(cache))) { "could not rename ${tmp.path} over next.json" }
    }

    /**
     * Read and delete the start file. Null when absent; an unknown version
     * or malformed file is rejected (deleted, then null) rather than
     * half-applied -- the mode that starts falls back to its defaults.
     */
    fun readAndDeleteNext(cache: File = cacheDir()): Next? {
        val file = nextFile(cache)
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull()
        file.delete()
        if (text == null) return null
        return runCatching {
            val json = JSONObject(text)
            check(json.optInt("v", -1) == VERSION) { "unknown next.json version" }
            val extrasJson = json.optJSONObject("extras") ?: JSONObject()
            val extras = extrasJson.keys().asSequence().associateWith { extrasJson.optString(it) }
            Next(
                mode = json.getString("mode"),
                extras = extras,
                returnTo = json.optString("returnTo", "library"),
                t0 = json.optLong("t0", 0L),
            )
        }.getOrNull()
    }

    /** The exit code that asks the supervisor for [mode]. */
    fun exitCodeFor(mode: String): Int = when (mode) {
        MODE_GAME -> EXIT_START_GAME
        MODE_LAUNCHER -> EXIT_START_LAUNCHER
        else -> EXIT_LEAVE
    }

    /** The mode an exit code asks for, or null to stop (leave or crash). */
    fun modeForExitCode(code: Int): String? = when (code) {
        EXIT_START_GAME -> MODE_GAME
        EXIT_START_LAUNCHER -> MODE_LAUNCHER
        else -> null
    }
}
