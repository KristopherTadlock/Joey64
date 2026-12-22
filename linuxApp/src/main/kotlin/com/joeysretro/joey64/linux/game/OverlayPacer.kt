package com.joeysretro.joey64.linux.game

/**
 * How often the in-game UI re-rasterises (design 03 section 4): while the game
 * runs, at most 30 renders a second and only when invalidated (the popup
 * budget, G5); while paused, every invalidation up to the panel refresh; an
 * invisible layer renders nothing. Clock injected for tests.
 */
class OverlayPacer(
    private val refreshHz: Int,
    private val nowNs: () -> Long = System::nanoTime,
) {
    /** Set from AWT's event thread too, when Compose delivers state changes there. */
    @Volatile private var invalidated = false
    private var lastRenderNs = Long.MIN_VALUE

    fun invalidate() {
        invalidated = true
    }

    /** Whether to render now; a true answer consumes the invalidation. */
    fun shouldRender(visible: Boolean, paused: Boolean): Boolean {
        if (!visible || !invalidated) return false
        val intervalNs = if (paused) {
            1_000_000_000L / refreshHz.coerceAtLeast(1)
        } else {
            1_000_000_000L / RUNNING_HZ
        }
        val now = nowNs()
        if (lastRenderNs != Long.MIN_VALUE && now - lastRenderNs < intervalNs) return false
        invalidated = false
        lastRenderNs = now
        return true
    }

    /** Milliseconds until a pending invalidation may render, for the loop's wake. */
    fun wakeInMs(visible: Boolean, paused: Boolean): Long? {
        if (!visible || !invalidated || lastRenderNs == Long.MIN_VALUE) return null
        val intervalNs = if (paused) {
            1_000_000_000L / refreshHz.coerceAtLeast(1)
        } else {
            1_000_000_000L / RUNNING_HZ
        }
        val remaining = intervalNs - (nowNs() - lastRenderNs)
        return if (remaining <= 0) 0 else (remaining + 999_999) / 1_000_000
    }

    companion object {
        const val RUNNING_HZ = 30
    }
}
