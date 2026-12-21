package com.joeysretro.joey64.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 11 section 2: the one probe-string parser, every format the host has written. */
class VkProbeTest {
    @Test fun fullString() {
        val p = VkProbe.parse("5045|1.3|1|256|Mali-G610|Mesa PanVK, 24.0")!!
        assertEquals(5045, p.vendor)
        assertTrue(p.vulkan11)
        assertTrue(p.canParallel)
        assertTrue(p.mali)
        assertEquals(256, p.storageRangeMb)
        assertEquals("Mali-G610", p.name)
        assertEquals("Mesa PanVK, 24.0", p.driver)
    }

    @Test fun olderStringWithoutDriver() {
        val p = VkProbe.parse("20803|1.1|0|64|Adreno (TM) 650")!!
        assertTrue(p.adreno)
        assertEquals("", p.driver)
        assertTrue(p.canParallel) // storage 0: the core's fallback
    }

    @Test fun vulkan10NotAsked() {
        val p = VkProbe.parse("5045|1.0|-1|0|Mali-G52|")!!
        assertFalse(p.vulkan11)
        assertFalse(p.canParallel)
    }

    @Test fun garbageIsNull() {
        assertNull(VkProbe.parse(null))
        assertNull(VkProbe.parse(""))
        assertNull(VkProbe.parse("nope"))
        assertNull(VkProbe.parse("5045|1|1|64|Mali-G52"))
        assertNull(VkProbe.parse("x|1.1|1|64|Mali-G52"))
    }

    @Test fun glProbe() {
        val g = GlProbe.parse("Mali-G52 (Panfrost)|OpenGL ES 3.1 Mesa 24.0.1|" +
            "GL_EXT_shader_framebuffer_fetch GL_OES_texture_float")!!
        assertEquals("Mali-G52 (Panfrost)", g.renderer)
        assertTrue(g.es31)
        assertTrue(g.framebufferFetch)
        val g30 = GlProbe.parse("llvmpipe|OpenGL ES 3.0 Mesa|GL_EXT_x")!!
        assertFalse(g30.es31)
        assertFalse(g30.framebufferFetch)
        assertNull(GlProbe.parse(""))
        assertNull(GlProbe.parse("only-renderer"))
    }
}
