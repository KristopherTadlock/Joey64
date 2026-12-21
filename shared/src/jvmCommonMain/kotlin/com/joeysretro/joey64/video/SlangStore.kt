package com.joeysretro.joey64.video

import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.text.Words
import com.joeysretro.joey64.Capped
import com.joeysretro.joey64.JLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * The picked folder, the presets found in it, recent ones, ones that didn't load, and the copies the host reads.
 * All under `files/video/slang/`.
 */
class SlangStore(private val platform: com.joeysretro.joey64.launcher.host.JoeyPlatform) {
    val dir = File(platform.dirs.files, "video/slang")
    private val folderFile = File(dir, "folder.json")
    private val indexFile = File(dir, "index.json")
    private val recentFile = File(dir, "recent.json")
    private val failedFile = File(dir, "failed.json")

    data class Folder(val uri: String, val name: String)

    fun folder(): Folder? = readJson(folderFile)?.let { com.joeysretro.joey64.platform.PlatformValues.split(it, platform.caps.kind).first }?.let { o ->
        val u = o.optString("uri"); val n = o.optString("name")
        if (u.isEmpty() || n.isEmpty()) null else Folder(u, n)
    }

    /** The picked folder (its read permission kept across restarts). */
    suspend fun setFolder(ref: String): Boolean {
        val saved = StoreFiles.selectFolder(platform, ref, save = {
            val name = displayName(ref) ?: "Shaders"
            writeJson(folderFile, com.joeysretro.joey64.platform.PlatformValues.preserving(JSONObject().put("uri", ref).put("name", com.joeysretro.joey64.controls.ControlsStore.safe(name)), readJson(folderFile), platform.caps.kind))
        }, selected = { folder()?.uri })
        if (saved) indexFile.delete()
        return saved
    }

    /** The presets found last time (paths in the folder), or null before a scan. */
    fun index(): List<String>? {
        val f = folder() ?: return null
        val o = readJson(indexFile) ?: return null
        if (o.optString("uri") != f.uri) return null
        val a = o.optJSONArray("presets") ?: return null
        return (0 until a.length()).map { a.getString(it) }
    }

    /** Looks through the whole folder for .slangp files (slow on a big folder: off the main thread). */
    fun scan(): List<String> {
        val f = folder() ?: return emptyList()
        val tree = TreeReader(platform, f.uri)
        val out = ArrayList<String>()
        tree.walk("") { rel -> if (rel.lowercase(Locale.ROOT).endsWith(".slangp")) out.add(rel) }
        out.sortWith(compareBy({ Slang.folder(it).lowercase(Locale.ROOT) }, { it.lowercase(Locale.ROOT) }))
        writeJson(indexFile, JSONObject().put("uri", f.uri).put("presets", JSONArray(out)))
        JLog.i(TAG, "slang: ${out.size} presets in ${f.name}")
        return out
    }

    /** The Shader value for a preset in the picked folder. */
    fun value(rel: String): String = Slang.PREFIX + (folder()?.name ?: "Shaders") + "/" + rel

    /** The path in the picked folder for [value], when it's from that folder. */
    fun relOf(value: String): String? {
        val f = folder() ?: return null
        val v = value.removePrefix(Slang.PREFIX)
        return if (v.startsWith(f.name + "/")) v.removePrefix(f.name + "/") else null
    }

    /** The copy the host reads. */
    fun localFile(value: String): File = Slang.under(dir, value.removePrefix(Slang.PREFIX))

    /** Whether the Shader value [shader] runs a RetroArch preset ([Slang.of], a Your preset's too) given the game at native 1x. */
    fun wantsNative(shader: String?, pictures: PictureStore): Boolean = wantsNative(Slang.of(shader, pictures::preset))

    /** Whether the preset [value] (a Shader value) is given the game at native 1x ([Slang.wantsNative]); false for others. */
    fun wantsNative(value: String?): Boolean {
        if (value == null || !Slang.isSlang(value)) return false
        return try {
            Slang.wantsNative(Slang.presetValues(value.removePrefix(Slang.PREFIX), { p -> Slang.under(dir, p).takeIf { it.isFile }?.readText() }))
        } catch (e: Exception) { false }
    }

    /**
     * Copies the preset and every file it uses from the picked folder (again, so changes there come along).
     * Null when done, else why not (also recorded as [failed]).
     */
    fun import(value: String): String? {
        val rel = relOf(value) ?: return if (localFile(value).isFile) null else "the folder it was in isn't picked any more".also { fail(value, it) }
        val f = folder() ?: return "no folder"
        val tree = TreeReader(platform, f.uri)
        val deps = Slang.deps(rel, { tree.readText(it) }, { tree.exists(it) })
        if (deps.missing.isNotEmpty()) {
            val msg = "not in the picked folder: " + deps.missing.first()
            fail(value, msg)
            return msg
        }
        val root = File(dir, f.name)
        for (p in deps.files) {
            val out = File(root, p)
            val copied = tree.copy(p, out) { staged ->
                val preset = p.lowercase(Locale.ROOT).endsWith(".slangp")
                if (preset || p in deps.moved) {
                    val text = staged.readText()
                    val moved = deps.moved[p].orEmpty()
                    val linked = if (preset) Slang.relink(Slang.forwardSlashes(text), moved.mapKeys { it.key.replace('\\', '/') })
                                 else Slang.relink(text, moved)
                    if (linked != text) staged.writeText(linked)
                }
            }
            if (!copied) { val msg = "can't copy $p"; fail(value, msg); return msg }
        }
        JLog.i(TAG, "slang: copied ${deps.files.size} files for $rel")
        return null
    }

    /** Copies it when there's no copy yet (previews). */
    fun ensure(value: String): String? = if (localFile(value).isFile) null else import(value)

    fun recent(): List<String> = readJson(recentFile)?.optJSONArray("recent")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()

    fun used(value: String) {
        val list = (listOf(value) + recent().filter { it != value }).take(5)
        writeJson(recentFile, JSONObject().put("recent", JSONArray(list)))
    }

    fun failures(): Map<String, String> = readJson(failedFile)?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } } ?: emptyMap()

    fun fail(value: String, message: String) {
        val m = failures().toMutableMap(); m[value] = message
        writeJson(failedFile, JSONObject(m as Map<*, *>))
    }

    fun loaded(value: String) {
        val m = failures()
        if (value in m) writeJson(failedFile, JSONObject((m - value) as Map<*, *>))
    }

    private fun displayName(ref: String): String? = StoreFiles.treeName(platform, ref)
    private fun readJson(f: File): JSONObject? = StoreFiles.readJson(f)
    private fun writeJson(f: File, o: JSONObject) = StoreFiles.writeJson(f, o, TAG)

    private companion object { const val TAG = "Joey64Video" }
}
