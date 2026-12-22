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
import org.jetbrains.skia.impl.use
import java.awt.color.ColorSpace
import java.awt.image.IndexColorModel
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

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
    /**
     * The picture at 1/[sample] of its size. A small one is read whole and then made smaller. A big one never is: its
     * pixels are Skia's own memory, which no Java heap limit holds, and a phone's photo is more than a 1 GB handheld has.
     */
    private fun skiaImage(src: ImageSource, sample: Int): Image? {
        val bytes = bytes(src) ?: return null
        return Codec.makeFromData(Data.makeFromBytes(bytes)).use { c ->
            val w = (c.width / sample).coerceAtLeast(1); val h = (c.height / sample).coerceAtLeast(1)
            val read = when {
                sample <= 1 || c.width.toLong() * c.height <= WHOLE_PIXELS -> read(c, c.width, c.height)
                // Only these two of Skia's readers read at another size than the picture's own; JPEG's down to an eighth.
                c.encodedImageFormat == EncodedImageFormat.JPEG || c.encodedImageFormat == EncodedImageFormat.WEBP ->
                    Integer.highestOneBit(minOf(sample, 8)).let { s -> read(c, (c.width + s - 1) / s, (c.height + s - 1) / s) }
                c.encodedImageFormat == EncodedImageFormat.PNG -> everyNth(bytes, sample)
                else -> { JLog.w("Joey64Images", "a ${c.width}x${c.height} ${c.encodedImageFormat} is too big to read"); return null }
            }
            if (read.width == w && read.height == h) read else read.use { scaled(it, w, h) }
        }
    }
    private fun read(c: Codec, w: Int, h: Int): Image = Bitmap().use { bmp ->
        bmp.allocPixels(ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
        c.readPixels(bmp)
        Image.makeFromBitmap(bmp.setImmutable())
    }
    /** A PNG line by line, keeping every [n]th pixel of every [n]th line, as Android does. */
    private fun everyNth(png: ByteArray, n: Int): Image {
        val reader = ImageIO.getImageReadersByFormatName("png").next()
        val small = try {
            reader.input = MemoryCacheImageInputStream(png.inputStream())
            reader.read(0, reader.defaultReadParam.apply { setSourceSubsampling(n, n, 0, 0) })
        } finally { reader.dispose() }
        val row = IntArray(small.width)
        val rgba = ByteArray(small.width * small.height * 4)
        // getRGB takes a grey picture's values for linear light and brightens them: those are read as they are.
        val grey = small.raster.takeIf { small.colorModel.colorSpace.type == ColorSpace.TYPE_GRAY && small.colorModel !is IndexColorModel }
        val depth = small.colorModel.getComponentSize(0) - 8
        val alpha = IntArray(small.width) { 255 shl depth }
        var at = 0
        for (y in 0 until small.height) {
            if (grey == null) small.getRGB(0, y, small.width, 1, row, 0, small.width)
            else {
                grey.getSamples(0, y, small.width, 1, 0, row)
                if (grey.numBands > 1) grey.getSamples(0, y, small.width, 1, 1, alpha)
                for (x in row.indices) row[x] = (row[x] shr depth) * 0x10101 or (alpha[x] shr depth shl 24)
            }
            for (p in row) {
                rgba[at++] = (p shr 16).toByte(); rgba[at++] = (p shr 8).toByte(); rgba[at++] = p.toByte(); rgba[at++] = (p ushr 24).toByte()
            }
        }
        return Image.makeRaster(ImageInfo(small.width, small.height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL), rgba, small.width * 4)
    }
    private fun scaled(src: Image, w: Int, h: Int): Image = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h).use { surface ->
        surface.canvas.drawImageRect(src, org.jetbrains.skia.Rect.makeWH(src.width.toFloat(), src.height.toFloat()),
            org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.LINEAR, null, true)
        surface.makeImageSnapshot()
    }
    override fun decode(src: ImageSource, sample: Int): ImageBitmap? =
        runCatching { skiaImage(src, sample)?.use { it.toComposeImageBitmap() } }.onFailure { JLog.w("Joey64Images", "picture: $it") }.getOrNull()
    override fun decodeRgba(src: ImageSource, sample: Int): Rgba? = runCatching {
        skiaImage(src, sample)?.use { img -> Bitmap().use { bmp ->
            bmp.allocPixels(ImageInfo(img.width, img.height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL))
            if (img.readPixels(bmp, 0, 0)) bmp.readPixels()?.let { Rgba(img.width, img.height, it) } else null
        } }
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

    private companion object {
        /** 16 MB of pixels: more than any screen or cover. */
        const val WHOLE_PIXELS = 4L shl 20
    }
}
