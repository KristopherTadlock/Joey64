package com.joeysretro.joey64.linux.shell

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FrameLogTest {
    private val lines = mutableListOf<String>()
    private var wall = 1_700_000_000_000L
    private var gc = 0L to 0L
    private val log = FrameLog(33.0, wallMs = { wall }, collections = { gc }) { lines += it }

    /** A picture at [atMs] that takes [scene] + [draw] + [swap] ms. */
    private fun frame(atMs: Long, scene: Long, draw: Long = 0, swap: Long = 0) {
        wall += scene + draw + swap
        val start = atMs * 1_000_000
        log.frame(start, scene * 1_000_000, swap * 1_000_000, start + (scene + draw + swap) * 1_000_000)
    }

    @Test fun `a second is one line`() {
        frame(0, 10, 4, 2)
        frame(500, 12, 4, 2)
        assertEquals(emptyList<String>(), lines)
        gc = 2L to 30L
        frame(1_000, 10)
        assertEquals(listOf("2 pictures, median 18.0 max 18.0 ms; mean scene 11.0 draw 4.0 swap 2.0; slow 0; no key; 2 collections 30 ms"), lines)
        log.flush()
        assertEquals(2, lines.size)
        log.flush()
        assertEquals(2, lines.size, "nothing new, nothing said")
    }

    @Test fun `a slow picture says what it went to and how long the key waited`() {
        log.key(wall)
        wall += 15 // it waited behind the picture before
        frame(0, 40, 5, 1)
        assertEquals(listOf("slow picture 46.0 ms: scene 40.0 draw 5.0 swap 1.0, a key waited 61.0 ms"), lines)
        log.flush()
        assertTrue("1 keys, wait median 61.0 max 61.0 ms" in lines.last(), lines.last())
    }

    @Test fun `a key that shows nothing is not the next picture's`() {
        log.key(wall)
        log.idle()
        wall += 5_000
        frame(0, 10)
        log.flush()
        assertTrue("no key" in lines.last(), lines.last())
    }

    @Test fun `a time of another clock is no key`() {
        log.key(123_456)
        frame(0, 10)
        log.flush()
        assertTrue("no key" in lines.last(), lines.last())
    }

    @Test fun `off unless asked for`() {
        assertNull(FrameLog.slowMs(null))
        assertNull(FrameLog.slowMs(""))
        assertNull(FrameLog.slowMs("0"))
        assertEquals(33.0, FrameLog.slowMs("1"))
        assertEquals(20.0, FrameLog.slowMs("20"))
        assertNull(FrameLog.slowMs("yes"))
    }
}
