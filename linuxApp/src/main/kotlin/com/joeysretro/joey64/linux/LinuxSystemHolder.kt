package com.joeysretro.joey64.linux

import com.joeysretro.joey64.linux.system.LinuxAppLanguage
import com.joeysretro.joey64.platform.Platform
import com.joeysretro.joey64.platform.SystemServices

/**
 * Item 13: the process's system services and language actual, shared by
 * Main (which builds them at shell start), LinuxJoeyPlatform and the game
 * shell. One instance each per process: the events watcher, the network
 * poller and the language's rebuild callback must not multiply.
 */
object LinuxSystemServicesHolder {
    @Volatile var services: SystemServices? = null
    @Volatile private var languageInstance: LinuxAppLanguage? = null

    /** The language actual, built from the installed parts on first use. */
    fun language(platform: LinuxJoeyPlatform): LinuxAppLanguage = language()

    @Synchronized
    fun language(): LinuxAppLanguage {
        languageInstance?.let { return it }
        val parts = Platform.parts ?: error("LinuxShell.install not run")
        return LinuxAppLanguage(
            kv = { name -> LinuxOnline.kv(name) },
            translations = parts.buildInfo.translations,
        ).also { languageInstance = it }
    }
}
