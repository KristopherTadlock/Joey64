package com.joeysretro.joey64.video

import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.text.Words
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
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
class SlangStore(private val context: Context) {
    val dir = File(context.filesDir, "video/slang")
    private val folderFile = File(dir, "folder.json")
    private val indexFile = File(dir, "index.json")
    private val recentFile = File(dir, "recent.json")
    private val failedFile = File(dir, "failed.json")

    data class Folder(val uri: String, val name: String)

    fun folder(): Folder? = readJson(folderFile)?.let { o ->
        val u = o.optString("uri"); val n = o.optString("name")
        if (u.isEmpty() || n.isEmpty()) null else Folder(u, n)
    }

    /** The picked folder (its read permission kept across restarts). */
    suspend fun setFolder(uri: Uri): Boolean {
        val saved = StoreFiles.selectFolder(context, uri, save = {
            val name = displayName(uri) ?: "Shaders"
            writeJson(folderFile, com.joeysretro.joey64.platform.PlatformValues.preserving(JSONObject().put("uri", uri.toString()).put("name", com.joeysretro.joey64.controls.ControlsStore.safe(name)), readJson(folderFile), com.joeysretro.joey64.platform.PlatformKind.Android))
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
        val tree = TreeReader(context, Uri.parse(f.uri))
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
        val tree = TreeReader(context, Uri.parse(f.uri))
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

    private fun displayName(uri: Uri): String? = StoreFiles.treeName(context, uri)
    private fun readJson(f: File): JSONObject? = StoreFiles.readJson(f)
    private fun writeJson(f: File, o: JSONObject) = StoreFiles.writeJson(f, o, TAG)

    private companion object { const val TAG = "Joey64Video" }
}

// A failed refresh must leave the last offline copy playable. Finish relinking
// before publishing and close the provider stream before committing the new file.
internal fun copyPickedAsset(out: File, rel: String, prepare: (File) -> Unit = {},
                             open: () -> java.io.InputStream?): Boolean {
    return try {
        val parent = requireNotNull(out.parentFile)
        parent.mkdirs()
        val part = File.createTempFile("picked-", ".part", parent)
        try {
            (open() ?: return false).use { input ->
                part.outputStream().use { Capped.copy(input, it, Capped.PICKED_FILE, rel) }
            }
            prepare(part)
            java.nio.file.Files.move(part.toPath(), out.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            true
        } finally {
            part.delete()
        }
    } catch (ex: Exception) { false }
}

/** Reads a picked folder (a document tree) by paths inside it; folder listings are kept while it's used. */
internal class TreeReader(private val context: Context, private val tree: Uri) {
    private data class Entry(val id: String, val dir: Boolean)
    private val listings = HashMap<String, Map<String, Entry>>()
    private val rootId = DocumentsContract.getTreeDocumentId(tree)

    private fun list(id: String): Map<String, Entry> = listings.getOrPut(id) {
        val out = HashMap<String, Entry>()
        try {
            val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
            context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
                while (c.moveToNext()) out[c.getString(1)] = Entry(c.getString(0), c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
            }
        } catch (e: Exception) { JLog.e("Joey64Video", "can't list a shader folder: $e") }
        out
    }

    private fun find(rel: String): Entry? {
        var cur = Entry(rootId, true)
        for (part in rel.split('/').filter { it.isNotEmpty() }) {
            if (!cur.dir) return null
            cur = list(cur.id)[part] ?: list(cur.id).entries.firstOrNull { it.key.equals(part, ignoreCase = true) }?.value ?: return null
        }
        return cur
    }

    fun exists(rel: String) = find(rel)?.dir == false

    fun readText(rel: String): String? {
        val e = find(rel)?.takeIf { !it.dir } ?: return null
        return try {
            // Presets, .cfg files and shaders are text of a few hundred KB at most (code audit 3, p4 L7).
            context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, e.id))?.use { Capped.text(it, 4 * Capped.MB, rel) }
        } catch (ex: Exception) { null }
    }

    fun copy(rel: String, out: File, prepare: (File) -> Unit = {}): Boolean {
        val e = find(rel)?.takeIf { !it.dir } ?: return false
        return copyPickedAsset(out, rel, prepare) {
            context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, e.id))
        }
    }

    fun walk(rel: String, onFile: (String) -> Unit) {
        val e = (if (rel.isEmpty()) Entry(rootId, true) else find(rel)) ?: return
        for ((name, child) in list(e.id).entries.sortedBy { it.key.lowercase(Locale.ROOT) }) {
            val p = if (rel.isEmpty()) name else "$rel/$name"
            if (child.dir) walk(p, onFile) else onFile(p)
        }
    }
}
