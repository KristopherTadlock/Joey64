package com.joeysretro.joey64.linux.video

import com.joeysretro.joey64.GpuRules
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.NativeBridge
import com.joeysretro.joey64.linux.LinuxJoeyPlatform
import com.joeysretro.joey64.linux.LinuxShell
import com.joeysretro.joey64.linux.shell.Sdl
import com.joeysretro.joey64.video.VideoKey
import com.joeysretro.joey64.video.VideoStore
import com.joeysretro.joey64.video.WarmRunner
import java.io.File

/**
 * Item 11 section 9: `joey64 --warm` / `--warm2`, pipeline warm-up on
 * Linux under the same rules as Android's :warm: only when
 * VideoCaps.vulkanRenderer and CoreFeatures.warmup, never with GLideN64
 * picked, never beside a game (the same stop file and kill as --texconv),
 * one at a time. No driver is loaded (Linux has only the system driver),
 * so --warm2's second-driver case never applies and it exits at once.
 * The OS stamp is the kernel release plus the Mesa version from the
 * probe's driver field, replacing Build.FINGERPRINT.
 */
object WarmMain {
    private const val TAG = "Joey64Warm"

    fun dir(files: File) = File(files, "warm").apply { mkdirs() }
    fun lockFile(files: File) = File(dir(files), "warm.lock")
    fun stopFile(files: File) = File(dir(files), "stop")
    fun pidFile(files: File) = File(dir(files), "warm.pid")
    fun doneFile(files: File) = File(dir(files), "done.txt")
    fun cacheFolder(files: File) = File(files, "system/Mupen64plus").apply { mkdirs() }

    /** Stop the warm-up before a game (section 9). True when it is gone. */
    fun stopForGame(files: File): Boolean =
        HelperProcess.stop(stopFile(files), lockFile(files), pidFile(files))

    /** What a run depends on (WarmRunner.key): install, renderer, resolution, OS stamp. */
    fun key(files: File, platform: LinuxJoeyPlatform, probe: LinuxGpu.Probe): String {
        val video = VideoStore(File(files, "video"), preservePlatformOwned = true).forGame(null)
        val install = platform.build.versionCode.toString() + "-" + platform.build.versionName
        val kernel = try { File("/proc/sys/kernel/osrelease").readText().trim() } catch (_: Exception) { "?" }
        val osStamp = "$kernel+${probe.vk?.driver ?: "?"}"
        // driver/autoRan/failed are Android's chain fields: "-" on Linux (D6).
        return WarmRunner.key(install, video[VideoKey.Renderer], "-",
            video.int(VideoKey.Resolution), "-", osStamp, records = 0, failed = "-")
    }

    /** Already warmed for this setup (the done line and its cache file)? */
    fun done(files: File, platform: LinuxJoeyPlatform, probe: LinuxGpu.Probe): Boolean {
        val line = try { doneFile(files).readText().trim() } catch (_: Exception) { return false }
        return WarmRunner.doneLine(line, key(files, platform, probe)) {
            File(cacheFolder(files), "parallel-rdp-pipeline-cache-$it.bin").isFile
        }
    }

    fun run(args: Array<String>, second: Boolean): Int {
        if (second) {
            JLog.i(TAG, "pipeline warm-up: nothing to do (no rule game needs another driver)")
            return 0
        }
        LinuxShell.install(args)
        val dirs = LinuxShell.dirs ?: return 1
        val lock = HelperProcess.tryLock(lockFile(dirs.files)) ?: run {
            JLog.i(TAG, "another --warm holds the lock; exiting")
            return 0
        }
        lock.use {
            HelperProcess.writePid(pidFile(dirs.files))
            stopFile(dirs.files).delete()
            val platform = LinuxJoeyPlatform()
            val caps = LinuxVideoCaps.caps(dirs, platform.kv("device"))
            val probe = LinuxGpu.probe(dirs, platform.kv("device"))
            if (!caps.vulkanRenderer || !probe.core.warmup) {
                JLog.i(TAG, "pipeline warm-up: nothing to do " +
                    "(vulkanRenderer=${caps.vulkanRenderer}, core warmup=${probe.core.warmup})")
                return 0
            }
            if (done(dirs.files, platform, probe)) {
                JLog.i(TAG, "pipeline warm-up: already done for this setup")
                return 0
            }
            val key = key(dirs.files, platform, probe)
            val previous = try { doneFile(dirs.files).readText().trim() } catch (_: Exception) { null }
            val result = WarmRunner.run(Host(platform, probe))
            WarmRunner.writeWhole(doneFile(dirs.files), WarmRunner.doneLineFor(key, result, previous))
            return 0
        }
    }

