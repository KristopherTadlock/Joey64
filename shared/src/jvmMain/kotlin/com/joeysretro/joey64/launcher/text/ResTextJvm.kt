package com.joeysretro.joey64.launcher.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import com.joeysretro.joey64.ResJvm
import com.joeysretro.joey64.Str
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import java.util.Locale

@Composable
actual fun resString(id: Int, vararg args: Any): String {
    // Android format specs with float precision (%1$.1f) have no Compose
    // resources form; the generator emits those two strings as %1$s and the
    // number is formatted here, the way Android's formatter would.
    val fixed = if (id == Str.game_details_size_mb_small || id == Str.saves_page_size_mb) {
        args.map { if (it is Number) String.format(Locale.US, "%.1f", it.toDouble()) else it }.toTypedArray()
    } else {
        args
    }
    return stringResource(ResJvm.strings[id - 1], *fixed)
}

@Composable
actual fun resPlural(id: Int, count: Int, vararg args: Any): String =
    pluralStringResource(ResJvm.plurals[id - 1], count, *args)

@Composable
actual fun resPainter(id: Int): Painter =
    error("drawables have no JVM form yet (PR 2: vector drawables become Compose vectors)")

actual fun resFontFamily(vararg specs: FontSpec): androidx.compose.ui.text.font.FontFamily =
    androidx.compose.ui.text.font.FontFamily.Default
