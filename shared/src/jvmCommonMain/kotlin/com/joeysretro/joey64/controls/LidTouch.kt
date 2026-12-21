package com.joeysretro.joey64.controls

import com.joeysretro.joey64.platform.PointerAction
import com.joeysretro.joey64.platform.PointerEvent
import kotlin.math.abs

/**
 * Drops the touch a closing lid makes (2026-11-30; queue "Thor lid closing seems to open a game /
 * press A"). On the AYN Thor the lid presses the main touchscreen about a second before the screen goes off: Thor
 * Share logs (2026-11-30 16:00:14) have 5 pointers going down on the same pixel within 13 ms, lifted 19 ms later 400 px
 * away. Android hands that to whatever is on screen as a tap or a swipe, so it could open or start a game. No hand puts
 * three fingers on one spot within [WINDOW_MS], so a gesture that does is cancelled (the views get ACTION_CANCEL for the
 * part they saw) and the rest of it, up to its last finger's lift, is swallowed. One instance per window. The first finger
 * still lands before the others: on the touch controls the host takes its press back (NativeBridge.forgetTaps), but a
 * poll that fell in between sees it for one frame (Odin 2 Portal, 1 burst in 13).
 */
class LidTouch {
    enum class Kind { DOWN, POINTER_DOWN, MOVE, POINTER_UP, UP, CANCEL }
    enum class Verdict { PASS, CANCEL, DROP }

    private var t0 = 0L
    private var x0 = 0f
    private var y0 = 0f
    private var same = 0
    private var dropping = false

    /** The pure rule, for tests: [x], [y] are the pointer that went down (DOWN / POINTER_DOWN), in window pixels. */
    fun verdict(kind: Kind, time: Long, x: Float = 0f, y: Float = 0f): Verdict = when (kind) {
        Kind.DOWN -> { t0 = time; x0 = x; y0 = y; same = 1; dropping = false; Verdict.PASS }
        Kind.POINTER_DOWN -> when {
            dropping -> Verdict.DROP
            else -> {
                if (time - t0 <= WINDOW_MS && abs(x - x0) <= SPOT_PX && abs(y - y0) <= SPOT_PX) same++
                if (same >= POINTERS) { dropping = true; Verdict.CANCEL } else Verdict.PASS
            }
        }
        Kind.MOVE, Kind.POINTER_UP -> if (dropping) Verdict.DROP else Verdict.PASS
        Kind.UP, Kind.CANCEL -> { val d = dropping; dropping = false; same = 0; if (d) Verdict.DROP else Verdict.PASS }
    }

    /** [verdict] for a shared pointer event (Linux touch; Android adapts MotionEvent first). */
    fun verdict(e: PointerEvent): Verdict {
        val kind = when (e.action) {
            PointerAction.DOWN -> Kind.DOWN
            PointerAction.POINTER_DOWN -> Kind.POINTER_DOWN
            PointerAction.MOVE -> Kind.MOVE
            PointerAction.POINTER_UP -> Kind.POINTER_UP
            PointerAction.UP -> Kind.UP
            PointerAction.CANCEL -> Kind.CANCEL
        }
        val pt = e.pointers.getOrNull(e.actionIndex)
        return verdict(kind, e.time, pt?.x ?: 0f, pt?.y ?: 0f)
    }

    companion object {
        /** How close in time the fingers land: the Thor's lid put 5 down in 13 ms. */
        const val WINDOW_MS = 20L
        /** How close in place: the lid's were on the very same pixel. */
        const val SPOT_PX = 8f
        /** Fingers on one spot that make it a lid. */
        const val POINTERS = 3
    }
}
