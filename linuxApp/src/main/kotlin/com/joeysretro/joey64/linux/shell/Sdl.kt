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
 * Button codes are SDL_GameControllerButton values, axis codes are
 * SDL_GameControllerAxis values, key codes are SDL scancodes (desktop
 * fallback only; item 5 replaces this mapping with the shared translator).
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
}

object EventKind {
    const val BUTTON_DOWN = 1
    const val BUTTON_UP = 2
    const val AXIS = 3
    const val QUIT = 4
    const val WAKE = 5
    const val KEY_DOWN = 6
    const val KEY_UP = 7
    const val AUDIO_REMOVED = 8 // code = device id, value = isCapture
    const val AUDIO_ADDED = 9
}

/** One decoded event record. */
data class ShellEvent(val kind: Int, val code: Int, val value: Int, val padId: Int)

/** SDL_GameControllerButton values the proof maps (design section 2). */
object SdlButton {
    const val A = 0
    const val B = 1
    const val DPAD_UP = 11
    const val DPAD_DOWN = 12
    const val DPAD_LEFT = 13
    const val DPAD_RIGHT = 14
}

/** SDL_GameControllerAxis values the proof maps. */
object SdlAxis {
    const val LEFT_X = 0
    const val LEFT_Y = 1
}

/**
 * Proof-only pad mapping: SDL button -> the Android key code [PadKey] names
 * -> the Compose [Key] the scene receives. Item 5 replaces this with the
 * shared translator reading the kernel directly; the PadKey codes stay.
 */
object KeyMapping {
    fun padKeyForButton(button: Int): Int? = when (button) {
        SdlButton.DPAD_UP -> PadKey.DPAD_UP
        SdlButton.DPAD_DOWN -> PadKey.DPAD_DOWN
        SdlButton.DPAD_LEFT -> PadKey.DPAD_LEFT
        SdlButton.DPAD_RIGHT -> PadKey.DPAD_RIGHT
        SdlButton.A -> PadKey.BUTTON_A
        SdlButton.B -> PadKey.BUTTON_B
        else -> null
    }

    fun composeKeyForPadKey(padKey: Int): Key? = when (padKey) {
        PadKey.DPAD_UP -> Key.DirectionUp
        PadKey.DPAD_DOWN -> Key.DirectionDown
        PadKey.DPAD_LEFT -> Key.DirectionLeft
        PadKey.DPAD_RIGHT -> Key.DirectionRight
        PadKey.BUTTON_A -> Key.Enter
        PadKey.BUTTON_B -> Key.Back
        else -> null
    }

    fun composeKeyForButton(button: Int): Key? = padKeyForButton(button)?.let(::composeKeyForPadKey)

    /** Left stick past half travel reads as the D-pad (design section 2). */
    fun stickDirection(axis: Int, value: Int): Int? {
        val half = 16384
        return when (axis) {
            SdlAxis.LEFT_X -> when {
                value <= -half -> PadKey.DPAD_LEFT
                value >= half -> PadKey.DPAD_RIGHT
                else -> null
            }
            SdlAxis.LEFT_Y -> when {
                value <= -half -> PadKey.DPAD_UP
                value >= half -> PadKey.DPAD_DOWN
                else -> null
            }
            else -> null
        }
    }

    /** Desktop fallback keyboard (SDL scancodes): arrows, Enter, Escape. Host testing only. */
    fun padKeyForScancode(scancode: Int): Int? = when (scancode) {
        82 -> PadKey.DPAD_UP // SDL_SCANCODE_UP
        81 -> PadKey.DPAD_DOWN
        80 -> PadKey.DPAD_LEFT
        79 -> PadKey.DPAD_RIGHT
        40, 44 -> PadKey.BUTTON_A // RETURN, SPACE
        41 -> PadKey.BUTTON_B // ESCAPE
        else -> null
    }
}
