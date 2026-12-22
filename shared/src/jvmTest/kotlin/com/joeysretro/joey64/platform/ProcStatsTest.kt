package com.joeysretro.joey64.platform

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Item 13 section 3: the shared /proc/stat + GPU busy readers. */
class ProcStatsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun cpuBusyIsADelta() {
        val stat = File(tmp.root, "stat")
        stat.writeText("cpu  100 0 100 800 0 0 0 0 0 0\ncpu0 1 2 3 4\n")
        val proc = ProcStats(procStat = stat)
        assertNull(proc.cpuBusy()) // first read has no delta
        stat.writeText("cpu  200 0 200 1600 0 0 0 0 0 0\n")
        assertEquals(20, proc.cpuBusy()) // 200 busy of 1000 total
        // No advance: unknown, not 0.
        assertNull(proc.cpuBusy())
    }

    @Test fun cpuBusyMissingFile() {
        assertNull(ProcStats(procStat = File(tmp.root, "nope")).cpuBusy())
    }

    @Test fun gpuPercentFilesInOrder() {
        val kgsl = File(tmp.root, "gpu_busy_percentage").apply { writeText("5 %\n") }
        val mali = File(tmp.root, "gpu_busy").apply { writeText("52\n") }
        assertEquals(5, ProcStats(gpuPercentFiles = listOf(kgsl, mali)).gpuBusy())
        kgsl.writeText("junk")
        assertEquals(52, ProcStats(gpuPercentFiles = listOf(kgsl, mali)).gpuBusy())
        assertNull(ProcStats(gpuPercentFiles = listOf(File(tmp.root, "absent"))).gpuBusy())
    }

    @Test fun gpuDevfreqLoad() {
        val dir = File(tmp.root, "ff9a0000.gpu").apply { mkdirs() }
        File(dir, "load").writeText("52@600000000\n")
        assertEquals(52, ProcStats(gpuDevfreqDirs = listOf(dir)).gpuBusy())
        assertEquals(52, ProcStats.parseDevfreqLoad("52@600000000"))
        assertEquals(7, ProcStats.parseDevfreqLoad("7"))
        assertNull(ProcStats.parseDevfreqLoad("junk"))
        assertNull(ProcStats.parseDevfreqLoad(null))
    }

    @Test fun gpuDevfreqDirsPicksGpuNodes() {
        val root = File(tmp.root, "devfreq").apply { mkdirs() }
        File(root, "ff9a0000.gpu").mkdirs()
        File(root, "dmc").mkdirs()
        File(root, "GPU0").mkdirs()
        assertEquals(
            listOf("GPU0", "ff9a0000.gpu"),
            ProcStats.gpuDevfreqDirs(root).map { it.name },
        )
        assertEquals(emptyList<File>(), ProcStats.gpuDevfreqDirs(File(tmp.root, "absent")))
    }
}
