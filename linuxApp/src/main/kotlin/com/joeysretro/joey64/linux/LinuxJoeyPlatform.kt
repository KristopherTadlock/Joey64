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
 * device list ([connectedPads]); tv and screenTurn come from item 13's
 * display state, decided at shell start.
 */
class LinuxJoeyPlatform(
    connectedPads: com.joeysretro.joey64.controls.ConnectedPads =
        com.joeysretro.joey64.controls.ConnectedPads(),
    games: GameStarter = NoGameStarter,
) : PartsJoeyPlatform(
    parts = Platform.parts ?: error("LinuxShell.install not run"),
    words = JvmWords,
    kvFactory = { name -> LinuxOnline.kv(name) },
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
                    // Item 13 sections 9-10: docked is TV; the internal
                    // panel can turn, an external display cannot.
                    tv = com.joeysretro.joey64.linux.system.LinuxSystem.display.external,
                    screenTurn = com.joeysretro.joey64.linux.system.LinuxSystem.display.let {
                        it.canTurn && !it.external
                    },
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
    /** Item 14 section 9: the Linux tarball's licence list. */
    override val licences get() = LINUX_OSS_ENTRIES
    /** Item 13: the system services, built by the shell at start. */
    override val system: com.joeysretro.joey64.platform.SystemServices?
        get() = LinuxSystemServicesHolder.services

    /** Item 13 section 7: Linux's language actual (POSIX Match system). */
    override val language: com.joeysretro.joey64.launcher.ports.AppLanguageService =
        LinuxSystemServicesHolder.language(this)

    /** Item 7/11/12/13: device, picker, video, online and voice ports are real. */
    override val libraryDb: com.joeysretro.joey64.launcher.data.LibraryDb
        get() = LinuxLibraryDb.get()
    override val ports: LibraryPorts = LibraryPorts(
        network = LinuxOnline.env().network,
        // Item 13 section 2: the shared speech models/popups.
        voice = com.joeysretro.joey64.voice.SharedVoice(dirs.files, build.debug),
        // Item 13 section 7: after a language pick the rebuilt scene
        // opens on Settings, as Android's recreate does.
        reopenSettings = { (language as? com.joeysretro.joey64.linux.system.LinuxAppLanguage)
            ?.rules?.takeReopen() ?: false },
        device = DeviceInfoLinux,
        pickerStarts = PickerStartsLinux { StorageRoots.roots(dataFolder = null) },
        // A picked data folder's working copies, by the shared rules.
        pushAllSaves = { com.joeysretro.joey64.launcher.storage.SrmSync.pushAll(this) },
        forgetSaveSync = { com.joeysretro.joey64.launcher.storage.SrmSync.forget(::kv) },
        saveManager = { platform, name -> com.joeysretro.joey64.saves.syncedSaveManager(platform, name) },
        paksLabel = { name -> com.joeysretro.joey64.launcher.screens.paksLabel(this, name) },
        // Item 12: the online features, shared with Android over the env.
        achievements = com.joeysretro.joey64.launcher.ports.onlineAchievements(LinuxOnline.env()),
        netplay = com.joeysretro.joey64.launcher.ports.onlineNetplay(LinuxOnline.env()),
        stateRequests = com.joeysretro.joey64.launcher.ports.onlineStateRequests(LinuxOnline.env()),
        reports = com.joeysretro.joey64.launcher.ports.onlineReports(LinuxOnline.env()),
        cheatDownloads = com.joeysretro.joey64.launcher.ports.onlineCheatDownloads(LinuxOnline.env()),
        // Notify-only: check + popup, no download/install (section 8).
        updater = com.joeysretro.joey64.launcher.ports.onlineUpdater(LinuxOnline.env()),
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
