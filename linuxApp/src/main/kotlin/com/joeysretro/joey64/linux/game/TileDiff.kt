package com.joeysretro.joey64.linux.game

import java.nio.ByteBuffer

/**
 * Dirty 64x64 tiles between the slot being published and the last published
 * slot (design 03 section 4), as the word mask the native layer ORs into its
 * pending mask. Pure, so the tile maths is unit-tested without a renderer.
 */
object TileDiff {
    const val TILE = 64

    fun tilesX(width: Int) = (width + TILE - 1) / TILE
    fun tilesY(height: Int) = (height + TILE - 1) / TILE
    fun words(width: Int, height: Int) = (tilesX(width) * tilesY(height) + 63) / 64

    /** All tiles dirty (first publish, resize, visibility return). */
    fun all(width: Int, height: Int): LongArray {
        val out = LongArray(words(width, height)) { -1L }
        val excess = out.size * 64 - tilesX(width) * tilesY(height)
        if (excess > 0) out[out.size - 1] = -1L ushr excess
        return out
    }

    /**
     * Tiles whose pixels differ between [current] and [previous] (RGBA8,
     * row-major, [width]x[height]). A null previous means everything is dirty.
     */
    fun diff(current: ByteBuffer, previous: ByteBuffer?, width: Int, height: Int): LongArray {
        if (previous == null) return all(width, height)
        val out = LongArray(words(width, height))
        val tx = tilesX(width)
        for (ty in 0 until tilesY(height)) {
            val y0 = ty * TILE
            val y1 = minOf(y0 + TILE, height)
            for (tileX in 0 until tx) {
                val x0 = tileX * TILE
                val x1 = minOf(x0 + TILE, width)
                if (tileDiffers(current, previous, width, x0, x1, y0, y1)) {
                    val index = ty * tx + tileX
                    out[index / 64] = out[index / 64] or (1L shl (index % 64))
                }
            }
        }
        return out
    }

    private fun tileDiffers(
        current: ByteBuffer, previous: ByteBuffer, width: Int,
        x0: Int, x1: Int, y0: Int, y1: Int,
    ): Boolean {
        // Whole rows compare as longs first: an unchanged card row is one
        // compare per 2 pixels, and most tiles are unchanged most frames.
        for (y in y0 until y1) {
            var offset = (y * width + x0) * 4
            val end = (y * width + x1) * 4
            while (offset + 8 <= end) {
                if (current.getLong(offset) != previous.getLong(offset)) return true
                offset += 8
            }
            while (offset < end) {
                if (current.get(offset) != previous.get(offset)) return true
                offset++
            }
        }
        return false
    }
}
