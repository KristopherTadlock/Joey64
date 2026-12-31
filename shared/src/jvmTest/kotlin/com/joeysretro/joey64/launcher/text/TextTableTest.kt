package com.joeysretro.joey64.launcher.text

import com.joeysretro.joey64.ResJvm
import com.joeysretro.joey64.StrId
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.getString

class TextTableTest {
    private val locale = Locale.getDefault()

    @AfterTest fun restoreLocale() = Locale.setDefault(locale)

    private val files = mapOf(
        "texts.txt" to "1\tOne\n2\ta\\nb \\\\n \\tc\n3\tThree\n",
        "texts-zh-rCN.txt" to "1\t一\n",
        "texts-de.txt" to "3\tDrei\n",
    )
    private fun table(locale: Locale) = TextTable.load(locale) { files[it]?.byteInputStream() }

    @Test fun `the language's own text, else the English one`() {
        assertEquals("一", table(Locale.SIMPLIFIED_CHINESE).raw(1))
        assertEquals("Three", table(Locale.SIMPLIFIED_CHINESE).raw(3))
        assertEquals("Drei", table(Locale.GERMANY).raw(3), "a language without a region serves them all")
        assertEquals("One", table(Locale.TRADITIONAL_CHINESE).raw(1), "another region is another translation")
        assertEquals("One", table(Locale.ROOT).raw(1))
        assertNull(table(Locale.US).raw(4))
    }

    @Test fun `line ends tabs and backslashes`() {
        assertEquals("a\nb \\n \tc", table(Locale.US).raw(2))
    }

    @Test fun `arguments go to their numbers`() {
        assertEquals("b of a", fillArgs("%2\$s of %1\$s", arrayOf("a", "b")))
        assertEquals("7%, 7 %s %", fillArgs("%1\$d%, %1\$d %s %", arrayOf(7)))
        assertEquals("x %2\$s", fillArgs("%1\$s %2\$s", arrayOf("x")), "no such argument: as written")
        assertEquals("%1\$s", fillArgs("%1\$s", emptyArray()))
        assertEquals("$1", fillArgs("%1\$s", arrayOf("$1")), "an argument is not read again")
        assertEquals("k", fillArgs("%11\$s", Array(11) { if (it == 10) "k" else "-" }))
    }

    /** The two files the generator writes say the same: a sample of the real texts, in each language. */
    @OptIn(ExperimentalResourceApi::class)
    @Test fun `the texts are Compose's`() {
        val open: (String) -> java.io.InputStream? = { name ->
            javaClass.classLoader.getResourceAsStream("composeResources/com.joeysretro.joey64.shared.generated.resources/files/$name") }
        for (locale in listOf(Locale.US, Locale.SIMPLIFIED_CHINESE, Locale.TRADITIONAL_CHINESE)) {
            assertNotNull(open(TextTable.names(locale).let { if (locale == Locale.US) it.last() else it.first() }), "$locale")
            val table = TextTable.load(locale, open)
            Locale.setDefault(locale)
            for ((i, id) in ResJvm.stringsKeys.withIndex()) {
                val raw = assertNotNull(table.raw(id), "$locale has no text for $id")
                if (i % 40 == 0) assertEquals(runBlocking { getString(textEnvironment(), ResJvm.string(StrId(id))) }.trim(), raw.trim(), "$locale $id")
            }
        }
    }

    /** What a text lookup reads of ResJvm must not make its thousands of string objects (3 s on an RK3566, in a page). */
    @Test fun `the float formats load without the strings`() {
        val urls = System.getProperty("java.class.path").split(java.io.File.pathSeparator).map { java.io.File(it).toURI().toURL() }
        // The other tests in this process have them all loaded: a loader of its own sees what this alone loads.
        val own = object : java.net.URLClassLoader(urls.toTypedArray(), ClassLoader.getPlatformClassLoader()) {
            fun has(name: String) = findLoadedClass(name) != null
        }
        own.use {
            val res = Class.forName("com.joeysretro.joey64.ResJvm", true, own)
            res.getMethod("getStringFloatFormats").invoke(res.getField("INSTANCE").get(null))
            kotlin.test.assertFalse(own.has("com.joeysretro.joey64.ResJvmStringsChunk0"))
            res.getMethod("getStringsKeys").invoke(res.getField("INSTANCE").get(null))
            kotlin.test.assertTrue(own.has("com.joeysretro.joey64.ResJvmStringsChunk0"), "the name this test looks for")
        }
    }
}
