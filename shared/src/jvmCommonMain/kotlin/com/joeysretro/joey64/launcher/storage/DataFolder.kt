package com.joeysretro.joey64.launcher.storage

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.platform.AppDirs
import com.joeysretro.joey64.platform.KeyValueStore
import com.joeysretro.joey64.platform.Storage
import java.io.File

/**
 * Where saves, states and screenshots live: Joey64's own storage until the
 * user picks a folder ("Use app storage"), then that folder. Same
 * subfolders either way, with RetroArch's file names. [treeUri] is the
 * picked folder's stored reference (a tree URI on Android, a path on
 * Linux), or null for Joey64's own storage.
 */
class DataFolder(val space: FileSpace, val treeUri: String?, private val storage: Storage? = null) {

    val isInternal get() = treeUri == null

    fun list(kind: DataKind) = space.list(listOf(kind.dir)).filter { !it.isDir && it.name != DataKind.NO_MEDIA }

    /** Puts the `.nomedia` file in every folder hidden from the gallery; called before writing into one, and after a move. */
    fun hideFromGallery() = DataFolderRules.hideFromGallery(space)

    /**
     * False when [target] is this folder, or one is inside the other (a move would walk into its
     * own copies). Joey64's own storage can't overlap a picked folder: the picker can't reach it.
     */
    fun canMoveTo(target: DataFolder): Boolean {
        val a = treeUri ?: return target.treeUri != null
        val b = target.treeUri ?: return true
        val s = storage ?: target.storage ?: return a != b
        return !s.overlaps(a, b)
    }

    /** Moves everything here to [target]; the caller switches to [target] when the result is complete (or the user accepts what's left). */
    fun moveTo(target: DataFolder): MoveResult {
        require(canMoveTo(target)) { "data folders overlap" }
        return DataMover.move(space, target.space).also { target.hideFromGallery() }
    }

    companion object {
        fun internal(dirs: AppDirs) = DataFolder(DirSpace(dirs.files), null)
        fun picked(storage: Storage, treeRef: String) = DataFolder(storage.space(treeRef), treeRef, storage)
        /** From the saved setting: a folder reference, or null for Joey64's own storage. */
        fun of(platform: JoeyPlatform, treeRef: String?) =
            if (treeRef == null) internal(platform.dirs) else picked(platform.storage, treeRef)
    }
}

/** Data folder rules that only need a [FileSpace], so they're unit tested (DataMoverTest). */
object DataFolderRules {
    /** [kinds]: only these folders (a move of some kinds shouldn't make empty folders for the rest). */
    fun hideFromGallery(space: FileSpace, kinds: Collection<DataKind> = DataKind.entries) {
        for (kind in kinds.filter { it.hiddenFromGallery }) {
            val path = listOf(kind.dir, DataKind.NO_MEDIA)
            if (!space.exists(path)) runCatching { space.openWrite(path).close() }
        }
    }
}

/**
 * Which data folder is in use, read without waiting, so the game screen and
 * the launcher see the same one. The launcher's DataStore keeps a copy.
 */
object DataFolders {
    private const val PREFS = "data_folder"
    private const val KEY = "tree"
    val KINDS = listOf(DataKind.Saves, DataKind.States, DataKind.Screenshots, DataKind.Cheats, DataKind.Backups, DataKind.Bios, DataKind.Textures)

    /** The picked folder's reference, or null for Joey64's own storage. */
    fun treeUri(kv: (String) -> KeyValueStore): String? = kv(PREFS).getString(KEY, null)
    fun treeUri(platform: JoeyPlatform): String? = treeUri(platform::kv)

    fun current(platform: JoeyPlatform): DataFolder = DataFolder.of(platform, treeUri(platform))

    /** Put the previous selection back before exposing a retry when the disk write fails. */
    fun set(kv: (String) -> KeyValueStore, treeRef: String?, forgetSync: () -> Unit = {}): Boolean {
        val prefs = kv(PREFS)
        val previous = prefs.getString(KEY, null)
        fun write(value: String?) = prefs.edit().apply {
            if (value == null) remove(KEY) else putString(KEY, value)
        }.commit()
        var saved = false
        try {
            saved = write(treeRef)
        } finally {
            if (!saved && !write(previous)) JLog.e("Joey64DataFolder", "folder rollback could not be persisted")
        }
        if (saved) forgetSync()
        return saved
    }
    fun set(platform: JoeyPlatform, treeRef: String?, forgetSync: () -> Unit = {}): Boolean =
        set(platform::kv, treeRef, forgetSync)
}

/** How a picked folder is named on screen: its storage and the folders down to it. */
data class FolderName(val place: String, val folders: List<String>, val kind: PlaceKind = PlaceKind.Named)

/** A storage's kind: internal, an SD card with no name, or one with its own name. */
enum class PlaceKind { Internal, SdCard, Named }

/** A picked folder's name from its path segments under a root label (Linux's FolderNames). */
fun folderNameOf(place: String, ref: String, rootPath: String): FolderName {
    val rest = ref.removePrefix(rootPath).trim('/')
    return FolderName(place, if (rest.isEmpty()) emptyList() else rest.split('/'))
}
