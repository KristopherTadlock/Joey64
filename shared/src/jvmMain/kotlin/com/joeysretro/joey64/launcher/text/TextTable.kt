package com.joeysretro.joey64.launcher.text

import java.io.BufferedReader
import java.io.InputStream
import java.util.Locale

/**
 * One language's strings by id, read whole (devtools/gen-compose-resources.py writes the files): the first showing of a
 * page asks for a hundred of them, and Compose's own lookup opens and unpacks its file again for each, on the thread that
 * draws. [languages]: the nearest first, English last, so a text a translation lacks is the English one.
 */
internal class TextTable(private val languages: List<Map<Int, String>>) {
    /** The text as it is written, its places for arguments too; null when no file has it. */
    fun raw(id: Int): String? {
        for (l in languages) l[id]?.let { return it }
        return null
    }

    companion object {
        /** The files for [locale], as Compose picks its own: language and region, the language alone, English. */
        fun names(locale: Locale): List<String> = buildList {
            if (locale.language.isNotEmpty()) {
                if (locale.country.isNotEmpty()) add("texts-${locale.language}-r${locale.country}.txt")
                add("texts-${locale.language}.txt")
            }
            add("texts.txt")
        }

        fun load(locale: Locale, open: (String) -> InputStream?): TextTable =
            TextTable(names(locale).mapNotNull { name -> open(name)?.use { parse(it.bufferedReader()) } })

        internal fun parse(lines: BufferedReader): Map<Int, String> {
            val out = HashMap<Int, String>(8192)
            while (true) {
                val line = lines.readLine() ?: break
                val tab = line.indexOf('\t')
                if (tab > 0) out[line.substring(0, tab).toInt()] = unescape(line, tab + 1)
            }
            return out
        }

        private fun unescape(line: String, from: Int): String {
            if (line.indexOf('\\', from) < 0) return line.substring(from)
            val out = StringBuilder(line.length - from)
            var i = from
            while (i < line.length) {
                val c = line[i++]
                if (c != '\\' || i == line.length) { out.append(c); continue }
                when (val e = line[i++]) {
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    else -> out.append(e)
                }
            }
            return out.toString()
        }
    }
}

/**
 * [args] in the places of [text]: "%1$s" and "%1$d", which is all the generated texts have (gen-compose-resources.py).
 * A place with no argument stays as it is written.
 */
internal fun fillArgs(text: String, args: Array<out Any>): String {
    if (args.isEmpty() || text.indexOf('%') < 0) return text
    val out = StringBuilder(text.length + 16)
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '%') {
            var j = i + 1
            var n = 0
            while (j < text.length && text[j] in '0'..'9' && n < 1000) n = n * 10 + (text[j++] - '0')
            if (j > i + 1 && j + 1 < text.length && text[j] == '$' && (text[j + 1] == 's' || text[j + 1] == 'd') && n in 1..args.size) {
                out.append(args[n - 1].toString())
                i = j + 2
                continue
            }
        }
        out.append(c)
        i++
    }
    return out.toString()
}

/** The strings in the language in use. A language change ([Locale.setDefault]) reads the other files at the next text. */
object JvmTexts {
    private class Loaded(val locale: Locale, val table: TextTable)
    @Volatile private var loaded: Loaded? = null

    /** Reads them now, on any thread: the shell does so at the start, beside its other work. */
    fun preload() { table() }

    internal fun table(): TextTable {
        val locale = Locale.getDefault()
        loaded?.let { if (it.locale == locale) return it.table }
        return synchronized(this) {
            loaded?.takeIf { it.locale == locale }?.table
                ?: TextTable.load(locale) { name ->
                    JvmTexts::class.java.classLoader?.getResourceAsStream(
                        "composeResources/com.joeysretro.joey64.shared.generated.resources/files/$name")
                }.also { loaded = Loaded(locale, it) }
        }
    }
}
