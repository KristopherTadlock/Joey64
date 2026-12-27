package com.joeysretro.joey64.linux.shell

import androidx.compose.ui.input.key.Key
import com.joeysretro.joey64.platform.PadKey
import java.io.File
import java.nio.ByteBuffer

/**
 * The narrow JNI shim over SDL2/EGL/DRM (design section 2). There is no
 * standard Java SDL binding, so libjoey64shell.so exposes exactly these
 * calls. Everything except [wake] is called only from the shell thread.
 *
 * Event records packed by [waitEvents] are fixed 16-byte little-endian
 * records: kind, code, value, padId (all Int). Kinds are [EventKind].
 * SDL is the video layer only (item 5): its input events are drained and
 * ignored, pads/keyboards/touch come from the kernel evdev reader.
 */
object Sdl {
    /** open() flags. */
    const val FLAG_ALLOW_DESKTOP = 1 // accept a non-kmsdrm video driver (host testing)
    const val FLAG_HIDDEN = 2 // hidden window (offscreen smoke runs)

    init {
        // Loaded by absolute path: nothing is extracted at run time and the
        // library must be on an exec-capable filesystem (design section 7;
        // the supervisor checks ST_NOEXEC before starting the JVM).
        val dir = System.getProperty("joey64.nativeDir")
            ?: System.getenv("JOEY64_NATIVE_DIR")
            ?: error("joey64.nativeDir not set: run through bin/joey64 or set JOEY64_NATIVE_DIR")
        System.load(File(dir, "libjoey64shell.so").absolutePath)
    }

    /** SDL_Init + window + GLES 3.0 context. Returns the window pointer, or throws. */
    external fun open(flags: Int, width: Int, height: Int): Long

    /**
     * Game-mode window (design 03 section 3): SDL_Init with audio/haptics too, an
     * OpenGL or Vulkan window, and no shell GL context (the host makes its own on
     * its thread). Returns the SDL_Window pointer for GameWindow.create.
     */
    external fun openGame(flags: Int, width: Int, height: Int, vulkan: Boolean): Long
    external fun windowPtr(): Long
    external fun driverName(): String
    external fun glVersion(): String
    external fun glRenderer(): String

    /** Address of eglGetProcAddress, for Skia's assembled GL interface (section 3). */
    external fun glProcAddress(): Long

    /** [width, height] of the GL drawable in pixels. */
    external fun drawableSize(): IntArray
    external fun refreshHz(): Int

    /** Item 14 probe facts, no window needed: drivers=..;vulkanLoader=0|1;sdl=x.y.z */
    external fun probeFacts(): String

    /** glibc setenv/unsetenv (value null unsets): Linux's EnvSink (item 9 section 5). */
    external fun setEnv(key: String, value: String?)

    /** Item 11 section 11: the panel's modes flattened [w, h, hz, ...]. */
    external fun displayModes(): IntArray

    /** Ask for this exact mode (game mode's topMode); false when refused. */
    external fun setDisplayMode(w: Int, h: Int, hz: Int): Boolean

    /** Item 11 section 1: can a Vulkan swapchain be shown on this display? */
    external fun vulkanSurface(): Boolean

    /** DRM panel orientation: 0, 90, 180, 270, or -1 when unknown (section 5). */
    external fun panelRotation(): Int

    /**
     * Block up to [timeoutMs] (-1 = forever) for events, packing them into
     * [out] (direct buffer). Returns the number of 16-byte records written.
     */
    external fun waitEvents(timeoutMs: Int, out: ByteBuffer): Int

    /** Wake a blocked [waitEvents] from any thread (SDL user event). */
    external fun wake()

    /** SDL_GL_SwapWindow; returns microseconds spent. */
    external fun swap(): Long
    external fun setSwapInterval(n: Int)

    /** Upload an RGBA8 CPU buffer and draw it as one quad, rotated [rotation] degrees. Raster mode. */
    external fun blitRgba(buffer: ByteBuffer, width: Int, height: Int, rotation: Int)

    /** Create an RGBA8 texture + FBO; returns [textureId, fboId, depthStencilId]. Rotation pass. */
    external fun createFbo(width: Int, height: Int): IntArray
    external fun deleteFbo(textureId: Int, fboId: Int, depthStencilId: Int)

    /** Draw [textureId] (logical size) to the window, rotated [rotation] degrees. */
    external fun drawTexture(textureId: Int, rotation: Int)

    /** glReadPixels of framebuffer 0 into [buffer] (RGBA8, bottom-up). Frame check/dump. */
    external fun readPixels(buffer: ByteBuffer, width: Int, height: Int, fbo: Int)

