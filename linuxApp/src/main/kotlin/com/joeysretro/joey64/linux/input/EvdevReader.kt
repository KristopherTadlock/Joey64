package com.joeysretro.joey64.linux.input

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.controls.PadRules
import com.joeysretro.joey64.controls.VibratorMotor
import com.joeysretro.joey64.controls.Vibrators
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * The native evdev reader (linuxApp/src/main/cpp/evdev_input.c): epoll over
 * every /dev/input node plus an inotify watch, capabilities from the
 * EVIOCG* ioctls, rumble through EVIOCSFF. Never grabs a device.
 */
object EvdevNative {
    init {
        val dir = System.getProperty("joey64.nativeDir")
            ?: System.getenv("JOEY64_NATIVE_DIR")
            ?: error("joey64.nativeDir not set")
        System.load(File(dir, "libjoey64shell.so").absolutePath)
    }

    /** Open /dev/input and every node in it. False when unreadable (no input group). */
    external fun open(): Boolean
    external fun close()

    /**
     * Block up to [timeoutMs]; pack 32-byte records (kind, fd, type, code,
     * value, timeMs lo, timeMs hi, reserved) into [out]. Kinds: 1 event,
     * 2 node added, 3 node removed.
     */
    external fun poll(timeoutMs: Int, out: ByteBuffer): Int

    /** Any thread: ends a [poll] that waits. */
    external fun interrupt()
    external fun nodePath(fd: Int): String?
    external fun nodeName(fd: Int): String?
    external fun nodeUniq(fd: Int): String?
    external fun nodeParent(fd: Int): String?

    /** Capabilities into [out] (see evdev_input.c for the layout); bytes written, or -1. */
    external fun caps(fd: Int, out: ByteBuffer): Int

    /** Upload and play an FF_RUMBLE effect; [strong]/[weak] 0..65535. */
    external fun rumble(fd: Int, strong: Int, weak: Int, ms: Int): Boolean
    external fun rumbleStop(fd: Int)
    external fun fdForPath(path: String): Int
}

/** One thing the reader thread hands the shell thread. */
sealed interface InputAction {
    class Added(val caps: NodeCaps) : InputAction
    class Removed(val path: String) : InputAction
    class Batch(val path: String, val events: List<RawEvent>) : InputAction
    /** Every node there was when the reader started is [Added] by now. Once, also when there was none. */
    data object Listed : InputAction
}

/**
 * The reader thread: polls the native reader, batches events up to each
 * SYN_REPORT, and queues [InputAction]s for the shell thread, waking it
 * through [wake] (SDL user event) so input latency is not frame-bound.
 */
class EvdevReader(private val wake: () -> Unit) {
    val queue = ConcurrentLinkedQueue<InputAction>()
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start(): Boolean {
        if (!EvdevNative.open()) {
            JLog.w(TAG, "cannot read /dev/input (root or the input group needed): no pads")
            return false
        }
        running = true
        thread = Thread({ loop() }, "evdev-reader").apply { isDaemon = true; start() }
        return true
    }

    fun stop() {
        running = false
        // Join before close so the reader cannot wake SDL after the shell
        // has torn it down.
        if (thread != null) EvdevNative.interrupt()
        thread?.join(1500)
        thread = null
        EvdevNative.close()
    }

