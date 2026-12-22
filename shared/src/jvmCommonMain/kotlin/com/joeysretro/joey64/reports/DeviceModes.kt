package com.joeysretro.joey64.reports

import com.joeysretro.joey64.platform.OnlineEnv

/**
 * The device's own speed modes when a game starts, for reports and the
 * session log (2026-11-18). The values come from the DeviceInfo seam
 * (item 12 section 1): Android's Settings.System maker modes plus battery
 * saver, Linux's CPU/GPU governors. Read only, never written.
 */
object DeviceModes {
    /** Names a maker's speed or fan mode goes by. Not per-button turbo or equalizer boosts. */
    internal val MODE_LIKE = Regex("(^|_)(performance|perf|fan|cpu|gpu|power)(_|$)", RegexOption.IGNORE_CASE)
    private val NOT_MODES = Regex("gamepad|turbo_[a-z0-9]+$|equalizer|thermal_management", RegexOption.IGNORE_CASE)
    const val MAX = 8

    /** Mode name -> value, sorted, at most [MAX] (plus Android's "power_saver"). */
    fun read(env: OnlineEnv): Map<String, String> = env.device.speedModes

    fun keep(name: String) = MODE_LIKE.containsMatchIn(name) && !NOT_MODES.containsMatchIn(name)

    fun line(m: Map<String, String>) = if (m.isEmpty()) "none" else m.entries.joinToString(" ") { "${it.key}=${it.value}" }
}
