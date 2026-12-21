package com.joeysretro.joey64.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Item 13 section 3: /proc/meminfo parsing. */
class MemInfoTest {
    @Test fun parsesTotalAndAvailable() {
        val r = MemInfo.parse(
            """
            MemTotal:        4194304 kB
            MemFree:          524288 kB
            MemAvailable:    2097152 kB
            """.trimIndent(),
        )!!
        assertEquals(4.0, r.totalGb, 0.001)
        assertEquals(2.0, r.usedGb, 0.001)
    }

    @Test fun missingOrInvalidIsNull() {
        assertNull(MemInfo.parse("MemTotal: 4194304 kB\n"))
        assertNull(MemInfo.parse("MemAvailable: 2097152 kB\n"))
        assertNull(MemInfo.parse(""))
        assertNull(MemInfo.parse("MemTotal: 0 kB\nMemAvailable: 0 kB\n"))
        assertNull(MemInfo.parse("MemTotal: 100 kB\nMemAvailable: 200 kB\n"))
        assertNull(MemInfo.parse("MemTotal: junk kB\nMemAvailable: 1 kB\n"))
    }
}