    private fun loop() {
        val buffer = ByteBuffer.allocateDirect(32 * 8192).order(ByteOrder.nativeOrder())
        val capsBuffer = ByteBuffer.allocateDirect(8192).order(ByteOrder.nativeOrder())
        val pending = HashMap<String, MutableList<RawEvent>>()
        var listed = false
        while (running) {
            buffer.clear()
            val count = try {
                // The first poll is the list of the nodes opened at the start, all of them; it waits for nothing.
                EvdevNative.poll(if (listed) 1000 else 0, buffer)
            } catch (t: Throwable) {
                JLog.w(TAG, "evdev poll failed: $t")
                break
            }
            if (count <= 0 && listed) continue
            var queued = false
            for (i in 0 until count) {
                val base = i * 32
                val kind = buffer.getInt(base)
                val fd = buffer.getInt(base + 4)
                val type = buffer.getInt(base + 8)
                val code = buffer.getInt(base + 12)
                val value = buffer.getInt(base + 16)
                val timeMs = (buffer.getInt(base + 20).toLong() and 0xffffffffL) or
                    (buffer.getInt(base + 24).toLong() shl 32)
                val path = EvdevNative.nodePath(fd) ?: continue
                when (kind) {
                    2 -> {
                        readCaps(fd, path, capsBuffer)?.let {
                            queue += InputAction.Added(it)
                            queued = true
                        }
                    }
                    3 -> {
                        pending.remove(path)
                        queue += InputAction.Removed(path)
                        queued = true
                    }
                    1 -> {
                        val batch = pending.getOrPut(path) { ArrayList() }
                        batch += RawEvent(path, type, code, value, timeMs)
                        if (type == Ev.SYN && (code == Ev.SYN_REPORT || code == Ev.SYN_DROPPED)) {
                            queue += InputAction.Batch(path, batch.toList())
                            batch.clear()
                            queued = true
                        }
                    }
                }
            }
            if (!listed) {
                listed = true
                queue += InputAction.Listed
                queued = true
            }
            if (queued) wake()
        }
    }

    private fun readCaps(fd: Int, path: String, buffer: ByteBuffer): NodeCaps? {
        buffer.clear()
        val bytes = EvdevNative.caps(fd, buffer)
        if (bytes < 0) return null
        var o = 0
        fun int(): Int = buffer.getInt(o).also { o += 4 }
        val bus = int(); val vendor = int(); val product = int(); val version = int()
        fun bits(count: Int): Set<Int> {
            val out = HashSet<Int>()
            for (i in 0 until count) {
                val byte = buffer.get(o + i).toInt() and 0xff
                for (bit in 0..7) if (byte and (1 shl bit) != 0) out += i * 8 + bit
            }
            o += count
            return out
        }
        val keys = bits(96)       // KEY_MAX 0x2ff
        val absBits = bits(8)     // ABS_MAX 0x3f
        val rel = bits(2)         // REL_MAX 0x0f
        val props = bits(4)       // INPUT_PROP_MAX 0x1f
        val ff = bits(16)         // FF_MAX 0x7f
        val switches = bits(2)    // SW_MAX 0x0f (item 13; was the alignment pad)
        val abs = HashMap<Int, AbsInfo>()
        for (axis in absBits.sorted()) {
            if (o + 24 > bytes) break
            abs[axis] = AbsInfo(int(), int(), int(), int(), int()).also { int() } // min,max,fuzz,flat,value,resolution
        }
        return NodeCaps(
            path = path,
            name = EvdevNative.nodeName(fd) ?: "",
            bus = bus, vendor = vendor, product = product, version = version,
            uniq = EvdevNative.nodeUniq(fd) ?: "",
            parent = EvdevNative.nodeParent(fd) ?: "",
            keys = keys, abs = abs, rel = rel, props = props, ff = ff, switches = switches,
        )
    }

    companion object {
        private const val TAG = "Joey64Input"
    }
}

/** Linux motors for the shared RumbleRouter: FF_RUMBLE on the pad's node. */
class LinuxVibrators(
    private val devices: EvdevDevices,
    private val rules: PadRules,
) : Vibrators {
    private fun motorFor(id: Int): VibratorMotor? {
        if (!devices.hasRumble(id)) return null
        val paths = devices.nodePaths(id)
        return object : VibratorMotor {
            override val hasAmplitudeControl: Boolean = true
            override fun vibrate(ms: Long, amplitude: Int) {
                val level = if (amplitude in 1..255) amplitude * 257 else 0xffff
                for (path in paths) {
                    val fd = EvdevNative.fdForPath(path)
                    if (fd >= 0 && EvdevNative.rumble(fd, level, level, ms.toInt())) return
                }
            }
            override fun cancel() {
                for (path in paths) {
                    val fd = EvdevNative.fdForPath(path)
                    if (fd >= 0) EvdevNative.rumbleStop(fd)
                }
            }
        }
    }

    override fun pad(deviceId: Int): VibratorMotor? = motorFor(deviceId)

    override fun device(): VibratorMotor? =
        rules.pads().firstOrNull { rules.isBuiltIn(it) && devices.hasRumble(it.id) }
            ?.let { motorFor(it.id) }
}
