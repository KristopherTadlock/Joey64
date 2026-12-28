package com.joeysretro.joey64.linux.shell

import kotlin.test.Test
import kotlin.test.assertTrue

class FrameStatsTest {
    @Test fun `every frame is counted, and the times are the last ones`() {
        val stats = FrameStats("launcher")
        stats.recordFrame(900.0, 90.0, 1L)
        repeat(FrameStats.KEPT) { stats.recordFrame(10.0, 1.0, it + 2L) }
        val lines = stats.reportLines(0L, "gl")
        assertTrue("FRAMES ${FrameStats.KEPT + 1}" in lines, "$lines")
        val times = lines.single { it.startsWith("FRAME_MS") }
        assertTrue(Regex("max=10[.,]00").containsMatchIn(times), times)
    }
}
