package com.joeysretro.joey64.controls

/** One motor: a pad's own, or the device's (Android Vibrator; Linux FF_RUMBLE). */
interface VibratorMotor {
    val hasAmplitudeControl: Boolean
    /** One-shot for [ms] at [amplitude] 1..255, or -1 for the motor's default. */
    fun vibrate(ms: Long, amplitude: Int)
    fun cancel()
}

/** The motors a platform can reach (item 5 design section 4). */
interface Vibrators {
    fun pad(deviceId: Int): VibratorMotor?
    fun device(): VibratorMotor?
}

/**
 * Which motor shakes for each player, moved from MainActivity's
 * vibratorFor/setRumbling (item 5 design section 4): Off shakes nothing,
 * This device the device's motor, otherwise the player's pads (last used
 * first), then a connected pad matching the player's choice, then the
 * device's motor for the built-in player (or player 1 when none has the
 * built-in controls). 10 s one-shots, cancelled when the motor stops,
 * amplitude from Rumble strength.
 */
class RumbleRouter(private val vibrators: Vibrators) {
    private val running = arrayOfNulls<VibratorMotor>(4)
    private var rumbling = 0

    /**
     * The motor for [player], or null. [assignments] device id to player,
     * [lastUsed] the device last pressed, [connected] pads now connected
     * (for the choice match), [set] the controls in force.
     */
    fun motorFor(
        player: Int, set: ControlsSet, assignments: Map<Int, Int>,
        lastUsed: Int, connected: List<PadInfo>, rules: PadRules,
    ): VibratorMotor? {
        when (set.players.getOrNull(player)?.rumbleOn) {
            RumbleOn.Off -> return null
            RumbleOn.Device -> return vibrators.device()
            else -> {}
        }
        val ids = assignments.filterValues { it == player }.keys.sortedByDescending { it == lastUsed }
        for (id in ids) vibrators.pad(id)?.let { return it }
        val choice = set.players.getOrNull(player)?.device
        if (choice is DeviceChoice.Pad) for (d in connected) {
            if (rules.isPad(d) && rules.matches(choice, d)) vibrators.pad(d.id)?.let { return it }
        }
        val builtInPlayer = set.players.indexOfFirst { it.device == DeviceChoice.BuiltIn }
        if (player != builtInPlayer && !(player == 0 && builtInPlayer < 0)) return null
        return vibrators.device()
    }

    /** Apply the core's rumble mask; [motorFor] resolves each player's motor on the rising edge. */
    fun setRumbling(mask: Int, strength: (Int) -> Int, motorFor: (Int) -> VibratorMotor?) {
        for (p in 0..3) {
            val on = (mask shr p) and 1 == 1
            if (on == ((rumbling shr p) and 1 == 1)) continue
            if (on) {
                val v = motorFor(p)
                running[p] = v
                val pct = strength(p)
                val amp = if (v != null && v.hasAmplitudeControl && pct < 100)
                    (255 * pct / 100).coerceIn(1, 255) else -1
                v?.vibrate(10_000, amp)
            } else {
                running[p]?.cancel()
                running[p] = null
            }
        }
        rumbling = mask
    }

    fun stopAll() = setRumbling(0, { 100 }) { null }
}
