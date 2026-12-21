package com.joeysretro.joey64.linux

import com.joeysretro.joey64.launcher.library.GameStarter
import com.joeysretro.joey64.launcher.host.NoGameStarter
import com.joeysretro.joey64.launcher.host.PartsJoeyPlatform
import com.joeysretro.joey64.launcher.host.UiTraits
import com.joeysretro.joey64.launcher.text.JvmWords
import com.joeysretro.joey64.platform.JvmKeyValueStore
import com.joeysretro.joey64.launcher.files.PickerHosts
import com.joeysretro.joey64.platform.Platform
import com.joeysretro.joey64.platform.ShareService
import com.joeysretro.joey64.launcher.files.StorageRoots
import com.joeysretro.joey64.launcher.ports.DeviceInfoLinux
import com.joeysretro.joey64.launcher.ports.LibraryPorts
import com.joeysretro.joey64.launcher.ports.PickerStartsLinux
import java.io.File

/**
 * Item 6 section 4.5: Linux's JoeyPlatform, built by :linuxApp from item
 * 4's actuals. hasTouch comes from item 5's device list (the caller
 * passes it); isTv stays false until item 13's docked-display signal.
 */
class LinuxJoeyPlatform(
    hasTouch: Boolean = false,
    games: GameStarter = NoGameStarter,
) : PartsJoeyPlatform(
    parts = Platform.parts ?: error("LinuxShell.install not run"),
    words = JvmWords,
    kvFactory = { name ->
        val dirs = Platform.parts!!.dirs
        JvmKeyValueStore(dirs.sharedPrefs, name)
    },
    games = games,
    traits = UiTraits(isTv = false, hasTouch = hasTouch),
) {
    /** Item 7: Linux's device info and picker starts are real; the feature ports are their named stand-ins until items 11-13. */
    override val libraryDb: com.joeysretro.joey64.launcher.data.LibraryDb by lazy {
        com.joeysretro.joey64.launcher.data.LibraryDb(
            com.joeysretro.joey64.platform.JdbcSqlExecutor(
                File(dirs.files, com.joeysretro.joey64.launcher.data.LibraryDb.NAME), dirs.cache))
    }
    override val ports: LibraryPorts = LibraryPorts(
        device = DeviceInfoLinux,
        pickerStarts = PickerStartsLinux { StorageRoots.roots(dataFolder = null) },
    )
    /**
     * Share on Linux is save-a-copy through the browser (item 6 section
     * 7.5); with no screen up it falls back to item 4's data-folder copy.
     */
    override val share: ShareService = object : ShareService {
        override fun shareFile(file: File, mime: String, subject: String?) {
            val host = PickerHosts.current
            if (host != null) host.saveCopy(file, file.name) { } else super@LinuxJoeyPlatform.share.shareFile(file, mime, subject)
        }
    }
}
