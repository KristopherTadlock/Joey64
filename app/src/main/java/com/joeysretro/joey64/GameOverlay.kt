package com.joeysretro.joey64

import android.app.Activity
import android.content.ActivityNotFoundException
import android.graphics.PixelFormat
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.ActivityOptionsCompat
import com.joeysretro.joey64.achievements.PopupSpot
import com.joeysretro.joey64.achievements.RaSettings
import com.joeysretro.joey64.achievements.current
import com.joeysretro.joey64.game.HandlerTicker
import com.joeysretro.joey64.launcher.ingame.Announcer
import com.joeysretro.joey64.launcher.ingame.ChallengeBadges
import com.joeysretro.joey64.launcher.ingame.InGamePopup
import com.joeysretro.joey64.launcher.ingame.InGamePopupCard
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.PauseActions
import com.joeysretro.joey64.launcher.ingame.PausePopup
import com.joeysretro.joey64.launcher.ingame.PauseScreen
import com.joeysretro.joey64.launcher.settings.LauncherSettings
import com.joeysretro.joey64.launcher.settings.SettingsStore
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import com.joeysretro.joey64.launcher.theme.PopupTheme
import com.joeysretro.joey64.launcher.theme.ThemeChoice
import com.joeysretro.joey64.onscreen.OnScreen
import java.io.File

/**
 * The Android host of the shared in-game UI (item 10 section 11): [model] holds every layer's state
 * and rules; this keeps the windows. The game draws straight into the activity's window
 * (MainActivity: takeSurface), so its views never draw; the pause view only hosts the composition,
 * and what it shows opens as popup windows (PausePopup is a JoeyDialog) over the game. Pop-ups and
 * challenge badges get panel windows of their own that can't be focused or touched, so the game
 * keeps the pad and touches and SurfaceFlinger composites them. MainActivity is a plain Activity,
 * so the views get an owner of their own for lifecycle and saved state, which Compose needs.
 */
class GameOverlay(private val activity: Activity, private val actions: PauseActions) {
    /**
     * The shared model. TalkBack is its Announcer: Android lists no window that can't be touched
     * for a screen reader, so the game's own window says each pop-up instead.
     */
    val model = InGameUiModel(
        clock = { SystemClock.uptimeMillis() },
        ticker = HandlerTicker(),
        announcer = Announcer { words -> activity.window?.decorView?.announceForAccessibility(words) },
        raOptions = { RaSettings.current(activity) },
    )

    var screen: PauseScreen?
        get() = model.screen
        set(v) { model.screen = v }
    var title: String
        get() = model.title
        set(v) { model.title = v }
    var saveSlotName: String
        get() = model.saveSlotName
        set(v) { model.saveSlotName = v }
    /** Settings › On screen: pop-ups keep out of the stats' corner. */
    var onScreen: OnScreen
        get() = model.onScreen
        set(v) { model.onScreen = v }

    private val owner = OverlayOwner()

