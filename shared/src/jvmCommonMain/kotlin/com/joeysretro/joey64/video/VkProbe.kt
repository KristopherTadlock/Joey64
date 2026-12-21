package com.joeysretro.joey64.video

/**
 * The one parser for the host's Vulkan probe string (item 11 section 2),
 * merging MainActivity's VkGpu/parseGpu and PipelineWarmup's Probe/parse.
 * Format: "vendor|major.minor|storage|maxStorageBufferRange MB|name|driver"
 * (driver optional in older strings). storage: 16-bit and 8-bit storage
 * buffers (1 both, 0 not both, -1 not asked: before Vulkan 1.1).
 * parallel-RDP runs without them (the core's 32-bit fallback), so any
 * Vulkan 1.1 GPU that was asked can run it ([canParallel]).
 */
data class VkProbe(
    val vendor: Int,
    val major: Int,
    val minor: Int,
    val storage16: Int,
    val name: String,
    val driver: String = "",
    /** maxStorageBufferRange in MB (0: not known). */
    val storageRangeMb: Int = 0,
) {
    val vulkan11 get() = major > 1 || (major == 1 && minor >= 1)
    val canParallel get() = vulkan11 && storage16 >= 0
    val adreno get() = vendor == 0x5143
    val mali get() = vendor == 0x13B5
    override fun toString() = "$name (Vulkan $major.$minor)"

    companion object {
        fun parse(s: String?): VkProbe? {
            if (s.isNullOrEmpty()) return null
            val p = s.split('|', limit = 6).takeIf { it.size >= 5 } ?: return null
            val v = p[1].split('.').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return null
            return VkProbe(p[0].toIntOrNull() ?: return null, v[0], v[1],
                p[2].toIntOrNull() ?: -1, p[4], p.getOrNull(5).orEmpty(), p[3].toIntOrNull() ?: 0)
        }
    }
}

/**
 * The host's GL probe string (item 11 section 2): "renderer|version|extensions"
 * from a throwaway surfaceless context. Only Linux asks (a device with no
 * Vulkan device still needs its GPU family and whether the host's 310 es
 * passes can compile); Android never calls it.
 */
data class GlProbe(val renderer: String, val version: String, val extensions: List<String>) {
    /** ES major.minor from a version string like "OpenGL ES 3.1 Mesa 24.0" or "3.1". */
    val esMajor: Int get() = esVersion().first
    val esMinor: Int get() = esVersion().second
    private fun esVersion(): Pair<Int, Int> {
        val m = Regex("""(\d+)\.(\d+)""").find(version) ?: return 0 to 0
        return (m.groupValues[1].toIntOrNull() ?: 0) to (m.groupValues[2].toIntOrNull() ?: 0)
    }
    /** The host's colour/sharpening/Picture passes are `#version 310 es`. */
    val es31 get() = esMajor > 3 || (esMajor == 3 && esMinor >= 1)
    /** GLideN64's coverage path wants framebuffer fetch (logged; its fallback covers absence). */
    val framebufferFetch get() = extensions.any { it == "GL_EXT_shader_framebuffer_fetch" }

    companion object {
        fun parse(s: String?): GlProbe? {
            if (s.isNullOrEmpty()) return null
            val p = s.split('|', limit = 3)
            if (p.size < 2 || p[0].isBlank()) return null
            return GlProbe(p[0], p[1], p.getOrNull(2)?.split(' ')?.filter { it.isNotBlank() } ?: emptyList())
        }
    }
}
