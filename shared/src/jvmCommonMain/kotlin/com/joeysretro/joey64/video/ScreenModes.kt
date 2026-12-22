package com.joeysretro.joey64.video

import kotlin.math.abs
import kotlin.math.round

/**
 * Display modes, refresh choice and BFI availability, shared (item 11
 * section 11): Android reads Display.supportedModes, Linux item 3's display
 * seam; both ask here. [update] sets [VideoKey.highRefresh], `refreshHz`,
 * `refreshRate` and `bfiModes`, so Frame pacing Auto, its "on this N Hz
 * screen" line and the BFI row's greyed state behave the same.
 */
object ScreenModes {
    data class Mode(val w: Int, val h: Int, val hz: Float)

    /** The fastest of [rates] that is a whole multiple of 60 Hz (as the game window picks), else [fastest]. */
    fun gameRate(rates: List<Float>, fastest: Float): Float =
        rates.filter { val k = round(it / 60f); k >= 1 && abs(it - 60f * k) < 1f }.maxOrNull() ?: fastest

    /**
     * The mode a game asks for (MainActivity.topRefreshMode): same size as
     * [current], a whole multiple of 60 Hz, fastest; [devHz] (N64_REFRESH)
     * picks the nearest rate at the current size instead. Null when the
     * screen has one mode at its size or none fits: it is left as it is.
     */
    fun topMode(modes: List<Mode>, current: Mode?, devHz: Float? = null): Mode? {
        val same = if (current == null) modes else modes.filter { it.w == current.w && it.h == current.h }
        if (devHz != null) return same.minByOrNull { abs(it.hz - devHz) }
        val fits = same.filter { val k = round(it.hz / 60f); k >= 1 && abs(it.hz - 60f * k) < 1f }
        val top = fits.maxByOrNull { it.hz } ?: return null
        return if (same.size > 1) top else null
    }

    /** What [update] derived, for tests and the log. */
    data class Summary(val highRefresh: Boolean, val refreshHz: Int, val refreshRate: Float, val bfiModes: Boolean)

    /**
     * [modes] at [current]'s size (all of them when current is null);
     * [rates] every rate offered at that size, alternatives included (the
     * Odin 2 Portal lists 60 with 120 as its alternative) — defaults to the
     * modes' own rates. [fastest] the screen's fastest rate when no mode
     * list is known. Frame pacing Auto goes by the rate the game will run
     * at ([gameRate]), not the fastest the panel offers.
     */
    fun summary(modes: List<Mode>, current: Mode?, rates: List<Float>? = null, fastest: Float = 0f): Summary {
        val same = if (current == null) modes else modes.filter { it.w == current.w && it.h == current.h }
        val hz = same.maxOfOrNull { it.hz } ?: fastest
        val allRates = rates ?: same.map { it.hz }.ifEmpty { listOf(hz) }
        val game = gameRate(same.map { it.hz }, hz)
        return Summary(
            highRefresh = game >= 100f,
            refreshHz = if (game > 0f) round(game).toInt() else VideoKey.refreshHz,
            refreshRate = if (hz > 0f) hz else VideoKey.refreshRate,
            bfiModes = allRates.any { VideoKey.bfiRate(it) },
        )
    }

    fun update(modes: List<Mode>, current: Mode?, rates: List<Float>? = null, fastest: Float = 0f): Summary {
        val s = summary(modes, current, rates, fastest)
        VideoKey.bfiModes = s.bfiModes
        VideoKey.highRefresh = s.highRefresh
        if (s.refreshHz > 0) VideoKey.refreshHz = s.refreshHz
        if (s.refreshRate > 0f) VideoKey.refreshRate = s.refreshRate
        return s
    }
}
