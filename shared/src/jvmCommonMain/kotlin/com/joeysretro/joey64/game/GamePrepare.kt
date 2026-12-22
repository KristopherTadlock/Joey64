package com.joeysretro.joey64.game

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.host.GameHost
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.PauseScreen

/**
 * "Preparing graphics" (MainActivity.prepareWatch): parallel-RDP builds a
 * game's saved pipelines before its first picture. The card is up once that
 * has had a real compile and has run half a second, never over another, and
 * goes with the first picture. Session thread.
 */
internal class GamePrepare(
    private val host: GameHost, private val ui: InGameUiModel, private val ticker: Ticker,
    private val title: () -> String, private val hotkeyButton: () -> Int,
    /** The play ends, or another card or the menu has the screen. */
    private val gone: () -> Boolean, private val menuOpen: () -> Boolean,
) {
    private var now = 0L
    private var seenAt = -1L
    private var shownAt = -1L
    private var left: Long? = null
    private val samples = ArrayDeque<Pair<Long, Int>>()
    private var skipped = false

    fun watch() {
        if (gone()) return
        val raw = host.corePrepare()
        if (raw < 0) return // an older core: no wait
        val done = (raw and 0xffff).toInt()
        val total = (raw ushr 16 and 0xffff).toInt()
        val state = (raw ushr 32 and 0xff).toInt()
        if (state != 0 && seenAt < 0) seenAt = now
        val over = host.framesDrawn() > 0 || state == 0 && seenAt >= 0
        if (over || now > MAX_MS) {
            // Out of time with the core still waiting: the rest builds while the game runs.
            if (!over && state != 0) skip()
            if (ui.screen is PauseScreen.Preparing) ui.screen = null
            if (shownAt >= 0) JLog.i(TAG, "Preparing graphics: up for ${now - shownAt} ms, $done of $total${if (skipped) ", skipped" else ""}")
            return
        }
        if (state == COMPILING && !skipped && now - seenAt >= SHOW_AFTER_MS && !menuOpen() && (ui.screen == null || ui.screen is PauseScreen.Preparing)) {
            if (shownAt < 0) { shownAt = now; JLog.i(TAG, "Preparing graphics: $done of $total built") }
            ui.screen = PauseScreen.Preparing(title(), done, total, secondsLeft(done, total), hotkeyButton())
        }
        now += POLL_MS
        ticker.after(POLL_MS) { watch() }
    }

    /** By the last [RATE_MS]' rate, once 4 s of it are seen (the first builds come in a burst); up to the next 5 s. */
    private fun secondsLeft(done: Int, total: Int): Long? {
        samples += now to done
        while (samples.size > 1 && now - samples.first().first > RATE_MS) samples.removeFirst()
        val (at, had) = samples.first()
        left = when {
            done >= total -> null
            now - at >= 4000 && done > had -> (((total - done).toLong() * (now - at) / (done - had) / 1000 + 4) / 5 * 5).coerceAtLeast(5)
            else -> left
        }
        return left
    }

    fun skip() {
        skipped = true
        host.corePrepareSkip()
        if (ui.screen is PauseScreen.Preparing) ui.screen = null
    }

    private companion object {
        const val TAG = "Joey64Play"
        const val COMPILING = 2
        const val POLL_MS = 200L
        const val SHOW_AFTER_MS = 500L
        const val RATE_MS = 8_000L
        const val MAX_MS = 300_000L
    }
}
