package com.joeysretro.joey64.linux.video

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.linux.LinuxJoeyPlatform
import com.joeysretro.joey64.linux.LinuxShell
import com.joeysretro.joey64.video.TexBuild
import com.joeysretro.joey64.video.TexConvHost
import com.joeysretro.joey64.video.TexConvStatus
import com.joeysretro.joey64.video.TexConvertRunner
import com.joeysretro.joey64.video.TexJob
import com.joeysretro.joey64.video.TexPack
import com.joeysretro.joey64.video.TexPackStore
import com.joeysretro.joey64.video.TexPending
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Item 11 section 8: `joey64 --texconv`, the texture-pack conversion
 * helper. A small-heap JVM (-Xmx96m from the spawn), one instance by flock
 * on `files/video/texpacks/texconv.lock`, started by the launcher where
 * Android calls TexConvert.kick and stopped before every game. It loads
 * the host library only to call TexBuild. Progress is status.json (the
 * runner writes it); results go to results.json for the launcher's popup.
 */
object TexConvMain {
    private const val TAG = "Joey64TexConv"

    fun lockFile(files: File) = File(files, "video/texpacks/texconv.lock")
    fun stopFile(files: File) = File(files, "video/texpacks/stop")
    fun pidFile(files: File) = File(files, "video/texpacks/texconv.pid")
    fun resultsFile(files: File) = File(files, "video/texpacks/results.json")

    /** Stop the helper before a game (section 8). True when it is gone. */
    fun stopForGame(files: File): Boolean =
        HelperProcess.stop(stopFile(files), lockFile(files), pidFile(files))

    fun run(args: Array<String>): Int {
        LinuxShell.install(args)
        val dirs = LinuxShell.dirs ?: return 1
        val lock = HelperProcess.tryLock(lockFile(dirs.files)) ?: run {
            JLog.i(TAG, "another --texconv holds the lock; exiting")
            return 0
        }
        lock.use {
            HelperProcess.writePid(pidFile(dirs.files))
            // A stop file from before this start asked the previous helper
            // to end; this start is the launcher asking for work again.
            stopFile(dirs.files).delete()
            val platform = LinuxJoeyPlatform()
            // Without joey64_texpack_build the helper never starts (section 8).
            val caps = LinuxVideoCaps.caps(dirs, platform.kv("device"))
            if (!caps.texturePacks) {
                JLog.i(TAG, "texture packs unavailable here (vulkanRenderer=${caps.vulkanRenderer}); exiting")
                return 0
            }
            val hostLib = File(dirs.nativeLibs, "libjoey64host.so")
            if (hostLib.isFile) TexBuild.load(hostLib.absolutePath)
            val core = LinuxGpu.coreFile(dirs)?.absolutePath ?: run {
                JLog.w(TAG, "no core found; exiting")
                return 0
            }
            val host = Host(platform, dirs.files, core)
            TexConvertRunner(host).runAll()
            JLog.i(TAG, "done")
            return 0
        }
    }

    private class Host(
        override val platform: LinuxJoeyPlatform,
        private val files: File,
        private val core: String,
    ) : TexConvHost {
        override fun corePath(): String = core
        override fun pending(store: TexPackStore): List<TexJob> = TexPending.pending(platform, store)
        override fun jobFor(id: String): TexJob? = TexPending.jobFor(platform, id)
        override fun running(status: TexConvStatus) {} // the Video tab reads status.json
        override fun keepAwake(on: Boolean) {} // item 13's seam
        override fun gameRunning(store: TexPackStore): String? = null // Linux exits instead of waiting
        override fun stopAsked(): Boolean = stopFile(files).exists()
        override fun destinationRoot(): File = platform.dirs.noBackup
        override fun openHtc(pack: TexPack, extracted: File?): TexConvHost.HtcSource? {
            // On Linux a picked file is a path the core can open as is;
            // an archive's extracted .htc is already a plain file.
            val path = extracted?.absolutePath ?: pack.id.takeIf { File(it).isFile }
                ?: return null
            return TexConvHost.HtcSource(path)
        }

        /** results.json: [{id, kind: ready|room, need, free, title}], appended. */
        override fun results(ready: List<TexJob>, room: Map<String, Pair<Long, Long>>) {
            if (ready.isEmpty() && room.isEmpty()) return
            val file = resultsFile(files)
            val all = try {
                if (file.isFile) JSONArray(file.readText()) else JSONArray()
            } catch (_: Exception) { JSONArray() }
            for (job in ready) all.put(JSONObject()
                .put("id", job.pack.id).put("kind", "ready")
                .put("need", 0).put("free", 0).put("title", job.title))
            for ((id, nf) in room) all.put(JSONObject()
                .put("id", id).put("kind", "room")
                .put("need", nf.first).put("free", nf.second)
                .put("title", jobFor(id)?.title ?: id))
            try {
                file.parentFile?.mkdirs()
                val part = File(file.parentFile, file.name + ".part")
                part.writeText(all.toString())
                if (!part.renameTo(file)) { file.delete(); part.renameTo(file) }
            } catch (e: Exception) {
                JLog.w(TAG, "results.json not written: $e")
            }
        }
    }
}
