package com.joeysretro.joey64.launcher.boxart

import com.joeysretro.joey64.platform.ImageSource
import com.joeysretro.joey64.platform.Platform
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Decoded covers for the grid, kept in memory by file (the platform's image
 * budget: an eighth of Android's heap, the tier's size on Linux; a 512 x 357
 * cover is ~730 KB), so scrolling back doesn't decode again. Item 7 section
 * 6: a size-bounded LRU by decoded bytes over the image codec.
 */
object CoverImages {
    /** A byte-bounded LRU: evicts least-recently-used until within [budget]. */
    internal class ByteLru(private val budget: () -> Long) {
        private val map = LinkedHashMap<String, ImageBitmap>(64, 0.75f, true)
        private var bytes = 0L
        @Synchronized fun get(key: String): ImageBitmap? = map[key]
        @Synchronized fun put(key: String, value: ImageBitmap) {
            map.remove(key)?.let { bytes -= sizeOf(it) }
            map[key] = value; bytes += sizeOf(value)
            val cap = budget()
            val it = map.entries.iterator()
            while (bytes > cap && map.size > 1 && it.hasNext()) {
                val e = it.next(); bytes -= sizeOf(e.value); it.remove()
            }
        }
        @Synchronized fun bytes(): Long = bytes
        @Synchronized fun size(): Int = map.size
        private fun sizeOf(v: ImageBitmap) = v.width.toLong() * v.height * 4
    }
    private val cache = ByteLru { Platform.parts?.imageBudget ?: (32L * 1024 * 1024) }

    private val keys = CoverKeys()

    fun cached(file: File): ImageBitmap? = cache.get(keys.key(file))

    fun replaced(file: File) {
        keys.replaced(file)
        changed()
    }

    suspend fun load(file: File): ImageBitmap? {
        // A decode started before a replacement must never populate the replacement's cache key.
        val key = keys.key(file)
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            Platform.parts?.imageCodec?.decode(ImageSource.OfFile(file))?.also { cache.put(key, it) }
        }
    }

    /**
     * Goes up when a box art run has written covers. A tile's file is the same path when its cover is replaced
     * (Joey64's own cover over ScreenScraper's), and its game row doesn't change, so nothing made the tile look
     * again: the old picture stayed until the app restarted (Thor 2026-11-12, Sands of Time). [rememberCover] reads it.
     */
    val version = androidx.compose.runtime.mutableIntStateOf(0)

    fun changed() { version.intValue++ }
}

/** [file]'s picture, null while it loads or when it can't be read. */
@Composable
fun rememberCover(file: File?): State<ImageBitmap?> {
    val version = CoverImages.version.intValue
    return produceState(file?.let { CoverImages.cached(it) }, file, version) {
        // A new key keeps the old picture until it's set: set it each time, so No box art (null)
        // or a new image doesn't leave the last cover up. A replaced file keeps the old picture until the new one is
        // decoded, so it doesn't blink.
        if (file == null) { value = null; return@produceState }
        value = CoverImages.cached(file) ?: CoverImages.load(file)
    }
}
