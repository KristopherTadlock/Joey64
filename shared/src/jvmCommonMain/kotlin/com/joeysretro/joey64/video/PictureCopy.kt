package com.joeysretro.joey64.video

import com.joeysretro.joey64.Capped
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.platform.ImageSource
import java.io.File
import kotlin.math.roundToInt

/**
 * Settings › Video's Sides/Overlay pictures, shared (item 8): the Joey64 frame drawn in pixels
 * (Android's PictureImages.frame draws the same with Canvas and the Rubik J64 mark for the game;
 * here the mark is a small bitmap font, so the preview matches on both), and the user's own PNGs
 * copied into `files/video/images/` when picked.
 */
object PictureCopy {
    private const val TAG = "Joey64Video"

    /** The Joey64 frame at [w] x [h] as preview pixels: navy gradient, faint gold stripes, the J64 mark. */
    fun frame(w: Int, h: Int): LookPreview.Img {
        val px = IntArray(w * h)
        val top = intArrayOf(0x1A, 0x24, 0x48)
        val bottom = intArrayOf(0x0B, 0x11, 0x28)
        // linear-gradient(160deg, #1A2448, #0B1128 70%): along (0.34w, h), as the Android draw.
        val gx = w * 0.34f; val gy = h.toFloat()
        val glen2 = gx * gx + gy * gy
        val s = h / 1080f * 1.6f
        val period = 12f * s
        val stripe = 2f * s
        for (y in 0 until h) for (x in 0 until w) {
            val t = ((x * gx + y * gy) / glen2).coerceIn(0f, 1f) / 0.7f
            val tt = t.coerceIn(0f, 1f)
            var r = (top[0] + (bottom[0] - top[0]) * tt).roundToInt()
            var g = (top[1] + (bottom[1] - top[1]) * tt).roundToInt()
            var b = (top[2] + (bottom[2] - top[2]) * tt).roundToInt()
            // Faint stripes at 135 degrees: 2 px of the gold at 5% every 12 px (at a 1080-line screen).
            val along = ((x - y).toFloat() % period + period) % period
            if (along < stripe) {
                val a = 0x0D / 255f
                r = (r * (1 - a) + 0xF9 * a).roundToInt()
                g = (g * (1 - a) + 0xD0 * a).roundToInt()
                b = (b * (1 - a) + 0x36 * a).roundToInt()
            }
            px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        drawMark(px, w, h)
        return LookPreview.Img(px, w, h)
    }

    // The J64 mark, bottom left, gold: 5x7 glyphs scaled to the Android text size (h * 0.034), sheared italic.
    private val GLYPHS = mapOf(
        'J' to listOf("..###", "...#.", "...#.", "...#.", "#..#.", "#..#.", ".##.."),
        '6' to listOf(".##..", "#....", "#....", "####.", "#...#", "#...#", ".###."),
        '4' to listOf("...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."),
    )

    private fun drawMark(px: IntArray, w: Int, h: Int) {
        val textH = (h * 0.034f).coerceAtLeast(7f)
        val cell = textH / 7f
        val gold = (0xFF shl 24) or 0xF9D036
        var penX = h * 0.03f
        val baseY = h - h * 0.03f
        for (ch in "J64") {
            val glyph = GLYPHS[ch] ?: continue
            for (row in glyph.indices) for (col in glyph[row].indices) {
                if (glyph[row][col] != '#') continue
                val shear = (6 - row) * cell * 0.18f
                val x0 = (penX + col * cell + shear).toInt()
                val y0 = (baseY - textH + row * cell).toInt()
                val x1 = (penX + (col + 1) * cell + shear).toInt().coerceAtLeast(x0 + 1)
                val y1 = (baseY - textH + (row + 1) * cell).toInt().coerceAtLeast(y0 + 1)
                for (y in y0 until y1) if (y in 0 until h) for (x in x0 until x1) if (x in 0 until w) px[y * w + x] = gold
            }
            penX += 6 * cell
        }
    }

    /**
     * Copies a picked image into images/ and returns its name there, or null if it isn't a picture.
     * Reads the whole pick: call off the main thread. Same naming as Android's copyIn always had.
     */
    fun copyIn(platform: JoeyPlatform, ref: String, store: PictureStore): String? {
        var part: File? = null
        return try {
            val picked = platform.storage.pickedFile(ref)?.first
                ?.let { com.joeysretro.joey64.controls.ControlsStore.safe(it) }
                ?.takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "image.png"
            store.imagesDir.mkdirs()
            val tmp = File.createTempFile("pick", ".part", store.imagesDir).also { part = it }
            platform.storage.openRead(ref)?.use { input ->
                tmp.outputStream().use { Capped.copy(input, it, Capped.PICKED_FILE, "The picked image") }
            } ?: throw java.io.IOException("can't open")
            val bounds = platform.codec.bounds(ImageSource.OfFile(tmp))
            if (bounds == null || bounds.width <= 0 || bounds.height <= 0) { tmp.delete(); return null }
            val name = freeName(store.imagesDir, picked, tmp)
            val f = File(store.imagesDir, name)
            if (f.exists()) { tmp.delete(); return name }
            if (!tmp.renameTo(f)) throw java.io.IOException("can't rename")
            name
        } catch (e: Exception) {
            part?.delete()
            JLog.e(TAG, "can't copy the picked image: $e"); null
        }
    }

    /** [want] or "want (2).ext" and on: the first name in [dir] free or already holding [data]'s bytes. */
    fun freeName(dir: File, want: String, data: File): String {
        val dot = want.lastIndexOf('.').takeIf { it > 0 } ?: want.length
        val stem = want.substring(0, dot)
        val ext = want.substring(dot)
        val here = com.joeysretro.joey64.launcher.storage.DirSpace(dir)
        var n = 1
        while (true) {
            val name = if (n == 1) want else "$stem ($n)$ext"
            val f = File(dir, name)
            if (!f.exists()) return name
            if (f.isFile && com.joeysretro.joey64.launcher.storage.FileCopy.sameContent(here, listOf(name), here, listOf(data.name))) return name
            n++
        }
    }
}
