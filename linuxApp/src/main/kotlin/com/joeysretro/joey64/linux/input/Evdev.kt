package com.joeysretro.joey64.linux.input

import com.joeysretro.joey64.controls.PadClass

/** Kernel input constants (linux/input-event-codes.h) the reader uses. */
object Ev {
    const val SYN = 0
    const val KEY = 1
    const val REL = 2
    const val ABS = 3
    const val SW = 5
    const val FF = 0x15

    const val SYN_REPORT = 0
    const val SYN_DROPPED = 3

    const val ABS_X = 0
    const val ABS_Y = 1
    const val ABS_Z = 2
    const val ABS_RX = 3
    const val ABS_RY = 4
    const val ABS_RZ = 5
    const val ABS_HAT0X = 0x10
    const val ABS_HAT0Y = 0x11
    const val ABS_MT_SLOT = 0x2f
    const val ABS_MT_POSITION_X = 0x35
    const val ABS_MT_POSITION_Y = 0x36
    const val ABS_MT_TRACKING_ID = 0x39

    const val BTN_TOUCH = 0x14a
    const val BTN_DPAD_UP = 0x220
    const val BTN_DPAD_DOWN = 0x221
    const val BTN_DPAD_LEFT = 0x222
    const val BTN_DPAD_RIGHT = 0x223

    const val KEY_ESC = 1
    const val KEY_A = 30
    const val KEY_Z = 44
    const val KEY_POWER = 116
    const val KEY_VOLUMEUP = 115
    const val KEY_VOLUMEDOWN = 114
    const val KEY_SLEEP = 142
    const val KEY_HOME = 102
    const val KEY_MUTE = 113
    const val KEY_WAKEUP = 143
    const val KEY_BRIGHTNESSDOWN = 224
    const val KEY_BRIGHTNESSUP = 225

    const val SW_LID = 0x00 // set = lid shut

    const val INPUT_PROP_DIRECT = 1
    const val FF_RUMBLE = 0x50

    const val BUS_PCI = 1
    const val BUS_USB = 3
    const val BUS_BLUETOOTH = 5
    const val BUS_VIRTUAL = 6
}

/** One kernel axis's range (EVIOCGABS). */
data class AbsInfo(val min: Int, val max: Int, val fuzz: Int, val flat: Int, val value: Int)

/** What one /dev/input node declares, read by the native reader. */
class NodeCaps(
    val path: String,
    val name: String,
    val bus: Int,
    val vendor: Int,
    val product: Int,
    val version: Int,
    val uniq: String,
    /** Resolved sysfs physical parent; nodes sharing it are one device. */
    val parent: String,
    val keys: Set<Int>,
    val abs: Map<Int, AbsInfo>,
    val rel: Set<Int>,
    val props: Set<Int>,
    val ff: Set<Int>,
    /** EV_SW bits (item 13: SW_LID picks the lid node). */
    val switches: Set<Int> = emptySet(),
) {
    override fun toString() = "NodeCaps($path '$name' bus=$bus %04x:%04x)".format(vendor, product)
}

/** One raw kernel event from a node, batched by the reader up to SYN_REPORT. */
data class RawEvent(val path: String, val type: Int, val code: Int, val value: Int, val timeMs: Long)

/**
 * Device classification (item 5 design section 2), inferred to match
 * Android's EventHub sources.
 */
