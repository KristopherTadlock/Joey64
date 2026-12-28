package com.joeysretro.joey64.linux.proof

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.launcher.components.coverSelection
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.components.pressable
import com.joeysretro.joey64.launcher.components.rememberFocusState
import com.joeysretro.joey64.launcher.components.revealWholeOnFocus
import com.joeysretro.joey64.launcher.layout.LocalScreenLayout
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.io.File

/**
 * The library grid prototype (design section 6): a deliberate throwaway
 * copy of GamesGrid/GameTile's parameters and structure, because the real
 * screen moves to :shared in item 7, after this gate. Deleted then; item 7
 * repeats the scroll/RSS measurements on the real screen.
 *
 * Data is the fixture folder JOEY64_PROOF_LIBRARY=<dir> (games.tsv, one
 * title per line; covers/NNNN.png), built by tools/make-proof-library.py.
 * Without a fixture, 500 synthetic titles with generated covers stand in.
 * Only for the tests: until 0.2.18-linux2 every start of the program made it
 * and loaded its fonts, though the real library is what it shows.
 */
class ProofGame(val title: String, val coverFile: File?)

fun loadProofGames(): List<ProofGame> {
    val dir = System.getenv("JOEY64_PROOF_LIBRARY")?.let(::File)
    if (dir != null && File(dir, "games.tsv").isFile) {
        return File(dir, "games.tsv").readLines().filter { it.isNotBlank() }
            .mapIndexed { i, title ->
                ProofGame(title.trim(), File(dir, "covers/%04d.png".format(i)).takeIf { it.isFile })
            }
    }
    return (0 until 500).map { ProofGame("Proof Game %03d".format(it + 1), null) }
}

/** Decoded-cover LRU, capped by tier (design section 7). Proof-only. */
class CoverCache(private val cap: Int) {
    private val cache = object : LinkedHashMap<Int, ImageBitmap>(cap, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ImageBitmap>) = size > cap
    }

    @Synchronized fun get(index: Int): ImageBitmap? = cache[index]
    @Synchronized fun put(index: Int, bitmap: ImageBitmap) { cache[index] = bitmap }
    @Synchronized fun size(): Int = cache.size
}

fun coverCacheCap(): Int = when (System.getenv("JOEY64_TIER")?.lowercase()) {
    "constrained" -> 48
    "roomy" -> 240
    else -> 120
}

