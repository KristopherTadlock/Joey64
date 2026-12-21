package com.joeysretro.joey64.launcher.library

import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.data.LibraryGame
import com.joeysretro.joey64.launcher.text.Words

/**
 * Copies of a game that look alike in the grid and in Search (approved mockup A, 2026-11-11;
 * scratchpad regional/build_regional.py). The 1,231-game test on the Odin 3 showed three identical
 * "007 - The World Is Not Enough" tiles: the Short name style cuts "(USA)", "(v2) (Beta)" and "(Rev 1)" off, and their
 * box art is the same. A game whose short name another game on the same screen also has gets a line under its name
 * saying which copy it is: "USA", "USA · v2 · Beta", "Japan · Rev 1".
 *
 * The line is the region (the name's region tag, else the header's destination code), then the name's tags that not
 * every copy has; tags they all share are left out ("Proto", "Aftermarket"), and the languages ("En,Fr,De") only
 * count when the copies would look alike without them. Pure, so CopyLabelsTest checks it.
 */
object CopyLabels {

    /** Each game in [games] that shares its short name with another one there, to its line. Games with no line aren't in it. */
    fun of(words: Words, games: List<LibraryGame>): Map<Long, String> {
        val groups = games.groupBy { LibraryArrange.shortTitle(it.title).lowercase() }.values.filter { it.size > 1 }
        if (groups.isEmpty()) return emptyMap()
        val out = HashMap<Long, String>()
        for (group in groups) {
            val lines = lines(words, group.map { it.title to it.region })
            group.zip(lines).forEach { (g, line) -> if (line.isNotEmpty()) out[g.id] = line }
        }
        return out
    }

    /** The lines for one group of look-alike copies, given each one's name and header destination code, in order. */
    fun lines(words: Words, copies: List<Pair<String, Char?>>): List<String> {
        if (copies.isEmpty()) return emptyList()
        val sep = words.get(Str.common_separator)
        // The name's own tags are data (No-Intro's English); the header's region and "Bad dump" are worded here.
        val parts = copies.map { (title, code) -> partsOf(title, code) }
        fun said(tag: String) = NICE_WORDS[tag]?.let { words.get(it) } ?: tag
        fun region(p: Parts) = p.region ?: p.headerRegion?.let { words.get(it) }
        val shared = parts.map { it.other.toSet() }.reduce { a, b -> a intersect b }
        val lines = parts.map { p -> (listOfNotNull(region(p)) + p.other.filter { it !in shared }.map(::said)).joinToString(sep) }
        if (lines.toSet().size == lines.size) return lines
        // Still alike: the languages are what's left to tell them apart.
        return parts.zip(lines).map { (p, line) -> listOf(line, p.languages.orEmpty()).filter { it.isNotEmpty() }.joinToString(sep) }
    }


    /** [region]: the name's region tag; else [headerRegion], the header's as a string id. */
    private class Parts(val region: String?, val headerRegion: StrId?, val languages: String?, val other: List<String>)

    /** The tags after a name's short part: its first region tag, its first language list, and the rest in order. */
    private fun partsOf(title: String, code: Char?): Parts {
        val tail = title.substring(LibraryArrange.shortTitle(title).length.coerceAtMost(title.length))
        var region: String? = null
        var languages: String? = null
        val other = ArrayList<String>()
        for (m in TAG.findAll(tail)) {
            val tag = (m.groups[1] ?: m.groups[2])?.value?.trim().orEmpty()
            when {
                tag.isEmpty() -> {}
                region == null && tag.split(',').all { it.trim() in REGIONS } -> region = tag
                languages == null && LANGUAGES.matches(tag.replace(" ", "")) -> languages = tag
                tag in NICE_WORDS -> other += tag
                tag in LEFT_OUT -> {}
                else -> other += tag
            }
        }
        return Parts(region, if (region == null) fromHeader(code) else null, languages, other)
    }

    /** The header's destination code as a region, for a name without a region tag (a file name, a hack). */
    private fun fromHeader(code: Char?): StrId? = when (code) {
        'E' -> Str.region_usa
        'N' -> Str.region_canada
        'A' -> Str.copy_region_japan_usa
        'J' -> Str.region_japan
        'P', 'X', 'Y', 'Z' -> Str.region_europe
        'D' -> Str.region_germany
        'F' -> Str.region_france
        'I' -> Str.region_italy
        'S' -> Str.region_spain
        'H' -> Str.region_netherlands
        'W' -> Str.region_scandinavia
        'U' -> Str.region_australia
        'B' -> Str.region_brazil
        'C' -> Str.region_china
        'K' -> Str.region_korea
        else -> null
    }

    private val TAG = Regex("""\(([^)]*)\)|\[([^\]]*)\]""")
    private val LANGUAGES = Regex("""[A-Z][a-z](,[A-Z][a-z])*""")
    /** No-Intro and GoodN64 names' region words. */
    private val REGIONS = setOf("USA", "Europe", "Japan", "World", "Germany", "France", "Spain", "Italy", "Brazil", "Australia",
        "Korea", "China", "Asia", "Canada", "Netherlands", "Sweden", "Scandinavia", "UK", "Taiwan", "Hong Kong", "Russia", "Unknown")
    /** Tags said in words ("[b]" is a bad dump). */
    private val NICE_WORDS = mapOf("b" to Str.copy_bad_dump)
    /** Tags left out: "[!]", a good dump, tells nothing apart. */
    private val LEFT_OUT = setOf("!")
}
