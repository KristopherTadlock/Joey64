package com.joeysretro.joey64

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The three generated resource files (shared Res.kt, app Res.kt/ResTable,
 * shared ResJvm.kt) are generated from strings.xml and the drawable/raw/font
 * folders by devtools/gen-res.py. The sequential ids are only meaningful if
 * every file lists the same names in the same order — index id-1 in each
 * table must be the same resource — so this compares ordered lists, not
 * sets: reordering strings.xml or regenerating only some of the files fails
 * here instead of resolving every later id to the wrong resource.
 */
class ResTest {
    private fun file(path: String): File =
        listOf(File(path), File("app/$path")).first { it.exists() }

    private fun read(path: String): String = file(path).readText()

    private fun names(pattern: String, text: String): List<String> =
        Regex(pattern).findAll(text).map { it.groupValues[1] }.toList()

    /** The `val name: Int = id` entries of one generated object, in order. */
    private fun sequentialIds(text: String, obj: String): List<Pair<String, Int>> {
        val body = text.substringAfter("object $obj {").substringBefore("\n}")
        return Regex("""val (\w+): Int = (\d+)""").findAll(body)
            .map { it.groupValues[1] to it.groupValues[2].toInt() }.toList()
    }

    private fun folderNames(dir: String): List<String> {
        val folder = listOf(File("src/main/res/$dir"), File("app/src/main/res/$dir"))
            .firstOrNull { it.isDirectory } ?: return emptyList()
        return folder.listFiles().orEmpty()
            .map { it.name.substringBeforeLast('.') }.toSortedSet().toList()
    }

    @Test fun generatedTablesAgreeInOrder() {
        val xml = read("src/main/res/values/strings.xml")
        val shared = read("../shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/Res.kt")
        val table = read("src/main/java/com/joeysretro/joey64/Res.kt")
        val jvm = read("../shared/src/jvmMain/kotlin/com/joeysretro/joey64/ResJvm.kt")

        val strings = names("""<string name="([^"]+)"""", xml)
        val plurals = names("""<plurals name="([^"]+)"""", xml)
        val drawables = (folderNames("drawable") + folderNames("drawable-xhdpi")).toSortedSet().toList()
        val fonts = folderNames("font")
        val raw = folderNames("raw")

        // Shared ids: same names, same order, numbered from 1 with no gaps.
        for ((obj, expected) in listOf(
            "Str" to strings, "Plurals" to plurals, "Drawables" to drawables, "FontRes" to fonts,
        )) {
            val entries = sequentialIds(shared, obj)
            assertEquals("$obj names", expected, entries.map { it.first })
            assertEquals("$obj ids", expected.indices.map { it + 1 }, entries.map { it.second })
        }

        // Android table: index id-1 is the same name's R id, in the same order.
        assertEquals("ResTable strings", strings, names("""R\.string\.(\w+)""", table))
        assertEquals("ResTable plurals", plurals, names("""R\.plurals\.(\w+)""", table))
        assertEquals("ResTable drawables", drawables, names("""R\.drawable\.(\w+)""", table))
        assertEquals("ResTable fonts", fonts, names("""R\.font\.(\w+)""", table))
        assertEquals("RawRes", raw, names("""R\.raw\.(\w+)""", table))

        // JVM table: index id-1 is the same name's Compose resource.
        assertEquals("ResJvm strings", strings, names("""Res\.string\.(\w+)""", jvm))
        assertEquals("ResJvm plurals", plurals, names("""Res\.plurals\.(\w+)""", jvm))

        // Float-format tables: derived from the same strings.xml, so a
        // precision change without rerunning the jvm generator fails here.
        assertEquals("stringFloatFormats", floatSpecs(xml, "string", strings),
            floatTable(jvm, "stringFloatFormats"))
        assertEquals("pluralFloatFormats", floatSpecs(xml, "plurals", plurals),
            floatTable(jvm, "pluralFloatFormats"))
    }

    /** id -> (argument index, precision) pairs, from strings.xml bodies. */
    private fun floatSpecs(xml: String, tag: String, order: List<String>): Map<Int, List<Pair<Int, Int>>> {
        val bodies = Regex("""<$tag name="([^"]+)"[^>]*>(.*?)</$tag>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).associate { it.groupValues[1] to it.groupValues[2] }
        val out = mutableMapOf<Int, List<Pair<Int, Int>>>()
        for ((index, name) in order.withIndex()) {
            val specs = Regex("""%(\d+)\$\.(\d+)f""").findAll(bodies[name].orEmpty())
                .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()
            if (specs.isNotEmpty()) {
                // formatFloats rewrites each argument once; two precisions
                // for one argument would silently render at the first.
                assertEquals("$name float arguments", specs.map { it.first }.distinct(), specs.map { it.first })
                out[index + 1] = specs
            }
        }
        return out
    }

    private fun floatTable(jvm: String, field: String): Map<Int, List<Pair<Int, Int>>> {
        val body = jvm.substringAfter("val $field").substringBefore("\n    )")
        return Regex("""(\d+) to listOf\(([^)]*)\)""").findAll(body).associate { entry ->
            entry.groupValues[1].toInt() to Regex("""(\d+) to (\d+)""")
                .findAll(entry.groupValues[2])
                .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()
        }
    }
}
