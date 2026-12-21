package com.joeysretro.joey64.netplay

import android.app.Activity
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.joeysretro.joey64.OverlayOwner
import com.joeysretro.joey64.launcher.ingame.NetChipView
import com.joeysretro.joey64.overlayComposeView

/**
 * The Android host of the players chip (item 10 section 11): the shared [NetChipView] in a
 * non-focusable, non-touchable panel window like the stats overlay; top right, at the bottom right
 * when the stats are top right.
 */
class NetChip(private val activity: Activity, private val wm: WindowManager) {
    private val dp = activity.resources.displayMetrics.density
    private val owner = OverlayOwner()
    private var players by mutableStateOf<List<NetPlayer>>(emptyList())
    private val view = activity.overlayComposeView(owner).apply {
        setContent { NetChipView(players) }
    }
    private var added = false
    private var bottom = false

    /** [players] to show (none removes the chip); [statsTopRight]: the stats overlay is in that corner. Main thread. */
    fun show(players: List<NetPlayer>, statsTopRight: Boolean) {
        if (players.isEmpty()) { remove(); return }
        this.players = players
        if (added && bottom == statsTopRight) { view.requestLayout(); return }
        bottom = statsTopRight
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = (if (bottom) Gravity.BOTTOM else Gravity.TOP) or Gravity.END
            val safe = com.joeysretro.joey64.launcher.layout.Tv.safePx(activity)   // a TV's safe area
            x = (8 * dp).toInt() + safe.first; y = (10 * dp).toInt() + safe.second
            token = activity.window.decorView.windowToken
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (added) wm.updateViewLayout(view, lp) else { wm.addView(view, lp); added = true }
        view.requestLayout()
    }

    fun remove() {
        players = emptyList()
        if (added) { wm.removeViewImmediate(view); added = false }   // Immediate: see GameOverlay.destroy
    }

    fun destroy() {
        remove()
        owner.destroy()
    }
}
