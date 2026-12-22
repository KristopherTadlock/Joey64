package com.joeysretro.joey64.linux

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.text.JvmWords
import com.joeysretro.joey64.launcher.update.Releases
import com.joeysretro.joey64.linux.shell.Sdl
import com.joeysretro.joey64.linux.video.LinuxGpu
import com.joeysretro.joey64.platform.DevSwitches
import com.joeysretro.joey64.platform.JvmKeyValueStore
import com.joeysretro.joey64.platform.KeyValueStore
import com.joeysretro.joey64.platform.LinuxExitHistory
import com.joeysretro.joey64.platform.LinuxNetworkState
import com.joeysretro.joey64.platform.NoNetLocks
import com.joeysretro.joey64.platform.Online
import com.joeysretro.joey64.platform.OnlineEnv
import com.joeysretro.joey64.platform.Platform
import com.joeysretro.joey64.platform.SoundPlayer
import com.joeysretro.joey64.platform.UpdateTarget
import java.io.File

/**
 * Item 12: Linux's online actuals. The feature code is shared; this
 * holds only the Linux calls behind the seams: /sys + /proc network
 * state, the host's playEffect, exits.json, the notify-only updater
 * target, and the --dev/JOEY64_DEV switches.
 */
object LinuxOnline {
    private val kvCache = HashMap<String, KeyValueStore>()

    /** One store instance per name per process (JvmKeyValueStore keeps its map in memory). */
    @Synchronized
    fun kv(name: String): KeyValueStore =
        kvCache.getOrPut(name) { JvmKeyValueStore(Platform.parts!!.dirs.sharedPrefs, name) }

    @Volatile private var built: OnlineEnv? = null

    /** The process [OnlineEnv], built once from the installed parts and [args]. */
    fun env(args: Array<String> = emptyArray()): OnlineEnv {
        built?.let { return it }
        val parts = Platform.parts ?: error("LinuxShell.install not run")
        val dirs = parts.dirs
        val devSwitches = DevSwitches.parse(args)
        val env = OnlineEnv(
            parts = parts,
            kv = { name -> kv(name) },
            network = LinuxNetworkState(),
            sound = LinuxSoundPlayer,
            netLocks = NoNetLocks,
            exitHistory = LinuxExitHistory(dirs.files),
            update = object : UpdateTarget {
                override val installed: String get() = parts.buildInfo.versionName
                override val installedCode: Long get() = parts.buildInfo.versionCode.toLong()
                override val feed: String get() = parts.buildInfo.updateFeed
                override val assetPattern: Regex = Releases.LINUX_ASSET
                override val canInstall: Boolean = false
                override fun verifyDownload(file: File): Boolean = false
            },
            libraryDb = { LinuxLibraryDb.get() },
            devSwitch = { name -> parts.buildInfo.debug && name in devSwitches },
            proxy = null,
            words = { JvmWords },
            openPicked = { ref -> File(ref).takeIf { it.isFile }?.inputStream() },
            installedAt = {
                // No package manager to ask: the data folder's first
                // appearance (its mtime), else now.
                val marker = File(dirs.files, ".installed")
                try {
                    if (!marker.exists()) {
                        marker.parentFile?.mkdirs()
                        marker.createNewFile()
                    }
                    marker.lastModified().takeIf { it > 0 } ?: System.currentTimeMillis()
                } catch (e: Exception) { System.currentTimeMillis() }
            },
            runningPids = { setOf(OnlineEnv.pid()) },
            sessionName = { LinuxShell.session },
            coreFeatures = {
                LinuxGpu.coreFile(dirs)?.let {
                    com.joeysretro.joey64.CoreFeatures.read(it, File(dirs.files, "core-features.json"))
                } ?: com.joeysretro.joey64.CoreFeatures.NONE
            },
            setEnv = { name, value ->
                // glibc setenv through the shell library (item 9's EnvSink).
                try { Sdl.setEnv(name, value) } catch (e: Throwable) {
                    JLog.w("Joey64Online", "setenv $name: $e")
                }
            },
            gameRunning = { LinuxShell.gameRunning },
            scrubRoots = {
                val roots = mutableListOf(dirs.files.absolutePath)
                com.joeysretro.joey64.launcher.storage.DataFolders.treeUri(::kv)?.let { roots += it }
                roots
            },
        )
        Online.install(env)
        built = env
        return env
    }
}

/** The one library database instance the launcher and online code share. */
object LinuxLibraryDb {
    @Volatile private var db: com.joeysretro.joey64.launcher.data.LibraryDb? = null
    fun get(): com.joeysretro.joey64.launcher.data.LibraryDb {
        db?.let { return it }
        val dirs = Platform.parts!!.dirs
        return com.joeysretro.joey64.launcher.data.LibraryDb(
            com.joeysretro.joey64.platform.JdbcSqlExecutor(
                File(dirs.files, com.joeysretro.joey64.launcher.data.LibraryDb.NAME), dirs.cache),
        ).also { db = it }
    }
}

/**
 * Unlock sounds through the host's playEffect (item 12 section 2).
 * Bundled sounds are copied out of the assets once, to a cache file the
 * host can decode; an undecodable own sound plays nothing and logs once.
 */
object LinuxSoundPlayer : SoundPlayer {
    private val loggedBad = HashSet<String>()

    override fun play(file: File?, bundled: String?, gain: Float) {
        val target = when {
            file != null -> file
            bundled != null -> bundledFile(bundled) ?: return
            else -> return
        }
        if (!target.isFile) return
        val ok = try {
            com.joeysretro.joey64.NativeBridge.playEffect(target.absolutePath, gain)
        } catch (e: Throwable) {
            JLog.w("UnlockSound", "playEffect unavailable: $e"); false
        }
        if (!ok && synchronized(loggedBad) { loggedBad.add(target.absolutePath) }) {
            JLog.w("UnlockSound", "can't decode ${target.name}; playing nothing")
        }
    }

    override fun stop() {
        try { com.joeysretro.joey64.NativeBridge.stopEffect() } catch (e: Throwable) { }
    }

    override fun canPlay(file: File): Boolean = try {
        com.joeysretro.joey64.NativeBridge.canPlayEffect(file.absolutePath)
    } catch (e: Throwable) { false }

    private fun bundledFile(name: String): File? {
        val dirs = Platform.parts?.dirs ?: return null
        val out = File(File(dirs.cache, "sounds"), "$name.wav")
        if (out.isFile && out.length() > 0) return out
        return try {
            val bytes = Platform.parts!!.assets.open("sounds/$name.wav").use { it.readBytes() }
            out.parentFile?.mkdirs()
            out.writeBytes(bytes)
            out
        } catch (e: Exception) {
            JLog.w("UnlockSound", "bundled sound $name missing: $e"); null
        }
    }
}
