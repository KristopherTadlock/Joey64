package com.joeysretro.joey64.launcher.ports

import com.joeysretro.joey64.launcher.files.StorageRoot
import com.joeysretro.joey64.launcher.files.StorageRoots
import com.joeysretro.joey64.launcher.storage.RomFolderRules
import com.joeysretro.joey64.platform.LinuxExitHistory
import com.joeysretro.joey64.platform.Platform
import java.io.File

/**
 * Item 14 section 6: the capability probe's summary for Settings > About >
 * Device info. :linuxApp runs the probe and sets this; the shared About
 * screen reads it through [DeviceInfoLinux], so only the source differs.
 */
object LinuxCapabilityHolder {
    @Volatile var summary: String? = null
}

/** Item 7 section 3: Linux's device info. No user-set name, so the netplay name falls to the model. */
object DeviceInfoLinux : LibraryDeviceInfo {
    override fun deviceName(): String? = null
    override fun model(): String = linuxModel()
    override fun system(): String = osReleaseName()?.let { "${model()} · $it" } ?: model()
    override fun detail(): String {
        val kernel = try { File("/proc/sys/kernel/osrelease").readText().trim().takeIf { it.isNotEmpty() } } catch (e: Exception) { null }
        return listOfNotNull(model(), osReleaseName(), kernel?.let { "Linux $it." } ?: "Linux.",
            LinuxCapabilityHolder.summary).joinToString(" · ")
    }
    override fun is24Hour(): Boolean = localeIs24Hour()
    /** The supervisor's records, as Android's exit reasons: without them the recovery card counted to now, days even. */
    override fun closedAtAfter(savedAt: Long): Long? = logsDir()?.let { LinuxExitHistory.endAfter(it, savedAt) }
    internal var logsDir: () -> File? = { Platform.parts?.dirs?.files?.let { File(it, "logs") } }
    override fun totalMemBytes(): Long = try {
        File("/proc/meminfo").readLines().firstOrNull { it.startsWith("MemTotal:") }
            ?.filter { it.isDigit() }?.toLongOrNull()?.times(1024) ?: 0
    } catch (e: Exception) { 0 }
    /** /etc/os-release's PRETTY_NAME (else NAME + VERSION_ID), or null. */
    private fun osReleaseName(): String? = try {
        val fields = File("/etc/os-release").readLines().mapNotNull { line ->
            val at = line.indexOf('='); if (at <= 0) null else line.take(at) to line.drop(at + 1).trim().trim('"')
        }.toMap()
        fields["PRETTY_NAME"]?.takeIf { it.isNotBlank() }
            ?: listOfNotNull(fields["NAME"], fields["VERSION_ID"]).joinToString(" ").takeIf { it.isNotBlank() }
    } catch (e: Exception) { null }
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
