package com.joeysretro.joey64.video

import com.joeysretro.joey64.CoreFeatures

/**
 * Which Settings › Video rows do something on this device (item 11 section
 * 4), set once per process by the shell and read by item 8's row table and
 * the game session. The flag rules live here, shared ([of]), so the Linux
 * shell only gathers the probe inputs and no rule is written in :linuxApp.
 */
data class VideoCaps(
    /** GPU driver, Add a driver, driver confirm/user-driver cards, trial/speed cards, GpuNote. */
    val driverRows: Boolean,
    /** Renderer row and the parallel-RDP-only rows (Supersampling, Native texture LOD/rect,
     *  the N64 video filters popup, Deinterlace). */
    val vulkanRenderer: Boolean,
    /** Colour, Sharpening, Shader, Sides, Overlay (the host's 310 es / Vulkan passes). */
    val glPasses: Boolean,
    /** Shader › Your own RetroArch preset. */
    val slangPresets: Boolean,
    /** Presets are offered but only run on parallel-RDP here (librashader's GL runtime failed
     *  its first-use check on a Vulkan device; section 7). The row says so. */
    val slangNeedsParallel: Boolean = false,
    /** Texture packs (Settings and in game). */
    val texturePacks: Boolean,
    /** The core has Glide64, so there is a renderer to pick even without Vulkan. */
    val glide64: Boolean = false,
) {
    companion object {
        /** Android: every row, as before item 11 (Play builds already hide Add a driver via caps). */
        val ANDROID = VideoCaps(driverRows = true, vulkanRenderer = true, glPasses = true,
            slangPresets = true, texturePacks = true)

        /** Nothing probed yet (Linux before the first probe): no row that needs a GPU answer. */
        val NONE = VideoCaps(driverRows = false, vulkanRenderer = false, glPasses = false,
            slangPresets = false, texturePacks = false)

        /**
         * Linux's flags from the probes. [vkSurface]: item 3's answer to "can a
         * Vulkan swapchain be shown on this display". [slangGl]: librashader's
         * GL-runtime first-use check (`slang_gl` in the device prefs): true
         * passed, false failed, null not checked yet (presets stay hidden on a
         * GLideN64-only device until the check passes, section 7).
         * [librashaderLoads]: the library is there and dlopens.
         */
        fun of(vk: VkProbe?, vkSurface: Boolean, gl: GlProbe?, slangGl: Boolean?,
               core: CoreFeatures, librashaderLoads: Boolean = true): VideoCaps {
            val vulkan = vk != null && vk.vulkan11 && vk.canParallel && vkSurface
            val slang = librashaderLoads && (vulkan || slangGl == true)
            return VideoCaps(
                driverRows = false, // D6
                vulkanRenderer = vulkan,
                glPasses = vulkan || gl?.es31 == true,
                slangPresets = slang,
                slangNeedsParallel = librashaderLoads && vulkan && slangGl == false,
                texturePacks = vulkan && core.texpacks,
                glide64 = core.glide64,
            )
        }
    }
}
