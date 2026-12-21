package com.joeysretro.joey64.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import com.joeysretro.joey64.JLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * The picked overlays folder, the overlays found in it, recent ones, ones that didn't load, found holes and Place the
 * game for each, and the copies the host reads. All under `files/video/overlays/`.
 */
class RaOverlayStore(private val context: Context) {
    val dir = File(context.filesDir, "video/overlays")
    private val folderFile = File(dir, "folder.json")
    private val indexFile = File(dir, "index.json")
    private val recentFile = File(dir, "recent.json")
    private val failedFile = File(dir, "failed.json")
    private val holesFile = File(dir, "holes.json")
    private val placesFile = File(dir, "places.json")

    data class Folder(val uri: String, val name: String)
    /** An overlay .cfg in the folder: its path, and whether it has touch buttons (listed greyed). */
    data class Entry(val rel: String, val touch: Boolean)

    fun folder(): Folder? = readJson(folderFile)?.let { o ->
        val u = o.optString("uri"); val n = o.optString("name")
        if (u.isEmpty() || n.isEmpty()) null else Folder(u, n)
    }

    /** The picked folder (its read permission kept across restarts). */
    suspend fun setFolder(uri: Uri): Boolean {
        val saved = StoreFiles.selectFolder(context, uri, save = {
            val name = displayName(uri) ?: "Overlays"
            writeJson(folderFile, com.joeysretro.joey64.platform.PlatformValues.preserving(JSONObject().put("uri", uri.toString()).put("name", com.joeysretro.joey64.controls.ControlsStore.safe(name)), readJson(folderFile), com.joeysretro.joey64.platform.PlatformKind.Android))
        }, selected = { folder()?.uri })
        if (saved) indexFile.delete()
        return saved
    }

    /** The overlays found last time, or null before a scan. */
    fun index(): List<Entry>? {
        val f = folder() ?: return null
        val o = readJson(indexFile) ?: return null
        if (o.optString("uri") != f.uri) return null
        val a = o.optJSONArray("overlays") ?: return null
        // An entry that isn't an overlay (a damaged file) is left out: this runs as a game starts (code audit 3, p4 L4).
        return (0 until a.length()).mapNotNull { i ->
            val e = a.optJSONObject(i) ?: return@mapNotNull null
            val rel = e.optString("rel").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Entry(rel, e.optBoolean("touch"))
        }
    }

    /** Reads every .cfg in the folder (slow on a big folder: off the main thread). */
    fun scan(): List<Entry> {
        val f = folder() ?: return emptyList()
        val tree = TreeReader(context, Uri.parse(f.uri))
        val out = ArrayList<Entry>()
        tree.walk("") { rel ->
            if (!rel.lowercase(Locale.ROOT).endsWith(".cfg")) return@walk
            val cfg = tree.readText(rel)?.let { RaOverlay.parse(it, rel) } ?: return@walk
            if (cfg.images.isNotEmpty() || cfg.touch) out.add(Entry(rel, cfg.touch))
        }
        out.sortWith(compareBy({ Slang.folder(it.rel).lowercase(Locale.ROOT) }, { it.rel.lowercase(Locale.ROOT) }))
        writeJson(indexFile, JSONObject().put("uri", f.uri).put("overlays",
            JSONArray(out.map { JSONObject().put("rel", it.rel).put("touch", it.touch) })))
        JLog.i(TAG, "overlays: ${out.size} in ${f.name}")
        return out
    }

    fun value(rel: String): String = RaOverlay.PREFIX + (folder()?.name ?: "Overlays") + "/" + rel
    fun matchValue(): String = RaOverlay.MATCH + (folder()?.name ?: "Overlays")

    fun relOf(value: String): String? {
        val f = folder() ?: return null
        val v = value.removePrefix(RaOverlay.PREFIX)
        return if (v.startsWith(f.name + "/")) v.removePrefix(f.name + "/") else null
    }

    /** The copy of the .cfg the host's image is read from. */
    fun localCfg(value: String): File = Slang.under(dir, value.removePrefix(RaOverlay.PREFIX))

    /** The overlays in the folder named like games (Match each game): for [names] of one game, its overlay's value. */
    fun matchFor(names: List<String>): String? {
        val list = index()?.filter { !it.touch }?.map { it.rel } ?: return null
        return RaOverlay.match(names, list)?.let { value(it) }
    }

    /** True when some of the folder's overlays are named like games in [games] (each a game's names). */
    fun matchCount(games: List<List<String>>): Int {
        val list = index()?.filter { !it.touch }?.map { it.rel } ?: return 0
        return games.count { RaOverlay.match(it, list) != null }
    }

