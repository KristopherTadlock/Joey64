package com.joeysretro.joey64.linux.shell

import java.io.File
import kotlin.math.ceil

/**
 * Per-frame timings, RSS samples and the report lines (design sections 8
 * and 10). The report is plain `KEY value` lines so device runs can be
 * pasted into docs/linux/measurements/01-shell-proof.md and host runs
 * diffed. Sampling reads /proc/self/smaps_rollup; on a host without it
 * the fields are -1 rather than an error.
 */
class FrameStats(private val mode: String) {
    // The last KEPT frames: a library left open for hours adds nothing to them.
    private val frameMs = ArrayDeque<Double>(KEPT)
    private val swapMs = ArrayDeque<Double>(KEPT)
    var framesPresented = 0
        private set
    var firstFrameNs = 0L
        private set
    var interactiveNs = 0L
        private set
    private val samples = mutableListOf<Pair<String, Rss>>()
    private var lastSampleNs = 0L

    /** Sample RSS at a named milestone (first frame, interactive, end). */
    fun sampleMilestone(name: String) {
        samples += name to sampleRss()
    }

    /**
     * Sample RSS once a second during measured runs (design section 8), and only then: the kernel walks the whole
     * address space for it, on the thread that draws.
     */
    fun samplePeriodic(nowNs: Long) {
        if (nowNs - lastSampleNs >= 1_000_000_000L) {
            lastSampleNs = nowNs
            samples += "t${samples.size}" to sampleRss()
        }
    }

    fun recordFrame(frameTimeMs: Double, swapTimeMs: Double, nowNs: Long) {
        if (framesPresented == 0) firstFrameNs = nowNs
        framesPresented++
        if (frameMs.size == KEPT) { frameMs.removeFirst(); swapMs.removeFirst() }
        frameMs += frameTimeMs
        swapMs += swapTimeMs
    }

    fun markInteractive(nowNs: Long) {
        if (interactiveNs == 0L) interactiveNs = nowNs
    }

    data class Rss(val rssKb: Long, val pssKb: Long, val anonKb: Long, val fileKb: Long)

    fun sampleRss(): Rss {
        var rss = -1L; var pss = -1L; var anon = -1L; var file = -1L
        runCatching {
            File("/proc/self/smaps_rollup").forEachLine { line ->
                val parts = line.split(Regex("\\s+"))
                if (parts.size >= 2) {
                    val kb = parts[1].toLongOrNull() ?: return@forEachLine
                    when (parts[0]) {
                        "Rss:" -> rss = kb
                        "Pss:" -> pss = kb
                        "Anonymous:" -> anon = kb
                        "Pss_File:" -> file = kb
                    }
                }
            }
        }
        return Rss(rss, pss, anon, file)
    }

    private fun percentile(values: Collection<Double>, p: Double): Double {
        if (values.isEmpty()) return -1.0
        val sorted = values.sorted()
        val index = ceil(p / 100.0 * sorted.size).toInt().coerceIn(1, sorted.size) - 1
        return sorted[index]
    }

    /**
     * Report lines. [t0Ns] is JOEY64_T0 (the supervisor's start, or the
     * press that asked for this mode) in the same monotonic clock as
     * System.nanoTime on Linux; 0 when unknown.
     */
    fun reportLines(t0Ns: Long, renderMode: String, extra: Map<String, String> = emptyMap()): List<String> {
        val rss = sampleRss()
        val rt = Runtime.getRuntime()
        val lines = mutableListOf(
            "MODE $mode",
            "RENDER $renderMode",
            "FRAMES $framesPresented",
            "FRAME_MS median=%.2f p95=%.2f max=%.2f".format(
                percentile(frameMs, 50.0), percentile(frameMs, 95.0), frameMs.maxOrNull() ?: -1.0),
            "SWAP_MS median=%.2f p95=%.2f".format(percentile(swapMs, 50.0), percentile(swapMs, 95.0)),
            "RSS_KB ${rss.rssKb} PSS_KB ${rss.pssKb} ANON_KB ${rss.anonKb} FILE_KB ${rss.fileKb}",
            "HEAP_USED_KB ${(rt.totalMemory() - rt.freeMemory()) / 1024} HEAP_MAX_KB ${rt.maxMemory() / 1024}",
        )
        // Heap / metaspace / code split (design section 8), so tuning
        // targets the right part of RSS.
        for (pool in java.lang.management.ManagementFactory.getMemoryPoolMXBeans()) {
            val used = pool.usage?.used ?: continue
            lines += "POOL_KB ${pool.name.replace(' ', '_')} ${used / 1024}"
        }
        if (t0Ns > 0 && firstFrameNs > 0) {
            lines += "FIRST_FRAME_MS %.1f".format((firstFrameNs - t0Ns) / 1e6)
        }
        if (t0Ns > 0 && interactiveNs > 0) {
            lines += "INTERACTIVE_MS %.1f".format((interactiveNs - t0Ns) / 1e6)
        }
        for ((name, sample) in samples) {
            lines += "RSS_SAMPLE $name rssKb=${sample.rssKb} pssKb=${sample.pssKb} " +
                "anonKb=${sample.anonKb} fileKb=${sample.fileKb}"
        }
        for ((k, v) in extra) lines += "$k $v"
        return lines
    }

    companion object {
        /** Frames the report's times are taken from; a measured run is shorter. */
        const val KEPT = 4096
    }

    fun writeReport(file: File, t0Ns: Long, renderMode: String, extra: Map<String, String> = emptyMap()) {
        file.parentFile?.mkdirs()
        file.appendText(reportLines(t0Ns, renderMode, extra).joinToString("\n") + "\n")
    }
}
