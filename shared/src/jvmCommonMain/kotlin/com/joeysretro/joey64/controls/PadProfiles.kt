package com.joeysretro.joey64.controls

import com.joeysretro.joey64.platform.KeyValueStore
import com.joeysretro.joey64.platform.LayoutToggle
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Controller profiles and stick calibration, moved from Android's Controllers
 * (item 5 design section 4). The N64 mapping is by position; some pads send
 * face buttons by printed label, and built-in pads with an Xbox/Nintendo
 * toggle swap codes with it -- [faceKey] turns the Xbox position's codes
 * back into the Nintendo position's, so a setup keeps each N64 button on
 * the same physical button. The toggle read is the [LayoutToggle] seam
 * (Android Settings.System; Linux never, its firmware swaps first).
 * Which store/key a calibration is kept under is controller binding work:
 * the caller passes both, as Android passes sticks.xml and the descriptor.
 */
object PadProfiles {
    enum class FaceCodes { POSITION, NINTENDO_LABELS }

    /**
     * [stickReach]: the starting guess for how far each stick direction reaches (0..1); calibration learns the real value.
     * [toggle]: the Settings.System key of the device's Xbox/Nintendo layout toggle and its Xbox value, when it has one.
     */
    class Profile(val name: String, val faceCodes: FaceCodes, val stickReach: Float, val toggle: Pair<String, String>? = null,
                  val xboxPosition: Boolean = false)

    val DEFAULT = Profile("generic", FaceCodes.POSITION, 0.9f)

    // By vendor/product id; measured on the devices named (see Controllers' history in git).
    private val KNOWN = mapOf(
        (0x2020 shl 16) or 0x0111 to Profile("AYN, Odin position", FaceCodes.NINTENDO_LABELS, 0.75f),
        (0x2020 shl 16) or 0x0112 to Profile("AYN, Xbox position", FaceCodes.NINTENDO_LABELS, 0.75f, xboxPosition = true),
        (0x484b shl 16) or 0x1101 to Profile("Anbernic RG477M", FaceCodes.NINTENDO_LABELS, 0.9f, "abxy_mode" to "1"),
        (0x2022 shl 16) or 0x3001 to Profile("Retroid Pocket", FaceCodes.NINTENDO_LABELS, 0.9f, "flip_button_layout" to "1"),
        (0x2022 shl 16) or 0x3002 to Profile("Retroid Pocket, Xbox position", FaceCodes.NINTENDO_LABELS, 0.9f, xboxPosition = true),
    )

    fun profile(dev: PadInfo?): Profile =
        dev?.takeUnless { AutoMap.passedOn(it.vendor, it.product, it.name) }
            ?.let { KNOWN[(it.vendor shl 16) or it.product] } ?: DEFAULT

    fun profile(vendor: Int, product: Int, name: String): Profile =
        if (AutoMap.passedOn(vendor, product, name)) DEFAULT else KNOWN[(vendor shl 16) or product] ?: DEFAULT

    /** Whether [p]'s toggle is in its Xbox position now. */
    fun toggleXbox(p: Profile, toggle: LayoutToggle): Boolean =
        p.toggle?.let { toggle.isXbox(it.first, it.second) } ?: false

    /** Whether [dev] is a built-in pad in its Xbox position now, whose codes [faceKey] turns back. */
    fun xboxLetters(dev: PadInfo?, toggle: LayoutToggle): Boolean {
        val p = profile(dev)
        return p.xboxPosition || (p.toggle != null && toggleXbox(p, toggle))
    }

    /** [keyCode] from [dev] as its toggle's Nintendo position sends it. */
    fun faceKey(dev: PadInfo?, keyCode: Int, toggle: LayoutToggle): Int {
        val p = profile(dev)
        if (!p.xboxPosition && (p.toggle == null || !toggleXbox(p, toggle))) return keyCode
        return swapFace(keyCode)
    }

    fun swapFace(keyCode: Int): Int = when (keyCode) {
        PadKey.BUTTON_A -> PadKey.BUTTON_B
        PadKey.BUTTON_B -> PadKey.BUTTON_A
        PadKey.BUTTON_X -> PadKey.BUTTON_Y
        PadKey.BUTTON_Y -> PadKey.BUTTON_X
        else -> keyCode
    }

