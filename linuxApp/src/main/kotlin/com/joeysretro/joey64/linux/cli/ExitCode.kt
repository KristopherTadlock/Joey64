package com.joeysretro.joey64.linux.cli

import com.joeysretro.joey64.game.SessionEnd

/**
 * Item 14 section 2: what a frontend or shell sees, and the internal
 * JVM-to-supervisor codes that carry it. Internal codes 10-19 are item 3's
 * (RunContract: 10 game, 11 launcher, 12 restart); 13 and 14 are this
 * item's, so the caller codes 3 (not started) and 5 (no usable display)
 * never collide with the JVM's own exit 3 on out-of-memory.
 */
object ExitCode {
    // Caller-visible.
    const val OK = 0
    const val BAD_ARGS = 2
    const val NOT_STARTED = 3
    const val ALREADY_RUNNING = 4
    const val NO_DISPLAY = 5
    const val CRASH = 70

    // Internal, JVM -> supervisor only; the supervisor translates them.
    const val INTERNAL_NOT_STARTED = 13
    const val INTERNAL_NO_DISPLAY = 14

    /** A session end as the caller sees it. A frontend start never opens the library. */
    fun caller(end: SessionEnd, frontendStart: Boolean): Int = when (end) {
        is SessionEnd.Library -> OK // quit-to-library returns to the frontend; B on the pick too
        is SessionEnd.Exit -> OK
        is SessionEnd.Failed -> NOT_STARTED
        is SessionEnd.Stopped -> CRASH // the core gave up mid-game: nobody quit
    }

    /** A session end as the JVM exits to the supervisor. */
    fun internal(end: SessionEnd, frontendStart: Boolean): Int = when (end) {
        is SessionEnd.Failed -> INTERNAL_NOT_STARTED
        is SessionEnd.Exit -> OK
        is SessionEnd.Library -> if (frontendStart) OK
            else com.joeysretro.joey64.linux.run.RunContract.EXIT_START_LAUNCHER
        is SessionEnd.Stopped -> CRASH // the supervisor writes the crash's result file
    }

    /** Supervisor translation of a JVM exit that ends the whole process. */
    fun fromInternal(code: Int): Int = when (code) {
        INTERNAL_NOT_STARTED -> NOT_STARTED
        INTERNAL_NO_DISPLAY -> NO_DISPLAY
        OK, BAD_ARGS, ALREADY_RUNNING -> code
        else -> CRASH
    }

    fun signal(n: Int): Int = 128 + n
}
