package com.joeysretro.joey64.linux.input

import com.joeysretro.joey64.platform.Pointer
import com.joeysretro.joey64.platform.PointerAction
import com.joeysretro.joey64.platform.PointerEvent

/**
 * Multi-touch protocol B decoding (item 5 design section 8): slots and
 * tracking ids become Android's action sequence with stable pointer ids,
 * positions scaled from the axis ranges through the display transform
 * (panel rotation 0/90/180/270 into logical scene pixels), so a touch
 * lands where the picture is drawn in any rotation. The lid rule runs in
 * the caller, as on Android. Pressure and size are not read.
 */
class TouchDecoder(
    private val xRange: AbsInfo,
    private val yRange: AbsInfo,
    private val panelWidth: Int,
    private val panelHeight: Int,
    private val rotation: Int,
) {
    private class Slot {
        var trackingId: Int = -1
        var pointerId: Int = -1
        var x: Int = 0
        var y: Int = 0
        var down: Boolean = false
        var changedDown: Boolean = false
        var changedUp: Boolean = false
    }

    private val slots = HashMap<Int, Slot>()
    private var currentSlot = 0
    private var nextPointerId = 0
    private val freeIds = ArrayDeque<Int>()

    private fun slot(): Slot = slots.getOrPut(currentSlot) { Slot() }

    /** Feed one raw event; returns pointer events completed by a SYN_REPORT. */
    fun feed(e: RawEvent, device: Int): List<PointerEvent> {
        when {
            e.type == Ev.ABS && e.code == Ev.ABS_MT_SLOT -> currentSlot = e.value
            e.type == Ev.ABS && e.code == Ev.ABS_MT_TRACKING_ID -> {
                val s = slot()
                if (e.value >= 0) {
                    s.trackingId = e.value
                    s.pointerId = if (freeIds.isNotEmpty()) freeIds.removeFirst() else nextPointerId++
                    s.down = true
                    s.changedDown = true
                } else if (s.down) {
                    s.changedUp = true
                }
            }
            e.type == Ev.ABS && e.code == Ev.ABS_MT_POSITION_X -> slot().x = e.value
            e.type == Ev.ABS && e.code == Ev.ABS_MT_POSITION_Y -> slot().y = e.value
            e.type == Ev.SYN && e.code == Ev.SYN_REPORT -> return report(e.timeMs, device)
            e.type == Ev.SYN && e.code == Ev.SYN_DROPPED -> return cancel(e.timeMs, device)
        }
        return emptyList()
    }

    private fun pointers(): List<Pointer> = slots.values
        .filter { it.down || it.changedUp }
        .sortedBy { it.pointerId }
        .map { Pointer(it.pointerId, logicalX(it), logicalY(it)) }

    private fun report(time: Long, device: Int): List<PointerEvent> {
        val downs = slots.values.filter { it.changedDown }
        val ups = slots.values.filter { it.changedUp }
        val activeBefore = slots.values.count { it.down && !it.changedDown }
        val out = ArrayList<PointerEvent>()
        // Android's order within a batch: downs, moves, ups.
        for (s in downs.sortedBy { it.pointerId }) {
            val pts = pointers()
            val action = if (activeBefore == 0 && out.none { it.action == PointerAction.DOWN || it.action == PointerAction.POINTER_DOWN })
                PointerAction.DOWN else PointerAction.POINTER_DOWN
            out += PointerEvent(action, pts.indexOfFirst { it.id == s.pointerId }.coerceAtLeast(0), pts, time, device)
        }
        if (downs.isEmpty() && ups.isEmpty() && slots.values.any { it.down }) {
            out += PointerEvent(PointerAction.MOVE, 0, pointers(), time, device)
        }
        for (s in ups.sortedBy { it.pointerId }) {
            val pts = pointers()
            val remaining = slots.values.count { it.down && !it.changedUp }
            val action = if (remaining == 0) PointerAction.UP else PointerAction.POINTER_UP
            out += PointerEvent(action, pts.indexOfFirst { it.id == s.pointerId }.coerceAtLeast(0), pts, time, device)
            s.down = false
            s.trackingId = -1
            if (s.pointerId >= 0) freeIds.addLast(s.pointerId)
            s.pointerId = -1
        }
        for (s in slots.values) {
            s.changedDown = false
            s.changedUp = false
        }
        return out
    }

    /** SYN_DROPPED or device loss: cancel the gesture, forget every pointer. */
    fun cancel(time: Long, device: Int): List<PointerEvent> {
        val pts = pointers()
        for (s in slots.values) {
            s.down = false
            s.trackingId = -1
            s.pointerId = -1
            s.changedDown = false
            s.changedUp = false
        }
        freeIds.clear()
        nextPointerId = 0
        return if (pts.isEmpty()) emptyList()
        else listOf(PointerEvent(PointerAction.CANCEL, 0, pts, time, device))
    }

    private fun normalized(raw: Int, range: AbsInfo): Float {
        val span = (range.max - range.min).coerceAtLeast(1)
        return ((raw - range.min).toFloat() / span).coerceIn(0f, 1f)
    }

    /**
     * The kernel already turned this digitizer's axes (the device tree's touchscreen-* properties): on a panel
     * turned a quarter its long side then lies across the panel's, and it reports the picture, not the panel.
     * The RG ARC-D's reports 640x480 on a 480x640 panel in Thimsy's kernel, 480x640 in ROCKNIX's.
     */
    private val reportsPicture: Boolean = run {
        val spanX = xRange.max - xRange.min
        val spanY = yRange.max - yRange.min
        (rotation == 90 || rotation == 270) && spanX != spanY && panelWidth != panelHeight &&
            (spanX > spanY) != (panelWidth > panelHeight)
    }

    // Panel-normalized (u right, v down) to logical pixels, inverting the
    // shell's rotation of the logical image into the panel (shell_jni.c).
    private fun logical(s: Slot): Pair<Float, Float> {
        val u = normalized(s.x, xRange)
        val v = normalized(s.y, yRange)
        val logicalW = if (rotation == 90 || rotation == 270) panelHeight else panelWidth
        val logicalH = if (rotation == 90 || rotation == 270) panelWidth else panelHeight
        val (lu, lv) = if (reportsPicture) u to v else when (rotation) {
            90 -> (1f - v) to u
            180 -> (1f - u) to (1f - v)
            270 -> v to (1f - u)
            else -> u to v
        }
        return lu * logicalW to lv * logicalH
    }

    private fun logicalX(s: Slot) = logical(s).first
    private fun logicalY(s: Slot) = logical(s).second
}
