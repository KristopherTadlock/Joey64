package com.joeysretro.joey64.platform

import com.joeysretro.joey64.onscreen.StatsText
import java.io.File
import java.io.RandomAccessFile

/**
 * Item 13 section 3: the shared kernel-file readers behind the stats
 * overlay. /proc/stat and the GPU busy files are plain files Android reads
 * today (StatsOverlay) and Linux reads the same way, so the reader is
 * shared and each actual only names its GPU sources.
 */
class ProcStats(
    private val procStat: File = File("/proc/stat"),
    /** GPU busy-percent files in preference order ("5 %" or "52"). */
    private val gpuPercentFiles: List<File> = emptyList(),
    /** devfreq nodes (a directory each) whose `load` file reads "NN@FREQ". */
    private val gpuDevfreqDirs: List<File> = emptyList(),
) {
    private var lastCpu: LongArray? = null

    /** CPU busy percent since the previous call; null on the first. */
    @Synchronized
    fun cpuBusy(): Int? {
        val line = try {
            RandomAccessFile(procStat, "r").use { it.readLine() }
        } catch (e: Exception) {
            null
        }
        val cur = StatsText.parseCpuLine(line) ?: return null
        val busy = lastCpu?.let { StatsText.cpuBusy(it, cur) }
        lastCpu = cur
        return busy
    }

    /** GPU busy percent from the first source that reads; null when none does. */
    fun gpuBusy(): Int? {
        for (f in gpuPercentFiles) {
            val v = try {
                if (f.canRead()) StatsText.parsePercent(f.readText()) else null
            } catch (e: Exception) {
                null
            }
            if (v != null) return v
        }
        for (dir in gpuDevfreqDirs) {
            val v = try {
                parseDevfreqLoad(File(dir, "load").readText())
            } catch (e: Exception) {
                null
            }
            if (v != null) return v
        }
        return null
    }

    companion object {
        /** The two files Android reads today (Adreno kgsl; the common Mali path). */
        val ANDROID_GPU_FILES = listOf(
            File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage"),
            File("/sys/kernel/gpu/gpu_busy"),
        )

        /** A devfreq `load` file: "52@600000000" (percent @ Hz) -> 52; a bare percent too. */
        fun parseDevfreqLoad(text: String?): Int? {
            val head = text?.trim()?.substringBefore('@')?.trim() ?: return null
            return head.toIntOrNull()?.coerceIn(0, 100)
        }

        /** devfreq nodes under [root] whose name holds "gpu", in name order. */
        fun gpuDevfreqDirs(root: File = File("/sys/class/devfreq")): List<File> =
            root.listFiles().orEmpty()
                .filter { it.isDirectory && it.name.contains("gpu", ignoreCase = true) }
                .sortedBy { it.name }
    }
}

/** /proc/meminfo's MemTotal and MemAvailable (section 3). */
object MemInfo {
    data class Reading(val totalBytes: Long, val availableBytes: Long) {
        val usedGb: Double get() = (totalBytes - availableBytes) / GB
        val totalGb: Double get() = totalBytes / GB
    }

    private const val GB = 1024.0 * 1024 * 1024

    /** Parse meminfo text; null when either field is missing or unusable. */
    fun parse(text: String): Reading? {
        var totalKb: Long? = null
        var availableKb: Long? = null
        for (line in text.lineSequence()) {
            val parts = line.split(':', limit = 2)
            if (parts.size != 2) continue
            val value = parts[1].trim().removeSuffix("kB").trim().toLongOrNull() ?: continue
            when (parts[0].trim()) {
                "MemTotal" -> totalKb = value
                "MemAvailable" -> availableKb = value
            }
        }
        val total = totalKb ?: return null
        val available = availableKb ?: return null
        if (total <= 0 || available < 0 || available > total) return null
        return Reading(total * 1024, available * 1024)
    }

    fun read(file: File = File("/proc/meminfo")): Reading? =
        try {
            parse(file.readText())
        } catch (e: Exception) {
            null
        }
}
