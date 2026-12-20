package com.joeysretro.joey64.launcher.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.joeysretro.joey64.DrawableId
import com.joeysretro.joey64.FontId
import com.joeysretro.joey64.PluralId
import com.joeysretro.joey64.StrId

/**
 * A Str id as Compose text: on Android this is stringResource of the exact
 * R id the name always had (through the installed ResIds table); on the JVM
 * target it is the generated Compose resource of the same name. Shared
 * screens name resources this way so they never name R or a platform
 * resource type. With no format arguments the text is not formatted, so
 * literal-% strings (formatted="false") render as written.
 */
@Composable
expect fun resString(id: StrId, vararg args: Any): String

/** A Plurals id as Compose text; see [resString]. */
@Composable
expect fun resPlural(id: PluralId, count: Int, vararg args: Any): String

/** A Drawables id as a painter; see [resString]. */
@Composable
expect fun resPainter(id: DrawableId): Painter

/** One font file of a family: a FontRes id at a weight/style, optionally a variable-font weight setting. */
class FontSpec(val id: FontId, val weight: FontWeight, val style: FontStyle = FontStyle.Normal,
               val variationWeight: Int? = null)

/** FontRes ids as a Compose font family; see [resString]. */
expect fun resFontFamily(vararg specs: FontSpec): androidx.compose.ui.text.font.FontFamily

/**
 * The Android R tables behind the shared ids, installed by the app shell
 * (ResTable.install) before any UI shows: sorted id-hash keys with the R
 * ids in parallel arrays. Empty until then, and the Android actuals fail
 * loudly rather than show the wrong string.
 */
object ResIds {
    @Volatile internal var stringKeys: IntArray = IntArray(0)
    @Volatile internal var strings: IntArray = IntArray(0)
    @Volatile internal var pluralKeys: IntArray = IntArray(0)
    @Volatile internal var plurals: IntArray = IntArray(0)
    @Volatile internal var drawableKeys: IntArray = IntArray(0)
    @Volatile internal var drawables: IntArray = IntArray(0)
    @Volatile internal var fontKeys: IntArray = IntArray(0)
    @Volatile internal var fonts: IntArray = IntArray(0)

    fun install(stringKeys: IntArray, strings: IntArray,
                pluralKeys: IntArray, plurals: IntArray,
                drawableKeys: IntArray, drawables: IntArray,
                fontKeys: IntArray, fonts: IntArray) {
        this.stringKeys = stringKeys; this.strings = strings
        this.pluralKeys = pluralKeys; this.plurals = plurals
        this.drawableKeys = drawableKeys; this.drawables = drawables
        this.fontKeys = fontKeys; this.fonts = fonts
    }

    internal fun lookup(keys: IntArray, values: IntArray, id: Int): Int {
        val at = keys.binarySearch(id)
        require(at >= 0) { "shared resource id $id not installed (AndroidShell.install not run?)" }
        return values[at]
    }
}
