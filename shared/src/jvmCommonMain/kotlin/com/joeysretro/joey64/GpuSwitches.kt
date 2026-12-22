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

    /**
     * Looks at joey64-data's switches.json again when the kept one is 15
     * minutes old (or missing), both platforms (item 12 section 4; the
     * drivers/order.json ranking stays Android's). Debug builds read a
     * stand-in from files/dev_drivers_base. Network: off the main thread.
     */
    fun refresh(env: com.joeysretro.joey64.platform.OnlineEnv) {
        val f = File(File(env.files, "drivers"), "switches.json")
        if (!DataFeed.due(f)) return
        try {
            val got = DataFeed.get(base(env) + PATH, f, 64 * Capped.KB, "switches.json", env.build.versionName)
            if (got !is DataFeed.Got.New) return
            val text = String(got.bytes, Charsets.UTF_8)
            org.json.JSONObject(text)
            f.parentFile?.mkdirs()
            val part = File(f.parentFile, f.name + ".part")
            part.writeText(text)
            if (!part.renameTo(f)) { part.delete(); throw IOException("can't keep ${f.name}") }
            DataFeed.keep(f, got)
        } catch (e: DataFeed.NotPublished) {
            f.parentFile?.mkdirs(); f.writeText(""); DataFeed.forget(f)
        } catch (e: Exception) {
            JLog.w(TAG, "GPU switches not read ($e), ${if (f.exists()) "using the kept ones" else "none yet"}")
        }
    }

    private fun base(env: com.joeysretro.joey64.platform.OnlineEnv): String {
        if (env.build.debug) {
            val dev = try { File(env.files, "dev_drivers_base").readText().trim() } catch (e: IOException) { "" }
            if (dev.isNotEmpty()) return dev.trimEnd('/') + "/"
        }
        return com.joeysretro.joey64.staterequest.StateRequests.BASE
    }

    private const val PATH = "drivers/switches.json"
    private const val TAG = "Joey64Drivers"

    /** The kept copy's entries, no network ([filesDir]/drivers/switches.json). */
    fun cached(filesDir: File): Map<String, Map<String, String>> = try {
        val f = File(File(filesDir, "drivers"), "switches.json")
        if (f.isFile && f.length() > 0) parse(f.readText()) else emptyMap()
    } catch (e: Exception) { emptyMap() }
}
