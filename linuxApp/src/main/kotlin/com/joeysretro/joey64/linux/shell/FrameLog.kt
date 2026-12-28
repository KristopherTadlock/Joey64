package com.joeysretro.joey64.linux.shell

import java.lang.management.ManagementFactory
import java.util.Locale

/**
 * JOEY64_FRAMELOG=1 (or a number of ms, for what counts as slow; else [SLOW_MS]): how the menus run on a device, in the
 * program's own log. Off without it: [on] is null and nothing here is made.
 *
 * A line for each second with pictures in it: how many, their time (median and longest), what it went to, how long keys
 * waited for the picture that shows them, and the garbage collections. A line for each slow picture. "scene" is Compose
 * and the recording of its drawing, "draw" is Skia's own work and the picture's turn (over a game: the raster, the
 * comparison and the hand-over), "swap" the wait for the panel. A key's wait counts from the kernel's own time for it to
 * the end of the first picture after it. Shell thread only.
 */
class FrameLog(
    private val slowMs: Double,
    private val wallMs: () -> Long = System::currentTimeMillis,
    /** Garbage collections so far, and the ms they took. */
    private val collections: () -> Pair<Long, Long> = ::collectionsSoFar,
    private val out: (String) -> Unit,
) {
    private val total = ArrayList<Double>()
    private var scene = 0.0
    private var draw = 0.0
    private var swap = 0.0
    private val waits = ArrayList<Double>()
    private var startedNs = 0L
    private var oldestKeyMs = 0L
    private var collected = collections()

    /** A key went down at [eventMs], the kernel's time for it (evdev stamps the wall clock). */
    fun key(eventMs: Long) {
        // The repeats' and the test script's times are another clock's.
        if (oldestKeyMs == 0L && wallMs() - eventMs in 0L..60_000L) oldestKeyMs = eventMs
    }

    /** Nothing to draw: the keys so far changed nothing that shows. */
    fun idle() { oldestKeyMs = 0L }

    /** A picture, from [startNs] to [endNs], [sceneNs] of it in the scene and [swapNs] in the swap. */
    fun frame(startNs: Long, sceneNs: Long, swapNs: Long, endNs: Long) {
        if (total.isNotEmpty() && startNs - startedNs >= 1_000_000_000L) flush()
        if (total.isEmpty()) startedNs = startNs
        val ms = (endNs - startNs) / 1e6
        val rest = ms - (sceneNs + swapNs) / 1e6
        total += ms
        scene += sceneNs / 1e6
        draw += rest
        swap += swapNs / 1e6
        val wait = if (oldestKeyMs == 0L) null else (wallMs() - oldestKeyMs).toDouble()
        oldestKeyMs = 0L
        if (wait != null) waits += wait
        if (ms >= slowMs) out("slow picture ${f(ms)} ms: scene ${f(sceneNs / 1e6)} draw ${f(rest)} swap ${f(swapNs / 1e6)}" +
            (wait?.let { ", a key waited ${f(it)} ms" } ?: ""))
    }

    /** Something else that took the thread's time. */
    fun took(what: String, ns: Long) = out("$what took ${f(ns / 1e6)} ms")

    /** The second so far, if it has pictures. */
    fun flush() {
        if (total.isEmpty()) return
        val n = total.size
        val now = collections()
        out("$n pictures, median ${f(median(total))} max ${f(total.max())} ms; mean scene ${f(scene / n)} draw ${f(draw / n)} " +
            "swap ${f(swap / n)}; slow ${total.count { it >= slowMs }}; " +
            (if (waits.isEmpty()) "no key" else "${waits.size} keys, wait median ${f(median(waits))} max ${f(waits.max())} ms") +
            "; ${now.first - collected.first} collections ${now.second - collected.second} ms")
        collected = now
        total.clear(); waits.clear()
        scene = 0.0; draw = 0.0; swap = 0.0
    }

    private fun median(of: List<Double>) = of.sorted()[of.size / 2]
    private fun f(ms: Double) = String.format(Locale.ROOT, "%.1f", ms)

    companion object {
        /** Two pictures of a 60 Hz panel. */
        const val SLOW_MS = 33.0

        /** The threshold [setting] asks for; null: no log. */
        fun slowMs(setting: String?): Double? = when {
            setting.isNullOrBlank() || setting == "0" -> null
            setting == "1" -> SLOW_MS
            else -> setting.toDoubleOrNull()?.takeIf { it > 0 }
        }

        val on: FrameLog? by lazy(LazyThreadSafetyMode.NONE) {
            slowMs(System.getenv("JOEY64_FRAMELOG"))?.let { slow -> FrameLog(slow) { println("joey64: frames: $it") } }
        }
    }
}

private fun collectionsSoFar(): Pair<Long, Long> {
    val all = ManagementFactory.getGarbageCollectorMXBeans()
    return all.sumOf { it.collectionCount.coerceAtLeast(0) } to all.sumOf { it.collectionTime.coerceAtLeast(0) }
}
