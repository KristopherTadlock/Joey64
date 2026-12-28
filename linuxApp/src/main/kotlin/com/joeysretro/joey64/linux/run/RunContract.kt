package com.joeysretro.joey64.linux.run

import com.joeysretro.joey64.platform.JvmAppDirs
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * The re-exec contract (design 03 section 1, completing item 1's
 * skeleton): modes, the start and result files, the progress file and
 * exit codes. One JVM resident at a time; the supervisor
 * (bin/joey64, joey64_run.c) acts on the exit code.
 *
 * The files live in the cache, not the data folder, because Android
 * has no such files and the data folder layout stays identical (D7).
 * `extras` carries the start Intent's extras under their Android key
 * strings, values as JSON strings, numbers or booleans, so item 9's
 * shared session code reads the same names on both platforms. Until
 * item 9's `GameLaunch` codec lands, [Next] holds only the envelope
 * plus that string-keyed map; item 9 replaces the map's codec without
 * changing the file.
 */
object RunContract {
    const val MODE_LAUNCHER = "launcher"
    const val MODE_GAME = "game"

    /** JVM -> supervisor exit codes. Anything else (or a signal) is a crash. */
    const val EXIT_LEAVE = 0
    const val EXIT_START_GAME = 10
    const val EXIT_START_LAUNCHER = 11

    /** Restart game mode with next.json (switch/settings/hardcore/trial/fallback). */
    const val EXIT_RESTART_GAME = 12

    /** Out of memory (-XX:+ExitOnOutOfMemoryError, item 1): treated as a crash. */
    const val EXIT_OOM = 3

    /** Supervisor's own refusal when another instance holds the lock (item 14). */
    const val EXIT_ALREADY_RUNNING = 4

    const val VERSION = 1

    /** [Result.why] of a disk that needs a development IPL, not its region's. */
    const val WHY_DEVELOPMENT = "Development"

    /** Why game mode is being (re)started: next.json's `kind`. */
    enum class Kind(val wire: String) {
        START("start"), SWITCH("switch"), SETTINGS("settings"),
        HARDCORE("hardcore"), TRIAL("trial"), FALLBACK("fallback");

        companion object {
            fun of(wire: String): Kind? = entries.firstOrNull { it.wire == wire }
        }
    }

    /** Where a quit (or a crash) goes: next.json's `returnTo`. */
    enum class ReturnTo(val wire: String) {
        LIBRARY("library"), FRONTEND("frontend");

        companion object {
            fun of(wire: String): ReturnTo? = entries.firstOrNull { it.wire == wire }
        }
    }

    /** How a game ended: result.json's `ended`. */
    enum class Ended(val wire: String) {
        QUIT("quit"), STUCK("stuck"), CRASH("crash"), START_FAILED("startFailed");

        companion object {
            fun of(wire: String): Ended? = entries.firstOrNull { it.wire == wire }
        }
    }

    // MainActivity's extra keys (app/.../MainActivity.kt, companion).
    const val EXTRA_ROM_PATH = "com.joeysretro.joey64.ROM_PATH"
    const val EXTRA_SAVE_NAME = "com.joeysretro.joey64.SAVE_NAME"
    const val EXTRA_OUTSIDE_START = "com.joeysretro.joey64.OUTSIDE_START"
    const val EXTRA_LOAD_STATE = "com.joeysretro.joey64.LOAD_STATE"
    const val EXTRA_CASUAL_STATE = "com.joeysretro.joey64.CASUAL_STATE"
    const val EXTRA_WAS_HARDCORE = "com.joeysretro.joey64.WAS_HARDCORE"
    const val EXTRA_HARDCORE_PLAY = "com.joeysretro.joey64.HARDCORE_PLAY"
    const val EXTRA_SOURCE_URI = "com.joeysretro.joey64.SOURCE_URI"
    const val EXTRA_SOURCE_NAME = "com.joeysretro.joey64.SOURCE_NAME"
    const val EXTRA_TITLE = "com.joeysretro.joey64.TITLE"
    const val EXTRA_MD5 = "com.joeysretro.joey64.MD5"
    const val EXTRA_GAME_CODE = "com.joeysretro.joey64.GAME_CODE"
    const val EXTRA_KNOWN_MD5 = "com.joeysretro.joey64.KNOWN_MD5"
    const val EXTRA_STATE_RING = "com.joeysretro.joey64.STATE_RING"
    const val EXTRA_DD_CART = "com.joeysretro.joey64.DD_CART"
    const val EXTRA_NETPLAY_HOST = "com.joeysretro.joey64.NETPLAY_HOST"
    const val EXTRA_NETPLAY_JOIN = "com.joeysretro.joey64.NETPLAY_JOIN"
    const val EXTRA_NETPLAY_NAME = "com.joeysretro.joey64.NETPLAY_NAME"
    const val EXTRA_NETPLAY_KEYS = "com.joeysretro.joey64.NETPLAY_KEYS"
    const val EXTRA_NETPLAY_KEY = "com.joeysretro.joey64.NETPLAY_KEY"
    const val EXTRA_PLAY_NOTE = "com.joeysretro.joey64.PLAY_NOTE"

