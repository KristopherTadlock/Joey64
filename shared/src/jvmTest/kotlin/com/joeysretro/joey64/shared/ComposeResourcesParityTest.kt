package com.joeysretro.joey64.shared

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

/**
 * The generated Compose resources must carry every Android string and plural,
 * converted, for every locale: res/values* is the source of truth and the
 * generator (devtools/gen-compose-resources.py) is not allowed to drop or
 * alter a value silently. Runs on the JVM target, where the generated
 * resources live; Android keeps reading its own.
 */
class ComposeResourcesParityTest {

    private fun entries(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val out = mutableMapOf<String, String>()
        val strings = doc.getElementsByTagName("string")
        for (i in 0 until strings.length) {
            val e = strings.item(i) as Element
            out["string/${e.getAttribute("name")}"] = e.textContent
        }
        val plurals = doc.getElementsByTagName("plurals")
        for (i in 0 until plurals.length) {
            val e = plurals.item(i) as Element
            val items = e.getElementsByTagName("item")
            for (j in 0 until items.length) {
                val item = items.item(j) as Element
                out["plurals/${e.getAttribute("name")}/${item.getAttribute("quantity")}"] = item.textContent
            }
        }
        return out
    }

    private fun convert(text: String): String {
        var out = text
        if (out.length >= 2 && out.startsWith("\"") && out.endsWith("\"")) out = out.substring(1, out.length - 1)
        if (Regex("%\\d+\\$[a-zA-Z]").containsMatchIn(out)) out = out.replace("%%", "%")
        // Float precision has no Compose form; the generator emits %1$s and resString formats.
        out = out.replace(Regex("%(\\d+)\\$\\.\\d+f")) { "%" + it.groupValues[1] + "\$s" }
        return out.replace("\\n", "\n").replace("\\t", "\t")
            .replace("\\'", "'").replace("\\\"", "\"").replace("\\\\", "\\")
    }

    @Test
    fun generatedResourcesMatchAndroidResources() {
        val res = File("../app/src/main/res")
        val generated = File("build/generated/joeyComposeResources")
        val locales = res.listFiles { f -> f.name.startsWith("values") && File(f, "strings.xml").exists() }
            .orEmpty().map { it.name }.sorted()
        // Any locale a translator adds is checked the same way; the list is
        // discovered, not hardcoded, so a new translation needs no test edit.
        assertEquals(true, locales.contains("values"))
        for (locale in locales) {
            val android = entries(File(res, "$locale/strings.xml"))
            val compose = entries(File(generated, "$locale/strings.xml"))
            assertEquals("$locale keys", android.keys, compose.keys)
            for ((key, value) in android) {
                assertEquals("$locale $key", convert(value), compose[key])
            }
        }
    }
}
