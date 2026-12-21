package com.joeysretro.joey64.launcher.library

import com.joeysretro.joey64.launcher.storage.SpaceEntry
import java.io.File

/**
 * Item 7 section 5.1: Linux's [ScanTree] over java.nio.file. Ids are paths,
 * so a folder's parent is its prefix and [keepUnder] is that prefix: games
 * under a folder that couldn't be listed are kept, as on Android.
 * An unreadable folder lists as null (not empty), so the walk marks it
 * incomplete instead of reading it as gone.
 */
class PathScanTree(private val root: File) : WalkScanTree() {
    override val pickedName: String get() = root.name
    override fun rootId(dir: List<String>): String = dir.fold(root) { f, seg -> File(f, seg) }.path
    override fun children(id: String): List<Pair<String, SpaceEntry>>? {
        val dir = File(id)
        if (!dir.isDirectory || !dir.canRead()) return null
        val files = try { dir.listFiles() } catch (e: Exception) { null } ?: return null
        return files.map { f ->
            val isDir = f.isDirectory
            f.path to SpaceEntry(f.name, isDir, if (isDir) 0 else f.length(), f.lastModified())
        }.sortedBy { it.second.name }
    }
    override fun fileRef(id: String): String = id
    override fun keepUnder(parent: String, id: String): String = id
}