fun classify(caps: NodeCaps): PadClass {
    val padKeys = caps.keys.any { it in 0x120..0x13e || it in Ev.BTN_DPAD_UP..Ev.BTN_DPAD_RIGHT }
    val stickAxes = Ev.ABS_X in caps.abs && Ev.ABS_Y in caps.abs
    val touch = Ev.INPUT_PROP_DIRECT in caps.props &&
        Ev.ABS_MT_POSITION_X in caps.abs && Ev.ABS_MT_POSITION_Y in caps.abs
    if (touch) return PadClass.TOUCHSCREEN
    if (padKeys) return PadClass.PAD
    if (stickAxes && Ev.INPUT_PROP_DIRECT !in caps.props && Ev.BTN_TOUCH !in caps.keys && caps.rel.isEmpty()) {
        return PadClass.PAD
    }
    if (caps.keys.any { it in Ev.KEY_A..Ev.KEY_Z }) return PadClass.KEYBOARD
    val systemKeys = setOf(Ev.KEY_POWER, Ev.KEY_VOLUMEUP, Ev.KEY_VOLUMEDOWN, Ev.KEY_SLEEP,
        Ev.KEY_HOME, Ev.KEY_MUTE, Ev.KEY_WAKEUP, Ev.KEY_BRIGHTNESSDOWN, Ev.KEY_BRIGHTNESSUP)
    if (caps.keys.isNotEmpty() && caps.keys.all { it in systemKeys }) return PadClass.SYSTEM_KEYS
    // A lid-only node (item 13): no keys, SW_LID switch.
    if (caps.keys.isEmpty() && Ev.SW_LID in caps.switches) return PadClass.SYSTEM_KEYS
    if (caps.rel.isNotEmpty()) return PadClass.MOUSE
    return PadClass.OTHER
}

/**
 * The Linux device identity (item 5 design section 2): `sdl:` plus the
 * 32-hex-digit GUID laid out as SDL lays it out for Linux devices (bus,
 * name CRC when no vendor/product, vendor, product, version, little-endian,
 * driver bytes zero), then `/uniq` when the kernel has a unique id.
 * The `#2` suffix for identical devices without one is the registry's.
 */
object Identity {
    fun base(bus: Int, vendor: Int, product: Int, version: Int, name: String, uniq: String): String {
        val guid = ByteArray(16)
        fun u16(offset: Int, value: Int) {
            guid[offset] = (value and 0xff).toByte()
            guid[offset + 1] = ((value shr 8) and 0xff).toByte()
        }
        u16(0, bus)
        if (vendor == 0 && product == 0) u16(2, crc16(name))
        u16(4, vendor)
        u16(8, product)
        u16(12, version)
        val hex = guid.joinToString("") { "%02x".format(it) }
        val cleanUniq = uniq.filter { it.isLetterOrDigit() || it in ":._-" }.take(64)
        return if (cleanUniq.isEmpty()) "sdl:$hex" else "sdl:$hex/$cleanUniq"
    }

    /** SDL's CRC-16 (reflected, polynomial 0x8408) of the device name. */
    fun crc16(name: String): Int {
        var crc = 0
        for (b in name.toByteArray(Charsets.UTF_8)) {
            crc = crc xor (b.toInt() and 0xff)
            repeat(8) {
                crc = if (crc and 1 != 0) (crc shr 1) xor 0x8408 else crc shr 1
            }
        }
        return crc and 0xffff
    }
}

/**
 * Axis scaling as Android's joystick mapping does it (item 5 design
 * section 3): sticks -1..1 around the range's centre (asymmetric ranges
 * scale per side), triggers 0..1, values inside `flat` read 0, hats
 * -1/0/1.
 */
object AxisScale {
    fun stick(raw: Int, info: AbsInfo, flatOverride: Int = 0): Float {
        val center = (info.min + info.max) / 2
        val flat = maxOf(info.flat, flatOverride)
        if (kotlin.math.abs(raw - center) <= flat) return 0f
        val v = if (raw > center) {
            val range = (info.max - center).coerceAtLeast(1)
            (raw - center).toFloat() / range
        } else {
            val range = (center - info.min).coerceAtLeast(1)
            (raw - center).toFloat() / range
        }
        return v.coerceIn(-1f, 1f)
    }

    fun trigger(raw: Int, info: AbsInfo): Float {
        val range = (info.max - info.min).coerceAtLeast(1)
        return ((raw - info.min).toFloat() / range).coerceIn(0f, 1f)
    }

    fun hat(raw: Int, info: AbsInfo): Float = when {
        raw <= info.min -> -1f
        raw >= info.max -> 1f
        else -> 0f
    }
}
