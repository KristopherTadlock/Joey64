package com.joeysretro.joey64.linux.video

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import com.joeysretro.joey64.platform.ImageCodec
import com.joeysretro.joey64.platform.ImageSource
import com.joeysretro.joey64.platform.SkiaImageCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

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
}
