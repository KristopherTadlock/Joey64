package com.joeysretro.joey64.video

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display

/**
 * Reads the screen's modes into [VideoKey] (Frame pacing's default and BFI
 * follow them), through the shared [ScreenModes] rules (item 11 section 11):
 * the fastest mode at the current size that the game window would pick, not
 * the rate it happens to run at now.
 */
object ScreenRefresh {
    fun update(ctx: Context) {
        val d = ctx.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        val now = d?.mode
        val modes = d?.supportedModes?.map { ScreenModes.Mode(it.physicalWidth, it.physicalHeight, it.refreshRate) }
            ?: emptyList()
        val current = now?.let { ScreenModes.Mode(it.physicalWidth, it.physicalHeight, it.refreshRate) }
        // Every rate the screen offers at this size, alternatives included (the Odin 2 Portal lists 60 with 120 as its alternative).
        val rates = d?.supportedModes
            ?.filter { now == null || (it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight) }
            ?.flatMap { m -> listOf(m.refreshRate) + (if (android.os.Build.VERSION.SDK_INT >= 31) m.alternativeRefreshRates.toList() else emptyList()) }
        ScreenModes.update(modes, current, rates, d?.refreshRate ?: 0f)
    }

    /** Kept for callers/tests: the shared rule. */
    fun gameRate(rates: List<Float>, fastest: Float): Float = ScreenModes.gameRate(rates, fastest)
}
