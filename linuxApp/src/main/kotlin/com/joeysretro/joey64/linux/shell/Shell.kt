package com.joeysretro.joey64.linux.shell

import com.joeysretro.joey64.linux.proof.ProofScript
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The shell thread's loop (design section 4): wait for SDL events, drain
 * Dispatchers.Main, inject input, and present a frame only when something
 * changed (invalidation or an animation awaiting the frame clock). An idle
 * launcher therefore presents zero frames per second (M6). Swap interval 1
 * paces animations at panel refresh; where swap does not block (offscreen
 * host runs) the loop still caps at the refresh interval.
 *
 * The loop is written against small interfaces so FrameLoopTest can drive
 * it with a fake event source and renderer on the host.
 */
interface EventSource {
    /** Block up to [timeoutMs] (-1 forever); return the events that arrived. */
    fun waitEvents(timeoutMs: Int): List<ShellEvent>
}

interface FrameRenderer {
    fun frameWanted(): Boolean
    fun renderFrame()
}

class ShellLoop(
    private val events: EventSource,
    private val renderer: FrameRenderer,
    private val drainMain: () -> Int,
    private val onEvent: (ShellEvent) -> Unit,
    private val script: ProofScript? = null,
    private val onScript: (ProofScript.Injection) -> Unit = {},
    private val shouldStop: () -> Boolean,
    private val maxFrames: Int = 0,
    private val refreshHz: Int = 60,
    private val nanoTime: () -> Long = System::nanoTime,
    private val onFrame: () -> Unit = {},
    /** Milliseconds until the loop must wake anyway (proof timeout), or null. */
    private val wakeInMs: () -> Long? = { null },
) {
    var framesRendered = 0
        private set

    fun run() {
        val minIntervalNs = if (refreshHz > 0) 1_000_000_000L / refreshHz else 0L
        var lastFrameNs = 0L
        while (!shouldStop()) {
            if (maxFrames > 0 && framesRendered >= maxFrames) break
            drainMain()
            script?.poll(nanoTime())?.forEach(onScript)
            if (shouldStop()) break

            if (renderer.frameWanted()) {
                val now = nanoTime()
                val sinceLast = now - lastFrameNs
                if (lastFrameNs != 0L && sinceLast < minIntervalNs) {
                    // Animation-driven frame arriving early: wait out the
                    // interval, still collecting input.
                    val waitMs = ((minIntervalNs - sinceLast) / 1_000_000L).toInt().coerceAtLeast(1)
                    events.waitEvents(waitMs).forEach(onEvent)
                    continue
                }
                renderer.renderFrame()
                framesRendered++
                // From the frame's start: counted from its end, the interval came on top of the drawing and the
                // swap, and an animation ran at about half the panel's rate.
                lastFrameNs = now
                onFrame()
                continue
            }

            // Nothing to draw: block until input, a Main dispatch (wake),
            // or the next scripted action. Delayed coroutines wake us via
            // the dispatcher's SDL user event when they resume on Main.
            val dues = listOfNotNull(script?.nextDueInMs(nanoTime()), wakeInMs())
            val timeout = if (dues.isEmpty()) -1 else dues.min().toInt().coerceAtLeast(0)
            events.waitEvents(timeout).forEach(onEvent)
        }
    }
}

/** The real event source: one JNI call per wake, fixed 16-byte records. */
class SdlEventSource : EventSource {
    private val buffer: ByteBuffer =
        ByteBuffer.allocateDirect(16 * 256).order(ByteOrder.nativeOrder())

    override fun waitEvents(timeoutMs: Int): List<ShellEvent> {
        buffer.clear()
        val count = Sdl.waitEvents(timeoutMs, buffer)
        if (count <= 0) return emptyList()
        val out = ArrayList<ShellEvent>(count)
        for (i in 0 until count) {
            val base = i * 16
            out += ShellEvent(
                kind = buffer.getInt(base),
                code = buffer.getInt(base + 4),
                value = buffer.getInt(base + 8),
                padId = buffer.getInt(base + 12),
            )
        }
        return out
    }
}
