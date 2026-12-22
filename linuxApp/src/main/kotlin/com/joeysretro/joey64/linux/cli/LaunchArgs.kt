package com.joeysretro.joey64.linux.cli

import com.joeysretro.joey64.game.GameLaunch
import java.io.File

/**
 * Item 14 section 1: the public `joey64` command line. No option carries
 * game data (Android drops another app's extras), so there is no --state,
 * --title, --cart or netplay flag for a frontend to name. Joey64's own
 * starts never come through here; they are item 3's mode switch.
 *
 * Internal supervisor arguments (--mode, --home, --dev, --frontend) are
 * stripped by [LaunchArgs.stripInternal] before parsing; --frontend is how the
 * supervisor hands the validated path to the game JVM, and it is not a
 * public option (a user typing it gets exit 2 from the supervisor, which
 * owns the public parse; see joey64_run.c).
 */
sealed interface LaunchRequest {
    data object Library : LaunchRequest
    data class FrontendStart(val path: File) : LaunchRequest {
        /** The untrusted launch item 9's controller takes: outside start, no extras. */
        fun launch(): GameLaunch = GameLaunch(
            rom = path.absolutePath, outsideStart = true, trusted = false,
            // A 64DD disk boots alone with the IPL (decided); no cartridge is paired.
            isDisk = path.extension.lowercase() in LaunchArgs.DISK_EXTENSIONS,
        )
        /** Saves, states and per-game settings follow the file name (README). */
        val saveName: String get() = path.name.substringBeforeLast('.', path.name)
    }
    data object Probe : LaunchRequest
    data object Version : LaunchRequest
    data object Help : LaunchRequest
    data class Error(val message: String) : LaunchRequest {
        val exitCode: Int get() = ExitCode.BAD_ARGS
    }

    companion object {
        const val HELP = """Joey64 for Linux, built from the KristopherTadlock fork; not an official Joey64 release.

Usage:
  joey64                       the library
  joey64 [--] <game file>      play this game, then return to the caller
  joey64 --probe               print the capability report as JSON, exit 0
  joey64 --version             print version, fork commit and core commit, exit 0
  joey64 --help                this text

Game files: .z64, .n64, .v64, plain or in a .zip or .7z (the first N64 ROM
inside is played); 64DD .ndd and .d64 disks (a disk boots alone with the IPL).
No option passes game data: saves, states and per-game settings follow the
file name, and Settings > Saves > Continue on Play applies.

Exit codes: 0 normal end, 2 bad arguments or unreadable file, 3 the game
did not start, 4 another Joey64 is running, 5 no usable display, input or
GL path, 70 crash, 128+n killed by signal n."""
    }
}

/** Parsing and validation for [LaunchRequest] (item 14 section 1). */
object LaunchArgs {
    val ROM_EXTENSIONS = setOf("z64", "n64", "v64", "zip", "7z")
    val DISK_EXTENSIONS = setOf("ndd", "d64")
    val ACCEPTED = ROM_EXTENSIONS + DISK_EXTENSIONS

    /** Remove supervisor-internal arguments, returning the public ones. */
    fun stripInternal(args: Array<String>): Array<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a.startsWith("--mode=") || a.startsWith("--home=") ||
                    a.startsWith("--dev=") -> i++
                a == "--home" || a == "--dev" -> i += 2
                else -> { out += a; i++ }
            }
        }
        return out.toTypedArray()
    }

    /** The supervisor's --frontend=<path>, if present (game JVM only). */
    fun frontendPath(args: Array<String>): String? =
        args.firstOrNull { it.startsWith("--frontend=") }?.substringAfter('=')
            ?.takeIf { it.isNotEmpty() }

    fun parse(args: Array<String>, cwd: File = File(System.getProperty("user.dir"))): LaunchRequest {
        if (args.isEmpty()) return LaunchRequest.Library
        if (args.size == 1) {
            when (args[0]) {
                "--probe" -> return LaunchRequest.Probe
                "--version" -> return LaunchRequest.Version
                "--help", "-h" -> return LaunchRequest.Help
            }
        }
        val rest = if (args[0] == "--") args.drop(1) else args.toList()
        if (rest.isEmpty()) return LaunchRequest.Error("joey64: no game file after --")
        if (rest.size > 1) return LaunchRequest.Error("joey64: one game file at a time (got ${rest.size} arguments)")
        val name = rest[0]
        if (name.startsWith("-") && args[0] != "--")
            return LaunchRequest.Error("joey64: unknown option $name (try --help)")
        val file = File(name).let { if (it.isAbsolute) it else File(cwd, name) }
        return validate(file)
    }

    /** The file checks a frontend start makes before anything starts (exit 2). */
    fun validate(file: File): LaunchRequest {
        if (!file.exists()) return LaunchRequest.Error("joey64: no such game file: ${file.path}")
        if (file.isDirectory) return LaunchRequest.Error("joey64: ${file.path} is a folder, not a game file")
        if (!file.canRead()) return LaunchRequest.Error("joey64: cannot read ${file.path}")
        if (file.extension.lowercase() !in ACCEPTED)
            return LaunchRequest.Error("joey64: ${file.name} is not a game file Joey64 starts " +
                "(.z64, .n64, .v64, .zip, .7z, .ndd, .d64)")
        return LaunchRequest.FrontendStart(file.absoluteFile)
    }
}
