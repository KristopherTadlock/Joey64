package com.joeysretro.joey64.linux.game

import java.io.File
import java.nio.ByteBuffer

/**
 * The UI layer in the host library (design 03 section 4): a triple-buffered
 * premultiplied RGBA8 layer at logical size, rasterised by the shell thread
 * into direct buffers and composited by whichever renderer is presenting.
 * Android never configures it. Loaded from the same native dir as the shell;
 * [available] is false in the proof dist, which ships no host library.
 */
object UiLayerBridge {
    val available: Boolean = runCatching {
        val dir = System.getProperty("joey64.nativeDir") ?: System.getenv("JOEY64_NATIVE_DIR")
        val lib = dir?.let { File(it, "libjoey64host.so") }
        if (lib != null && lib.isFile) {
            System.load(lib.absolutePath)
            true
        } else {
            false
        }
    }.getOrDefault(false)

    external fun configure(w: Int, h: Int): Boolean
    external fun buffer(slot: Int): ByteBuffer?
    external fun acquire(): Int
    external fun publish(slot: Int, dirtyTiles: LongArray)
    external fun setVisible(visible: Boolean)
    external fun clear()
    external fun gen(): Int
}
