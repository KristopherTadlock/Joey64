package com.joeysretro.joey64.linux.input

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.controls.ConnectedPads
import com.joeysretro.joey64.controls.NewPads
import com.joeysretro.joey64.controls.PadClass
import com.joeysretro.joey64.controls.PadInfo
import com.joeysretro.joey64.platform.AxisValues
import com.joeysretro.joey64.platform.PadAxis
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PadMotionEvent
import com.joeysretro.joey64.platform.PointerAction
import com.joeysretro.joey64.platform.PointerEvent
import com.joeysretro.joey64.platform.Scheduler

/**
 * The Linux device registry (item 5 design sections 2, 3 and 7): nodes are
 * classified, nodes of one physical device merged, identity assigned,
 * announcements settled for 400 ms (removals immediate), kernel events
 * translated into Android codes through AOSP's key layouts plus the
 * gamepad.rst axis rule. Fed by the native reader thread through the shell
 * queue; all calls here are on the shell thread.
 */
class EvdevDevices(
    private val scheduler: Scheduler,
    private val display: () -> Triple<Int, Int, Int>, // panel width, height, rotation
    val connected: ConnectedPads = ConnectedPads(),
    private val listener: Listener,
) {
    interface Listener {
        fun added(info: PadInfo) {}
        fun removed(info: PadInfo) {}
        fun changed(info: PadInfo) {}
        fun key(e: PadKeyEvent) {}
        fun motion(e: PadMotionEvent) {}
        fun pointer(e: PointerEvent) {}
        /** Volume/power/home/sleep keys: delivered, item 13 acts on them. */
        fun systemKey(e: PadKeyEvent) {}
        /** EV_SW switches (lid): item 13 turns them into ScreenOff/ScreenOn. */
        fun switch(device: Int, code: Int, value: Int) {}
    }

    private class Node(val caps: NodeCaps) {
        val cls: PadClass = classify(caps)
        var layout: KeyLayout = KeyLayouts.generic
        var rstAxes: Boolean = false
    }

    private class Device(val id: Int, val groupKey: String) {
        val nodes = LinkedHashMap<String, Node>()
        var info: PadInfo? = null
        var identity: String = ""
        var announced: Boolean = false
        var settle: Scheduler.Handle? = null
        val rawAxes = HashMap<Int, Int>() // kernel axis -> raw value, merged nodes
        var lastAxes: Map<Int, Float> = emptyMap()
        val downSince = HashMap<Pair<String, Int>, Long>() // (node path, Android code) -> downTime
        var lastTimeMs = 0L
        var touch: TouchDecoder? = null
    }

    private val devices = LinkedHashMap<String, Device>()
    private val nodeDevice = HashMap<String, Device>()
    private var nextId = 1

    fun deviceById(id: Int): PadInfo? = devices.values.firstOrNull { it.id == id }?.info
    fun allDevices(): List<PadInfo> = devices.values.mapNotNull { it.info }

    /** Node paths of a device (for rumble's fd lookup by path). */
    fun nodePaths(id: Int): List<String> =
        devices.values.firstOrNull { it.id == id }?.nodes?.keys?.toList() ?: emptyList()

    fun hasRumble(id: Int): Boolean =
        devices.values.firstOrNull { it.id == id }?.nodes?.values?.any { Ev.FF_RUMBLE in it.caps.ff } == true

    private fun groupKey(caps: NodeCaps): String =
        if (caps.parent.isNotEmpty()) {
            "p:${caps.parent}:${caps.bus}:${caps.vendor}:${caps.product}:${caps.version}:${caps.uniq}"
        } else {
            "n:${caps.path}"
        }

    fun nodeAdded(caps: NodeCaps) {
        if (caps.path in nodeDevice) return
        val key = groupKey(caps)
        val device = devices.getOrPut(key) { Device(nextId++, key) }
        val node = Node(caps)
        device.nodes[caps.path] = node
        nodeDevice[caps.path] = device
        refresh(device)
        if (device.announced) {
            announceChanged(device)
        } else if (device.settle == null) {
            device.settle = scheduler.postDelayed(NewPads.SETTLE_MS) {
                device.settle = null
                if (device.nodes.isNotEmpty() && !device.announced) announce(device)
            }
        }
    }

    /** What was connected at the start is announced: who asks for a controller now is told the truth. */
    var isListed = false
        private set

    /**
     * Every node there was at the start is in ([InputAction.Listed]). The settle is for one that is being plugged in, whose
     * nodes come one after the other; these were all there, so they are announced at once and in their order.
     * (RG ARC-D 2026-12-26: the start kept this thread busy for seconds, the settle ran only after it, and a game took its
     * own built-in controls for a controller that isn't connected.)
     */
    fun listed() {
        for (device in devices.values.toList()) {
            device.settle?.cancel()
            device.settle = null
            if (!device.announced) announce(device)
        }
        isListed = true
    }

    fun nodeRemoved(path: String) {
        val device = nodeDevice.remove(path) ?: return
        val node = device.nodes.remove(path)
        if (device.nodes.isEmpty()) {
            device.settle?.cancel()
            device.settle = null
            devices.remove(device.groupKey)
            // Held keys cancel, touch cancels, as a disconnect should.
            val now = device.lastTimeMs
            for ((key, downTime) in device.downSince) {
                val code = key.second
                listener.key(PadKeyEvent(device.id, code, down = false, downTime = downTime,
                    time = now, canceled = true, fromPad = device.info?.pad == true))
            }
            device.downSince.clear()
            device.touch?.cancel(now, device.id)?.forEach { listener.pointer(it) }
            if (device.announced) {
                device.info?.let {
                    connected.remove(it.id)
                    listener.removed(it)
                    JLog.i(TAG, "input removed: ${describe(it)}")
                }
            }
        } else {
            val now = device.lastTimeMs
            // A node leaving a merged device cancels only its own held
            // keys/touch and forgets only its own axes.
            val goneKeys = device.downSince.keys.filter { it.first == path }
            for (key in goneKeys) {
                val downTime = device.downSince.remove(key) ?: now
                listener.key(PadKeyEvent(device.id, key.second, down = false, downTime = downTime,
                    time = now, canceled = true, fromPad = device.info?.pad == true))
            }
            if (node?.cls == PadClass.TOUCHSCREEN) {
                device.touch?.cancel(now, device.id)?.forEach { listener.pointer(it) }
                device.touch = null
            }
            if (node != null) {
                val remainingAxes = device.nodes.values.flatMap { it.caps.abs.keys }.toSet()
                for (axis in node.caps.abs.keys) if (axis !in remainingAxes) device.rawAxes.remove(axis)
            }
            refresh(device)
            if (device.info?.pad == true) {
                val axes = translateAxes(device)
                if (axes != device.lastAxes) {
                    device.lastAxes = axes
                    listener.motion(PadMotionEvent(device.id, AxisValues(axes), now, fromPad = true))
                }
            }
            if (device.announced) announceChanged(device)
        }
    }

    private fun announce(device: Device) {
        val info = device.info ?: return
        device.announced = true
        connected.upsert(info)
        listener.added(info)
        JLog.i(TAG, "input added: ${describe(info)}")
    }

    private fun announceChanged(device: Device) {
        val info = device.info ?: return
        connected.upsert(info)
        listener.changed(info)
        JLog.i(TAG, "input changed: ${describe(info)}")
    }

    private fun describe(info: PadInfo): String =
        "'${info.name}' identity=${info.identity} bus=${info.bus} " +
            "%04x:%04x version=${info.version} class=${info.deviceClass} external=${info.external}"
                .format(info.vendor, info.product)

    /** Rebuild a device's PadInfo and per-node layouts from its nodes. */
    private fun refresh(device: Device) {
        val nodes = device.nodes.values.toList()
        if (nodes.isEmpty()) return
        // The pad node names the device; else the first node's name.
        val primary = nodes.firstOrNull { it.cls == PadClass.PAD } ?: nodes.first()
        val caps = primary.caps
        val cls = when {
            nodes.any { it.cls == PadClass.PAD } -> PadClass.PAD
            nodes.any { it.cls == PadClass.TOUCHSCREEN } -> PadClass.TOUCHSCREEN
            nodes.any { it.cls == PadClass.KEYBOARD } -> PadClass.KEYBOARD
            nodes.any { it.cls == PadClass.SYSTEM_KEYS } -> PadClass.SYSTEM_KEYS
            nodes.any { it.cls == PadClass.MOUSE } -> PadClass.MOUSE
            else -> PadClass.OTHER
        }
        for (node in nodes) {
            node.layout = if (node.cls == PadClass.KEYBOARD) KeyLayouts.generic
                else KeyLayouts.forDevice(node.caps.vendor, node.caps.product, node.caps.version)
            // The gamepad.rst axis rule: gamepad buttons + both RX/RY and no
            // vendor file -> right stick Z/RZ, triggers LTRIGGER/RTRIGGER.
            node.rstAxes = node.cls == PadClass.PAD &&
                node.caps.keys.any { it in 0x130..0x13e } &&
                Ev.ABS_RX in node.caps.abs && Ev.ABS_RY in node.caps.abs &&
                !KeyLayouts.hasVendorLayout(node.caps.vendor, node.caps.product, node.caps.version)
        }
        if (!device.announced) {
            // Nodes can arrive keyboard-first; identity follows the pad
            // node once it joins, then stays fixed after announcement.
            val base = Identity.base(caps.bus, caps.vendor, caps.product, caps.version, caps.name, caps.uniq)
            device.identity = assignIdentity(base, device)
        }
        val keyCodes = HashSet<Int>()
        val androidAxes = HashSet<Int>()
        for (node in nodes) {
            for (scan in node.caps.keys) node.layout.keys[scan]?.let { keyCodes += it }
            for ((scan, _) in node.caps.abs) axisMapFor(node, scan)?.let { m ->
                if (m.splitAt >= 0) {
                    androidAxes += m.splitHigh
                    androidAxes += m.splitLow
                } else androidAxes += m.axis
            }
        }
        device.info = PadInfo(
            id = device.id,
            identity = device.identity,
            name = caps.name,
            vendor = caps.vendor,
            product = caps.product,
            external = caps.bus == Ev.BUS_USB || caps.bus == Ev.BUS_BLUETOOTH,
            virtual = false,
            pad = cls == PadClass.PAD,
            hasKeys = { codes -> BooleanArray(codes.size) { codes[it] in keyCodes } },
            axes = androidAxes,
            vibrator = nodes.any { Ev.FF_RUMBLE in it.caps.ff },
            version = caps.version,
            bus = caps.bus,
            deviceClass = cls,
        )
        if (device.touch == null) device.touch = touchDecoder(device)
    }

    private fun touchDecoder(device: Device): TouchDecoder? {
        val node = device.nodes.values.firstOrNull { it.cls == PadClass.TOUCHSCREEN } ?: return null
        val (w, h, rotation) = display()
        return TouchDecoder(
            node.caps.abs[Ev.ABS_MT_POSITION_X] ?: AbsInfo(0, w, 0, 0, 0),
            node.caps.abs[Ev.ABS_MT_POSITION_Y] ?: AbsInfo(0, h, 0, 0, 0),
            w, h, rotation,
        )
    }

    /**
     * The window is open: a touch lands by its size and turn from here on. A game's devices are read before it has one
     * ([listed]), when [display] has nothing better than a guess.
     */
    fun displayChanged() {
        for (device in devices.values) if (device.touch != null) device.touch = touchDecoder(device)
    }

    /** `#2`, `#3` for identical devices without a unique id, in connection order. */
    private fun assignIdentity(base: String, self: Device): String {
        if ('/' in base) return base
        val used = devices.values.filter { it !== self }.map { it.identity }.toSet()
        if (base !in used) return base
        var n = 2
        while ("$base#$n" in used) n++
        return "$base#$n"
    }

    private fun axisMapFor(node: Node, scan: Int): AxisMap? {
        if (node.rstAxes) {
            when (scan) {
                Ev.ABS_RX -> return AxisMap(PadAxis.Z)
                Ev.ABS_RY -> return AxisMap(PadAxis.RZ)
                Ev.ABS_Z -> return AxisMap(PadAxis.LTRIGGER)
                Ev.ABS_RZ -> return AxisMap(PadAxis.RTRIGGER)
            }
        }
        return node.layout.axes[scan]
    }

    /** One batch of raw events from one node (up to SYN_REPORT), translated. */
    fun rawEvents(path: String, events: List<RawEvent>) {
        val device = nodeDevice[path] ?: return
        val node = device.nodes[path] ?: return
        val info = device.info ?: return
        var axesChanged = false
        var time = 0L
        for (e in events) {
            time = e.timeMs
            device.lastTimeMs = e.timeMs
            when (e.type) {
                Ev.KEY -> {
                    if (e.value == 2) continue // kernel repeat: the shared stage repeats
                    val code = node.layout.keys[e.code] ?: continue
                    val down = e.value != 0
                    val downTime = if (down) e.timeMs.also { device.downSince[path to code] = it }
                        else device.downSince.remove(path to code) ?: e.timeMs
                    val event = PadKeyEvent(device.id, code, down, downTime = downTime,
                        time = e.timeMs, scanCode = e.code, fromPad = info.pad)
                    if (node.cls == PadClass.SYSTEM_KEYS || code in SYSTEM_CODES) listener.systemKey(event)
                    else listener.key(event)
                }
                Ev.ABS -> {
                    if (info.deviceClass == PadClass.TOUCHSCREEN) {
                        device.touch?.feed(e, device.id)?.forEach { listener.pointer(it) }
                    } else {
                        device.rawAxes[e.code] = e.value
                        axesChanged = true
                    }
                }
                Ev.SW -> listener.switch(device.id, e.code, e.value)
                Ev.SYN -> {
                    if (e.code == Ev.SYN_DROPPED) {
                        device.touch?.cancel(e.timeMs, device.id)?.forEach { listener.pointer(it) }
                    } else if (node.cls == PadClass.TOUCHSCREEN && e.code == Ev.SYN_REPORT) {
                        // The end of a report is what makes the decoder's touches.
                        device.touch?.feed(e, device.id)?.forEach { listener.pointer(it) }
                    }
                }
                // EV_REL (mouse) is not read on the handheld target.
            }
        }
        if (axesChanged && info.pad) {
            val axes = translateAxes(device)
            if (axes != device.lastAxes) {
                device.lastAxes = axes
                listener.motion(PadMotionEvent(device.id, AxisValues(axes), time, fromPad = true))
            }
        }
    }

    private fun translateAxes(device: Device): Map<Int, Float> {
        val out = HashMap<Int, Float>()
        for (node in device.nodes.values) {
            for ((scan, info) in node.caps.abs) {
                val map = axisMapFor(node, scan) ?: continue
                val raw = device.rawAxes[scan] ?: info.value
                if (map.splitAt >= 0) {
                    out[map.splitHigh] = if (raw > map.splitAt)
                        ((raw - map.splitAt).toFloat() / (info.max - map.splitAt).coerceAtLeast(1)).coerceIn(0f, 1f)
                    else 0f
                    out[map.splitLow] = if (raw < map.splitAt)
                        ((map.splitAt - raw).toFloat() / (map.splitAt - info.min).coerceAtLeast(1)).coerceIn(0f, 1f)
                    else 0f
                    continue
                }
                var v = when (map.axis) {
                    PadAxis.LTRIGGER, PadAxis.RTRIGGER, PadAxis.GAS, PadAxis.BRAKE ->
                        AxisScale.trigger(raw, info)
                    PadAxis.HAT_X, PadAxis.HAT_Y -> AxisScale.hat(raw, info)
                    else -> AxisScale.stick(raw, info, map.flat)
                }
                if (map.invert) {
                    v = if (map.axis in TRIGGER_AXES) 1f - v else -v
                }
                out[map.axis] = v
            }
        }
        return out
    }

    companion object {
        private const val TAG = "Joey64Input"
        private val TRIGGER_AXES = setOf(PadAxis.LTRIGGER, PadAxis.RTRIGGER, PadAxis.GAS, PadAxis.BRAKE)
        // Volume/power/sleep/home/brightness are system keys even on a
        // merged pad node (item 13 acts; Android codes, brightness 220/221).
        private val SYSTEM_CODES = setOf(3, 24, 25, 26, 164, 220, 221, 223, 224)
    }
}
