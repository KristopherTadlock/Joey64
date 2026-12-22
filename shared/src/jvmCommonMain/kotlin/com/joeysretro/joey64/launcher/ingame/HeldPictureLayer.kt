package com.joeysretro.joey64.launcher.ingame

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/** Where the held picture sits, in panel pixels (NativeBridge.pictureRect's rectangle). */
data class HeldRect(val x: Int, val y: Int, val w: Int, val h: Int)

/**
 * The held picture (item 10 section 10): [image] cut by [cut] (left, top, right, bottom border the
 * game won't show) and placed at [rect] on black, [alpha] for the 120 ms fade into the game.
 */
data class HeldPictureFrame(
    val image: ImageBitmap,
    val rect: HeldRect,
    val cut: List<Int> = listOf(0, 0, 0, 0),
    val alpha: Float = 1f,
) {
    companion object {
        /** The longest it stays: a start that never gets its frames isn't covered for good. */
        const val MAX_MS = 10_000L
        const val FADE_MS = 120L
    }
}

/** The held picture layer (item 10 layer 1, under everything: it stands in for the game picture). */
@Composable
fun HeldPictureLayer(frame: HeldPictureFrame, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    Box(modifier.fillMaxSize().background(Color.Black).alpha(frame.alpha.coerceIn(0f, 1f))) {
        val (cl, ct, cr, cb) = (frame.cut + listOf(0, 0, 0, 0)).take(4)
        val kw = frame.image.width - cl - cr
        val kh = frame.image.height - ct - cb
        val cropped = kw > 0 && kh > 0 && (cl != 0 || ct != 0 || cr != 0 || cb != 0)
        Canvas(
            Modifier
                .offset { IntOffset(frame.rect.x, frame.rect.y) }
                .size(with(density) { frame.rect.w.toDp() }, with(density) { frame.rect.h.toDp() })
        ) {
            drawImage(
                image = frame.image,
                srcOffset = if (cropped) IntOffset(cl, ct) else IntOffset.Zero,
                srcSize = if (cropped) IntSize(kw, kh) else IntSize(frame.image.width, frame.image.height),
                dstSize = IntSize(size.width.toInt(), size.height.toInt()),
            )
        }
    }
}
