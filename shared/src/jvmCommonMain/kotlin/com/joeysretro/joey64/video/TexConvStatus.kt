package com.joeysretro.joey64.video

import org.json.JSONArray
import org.json.JSONObject

/** A PNG pack waiting to be converted, with the library game it's for. */
data class TexJob(val pack: TexPack, val romName: String, val save: String?, val title: String)

/**
 * A finished conversion the user hasn't been told about (item 11 section 8):
 * Android posts a notification; Linux's helper writes results.json and the
 * launcher shows each once as an in-app popup, then deletes the entry.
 * [kind] "ready" or "room" (waits for room: [need]/[free] bytes).
 */
data class TexResult(val id: String, val kind: String, val need: Long, val free: Long, val title: String)

/**
 * What the conversion is doing, as TexConvertService writes it to `status.json` for the screens in Joey64's own
 * process. [cur] is the pack on now (null: none); it's only current while [at] is recent (the service writes at least
 * every few seconds, waiting included), so a killed service doesn't leave a bar standing.
 */
data class TexConvStatus(
    val cur: Cur?,
    /** Packs after [cur] in this run. */
    val after: Int,
    /** Packs waiting for room, by id: needed and free bytes. */
    val room: Map<String, Pair<Long, Long>>,
    /** Packs that couldn't be converted this run, by id: why (saved as reason codes). */
    val failed: Map<String, TexFail>,
    val at: Long,
) {
    /**
     * [step] 1 copies (bytes), 2 makes the pack file (textures), 3 makes the pack file from a .htc (its one step, bytes
     * read), 4 takes a pack out of a .zip or .7z (bytes; queue 5t), 5 copies a .hts in (bytes; queue 5ad); [playing] is
     * the game being played while it waits.
     */
    data class Cur(val id: String, val shown: String, val step: Int, val done: Long, val total: Long, val playing: String?) {
        val percent get() = if (total <= 0) 0 else ((done * 100) / total).toInt().coerceIn(0, 99)
    }

    /** Still being written (the service is alive). */
    val fresh get() = System.currentTimeMillis() - at < STALE_MS

    fun toJson(): JSONObject = JSONObject().put("at", at).put("after", after)
        .put("cur", cur?.let { JSONObject().put("id", it.id).put("shown", it.shown).put("step", it.step).put("done", it.done).put("total", it.total).put("playing", it.playing) })
        .put("room", JSONObject().also { o -> room.forEach { (k, v) -> o.put(k, JSONArray().put(v.first).put(v.second)) } })
        .put("failed", JSONObject(failed.mapValues { it.value.encode() } as Map<*, *>))

    companion object {
        const val STALE_MS = 15_000L

        fun of(o: JSONObject): TexConvStatus = TexConvStatus(
            o.optJSONObject("cur")?.let { c -> Cur(c.getString("id"), c.optString("shown"), c.optInt("step", 1), c.optLong("done"), c.optLong("total"),
                c.optString("playing").takeIf { it.isNotEmpty() && !c.isNull("playing") }) },
            o.optInt("after"),
            o.optJSONObject("room")?.let { r -> r.keys().asSequence().associateWith { k -> r.getJSONArray(k).let { it.getLong(0) to it.getLong(1) } } } ?: emptyMap(),
            o.optJSONObject("failed")?.let { f -> f.keys().asSequence().mapNotNull { k -> TexFail.read(f.getString(k))?.let { k to it } }.toMap() } ?: emptyMap(),
            o.optLong("at"))

        fun read(store: TexPackStore): TexConvStatus? = StoreFiles.readJson(store.statusFile)?.let { try { of(it) } catch (e: Exception) { null } }
    }
}

