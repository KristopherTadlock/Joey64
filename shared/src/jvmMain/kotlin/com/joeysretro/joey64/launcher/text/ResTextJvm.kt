package com.joeysretro.joey64.launcher.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import com.joeysretro.joey64.DrawableId
import com.joeysretro.joey64.Drawables
import com.joeysretro.joey64.FontId
import com.joeysretro.joey64.FontRes
import com.joeysretro.joey64.PluralId
import com.joeysretro.joey64.ResJvm
import com.joeysretro.joey64.StrId
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.DensityQualifier
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.InternalResourceApi
import org.jetbrains.compose.resources.LanguageQualifier
import org.jetbrains.compose.resources.RegionQualifier
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.ThemeQualifier
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Float-precision specs (%1$.1f) formatted as Android would; see ResJvm tables. */
private fun formatFloats(specs: List<Pair<Int, Int>>?, args: Array<out Any>): Array<out Any> {
    if (specs.isNullOrEmpty()) return args
    val out: Array<Any> = Array(args.size) { args[it] }
    for ((index, precision) in specs) {
        val arg = out.getOrNull(index - 1)
        if (arg is Number) out[index - 1] = String.format(Locale.getDefault(), "%.${precision}f", arg.toDouble())
    }
    return out
}

/**
 * No arguments: the text as it is written, "%1$s" and all, as Android gives it (Settings › Emulation reads "%1$s  ›" so
 * and fills it in itself). Compose's lookups with an empty argument list look for argument 1 and throw, which ended the
 * recomposer and left a picture that no key changed (RG ARC-D, 2026-12-28).
 */
private fun textOf(id: StrId, args: Array<out Any>): String {
    checkResArgs(id, args)
    val text = JvmTexts.table().raw(id.value)
        // Not in our files: Compose's own, which every string is in.
        ?: runBlocking { getString(textEnvironment(), ResJvm.string(id)) }
    return if (args.isEmpty()) text else fillArgs(text, formatFloats(ResJvm.stringFloatFormats[id.value], args))
}

@Composable
actual fun resString(id: StrId, vararg args: Any): String = textOf(id, args)

@Composable
actual fun resPlural(id: PluralId, count: Int, vararg args: Any): String {
    val text = ResJvm.plural(id)
    return if (args.isEmpty()) pluralStringResource(text, count)
        else pluralStringResource(text, count, *formatFloats(ResJvm.pluralFloatFormats[id.value], args))
}

private val resNames = ConcurrentHashMap<Class<*>, Map<Int, String>>()

/** Name of a typed id, from the generated Drawables/FontRes tables (each read by reflection once). */
internal fun resName(table: Any, id: Int): String? = resNames.getOrPut(table.javaClass) {
    val out = HashMap<Int, String>()
    for (f in table.javaClass.declaredFields) {
        f.isAccessible = true
        runCatching { f.getInt(table) }.getOrNull()?.let { value -> out.putIfAbsent(value, f.name) }
    }
    out
}[id]

/** Generated Compose drawable resource by its known generated path (item 4). */
@OptIn(org.jetbrains.compose.resources.InternalResourceApi::class)
internal fun drawableResource(name: String): DrawableResource = DrawableResource(
    "drawable:$name",
    setOf(org.jetbrains.compose.resources.ResourceItem(
        setOf(), "composeResources/com.joeysretro.joey64.shared.generated.resources/drawable/$name.xml", -1, -1)))

private val drawables = ConcurrentHashMap<Int, DrawableResource>()

@Composable
actual fun resPainter(id: DrawableId): Painter {
    val icon = drawables[id.value]
        ?: resName(Drawables, id.value)?.let { name -> drawables.getOrPut(id.value) { drawableResource(name) } }
    return if (icon != null) painterResource(icon) else EmptyPainter
}

private object EmptyPainter : Painter() {
    override val intrinsicSize = androidx.compose.ui.geometry.Size.Unspecified
    override fun androidx.compose.ui.graphics.drawscope.DrawScope.onDraw() {}
}

