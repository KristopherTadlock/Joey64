package com.joeysretro.joey64.launcher.storage

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import java.io.File
import androidx.core.net.toUri
import kotlinx.coroutines.flow.first

/** A ROM found in a picked folder. [uri] is its document URI, opened through the folder's permission. */
data class RomFile(val uri: Uri, val treeUri: Uri, val path: List<String>, val size: Long, val modified: Long) {
    val name get() = path.last()
}

/**
 * The ROM folders the user picked. Each is a tree URI with a persisted permission, so access
 * survives restarts and reboots without asking again (plan: "the user picks a folder once, and
 * Joey64 keeps permanent access to it"). Which URIs are ROM folders is kept in settings
 * ([com.joeysretro.joey64.launcher.settings.SettingsStore]); the permissions live with Android.
 */
object RomFolders {
    const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"

    /**
     * Where the picker opens: the `ROMs` folder that has the games ([RomFolderRules.startVolume]),
     * on internal storage or a card, so in an ES-DE layout it's one tap (plan). Given as
     * EXTRA_INITIAL_URI (ActivityResultContracts.OpenDocumentTree's input); without a `ROMs`
     * folder, the top of internal storage ([RomFolderRules.startFolder]). Reads a few folders: call it off the
     * main thread where possible (a card can be slow to wake).
     */
    fun initialPickerUri(context: Context): Uri =
        DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE, RomFolderRules.startFolder(looks(context)))

    /** Every mounted volume's `ROMs`, internal storage first (getExternalFilesDirs' order). */
    fun looks(context: Context): List<RomsLook> {
        val storage = context.getSystemService(StorageManager::class.java)
        return context.getExternalFilesDirs(null).filterNotNull().mapNotNull { appDir ->
            // The app's own folder on that volume is <volume root>/Android/data/<package>/files.
            val root = File(appDir.path.substringBefore("/Android/data/"))
            val volume = storage.getStorageVolume(root) ?: return@mapNotNull null
            val id = if (volume.isPrimary) RomFolderRules.PRIMARY else volume.uuid ?: return@mapNotNull null
            val roms = File(root, "ROMs")
            val names = roms.list()?.toList()
            val n64 = names?.firstOrNull(RomFolderRules::isN64FolderName)
            RomsLook(id, names?.size, n64?.let { File(roms, it).list()?.size ?: 0 }, n64)
        }
    }

    /** Keeps the picker's grant across restarts. Call with the URI the picker returned. */
    fun keep(context: Context, treeUri: Uri, write: Boolean) {
        var flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (write) flags = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(treeUri, flags)
    }

    /**
     * Gives [tree]'s grant back unless another role still uses the folder: a ROM folder, a Game Boy folder, the data
     * folder, the RetroArch presets or overlays folder (code audit 3, M3: moving the data folder off a folder that was
     * also a ROM folder, or replacing a lost ROM folder, took the permission the other role still needed). Call it once the
     * role that let go of the folder is saved without it.
     */
    suspend fun releaseIfUnused(context: Context, tree: String, readOnly: Boolean = false) {
        val s = com.joeysretro.joey64.launcher.settings.SettingsStore(context).settings.first()
        val used = tree in s.romFolders || tree in s.gbFolders || tree == DataFolders.treeUri(context) ||
            tree == com.joeysretro.joey64.video.SlangStore(context).folder()?.uri ||
            tree == com.joeysretro.joey64.video.RaOverlayStore(context).folder()?.uri ||
            com.joeysretro.joey64.video.TexPackStore(context).needsGrant(tree)
        if (used) { com.joeysretro.joey64.JLog.i("Joey64Folders", "a folder's permission is kept: another setting still uses it"); return }
        try {
            if (readOnly) context.contentResolver.releasePersistableUriPermission(tree.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            else release(context, tree.toUri())
        } catch (e: Exception) { com.joeysretro.joey64.JLog.w("Joey64Folders", "can't give a folder's permission back: $e") }
    }

    /** Gives a folder's grant back (Android caps persisted grants per app). Through [releaseIfUnused] when the user removes one. */
    fun release(context: Context, treeUri: Uri) {
        val held = context.contentResolver.persistedUriPermissions.firstOrNull { it.uri == treeUri } ?: return
        var flags = 0
        if (held.isReadPermission) flags = flags or Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (held.isWritePermission) flags = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.releasePersistableUriPermission(treeUri, flags)
    }

    /** False once the user took the permission away (system settings) or the folder's card is out. */
    fun stillReadable(context: Context, treeUri: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any { it.uri == treeUri && it.isReadPermission }

    /** True when the folder can be read now: its permission is held and the folder (its card) is there. */
    fun readableNow(context: Context, treeUri: Uri): Boolean =
        stillReadable(context, treeUri) && TreeSpace(context.contentResolver, treeUri).readable()

    fun scan(resolver: ContentResolver, treeUri: Uri, keepUnder: MutableSet<String>? = null, skips: RomFolderRules.Skips? = null): List<RomFile> {
        val tree = TreeSpace(resolver, treeUri, scanningRoms = true)
        val pickedName = DocumentsContract.getTreeDocumentId(treeUri).substringAfterLast(':').substringAfterLast('/')
        val dirs = (tree.listOrNull(emptyList()) ?: throw java.io.IOException("the picked folder couldn't be listed"))
            .filter { it.isDir }.map { it.name }
        val toScan = RomFolderRules.foldersToScan(pickedName, dirs)
        if (skips != null && toScan != listOf("")) dirs.filterTo(skips.dirs) { it !in toScan }
        return toScan.flatMap { sub ->
            val start = if (sub.isEmpty()) emptyList() else listOf(sub)
            val where = start.ifEmpty { listOf(pickedName) }.last()
            val walked = if (keepUnder == null) tree.walkOrNull(start) else tree.walkLenient(start, { parent, id ->
                if (treeUri.authority == EXTERNAL_STORAGE && parent.isNotEmpty() && id.startsWith("$parent/")) {
                    keepUnder += com.joeysretro.joey64.launcher.library.ScanPlanner.childPrefix(tree.documentUri(id).toString())
                } else if (skips != null) {
                    skips.incompleteTree = true
                } else throw java.io.IOException("a folder in $where couldn't be listed")
                com.joeysretro.joey64.JLog.w("Joey64Folders", "subfolder unavailable, keeping existing games and scanning siblings")
            })
            if (walked == null && start.isNotEmpty() && keepUnder != null && skips != null) {
                // One of several N64 folders failed at its own root, before walkLenient's callback.
                skips.incompleteTree = true
                return@flatMap emptyList()
            }
            (walked ?: throw java.io.IOException("a folder in $where couldn't be listed")).mapNotNull { (path, doc) ->
                val (docId, entry) = doc
                if (!RomFolderRules.isRomName(entry.name)) { if (skips != null && !entry.name.startsWith(".")) skips.files += entry.name; null }
                else RomFile(tree.documentUri(docId), treeUri, path, entry.size, entry.modified)
            }
        }
    }
}
