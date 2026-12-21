package com.joeysretro.joey64

import java.io.File
import java.io.IOException

/**
 * Per-GPU changes to [GpuRules.settings] without a release (2026-12-11): joey64-data's `drivers/switches.json` on
 * release, {"version":1,"gpus":{"mali-g57":{"PARALLEL_RDP_ZSKIP":"0"},"all":{...}}}. A GPU is keyed by its family
 * ([key]: "adreno 650", "mali-g57"); "all" applies everywhere, a GPU's own entry over it. An entry only changes the
 * value of a switch GpuRules already sets on this device (it can turn a tweak off or retune it, never add one), and the
 * value is short and plain ([VALUE]). --es env still wins, as over every GPU setting. The launcher looks at it again when
 * the kept copy is 15 minutes old ([refresh], off the main thread; [DataFeed]); the game screen reads the kept copy.
 */
object GpuSwitches {
    private val VALUE = Regex("[0-9A-Za-z._-]{1,16}")

    fun key(f: GpuRules.Family): String? = when (f.vendor) {
        GpuRules.Vendor.ADRENO -> if (f.model > 0) "adreno ${f.model}" else null
        GpuRules.Vendor.MALI -> if (f.model > 0) "mali-g${f.model}" else null
        GpuRules.Vendor.OTHER -> null
    }

    /** The file's entries, keys lower case; a file of another version, or broken, is empty. */
    fun parse(text: String): Map<String, Map<String, String>> = try {
        val o = org.json.JSONObject(text)
        if (o.optInt("version") != 1) emptyMap() else {
            val g = o.optJSONObject("gpus")
            val out = HashMap<String, Map<String, String>>()
            if (g != null) for (k in g.keys()) {
                val e = g.optJSONObject(k) ?: continue
                val m = LinkedHashMap<String, String>()
                for (s in e.keys()) { val v = e.optString(s); if (VALUE.matches(v)) m[s] = v }
                out[k.lowercase().trim()] = m
            }
            out
        }
    } catch (e: Exception) { emptyMap() }

    /** [list] with this GPU's changes: only keys already in it change, each change says so in its rule. */
    fun apply(list: List<GpuRules.Setting>, entries: Map<String, Map<String, String>>, f: GpuRules.Family): List<GpuRules.Setting> {
        val mine = HashMap<String, String>()
        entries["all"]?.let { mine.putAll(it) }
        key(f)?.let { k -> entries[k]?.let { mine.putAll(it) } }
        if (mine.isEmpty()) return list
        return list.map { st ->
            val v = mine[st.key]
            if (v == null || v == st.value) st else st.copy(value = v, rule = "${st.rule}; ${st.value} -> $v by joey64-data switches.json")
        }
    }

    /** The kept copy's entries, no network ([filesDir]/drivers/switches.json; item 12 fetches it on Linux). */
    fun cached(filesDir: File): Map<String, Map<String, String>> = try {
        val f = File(File(filesDir, "drivers"), "switches.json")
        if (f.isFile && f.length() > 0) parse(f.readText()) else emptyMap()
    } catch (e: Exception) { emptyMap() }
}
