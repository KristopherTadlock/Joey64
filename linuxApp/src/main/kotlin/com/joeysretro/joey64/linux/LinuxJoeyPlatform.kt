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
                    deviceMotor = devices.any { it.vibrator && !it.external })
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
    /** Item 7: Linux's device info and picker starts are real; the feature ports are their named stand-ins until items 11-13. */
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
        // Item 8: conversion status is read from the same status.json Android's service
        // writes; kick/stop are named stand-ins until item 11's converter (packs still
        // add and list, and a stale status never shows a bar: TexConvStatus.fresh).
        tex = object : com.joeysretro.joey64.launcher.ports.TexConversion {
            private val flow = kotlinx.coroutines.flow.MutableStateFlow<com.joeysretro.joey64.video.TexConvStatus?>(null)
            override val status: kotlinx.coroutines.flow.StateFlow<com.joeysretro.joey64.video.TexConvStatus?> = flow
            override fun refresh() {
                flow.value = com.joeysretro.joey64.video.StoreFiles
                    .readJson(File(dirs.files, "video/texpacks/status.json"))
                    ?.let { try { com.joeysretro.joey64.video.TexConvStatus.of(it) } catch (e: Exception) { null } }
            }
        },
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
