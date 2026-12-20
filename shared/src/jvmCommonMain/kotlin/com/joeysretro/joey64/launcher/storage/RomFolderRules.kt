package com.joeysretro.joey64.launcher.storage

/**
 * The rules for ROM folders, kept apart from Android so they are unit tested (RomFolderRulesTest).
 */
object RomFolderRules {
    /**
     * Plan: inside a picked folder Joey64 looks for `n64`, `N64` or `Nintendo 64` by itself, and for 64DD disks
     * `n64dd` (ES-DE's name), `64dd` or `Nintendo 64DD`.
     */
    private val N64_NAMES = setOf("n64", "nintendo 64", "n64dd", "64dd", "nintendo 64dd")

    /** ROMs, 64DD disks (.ndd, .d64) and the archives the app unpacks to the cache (plan: Speed). */
    private val ROM_EXTENSIONS = setOf("z64", "n64", "v64", "ndd", "d64", "zip", "7z")

    // Shared with other systems. Only accept raw cartridges with an N64 header.
    internal val sharedExtensions = setOf("bin", "rom", "u64", "jap", "usa", "pal")
    fun sharedExtension(name: String) = name.substringAfterLast('.', "").lowercase() in sharedExtensions

    // A shared file alone cannot establish that a previously populated folder listed its games.
    inline fun countsForListing(name: String, knownGame: () -> Boolean) =
        !sharedExtension(name) || knownGame()

    fun isN64FolderName(name: String) = name.trim().lowercase() in N64_NAMES

    fun isRomName(name: String): Boolean {
        if (name.startsWith(".")) return false   // macOS "._" resource forks, hidden files
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in ROM_EXTENSIONS || ext in sharedExtensions
    }

    /**
     * Which folders to scan in a picked folder, as names of its subfolders; an empty name means
     * the picked folder itself. Picked the N64 folder itself: that one. Picked a parent (an ES-DE
     * `ROMs`): every N64-named folder in it (an `n64` and a `Nintendo 64` side by side both count).
     * Neither: the picked folder itself, since the user chose it for N64 games.
     */
    fun foldersToScan(pickedName: String, childFolders: List<String>): List<String> {
        if (isN64FolderName(pickedName)) return listOf("")
        val n64 = childFolders.filter(::isN64FolderName)
        return n64.ifEmpty { listOf("") }
    }

    /**
     * Which storage volume's `ROMs` the picker opens at, from [looks] in volume order (internal
     * storage first). The one whose N64 folder has something in it; else one with an N64 folder
     * (Android may hide other apps' file names, so an N64 folder can read empty when it isn't);
     * else one whose `ROMs` has anything; else internal storage. On the Thor the games are on
     * the SD card and internal `ROMs` is empty, which opened the picker at the empty one.
     */
    fun startVolume(looks: List<RomsLook>): String =
        (looks.firstOrNull { (it.n64Entries ?: 0) > 0 }
            ?: looks.firstOrNull { it.n64Entries != null }
            ?: looks.firstOrNull { (it.romsEntries ?: 0) > 0 })?.volumeId ?: PRIMARY

    /**
     * Where the picker opens, as a document id: the chosen volume's N64 folder when its `ROMs`
     * has one (`6439-6232:ROMs/n64`), else its `ROMs` (2026-11-06: open at ROMs/n64 when
     * it's there). With no `ROMs` folder there, the volume's top: a document id for a folder that doesn't exist breaks
     * Android's picker on the Retroid Pocket Duo ("Can't use this folder", no items, even after going to the top), so the
     * user couldn't pick any folder (found 2026-11-11).
     */
    fun startFolder(looks: List<RomsLook>): String {
        val volume = startVolume(looks)
        val look = looks.firstOrNull { it.volumeId == volume }
        if (look?.romsEntries == null) return "$volume:"
        val n64 = look.n64Name
        return "$volume:ROMs" + (if (n64 != null) "/$n64" else "")
    }

    /** What a scan left out, for the reports' library record (2026-11-30): file names that aren't ROM names, and
     *  the picked folder's subfolders not scanned (only its N64-named ones are, when it has any). */
    class Skips {
        val files = ArrayList<String>()
        val dirs = ArrayList<String>()
        var incompleteTree = false
        fun includeCompleteTree(scanned: MutableSet<String>, uri: String) {
            if (!incompleteTree) scanned += uri
        }
    }

    const val PRIMARY = "primary"
}

/**
 * One storage volume's `ROMs` folder as Joey64 sees it before any folder is picked, by plain file
 * access. [volumeId] is the volume's part of a document id ("primary", or an SD card's "6439-6232");
 * [romsEntries] is null without a `ROMs` folder, [n64Entries] null without an N64 folder in it.
 */
data class RomsLook(val volumeId: String, val romsEntries: Int?, val n64Entries: Int?, val n64Name: String? = null)

