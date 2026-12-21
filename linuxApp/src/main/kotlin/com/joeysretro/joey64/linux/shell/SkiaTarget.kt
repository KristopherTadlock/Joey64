package com.joeysretro.joey64.linux.shell

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asComposeCanvas
import org.jetbrains.skia.BackendRenderTarget
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.DirectContext
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import org.jetbrains.skia.SurfaceColorFormat
import org.jetbrains.skia.SurfaceOrigin
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Skia's render target for the window (design section 3).
 *
 * GL is the default. The pinned Skiko (0.9.4.2, Compose Multiplatform
 * 1.8.2) exposes no assembled-interface entry point -- DirectContext.makeGL
 * takes no get-proc pointer -- so Skia assembles its GL interface itself
 * through glXGetProcAddress, and libjoey64shell.so exports
 * glXGetProcAddress/glXGetProcAddressARB forwarding to eglGetProcAddress
 * (the design's fallback). The supervisor LD_PRELOADs the shim so those
 * symbols win over any libGL; on the KMS image there is no libGL at all.
 * Whether Skia then picks GLES or desktop GL from the version string is
 * exactly what the device run records (linuxApp/README.md).
 *
 * Raster (JOEY64_RENDER=raster) is the diagnostic mode: Skia draws into a
 * CPU surface, the shim uploads it and draws one textured quad. It is
 * never chosen silently: the log and report name the mode.
 *
 * Rotation: when the panel is rotated, GL draws into an offscreen FBO
 * texture of the logical size and the shim draws it rotated; raster
 * rotates in the same quad.
 */
class SkiaTarget(
    private val display: ShellDisplay,
    val raster: Boolean,
) {
    private var context: DirectContext? = null
    private var surface: Surface? = null
    private var renderTarget: BackendRenderTarget? = null
    private var fboTexture = 0
    private var fboId = 0
    private var depthStencilId = 0
    private var rasterBuffer: ByteBuffer? = null

    val modeName: String get() = if (raster) "raster" else "gl"

    fun open() {
        if (raster) {
            // Skia draws straight into the direct buffer the shim uploads:
            // no readPixels copy per frame.
            val buffer = ByteBuffer.allocateDirect(display.logicalWidth * display.logicalHeight * 4)
                .order(ByteOrder.nativeOrder())
            rasterBuffer = buffer
            surface = Surface.makeRasterDirect(
                ImageInfo(display.logicalWidth, display.logicalHeight,
                    ColorType.RGBA_8888, ColorAlphaType.PREMUL),
                directBufferAddress(buffer), display.logicalWidth * 4)
            return
        }
        val ctx = DirectContext.makeGL()
            ?: error("Skia DirectContext.makeGL returned null (GL interface assembly failed)")
        context = ctx
        if (display.rotation == 0) {
            // Framebuffer 0, RGBA8, stencil 8 (Skia needs it), no depth.
            renderTarget = BackendRenderTarget.makeGL(
                display.panelWidth, display.panelHeight, 0, 8, 0, FRAMEBUFFER_FORMAT_RGBA8)
        } else {
            val ids = Sdl.createFbo(display.logicalWidth, display.logicalHeight)
            fboTexture = ids[0]; fboId = ids[1]; depthStencilId = ids[2]
            renderTarget = BackendRenderTarget.makeGL(
                display.logicalWidth, display.logicalHeight, 0, 8, fboId, FRAMEBUFFER_FORMAT_RGBA8)
        }
        surface = Surface.makeFromBackendRenderTarget(
            ctx, renderTarget!!, SurfaceOrigin.BOTTOM_LEFT, SurfaceColorFormat.RGBA_8888, null, null)
            ?: error("Skia could not wrap the GL framebuffer")
    }

    /** The Compose canvas for one frame. Shell thread only. */
    fun canvas(): Canvas = surface!!.canvas.asComposeCanvas()

    /** Flush Skia and present: swap (GL, unrotated), quad+swap (rotated/raster). Returns swap microseconds. */
    fun present(): Long {
        if (raster) {
            val buffer = rasterBuffer!!
            surface!!.flush()
            buffer.rewind()
            Sdl.blitRgba(buffer, display.logicalWidth, display.logicalHeight, display.rotation)
            return Sdl.swap()
        }
        context!!.flush()
        context!!.submit(false)
        if (display.rotation != 0) {
            // The shim issued GL calls; Skia's state cache no longer matches.
            Sdl.drawTexture(fboTexture, display.rotation)
            context!!.resetGLAll()
        }
        return Sdl.swap()
    }

    /** RGBA8 pixels of the current frame, top-down. GL reads framebuffer 0. */
    private fun framePixels(): ByteArray {
        val w = display.logicalWidth
        val h = display.logicalHeight
        if (raster) {
            val buffer = rasterBuffer!!
            val bytes = ByteArray(w * h * 4)
            buffer.rewind()
            buffer.get(bytes)
            return bytes
        }
        context!!.flush()
        context!!.submit(false)
        // Rotated: the frame is in the offscreen FBO at logical size.
        val readW = if (display.rotation == 0) display.panelWidth else display.logicalWidth
        val readH = if (display.rotation == 0) display.panelHeight else display.logicalHeight
        val buffer = ByteBuffer.allocateDirect(readW * readH * 4)
            .order(ByteOrder.nativeOrder())
        Sdl.readPixels(buffer, readW, readH, if (display.rotation == 0) 0 else fboId)
        val bytes = ByteArray(readW * readH * 4)
        buffer.rewind()
        buffer.get(bytes)
        // glReadPixels rows are bottom-up; flip to top-down.
        val row = readW * 4
        val flipped = ByteArray(bytes.size)
        for (y in 0 until readH) {
            System.arraycopy(bytes, (readH - 1 - y) * row, flipped, y * row, row)
        }
        return flipped
    }

    /** Non-empty-frame check for proofSmoke: sampled pixels that are not all zero. */
    fun frameNonEmpty(): Boolean {
        val bytes = framePixels()
        var nonZero = 0
        var i = 0
        while (i < bytes.size) {
            if (bytes[i] != 0.toByte() || bytes[i + 1] != 0.toByte() || bytes[i + 2] != 0.toByte()) {
                if (++nonZero > 10) return true
            }
            i += 4 * 16
        }
        return false
    }

    /** Dump the current frame as PNG (diagnostics; JOEY64_PROOF_PNG). */
    fun dumpPng(file: java.io.File) {
        val w = if (raster || display.rotation != 0) display.logicalWidth else display.panelWidth
        val h = if (raster || display.rotation != 0) display.logicalHeight else display.panelHeight
        val info = ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
        val image = org.jetbrains.skia.Image.makeRaster(info, framePixels(), w * 4)
        val data = image.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG) ?: return
        file.parentFile?.mkdirs()
        file.writeBytes(data.bytes)
    }

    /** Release Skia before SDL teardown (design section 9 order). */
    fun close() {
        surface?.close(); surface = null
        renderTarget?.close(); renderTarget = null
        if (fboId != 0) {
            Sdl.deleteFbo(fboTexture, fboId, depthStencilId)
            fboTexture = 0; fboId = 0; depthStencilId = 0
        }
        context?.close(); context = null
    }

    companion object {
        // Skia's GrGLFramebufferFormat for RGBA8.
        const val FRAMEBUFFER_FORMAT_RGBA8 = 0x8058

        /** Native address of a direct buffer (jdk.unsupported; in the runtime allowlist). */
        fun directBufferAddress(buffer: ByteBuffer): Long {
            val unsafeClass = Class.forName("sun.misc.Unsafe")
            val theUnsafe = unsafeClass.getDeclaredField("theUnsafe")
                .apply { isAccessible = true }.get(null)
            val addressField = java.nio.Buffer::class.java.getDeclaredField("address")
            val offset = unsafeClass.getMethod("objectFieldOffset", java.lang.reflect.Field::class.java)
                .invoke(theUnsafe, addressField) as Long
            return unsafeClass.getMethod("getLong", Any::class.java, Long::class.javaPrimitiveType)
                .invoke(theUnsafe, buffer, offset) as Long
        }
    }
}
