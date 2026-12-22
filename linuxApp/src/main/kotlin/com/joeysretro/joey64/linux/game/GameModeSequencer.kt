package com.joeysretro.joey64.linux.game

import com.joeysretro.joey64.linux.cli.ExitCode
import com.joeysretro.joey64.linux.run.RunContract
import java.io.File
import kotlin.concurrent.thread

/**
 * Game-mode startup/teardown order and the run-contract files (design 03
 * sections 1 and 3). The session work itself is item 9's, behind [Hooks];
 * the order and the files are item 3's and are the same on every exit path:
 * session end, UI production stop, surface detach, audio close, controllers
 * close, GL context/window destroy, SDL_Quit, next/result write, exit code.
 */
class GameModeSequencer(
    private val hooks: Hooks,
    private val log: (String) -> Unit = {},
    private val cacheDir: File = RunContract.cacheDir(),
) {
    interface Hooks {
        /** Ends the session; false when something the play had to save isn't on disk. */
        fun sessionEnd(): Boolean = true
        fun stopUiProduction() {}
        fun detachSurface() {}
        fun closeAudio() {}
        fun closeControllers() {}
        fun destroyWindow() {}
        fun quitSdl() {}
    }

    enum class Exit { QUIT_TO_LIBRARY, RESTART_GAME, LEAVE, START_FAILED, STUCK }

    private var progressThread: Thread? = null
    @Volatile private var progressRunning = false

    /** From the first picture on ([onFirst]), rewrite <cache>/run/progress each second so a crash reports frames drawn. */
    fun startProgress(framesDrawn: () -> Long, onFirst: () -> Unit = {}) {
        progressRunning = true
        progressThread = thread(name = "joey64-progress", isDaemon = true) {
            var first = true
            while (progressRunning) {
                val drawn = runCatching(framesDrawn).getOrDefault(0L)
                if (drawn > 0) {
                    if (first) runCatching(onFirst)
                    first = false
                    runCatching { RunContract.writeProgress(drawn, cacheDir) }
                }
                try {
                    Thread.sleep(if (first) 20 else 1000)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
    }

    fun stopProgress() {
        progressRunning = false
        progressThread?.interrupt()
        progressThread = null
    }

    /**
     * Run teardown in design order and write the contract files; returns the
     * process exit code for the supervisor. Leaving is only a clean end (0)
     * when the session saved everything: else it is a crash's code, and what
     * the library reads says so too.
     */
    fun teardown(
        exit: Exit,
        next: RunContract.Next? = null,
        result: RunContract.Result? = null,
    ): Int {
        stopProgress()
        var saved = false
        step("session end") { saved = hooks.sessionEnd() }
        if (!saved) log("game teardown: the session did NOT save everything")
        val result = if (saved || result?.ended != RunContract.Ended.QUIT) result
            else result.copy(ended = RunContract.Ended.CRASH, why = result.why ?: "the last save may be missing")
        step("stop UI production") { hooks.stopUiProduction() }
        step("detach surface") { hooks.detachSurface() }
        step("close audio") { hooks.closeAudio() }
        step("close controllers") { hooks.closeControllers() }
        step("destroy window") { hooks.destroyWindow() }
        step("SDL_Quit") { hooks.quitSdl() }
        // A disk too full for these files loses what they say, not the clean end of a play that was saved.
        fun back(): Int {
            step("result.json") { result?.let { RunContract.writeResult(it, cacheDir) } }
            return RunContract.EXIT_START_LAUNCHER
        }
        fun leave() = if (saved) RunContract.EXIT_LEAVE else ExitCode.CRASH
        val code = when (exit) {
            Exit.RESTART_GAME -> {
                requireNotNull(next) { "restart needs next.json" }
                var written = false
                step("next.json") { RunContract.writeNext(next, cacheDir); written = true }
                when {
                    written -> { back(); RunContract.EXIT_RESTART_GAME }
                    // No game to start again: where a quit goes. Its place is kept, and offered from there.
                    next.returnTo == RunContract.ReturnTo.FRONTEND -> leave()
                    else -> back()
                }
            }
            Exit.QUIT_TO_LIBRARY, Exit.START_FAILED, Exit.STUCK -> back()
            Exit.LEAVE -> leave()
        }
        log("game teardown: $exit -> exit $code")
        return code
    }

    private fun step(name: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            // Teardown continues: a stuck step must not skip SDL_Quit or the
            // contract files, or the supervisor restarts the wrong mode.
            log("game teardown: $name failed: ${t.message}")
        }
    }
}
