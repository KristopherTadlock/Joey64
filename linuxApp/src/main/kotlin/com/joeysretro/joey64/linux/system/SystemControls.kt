package com.joeysretro.joey64.linux.system

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.linux.shell.Sdl
import java.io.File

/**
 * Item 13 section 5 (open question 1, option b): volume and brightness
 * keys belong to the firmware by default — Joey64 never grabs a device,
 * writes a mixer or touches the backlight. Only when the firmware opts
 * in with JOEY64_SYSTEM_KEYS=joey64 does Joey64 step them itself: volume
 * through the ALSA Master (shell shim), brightness through
 * /sys/class/backlight. The power key is never handled and Joey64 never
 * suspends, opt-in or not. Capture refuses volume/power either way (the
 * shared capture rules already do).
 */
class SystemControls(
    val enabled: Boolean,
    private val stepVolume: (Int) -> Int = { delta ->
        runCatching { Sdl.alsaStepVolume(delta) }.getOrDefault(-1)
    },
    private val backlightRoot: File = File("/sys/class/backlight"),
    /** The volume pop-up (in-game Kind.Volume); percent 0..100. */
    var onVolume: (Int) -> Unit = {},
) {
    private var backlightLogged = false
    private var volumeLogged = false

    /**
     * A system key (Android code). Returns true when Joey64 acted (only
     * possible when [enabled], and only volume/brightness, on the press).
     */
    fun handleKey(code: Int, down: Boolean): Boolean {
        if (!enabled || !down) return false
        return when (code) {
            24 /* VOLUME_UP */ -> volume(+STEP_PERCENT)
            25 /* VOLUME_DOWN */ -> volume(-STEP_PERCENT)
            164 /* VOLUME_MUTE */ -> volume(0)
            221 /* BRIGHTNESS_UP */ -> brightness(+1)
            220 /* BRIGHTNESS_DOWN */ -> brightness(-1)
            else -> false // power/sleep/home are never Joey64's
        }
    }

    private fun volume(deltaPercent: Int): Boolean {
        // Mute is not a step: with no mute state read back, stepping to a
        // known level would lie. It is left to the firmware even opted in.
        if (deltaPercent == 0) return false
        val percent = stepVolume(deltaPercent)
        if (percent < 0) {
            if (!volumeLogged) {
                volumeLogged = true
                JLog.w(TAG, "JOEY64_SYSTEM_KEYS=joey64 but no ALSA playback element steps; volume keys ignored")
            }
            return false
        }
        onVolume(percent.coerceIn(0, 100))
        return true
    }

    private fun brightness(direction: Int): Boolean {
        val device = backlightRoot.listFiles().orEmpty()
            .filter { it.isDirectory }.sortedBy { it.name }
            .firstOrNull { File(it, "max_brightness").isFile } ?: return false
        val max = runCatching { File(device, "max_brightness").readText().trim().toInt() }
            .getOrNull()?.takeIf { it > 0 } ?: return false
        val current = runCatching { File(device, "brightness").readText().trim().toInt() }
            .getOrNull() ?: return false
        val step = maxOf(1, max * STEP_PERCENT / 100)
        val next = (current + direction * step).coerceIn(0, max)
        if (next == current) return true
        val written = runCatching {
            File(device, "brightness").writeText(next.toString())
            true
        }.getOrDefault(false)
        if (!written && !backlightLogged) {
            backlightLogged = true
            JLog.w(TAG, "JOEY64_SYSTEM_KEYS=joey64 but ${device.name}/brightness is unwritable; brightness keys ignored")
        }
        return written
    }

    companion object {
        private const val TAG = "Joey64System"
        const val STEP_PERCENT = 5

        fun fromEnvironment(env: Map<String, String> = System.getenv()): SystemControls =
            SystemControls(enabled = env["JOEY64_SYSTEM_KEYS"] == "joey64")
    }
}
