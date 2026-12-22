package com.joeysretro.joey64.launcher.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.joeysretro.joey64.platform.AndroidAppDirs
import com.joeysretro.joey64.platform.AndroidStorage
import com.joeysretro.joey64.platform.kv

/** Android's DataFolder/DataFolders entry points over the shared ref-based ones (item 7). */
fun DataFolder.Companion.internal(context: Context) = DataFolder(DirSpace(context.filesDir), null)
fun DataFolder.Companion.picked(context: Context, treeUri: Uri) =
    DataFolder(TreeSpace(context.contentResolver, treeUri), treeUri.toString(), AndroidStorage(context))
fun DataFolder.Companion.of(context: Context, treeUri: String?) =
    if (treeUri == null) internal(context) else picked(context, treeUri.toUri())

fun DataFolders.treeUri(context: Context): String? = treeUri { context.kv(it) }
fun DataFolders.current(context: Context): DataFolder = DataFolder.of(context, treeUri(context))
fun DataFolders.set(context: Context, treeUri: String?): Boolean =
    set({ context.kv(it) }, treeUri) { SrmSync.forget { context.kv(it) } }

/** A descriptor for native code; see [NativeFdSpace.openFd]. */
fun DataFolder.openFd(kind: DataKind, name: String, mode: String): android.os.ParcelFileDescriptor? =
    (space as? NativeFdSpace)?.openFd(listOf(kind.dir, name), mode)

/** Rules about picked folders, apart from Android so they're unit tested (TreeRulesTest). */
object TreeRules {
    /**
     * Whether two picked folders are the same or one holds the other. External storage document
     * ids are "volume:path" ("primary:Joey64/saves"), so that's a path prefix check; other
     * providers' ids say nothing about nesting, so only the same id counts there.
     */
    fun overlaps(authorityA: String?, docIdA: String, authorityB: String?, docIdB: String): Boolean {
        if (authorityA != authorityB) return false
        if (docIdA == docIdB) return true
        if (authorityA != "com.android.externalstorage.documents") return false
        fun inside(child: String, parent: String): Boolean {
            val p = parent.trimEnd('/')
            return if (p.endsWith(':')) child.startsWith(p) else child.startsWith("$p/")
        }
        return inside(docIdA, docIdB) || inside(docIdB, docIdA)
    }
}