    /** Teardown in design section 9's order: context, window, SDL_Quit. */
    external fun close()

    /**
     * Ends the process at once: no shutdown hook, no exit handler, no C++ destructor. For an end that leaves threads
     * inside the core or the driver; Runtime.halt() still runs the last two, beside those threads.
     */
    external fun endProcess(code: Int)

    /**
     * Item 13 section 9: the DRM connector driving the drawable
     * ("HDMI-A-1", "eDP-1"), or null when it cannot be told.
     */
    external fun displayConnector(width: Int, height: Int): String?

    /**
     * Item 13 section 5, opt-in only (JOEY64_SYSTEM_KEYS=joey64): step the
     * ALSA Master by [deltaPercent] of its range; new percent, or -1.
     */
    external fun alsaStepVolume(deltaPercent: Int): Int

    /** Item 13 section 4: start logind's PrepareForSleep watch (sd-bus). */
    external fun prepareForSleepStart(): Boolean

    /** -1 unavailable, 0 no event, 1 about to sleep, 2 resumed. */
    external fun prepareForSleepPoll(): Int
}

object EventKind {
    const val QUIT = 4
    const val WAKE = 5
    const val AUDIO_REMOVED = 8 // code = device id, value = isCapture
    const val AUDIO_ADDED = 9
    const val FOCUS_LOST = 10
}

/** One decoded event record. */
data class ShellEvent(val kind: Int, val code: Int, val value: Int, val padId: Int)

/**
 * Shared PadKey code -> the Compose [Key] the scene receives. The shared
 * translator has already turned A into DPAD centre and B into Back; the
 * rest map by name so keyboard keys reach text fields and hotkeys.
 */
object KeyMapping {
    fun composeKeyForPadKey(padKey: Int): Key? = when (padKey) {
        PadKey.DPAD_UP -> Key.DirectionUp
        PadKey.DPAD_DOWN -> Key.DirectionDown
        PadKey.DPAD_LEFT -> Key.DirectionLeft
        PadKey.DPAD_RIGHT -> Key.DirectionRight
        PadKey.DPAD_CENTER, PadKey.ENTER, PadKey.NUMPAD_ENTER -> Key.Enter
        PadKey.BACK -> Key.Back
        PadKey.ESCAPE -> Key.Escape
        PadKey.MENU -> Key.Menu
        PadKey.PAGE_UP -> Key.PageUp
        PadKey.PAGE_DOWN -> Key.PageDown
        // Raw pad buttons reach popup layers as themselves (item 6 section 2.5).
        PadKey.BUTTON_A -> Key.ButtonA
        PadKey.BUTTON_B -> Key.ButtonB
        PadKey.BUTTON_C -> Key.ButtonC
        PadKey.BUTTON_X -> Key.ButtonX
        PadKey.BUTTON_Y -> Key.ButtonY
        PadKey.BUTTON_Z -> Key.ButtonZ
        PadKey.BUTTON_L1 -> Key.ButtonL1
        PadKey.BUTTON_R1 -> Key.ButtonR1
        PadKey.BUTTON_L2 -> Key.ButtonL2
        PadKey.BUTTON_R2 -> Key.ButtonR2
        PadKey.BUTTON_THUMBL -> Key.ButtonThumbLeft
        PadKey.BUTTON_THUMBR -> Key.ButtonThumbRight
        PadKey.BUTTON_START -> Key.ButtonStart
        PadKey.BUTTON_SELECT -> Key.ButtonSelect
        PadKey.BUTTON_MODE -> Key.ButtonMode
        62 -> Key.Spacebar
        61 -> Key.Tab
        67 -> Key.Backspace
        112 -> Key.Delete
        122 -> Key.MoveHome
        123 -> Key.MoveEnd
        in 29..54 -> LETTERS[padKey - 29] // KEYCODE_A..Z
        in 7..16 -> DIGITS[padKey - 7] // KEYCODE_0..9
        in PadKey.F1..PadKey.F12 -> FKEYS[padKey - PadKey.F1]
        else -> null
    }

    private val LETTERS = listOf(
        Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J,
        Key.K, Key.L, Key.M, Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S, Key.T,
        Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z,
    )
    private val DIGITS = listOf(
        Key.Zero, Key.One, Key.Two, Key.Three, Key.Four,
        Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine,
    )
    private val FKEYS = listOf(
        Key.F1, Key.F2, Key.F3, Key.F4, Key.F5, Key.F6,
        Key.F7, Key.F8, Key.F9, Key.F10, Key.F11, Key.F12,
    )
}
