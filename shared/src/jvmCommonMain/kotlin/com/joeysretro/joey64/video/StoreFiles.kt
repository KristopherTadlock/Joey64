package com.joeysretro.joey64.video

import com.joeysretro.joey64.Capped
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.storage.FileSpace
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** What the Video stores (shader presets, RetroArch overlays, texture packs) share: their JSON files and picked folders' names. */
object StoreFiles {
    /** A failed pick must not displace a usable folder or trigger cleanup of its grant. */
    suspend fun selectFolder(platform: JoeyPlatform, ref: String, save: () -> Unit, selected: () -> String?): Boolean {
        var acquired = false
        val saved = selectFolder(ref,
            { platform.storage.stillReadable(ref) }, { platform.storage.keep(ref, write = false) }, save, selected,
            onAcquired = { acquired = true })
        if (!saved && acquired) {
            // A failed metadata write must not accumulate unused grants. Recheck all roles
            // before releasing only the read bit we acquired for this pick.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.IO) {
                try { platform.storage.releaseIfUnused(ref) }
                catch (e: Exception) { JLog.w("Joey64Folders", "Could not check the rejected folder's permission") }
            }
        }
        return saved
    }

    internal fun selectFolder(target: String, held: () -> Boolean, take: () -> Unit,
                             save: () -> Unit, selected: () -> String?, onAcquired: () -> Unit = {}): Boolean {
        try {
            if (!held()) {
                take()
                onAcquired()
                if (!held()) return false
            }
        } catch (_: Exception) {
            return false
        }
        return try {
            save()
            selected() == target
        } catch (_: Exception) {
            false
        }
    }

    /** A picked folder's name as the platform shows it, or null. */
    fun treeName(platform: JoeyPlatform, ref: String): String? = platform.storage.displayName(ref)

    fun readJson(f: File): JSONObject? = try { if (f.isFile) JSONObject(f.readText()) else null } catch (e: Exception) { null }

    /**
     * Writes [o] to [f] through a `.part` file and a rename, so a crash mid-write leaves the old file. Each write has its
     * own `.part` (two at once mixed theirs), and a rename that fails keeps the old file instead of deleting it first
     * (audit 0.2.9: a missing texture pack list then deleted every converted pack).
     */
    fun writeJson(f: File, o: JSONObject, tag: String) {
        var part: File? = null
        try {
            f.parentFile?.mkdirs()
            part = File(f.parentFile, "${f.name}.${Thread.currentThread().id}-${System.nanoTime()}.part")
            part.writeText(o.toString())
            if (!part.renameTo(f)) JLog.e(tag, "can't write ${f.name}: the rename failed, the old one is kept")
        } catch (e: Exception) { JLog.e(tag, "can't write ${f.name}: $e") }
        finally { part?.takeIf { it.exists() }?.delete() }
    }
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

/** Reads a picked folder by paths inside it; folder listings are kept while it's used. */
internal class TreeReader(private val space: FileSpace) {
    constructor(platform: JoeyPlatform, ref: String) : this(platform.storage.space(ref, readOnly = true))

    private val listings = HashMap<List<String>, Map<String, Boolean>>()

    private fun list(dir: List<String>): Map<String, Boolean> = listings.getOrPut(dir) {
        try {
            space.list(dir).associate { it.name to it.isDir }
        } catch (e: Exception) { JLog.e("Joey64Video", "can't list a shader folder: $e"); emptyMap() }
    }

    /** [rel]'s path with the folder's own casing, or null when it isn't there. */
    private fun find(rel: String): Pair<List<String>, Boolean>? {
        var path = emptyList<String>()
        var dir = true
        for (part in rel.split('/').filter { it.isNotEmpty() }) {
            if (!dir) return null
            val entries = list(path)
            val name = when {
                part in entries -> part
                else -> entries.keys.firstOrNull { it.equals(part, ignoreCase = true) } ?: return null
            }
            dir = entries.getValue(name)
            path = path + name
        }
        return path to dir
    }

    fun exists(rel: String) = find(rel)?.second == false

    fun readText(rel: String): String? {
        val (path, dir) = find(rel) ?: return null
        if (dir) return null
        return try {
            // Presets, .cfg files and shaders are text of a few hundred KB at most (code audit 3, p4 L7).
            space.openRead(path)?.use { Capped.text(it, 4 * Capped.MB, rel) }
        } catch (ex: Exception) { null }
    }

    fun copy(rel: String, out: File, prepare: (File) -> Unit = {}): Boolean {
        val (path, dir) = find(rel) ?: return false
        if (dir) return false
        return copyPickedAsset(out, rel, prepare) { space.openRead(path) }
    }

    fun walk(rel: String, onFile: (String) -> Unit) {
        val (path, dir) = if (rel.isEmpty()) emptyList<String>() to true else find(rel) ?: return
        if (!dir) return
        for ((name, childDir) in list(path).entries.sortedBy { it.key.lowercase(Locale.ROOT) }) {
            val p = if (rel.isEmpty()) name else "$rel/$name"
            if (childDir) walk(p, onFile) else onFile(p)
        }
    }
}
