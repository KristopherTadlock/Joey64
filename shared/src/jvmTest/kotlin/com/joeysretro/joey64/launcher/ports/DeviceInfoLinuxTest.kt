package com.joeysretro.joey64.launcher.ports

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DeviceInfoLinuxTest {
    private val logs: File = Files.createTempDirectory("joey64-logs").toFile()
    private val before = DeviceInfoLinux.logsDir

    @AfterTest fun clean() {
        DeviceInfoLinux.logsDir = before
        logs.deleteRecursively()
    }

    /** The recovery card's "from 2 minutes before it closed": the game's own end, not the starts and ends since. */
    @Test fun `the close is the first end after the recovery state`() {
        DeviceInfoLinux.logsDir = { logs }
        assertNull(DeviceInfoLinux.closedAtAfter(0L), "nothing recorded yet")
        // The ends of an RG ARC-D that day and the next.
        File(logs, "exits.json").writeText(
            """[{"pid":5026,"process":"joey64","logName":"a","at":1798351449850,"signal":9,"oom":false},
                {"pid":6756,"process":"joey64","logName":"b","at":1798353143179,"signal":6,"oom":false},
                {"pid":5674,"process":"joey64","logName":"c","at":1798484913473,"exitCode":70,"oom":false},
                {"pid":5775,"process":"joey64","logName":"d","at":1798485026482,"exitCode":143,"oom":false}]""")
        assertEquals(1798353143179L, DeviceInfoLinux.closedAtAfter(1798353030000L))
        assertEquals(1798353143179L, DeviceInfoLinux.closedAtAfter(1798353143179L))
        assertNull(DeviceInfoLinux.closedAtAfter(1798485026483L))
    }
}
