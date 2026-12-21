package com.joeysretro.joey64.launcher.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.joeysretro.joey64.DrawableId
import com.joeysretro.joey64.PluralId
import com.joeysretro.joey64.StrId

@Composable
actual fun resString(id: StrId, vararg args: Any): String {
    checkResArgs(id, args)
    val r = ResIds.lookup(ResIds.stringKeys, ResIds.strings, id.value)
    // The one-argument overload does not format; spreading an empty vararg
    // would select the formatting overload and crash on literal-% strings.
    return if (args.isEmpty()) stringResource(r) else stringResource(r, *args)
}

@Composable
actual fun resPlural(id: PluralId, count: Int, vararg args: Any): String {
    val r = ResIds.lookup(ResIds.pluralKeys, ResIds.plurals, id.value)
    return if (args.isEmpty()) pluralStringResource(r, count)
    else pluralStringResource(r, count, *args)
}

@Composable
actual fun resPainter(id: DrawableId): Painter =
    painterResource(ResIds.lookup(ResIds.drawableKeys, ResIds.drawables, id.value))

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
actual fun resFontFamily(vararg specs: FontSpec): androidx.compose.ui.text.font.FontFamily =
    androidx.compose.ui.text.font.FontFamily(specs.map { s ->
        val variation = s.variationWeight?.let {
            androidx.compose.ui.text.font.FontVariation.Settings(
                androidx.compose.ui.text.font.FontVariation.weight(it))
        }
        val r = ResIds.lookup(ResIds.fontKeys, ResIds.fonts, s.id.value)
        if (variation == null) {
            androidx.compose.ui.text.font.Font(r, s.weight, s.style)
        } else {
            androidx.compose.ui.text.font.Font(
                r, s.weight, s.style, variationSettings = variation)
        }
    })