/** Decode (or synthesize) one cover at tile size, off the shell thread. */
suspend fun decodeCover(game: ProofGame, index: Int, widthPx: Int): ImageBitmap? =
    withContext(Dispatchers.IO) {
        runCatching {
            val image = if (game.coverFile != null) {
                Image.makeFromEncoded(game.coverFile.readBytes())
            } else {
                syntheticCover(index)
            }
            val heightPx = (widthPx / 1.45f).toInt().coerceAtLeast(1)
            val surface = Surface.makeRaster(
                ImageInfo(widthPx, heightPx, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
            surface.canvas.drawImageRect(
                image,
                org.jetbrains.skia.Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
                org.jetbrains.skia.Rect.makeWH(widthPx.toFloat(), heightPx.toFloat()),
                org.jetbrains.skia.SamplingMode.LINEAR, null, true)
            val snapshot = surface.makeImageSnapshot()
            val bitmap = org.jetbrains.skia.Bitmap()
            bitmap.allocPixels(ImageInfo(widthPx, heightPx, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
            check(snapshot.readPixels(bitmap, 0, 0)) { "cover readPixels failed" }
            bitmap.asComposeImageBitmap()
        }.getOrNull()
    }

private fun syntheticCover(index: Int): Image {
    val w = 290; val h = 200
    val surface = Surface.makeRaster(ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
    val hue = (index * 47) % 360
    val paint = org.jetbrains.skia.Paint().apply {
        color = hsvToArgb(hue.toFloat(), 0.55f, 0.75f)
    }
    surface.canvas.drawRect(org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), paint)
    paint.color = hsvToArgb(((hue + 140) % 360).toFloat(), 0.6f, 0.5f)
    surface.canvas.drawCircle(w * 0.72f, h * 0.32f, 52f, paint)
    paint.color = 0x66000000
    surface.canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(0f, h * 0.78f, w.toFloat(), h * 0.22f), paint)
    return surface.makeImageSnapshot()
}

private fun hsvToArgb(h: Float, s: Float, v: Float): Int {
    val c = v * s
    val x = c * (1 - kotlin.math.abs((h / 60f) % 2 - 1))
    val m = v - c
    val (r, g, b) = when {
        h < 60 -> Triple(c, x, 0f); h < 120 -> Triple(x, c, 0f)
        h < 180 -> Triple(0f, c, x); h < 240 -> Triple(0f, x, c)
        h < 300 -> Triple(x, 0f, c); else -> Triple(c, 0f, x)
    }
    fun ch(f: Float) = ((f + m) * 255).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
}

@Composable
fun ProofLibrary(
    games: List<ProofGame>,
    fonts: ProofFonts,
    state: ProofState,
    modifier: Modifier = Modifier,
    onPlay: (ProofGame) -> Unit,
) {
    val cols = LocalScreenLayout.current.boxArtColumns
    state.columns = cols
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val cache = remember { CoverCache(coverCacheCap()) }
    var pendingFocus by remember { mutableIntStateOf(-1) }

    fun goTo(index: Int) {
        if (index !in games.indices) return
        pendingFocus = index
        scope.launch {
            val visible = gridState.layoutInfo.visibleItemsInfo
            if (visible.none { it.index == index }) {
                gridState.scrollToItem((index / cols) * cols)
            }
        }
    }
    state.goTo = ::goTo

    LazyVerticalGrid(
        columns = GridCells.Fixed(cols),
        state = gridState,
        // GamesGrid's parameters (LibraryScreen.kt:580-586).
        contentPadding = PaddingValues(
            start = JoeyTheme.spacing.margin, end = JoeyTheme.spacing.margin,
            top = 11.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier.fillMaxSize()
            .onFocusChanged { state.gridFocused = it.hasFocus }
            .focusGroup()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val from = state.focusedIndex
                when (event.key) {
                    Key.DirectionDown -> {
                        val to = when {
                            from + cols < games.size -> from + cols
                            from / cols < (games.size - 1) / cols -> games.size - 1
                            else -> return@onPreviewKeyEvent true
                        }
                        goTo(to); true
                    }
                    Key.DirectionUp -> {
                        if (from < cols) false // top row: up to the rail
                        else { goTo(from - cols); true }
                    }
                    Key.DirectionLeft -> {
                        if (from % cols == 0) false else { goTo(from - 1); true }
                    }
                    Key.DirectionRight -> {
                        if (from % cols == cols - 1 || from + 1 >= games.size) false
                        else { goTo(from + 1); true }
                    }
                    else -> false
                }
            },
    ) {
        itemsIndexed(games, key = { i, _ -> i }) { i, game ->
            ProofTile(
                game = game, index = i, fonts = fonts, cache = cache,
                pendingFocus = pendingFocus == i,
                onFocus = { focused ->
                    if (focused) {
                        state.focusedIndex = i
                        if (pendingFocus == i) pendingFocus = -1
                    }
                },
                modifier = Modifier.initialFocus(i == state.focusedIndex.coerceAtLeast(0) && i == 0),
            ) { onPlay(game) }
        }
    }
}

@Composable
private fun ProofTile(
    game: ProofGame,
    index: Int,
    fonts: ProofFonts,
    cache: CoverCache,
    pendingFocus: Boolean,
    onFocus: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val c = JoeyTheme.colors
    val (source, focused) = rememberFocusState()
    val requester = remember { FocusRequester() }
    LaunchedEffect(focused) { onFocus(focused) }
    LaunchedEffect(pendingFocus) {
        if (pendingFocus) runCatching { requester.requestFocus() }
    }
    var cover by remember(index) { mutableStateOf(cache.get(index)) }
    LaunchedEffect(index) {
        if (cover == null) {
            cover = decodeCover(game, index, widthPx = 232)
            cover?.let { cache.put(index, it) }
        }
    }
    val shape = RoundedCornerShape(4.dp)
    Column(modifier.fillMaxWidth().revealWholeOnFocus()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.45f)
                .coverSelection(focused)
                .background(c.chip, shape)
                .focusRequester(requester)
                .pressable(source, onClick = onClick)
                .semantics { contentDescription = game.title },
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = cover
            if (bitmap != null) {
                Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(shape))
            } else {
                Text(game.title, style = JoeyTheme.type.tile.copy(fontFamily = fonts.body),
                    color = c.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(10.dp))
            }
        }
        Text(
            game.title,
            style = JoeyTheme.type.note.copy(fontFamily = fonts.body),
            color = if (focused) c.gold else c.textSecondary,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = JoeyTheme.spacing.coverNameGap, start = 2.dp, end = 2.dp),
        )
    }
}

/** Rubik loaded from lib/fonts (design section 6); item 4's resFontFamily replaces this. */
class ProofFonts(val body: FontFamily, val title: FontFamily) {
    companion object {
        fun load(): ProofFonts {
            val dir = System.getProperty("joey64.fontsDir")?.let(::File)
                ?: System.getenv("JOEY64_FONTS_DIR")?.let(::File)
                ?: File("lib/fonts")
            val variable = File(dir, "rubik_variable.ttf")
            val blackItalic = File(dir, "rubik_black_italic.ttf")
            if (!variable.isFile || !blackItalic.isFile) {
                System.err.println("joey64: proof fonts not found in $dir; text uses the platform default")
                return ProofFonts(FontFamily.Default, FontFamily.Default)
            }
            val bodyBytes = variable.readBytes()
            val body = FontFamily(
                androidx.compose.ui.text.platform.Font("rubik", bodyBytes,
                    androidx.compose.ui.text.font.FontWeight.Normal),
                androidx.compose.ui.text.platform.Font("rubik", bodyBytes,
                    androidx.compose.ui.text.font.FontWeight.Medium),
                androidx.compose.ui.text.platform.Font("rubik", bodyBytes,
                    androidx.compose.ui.text.font.FontWeight.Bold),
            )
            val title = FontFamily(
                androidx.compose.ui.text.platform.Font("rubik-black-italic", blackItalic.readBytes(),
                    androidx.compose.ui.text.font.FontWeight.Black,
                    androidx.compose.ui.text.font.FontStyle.Italic))
            return ProofFonts(body, title)
        }
    }
}

/** Observable proof state for the shell's report and the host tests. */
class ProofState {
    var columns: Int = 0
    var focusedIndex: Int = 0
    var gridFocused: Boolean = false
    var goTo: (Int) -> Unit = {}
}
