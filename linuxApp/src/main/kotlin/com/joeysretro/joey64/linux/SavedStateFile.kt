package com.joeysretro.joey64.linux

import com.joeysretro.joey64.launcher.host.SavedStatePersist
import com.joeysretro.joey64.linux.run.RunContract
import java.io.File
import org.json.JSONObject

/**
 * Item 6 section 4.4: saved state across the game hand-off, through a
 * launch-state file beside item 3's next.json. Written at hand-off
 * (after ON_STOP, before ON_DESTROY), read and deleted at the next
 * launcher start.
 *
 * A Long is written as {"long": n}: JSON has one kind of number, and a small
 * Long came back as an Int. The library's focused game is one, so the library
 * ended with a ClassCastException in its first frame after every game and was
 * started a second time (RG ARC-D, 2026-12-28).
 */
object SavedStateFile {
    private const val LONG = "long"

    private fun file(cache: File = RunContract.cacheDir()): File =
        File(RunContract.runDir(cache), "saved-state.json")

    fun write(cache: File = RunContract.cacheDir()) {
        val snapshot = SavedStatePersist.snapshot()
        val f = file(cache)
        if (snapshot.values.all { it.isEmpty() }) {
            f.delete()
            return
        }
        f.parentFile?.mkdirs()
        val json = JSONObject()
        for ((key, entries) in snapshot) {
            val out = JSONObject()
            for ((name, value) in entries) out.put(name, if (value is Long) JSONObject().put(LONG, value) else value)
            json.put(key, out)
        }
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(json.toString())
        tmp.renameTo(f)
    }

    /** Read and delete; seeds SavedStatePersist for the model factory. */
    fun readAndDelete(cache: File = RunContract.cacheDir()) {
        val f = file(cache)
        if (!f.isFile) return
        val text = runCatching { f.readText() }.getOrNull()
        f.delete()
        if (text == null) return
        val snapshot = runCatching {
            val json = JSONObject(text)
            val out = LinkedHashMap<String, Map<String, Any>>()
            for (key in json.keys()) {
                val entries = json.getJSONObject(key)
                val map = LinkedHashMap<String, Any>()
                for (name in entries.keys()) {
                    when (val v = entries.get(name)) {
                        is String, is Int, is Long, is Boolean -> map[name] = v
                        is JSONObject -> if (v.has(LONG)) map[name] = v.getLong(LONG)
                    }
                }
                out[key] = map
            }
            out
        }.getOrDefault(emptyMap())
        SavedStatePersist.restoredFrom(snapshot)
    }
}
