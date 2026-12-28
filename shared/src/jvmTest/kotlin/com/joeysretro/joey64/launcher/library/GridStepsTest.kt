package com.joeysretro.joey64.launcher.library

import com.joeysretro.joey64.launcher.library.GridSteps.Companion.LEAVE
import com.joeysretro.joey64.launcher.library.GridSteps.Companion.STAY
import com.joeysretro.joey64.platform.PadKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Ten games in rows of four: 0-3, 4-7, 8-9. */
class GridStepsTest {
    private fun settled(from: Int, up: Boolean) =
        GridSteps.next(from, going = -1, landing = false, first = true, up = up, cols = 4, size = 10)
    private fun landing(from: Int, going: Int, up: Boolean, first: Boolean = true) =
        GridSteps.next(from, going, landing = true, first = first, up = up, cols = 4, size = 10)

    @Test fun `a row up or down in the same column`() {
        assertEquals(5, settled(1, up = false))
        assertEquals(1, settled(5, up = true))
    }

    @Test fun `the edges of the list`() {
        assertEquals(LEAVE, settled(3, up = true), "above the top row is the filter chip")
        assertEquals(9, settled(7, up = false), "nothing under it: the last game")
        assertEquals(STAY, settled(8, up = false))
        assertEquals(STAY, settled(9, up = false))
    }

    @Test fun `a press while the last one lands counts from where that one goes`() {
        assertEquals(8, landing(from = 0, going = 4, up = false))
        assertEquals(0, landing(from = 0, going = 4, up = true), "and back")
    }

    @Test fun `a held key waits for the picture`() {
        assertEquals(STAY, landing(from = 0, going = 4, up = false, first = false))
        assertEquals(4, GridSteps.next(0, going = -1, landing = false, first = false, up = false, cols = 4, size = 10))
    }

    @Test fun `two repeats before a picture move one row, presses move each`() {
        val s = GridSteps()
        fun next(from: Int, first: Boolean) =
            GridSteps.next(from, going = -1, landing = false, first = first, up = false, cols = 4, size = 20, unseen = s.unseen)
        assertEquals(4, next(0, first = false))
        assertTrue(s.moved(), "the first move asks for the next picture")
        assertEquals(STAY, next(4, first = false))
        assertEquals(8, next(4, first = true), "a press counts all the same")
        assertFalse(s.moved(), "and that picture is asked for already")
        assertEquals(STAY, next(8, first = false))
        s.seen()
        assertEquals(12, next(8, first = false))
        assertTrue(s.moved())
    }

    @Test fun `at the edge a press while landing asks for the same place again`() {
        assertEquals(1, landing(from = 5, going = 1, up = true))
        assertEquals(9, landing(from = 5, going = 9, up = false))
        assertEquals(LEAVE, landing(from = 1, going = 2, up = true), "in the top row Up leaves")
    }

    @Test fun `a target that left the list holds nothing up`() {
        assertEquals(9, landing(from = 5, going = -1, up = false))
        assertEquals(1, landing(from = 5, going = -1, up = true, first = false))
    }

    @Test fun `a press and what repeats after it`() {
        val s = GridSteps()
        assertTrue(s.press(PadKey.DPAD_DOWN))
        assertFalse(s.press(PadKey.DPAD_DOWN))
        s.release(PadKey.DPAD_DOWN)
        assertTrue(s.press(PadKey.DPAD_DOWN))
        assertTrue(s.press(PadKey.DPAD_UP))
        s.release(PadKey.DPAD_DOWN)
        assertFalse(s.press(PadKey.DPAD_UP))
    }

    @Test fun `focus in either order of the two events`() {
        val s = GridSteps()
        s.focus(1, true)
        s.focus(2, true); s.focus(1, false)
        assertEquals(2L, s.focused)
        s.focus(2, false); s.focus(3, true)
        assertEquals(3L, s.focused)
        s.focus(3, false)
        assertNull(s.focused)
    }
}
