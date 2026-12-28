package com.joeysretro.joey64.launcher.text

import androidx.compose.runtime.key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import com.joeysretro.joey64.PluralId
import com.joeysretro.joey64.Plurals
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.StrId
import java.io.File
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every text in every language, loaded the way the screens load it. A text that can't be loaded ends the page that
 * shows it: Settings › Emulation took the whole library with it (RG ARC-D, 2026-12-28).
 */
class EveryTextTest {
    private val locale = Locale.getDefault()
    @AfterTest fun restoreLocale() = Locale.setDefault(locale)

    private val res = File("../app/src/main/res")

    /** res/values* as Java locales, so a new translation is checked without a change here. */
    private val languages: List<Locale> = res.list().orEmpty()
        .filter { it.startsWith("values") && File(res, "$it/strings.xml").isFile }
        .map { if (it == "values") Locale.US else Locale.forLanguageTag(it.removePrefix("values-").replace("-r", "-")) }

    /** Compose's compiler adds an Int of its own to every object: "$stable". */
    private fun isText(f: java.lang.reflect.Field) = f.type == Int::class.javaPrimitiveType && !f.name.startsWith("$")

    private val strings = Str::class.java.declaredFields.filter(::isText)
        .associate { it.isAccessible = true; it.name to StrId(it.getInt(Str)) }
    private val plurals = Plurals::class.java.declaredFields.filter(::isText)
        .associate { it.isAccessible = true; it.name to PluralId(it.getInt(Plurals)) }

    private val place = Regex("""%(\d+)\$""")
    private fun needed(text: String): Int = place.findAll(text).maxOfOrNull { it.groupValues[1].toInt() } ?: 0
    private fun args(count: Int): Array<Any> = Array(count) { it + 3 }

    /** What the callers give is what the English text needs; a translation that asks for more would throw. */
    private val neededStrings: Map<String, Int> by lazy {
        Locale.setDefault(Locale.US)
        strings.mapValues { needed(JvmWords.get(it.value)) }
    }
    private val neededPlurals: Map<String, Int> by lazy {
        Locale.setDefault(Locale.US)
        plurals.mapValues { (_, id) -> maxOf(needed(JvmWords.plural(id, 1)), needed(JvmWords.plural(id, 5))) }
    }

    /** [texts] once in each language: what couldn't be loaded, and why. */
    private fun failures(texts: (check: (String, () -> Unit) -> Unit) -> Unit): List<String> {
        neededStrings; neededPlurals // read in English, before the language changes
        val out = mutableListOf<String>()
        for (language in languages) {
            Locale.setDefault(language)
            texts { name, load -> runCatching(load).onFailure { out += "$language $name: $it" } }
        }
        return out
    }

    @Test fun `the texts and languages are found`() {
        assertTrue(strings.size > 1000 && plurals.isNotEmpty(), "${strings.size} strings, ${plurals.size} plurals")
        assertTrue(languages.size >= 3 && Locale.US in languages, "$languages")
        assertTrue(neededStrings.values.any { it > 0 })
    }

    @Test fun `every text loads without arguments`() {
        assertEquals(emptyList<String>(), failures { check ->
            for ((name, id) in strings) check(name) { JvmWords.get(id) }
            for ((name, id) in plurals) for (count in listOf(0, 1, 2, 5)) check("$name $count") { JvmWords.plural(id, count) }
        })
    }

    @Test fun `every text takes its arguments and leaves no place open`() {
        fun whole(text: String) = require(!place.containsMatchIn(text)) { text }
        assertEquals(emptyList<String>(), failures { check ->
            for ((name, id) in strings) check(name) { whole(JvmWords.get(id, *args(neededStrings.getValue(name)))) }
            for ((name, id) in plurals) for (count in listOf(0, 1, 2, 5))
                check("$name $count") { whole(JvmWords.plural(id, count, *args(neededPlurals.getValue(name)))) }
        })
    }

    /** The same through a page: resString and resPlural are lookups of their own. */
    @OptIn(ExperimentalTestApi::class)
    @Test fun `a page can show every text, with and without arguments`() {
        neededStrings; neededPlurals
        for (language in languages) {
            Locale.setDefault(language)
            val seen = HashSet<String>()
            runComposeUiTest {
                setContent {
                    for ((name, id) in strings) key(name) {
                        if (resString(id).isNotEmpty()) seen += name
                        resString(id, *args(neededStrings.getValue(name)))
                    }
                    for ((name, id) in plurals) key(name) {
                        if (resPlural(id, 5).isNotEmpty()) seen += name
                        resPlural(id, 5, *args(neededPlurals.getValue(name)))
                    }
                }
                waitForIdle()
            }
            assertTrue(seen.size > strings.size / 2, "$language: ${seen.size} texts shown")
        }
    }

    /**
     * The texts a screen loads once and fills in itself with String.format, row by row. "%.1f" is "%s" in Compose's
     * texts and "%%" is "%", so such a text can't be one of them: load it with its arguments.
     */
    private val filledInByTheScreen = setOf(
        "emulation_value_more", "onscreen_value_more", "library_tab_hidden_on", "game_settings_value_global")

    @Test fun `the texts a screen fills in itself can be filled in`() {
        assertEquals(emptyList<String>(), failures { check ->
            for (name in filledInByTheScreen) check(name) {
                val text = JvmWords.get(strings.getValue(name))
                require("mark" in String.format(text, "mark", "all games")) { text }
            }
        })
        for (dir in res.listFiles().orEmpty()) {
            val xml = File(dir, "strings.xml").takeIf { it.isFile }?.readText() ?: continue
            for (name in filledInByTheScreen) {
                val text = Regex("""<string name="$name"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1) ?: continue
                assertTrue("%%" !in text && !Regex("""%\d+\$\.\d+f""").containsMatchIn(text), "${dir.name} $name: $text")
            }
        }
    }

    @Test fun `no other text with a place for an argument is loaded without one`() {
        val sources = listOf("../shared/src/commonMain", "../shared/src/jvmCommonMain", "../shared/src/jvmMain", "../linuxApp/src/main", "../app/src/main/java")
            .map(::File).filter { it.isDirectory }
            .flatMap { dir -> dir.walkTopDown().filter { it.extension == "kt" && it.name != "Res.kt" && it.name != "ResJvm.kt" } }
        assertTrue(sources.size > 100, "${sources.size} source files")
        val string = Regex("""\b\w+\(\s*(?:com\.joeysretro\.joey64\.)?Str\.(\w+)\s*,?\s*\)""")
        val plural = Regex("""\b\w+\(\s*(?:com\.joeysretro\.joey64\.)?Plurals\.(\w+)\s*,\s*[^,()]+\)""")
        val bare = sources.flatMap { file ->
            val text = file.readText()
            string.findAll(text).map { it.groupValues[1] }.filter { (neededStrings[it] ?: 0) > 0 } +
                plural.findAll(text).map { it.groupValues[1] }.filter { (neededPlurals[it] ?: 0) > 0 }
        }.toSet()
        assertEquals(filledInByTheScreen, bare)
    }
}
