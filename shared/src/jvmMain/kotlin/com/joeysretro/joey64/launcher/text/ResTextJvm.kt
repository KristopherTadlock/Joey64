package com.joeysretro.joey64.launcher.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import com.joeysretro.joey64.DrawableId
import com.joeysretro.joey64.PluralId
import com.joeysretro.joey64.ResJvm
import com.joeysretro.joey64.StrId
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
actual fun resString(id: StrId, vararg args: Any): String {
    checkResArgs(id, args)
    return stringResource(ResJvm.string(id), *formatFloats(ResJvm.stringFloatFormats[id.value], args))
}

@Composable
actual fun resPlural(id: PluralId, count: Int, vararg args: Any): String =
    pluralStringResource(ResJvm.plural(id), count, *formatFloats(ResJvm.pluralFloatFormats[id.value], args))

/**
 * Drawables have no JVM form yet (PR 2: vector drawables become Compose
 * vectors). An empty painter, not an error: a shared component composing on
 * the JVM (tests today, the shell tomorrow) must not crash for a missing
 * icon.
 */
@Composable
actual fun resPainter(id: DrawableId): Painter = EmptyPainter

private object EmptyPainter : Painter() {
    override val intrinsicSize = androidx.compose.ui.geometry.Size.Unspecified
    override fun androidx.compose.ui.graphics.drawscope.DrawScope.onDraw() {}
}

/** Bundled fonts have no JVM form yet either (PR 2); the platform default stands in. */
actual fun resFontFamily(vararg specs: FontSpec): androidx.compose.ui.text.font.FontFamily =
    androidx.compose.ui.text.font.FontFamily.Default
