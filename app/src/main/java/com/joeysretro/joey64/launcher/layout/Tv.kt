package com.joeysretro.joey64.launcher.layout

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.InputDevice
import java.io.File

/**
 * Android TV (approved mockup 2026-11-09, scratchpad build_tv.py / tv_mock.png, "Approve, banner A"): whether this is a
 * TV, and what a TV lacks. Debug builds can pretend: `files/dev_tv` makes any device a TV (no touchscreen, no motor),
 * for checking the TV screens on a handheld; with "nopad" in it, no controller counts as connected either (Connect a
 * controller).
 */
object Tv {
    private fun forced(ctx: Context) =
        com.joeysretro.joey64.BuildConfig.DEBUG && File(ctx.applicationContext.filesDir, "dev_tv").exists()

    fun isTv(ctx: Context): Boolean = forced(ctx) ||
        (ctx.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    /** A controller to play with is connected (a TV's remote isn't one). */
    fun controllerConnected(ctx: Context): Boolean {
        if (com.joeysretro.joey64.BuildConfig.DEBUG) {
            val f = File(ctx.applicationContext.filesDir, "dev_tv")
            if (f.exists() && runCatching { f.readText() }.getOrNull()?.contains("nopad") == true) return false
        }
        return com.joeysretro.joey64.controls.PadDevices.pads().isNotEmpty()
    }

    /** A touchscreen to put touch controls on (TVs have none). */
    fun hasTouch(ctx: Context): Boolean = !forced(ctx) && ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)

    /** A motor in the device itself, for Rumble on's This device (TVs have none). */
    fun hasVibrator(ctx: Context): Boolean = !forced(ctx) &&
        (ctx.getSystemService(android.os.Vibrator::class.java)?.hasVibrator() == true)

    /** Android TV's overscan-safe margins (shared TvLayout, item 6). */
    val SAFE_SIDES = TV_SAFE_SIDES
    val SAFE_ENDS = TV_SAFE_ENDS

    /**
     * The safe area in pixels for the game's panel windows (pop-ups, badges, stats, the netplay chip), sides and ends;
     * 0, 0 off a TV (TV audit 2026-11-29: those windows sat in the overscan zone a TV can cut off).
     */
    fun safePx(ctx: Context): Pair<Int, Int> {
        if (!isTv(ctx)) return 0 to 0
        val d = ctx.resources.displayMetrics.density
        return (SAFE_SIDES.value * d).toInt() to (SAFE_ENDS.value * d).toInt()
    }
}


// RemoteKeys and TvSafeArea moved to shared code in item 6 (layout/RemoteKeys.kt, layout/TvLayout.kt);
// the Tv object's Context checks stay here and feed PlatformCaps (item 8).
