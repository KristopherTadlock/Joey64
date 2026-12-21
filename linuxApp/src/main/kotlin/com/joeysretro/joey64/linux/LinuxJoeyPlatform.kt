package com.joeysretro.joey64.linux

import com.joeysretro.joey64.launcher.library.GameStarter
import com.joeysretro.joey64.launcher.host.NoGameStarter
import com.joeysretro.joey64.launcher.host.PartsJoeyPlatform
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
 * 4's actuals. The caps' touchscreen and device motor come from item 5's
 * device list ([connectedPads]); tv and screenTurn stay false until
 * item 13's docked-display signal.
 */
class LinuxJoeyPlatform(
    connectedPads: com.joeysretro.joey64.controls.ConnectedPads =
        com.joeysretro.joey64.controls.ConnectedPads(),
    games: GameStarter = NoGameStarter,
) : PartsJoeyPlatform(
    parts = Platform.parts ?: error("LinuxShell.install not run"),
    words = JvmWords,
    kvFactory = { name ->
        val dirs = Platform.parts!!.dirs
        JvmKeyValueStore(dirs.sharedPrefs, name)
    },
    games = games,
    connectedPads = connectedPads,
) {
    /** Item 8 section 1: Linux's caps, following item 5's device list as pads and touch panels come and go. */
    override val capsFlow: kotlinx.coroutines.flow.StateFlow<com.joeysretro.joey64.platform.PlatformCaps> =
        object : kotlinx.coroutines.flow.StateFlow<com.joeysretro.joey64.platform.PlatformCaps> {
            private fun capsOf(devices: List<com.joeysretro.joey64.controls.PadInfo>) =
                com.joeysretro.joey64.platform.linuxCaps(
                    touchscreen = devices.any {
                        it.deviceClass == com.joeysretro.joey64.controls.PadClass.TOUCHSCREEN },
                    deviceMotor = devices.any { it.vibrator && !it.external },
                    // Item 11 section 4: probed once per process (the
                    // launcher probes before the first game).
                    video = com.joeysretro.joey64.linux.video.LinuxVideoCaps.caps(dirs, kv("device")))
            override val value get() = capsOf(connectedPads.devices.value)
            override val replayCache get() = listOf(value)
            override suspend fun collect(collector: kotlinx.coroutines.flow.FlowCollector<com.joeysretro.joey64.platform.PlatformCaps>): Nothing {
                var last: com.joeysretro.joey64.platform.PlatformCaps? = null
                connectedPads.devices.collect { devices ->
                    val caps = capsOf(devices)
                    if (caps != last) { last = caps; collector.emit(caps) }
                }
                error("unreachable")
            }
        }
    /** Item 7/11: Linux's device info, picker starts and video ports are real; the rest are stand-ins until items 12-13. */
    override val libraryDb: com.joeysretro.joey64.launcher.data.LibraryDb by lazy {
        com.joeysretro.joey64.launcher.data.LibraryDb(
            com.joeysretro.joey64.platform.JdbcSqlExecutor(
                File(dirs.files, com.joeysretro.joey64.launcher.data.LibraryDb.NAME), dirs.cache))
    }
    override val ports: LibraryPorts = LibraryPorts(
        device = DeviceInfoLinux,
        pickerStarts = PickerStartsLinux { StorageRoots.roots(dataFolder = null) },
        paksLabel = { name -> com.joeysretro.joey64.launcher.screens.paksLabel(this, name) },
        // Item 8: About's version is this build's; the release check itself is item 12's
        // notify-only updater, so a check honestly fails until then (caps.updateCheck
        // still shows the row, as the design decides).
        updater = object : com.joeysretro.joey64.launcher.ports.AppUpdater {
            override val available: Boolean = true
            override val installedVersion: String get() = build.versionName
            override val installedCode: Long get() = build.versionCode.toLong()
        },
        // Item 11: video hooks and texture-pack conversion are real
        // (helper processes, results.json popups).
        video = com.joeysretro.joey64.linux.video.LinuxVideoHooks { this },
        tex = com.joeysretro.joey64.linux.video.LinuxTexConversion { this },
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
