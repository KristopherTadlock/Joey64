package com.joeysretro.joey64.launcher.files

import com.joeysretro.joey64.launcher.storage.RomFolderRules
import com.joeysretro.joey64.launcher.storage.RomsLook
import java.io.File

/**
 * Item 6 section 7.4: the browser's roots on Linux -- mounts under
 * /media, /mnt, /run/media or /storage with a card filesystem, the
 * JOEY64_ROOTS hint a firmware package may set, the data folder and
 * $HOME. A root is named by its filesystem label when there is one.
 */
object StorageRoots {
    private val MOUNT_PARENTS = listOf("/media", "/mnt", "/run/media", "/storage")
    private val FILESYSTEMS = setOf("vfat", "exfat", "ext4", "f2fs", "btrfs", "ntfs3", "fuseblk")

    data class Mount(val device: String, val mountPoint: String, val fs: String, val readOnly: Boolean)

    /** Parse /proc/self/mounts text (fixture-tested). */
    fun parseMounts(text: String): List<Mount> = text.lineSequence().mapNotNull { line ->
        val parts = line.split(' ')
        if (parts.size < 4) return@mapNotNull null
        Mount(
            device = unescape(parts[0]),
            mountPoint = unescape(parts[1]),
            fs = parts[2],
            readOnly = parts[3].split(',').contains("ro"),
        )
    }.toList()

    private fun unescape(s: String): String =
        s.replace("\\040", " ").replace("\\011", "\t").replace("\\012", "\n").replace("\\134", "\\")

    fun fromMounts(mounts: List<Mount>, readable: (String) -> Boolean): List<StorageRoot> =
        mounts.filter { m ->
            m.fs in FILESYSTEMS &&
                MOUNT_PARENTS.any { m.mountPoint == it || m.mountPoint.startsWith("$it/") } &&
                readable(m.mountPoint)
        }.map { m ->
            StorageRoot(labelFor(m.device) ?: File(m.mountPoint).name.ifEmpty { m.mountPoint }, m.mountPoint, m.readOnly)
        }

    /** The filesystem label: the /dev/disk/by-label link to the device. */
    fun labelFor(device: String, byLabel: File = File("/dev/disk/by-label")): String? {
        val links = byLabel.listFiles() ?: return null
        return links.firstOrNull { link ->
            runCatching { link.canonicalPath == File(device).canonicalPath }.getOrDefault(false)
        }?.name
    }

    fun roots(
        dataFolder: File?,
        env: Map<String, String> = System.getenv(),
        mountsText: String = runCatching { File("/proc/self/mounts").readText() }.getOrDefault(""),
        readable: (String) -> Boolean = { File(it).let { f -> f.isDirectory && f.canRead() } },
    ): List<StorageRoot> {
        val out = ArrayList<StorageRoot>()
        out += fromMounts(parseMounts(mountsText), readable)
        env["JOEY64_ROOTS"]?.split(':')?.filter { it.isNotBlank() }?.forEach { path ->
            if (readable(path)) out += StorageRoot(File(path).name.ifEmpty { path }, path)
        }
        dataFolder?.takeIf { readable(it.absolutePath) }?.let {
            out += StorageRoot(it.name.ifEmpty { it.absolutePath }, it.absolutePath)
        }
        env["HOME"]?.takeIf { readable(it) }?.let {
            out += StorageRoot(File(it).name.ifEmpty { it }, it)
        }
        return out.distinctBy { it.path }
    }

    /**
     * The start folder without a stored start, Android's rule
     * (RomFolderRules.startFolder over each root's ROMs folder): first
     * run opens at the N64 folder in ROMs, as initialPickerUri does.
     */
    fun startFolder(roots: List<StorageRoot>): String? {
        val looks = roots.map { root ->
            val roms = File(root.path, "ROMs")
            val entries = if (roms.isDirectory) roms.listFiles()?.toList() else null
            val n64 = entries?.firstOrNull { it.isDirectory && it.name.equals("n64", ignoreCase = true) }
            RomsLook(
                volumeId = root.path,
                romsEntries = entries?.size,
                n64Entries = n64?.listFiles()?.size,
                n64Name = n64?.name,
            )
        }
        val chosen = RomFolderRules.startFolder(looks)
        // startFolder answers "<volume>:ROMs[/n64]" or "<volume>:"; the
        // volume here is the root path itself.
        val root = roots.firstOrNull { chosen == it.path + ":" || chosen.startsWith(it.path + ":") }
            ?: return roots.firstOrNull()?.path
        val rest = chosen.removePrefix(root.path + ":")
        val folder = if (rest.isEmpty()) File(root.path) else File(root.path, rest)
        return folder.absolutePath.takeIf { folder.isDirectory } ?: root.path
    }
}
