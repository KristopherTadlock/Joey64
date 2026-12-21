package com.joeysretro.joey64.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 11 section 11: shared display-mode rules. */
class ScreenModesTest {
    private fun modes(vararg hz: Float) = hz.map { ScreenModes.Mode(640, 480, it) }

    @Test fun oneModePanelLeftAlone() {
        assertNull(ScreenModes.topMode(modes(60f), modes(60f).first()))
        val s = ScreenModes.summary(modes(60f), modes(60f).first())
        assertEquals(60, s.refreshHz)
        assertFalse(s.highRefresh)
        assertFalse(s.bfiModes)
    }

    @Test fun topModeIsFastestWholeMultipleOf60() {
        val m = modes(60f, 90f, 120f, 144f)
        assertEquals(120f, ScreenModes.topMode(m, m.first())!!.hz)
    }

    @Test fun devHzPicksNearest() {
        val m = modes(60f, 120f, 144f)
        assertEquals(144f, ScreenModes.topMode(m, m.first(), devHz = 144f)!!.hz)
    }

    @Test fun gameRate120() {
        val s = ScreenModes.summary(modes(60f, 120f), modes(60f, 120f).first())
        assertEquals(120, s.refreshHz)
        assertTrue(s.highRefresh)
        assertTrue(s.bfiModes)
    }

    @Test fun rate144GameRateFallsBackToFastest() {
        // 144 is no whole multiple of 60: the fastest whole multiple wins.
        assertEquals(60f, ScreenModes.gameRate(listOf(60f, 144f), 144f))
        assertEquals(144f, ScreenModes.gameRate(listOf(144f), 144f))
        assertEquals(120f, ScreenModes.gameRate(listOf(60f, 120f, 144f), 144f))
    }

    @Test fun updateSetsVideoKey() {
        val s = ScreenModes.update(modes(60f, 120f), modes(60f, 120f)[1])
        assertTrue(VideoKey.highRefresh)
        assertEquals(120, VideoKey.refreshHz)
        assertTrue(VideoKey.bfiModes)
        // Restore the 60 Hz defaults other tests assume.
        ScreenModes.update(modes(60f), modes(60f).first())
        assertEquals(s.refreshHz, 120)
    }
}
