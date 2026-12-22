package com.joeysretro.joey64.video

/**
 * Trim the game's border, one border for the whole play (2026-12-08).
 * `assets/gametrim.tsv`: each game's border by its full header code (region
 * letter included), left / top / right / bottom in ten thousandths of the
 * picture. A game not listed gets no crop: every crop is a measured row.
 * Shared (item 11 section 6); each platform supplies the asset text once
 * ([load]) — Android from its assets, Linux from its bundled assets.
 */
object GameTrim {
    @Volatile private var table: Map<String, IntArray>? = null

    /** Install the table from [text] (the platform's gametrim.tsv); first call wins. */
    fun load(text: String) {
        if (table == null) synchronized(this) { if (table == null) table = parse(text) }
    }

    /** [gameCode]'s measured border (4 values), or null when it has none listed (or no table loaded). */
    fun of(gameCode: String?): IntArray? {
        val code = gameCode?.takeIf { it.length >= 4 }?.take(4)?.uppercase() ?: return null
        return table?.get(code)
    }

    /** [gameCode]'s border in [tableText], for callers holding the asset text. */
    fun of(tableText: String, gameCode: String?): IntArray? {
        load(tableText); return of(gameCode)
    }

    /** "code<TAB>l<TAB>t<TAB>r<TAB>b" lines; '#' lines and bad lines are skipped. */
    fun parse(text: String): Map<String, IntArray> = text.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .mapNotNull { line ->
            val f = line.split('\t')
            if (f.size < 5 || f[0].length != 4) return@mapNotNull null
            val v = f.subList(1, 5).map { it.trim().toIntOrNull() ?: return@mapNotNull null }
            if (v.any { it < 0 || it > 4000 }) return@mapNotNull null
            f[0].uppercase() to v.toIntArray()
        }.toMap()
}