    /**
     * Pickers in the pause menu's pages (the Picture panel's Your own image): the game screen is a
     * plain Activity, so a pick launches through startActivityForResult and
     * MainActivity.onActivityResult hands the answer back here.
     */
    val results = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            try {
                activity.startActivityForResult(contract.createIntent(activity, input), requestCode, options?.toBundle())
            } catch (e: ActivityNotFoundException) {
                JLog.e("Joey64", "no app to pick with: $e")
                dispatchResult(requestCode, Activity.RESULT_CANCELED, null)
            }
        }
    }
    private val resultsOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry get() = results
    }

    private val view = activity.overlayComposeView(owner).apply {
        setContent {
            val store = remember { SettingsStore(context) }
            val settings by store.settings.collectAsState(initial = null)
            val s = model.screen
            // The game screen's card popups share one window too, as in the launcher.
            val popupHost = remember { com.joeysretro.joey64.launcher.components.PopupHost() }
            if (s != null) JoeyTheme(settings?.theme ?: ThemeChoice.Dark) {
                com.joeysretro.joey64.launcher.host.ScreenHost(
                    platform = remember { com.joeysretro.joey64.platform.AndroidJoeyPlatform(context) },
                ) {
                    CompositionLocalProvider(
                        LocalActivityResultRegistryOwner provides resultsOwner,
                        com.joeysretro.joey64.launcher.LocalLauncherSlots provides com.joeysretro.joey64.launcher.LauncherSlots(
                            touchEditor = { a ->
                                com.joeysretro.joey64.launcher.screens.TouchEditor(
                                    a.portrait, a.start, a.resetTo, a.opacity, a.macros, a.inGame, a.macrosPopup, a.onDone)
                            }),
                        com.joeysretro.joey64.launcher.components.LocalPopupHost provides popupHost,
                        com.joeysretro.joey64.launcher.components.LocalTidyNames provides (settings?.tidyNames ?: true),
                    ) {
                        PausePopup(s, model.title, model.saveSlotName, System.currentTimeMillis(), actions)
                        com.joeysretro.joey64.launcher.components.PopupHostWindow(popupHost)
                    }
                }
            }
        }
    }

    private lateinit var popupView: ComposeView
    private var popupAdded = false
    private var popupAt: PopupSpot? = null

    private lateinit var badgeView: ComposeView
    private var badgeAdded = false
    private var badgeAt: PopupSpot? = null

    init {
        popupView = activity.overlayComposeView(owner).apply {
            setContent {
                val store = remember { SettingsStore(context) }
                val settings by store.settings.collectAsState(initial = null)
                val p = model.popup.value
                // With none the window is invisible: at 0 px high it kept its last frame on screen.
                LaunchedEffect(p == null) { popupView.visibility = if (p == null) View.INVISIBLE else View.VISIBLE }
                if (p != null) JoeyTheme(popupTheme(settings)) {
                    Across(model.popupSpot) {
                        Box(Modifier.onGloballyPositioned { model.popupBox = it.boundsInWindow().onScreen(popupView) }) {
                            InGamePopupCard(p)
                        }
                    }
                }
            }
        }
        badgeView = activity.overlayComposeView(owner).apply {
            setContent {
                val store = remember { SettingsStore(context) }
                val settings by store.settings.collectAsState(initial = null)
                val b = model.badges.value
                LaunchedEffect(b.shown) { badgeView.visibility = if (b.shown) View.VISIBLE else View.INVISIBLE }
                if (b.shown) JoeyTheme(popupTheme(settings)) {
                    Across(model.badgeSpot) {
                        Box(Modifier.onGloballyPositioned { model.badgeBox = it.boundsInWindow().onScreen(badgeView) }) {
                            ChallengeBadges(b.files, b.timers) { r -> model.timerBox = r.onScreen(badgeView) }
                        }
                    }
                }
            }
        }
        // Inside a FocusSafeFrame, as the launcher's: a view-tree focus request that finds a Compose
        // element gone is refused. The frame gets the overlay's owners, or the ComposeView's window
        // recomposer (which looks upward from the content child) finds none.
        activity.addContentView(
            com.joeysretro.joey64.launcher.components.FocusSafeFrame(activity).apply {
                withOwner(owner)
                addView(view)
            },
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
    }

    /** A box in [v]'s window, in screen pixels (where taps land). */
    private fun Rect.onScreen(v: View): Rect {
        val at = IntArray(2).also { v.getLocationOnScreen(it) }
        return translate(Offset(at[0].toFloat(), at[1].toFloat()))
    }

    /** The pop-up or the badge box under a tap at screen [x], [y], or null. Main thread. */
    fun tapAt(x: Float, y: Float): InGameUiModel.Tap? {
        // A window not up can't be tapped, whatever box it last reported.
        if (!popupAdded || popupView.visibility != View.VISIBLE || !popupView.isAttachedToWindow) model.popupBox = null
        if (!badgeAdded || badgeView.visibility != View.VISIBLE || !badgeView.isAttachedToWindow) {
            model.badgeBox = null; model.timerBox = null
        }
        return model.tapAt(x, y)
    }

    /** Settings › Appearance › Pop-ups for the pop-up and badge windows; the pause menu follows Theme. */
    private fun popupTheme(s: LauncherSettings?) =
        (s?.popupTheme ?: PopupTheme.Dark).resolve(s?.theme ?: ThemeChoice.Dark)

    /** Shows [p] at Pop-up place (after the one showing, unless it's about the same thing). Main thread. */
    fun show(p: InGamePopup) {
        if (!model.show(p)) return
        val spot = model.popupSpot ?: return
        placeWindow(popupView, popupAdded, popupAt, spot)?.let { popupAdded = it; if (it) popupAt = spot }
    }

    /** Ends the pop-up with [key] now if it's the one showing; [waiting] takes a waiting one too. */
    fun hide(key: String, waiting: Boolean = false) = model.hide(key, waiting)

    /** The challenge badges at Badge place, newest last, and the leaderboard timers under them. Main thread. */
    fun setChallengeBadges(ids: List<Int>, files: List<File?>, timers: List<String> = emptyList()) {
        model.setChallengeBadges(ids, files, timers)
        if (badgeAdded) badgeView.visibility =
            if (files.isEmpty() && timers.isEmpty()) View.INVISIBLE else View.VISIBLE
        if (files.isNotEmpty() || timers.isNotEmpty()) {
            val spot = model.badgeSpot ?: return
            placeWindow(badgeView, badgeAdded, badgeAt, spot)?.let { badgeAdded = it; if (it) badgeAt = spot }
        }
    }

    private fun gravityOf(spot: PopupSpot) = when (spot) {
        PopupSpot.TopLeft, PopupSpot.TopMiddle, PopupSpot.TopRight -> Gravity.TOP
        else -> Gravity.BOTTOM
    }

    /**
     * The window is the screen's width (a WRAP_CONTENT one is measured at Android's dialog width
     * first, about 300 dp, which cut the unlock label short); the card sits left, middle or right in it.
     */
    @Composable
    private fun Across(spot: PopupSpot?, content: @Composable () -> Unit) {
        val align = when (spot) {
            PopupSpot.TopMiddle, PopupSpot.BottomMiddle -> Alignment.Center
            PopupSpot.TopRight, PopupSpot.BottomRight -> Alignment.CenterEnd
            else -> Alignment.CenterStart
        }
        // On a TV, inside the safe area; the window itself spans the screen.
        val pad = if (tv) Modifier.padding(
            horizontal = com.joeysretro.joey64.launcher.layout.Tv.SAFE_SIDES,
            vertical = com.joeysretro.joey64.launcher.layout.Tv.SAFE_ENDS,
        ) else Modifier
        // Out of the camera cutout whatever Fill the camera cutout says: pop-ups are UI, not picture.
        Box(
            Modifier.fillMaxWidth().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.displayCutout).then(pad),
            contentAlignment = align,
        ) { content() }
    }
    private val tv by lazy { com.joeysretro.joey64.launcher.layout.Tv.isTv(activity) }

    /**
     * Adds [v]'s panel window at [spot], or moves it there when the setting changed since. Null when
     * nothing was done, else whether the window is up.
     */
    private fun placeWindow(v: ComposeView, added: Boolean, at: PopupSpot?, spot: PopupSpot): Boolean? {
        if (added && at == spot) return null
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = gravityOf(spot)
            token = activity.window.decorView.windowToken
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return try {
            if (added) activity.windowManager.updateViewLayout(v, lp) else activity.windowManager.addView(v, lp)
            true
        } catch (e: Exception) {
            JLog.e(MainActivity.TAG, "pop-ups: can't place their window: $e")
            added
        }
    }

    fun destroy() {
        model.destroy()
        // Immediate: removeView only queues it, and Android's leak check right after onDestroy still
        // saw the window (WindowLeaked on every Quit to library).
        if (popupAdded) try { activity.windowManager.removeViewImmediate(popupView) } catch (e: Exception) {}
        popupAdded = false
        if (badgeAdded) try { activity.windowManager.removeViewImmediate(badgeView) } catch (e: Exception) {}
        badgeAdded = false
        owner.destroy()
    }
}
