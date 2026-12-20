package com.joeysretro.joey64.launcher.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import com.joeysretro.joey64.ResJvm
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import java.util.Locale

/**
 * Android format specs with float precision (%1$.1f) have no Compose
 * resources form; the generator emits those strings as %1$s and records the
 * specs in ResJvm's float tables, and the number is formatted here the way
 * Android's formatter would (default locale included). Note the two current
 * float strings are consumed through Words on Android, and there is no JVM
 * Words yet: PR 2's Words actual must apply the same tables.
 */
private fun formatFloats(specs: List<Pair<Int, Int>>?, args: Array<out Any>): Array<out Any> {
    if (specs.isNullOrEmpty()) return args
    val out: Array<Any> = Array(args.size) { args[it] }
    for ((index, precision) in specs) {
        val arg = out.getOrNull(index - 1)
        if (arg is Number) out[index - 1] = String.format(Locale.getDefault(), "%.${precision}f", arg.toDouble())
    }
    return out
}

@Composable
actual fun resString(id: Int, vararg args: Any): String =
    stringResource(ResJvm.strings[id - 1], *formatFloats(ResJvm.stringFloatFormats[id], args))

@Composable
actual fun resPlural(id: Int, count: Int, vararg args: Any): String =
    pluralStringResource(ResJvm.plurals[id - 1], count, *formatFloats(ResJvm.pluralFloatFormats[id], args))

@Composable
actual fun resPainter(id: Int): Painter =
    error("drawables have no JVM form yet (PR 2: vector drawables become Compose vectors)")

actual fun resFontFamily(vararg specs: FontSpec): androidx.compose.ui.text.font.FontFamily =
    androidx.compose.ui.text.font.FontFamily.Default
