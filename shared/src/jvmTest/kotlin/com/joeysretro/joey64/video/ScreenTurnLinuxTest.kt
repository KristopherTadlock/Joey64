package com.joeysretro.joey64.video

import org.junit.Assert.assertEquals
import org.junit.Test

/** Item 11 section 12: shared Turn values and Linux's rotation mapping. */
class ScreenTurnLinuxTest {
    @Test fun turns() {
        assertEquals(ScreenTurn.Turn.PORTRAIT, ScreenTurn.of("portrait"))
        assertEquals(ScreenTurn.Turn.FREE, ScreenTurn.of("auto"))
        assertEquals(ScreenTurn.Turn.LANDSCAPE, ScreenTurn.of("landscape"))
    }

    @Test fun linuxRotation() {
        assertEquals(0, ScreenTurn.linuxRotation(ScreenTurn.Turn.LANDSCAPE))
        assertEquals(0, ScreenTurn.linuxRotation(ScreenTurn.Turn.FREE))
        assertEquals(0, ScreenTurn.linuxRotation(ScreenTurn.Turn.UNSPECIFIED))
        assertEquals(ScreenTurn.PORTRAIT_DEGREES,
            ScreenTurn.linuxRotation(ScreenTurn.Turn.PORTRAIT))
    }

    @Test fun libraryAndGameRules() {
        assertEquals(ScreenTurn.Turn.UNSPECIFIED, ScreenTurn.library(emptyMap()))
        val both = mapOf(VideoKey.Orientation to "portrait", VideoKey.OrientationUse to "both")
        assertEquals(ScreenTurn.Turn.PORTRAIT, ScreenTurn.library(both))
        assertEquals(ScreenTurn.Turn.PORTRAIT, ScreenTurn.game(both, null))
        assertEquals(ScreenTurn.Turn.LANDSCAPE,
            ScreenTurn.game(both, mapOf(VideoKey.Orientation to "landscape")))
    }
}
