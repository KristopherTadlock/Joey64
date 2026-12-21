package com.joeysretro.joey64.linux.shell

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.PlatformScreenReader
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.scene.ComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.joeysretro.joey64.launcher.components.LocalWindowToken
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
@OptIn(InternalComposeUiApi::class)
class SceneHost(
    private val display: ShellDisplay,
    private val dispatcher: ShellMainDispatcher,
    private val onInvalidate: () -> Unit,
) {
    val frameClock = BroadcastFrameClock()
    private val windowToken = Any()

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
            // A pad device has no touch mode until item 5.
            override val inputMode: InputMode = InputMode.Keyboard
            override fun requestInputMode(inputMode: InputMode): Boolean =
                inputMode == InputMode.Keyboard
        }
        // Text input is a no-op until item 6's on-screen keyboard; the
        // clipboard is in-app until item 4. PlatformContext's defaults
        // cover both.
    }

    val scene: ComposeScene = CanvasLayersComposeScene(
        density = Density(display.density, fontScale = 1f),
        layoutDirection = LayoutDirection.Ltr,
        size = IntSize(display.logicalWidth, display.logicalHeight),
        coroutineContext = dispatcher + frameClock,
        platformContext = platformContext,
        invalidate = {
            invalidated = true
            onInvalidate()
        },
    )

    fun setContent(content: @Composable () -> Unit) {
        scene.setContent {
            CompositionLocalProvider(LocalWindowToken provides windowToken) {
                content()
            }
        }
    }

    /** True when a frame should be presented: invalidated, or an animation awaits the clock. */
    fun frameWanted(): Boolean = invalidated || frameClock.hasAwaiters || scene.hasInvalidations()

    /**
     * Render one frame into [canvas] at [nanoTime]: send the frame clock,
     * then let the scene recompose, lay out and draw. Shell thread only.
     */
    fun render(canvas: androidx.compose.ui.graphics.Canvas, nanoTime: Long) {
        invalidated = false
        frameClock.sendFrame(nanoTime)
        scene.render(canvas, nanoTime)
    }

    fun sendKey(key: Key, down: Boolean): Boolean =
        scene.sendKeyEvent(KeyEvent(key, if (down) KeyEventType.KeyDown else KeyEventType.KeyUp))

    fun close() = scene.close()
}

/** Run [block] on Dispatchers.Main (the shell dispatcher) from any thread. */
fun postToMain(block: () -> Unit) {
    CoroutineScope(Dispatchers.Main).launch { block() }
}

typealias ShellCoroutineContext = CoroutineContext
