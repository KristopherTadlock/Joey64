package com.joeysretro.joey64

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import com.joeysretro.joey64.launcher.ingame.HeldPictureFrame
import com.joeysretro.joey64.launcher.ingame.HeldPictureLayer
import com.joeysretro.joey64.launcher.ingame.HeldRect

/**
 * The Android host of the held picture (item 10 section 11): the shared [HeldPictureLayer] in its
 * own panel window. The picture of the state a game starts from, held on screen from the moment the
 * ROM is found until the game's own frames from that state are up. Without it, carrying on after
 * Android ended the process, or Continue, showed about a second of black between Android's splash
 * and the game. The picture sits where the game's will (NativeBridge.pictureRect, the host's own
 * placement with the display settings now), on black, so the game takes over without a jump.
 */
class HeldPicture(private val activity: Activity, private val picture: Bitmap,
                  /** The game's border saved with the picture (FramePicture.trimOf), cut off as the game's will be. */
                  private val trim: IntArray? = null) {
    private val handler = Handler(Looper.getMainLooper())
    private val owner = OverlayOwner()
    private var frame by mutableStateOf(
        HeldPictureFrame(picture.asImageBitmap(), HeldRect(0, 0, picture.width, picture.height)))
    private var fading by mutableStateOf(false)
    private val root = activity.overlayComposeView(owner).apply {
        setContent {
            val alpha by animateFloatAsState(
                targetValue = if (fading) 0f else 1f,
                animationSpec = tween(HeldPictureFrame.FADE_MS.toInt()),
                label = "heldPictureFade",
            ) { if (it == 0f) removeWindow() }
            HeldPictureLayer(frame.copy(alpha = alpha))
        }
    }
    private var added = false
    private var gone = false
    private val onDrawn = mutableListOf<() -> Unit>()

    /** The window has drawn once: the picture is on screen. */
    var drawn = false
        private set

    /** Adds the window. False when it can't be (no window token yet): the start goes on without it. */
    fun show(): Boolean {
        val token = activity.window.decorView.windowToken ?: return false
        place()
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT, // for the fade out; the black behind the picture covers the rest
        ).apply {
            this.token = token
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            windowAnimations = 0
            // The whole screen, as the game's surface: a new window fits inside the system bars by
            // default, so with the bars still up from the launcher the picture sat in a smaller
            // window and grew when the game took over.
            flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            if (android.os.Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }
        // Where the game's picture goes follows the game window's size (its bars hidden a moment later).
        activity.window.decorView.addOnLayoutChangeListener(relayout)
        root.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                if (drawn) return
                drawn = true
                // After this draw has gone out: the start that waits for it may block the main thread.
                handler.post {
                    root.viewTreeObserver.takeIf { it.isAlive }?.removeOnDrawListener(this)
                    val run = onDrawn.toList(); onDrawn.clear(); run.forEach { it() }
                }
            }
        })
        return try {
            activity.windowManager.addView(root, lp)
            added = true
            handler.postDelayed({ hide() }, HeldPictureFrame.MAX_MS)
            JLog.i(MainActivity.TAG, "held picture: ${picture.width}x${picture.height} up")
            true
        } catch (e: Exception) {
            activity.window.decorView.removeOnLayoutChangeListener(relayout)
            JLog.e(MainActivity.TAG, "held picture: can't add its window: $e"); false
        }
    }

    /** Nothing to wait for: the picture is on screen, gone, or never got its window. */
    val ready get() = drawn || gone || !added

    /** Runs [f] once the picture is on screen (at once if [ready]). */
    fun whenDrawn(f: () -> Unit) { if (ready) f() else onDrawn += f }

    private val relayout = View.OnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
        if (!gone && (r - l != or - ol || b - t != ob - ot)) place()
    }

    /** Puts the picture where the game's goes with the display settings now (again after they change). */
    fun place() {
        val dv = activity.window.decorView
        var w = dv.width; var h = dv.height
        if (w <= 0 || h <= 0) {
            // Not laid out yet: the whole screen, as the game's surface will be.
            if (android.os.Build.VERSION.SDK_INT >= 30) activity.windowManager.currentWindowMetrics.bounds.let { w = it.width(); h = it.height() }
            else activity.resources.displayMetrics.let { w = it.widthPixels; h = it.heightPixels }
        }
        val r = NativeBridge.pictureRect(w, h, picture.width, picture.height, trim)
        // The part the game shows: its border and Crop edges off, as the presents cut them.
        val cut = if (r.size >= 8) listOf(r[4], r[5], r[6], r[7]) else listOf(0, 0, 0, 0)
        frame = frame.copy(rect = HeldRect(r[0], r[1], r[2], r[3]), cut = cut)
        JLog.i(MainActivity.TAG, "held picture: placed ${r[2]}x${r[3]} at ${r[0]},${r[1]} in ${w}x$h, cut $cut")
    }

    /**
     * Takes it away once the game has drawn [frames] more frames than now (the loaded state's own
     * pictures are then being shown), checked every 16 ms.
     */
    fun hideAfterFrames(frames: Int = 2) {
        val until = NativeBridge.framesDrawn() + frames
        val check = object : Runnable {
            override fun run() {
                if (gone) return
                if (NativeBridge.framesDrawn() >= until) hide(fade = true) else handler.postDelayed(this, 16)
            }
        }
        handler.post(check)
    }

    /** Takes it away (at once, or in a short fade: the game is already behind it). */
    fun hide(fade: Boolean = false) {
        if (gone) return
        gone = true
        handler.removeCallbacksAndMessages(null)
        activity.window.decorView.removeOnLayoutChangeListener(relayout)
        val run = onDrawn.toList(); onDrawn.clear()
        if (!added) { run.forEach { it() }; owner.destroy(); return }
        if (fade) fading = true else removeWindow()
        run.forEach { it() }
    }

    private fun removeWindow() {
        if (!added) return
        try { activity.windowManager.removeViewImmediate(root) } catch (e: Exception) { }
        added = false
        JLog.i(MainActivity.TAG, "held picture: gone")
        owner.destroy()
    }

    companion object {
        const val MAX_MS = HeldPictureFrame.MAX_MS
        const val FADE_MS = HeldPictureFrame.FADE_MS
    }
}
