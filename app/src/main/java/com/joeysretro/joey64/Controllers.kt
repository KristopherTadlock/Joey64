package com.joeysretro.joey64

import android.view.InputDevice
import android.view.KeyEvent
import com.joeysretro.joey64.controls.AndroidLayoutToggle
import com.joeysretro.joey64.controls.PadProfiles
import com.joeysretro.joey64.controls.padEvent
import com.joeysretro.joey64.controls.toPadInfo
import com.joeysretro.joey64.platform.LayoutToggle

/**
 * Controller profiles and stick calibration: the rules are shared
 * ([PadProfiles], item 5); this Android wrapper supplies the
 * Settings.System layout-toggle read and the pad-details log line.
 */
object Controllers {
    val DEFAULT = PadProfiles.DEFAULT

    class StickCal(key: String, start: Float, prefs: com.joeysretro.joey64.platform.KeyValueStore) :
        PadProfiles.StickCal(key, start, prefs)

    @Volatile private var toggle: LayoutToggle = LayoutToggle.NEVER
    @Volatile private var resolver: android.content.ContentResolver? = null

    /** Gives [faceKey] the settings to read; the launcher and the game screen call it in onCreate. */
    fun init(context: android.content.Context) {
        resolver = context.applicationContext.contentResolver
        toggle = AndroidLayoutToggle(context)
    }

    /** The toggle seam for shared callers. */
    fun layoutToggle(): LayoutToggle = toggle

    fun profile(dev: InputDevice?): PadProfiles.Profile = PadProfiles.profile(dev?.toPadInfo())

    /** Whether [p]'s toggle is in its Xbox position now (read at most twice a second, so a flip in game counts). */
    fun toggleXbox(p: PadProfiles.Profile): Boolean = PadProfiles.toggleXbox(p, toggle)

    /** Whether [dev] is a built-in pad in its Xbox position now, whose codes [faceKey] turns back. */
    fun xboxLetters(dev: InputDevice?): Boolean = PadProfiles.xboxLetters(dev?.toPadInfo(), toggle)

    /** [keyCode] from [dev] as its toggle's Nintendo position sends it. */
    fun faceKey(dev: InputDevice?, keyCode: Int): Int =
        PadProfiles.faceKey(dev?.toPadInfo(), keyCode, toggle)

    /** A log line for [e] when it is a face button's first press on its pad this session, else null. */
    fun faceSeenLine(e: KeyEvent): String? = PadProfiles.faceSeenLine(e.padEvent(), e.device?.toPadInfo())

    private val TOGGLE_LIKE = Regex("abxy|button_layout|layout_mode|swap|xbox|nintendo|gamepad|joypad", RegexOption.IGNORE_CASE)
    private val KNOWN_TOGGLES = listOf("abxy_mode", "flip_button_layout", "temp_abxy_layout_mode")

    /** The pad's ids and the toggle-like Settings.System values, for its first-use log line. */
    fun padDetails(dev: InputDevice?): String {
        if (dev == null) return ""
        val found = sortedMapOf<String, String?>()
        val r = resolver
        if (r != null) {
            try {
                r.query(android.provider.Settings.System.CONTENT_URI, arrayOf("name", "value"), null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val n = c.getString(0) ?: continue
                        if (TOGGLE_LIKE.containsMatchIn(n)) found[n] = c.getString(1)
                    }
                }
            } catch (e: Exception) { }
            for (k in KNOWN_TOGGLES) if (k !in found) try {
                android.provider.Settings.System.getString(r, k)?.let { found[k] = it }
            } catch (e: Exception) { }
        }
        return ", descriptor ${dev.descriptor.take(8)}, " + (if (dev.isExternal) "external" else "built in") +
            ", settings " + (if (found.isEmpty()) "none" else found.entries.joinToString(" ") { "${it.key}=${it.value}" })
    }

    /** RetroPad id of a face button, or -1. */
    fun faceRetroId(keyCode: Int, p: PadProfiles.Profile): Int = PadProfiles.faceRetroId(keyCode, p)
}