    /**
     * The start file's envelope. [extras] values are String, Number or
     * Boolean only (the JSON shapes an Intent extra takes here);
     * anything else is rejected on write and on read.
     */
    data class Next(
        val mode: String,
        val kind: Kind = Kind.START,
        val returnTo: ReturnTo = ReturnTo.LIBRARY,
        val extras: Map<String, Any> = emptyMap(),
        /** CLOCK_MONOTONIC nanoseconds of the press that asked for the switch. */
        val t0: Long = 0L,
    ) {
        init {
            require(mode == MODE_LAUNCHER || mode == MODE_GAME) { "unknown mode $mode" }
            for ((key, value) in extras) {
                require(value is String || value is Number || value is Boolean) {
                    "extra $key is ${value.javaClass.simpleName}, not a string, number or boolean"
                }
            }
        }
    }

    /**
     * The result file, written by game mode before exit 11 (or by the
     * supervisor after a crash). [need]/[why] are
     * `GameStartFailed.Need`/`Why` names, so the library shows the same
     * "won't start" pop-up as on Android; item 7 reads it, item 9 fills it.
     */
    data class Result(
        val ended: Ended,
        val md5: String? = null,
        val framesDrawn: Long = 0L,
        val need: String? = null,
        val why: String? = null,
    )

    /** The app's cache, where the supervisor looks too (joey64_run.c's cache_dir). */
    fun cacheDir(): File = JvmAppDirs.resolve().cache

    fun runDir(cache: File = cacheDir()): File = File(cache, "run")
    fun nextFile(cache: File = cacheDir()): File = File(runDir(cache), "next.json")
    fun resultFile(cache: File = cacheDir()): File = File(runDir(cache), "result.json")
    fun progressFile(cache: File = cacheDir()): File = File(runDir(cache), "progress")
    fun lockFile(cache: File = cacheDir()): File = File(runDir(cache), "joey64.lock")
    fun sessionFile(cache: File = cacheDir()): File = File(runDir(cache), "session")

    /**
     * The log name of the mode that runs, for the supervisor's record of its end (exits.json's logName, item 12). Only a
     * mode writes it: a helper started from the library did too, and the library's end was then put down to the helper's
     * log, so a report never found the crash's own (RG ARC-D, 2026-12-28).
     */
    fun writeSession(name: String, cache: File = cacheDir()) {
        runDir(cache).mkdirs()
        sessionFile(cache).writeText(name + "\n")
    }

    /** Atomic write: temp file in the same directory, fsync, rename over. */
    private fun writeAtomic(file: File, text: String) {
        val dir = file.parentFile.apply { mkdirs() }
        val tmp = File(dir, file.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.channel.force(true)
        }
        if (!tmp.renameTo(file)) throw IOException("could not rename ${tmp.path} over ${file.name}")
    }

