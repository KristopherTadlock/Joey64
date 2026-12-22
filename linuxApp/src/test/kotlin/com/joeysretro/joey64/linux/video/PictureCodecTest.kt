package com.joeysretro.joey64.linux.video

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import com.joeysretro.joey64.platform.ImageCodec
import com.joeysretro.joey64.platform.ImageSource
import com.joeysretro.joey64.platform.SkiaImageCodec
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A state's picture: the game's pixels to a PNG and back to the screen. */
class PictureCodecTest {
    @Test fun `a picture comes back as it was`() {
        val codec = SkiaImageCodec()
        val (w, h) = 640 to 480
        // Red left, green right, and a header before them, as a capture has.
        val rgba = ByteArray(8 + w * h * 4)
        for (i in 0 until w * h) {
            rgba[8 + 4 * i + if (i % w < w / 2) 0 else 1] = -1
            rgba[8 + 4 * i + 3] = -1
        }
        val png = codec.encode(codec.fromRgba(w, h, rgba, 8), ImageCodec.Format.Png)
        for (sample in 1..2) {
            val back = assertNotNull(codec.decode(ImageSource.OfBytes(png), sample), "decoded by $sample")
            assertEquals(w / sample to h / sample, back.width to back.height)
            val px = back.toPixelMap()
            assertEquals(Color.Red, px[1, 1])
            assertEquals(Color.Green, px[back.width - 2, back.height - 2])
        }
        val raw = assertNotNull(codec.decodeRgba(ImageSource.OfBytes(png), 1))
        assertEquals(listOf<Byte>(-1, 0, 0, -1), raw.pixels.take(4))
        val small = codec.scale(codec.fromRgba(w, h, rgba, 8), 320, 240).toPixelMap()
        assertEquals(Color.Green, small[318, 238])
    }

    /** A [w] x [h] PNG, its left half [left] and the rest [right], written a line at a time. */
    private fun png(w: Int, h: Int, colourType: Int, left: ByteArray, right: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        fun chunk(name: String, body: ByteArray) {
            data.writeInt(body.size)
            val named = name.toByteArray() + body
            data.write(named); data.writeInt(CRC32().apply { update(named) }.value.toInt())
        }
        data.write(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))
        chunk("IHDR", ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(colourType.toByte()).array())
        val line = byteArrayOf(0) + ByteArray(w * left.size) { (if (it / left.size < w / 2) left else right)[it % left.size] }
        val packed = ByteArrayOutputStream()
        DeflaterOutputStream(packed).use { z -> repeat(h) { z.write(line) } }
        chunk("IDAT", packed.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }
    private fun rgb(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** The most memory this process has had since this was made, less what it had then, in MB; null: not on Linux. */
    private class Peak {
        private val before: Long?
        init {
            val reset = File("/proc/self/clear_refs")
            before = if (reset.exists()) { System.gc(); reset.writeText("5"); peak() } else null
        }
        private fun peak() = File("/proc/self/status").readLines().first { it.startsWith("VmHWM") }.filter(Char::isDigit).toLong() / 1024
        fun mb(): Long? = before?.let { peak() - it }
    }

    /** 256 MB as pixels: a photo as a cover or a frame may not take a 1 GB handheld down. */
    @Test fun `a big picture is never whole in memory`() {
        val codec = SkiaImageCodec()
        for ((kind, of) in listOf(
            "RGB" to png(8000, 8000, 2, rgb(200, 40, 0), rgb(0, 100, 255)),
            "RGBA" to png(8000, 8000, 6, rgb(200, 40, 0, 255), rgb(0, 100, 255, 255)),
            "grey" to png(8000, 8000, 0, rgb(100), rgb(30)))) {
            assertEquals(8000, codec.bounds(ImageSource.OfBytes(of))?.width)
            val peak = Peak()
            val back = assertNotNull(codec.decodeRgba(ImageSource.OfBytes(of), 16), kind)
            peak.mb()?.let { assertTrue(it < 128, "$kind took $it MB") }
            assertEquals(500 to 500, back.width to back.height)
            fun at(x: Int, y: Int) = (0 until 4).map { back.pixels[(y * 500 + x) * 4 + it].toInt() and 255 }
            assertEquals(if (kind == "grey") listOf(100, 100, 100, 255) else listOf(200, 40, 0, 255), at(10, 10), kind)
            assertEquals(if (kind == "grey") listOf(30, 30, 30, 255) else listOf(0, 100, 255, 255), at(490, 490), kind)
        }
    }

    @Test fun `a big JPEG is read at the size asked for`() {
        val codec = SkiaImageCodec()
        val photo = BufferedImage(4001, 2999, BufferedImage.TYPE_3BYTE_BGR)
        photo.createGraphics().apply { color = java.awt.Color.RED; fillRect(0, 0, 2000, 2999); dispose() }
        val jpeg = ByteArrayOutputStream().also { assertTrue(ImageIO.write(photo, "jpg", it)) }.toByteArray()
        for ((sample, size) in listOf(1 to (4001 to 2999), 2 to (2000 to 1499), 4 to (1000 to 749), 16 to (250 to 187))) {
            val back = assertNotNull(codec.decode(ImageSource.OfBytes(jpeg), sample), "by $sample")
            assertEquals(size, back.width to back.height)
            val px = back.toPixelMap()
            assertTrue(px[5, 5].red > 0.9f && px[5, 5].green < 0.1f, "by $sample: ${px[5, 5]}")
            assertTrue(px[back.width - 5, 5].red < 0.1f, "by $sample")
        }
    }
}
