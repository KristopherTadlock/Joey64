package com.joeysretro.joey64.video

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.platform.ImageCodec
import com.joeysretro.joey64.platform.ImageSource
import java.io.File

/**
 * The pictures Settings › Video's Sides and Overlay hand to the host, shared
 * through item 4's image codec (item 11 section 6): the Joey64 frame
 * ([PictureCopy.frame] in pixels) and the user's own PNGs from
 * `files/video/images/`. Android's game screen keeps its Canvas draw
 * (PictureImagesAndroid) for the Rubik J64 mark.
 */
object PictureImages {
    /** An image as the host takes it: RGBA8, top row first, not premultiplied. */
    class Rgba(val bytes: ByteArray, val w: Int, val h: Int)

    /** The Joey64 frame at [w] x [h] as host RGBA. */
    fun frame(w: Int, h: Int): Rgba {
        val img = PictureCopy.frame(w, h)
        val bytes = ByteArray(w * h * 4)
        for (i in img.px.indices) {
            val p = img.px[i]
            bytes[i * 4] = (p shr 16).toByte(); bytes[i * 4 + 1] = (p shr 8).toByte()
            bytes[i * 4 + 2] = p.toByte(); bytes[i * 4 + 3] = (p ushr 24).toByte()
        }
        return Rgba(bytes, w, h)
    }

    /** A picked image from images/, at most [maxW] wide, not premultiplied. */
    fun load(codec: ImageCodec, file: File, maxW: Int = 1920): Rgba? = try {
        val bounds = codec.bounds(ImageSource.OfFile(file)) ?: return null
        var sample = 1
        while (bounds.width / (sample * 2) >= maxW) sample *= 2
        codec.decodeRgba(ImageSource.OfFile(file), sample)?.let { Rgba(it.pixels, it.width, it.height) }
    } catch (e: Exception) {
        JLog.e(TAG, "can't read ${file.name}: $e"); null
    } catch (e: OutOfMemoryError) {
        JLog.e(TAG, "${file.name} is too big"); null
    }

    private const val TAG = "Joey64Video"
}
