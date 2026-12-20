package com.joeysretro.joey64

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Every manifest component that can start a process installs the Android
 * shell (JLog sink, ResTable, credentials): the warm-up services didn't,
 * and their session log silently went to println. Library components
 * (FileProvider) and activity aliases (same class as their target) are the
 * only exemptions; a subclass inherits its parent's install.
 */
class ShellInstallTest {
    private fun file(path: String): File =
        listOf(File(path), File("app/$path")).first { it.exists() }

    @Test fun everyComponentInstallsTheShell() {
        val manifest = file("src/main/AndroidManifest.xml").readText() +
            file("src/debug/AndroidManifest.xml").readText()
        val components = Regex(
            """<(activity|service|receiver|provider)\b[^>]*?android:name="([^"]+)"""",
            RegexOption.DOT_MATCHES_ALL,
        ).findAll(manifest).map { it.groupValues[2] }.toList()
        val sources = listOf("src/main/java", "src/debug/java").map { file(it) }
            .flatMap { it.walkTopDown() }.filter { it.isFile && it.extension == "kt" }
            .associateBy { it.nameWithoutExtension }
        val missing = components.filter { name ->
            if (name.startsWith("androidx.")) return@filter false
            val simple = name.substringAfterLast('.')
            val source = sources[simple]?.readText() ?: return@filter true
            if ("AndroidShell.install()" in source) return@filter false
            // A subclass inherits attachBaseContext from its parent class.
            val parent = Regex("""class $simple\s*:\s*(\w+)""").find(source)?.groupValues?.get(1)
            parent == null || "AndroidShell.install()" !in (sources[parent]?.readText() ?: "")
        }
        assertEquals("components without AndroidShell.install()", emptyList<String>(), missing)
    }
}
