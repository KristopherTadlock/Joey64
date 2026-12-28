package com.joeysretro.joey64.linux.shell

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.PlatformScreenReader
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.scene.ComposeScene
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import com.joeysretro.joey64.launcher.components.LocalKeySender
import com.joeysretro.joey64.launcher.components.LocalLeaveTouchMode
import com.joeysretro.joey64.launcher.components.LocalWindowToken
import com.joeysretro.joey64.launcher.components.PopupFocus
import com.joeysretro.joey64.platform.PointerAction
import com.joeysretro.joey64.platform.PointerEvent
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext

/**
 * Hosts the shared Compose UI in a CanvasLayersComposeScene (design
 * section 4): no window system on KMS, so the shell supplies what Android
 * supplies to :app -- density, a frame clock, Dispatchers.Main, key
 * events and the window token.
 *
 * KeyEvents are built with Compose Multiplatform 1.8.2's KeyEvent(key,
 * type) factory, which needs no AWT event; java.desktop still enters the
 * runtime through Skiko/Compose desktop classes (measured, section 7).
 */
@OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
class SceneHost(
    private val display: ShellDisplay,
    private val dispatcher: ShellMainDispatcher,
    /**
     * A page or an effect of one threw. Compose ends its recomposer then and the last picture stays: keys arrive and
     * nothing shows them, so whoever owns the scene must end it (RG ARC-D, 2026-12-28: a library that looked hung).
     */
    private val onFailure: ((Throwable) -> Unit)? = null,
    private val onInvalidate: () -> Unit,
) {
    val frameClock = BroadcastFrameClock()
    private val windowToken = Any()

    /** Keyboard until a touch lands; a pad press leaves touch mode (item 5 section 6). */
    var currentInputMode: InputMode = InputMode.Keyboard
        private set

    fun leaveTouchMode() {
        if (currentInputMode == InputMode.Touch) currentInputMode = InputMode.Keyboard
    }

    @Volatile
    var invalidated = false
        private set

    private val platformContext = object : PlatformContext {
        override val windowInfo: WindowInfo = object : WindowInfo {
            override val isWindowFocused: Boolean = true
            override val containerSize: IntSize =
                IntSize(display.logicalWidth, display.logicalHeight)
        }
        override val screenReader: PlatformScreenReader = object : PlatformScreenReader {
            override val isActive: Boolean = false
        }
        override val inputModeManager: InputModeManager = object : InputModeManager {
            override val inputMode: InputMode get() = currentInputMode
            override fun requestInputMode(inputMode: InputMode): Boolean {
                currentInputMode = inputMode
                return true
            }
        }
        // Text input is a no-op until item 6's on-screen keyboard; the
        // clipboard is in-app until item 4. PlatformContext's defaults
        // cover both.
    }

    val scene: ComposeScene = CanvasLayersComposeScene(
        density = Density(display.density, fontScale = 1f),
        layoutDirection = LayoutDirection.Ltr,
        size = IntSize(display.logicalWidth, display.logicalHeight),
        coroutineContext = (dispatcher + frameClock).let { base ->
            onFailure?.let { tell -> base + CoroutineExceptionHandler { _, t -> tell(t) } } ?: base
        },
        platformContext = platformContext,
        invalidate = {
            invalidated = true
            onInvalidate()
        },
    )

    private var focus: FocusManager? = null

    fun setContent(content: @Composable () -> Unit) {
        scene.setContent {
            CompositionLocalProvider(
                LocalWindowToken provides windowToken,
                LocalKeySender provides { code -> sendPadKey(code, down = true); sendPadKey(code, down = false) },
                LocalLeaveTouchMode provides { leaveTouchMode() },
            ) {
                focus = LocalFocusManager.current
                content()
            }
        }
    }

    /**
     * True when a frame should be presented: invalidated, or an animation awaits the clock.
     * Compose hands state writes to the scene from AWT's event thread; the send here delivers
     * those still waiting, so a write on the shell thread does not wait for that thread. (One
     * AWT is delivering at this moment invalidates, and so wakes the loop, when it is done.)
     * Shell thread only.
     */
    fun frameWanted(): Boolean {
        Snapshot.sendApplyNotifications()
        return invalidated || frameClock.hasAwaiters || scene.hasInvalidations()
    }

    /**
     * Render one frame into [canvas] at [nanoTime]: send the frame clock,
     * then let the scene recompose, lay out and draw. Shell thread only.
     */
    fun render(canvas: androidx.compose.ui.graphics.Canvas, nanoTime: Long) {
        invalidated = false
        frameClock.sendFrame(nanoTime)
        scene.render(canvas, nanoTime)
    }

    /** A direction nothing took moves the focus, which on Android the view does; Compose for desktop knows only Tab. */
    fun sendKey(key: Key, down: Boolean): Boolean {
        if (scene.sendKeyEvent(KeyEvent(key, if (down) KeyEventType.KeyDown else KeyEventType.KeyUp))) return true
        val to = when (key) {
            Key.DirectionUp -> FocusDirection.Up
            Key.DirectionDown -> FocusDirection.Down
            Key.DirectionLeft -> FocusDirection.Left
            Key.DirectionRight -> FocusDirection.Right
            else -> return false
        }
        if (!down) return false
        currentInputMode = InputMode.Keyboard
        return (PopupFocus.top ?: focus)?.moveFocus(to) == true
    }

    /** A shared PadKey code into the scene, through the Compose key mapping. */
    fun sendPadKey(padKey: Int, down: Boolean): Boolean {
        val key = KeyMapping.composeKeyForPadKey(padKey) ?: return false
        return sendKey(key, down)
    }

    /** A whole shared pad event into the scene (item 6: raw codes in popup layers). */
    fun sendPadEvent(event: com.joeysretro.joey64.platform.PadKeyEvent): Boolean {
        com.joeysretro.joey64.platform.PadKeyAttachment.queue(event)
        return sendPadKey(event.code, event.down)
    }

    /** A shared pointer event into the scene; touch puts the scene in touch mode. */
    fun sendPointer(e: PointerEvent): Boolean {
        if (e.action == PointerAction.DOWN || e.action == PointerAction.POINTER_DOWN) {
            currentInputMode = InputMode.Touch
        }
        val type = when (e.action) {
            PointerAction.DOWN, PointerAction.POINTER_DOWN -> PointerEventType.Press
            PointerAction.MOVE -> PointerEventType.Move
            PointerAction.POINTER_UP, PointerAction.UP -> PointerEventType.Release
            PointerAction.CANCEL -> PointerEventType.Unknown
        }
        val pointers = e.pointers.map { pt ->
            val down = !(e.action == PointerAction.UP && pt.id == e.pointers[e.actionIndex].id) &&
                !(e.action == PointerAction.POINTER_UP && pt.id == e.pointers[e.actionIndex].id) &&
                e.action != PointerAction.CANCEL
            ComposeScenePointer(
                id = PointerId(pt.id.toLong()),
                position = Offset(pt.x, pt.y),
                pressed = down,
                type = PointerType.Touch,
                pressure = if (down) 1f else 0f,
            )
        }
        val result = scene.sendPointerEvent(
            type, pointers, PointerButtons(), PointerKeyboardModifiers(), timeMillis = e.time)
        return result.anyMovementConsumed
    }

    fun close() = scene.close()
}

/** Run [block] on Dispatchers.Main (the shell dispatcher) from any thread. */
fun postToMain(block: () -> Unit) {
    CoroutineScope(Dispatchers.Main).launch { block() }
}

typealias ShellCoroutineContext = CoroutineContext
