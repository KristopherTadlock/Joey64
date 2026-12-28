package com.joeysretro.joey64.linux.game

import com.joeysretro.joey64.controls.LidTouch
import com.joeysretro.joey64.controls.TriggerKeys
import com.joeysretro.joey64.launcher.controls.CaptureHooks
import com.joeysretro.joey64.launcher.controls.UiInput
import com.joeysretro.joey64.launcher.host.BackDispatchers
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.host.ScreenKeyRouter
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.PauseActions
import com.joeysretro.joey64.launcher.keyboard.SharedTextEntry
import com.joeysretro.joey64.launcher.settings.SettingsStore
import com.joeysretro.joey64.linux.shell.FrameLog
import com.joeysretro.joey64.linux.shell.ShellDisplay
import com.joeysretro.joey64.linux.shell.ShellMainDispatcherFactory
import com.joeysretro.joey64.linux.shell.ShellScheduler
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PadMotionEvent
import com.joeysretro.joey64.platform.PointerAction
import com.joeysretro.joey64.platform.PointerEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * The in-game UI in game mode: [InGameScene] and what brings it input, the
 * same way the library's shell does. Session thread only.
 *
 * With nothing over the game this is a handful of objects: the scene, and
 * with it Compose's renderer and Skia, is made when something first shows,
 * and [turn] asks one question.
 */
class InGameHost(
    display: ShellDisplay,
    private val platform: JoeyPlatform,
    private val model: InGameUiModel,
    actions: PauseActions,
    scheduler: ShellScheduler,
    refreshHz: Int,
    private val openTap: (InGameUiModel.Tap) -> Unit,
    /** The fingers on the screen turned out to be the closing lid's. */
    private val touchTakenBack: () -> Unit,
    wake: () -> Unit,
    deviceName: (Int) -> String?,
) {
    init { ShellMainDispatcherFactory.install(wake) }
    private val dispatcher = ShellMainDispatcherFactory.dispatcher

    private val textEntry = SharedTextEntry()
    private val scene = InGameScene(display, dispatcher, platform, model, actions, refreshHz, openTap = openTap, wake = wake,
        textEntry = textEntry)
    private val lid = LidTouch()

    private val router: ScreenKeyRouter = ScreenKeyRouter(keyboard = { textEntry }, backDispatcher = { BackDispatchers.top })
    private val ui = UiInput(
        scheduler = scheduler,
        clock = { System.nanoTime() / 1_000_000L },
        leaveTouchMode = { scene.leaveTouchMode() },
        deviceName = { id -> deviceName(id) ?: "unknown device" },
        triggerKeys = TriggerKeys.ui,
        sink = { e -> if (e.down && e.repeatCount == 0) FrameLog.on?.key(e.time); scene.padKey(e).also { if (!it && !e.canceled) router.unconsumedBack(e) } },
    )
    init {
        // As the library's: the keyboard first, raw codes in pop-up layers; a page that waits for a press sees it before them.
        ui.hooks.register(key = { e -> router.hook(e) { scene.padEvent(it) } })
        ui.hooks.register(key = { e -> CaptureHooks.hooks.key(e) }, motion = { e -> CaptureHooks.hooks.motion(e) })
    }

    /** A menu or a card is up: the controllers are its, and the game gets nothing. */
    private var had = false
    private val up: Boolean get() = (model.screen != null).also {
        if (had && !it) ui.focusLost() // nothing goes on repeating into the next one
        had = it
    }

    fun key(e: PadKeyEvent): Boolean {
        if (!up) return false
        if (e.down) FrameLog.on?.key(e.time)
        ui.key(e)
        return true
    }
    fun motion(e: PadMotionEvent): Boolean { if (!up) return false; ui.motion(e); return true }
    fun deviceGone(id: Int) = ui.deviceGone(id)

    fun pointer(e: PointerEvent) {
        when (lid.verdict(e)) {
            LidTouch.Verdict.PASS -> scene.pointer(e)
            LidTouch.Verdict.CANCEL -> {
                scene.pointer(PointerEvent(PointerAction.CANCEL, 0, e.pointers, e.time, e.device))
                touchTakenBack()
            }
            LidTouch.Verdict.DROP -> Unit
        }
    }

    private var themed = false

    /** One turn of the session's loop. */
    fun turn() {
        dispatcher.drain()
        if (!themed && model.anythingShown.value) {
            themed = true
            val s = runBlocking { SettingsStore(platform.dirs).settings.first() }
            scene.theme = s.theme
            scene.popupTheme = s.popupTheme.resolve(s.theme)
            scene.tidyNames = s.tidyNames
        }
        up
        scene.tick()
    }

    /** Milliseconds until the next picture of it is due; null with nothing to draw. */
    fun wakeInMs(): Long? = scene.wakeInMs()

    fun close() {
        scene.close()
        dispatcher.drain()
    }
}
