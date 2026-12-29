package com.joeysretro.joey64.linux.video

import com.joeysretro.joey64.CoreFeatures
import com.joeysretro.joey64.platform.AppDirs
import com.joeysretro.joey64.platform.KeyValueStore
import com.joeysretro.joey64.video.VideoCaps
import java.io.File

/**
 * Item 11 section 4: gathers the probe inputs and asks shared
 * [VideoCaps.of] — no flag rule is written here. The game-mode shell
 * computes the GPU flags and writes `caps_vulkan`/`caps_gl31` to the
 * device prefs; the launcher reads them, and before the first game runs
 * the probes once in its own process (both are throwaway contexts).
 */
object LinuxVideoCaps {
    @Volatile private var cached: VideoCaps? = null

    /**
     * This device's caps. First call in a process probes (unless the
     * device prefs already hold a previous game mode's answers and
     * [probeIfNeeded] is false, for callers that must not touch a GPU API
     * yet); later calls return the same record.
     */
    @Synchronized
    fun caps(dirs: AppDirs, device: KeyValueStore, probeIfNeeded: Boolean = true): VideoCaps {
        cached?.let { return it }
        if (!probeIfNeeded && LinuxGpu.cachedProbe() == null) {
            // Read the kept answers only: rows match the last game mode.
            val vulkan = device.getBoolean("caps_vulkan", false)
            val gl31 = device.getBoolean("caps_gl31", false)
            val core = LinuxGpu.coreFile(dirs)?.let {
                CoreFeatures.read(it, File(dirs.files, "core-features.json")) } ?: CoreFeatures.NONE
            val slangGl = device.getString("slang_gl", null)?.let { it == "ok" }
            val libra = File(dirs.nativeLibs, "liblibrashader_capi.so").isFile
            com.joeysretro.joey64.video.VideoChoices.glide64Core = core.glide64
            com.joeysretro.joey64.video.VideoChoices.parallelHere = vulkan
            return VideoCaps(
                driverRows = false,
                vulkanRenderer = vulkan,
                glPasses = vulkan || gl31,
                slangPresets = libra && (vulkan || slangGl == true),
                slangNeedsParallel = libra && vulkan && slangGl == false,
                texturePacks = vulkan && core.texpacks,
                glide64 = core.glide64,
            )
        }
        val probe = LinuxGpu.probe(dirs, device)
        // The GL-runtime check only matters where presets would run on GL:
        // a GLideN64-only device (hide the choice on failure) or a Vulkan
        // device whose GL path failed (the row says "Needs parallel-RDP
        // here"). Run it once, on first use, when librashader loads.
        val slangGl = device.getString("slang_gl", null)?.let { it == "ok" }
            // Beside a running game it waits for the library, or the next start: it compiles for a second.
            ?: if (probe.librashaderLoads && !com.joeysretro.joey64.linux.LinuxShell.gameRunning) LinuxGpu.slangGlCheck(dirs, device) else null
        val caps = VideoCaps.of(probe.vk, probe.vkSurface, probe.gl, slangGl,
            probe.core, probe.librashaderLoads)
        cached = caps
        return caps
    }

    /** Forget this process's record (tests; a display change re-probes). */
    @Synchronized
    fun reset() { cached = null }
}
