package com.joeysretro.joey64.video

import com.joeysretro.joey64.GpuRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 11 section 1: Linux's renderer rules are features only — no driver chain, trial or speed check. */
class GpuRulesLinuxTest {
    private val g52 = GpuRules.family(0x13B5, "Mali-G52", null)
    private fun vk(major: Int = 1, minor: Int = 1, storage: Int = 1, name: String = "Mali-G52") =
        VkProbe(0x13B5, major, minor, storage, name, "Mesa PanVK", 128)

    @Test fun noVulkanIsGlide() {
        val pick = GpuRules.Linux.renderer(null, vkSurface = true, g52)
        assertEquals("gliden64", pick.value)
        assertEquals("no Vulkan driver: GLideN64", pick.rule)
    }

    @Test fun noSurfaceIsGlide() {
        val pick = GpuRules.Linux.renderer(vk(), vkSurface = false, g52)
        assertEquals("gliden64", pick.value)
        assertTrue(pick.rule.contains("can't show"))
    }

    @Test fun vulkan10IsGlide() {
        assertEquals("gliden64", GpuRules.Linux.renderer(vk(minor = 0), true, g52).value)
    }

    @Test fun noStorageAnswerIsGlide() {
        // storage -1: not asked (before Vulkan 1.1 features) -> canParallel false.
        val pick = GpuRules.Linux.renderer(vk(storage = -1), true, g52)
        assertEquals("gliden64", pick.value)
        assertEquals("no Vulkan 1.1 features: GLideN64", pick.rule)
    }

    @Test fun panvkG52IsParallel() {
        val pick = GpuRules.Linux.renderer(vk(), true, g52)
        assertEquals("parallel", pick.value)
        assertTrue(pick.rule.contains("Mali-G52"))
    }

    @Test fun storageZeroStillParallel() {
        // The core's 32-bit fallback runs parallel-RDP without 16/8-bit storage.
        assertEquals("parallel", GpuRules.Linux.renderer(vk(storage = 0), true, g52).value)
    }

    @Test fun settingsPickParallelFallsBackWithoutVulkan() {
        val pick = GpuRules.Linux.resolve(null, true, g52, settingsPick = "parallel", md5 = null)
        assertEquals("gliden64", pick.value)
    }

    @Test fun settingsPickGlideAlwaysWins() {
        assertEquals("gliden64",
            GpuRules.Linux.resolve(vk(), true, g52, settingsPick = "gliden64", md5 = null).value)
        assertEquals("parallel",
            GpuRules.Linux.resolve(vk(), true, g52, settingsPick = "parallel", md5 = null).value)
    }

    @Test fun glide64NeedsItsCore() {
        fun pick(core: Boolean, vk: VkProbe?) =
            GpuRules.Linux.resolve(vk, true, g52, settingsPick = "glide64", md5 = null, glide64 = core).value
        assertEquals("glide64", pick(true, vk()))
        assertEquals("glide64", pick(true, null))
        assertEquals("gliden64", pick(false, vk()))
    }

    /** What the core is told, and what the menus offer: a pick of Glide64 without it in the core is GLideN64 everywhere. */
    @Test fun glide64Options() {
        val v = VideoSettings.resolve(emptyMap(), mapOf(VideoKey.Renderer to "glide64", VideoKey.Resolution to "2"))
        try {
            VideoChoices.glide64Core = true
            val on = VideoApply.of(v, parallel = false).coreOptions
            assertEquals("glide64", on["mupen64plus-rdp-plugin"])
            assertEquals("640x480", on["mupen64plus-43screensize"])
            assertFalse("mupen64plus-rdp-plugin" in VideoApply.of(v, parallel = true).coreOptions)
            assertEquals(listOf("auto", "parallel", "gliden64", "glide64"), VideoChoices.of(VideoKey.Renderer).map { it.value })
            VideoChoices.parallelHere = false
            assertEquals(listOf("auto", "gliden64", "glide64"), VideoChoices.of(VideoKey.Renderer).map { it.value })
        } finally { VideoChoices.glide64Core = false; VideoChoices.parallelHere = true }
        val off = VideoApply.of(v, parallel = false).coreOptions
        assertFalse("mupen64plus-rdp-plugin" in off)
        assertEquals("2", off["mupen64plus-EnableNativeResFactor"])
        assertEquals(listOf("auto", "parallel", "gliden64"), VideoChoices.of(VideoKey.Renderer).map { it.value })
    }

    /** Background shader compiling Off tells the core to wait, on GLideN64 only. */
    @Test fun asyncShadersOff() {
        val off = VideoSettings.resolve(emptyMap(), mapOf(VideoKey.AsyncShaders to "off"))
        assertEquals("0", VideoApply.of(off, parallel = false).env["G64N_ASYNC"])
        assertFalse("G64N_ASYNC" in VideoApply.of(off, parallel = true).env)
        assertFalse("G64N_ASYNC" in VideoApply.of(VideoSettings.resolve(emptyMap(), emptyMap()), parallel = false).env)
    }

    @Test fun linuxSettingsHaveNoAndroidPaceRows() {
        val settings = GpuRules.Linux.settings(g52, cpuinfo = null, refreshHz = 60f, upscale = 1)
        val keys = settings.map { it.key }
        assertFalse("N64_PACE_BASE_US" in keys)
        assertFalse("FAST_PACE_OFF" in keys)
    }

    @Test fun panfrostNameMapsToMali52() {
        val f = GpuRules.family(0, "Mali-G52 (Panfrost)", null)
        assertEquals(GpuRules.Vendor.MALI, f.vendor)
        assertEquals(52, f.model)
        assertEquals("mali52", GpuRules.familyKey(f))
    }
}
