package com.joeysretro.joey64.launcher.files

import java.io.File
import java.nio.file.Files

/** One entry in a listed folder. */
data class BrowserEntry(
    val name: String,
    val path: String,
    val isFolder: Boolean,
    val readable: Boolean = true,
    val writable: Boolean = true,
)

/** A storage root the browser opens at (item 6 section 7.4). */
data class StorageRoot(val name: String, val path: String, val readOnly: Boolean = false)

/** Listing a folder, behind an interface so the model tests over a temp tree. */
interface FolderLister {
    /** Entries of [path], or null when it cannot be read. Dot-entries are the model's to hide. */
    fun list(path: String): List<BrowserEntry>?
    fun isWritable(path: String): Boolean
    /** Create and delete a probe file: exFAT can refuse what isWritable allows. */
    fun probeWritable(path: String): Boolean
    fun exists(path: String): Boolean
}

/** The java.nio lister (Linux; also what host tests drive). */
object NioFolderLister : FolderLister {
    override fun list(path: String): List<BrowserEntry>? = try {
        val dir = File(path)
        val children = dir.listFiles() ?: return null
        children.map { f ->
            BrowserEntry(
                name = f.name,
                path = f.absolutePath,
                isFolder = f.isDirectory,
                readable = f.canRead(),
                writable = Files.isWritable(f.toPath()),
            )
        }
    } catch (e: Exception) {
        null
    }

    override fun isWritable(path: String): Boolean =
        try { Files.isWritable(File(path).toPath()) } catch (e: Exception) { false }

    override fun probeWritable(path: String): Boolean = try {
        // A unique name: a leftover probe must not read as read-only.
        val probe = Files.createTempFile(File(path).toPath(), ".joey64-probe-", ".tmp")
        Files.deleteIfExists(probe)
        true
    } catch (e: Exception) {
        false
    }

    override fun exists(path: String): Boolean = File(path).exists()
}

/**
 * The browser's model (item 6 section 7.5): where it is, what the folder
 * holds, and what a pick means. Pure over [FolderLister] and the roots, so
 * BrowserModelTest pins sorting, hiding, filtering, read-only and the
 * save-mode replace prompt without a screen.
 */
class BrowserModel(
    val mode: PickMode,
    val needWrite: Boolean = false,
    val filter: FileFilter? = null,
    val roots: List<StorageRoot>,
    private val lister: FolderLister = NioFolderLister,
    start: String? = null,
) {
    /** The folder shown; null is the roots level. */
    var current: String? = start?.takeIf { lister.list(it) != null }
        private set

    var entries: List<BrowserEntry> = emptyList()
        private set
    var unreadable: Boolean = false
        private set

    init { refresh() }

    val atRoots: Boolean get() = current == null

    /** Breadcrumb segments for the title line, root name first. */
    fun breadcrumb(): List<String> {
        val cur = current ?: return emptyList()
        val root = roots.filter { cur == it.path || cur.startsWith(it.path.trimEnd('/') + "/") }
            .maxByOrNull { it.path.length }
        if (root == null) return cur.split('/').filter { it.isNotEmpty() }
        val rest = cur.removePrefix(root.path).split('/').filter { it.isNotEmpty() }
        return listOf(root.name) + rest
    }

    fun refresh() {
        writableCache = null
        val cur = current
        if (cur == null) {
            entries = roots.map {
                BrowserEntry(it.name, it.path, isFolder = true, readable = true, writable = !it.readOnly)
            }
            unreadable = false
            return
        }
        val listed = lister.list(cur)
        if (listed == null) {
            entries = emptyList()
            unreadable = true
            return
        }
        unreadable = false
        val visible = listed.filter { !it.name.startsWith(".") }
        val folders = visible.filter { it.isFolder }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        val files = visible.filter { !it.isFolder }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        entries = when (mode) {
            // Folder mode shows the files dimmed, so the user sees what the folder holds.
            PickMode.Folder -> folders + files
            PickMode.File -> folders + files.filter { matches(it.name) }
            PickMode.Save -> folders
        }
    }

    fun matches(name: String): Boolean {
        val exts = filter?.extensions ?: return true
        if (exts.isEmpty()) return true
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in exts
    }

    fun open(entry: BrowserEntry): Boolean {
        if (!entry.isFolder || !entry.readable) return false
        current = entry.path
        refresh()
        return true
    }

    /** Up one level; false at the roots level (B there leaves the browser). */
    fun up(): Boolean {
        val cur = current ?: return false
        val root = roots.firstOrNull { it.path == cur }
        val parent = File(cur).parent
        current = when {
            root != null -> null
            parent == null -> null
            roots.any { cur.startsWith(it.path.trimEnd('/') + "/") } -> parent
            else -> parent
        }
        refresh()
        return true
    }

    /** Whether "Use this folder" may be taken here, and why not. */
    fun useFolderState(): UseState {
        val cur = current ?: return UseState.Disabled(Reason.NoFolder)
        if (unreadable) return UseState.Disabled(Reason.Unreadable)
        if (needWrite && !writableHere()) return UseState.Disabled(Reason.ReadOnly)
        return UseState.Enabled(PickedRef(normalise(cur), File(cur).name))
    }

    // Cached per folder: the browser asks on every recomposition and the
    // probe writes a file. refresh() (entering a folder) clears it.
    private var writableCache: Pair<String, Boolean>? = null

    fun writableHere(): Boolean {
        val cur = current ?: return false
        writableCache?.let { if (it.first == cur) return it.second }
        val writable = !roots.any { it.path == cur && it.readOnly } &&
            lister.isWritable(cur) && lister.probeWritable(cur)
        writableCache = cur to writable
        return writable
    }

    fun pickFile(entry: BrowserEntry): PickedRef? =
        if (!entry.isFolder && matches(entry.name)) PickedRef(normalise(entry.path), entry.name) else null

    /** Save mode: the target for [name] here, and whether it replaces one. */
    fun saveTarget(name: String): SaveTarget? {
        val cur = current ?: return null
        val clean = name.trim().substringAfterLast('/')
        if (clean.isEmpty() || clean.startsWith(".")) return null
        val path = File(cur, clean).absolutePath
        return SaveTarget(PickedRef(normalise(path), clean), replaces = lister.exists(path))
    }

    enum class Reason { NoFolder, Unreadable, ReadOnly }
    sealed interface UseState {
        data class Enabled(val ref: PickedRef) : UseState
        data class Disabled(val reason: Reason) : UseState
    }
    data class SaveTarget(val ref: PickedRef, val replaces: Boolean)

    companion object {
        fun normalise(path: String): String = File(path).toPath().normalize().toString()
    }
}