    private class Host(
        private val platform: LinuxJoeyPlatform,
        private val probe: LinuxGpu.Probe,
    ) : WarmRunner.WarmHost {
        override fun plan(): Any {
            val files = platform.dirs.files
            val video = VideoStore(File(files, "video"), preservePlatformOwned = true).forGame(null)
            if (com.joeysretro.joey64.video.VideoChoices.isGl(video[VideoKey.Renderer]))
                return WarmRunner.Result.none("GLideN64 picked")
            val vk = probe.vk ?: return WarmRunner.Result.none("no Vulkan")
            if (!probe.vulkanRenderer) return WarmRunner.Result.none("GLideN64 on this GPU")
            val upscale = video.int(VideoKey.Resolution)
            val active = GpuRules.effectiveUpscale(upscale, probe.family, false, null, vk.storageRangeMb)
            val core = probe.corePath ?: return WarmRunner.Result.none("no core")
            // The shared pipeline list from the bundled assets, copied out
            // for the core (Android reads it from its assets the same way).
            val list = File(dir(files), "common.bin")
            val listPath = try {
                platform.assets.open(WarmRunner.LIST_ASSET).use { input ->
                    list.outputStream().use { input.copyTo(it) }
                }
                list.absolutePath
            } catch (_: Exception) { null }
            WarmRunner.noteFamilyIn(File(dir(files), "gpu-family.txt"), GpuRules.familyKey(probe.family))
            val helpers = (Runtime.getRuntime().availableProcessors() / 2 - 1).coerceIn(0, 3)
            JLog.i(TAG, "pipeline warm-up: system driver on ${vk.name}, ${active}x, " +
                "requested=${upscale}x rangeMB=${vk.storageRangeMb}, $helpers helpers")
            return WarmRunner.WarmHost.Plan(
                corePath = core,
                cacheFolder = cacheFolder(files),
                listPath = listPath,
                scale = active,
                helpers = helpers,
                driverId = "system",
                tested = false,
                env = LinuxGpu.settings(platform.dirs, probe, upscale),
            )
        }

        override fun setEnv(key: String, value: String) {
            // glibc setenv through the shell shim; the warm helper has no
            // SDL window, but the shim library is the same one.
            runCatching { Sdl.setEnv(key, value) }
                .onFailure { JLog.w(TAG, "setenv $key failed: $it") }
        }

        override fun warm(plan: WarmRunner.WarmHost.Plan): String {
            // Progress + stop: a watcher thread polls the core's progress
            // and asks it to stop when the stop file appears (a game is
            // starting); the launcher SIGKILLs after its wait regardless.
            val stop = stopFile(platform.dirs.files)
            val watcher = Thread({
                while (!Thread.currentThread().isInterrupted) {
                    if (stop.exists()) {
                        JLog.i(TAG, "pipeline warm-up: stop asked, checkpointing")
                        runCatching { NativeBridge.warmStop() }
                        break
                    }
                    try { Thread.sleep(250) } catch (_: InterruptedException) { break }
                }
            }, "j64-warm-stop").apply { isDaemon = true; start() }
            try {
                return NativeBridge.warmPipelines(plan.corePath, plan.cacheFolder.absolutePath,
                    plan.listPath, plan.scale, plan.helpers, true)
            } finally {
                watcher.interrupt()
            }
        }
    }
}
