package com.joeysretro.joey64.launcher.ports

import com.joeysretro.joey64.launcher.files.StorageRoot
import com.joeysretro.joey64.launcher.files.StorageRoots
import com.joeysretro.joey64.launcher.storage.RomFolderRules
import java.io.File

/** Item 7 section 3: Linux's device info. No user-set name, so the netplay name falls to the model. */
object DeviceInfoLinux : LibraryDeviceInfo {
    override fun deviceName(): String? = null
    override fun model(): String = linuxModel()
    override fun is24Hour(): Boolean = localeIs24Hour()
}

/**
 * Item 7 section 5.4: Linux's picker starts. The first root with a
 * ROMs/<n64 folder> (RomFolderRules.startFolder over the roots), a
 * RetroArch folder or an M64Plus folder at its top; else no start.
 */
class PickerStartsLinux(private val roots: () -> List<StorageRoot>) : PickerStarts {
    override fun romsStart(): String? = StorageRoots.startFolder(roots())
    override fun retroArchStart(): String? = topFolder("RetroArch")
    override fun fzStart(): String? = topFolder("M64Plus") ?: topFolder("M64PlusFZ")
    private fun topFolder(name: String): String? =
        roots().firstNotNullOfOrNull { root ->
            File(root.path, name).takeIf { it.isDirectory }?.absolutePath
                ?: File(root.path).listFiles()?.firstOrNull { it.isDirectory && it.name.equals(name, ignoreCase = true) }?.absolutePath
        }
}
