package com.joeysretro.joey64.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.joeysretro.joey64.JLog
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.SamplingMode

/** ImageCodec over Skia/Skiko (design §10); failures answer null like BitmapFactory. */
class SkiaImageCodec : ImageCodec {
    private fun bytes(src: ImageSource): ByteArray? = runCatching {
        when (src) {
            is ImageSource.OfFile -> src.file.readBytes()
            is ImageSource.OfBytes -> src.bytes
            is ImageSource.OfStream -> src.open()?.use { it.readBytes() }
        }
    }.getOrNull()
    private fun codec(src: ImageSource): Codec? = bytes(src)?.let {
        runCatching { Codec.makeFromData(Data.makeFromBytes(it)) }.getOrNull() }
    override fun bounds(src: ImageSource): ImageSize? = codec(src)?.let { ImageSize(it.width, it.height) }
    /** Read whole and then made smaller: Skia's PNG reader refuses any other size than the picture's own. */
    private fun skiaImage(src: ImageSource, sample: Int): Image? {
        val c = codec(src) ?: return null
        val bmp = Bitmap(); bmp.allocPixels(ImageInfo(c.width, c.height, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
        c.readPixels(bmp)
        val whole = Image.makeFromBitmap(bmp.setImmutable())
        return if (sample <= 1) whole else scaled(whole, (c.width / sample).coerceAtLeast(1), (c.height / sample).coerceAtLeast(1))
    }
    private fun scaled(src: Image, w: Int, h: Int): Image {
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h)
        surface.canvas.drawImageRect(src, org.jetbrains.skia.Rect.makeWH(src.width.toFloat(), src.height.toFloat()),
            org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.LINEAR, null, true)
        return surface.makeImageSnapshot()
    }
    override fun decode(src: ImageSource, sample: Int): ImageBitmap? =
        runCatching { skiaImage(src, sample)?.toComposeImageBitmap() }.onFailure { JLog.w("Joey64Images", "picture: $it") }.getOrNull()
    override fun decodeRgba(src: ImageSource, sample: Int): Rgba? = runCatching {
        val img = skiaImage(src, sample) ?: return null
        val bmp = Bitmap(); bmp.allocPixels(ImageInfo(img.width, img.height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL))
        if (!img.readPixels(bmp, 0, 0)) return null
        Rgba(img.width, img.height, bmp.readPixels() ?: return null)
    }.getOrNull()
    override fun fromRgba(w: Int, h: Int, rgba: ByteArray, offset: Int): ImageBitmap {
        val bmp = Bitmap(); bmp.allocPixels(ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL))
        val row = w * 4
        val data = if (offset == 0 && rgba.size == row * h) rgba else rgba.copyOfRange(offset, offset + row * h)
        bmp.installPixels(ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL), data, row)
        return Image.makeFromBitmap(bmp).toComposeImageBitmap()
    }
    override fun scale(img: ImageBitmap, w: Int, h: Int): ImageBitmap {
        val src = Image.makeFromBitmap(img.asSkiaBitmap())
        return scaled(src, w, h).toComposeImageBitmap()
    }
    override fun encode(img: ImageBitmap, format: ImageCodec.Format): ByteArray {
        val src = Image.makeFromBitmap(img.asSkiaBitmap())
        val data = when (format) {
            ImageCodec.Format.Jpeg90 -> src.encodeToData(EncodedImageFormat.JPEG, 90)
            ImageCodec.Format.Png -> src.encodeToData(EncodedImageFormat.PNG)
        } ?: throw IllegalStateException("image encode failed")
        return data.bytes
    }
}
