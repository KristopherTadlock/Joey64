package com.joeysretro.joey64.launcher.library

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.storage.RomFolderRules
import com.joeysretro.joey64.launcher.storage.SpaceEntry
import com.joeysretro.joey64.launcher.storage.TreeWalk
import java.io.IOException

/** A ROM found in a picked folder. [ref] is its stored reference, opened through the folder's permission (Android) or by path (Linux). */
data class RomFile(val ref: String, val treeRef: String, val path: List<String>, val size: Long, val modified: Long) {
    val name get() = path.last()
}

/**
 * Item 7 section 5.1: listing a picked folder, per platform. Android's
 * wraps TreeSpace (SAF) and keeps the external-storage document-id rule
 * for the folders to keep; Linux's (PathScanTree) lists with java.nio.file,
 * where a path's parent is its prefix. Ids are opaque to [RomScan]: a
 * document id on Android, a path on Linux.
 */
interface ScanTree {
    val pickedName: String
    /** The entries directly inside [dir] (path segments from the picked folder), or null when it couldn't be listed. */
    fun listOrNull(dir: List<String>): List<SpaceEntry>?
    /** Every file below [dir] to depth 4, as path to (id, entry); null when a folder couldn't be listed. */
    fun walkOrNull(dir: List<String>): List<Pair<List<String>, Pair<String, SpaceEntry>>>?
    /** As [walkOrNull], leaving out folders that fail and reporting each to [failed] as (parent id, id). */
    fun walkLenient(dir: List<String>, failed: (parent: String, id: String) -> Unit): List<Pair<List<String>, Pair<String, SpaceEntry>>>?
    /** The stored reference for the file [id] names. */
    fun fileRef(id: String): String
    /** The keep-under prefix for a folder that couldn't be listed, or null when this platform has no such rule. */
    fun keepUnder(parent: String, id: String): String?
}

/** A [ScanTree] over a plain folder walk: [list] gives a folder's children as (id, entry), or null when it couldn't be listed. */
abstract class WalkScanTree : ScanTree {
    protected abstract fun rootId(dir: List<String>): String
    protected abstract fun children(id: String): List<Pair<String, SpaceEntry>>?

    override fun listOrNull(dir: List<String>): List<SpaceEntry>? = children(rootId(dir))?.map { it.second }
    override fun walkOrNull(dir: List<String>) =
        TreeWalk.walk(rootId(dir), dir, MAX_DEPTH, lenient = false) { children(it) }
    override fun walkLenient(dir: List<String>, failed: (String, String) -> Unit): List<Pair<List<String>, Pair<String, SpaceEntry>>>? {
        // Null only when [dir] itself can't be listed (TreeSpace.walkLenient's rule), so RomScan
        // can tell a failed N64 folder root from a failed subfolder.
        var rootFailed = false
        val root = rootId(dir)
        val walked = TreeWalk.walk(root, dir, MAX_DEPTH, lenient = true, failed = { parent, id ->
            if (id == root) rootFailed = true else failed(parent, id)
        }) { children(it) }
        return if (rootFailed) null else walked
    }

    companion object { const val MAX_DEPTH = 4 }
}

/**
 * The ROM scan's sequence, lifted out of Android's RomFolders.scan so it
 * exists once for both platforms (item 7 section 5.1): the picked folder's
 * name and top-level listing, [RomFolderRules.foldersToScan], the skipped
 * folders, a strict walk or a lenient one to depth 4, a folder that fails
 * to list counted as incomplete so its games are kept, and
 * [RomFolderRules.isRomName] with skipped files recorded the same way.
 */
object RomScan {
    fun scan(
        tree: ScanTree,
        treeRef: String,
        keepUnder: MutableSet<String>? = null,
        skips: RomFolderRules.Skips? = null,
    ): List<RomFile> {
        val pickedName = tree.pickedName
        val dirs = (tree.listOrNull(emptyList()) ?: throw IOException("the picked folder couldn't be listed"))
            .filter { it.isDir }.map { it.name }
        val toScan = RomFolderRules.foldersToScan(pickedName, dirs)
        if (skips != null && toScan != listOf("")) dirs.filterTo(skips.dirs) { it !in toScan }
        return toScan.flatMap { sub ->
            val start = if (sub.isEmpty()) emptyList() else listOf(sub)
            val where = start.ifEmpty { listOf(pickedName) }.last()
            val walked = if (keepUnder == null) tree.walkOrNull(start) else tree.walkLenient(start) { parent, id ->
                val keep = tree.keepUnder(parent, id)
                if (keep != null) {
                    keepUnder += ScanPlanner.childPrefix(keep)
                } else if (skips != null) {
                    skips.incompleteTree = true
                } else throw IOException("a folder in $where couldn't be listed")
                JLog.w("Joey64Folders", "subfolder unavailable, keeping existing games and scanning siblings")
            }
            if (walked == null && start.isNotEmpty() && keepUnder != null && skips != null) {
                // One of several N64 folders failed at its own root, before walkLenient's callback.
                skips.incompleteTree = true
                return@flatMap emptyList()
            }
            (walked ?: throw IOException("a folder in $where couldn't be listed")).mapNotNull { (path, doc) ->
                val (id, entry) = doc
                if (!RomFolderRules.isRomName(entry.name)) {
                    if (skips != null && !entry.name.startsWith(".")) skips.files += entry.name
                    null
                } else RomFile(tree.fileRef(id), treeRef, path, entry.size, entry.modified)
            }
        }
    }
}
