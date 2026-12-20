package com.joeysretro.joey64.launcher.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight

/**
 * A Str id as Compose text: on Android this is stringResource of the exact
 * R id the name always had (through the installed ResIds table); on the JVM
 * target it is the generated Compose resource of the same name. Shared
 * screens name resources this way so they never name R or a platform
 * resource type.
 */
@Composable
expect fun resString(id: Int, vararg args: Any): String

/** A Plurals id as Compose text; see [resString]. */
@Composable
expect fun resPlural(id: Int, count: Int, vararg args: Any): String

/** A Drawables id as a painter; see [resString]. */
@Composable
expect fun resPainter(id: Int): Painter

/** One font file of a family: a FontRes id at a weight/style, optionally a variable-font weight setting. */
class FontSpec(val id: Int, val weight: FontWeight, val style: FontStyle = FontStyle.Normal,
               val variationWeight: Int? = null)

/** FontRes ids as a Compose font family; see [resString]. */
expect fun resFontFamily(vararg specs: FontSpec): androidx.compose.ui.text.font.FontFamily

/**
 * The Android R tables behind the shared ids, installed by the app shell
 * (ResTable.install) before any UI shows. Empty until then, and the
 * Android actuals fail loudly rather than show the wrong string.
 */
object ResIds {
    @Volatile internal var strings: IntArray = IntArray(0)
    @Volatile internal var plurals: IntArray = IntArray(0)
    @Volatile internal var drawables: IntArray = IntArray(0)
    @Volatile internal var fonts: IntArray = IntArray(0)

    fun install(strings: IntArray, plurals: IntArray, drawables: IntArray, fonts: IntArray) {
        this.strings = strings
        this.plurals = plurals
        this.drawables = drawables
        this.fonts = fonts
    }
}
