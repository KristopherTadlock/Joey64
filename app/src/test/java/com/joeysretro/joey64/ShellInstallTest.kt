package com.joeysretro.joey64

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Every manifest component that can start a process installs the Android
 * shell (JLog sink, ResTable, credentials) from its entry point: the
 * warm-up services didn't, and their session log silently went to println.
 * Library components (FileProvider) and activity aliases (same class as
 * their target) are the only exemptions; a subclass inherits its parent's
 * install (PipelineWarmup2Service).
 *
 * The match is per class, not per file: the install call must sit in the
 * component's own attachBaseContext (onReceive for a receiver, onCreate
 * for a provider), or in that method of a superclass in its chain. An
 * install call elsewhere in the same file, or in another method of the
 * same class, does not count.
 */
class ShellInstallTest {
    private fun file(path: String): File =
        listOf(File(path), File("app/$path")).first { it.exists() }

    /** One class declaration: its superclass's simple name and its body. */
    private class Decl(val parent: String?, val body: String)

    /** Comments and string literals out, so brace matching sees only code. */
    private fun strip(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            when {
                text.startsWith("//", i) -> {
                    while (i < text.length && text[i] != '\n') i++
                }
                text.startsWith("/*", i) -> {
                    var depth = 1; i += 2
                    while (i < text.length && depth > 0) {
                        if (text.startsWith("/*", i)) { depth++; i += 2 }
                        else if (text.startsWith("*/", i)) { depth--; i += 2 }
                        else i++
                    }
                }
                text.startsWith("\"\"\"", i) -> {
                    i += 3
                    while (i < text.length && !text.startsWith("\"\"\"", i)) i++
                    i = minOf(i + 3, text.length)
                }
                text[i] == '"' || text[i] == '\'' -> {
                    val quote = text[i]; i++
                    while (i < text.length && text[i] != quote) {
                        if (text[i] == '\\') i++
                        i++
                    }
                    i = minOf(i + 1, text.length)
                }
                else -> { out.append(text[i]); i++ }
            }
        }
        return out.toString()
    }

    /** The `{...}` starting at [open] (which must point at `{`), inclusive. */
    private fun braced(text: String, open: Int): String {
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return text.substring(open, i + 1)
            }
        }
        return text.substring(open)
    }

    /** Every class/object declared in [text], keyed by simple name. */
    private fun decls(text: String): Map<String, Decl> {
        val code = strip(text)
        val out = mutableMapOf<String, Decl>()
        for (m in Regex("""\b(?:class|object)\s+(\w+)""").findAll(code)) {
            // The body opens at the first { outside the constructor parens.
            var parens = 0
            var open = -1
            for (i in m.range.last + 1 until code.length) {
                when (code[i]) {
                    '(' -> parens++
                    ')' -> parens--
                    '{' -> if (parens == 0) open = i
                }
                if (open >= 0) break
            }
            val header = code.substring(m.range.last + 1, if (open >= 0) open else code.length)
            val parent = Regex(""":\s*(?:[\w.]+\.)?(\w+)""").find(header)?.groupValues?.get(1)
            out.putIfAbsent(m.groupValues[1], Decl(parent, if (open >= 0) braced(code, open) else ""))
        }
        return out
    }

    /** The body of member function [name] declared directly in [classBody]. */
    private fun memberFun(classBody: String, name: String): String? {
        for (m in Regex("""\bfun\s+$name\s*\(""").findAll(classBody)) {
            // Member level is brace depth 1 (inside the class body only);
            // a same-named function in a nested class/object is not it.
            val before = classBody.take(m.range.first)
            if (before.count { it == '{' } - before.count { it == '}' } != 1) continue
            val open = classBody.indexOf('{', m.range.last)
            if (open < 0) return null
            return braced(classBody, open)
        }
        return null
    }

    @Test fun everyComponentInstallsTheShell() {
        val manifest = file("src/main/AndroidManifest.xml").readText() +
            file("src/debug/AndroidManifest.xml").readText()
        val components = Regex(
            """<(activity|service|receiver|provider)(?=[\s>])[^>]*?android:name="([^"]+)"""",
            RegexOption.DOT_MATCHES_ALL,
        ).findAll(manifest).map { it.groupValues[1] to it.groupValues[2] }.toList()
        // Keyed by every class/object declared, not by filename:
        // PipelineWarmupService lives in PipelineWarmup.kt.
        val classes = mutableMapOf<String, Decl>()
        for (root in listOf("src/main/java", "src/debug/java").map { file(it) })
            for (f in root.walkTopDown())
                if (f.isFile && f.extension == "kt")
                    for ((name, decl) in decls(f.readText())) classes.putIfAbsent(name, decl)
        val missing = components.filter { (kind, name) ->
            if (name.startsWith("androidx.")) return@filter false
            val entry = when (kind) {
                "receiver" -> "onReceive"
                "provider" -> "onCreate"
                else -> "attachBaseContext"
            }
            // Walk the superclass chain: PipelineWarmup2Service inherits
            // PipelineWarmupService's attachBaseContext.
            var simple: String? = name.substringAfterLast('.')
            val seen = mutableSetOf<String>()
            var installs = false
            while (simple != null && seen.add(simple)) {
                val decl = classes[simple] ?: break
                val body = memberFun(decl.body, entry)
                if (body != null && "AndroidShell.install()" in body) { installs = true; break }
                simple = decl.parent
            }
            !installs
        }.map { it.second }
        assertEquals("components without AndroidShell.install() in their entry point",
            emptyList<String>(), missing)
    }
}
