package com.joeysretro.joey64.linux.shell

import com.joeysretro.joey64.linux.LinuxShell
import com.joeysretro.joey64.linux.cli.ExitCode
import com.joeysretro.joey64.linux.run.RunContract
import kotlin.system.exitProcess

/**
 * How this process ends. Everything of Joey64's is saved and closed by then, so it goes at once. The JVM's own way out
 * may write the class archive first, which is seconds of work on a handheld (more than ten on the RG ARC-D, 2026-12-28),
 * with somebody waiting for Thimsy's home screen or the next game. A release brings its archives along
 * (devtools/linux/add-cds.sh); JOEY64_ARCHIVE is the supervisor's word on whether this run writes one
 * (joey64_run.c, archive_options).
 */
object ProcessEnd {
    /** A signal asked for the end: somebody waits for it. */
    @Volatile var asked = false

    /** Whether the JVM ends by itself and writes the class archive: always for a release's, else only with nobody waiting. */
    fun writesArchive(archive: String?, code: Int, asked: Boolean): Boolean = when {
        // Only the classes a run cut short had loaded: the supervisor would throw it away.
        code == ExitCode.CRASH || code == ExitCode.INTERNAL_NOT_STARTED || code == ExitCode.INTERNAL_NO_DISPLAY -> false
        archive == "make" -> true
        else -> archive == "first" && !asked
    }

    fun end(code: Int): Nothing {
        runCatching { LinuxShell.flush() }
        System.out.flush()
        System.err.flush()
        if (writesArchive(System.getenv("JOEY64_ARCHIVE"), code, asked)) exitProcess(code)
        now(code)
    }

    /** With nothing run on the way out. */
    fun now(code: Int): Nothing {
        try { Sdl.endProcess(code) } catch (e: Throwable) { println("joey64: no shell library: $e") }
        Runtime.getRuntime().halt(code)
        throw IllegalStateException("halted")
    }
}

/**
 * SIGTERM and SIGINT wherever no game runs: the library, the question before a game, and the start of either. The window
 * closes, the settings are written, exit 0. A window whose thread doesn't answer (a long first frame, a picture the
 * firmware holds back) isn't waited for longer than [leaveMs]: all there is to save are the settings.
 * Game mode has its own (GameMode.signals), which saves the game.
 */
class CloseSignal(
    private val flush: () -> Unit = LinuxShell::flush,
    private val end: (Int) -> Unit = { ProcessEnd.now(it) },
    private val leaveMs: Long = LEAVE_MS,
) {
    /** Ends the window's loop, from any thread; null while there is none. */
    @Volatile var leave: (() -> Unit)? = null

    fun install(log: (String) -> Unit) {
        for (s in listOf("TERM", "INT")) try {
            sun.misc.Signal.handle(sun.misc.Signal(s)) {
                log("SIG$s: leaving")
                came()
            }
        } catch (e: Throwable) { log("SIG$s can't be handled: $e") }
    }

    /** On a thread of the signal's own. The loop's way out usually ends the process while this one waits. */
    fun came() {
        ProcessEnd.asked = true
        leave?.let {
            runCatching(it)
            Thread.sleep(leaveMs)
        }
        runCatching(flush)
        end(RunContract.EXIT_LEAVE)
    }

    companion object { const val LEAVE_MS = 1_500L }
}