    // For pads not in KNOWN yet: each face button's first press per pad is logged with its Linux
    // code, so a profile can be added from one log (Controllers.faceSeenLine).
    private val faceSeen = java.util.Collections.synchronizedSet(HashSet<Long>())

    private fun linuxName(scan: Int) = when (scan) {
        304 -> "BTN_SOUTH"; 305 -> "BTN_EAST"; 307 -> "BTN_NORTH"; 308 -> "BTN_WEST"; else -> "scan $scan"
    }

    /** A log line for [e] when it is a face button's first press on its pad this session, else null. */
    fun faceSeenLine(e: PadKeyEvent, dev: PadInfo?): String? {
        if (!e.down || e.repeatCount != 0) return null
        if (e.code !in PadKey.BUTTON_A..PadKey.BUTTON_Y) return null
        dev ?: return null
        if (!faceSeen.add((dev.id.toLong() shl 32) or e.code.toLong())) return null
        val letter = when (e.code) {
            PadKey.BUTTON_A -> "BUTTON_A"; PadKey.BUTTON_B -> "BUTTON_B"
            PadKey.BUTTON_X -> "BUTTON_X"; else -> "BUTTON_Y"
        }
        return "Pad face: ${dev.name} (" + "%04x:%04x".format(dev.vendor, dev.product) + ") " +
            "$letter from ${linuxName(e.scanCode)}" +
            (if (profile(dev) === DEFAULT) ", pad not known" else "")
    }

    private const val BOTTOM = 0
    private const val RIGHT = 1
    private const val LEFT = 2
    private const val TOP = 3

    private fun position(keyCode: Int, p: Profile): Int = when (p.faceCodes) {
        FaceCodes.POSITION -> when (keyCode) {
            PadKey.BUTTON_A -> BOTTOM
            PadKey.BUTTON_B -> RIGHT
            PadKey.BUTTON_X -> LEFT
            PadKey.BUTTON_Y -> TOP
            else -> -1
        }
        FaceCodes.NINTENDO_LABELS -> when (keyCode) {
            PadKey.BUTTON_A -> RIGHT
            PadKey.BUTTON_B -> BOTTOM
            PadKey.BUTTON_X -> TOP
            PadKey.BUTTON_Y -> LEFT
            else -> -1
        }
    }

    /** RetroPad id of a face button (mupen64plus-next: B = N64 A, Y = N64 B, A = C-down, X = C-up), or -1. */
    fun faceRetroId(keyCode: Int, p: Profile): Int = when (position(keyCode, p)) {
        BOTTOM -> 0
        LEFT -> 1
        RIGHT -> 8
        TOP -> 9
        else -> -1
    }

    /**
     * Stick calibration: each direction scaled by the furthest it has reached, pair clamped to
     * the unit circle. Reach starts at the profile's guess and only grows; kept per device
     * under the caller's [key] in the caller's store.
     */
    open class StickCal(private val key: String, start: Float, prefs: KeyValueStore) {
        private val reach = Array(2) { s -> FloatArray(4) { i -> prefs.getFloat("$key:$s:$i", start) } }
        private var changed = false

        /** Returns the calibrated x, y in -1..1 for stick [s] (0 left, 1 right). */
        fun apply(s: Int, x: Float, y: Float): Pair<Float, Float> {
            val r = reach[s]
            fun one(v: Float, pos: Int): Float {
                val i = if (v >= 0) pos else pos + 1
                val a = abs(v)
                if (a > r[i]) { r[i] = a; changed = true }
                return v / r[i]
            }
            var cx = one(x, 0)
            var cy = one(y, 2)
            val len = sqrt(cx * cx + cy * cy)
            if (len > 1f) { cx /= len; cy /= len }
            return cx to cy
        }

        fun save(prefs: KeyValueStore) {
            if (!changed) return
            val e = prefs.edit()
            for (s in 0..1) for (i in 0..3) e.putFloat("$key:$s:$i", reach[s][i])
            e.apply()
            changed = false
        }
    }
}