/**
 * Bundled fonts from the install's fonts dir (proofDist/packaging), JOEY64_FONTS,
 * or a checkout's res/font. Falls back to the platform default only if absent.
 */
actual fun resFontFamily(vararg specs: FontSpec): androidx.compose.ui.text.font.FontFamily {
    val fonts = specs.mapNotNull { s ->
        val name = resName(FontRes, s.id.value) ?: return@mapNotNull null
        val file = listOfNotNull(
            System.getenv("JOEY64_FONTS")?.let { File(it, "$name.ttf") },
            System.getenv("JOEY64_FONTS_DIR")?.let { File(it, "$name.ttf") },
            File("lib/fonts/$name.ttf"), File("../lib/fonts/$name.ttf"),
            File("app/src/main/res/font/$name.ttf"), File("../app/src/main/res/font/$name.ttf"),
        ).firstOrNull { it.isFile }
        val bytes = ResTextJvmMarker::class.java.classLoader
            ?.getResourceAsStream("composeResources/com.joeysretro.joey64.shared.generated.resources/font/$name.ttf")
            ?.use { it.readBytes() } ?: file?.readBytes() ?: return@mapNotNull null
        // Variable-font weight setting has no desktop Font form; weight/style select the face.
        androidx.compose.ui.text.platform.Font(name, bytes, s.weight, s.style)
    }
    // Item 13 section 7: one bundled full Noto Sans CJK face as the fallback
    // for zh-CN/zh-TW (Rubik has no CJK), fetched by
    // devtools/linux/fetch-cjk-font.sh into the install's fonts dir.
    val cjk = listOfNotNull(
        System.getenv("JOEY64_FONTS")?.let { File(it, "noto_sans_cjk.otf") },
        System.getenv("JOEY64_FONTS_DIR")?.let { File(it, "noto_sans_cjk.otf") },
        File("lib/fonts/noto_sans_cjk.otf"), File("../lib/fonts/noto_sans_cjk.otf"),
        File("linuxApp/fonts/noto_sans_cjk.otf"), File("../linuxApp/fonts/noto_sans_cjk.otf"),
    ).firstOrNull { it.isFile }?.let { file ->
        runCatching {
            androidx.compose.ui.text.platform.Font(
                "noto_sans_cjk", file.readBytes(),
                androidx.compose.ui.text.font.FontWeight.Normal,
                androidx.compose.ui.text.font.FontStyle.Normal)
        }.getOrNull()
    }
    val all = if (cjk != null) fonts + cjk else fonts
    return if (all.isEmpty()) androidx.compose.ui.text.font.FontFamily.Default
        else androidx.compose.ui.text.font.FontFamily(all)
}

/**
 * The environment for text lookups. The library's own getSystemResourceEnvironment asks AWT for
 * the screen's DPI, which throws HeadlessException under the handheld's java.awt.headless=true;
 * strings only ever vary by locale. The constructor is internal to the library, public in its
 * bytecode; JvmWordsTest covers the call.
 */
@OptIn(ExperimentalResourceApi::class, InternalResourceApi::class)
internal fun textEnvironment(): ResourceEnvironment {
    val locale = Locale.getDefault()
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
    return ResourceEnvironment(
        LanguageQualifier(locale.language), RegionQualifier(locale.country),
        ThemeQualifier.LIGHT, DensityQualifier.MDPI)
}

/** JVM Words (item 4): the texts resString shows, read synchronously; plurals through Compose. */
@OptIn(ExperimentalResourceApi::class)
object JvmWords : Words {
    override fun get(id: StrId, vararg args: Any): String = textOf(id, args)
    override fun plural(id: PluralId, count: Int, vararg args: Any): String {
        if (args.isEmpty()) return runBlocking { getPluralString(textEnvironment(), ResJvm.plural(id), count) }
        val formatted = formatFloats(ResJvm.pluralFloatFormats[id.value], args)
        return runBlocking { getPluralString(textEnvironment(), ResJvm.plural(id), count, *formatted) }
    }
}

private object ResTextJvmMarker
