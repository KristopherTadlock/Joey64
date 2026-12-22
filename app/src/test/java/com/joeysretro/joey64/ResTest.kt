package com.joeysretro.joey64

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The three generated resource files (shared Res.kt, app Res.kt/ResTable,
 * shared ResJvm.kt) are generated from strings.xml and the drawable/raw/font
 * folders by devtools/gen-res.py. Ids are stable FNV-1a name hashes wrapped
 * in value classes (StrId & friends), so inserting a resource renumbers
 * nothing; the lookup tables are sorted by hash with names in comments.
 * This test re-derives the hash independently (not via the generator) and
 * checks every table against strings.xml/the folders, so a forgotten or
 * partial regeneration, a hash collision, or a table whose keys and values
 * drift apart fails here instead of resolving an id to the wrong resource.
 *
 * It also guards the two ways the table indirection can hurt: dead
 * resources shipping forever (the tables reference every R id, so the
 * resource shrinker and lint's UnusedResources can no longer see them),
 * and a typed id reaching an Android API that expects a real R id (the
 * value classes make that a compile error; the source scan below pins the
 * sinks so a future Int-typed carrier can't reopen it quietly).
 */
class ResTest {
    private fun file(path: String): File =
        listOf(File(path), File("app/$path")).first { it.exists() }

    private fun read(path: String): String = file(path).readText()

    /** Every main (shipping) source root: :app's and each :shared *Main set. */
    private fun mainRoots(): List<File> = listOf(
        "src/main/java",
        "../shared/src/commonMain/kotlin",
        "../shared/src/jvmCommonMain/kotlin",
        "../shared/src/androidMain/kotlin",
        "../shared/src/jvmMain/kotlin",
        "../linuxApp/src/main/kotlin",
    ).map { file(it) }

    private fun names(pattern: String, text: String): List<String> =
        Regex(pattern).findAll(text).map { it.groupValues[1] }.toList()

    /** FNV-1a over the name, masked positive: the generator's id, re-derived. */
    private fun resHash(name: String): Int {
        var h = 0x811c9dc5.toInt()
        for (b in name.toByteArray(Charsets.UTF_8)) {
            h = (h xor (b.toInt() and 0xff)) * 0x01000193
        }
        return (h and 0x7fffffff).takeIf { it != 0 } ?: 1
    }

    /** The `val name: XId = XId(hash)` entries of one generated object, in order. */
    private fun typedIds(text: String, obj: String): List<Pair<String, Int>> {
        val body = text.substringAfter("object $obj {").substringBefore("\n}")
        return Regex("""val (\w+): \w+Id = \w+Id\((\d+)\)""").findAll(body)
            .map { it.groupValues[1] to it.groupValues[2].toInt() }.toList()
    }

    /**
     * One sorted lookup table: `hash, // name` keys and the parallel values.
     * The strings table is chunked across private chunk objects (the
     * 64 KB <clinit> limit; see devtools/gen-res.py), so every
     * `val <field> = intArrayOf(...)` in the file contributes, in file
     * order, which is the table's hash order.
     */
    private fun sortedKeys(text: String, field: String): List<Pair<Int, String>> =
        Regex("val $field(?:: IntArray)? = intArrayOf\\(").findAll(text).flatMap { start ->
            val body = text.substring(start.range.last + 1).substringBefore("\n    )")
            Regex("""(\d+), // (\w+)""").findAll(body)
                .map { it.groupValues[1].toInt() to it.groupValues[2] }
        }.toList()

    private fun folderNames(dir: String): List<String> {
        val folder = listOf(File("src/main/res/$dir"), File("app/src/main/res/$dir"))
            .firstOrNull { it.isDirectory } ?: return emptyList()
        return folder.listFiles().orEmpty()
            .map { it.name.substringBeforeLast('.') }.toSortedSet().toList()
    }

    @Test fun generatedTablesAgree() {
        val xml = read("src/main/res/values/strings.xml")
        val shared = read("../shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/Res.kt")
        val table = read("src/main/java/com/joeysretro/joey64/Res.kt")
        val jvm = read("../shared/src/jvmMain/kotlin/com/joeysretro/joey64/ResJvm.kt")

        val strings = names("""<string name="([^"]+)"""", xml)
        val plurals = names("""<plurals name="([^"]+)"""", xml)
        val drawables = (folderNames("drawable") + folderNames("drawable-xhdpi")).toSortedSet().toList()
        val fonts = folderNames("font")
        val raw = folderNames("raw")

        // Shared ids: same names in strings.xml order, each its name hash,
        // no two names in a table sharing an id.
        for ((obj, expected) in listOf(
            "Str" to strings, "Plurals" to plurals, "Drawables" to drawables, "FontRes" to fonts,
        )) {
            val entries = typedIds(shared, obj)
            assertEquals("$obj names", expected, entries.map { it.first })
            assertEquals("$obj ids", expected.map { resHash(it) }, entries.map { it.second })
            assertEquals("$obj id collisions", entries.size, entries.map { it.second }.toSet().size)
        }

        // Android table: keys sorted by hash, parallel R ids the same names
        // in the same (hash) order.
        for ((field, rtype, expected) in listOf(
            Triple("strings", "string", strings), Triple("plurals", "plurals", plurals),
            Triple("drawables", "drawable", drawables), Triple("fonts", "font", fonts),
        )) {
            val keys = sortedKeys(table, field + "Keys")
            val byHash = expected.sortedBy { resHash(it) }
            assertEquals("$field keys", byHash.map { resHash(it) to it }, keys)
            assertEquals("$field R ids", byHash, names("""R\.$rtype\.(\w+)""", table))
        }
        assertEquals("RawRes", raw, names("""R\.raw\.(\w+)""", table))

        // JVM table: same sorted keys, parallel Compose resources.
        for ((field, rtype, expected) in listOf(
            Triple("strings", "string", strings), Triple("plurals", "plurals", plurals),
        )) {
            val keys = sortedKeys(jvm, field + "Keys")
            val byHash = expected.sortedBy { resHash(it) }
            assertEquals("ResJvm $field keys", byHash.map { resHash(it) to it }, keys)
            assertEquals("ResJvm $field", byHash, names("""Res\.$rtype\.(\w+)""", jvm))
        }

        // Literal-% set: exactly the formatted="false" strings containing %.
        val literal = Regex("""<string name="([^"]+)"([^>]*)>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).filter { "formatted=\"false\"" in it.groupValues[2] && "%" in it.groupValues[3] }
            .map { it.groupValues[1] }.toList()
        val literalBody = shared.substringAfter("literalPercentStrIds: Set<Int> = setOf(").substringBefore("\n)")
        assertEquals("literalPercentStrIds", literal.map { resHash(it) to it },
            Regex("""(\d+), // (\w+)""").findAll(literalBody)
                .map { it.groupValues[1].toInt() to it.groupValues[2] }.toList())

        // Float-format tables: derived from the same strings.xml, keyed by
        // id hash, so a precision change without rerunning the jvm
        // generator fails here.
        assertEquals("stringFloatFormats", floatSpecs(xml, "string", strings),
            floatTable(jvm, "stringFloatFormats"))
        assertEquals("pluralFloatFormats", floatSpecs(xml, "plurals", plurals),
            floatTable(jvm, "pluralFloatFormats"))
    }

    /**
     * Every Str/Plurals/Drawables name is referenced outside the generated
     * files (or is manifest-referenced), so dead resources fail here instead
     * of shipping: ResTable references every R id, which blinds the resource
     * shrinker and lint's UnusedResources for these types.
     */
    @Test fun noDeadResources() {
        val xml = read("src/main/res/values/strings.xml")
        // Main source sets only: a reference from a test (jvmTest,
        // androidUnitTest, app/src/test) must not keep a dead resource
        // alive, and neither must the debug source set.
        val roots = mainRoots()
        val sources = roots.flatMap { it.walkTopDown() }
            .filter { it.isFile && it.extension == "kt" && it.name != "Res.kt" && it.name != "ResJvm.kt" }
            .joinToString("\n") { it.readText() }
        // XML references count too: the launcher mipmaps name drawables no
        // Kotlin file mentions.
        val manifest = file("src/main/res").walkTopDown()
            .filter { it.isFile && it.extension == "xml" }
            .joinToString("\n") { it.readText() } + read("src/main/AndroidManifest.xml")
        fun dead(obj: String, expected: List<String>, allow: Set<String> = emptySet()): List<String> =
            expected.filter { it !in allow && !Regex("""\b$obj\.$it\b""").containsMatchIn(sources) }
        val strings = names("""<string name="([^"]+)"""", xml)
        val plurals = names("""<plurals name="([^"]+)"""", xml)
        val drawables = (folderNames("drawable") + folderNames("drawable-xhdpi")).toSortedSet().toList()
        // Drawables the manifest/mipmaps name directly never appear as Drawables.x.
        val manifestDrawables = names("""@drawable/(\w+)""", manifest).toSet()
        assertEquals("dead strings", emptyList<String>(), dead("Str", strings))
        assertEquals("dead plurals", emptyList<String>(), dead("Plurals", plurals))
        assertEquals("dead drawables", emptyList<String>(), dead("Drawables", drawables, manifestDrawables))
    }

    /**
     * No Android resource-id sink outside the actuals/ResTable: the typed
     * ids make these compile errors today, and this scan keeps a future
     * Int carrier from reopening the crash class (stringResource/Toast/
     * getString/setSmallIcon fed a shared id) without anyone noticing.
     */
    @Test fun noAndroidIdSinksOutsideActuals() {
        val roots = mainRoots()
        val allowed = setOf("ResTextAndroid.kt", "ResTextJvm.kt", "Res.kt", "Words.kt")
        val sinks = Regex(
            """\bstringResource\(|\bpluralStringResource\(|\bpainterResource\(|""" +
            """Toast\.makeText\(\s*[^,]+,\s*(Str|Plurals|Drawables)\.|""" +
            """\.getString\((Str|Plurals)\.|\.getQuantityString\((Str|Plurals)\.|""" +
            """setSmallIcon\((Drawables)\.|setImageResource\(|R\.(string|plurals|drawable|font)\.""")
        val hits = mutableListOf<String>()
        for (root in roots) for (f in root.walkTopDown()) {
            if (!f.isFile || f.extension != "kt" || f.name in allowed) continue
            val text = f.readText()
            for (m in sinks.findAll(text)) {
                val line = text.take(m.range.first).count { it == '\n' } + 1
                hits += "${f.name}:$line: ${m.value}"
            }
        }
        assertTrue("Android id sinks outside actuals:\n" + hits.joinToString("\n"), hits.isEmpty())
    }

    /** id hash -> (argument index, precision) pairs, from strings.xml bodies. */
    private fun floatSpecs(xml: String, tag: String, order: List<String>): Map<Int, List<Pair<Int, Int>>> {
        val bodies = Regex("""<$tag name="([^"]+)"[^>]*>(.*?)</$tag>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).associate { it.groupValues[1] to it.groupValues[2] }
        val out = mutableMapOf<Int, List<Pair<Int, Int>>>()
        for (name in order) {
            val specs = Regex("""%(\d+)\$\.(\d+)f""").findAll(bodies[name].orEmpty())
                .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()
            if (specs.isNotEmpty()) {
                // formatFloats rewrites each argument once; two precisions
                // for one argument would silently render at the first.
                assertEquals("$name float arguments", specs.map { it.first }.distinct(), specs.map { it.first })
                out[resHash(name)] = specs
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