    fun writeNext(next: Next, cache: File = cacheDir()) {
        val json = JSONObject()
            .put("v", VERSION)
            .put("mode", next.mode)
            .put("kind", next.kind.wire)
            .put("returnTo", next.returnTo.wire)
            .put("extras", JSONObject(next.extras))
            .put("t0", next.t0)
        writeAtomic(nextFile(cache), json.toString())
    }

    /**
     * Read and delete the start file. Null when absent; an unknown
     * version, mode, kind or returnTo, a nested extra value, or a
     * malformed file is rejected (deleted, then null) rather than
     * half-applied -- the mode that starts falls back to its defaults.
     * A missing kind/returnTo (item 1's skeleton) reads as start/library.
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
            val mode = json.getString("mode")
            check(mode == MODE_LAUNCHER || mode == MODE_GAME) { "unknown mode $mode" }
            val kind = Kind.of(json.optString("kind", Kind.START.wire))
                ?: error("unknown kind")
            val returnTo = ReturnTo.of(json.optString("returnTo", ReturnTo.LIBRARY.wire))
                ?: error("unknown returnTo")
            val extrasJson = json.optJSONObject("extras") ?: JSONObject()
            val extras = extrasJson.keys().asSequence().associateWith { key ->
                when (val value = extrasJson.get(key)) {
                    is String, is Number, is Boolean -> value
                    else -> error("extra $key is not a string, number or boolean")
                }
            }
            Next(mode, kind, returnTo, extras, json.optLong("t0", 0L))
        }.getOrNull()
    }

    fun writeResult(result: Result, cache: File = cacheDir()) {
        val json = JSONObject()
            .put("v", VERSION)
            .put("ended", result.ended.wire)
            .put("framesDrawn", result.framesDrawn)
        result.md5?.let { json.put("md5", it) }
        result.need?.let { json.put("need", it) }
        result.why?.let { json.put("why", it) }
        writeAtomic(resultFile(cache), json.toString())
    }

    /** Read and delete the result file; null when absent or malformed. */
    fun readAndDeleteResult(cache: File = cacheDir()): Result? {
        val file = resultFile(cache)
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull()
        file.delete()
        if (text == null) return null
        return runCatching {
            val json = JSONObject(text)
            check(json.optInt("v", -1) == VERSION) { "unknown result.json version" }
            Result(
                ended = Ended.of(json.getString("ended")) ?: error("unknown ended"),
                md5 = json.optString("md5").takeIf { it.isNotEmpty() },
                framesDrawn = json.optLong("framesDrawn", 0L),
                need = json.optString("need").takeIf { it.isNotEmpty() },
                why = json.optString("why").takeIf { it.isNotEmpty() },
            )
        }.getOrNull()
    }

    /**
     * Game mode rewrites this each second; after a crash the supervisor
     * copies it into result.json's framesDrawn. Plain write, not
     * atomic: a torn read parses as no progress, never a wrong game.
     */
    fun writeProgress(framesDrawn: Long, cache: File = cacheDir()) {
        val dir = runDir(cache).apply { mkdirs() }
        File(dir, "progress").writeText("$framesDrawn\n")
    }

    fun readProgress(cache: File = cacheDir()): Long =
        runCatching { progressFile(cache).readText().trim().toLong() }.getOrDefault(0L)
            .coerceAtLeast(0L)

    /** The exit code that asks the supervisor for [mode] ([restart] = exit 12). */
    fun exitCodeFor(mode: String, restart: Boolean = false): Int = when (mode) {
        MODE_GAME -> if (restart) EXIT_RESTART_GAME else EXIT_START_GAME
        MODE_LAUNCHER -> EXIT_START_LAUNCHER
        else -> EXIT_LEAVE
    }

    /** The mode an exit code asks for, or null to stop (leave or crash). */
    fun modeForExitCode(code: Int): String? = when (code) {
        EXIT_START_GAME, EXIT_RESTART_GAME -> MODE_GAME
        EXIT_START_LAUNCHER -> MODE_LAUNCHER
        else -> null
    }

    /** True when [code] is a crash (including OOM), not a mode switch or leave. */
    fun isCrash(code: Int): Boolean =
        code != EXIT_LEAVE && modeForExitCode(code) == null
}
