package com.joeysretro.joey64

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Res.kt is generated from strings.xml by devtools/gen-res.py; this keeps the
 * two in step, so adding a string without rerunning the script fails here
 * rather than at the next call site that names it.
 */
class ResTest {
    private fun read(path: String): String =
        listOf(File(path), File("app/$path")).first { it.exists() }.readText()

    @Test fun everyStringAndPluralIsNamed() {
        val xml = read("src/main/res/values/strings.xml")
        val res = read("../shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/Res.kt")
        val table = read("src/main/java/com/joeysretro/joey64/Res.kt")
        fun names(pattern: String, text: String) = Regex(pattern).findAll(text).map { it.groupValues[1] }.toSet()
        assertEquals(
            names("""<string name="([^"]+)"""", xml),
            names("""val (\w+): Int = \d+""", res.substringBefore("object Plurals")),
        )
        assertEquals(
            names("""<plurals name="([^"]+)"""", xml),
            names("""R\.plurals\.(\w+)""", table),
        )
        assertEquals(
            names("""<string name="([^"]+)"""", xml),
            names("""R\.string\.(\w+)""", table),
        )
    }
}
