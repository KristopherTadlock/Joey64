package com.joeysretro.joey64.linux.probe

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ScalingTierTest {
    private val gib = 1024L * 1024 * 1024

    @Test fun arcSConstrainedArcDStandardWithOrWithoutVulkan() {
        for (vk in listOf(false, true)) {
            assertEquals(Tier.CONSTRAINED,
                ScalingTier.choose(gib, 3, 1, vulkanDisplay = vk).tier)
            assertEquals(Tier.STANDARD,
                ScalingTier.choose(2 * gib, 3, 1, vulkanDisplay = vk).tier)
        }
    }

    @Test fun roomyNeedsMemoryAndVulkanOrPanel() {
        assertEquals(Tier.ROOMY, ScalingTier.choose(8 * gib, 3, 1, vulkanDisplay = true).tier)
        assertEquals(Tier.ROOMY, ScalingTier.choose(4 * gib, 3, 1,
            panelWidth = 1920, panelHeight = 1080).tier)
        assertEquals(Tier.STANDARD, ScalingTier.choose(8 * gib, 3, 1,
            panelWidth = 1280, panelHeight = 720).tier)
    }

    @Test fun glesBelow31WithoutVulkanIsConstrained() {
        assertEquals(Tier.CONSTRAINED, ScalingTier.choose(2 * gib, 3, 0).tier)
        assertEquals(Tier.STANDARD, ScalingTier.choose(2 * gib, 3, 0, vulkanDisplay = true).tier)
        // Unknown GLES does not demote.
        assertEquals(Tier.STANDARD, ScalingTier.choose(2 * gib, 0, 0).tier)
    }

    @Test fun reasonsAreListed() {
        val c = ScalingTier.choose(gib, 3, 1)
        assertTrue(c.reasons.any { it.contains("MemTotal") })
    }

    @get:Rule val tmp = TemporaryFolder()

    @Test fun linuxJsonAndEnvOverride() {
        val config = tmp.newFolder("config")
        File(config, "linux.json").writeText("""{"tier":"roomy"}""")
        assertEquals(Tier.ROOMY, ScalingTier.override(emptyMap(), config))
        assertEquals(Tier.CONSTRAINED,
            ScalingTier.override(mapOf("JOEY64_TIER" to "constrained"), config))
        File(config, "linux.json").writeText("""{"tier":null}""")
        assertNull(ScalingTier.override(emptyMap(), config))
        File(config, "linux.json").writeText("not json")
        assertNull(ScalingTier.override(emptyMap(), config))
        assertEquals(Tier.ROOMY,
            ScalingTier.choose(gib, override = Tier.ROOMY).tier)
    }

    @Test fun heapTierFromMemoryAlone() {
        assertEquals(Tier.CONSTRAINED, ScalingTier.heapTier(gib))
        assertEquals(Tier.STANDARD, ScalingTier.heapTier(2 * gib))
        assertEquals(Tier.ROOMY, ScalingTier.heapTier(8 * gib))
        assertEquals(Tier.STANDARD, ScalingTier.heapTier(0))
    }
}

class CapabilityProbeTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun meminfo(totalKb: Long, availKb: Long): File =
        tmp.newFile("meminfo-${totalKb}").apply {
            writeText("MemTotal: $totalKb kB\nMemAvailable: $availKb kB\n")
        }

    @Test fun reportFromFixturesAndJsonRoundTrip() {
        val report = CapabilityProbe.collect(
            configDir = tmp.newFolder("config"),
            dataDir = tmp.newFolder("data"),
            cacheDir = tmp.newFolder("cache"),
            native = NativeFacts.parse("drivers=kmsdrm,offscreen;vulkanLoader=0;sdl=2.30.0"),
            sdlDriver = "kmsdrm",
            glesMajor = 3, glesMinor = 1, glRenderer = "Mali-G52",
            panelWidth = 854, panelHeight = 480,
            meminfo = meminfo(2 * 1024 * 1024, 1024 * 1024),
            inputDir = tmp.newFolder("input"),
            env = emptyMap(),
        )
        assertTrue(report.kmsdrmCompiled)
        assertFalse(report.vulkanLoader)
        assertEquals(Tier.STANDARD, report.tier.tier)
        assertNull(report.fatal)
        assertTrue(report.writable.values.all { it })
        assertTrue(report.notes.any { it.contains("no Vulkan loader") })
        val back = CapabilityReport.fromJson(JSONObject(report.toJson().toString()))
        assertEquals(report.sdlDrivers, back.sdlDrivers)
        assertEquals(report.memTotalBytes, back.memTotalBytes)
        assertEquals(report.tier.tier, back.tier.tier)
        assertEquals(report.writable, back.writable)
        assertTrue(report.logLines().any { it.contains("tier=standard") })
    }

    @Test fun vulkanPresentWithoutDisplayIsNotedNotFatal() {
        val report = CapabilityProbe.collect(
            configDir = tmp.newFolder("c2"), dataDir = tmp.newFolder("d2"),
            cacheDir = tmp.newFolder("k2"),
            native = NativeFacts.parse("drivers=kmsdrm;vulkanLoader=1;sdl=2.30.0"),
            vulkanDevice = "Mali-G52", vulkanDisplay = false, sdlVulkan = false,
            meminfo = meminfo(1024 * 1024, 512 * 1024),
            inputDir = tmp.root, env = emptyMap(),
        )
        assertEquals(Tier.CONSTRAINED, report.tier.tier)
        assertNull(report.fatal)
        assertTrue(report.notes.any { it.contains("VK_KHR_display") })
    }

    @Test fun unwritableCacheIsFatal() {
        val cache = tmp.newFolder("ro-cache")
        cache.setWritable(false)
        try {
            val report = CapabilityProbe.collect(
                configDir = tmp.newFolder("c3"), dataDir = tmp.newFolder("d3"),
                cacheDir = cache, meminfo = meminfo(2 * 1024 * 1024, 1024),
                inputDir = tmp.root, env = emptyMap(),
            )
            if (report.writable["cache"] == false) // root writes anyway
                assertTrue(report.fatal!!.contains("cache"))
        } finally {
            cache.setWritable(true)
        }
    }

    @Test fun displayErrorIsFatal() {
        val report = CapabilityReport(displayError = "another program is using the display")
        assertEquals("another program is using the display", report.fatal)
    }

    @Test fun nativeFactsParse() {
        val f = NativeFacts.parse("drivers=kmsdrm,x11;vulkanLoader=1;sdl=2.26.2")
        assertEquals(listOf("kmsdrm", "x11"), f.drivers)
        assertTrue(f.vulkanLoader)
        assertEquals("2.26.2", f.sdlVersion)
        assertEquals(NativeFacts(), NativeFacts.parse(null))
        assertEquals(NativeFacts(), NativeFacts.parse(""))
    }
}
