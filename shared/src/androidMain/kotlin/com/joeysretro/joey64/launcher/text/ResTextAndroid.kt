package com.joeysretro.joey64.launcher.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource

@Composable
actual fun resString(id: Int, vararg args: Any): String =
    stringResource(ResIds.strings[id - 1], *args)

@Composable
actual fun resPlural(id: Int, count: Int, vararg args: Any): String =
    pluralStringResource(ResIds.plurals[id - 1], count, *args)

@Composable
actual fun resPainter(id: Int): Painter =
    painterResource(ResIds.drawables[id - 1])

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
actual fun resFontFamily(vararg specs: FontSpec): androidx.compose.ui.text.font.FontFamily =
    androidx.compose.ui.text.font.FontFamily(specs.map { s ->
        val variation = s.variationWeight?.let {
            androidx.compose.ui.text.font.FontVariation.Settings(
                androidx.compose.ui.text.font.FontVariation.weight(it))
        }
        if (variation == null) {
            androidx.compose.ui.text.font.Font(ResIds.fonts[s.id - 1], s.weight, s.style)
        } else {
            androidx.compose.ui.text.font.Font(
                ResIds.fonts[s.id - 1], s.weight, s.style, variationSettings = variation)
        }
    })
