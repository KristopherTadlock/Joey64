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
            """<(activity|service|receiver|provider)(?=[\s>])[^>]*?android:name="([^"]+)"""",
            RegexOption.DOT_MATCHES_ALL,
        ).findAll(manifest).map { it.groupValues[2] }.toList()
        // Keyed by every class/object declared, not by filename:
        // PipelineWarmupService lives in PipelineWarmup.kt.
        val sources = mutableMapOf<String, String>()
        for (root in listOf("src/main/java", "src/debug/java").map { file(it) })
            for (f in root.walkTopDown()) {
                if (!f.isFile || f.extension != "kt") continue
                val text = f.readText()
                for (m in Regex("""(?:class|object)\s+(\w+)""").findAll(text))
                    sources.putIfAbsent(m.groupValues[1], text)
            }
        val missing = components.filter { name ->
            if (name.startsWith("androidx.")) return@filter false
            val simple = name.substringAfterLast('.')
            val source = sources[simple] ?: return@filter true
            if ("AndroidShell.install()" in source) return@filter false
            // A subclass inherits attachBaseContext from its parent class.
            val parent = Regex("""class $simple\s*:\s*(\w+)""").find(source)?.groupValues?.get(1)
            parent == null || "AndroidShell.install()" !in (sources[parent] ?: "")
        }
        assertEquals("components without AndroidShell.install()", emptyList<String>(), missing)
    }
}
