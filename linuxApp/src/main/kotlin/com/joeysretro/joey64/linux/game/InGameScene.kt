package com.joeysretro.joey64.linux.game

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Canvas
import com.joeysretro.joey64.launcher.components.LocalPopupHost
import com.joeysretro.joey64.launcher.components.PopupHost
import com.joeysretro.joey64.launcher.components.PopupHostWindow
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.host.ScreenHost
import com.joeysretro.joey64.launcher.ingame.InGameLayers
import com.joeysretro.joey64.launcher.ingame.InGameTouch
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.MenuRow
import com.joeysretro.joey64.launcher.ingame.PauseActions
import com.joeysretro.joey64.launcher.ingame.PauseScreen
import com.joeysretro.joey64.launcher.theme.ThemeChoice
import com.joeysretro.joey64.linux.shell.FrameLog
import com.joeysretro.joey64.linux.shell.SceneHost
import com.joeysretro.joey64.linux.shell.ShellDisplay
import com.joeysretro.joey64.linux.shell.ShellFailure
import com.joeysretro.joey64.linux.shell.ShellMainDispatcher
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PointerAction
import com.joeysretro.joey64.platform.PointerEvent

/**
 * How the scene fills item 3's overlay texture (item 10 section 4). CPU raster is the baseline for
 * both renderers (Skia cannot draw into parallel-RDP's Vulkan swapchain); GL into an FBO is taken
 * for GLideN64 only if item 1's measurements show CPU raster plus upload over the frame budget.
 * No such measurement exists yet, so both renderers use CPU raster through [UiLayerProducer],
 * whose tile diff uploads only the dirty rectangles.
 */
enum class OverlayRenderPath { CpuRaster, GlFbo }

object OverlayRendering {
    val parallelRdp: OverlayRenderPath = OverlayRenderPath.CpuRaster
    val glideN64: OverlayRenderPath = OverlayRenderPath.CpuRaster
}

/**
 * The Linux in-game UI (item 10 sections 3, 5-7): one Compose scene at panel size whose root is
 * the shared [InGameLayers], rasterised into item 3's overlay texture by [UiLayerProducer].
 *
 * Update policy: nothing shown means no composition, no rendering and the layer invisible, so the
 * post pass skips it and a game with no pop-up costs nothing. Paused, the scene renders only when
 * invalidated (up to panel refresh); running, at most 30 renders a second and only on a change
 * ([OverlayPacer]). The scene and its raster surfaces are made on first show; when nothing has
 * been shown for [FREE_AFTER_MS] they are freed, and closing the pause menu with nothing else up
 * disposes the scene on that same rule (the 1 GB ARC-S rule).
 *
 * Input: pad events go to the scene only while a screen is up (the game gets none); touch goes
 * through the shared [InGameTouch] router, and only on a device with a touchscreen.
 */
