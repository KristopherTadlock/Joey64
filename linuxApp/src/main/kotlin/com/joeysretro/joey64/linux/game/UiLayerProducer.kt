package com.joeysretro.joey64.linux.game

import androidx.compose.ui.graphics.Canvas
import com.joeysretro.joey64.linux.shell.SkiaTarget
import androidx.compose.ui.graphics.asComposeCanvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Rasterises the in-game UI into the UI layer on the shell thread (design 03
 * section 4): acquire a slot, Skia raster over its direct buffer (premultiplied
 * RGBA8, no copy), tile-diff against the last published slot, publish the
 * dirty mask. The scene never touches GL or Vulkan. Item 10 supplies the
 * content; until then [render] draws whatever the caller gives it.
 *
 * The layer is invisible -- and nothing renders, uploads or composites --
 * whenever no in-game UI is up.
 */
class UiLayerProducer(
    private val width: Int,
    private val height: Int,
    private val render: (Canvas, Long) -> Unit,
    private val bridge: Bridge = NativeBridge,
) {
    /** Seam over the JNI so the producer logic is testable on the host. */
    interface Bridge {
        fun configure(w: Int, h: Int): Boolean
        fun buffer(slot: Int): ByteBuffer?
        fun acquire(): Int
        fun publish(slot: Int, dirtyTiles: LongArray)
        fun setVisible(visible: Boolean)
        fun clear()
    }

    object NativeBridge : Bridge {
        override fun configure(w: Int, h: Int) = UiLayerBridge.configure(w, h)
        override fun buffer(slot: Int) = UiLayerBridge.buffer(slot)
        override fun acquire() = UiLayerBridge.acquire()
        override fun publish(slot: Int, dirtyTiles: LongArray) =
            UiLayerBridge.publish(slot, dirtyTiles)
        override fun setVisible(visible: Boolean) = UiLayerBridge.setVisible(visible)
        override fun clear() = UiLayerBridge.clear()
    }

    private val surfaces = arrayOfNulls<Surface>(3)
    private val buffers = arrayOfNulls<ByteBuffer>(3)
    private var lastPublishedSlot = -1

    var visible: Boolean = false
        private set

    fun open(): Boolean = bridge.configure(width, height)

    fun setVisible(visible: Boolean) {
        this.visible = visible
        bridge.setVisible(visible)
        if (!visible) lastPublishedSlot = -1 // next show uploads everything
    }

    /**
     * Render and publish one frame. Returns false when invisible or no slot
     * is free (the renderer holds two; the newest published is the third --
     * acquire still succeeds by design, so false means a broken bridge).
     */
    fun produce(nanoTime: Long): Boolean {
        if (!visible) return false
        val slot = bridge.acquire()
        if (slot !in 0..2) return false
        val buffer = buffers[slot] ?: bridge.buffer(slot)?.also {
            it.order(ByteOrder.nativeOrder())
            buffers[slot] = it
        } ?: return false
        val surface = surfaces[slot] ?: Surface.makeRasterDirect(
            ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL),
            SkiaTarget.directBufferAddress(buffer), width * 4,
        ).also { surfaces[slot] = it }
        surface.canvas.clear(0)
        render(surface.canvas.asComposeCanvas(), nanoTime)
        surface.flushAndSubmit()
        val previous = if (lastPublishedSlot in 0..2 && lastPublishedSlot != slot) {
            buffers[lastPublishedSlot]
        } else {
            null
        }
        bridge.publish(slot, TileDiff.diff(buffer, previous, width, height))
        lastPublishedSlot = slot
        return true
    }

    /** Release Skia surfaces before the layer is cleared (teardown order). */
    fun close() {
        setVisible(false)
        surfaces.forEach { it?.close() }
        surfaces.fill(null)
        buffers.fill(null)
        lastPublishedSlot = -1
        bridge.clear()
    }
}
