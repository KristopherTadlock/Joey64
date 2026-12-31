package com.joeysretro.joey64.launcher.screens

import com.joeysretro.joey64.platform.androidCaps
import com.joeysretro.joey64.platform.linuxCaps
import org.junit.Assert.assertEquals
import org.junit.Test

/** Item 8 section 3: each RowGate reads exactly its one capability. */
class SettingsRowsTest {
    private fun shown(caps: com.joeysretro.joey64.platform.PlatformCaps) =
        RowGate.entries.filter { it.shown(caps) }.toSet()

    // Every gate Android can open: background shader compiling is the Linux fork core's only.
    private val android = RowGate.entries.toSet() - RowGate.AsyncShaders

    @Test fun phoneShowsEveryGate() {
        assertEquals(android,
            shown(androidCaps(tv = false, touch = true, motor = true, play = false)))
    }

    @Test fun tvHidesTurnAndCutoutOnly() {
        assertEquals(android - RowGate.Turn - RowGate.Cutout,
            shown(androidCaps(tv = true, touch = false, motor = false, play = false)))
    }

    @Test fun playHidesUpdateCheckAndDriversOnly() {
        assertEquals(android - RowGate.UpdateCheck - RowGate.Drivers,
            shown(androidCaps(tv = false, touch = true, motor = true, play = true)))
    }

    @Test fun linuxShowsAlwaysAndUpdateCheckOnly() {
        assertEquals(setOf(RowGate.Always, RowGate.UpdateCheck),
            shown(linuxCaps(touchscreen = true, deviceMotor = true)))
    }

    @Test fun linuxVideoCapsGateVideoRows() {
        // Item 11 section 4: a GLideN64-only ARC (ES 3.1, slang check passed).
        val glide = linuxCaps(touchscreen = true, deviceMotor = false,
            video = com.joeysretro.joey64.video.VideoCaps(
                driverRows = false, vulkanRenderer = false, glPasses = true,
                slangPresets = true, texturePacks = false))
        assertEquals(setOf(RowGate.Always, RowGate.UpdateCheck, RowGate.GlPasses, RowGate.SlangPresets),
            shown(glide))
        // The same device with PanVK and a joey64-core: every video row but drivers.
        val vulkan = linuxCaps(touchscreen = true, deviceMotor = false,
            video = com.joeysretro.joey64.video.VideoCaps(
                driverRows = false, vulkanRenderer = true, glPasses = true,
                slangPresets = true, texturePacks = true))
        assertEquals(setOf(RowGate.Always, RowGate.UpdateCheck, RowGate.GlPasses,
            RowGate.SlangPresets, RowGate.VulkanRenderer, RowGate.RendererPick, RowGate.TexturePacks), shown(vulkan))
        // No Vulkan, but a core with Glide64: a renderer to pick, and none of parallel-RDP's rows.
        val two = glide.copy(video = glide.video.copy(glide64 = true))
        assertEquals(shown(glide) + RowGate.RendererPick + RowGate.AsyncShaders, shown(two))
    }

    @Test fun linuxDockedTurnShowsTurnRow() {
        assertEquals(setOf(RowGate.Always, RowGate.UpdateCheck, RowGate.Turn),
            shown(linuxCaps(touchscreen = false, deviceMotor = false, tv = true, screenTurn = true)))
    }
}