    /**
     * Copies the .cfg and its images from the picked folder (again, so changes there come along). Null when done,
     * else why not (also recorded as [fail]).
     */
    fun import(value: String): String? {
        val rel = relOf(value) ?: return if (localCfg(value).isFile) null else "the folder it was in isn't picked any more".also { fail(value, it) }
        val f = folder() ?: return "no folder"
        val tree = TreeReader(context, Uri.parse(f.uri))
        val text = tree.readText(rel) ?: return "can't read $rel".also { fail(value, it) }
        val cfg = RaOverlay.parse(text, rel)
        if (cfg.images.isEmpty()) return "it names no image".also { fail(value, it) }
        val root = File(dir, f.name)
        for (img in cfg.images) {
            if (!tree.exists(img.path)) return "its image ${img.path} isn't in the folder".also { fail(value, it) }
            if (!tree.copy(img.path, File(root, img.path))) return "can't copy ${img.path}".also { fail(value, it) }
        }
        if (!tree.copy(rel, File(root, rel))) return "can't copy $rel".also { fail(value, it) }
        loaded(value)
        return null
    }

    fun ensure(value: String): String? = if (localCfg(value).isFile) null else import(value)

    /** The copied image for the screen's orientation, or null. */
    fun imageFile(value: String, portrait: Boolean): File? {
        val cfgFile = localCfg(value)
        val rel = value.removePrefix(RaOverlay.PREFIX).substringAfter('/')
        val cfg = try { RaOverlay.parse(cfgFile.readText(), rel) } catch (e: Exception) { return null }
        val img = RaOverlay.pick(cfg, portrait) ?: return null
        return Slang.under(dir, value.removePrefix(RaOverlay.PREFIX).substringBefore('/') + "/" + img.path).takeIf { it.isFile }
    }

    /** The hole in [image] (found once, kept by the image's size and date), and the image's size. */
    fun holeOf(image: File): Triple<RaOverlay.Hole?, Int, Int>? {
        val key = "${image.path}:${image.length()}:${image.lastModified()}"
        val o = readJson(holesFile) ?: JSONObject()
        o.optJSONObject(key)?.let { h -> return Triple(RaOverlay.Hole.of(h.optString("hole")), h.optInt("w"), h.optInt("h")) }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(image.path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 480) sample *= 2
        val bmp = BitmapFactory.decodeFile(image.path, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
            ?: return null
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val alpha = IntArray(px.size) { (px[it] ushr 24) and 255 }
        val hole = RaOverlay.hole(alpha, bmp.width, bmp.height)
        o.put(key, JSONObject().put("hole", hole?.toString() ?: "").put("w", bounds.outWidth).put("h", bounds.outHeight))
        writeJson(holesFile, o)
        JLog.i(TAG, "overlays: hole in ${image.name}: ${hole ?: "none"}")
        return Triple(hole, bounds.outWidth, bounds.outHeight)
    }

    /** Place the game for an overlay (tenths of a percent of the screen), when the user moved it. */
    fun place(value: String): Triple<Int, Int, Int>? = readJson(placesFile)?.optString(value)?.let { s ->
        s.split(',').mapNotNull { it.trim().toIntOrNull() }.takeIf { it.size == 3 && it[2] > 0 }?.let { Triple(it[0], it[1], it[2]) }
    }

    /** Sets (or with null, forgets: back to what was found) Place the game for an overlay. */
    fun setPlace(value: String, p: Triple<Int, Int, Int>?) {
        val o = readJson(placesFile) ?: JSONObject()
        if (p == null) o.remove(value) else o.put(value, "${p.first},${p.second},${p.third}")
        writeJson(placesFile, o)
    }

    fun recent(): List<String> = readJson(recentFile)?.optJSONArray("recent")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()

    fun used(value: String) {
        val list = (listOf(value) + recent().filter { it != value }).take(5)
        writeJson(recentFile, JSONObject().put("recent", JSONArray(list)))
    }

    fun failures(): Map<String, String> = readJson(failedFile)?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } } ?: emptyMap()

    fun fail(value: String, message: String) {
        JLog.e(TAG, "overlay $value didn't load: $message")
        val m = failures().toMutableMap(); m[value] = message
        writeJson(failedFile, JSONObject(m as Map<*, *>))
    }

    fun loaded(value: String) {
        val m = failures()
        if (value in m) writeJson(failedFile, JSONObject((m - value) as Map<*, *>))
    }

    private fun displayName(uri: Uri): String? = StoreFiles.treeName(context, uri)
    private fun readJson(f: File): JSONObject? = StoreFiles.readJson(f)
    private fun writeJson(f: File, o: JSONObject) = StoreFiles.writeJson(f, o, TAG)

    private companion object { const val TAG = "Joey64Video" }
}
