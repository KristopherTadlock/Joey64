package com.joeysretro.joey64.controls

/** saves/transferpak/ports.txt lines: the copy name each port was last given. */
object Ports {
    data class PortNote(val tag: Int, val at: Long)

    fun parsePorts(text: String?): Map<String, PortNote> = text.orEmpty().lines().mapNotNull { l ->
        val p = l.split('\t')
        val tag = p.getOrNull(2)?.toIntOrNull()
        if (p.size == 4 && tag != null && tag in 1..8) "${p[0]}\t${p[1]}" to PortNote(tag, p[3].toLongOrNull() ?: 0L) else null
    }.toMap()

    /** [a] and [b] together: each port and game's newest line, and of the lines naming one copy only the newest. */
    fun mergePorts(a: Map<String, PortNote>, b: Map<String, PortNote>): Map<String, PortNote> {
        val all = HashMap(a)
        for ((k, v) in b) if ((all[k]?.at ?: Long.MIN_VALUE) < v.at) all[k] = v
        val holder = HashMap<String, Pair<String, PortNote>>()
        for ((k, v) in all) {
            val copy = k.substringAfter('\t') + "|" + v.tag
            val h = holder[copy]
            if (h == null || h.second.at < v.at || (h.second.at == v.at && h.first > k)) holder[copy] = k to v
        }
        return holder.values.associate { it }.toSortedMap()
    }

    fun portsText(m: Map<String, PortNote>) = m.entries.joinToString("") { "${it.key}\t${it.value.tag}\t${it.value.at}\n" }
}
