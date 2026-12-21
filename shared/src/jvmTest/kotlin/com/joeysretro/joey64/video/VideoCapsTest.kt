package com.joeysretro.joey64.video

import com.joeysretro.joey64.CoreFeatures
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 11 section 4: which rows a Linux device shows. */
class VideoCapsTest {
    private val vk = VkProbe(0x13B5, 1, 1, 1, "Mali-G52", "Mesa PanVK", 128)
    private val gl31 = GlProbe("Mali-G52 (Panfrost)", "OpenGL ES 3.1 Mesa", emptyList())
    private val gl30 = GlProbe("llvmpipe", "OpenGL ES 3.0 Mesa", emptyList())

    @Test fun androidShowsEverything() {
        val c = VideoCaps.ANDROID
        assertTrue(c.driverRows && c.vulkanRenderer && c.glPasses && c.slangPresets && c.texturePacks)
    }

    @Test fun arcWithoutVulkan() {
        val c = VideoCaps.of(null, vkSurface = false, gl31, slangGl = true, CoreFeatures.ALL)
        assertFalse(c.driverRows)
        assertFalse(c.vulkanRenderer)
        assertTrue(c.glPasses) // ES 3.1 passes
        assertTrue(c.slangPresets) // GL check passed
        assertFalse(c.texturePacks) // packs need parallel-RDP
    }

    @Test fun slangHiddenUntilGlCheckPassesOnGlideOnly() {
        assertFalse(VideoCaps.of(null, false, gl31, slangGl = null, CoreFeatures.ALL).slangPresets)
        assertFalse(VideoCaps.of(null, false, gl31, slangGl = false, CoreFeatures.ALL).slangPresets)
    }

    @Test fun slangNeedsParallelLineOnVulkanDevice() {
        val c = VideoCaps.of(vk, true, null, slangGl = false, CoreFeatures.ALL)
        assertTrue(c.slangPresets)
        assertTrue(c.slangNeedsParallel)
    }

    @Test fun es30HidesGlPasses() {
        val c = VideoCaps.of(null, false, gl30, slangGl = true, CoreFeatures.ALL)
        assertFalse(c.glPasses)
    }

    @Test fun texturePacksNeedCoreSymbol() {
        assertTrue(VideoCaps.of(vk, true, null, true, CoreFeatures.ALL).texturePacks)
        assertFalse(VideoCaps.of(vk, true, null, true, CoreFeatures.NONE).texturePacks)
        assertFalse(VideoCaps.of(vk, false, null, true, CoreFeatures.ALL).texturePacks)
    }

    @Test fun noLibrashaderNoPresets() {
        assertFalse(VideoCaps.of(vk, true, null, true, CoreFeatures.ALL,
            librashaderLoads = false).slangPresets)
    }
}
