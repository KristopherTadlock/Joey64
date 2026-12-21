package com.joeysretro.joey64.platform

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.joeysretro.joey64.launcher.library.ScanPlanner
import com.joeysretro.joey64.launcher.library.ScanTree
import com.joeysretro.joey64.launcher.storage.RomFolders
import com.joeysretro.joey64.launcher.storage.SpaceEntry
import com.joeysretro.joey64.launcher.storage.TreeSpace

/**
 * Item 7 section 5.1: Android's [ScanTree] over TreeSpace (SAF), keeping
 * the external-storage document-id rule for the folders to keep
 * (RomFolders.scan's rule, unchanged).
 */
class AndroidScanTree(context: Context, private val treeUri: Uri) : ScanTree {
    private val tree = TreeSpace(context.contentResolver, treeUri, scanningRoms = true)
    override val pickedName: String =
        DocumentsContract.getTreeDocumentId(treeUri).substringAfterLast(':').substringAfterLast('/')
    override fun listOrNull(dir: List<String>): List<SpaceEntry>? = tree.listOrNull(dir)
    override fun walkOrNull(dir: List<String>) = tree.walkOrNull(dir)
    override fun walkLenient(dir: List<String>, failed: (String, String) -> Unit) = tree.walkLenient(dir, failed)
    override fun fileRef(id: String): String = tree.documentUri(id).toString()
    override fun keepUnder(parent: String, id: String): String? =
        if (treeUri.authority == RomFolders.EXTERNAL_STORAGE && parent.isNotEmpty() && id.startsWith("$parent/"))
            tree.documentUri(id).toString()
        else null
}