class InGameScene(
    private val display: ShellDisplay,
    private val dispatcher: ShellMainDispatcher,
    private val platform: JoeyPlatform?,
    val model: InGameUiModel,
    private val actions: PauseActions,
    refreshHz: Int = 60,
    private val hasTouchscreen: () -> Boolean = { platform?.capsFlow?.value?.touchscreen ?: false },
    private val touchActive: () -> Boolean = { model.screen == null },
    private val openTap: (InGameUiModel.Tap) -> Unit = {},
    private val wake: () -> Unit = {},
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val producerFactory: (render: (Canvas, Long) -> Unit) -> UiLayerProducer? = { render ->
        if (UiLayerBridge.available) {
            UiLayerProducer(display.logicalWidth, display.logicalHeight, render)
                .takeIf { it.open() }
        } else null
    },
    private val textEntry: com.joeysretro.joey64.launcher.keyboard.SharedTextEntry? = null,
) {
    /** Pause menu theme (Settings › Appearance › Theme; Match system is Dark on Linux). */
    var theme by mutableStateOf(ThemeChoice.Dark)
    /** Pop-up/badge theme (Settings › Appearance › Pop-ups). */
    var popupTheme by mutableStateOf(ThemeChoice.Dark)
    /** Settings › Library › Names, as the library shows them. */
    var tidyNames by mutableStateOf(true)

    private var lastTickNs = System.nanoTime()
    private val pacer = OverlayPacer(refreshHz) { lastTickNs }
    private var visibleSent: Boolean? = null
    private var sceneHost: SceneHost? = null
    private var lifecycle: com.joeysretro.joey64.launcher.host.ShellLifecycleOwner? = null
    private var viewModels: com.joeysretro.joey64.launcher.host.ScreenViewModelStoreOwner? = null
    private var producer: UiLayerProducer? = null
    private var nothingSinceMs: Long? = null
    private var wasScreen = false
    private var closed = false
    private var failed = false
    /** A pop-up that threw: nothing is drawn until nothing is shown, or a screen opens. */
    private var skipPopups = false

    /** The scene exists (made on first show, freed after [FREE_AFTER_MS] with nothing shown). */
    val created: Boolean get() = sceneHost != null

    val router = InGameTouch(
        model = model,
        touchControls = { model.touchControls },
        touchActive = touchActive,
        hasTouchscreen = hasTouchscreen,
        routeToTouchControls = true,
        openTap = openTap,
        toScene = { /* whole PointerEvents are forwarded in pointer(), once */ },
    )

    /** The last picture's time in the scene itself, for [FrameLog]. */
    private var sceneNs = 0L

    private fun ensureScene(): Boolean {
        if (sceneHost != null) return producer != null
        val from = System.nanoTime()
        return makeScene().also { FrameLog.on?.took("making the in-game scene", System.nanoTime() - from) }
    }

    private fun makeScene(): Boolean {
        val host = SceneHost(display, dispatcher, onFailure = ::sceneFailed) {
            pacer.invalidate()
            wake()
        }
        sceneHost = host // before its first composition: one that throws leaves a scene to close
        val popupHost = PopupHost()
        val life = com.joeysretro.joey64.launcher.host.ShellLifecycleOwner().also { it.create(); lifecycle = it }
        val models = com.joeysretro.joey64.launcher.host.ScreenViewModelStoreOwner().also { viewModels = it }
        host.setContent {
            val layers: @androidx.compose.runtime.Composable () -> Unit = {
                CompositionLocalProvider(
                    com.joeysretro.joey64.platform.LocalPlatformCaps provides
                        (platform?.capsFlow?.value ?: com.joeysretro.joey64.platform.linuxCaps(
                            touchscreen = hasTouchscreen(), deviceMotor = false)),
                    com.joeysretro.joey64.launcher.LocalLauncherSlots provides
                        com.joeysretro.joey64.launcher.LauncherSlots(
                            touchEditor = { a ->
                                com.joeysretro.joey64.launcher.screens.TouchEditor(
                                    a.portrait, a.start, a.resetTo, a.opacity, a.macros, a.inGame, a.macrosPopup, a.onDone)
                            }),
                    LocalPopupHost provides popupHost,
                    com.joeysretro.joey64.launcher.components.LocalTidyNames provides tidyNames,
                ) {
                    InGameLayers(model, actions, theme, popupTheme)
                    PopupHostWindow(popupHost)
                }
            }
            // With a platform, ScreenHost provides words/caps/keyboard/browser around the layers;
            // without one (host tests) the layers compose on their own.
            val p = platform
            if (p != null) ScreenHost(platform = p, textEntry = textEntry ?: remember { com.joeysretro.joey64.launcher.keyboard.SharedTextEntry() },
                lifecycleOwner = life, viewModelStoreOwner = models) { layers() } else layers()
        }
        life.presented()
        producer = producerFactory { canvas, ns ->
            val from = System.nanoTime()
            host.render(canvas, ns)
            sceneNs = System.nanoTime() - from
        }
        pacer.invalidate()
        return producer != null
    }

    /**
     * One shell-loop turn: renders/uploads only when something is shown and the pacer allows.
     * True when a frame was published to the overlay texture.
     */
    fun tick(nanoTime: Long = System.nanoTime()): Boolean {
        if (closed) return false
        lastTickNs = nanoTime
        if (failed) stepBack()
        if (!model.anythingShown.value) {
            skipPopups = false
            if (visibleSent != false) { producer?.setVisible(false); visibleSent = false; FrameLog.on?.flush() }
            // Closing the pause menu with nothing else up disposes the scene (section 7);
            // other layers free it after FREE_AFTER_MS with nothing shown.
            if (wasScreen) { wasScreen = false; disposeScene(); return false }
            val since = nothingSinceMs ?: clockMs().also { nothingSinceMs = it }
            if (sceneHost != null && clockMs() - since >= FREE_AFTER_MS) disposeScene()
            return false
        }
        if (skipPopups && model.screen == null) return false
        wasScreen = model.screen != null
        nothingSinceMs = null
        // A page's first composition and its layout throw here, not to the scene's handler.
        return try { draw(nanoTime) } catch (t: Throwable) { sceneFailed(t); false }
    }

    private fun draw(nanoTime: Long): Boolean {
        if (!ensureScene()) return false
        val host = sceneHost ?: return false
        val prod = producer ?: return false
        if (visibleSent != true) { prod.setVisible(true); visibleSent = true }
        if (host.frameWanted()) pacer.invalidate()
        if (!pacer.shouldRender(visible = true, paused = model.screen != null)) return false
        val from = System.nanoTime()
        return prod.produce(nanoTime).also { if (it) FrameLog.on?.frame(from, sceneNs, 0L, System.nanoTime()) }
    }

    private fun sceneFailed(t: Throwable) {
        ShellFailure.keep(Thread.currentThread(), t)
        failed = true
        wake()
    }

    /**
     * The scene can't draw any more, and its last picture would stay over a game that gets no keys: one step towards
     * the game, in a new scene. A page goes back to the menu, the menu to the game.
     */
    private fun stepBack() {
        failed = false
        runCatching { disposeScene() }
        wasScreen = false
        when (model.screen) {
            null -> skipPopups = true
            is PauseScreen.Menu -> actions.resume()
            is PauseScreen.GameSettings -> actions.closeGameSettings()
            else -> actions.backToMenu(MenuRow.Resume)
        }
    }

    /** Milliseconds until a pending render may run, for the loop's wake; null when none is pending. */
    fun wakeInMs(): Long? {
        if (!model.anythingShown.value || (skipPopups && model.screen == null)) return null
        // An animation asks for its next picture without a word to the loop.
        if (sceneHost?.frameWanted() == true) pacer.invalidate()
        return pacer.wakeInMs(visible = true, paused = model.screen != null)
    }

    fun leaveTouchMode() { sceneHost?.leaveTouchMode() }

    /** A pad's key as the UI's input stages made it; true when something in the scene took it. */
    fun padKey(event: PadKeyEvent): Boolean {
        if (model.screen == null || !ensureScene()) return false
        return (sceneHost?.sendPadKey(event.code, event.down) == true).also { pacer.invalidate(); wake() }
    }

    /**
     * A pad event: to the scene while a screen is up (the game gets none, as the card's window
     * took the keys on Android); otherwise not taken, for item 9's hotkeys/session.
     */
    fun padEvent(event: PadKeyEvent): Boolean {
        if (model.screen == null) return false
        if (!ensureScene()) return true
        val taken = sceneHost?.sendPadEvent(event) == true
        pacer.invalidate()
        wake()
        return taken || !routed
    }

    /** A pointer event through the shared router; true when the UI took it. */
    fun pointer(event: PointerEvent): Boolean {
        if (!hasTouchscreen()) return false
        val changed = event.pointers.getOrNull(event.actionIndex) ?: return false
        val fingers = when (event.action) {
            PointerAction.MOVE -> event.pointers.map {
                InGameTouch.Finger(it.id, InGameTouch.Action.Move, it.x, it.y)
            }
            PointerAction.DOWN, PointerAction.POINTER_DOWN -> listOf(
                InGameTouch.Finger(changed.id, InGameTouch.Action.Down, changed.x, changed.y,
                    first = event.action == PointerAction.DOWN))
            PointerAction.UP, PointerAction.POINTER_UP -> listOf(
                InGameTouch.Finger(changed.id, InGameTouch.Action.Up, changed.x, changed.y,
                    last = event.action == PointerAction.UP))
            PointerAction.CANCEL -> listOf(
                InGameTouch.Finger(changed.id, InGameTouch.Action.Cancel, changed.x, changed.y))
        }
        var result = InGameTouch.Result.Pass
        for (f in fingers) {
            val r = router.finger(f)
            if (r != InGameTouch.Result.Pass) result = r
        }
        if (result == InGameTouch.Result.Scene) {
            if (ensureScene()) sceneHost?.sendPointer(event)
            pacer.invalidate()
            wake()
            return true
        }
        if (result != InGameTouch.Result.Pass) {
            pacer.invalidate()
            wake()
        }
        return result != InGameTouch.Result.Pass
    }

    /** Item 6's key router stands before the scene, so a key nothing took goes on to it. */
    private val routed = textEntry != null

    private fun disposeScene() {
        visibleSent = null
        lifecycle?.finish(); lifecycle = null
        viewModels?.clear(); viewModels = null
        producer?.close()
        producer = null
        sceneHost.also { sceneHost = null }?.close()
    }

    fun close() {
        closed = true
        disposeScene()
    }

    companion object {
        /** Nothing shown for this long frees the raster surface and texture (item 10 section 7). */
        const val FREE_AFTER_MS = 5_000L
    }
}
