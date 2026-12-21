package com.joeysretro.joey64.launcher

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.platform.uptimeMs

/**
 * What reached the library before a game started (queue "Thor lid: opening it acts like A on the library", Joey
 * 2026-11-17). The ring and its logging are shared (item 7); Android's key/touch formatting stays in :app
 * (InputTraceAndroid.kt) and feeds [add]. Nothing else is kept, and nothing leaves the session log.
 */
object InputTrace {
    private const val TAG = "Joey64Input"
    private const val RING = 48
    private const val BEFORE_START_MS = 15_000L
    private const val LIVE_MS = 10_000L

    private val times = LongArray(RING)
    private val lines = arrayOfNulls<String>(RING)
    private var next = 0
    private var liveUntil = 0L

    @Synchronized fun add(line: String) {
        val now = uptimeMs()
        times[next] = now; lines[next] = line
        next = (next + 1) % RING
        if (now < liveUntil) JLog.i(TAG, line)
    }

    /** A lifecycle or screen change: logged at once, and the next [LIVE_MS] of input with it. */
    @Synchronized fun mark(what: String) {
        liveUntil = uptimeMs() + LIVE_MS
        add(what)
    }

    /** A game is starting from the library: what came in the [BEFORE_START_MS] before it. */
    @Synchronized fun beforeStart(game: String) {
        val now = uptimeMs()
        val recent = (0 until RING).map { (next + it) % RING }.filter { lines[it] != null && now - times[it] <= BEFORE_START_MS }
        JLog.i(TAG, "input before $game: ${if (recent.isEmpty()) "nothing" else "${recent.size} entries"} in the last ${BEFORE_START_MS / 1000} s")
        for (i in recent) JLog.i(TAG, "  ${now - times[i]} ms before $game: ${lines[i]}")
    }
}
