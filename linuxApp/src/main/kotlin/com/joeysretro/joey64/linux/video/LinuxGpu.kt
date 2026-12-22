package com.joeysretro.joey64.linux.video

import com.joeysretro.joey64.CoreFeatures
import com.joeysretro.joey64.GpuRules
import com.joeysretro.joey64.GpuSwitches
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.NativeBridge
import com.joeysretro.joey64.host.HostLibrary
import com.joeysretro.joey64.linux.shell.Sdl
import com.joeysretro.joey64.platform.AppDirs
import com.joeysretro.joey64.platform.KeyValueStore
import com.joeysretro.joey64.video.GlProbe
import com.joeysretro.joey64.video.ResNote
import com.joeysretro.joey64.video.ScreenModes
import com.joeysretro.joey64.video.VideoKey
import com.joeysretro.joey64.video.VkProbe
import java.io.File

/**
 * Item 11 sections 1-4 on Linux: probe the GPU once per process (Vulkan,
 * then GL only when there is no Vulkan device), turn it into the renderer
 * Auto picks and the switches table, and keep the `device` prefs Settings
 * reads (`renderer`, `auto_renderer`, `gpu_family`, `caps_vulkan`,
 * `caps_gl31`, `slang_gl`) as Android keeps them. Never writes `driver`,
 * `driver_first`, `speed_note` or `driver_failed` (D6: no driver chain,
 * trial or speed check on Linux).
 */
object LinuxGpu {
    private const val TAG = "Joey64Video"

    /** One process's probe answers. [vkSurface] is item 3's display answer. */
    class Probe(
        val vk: VkProbe?,
        val gl: GlProbe?,
        val vkSurface: Boolean,
        val family: GpuRules.Family,
        val core: CoreFeatures,
        val corePath: String?,
        val librashaderLoads: Boolean,
        /** Vulkan was tried with this driver and no game showed a picture on it ([vulkanFailed]). */
        val vkFailed: Boolean = false,
    ) {
        val auto: GpuRules.Pick<String> get() = GpuRules.Linux.renderer(vk, vkSurface, family, vkFailed)
        val vulkanRenderer: Boolean get() = auto.value == "parallel"
    }

    @Volatile private var cached: Probe? = null
    @Volatile private var hostReady = false

    /** The bundled core (item 14: lib/core in the tarball; JOEY64_CORE overrides for dev). */
    fun coreFile(dirs: AppDirs): File? {
        System.getenv("JOEY64_CORE")?.takeIf { it.isNotEmpty() }?.let { return File(it) }
        val names = listOf("mupen64plus_next_libretro.so", "joey64_libretro.so",
            "libjoey64_libretro.so", "libjoey64_libretro_android.so",
            "libmupen64plus_next_libretro_android.so")
        // lib/core beside lib/native, then the native folder itself (proof dists).
        val folders = listOfNotNull(dirs.nativeLibs.parentFile?.let { File(it, "core") },
            dirs.nativeLibs)
        return folders.flatMap { dir -> names.map { File(dir, it) } }
            .firstOrNull { it.isFile }
    }

    /**
     * Load the host library by path (item 2) and hand it librashader's full
     * path (section 7), once. False when this dist has no host library
     * (the proof dist): probes then answer "no Vulkan, no GL" and every
     * gated row hides, which is the honest picture for that build.
     */
    @Synchronized
    fun ensureHost(dirs: AppDirs): Boolean {
        if (hostReady) return true
        val lib = File(dirs.nativeLibs, "libjoey64host.so")
        if (!lib.isFile) {
            JLog.w(TAG, "no host library at $lib: video probe skipped (proof dist?)")
            return false
        }
        return try {
            HostLibrary.loader = { System.load(lib.absolutePath) }
            HostLibrary.load()
            val libra = File(dirs.nativeLibs, "liblibrashader_capi.so")
            if (libra.isFile) NativeBridge.setLibrashaderPath(libra.absolutePath)
            hostReady = true
            true
        } catch (e: Throwable) {
            JLog.w(TAG, "host library didn't load: $e")
            false
        }
    }

    /**
     * Probe once (game mode before the core loads; the launcher before the
     * first game, section 4) and write the device prefs. [vkSurface] comes
     * from the shell when SDL is up; null asks Sdl (false when it isn't).
     */
    @Synchronized
    fun probe(dirs: AppDirs, device: KeyValueStore, vkSurface: Boolean? = null): Probe {
        cached?.let { return it }
        val surface = vkSurface ?: runCatching { Sdl.vulkanSurface() }.getOrDefault(false)
        var vk: VkProbe? = null
        var gl: GlProbe? = null
        var libraLoads = false
        if (ensureHost(dirs)) {
            vk = VkProbe.parse(runCatching { NativeBridge.probeVulkan(false) }.getOrDefault(""))
            if (vk == null || !surface || !vk.canParallel || failed(device, vk)) {
                gl = GlProbe.parse(runCatching { NativeBridge.probeGl() }.getOrDefault(""))
                if (gl != null) JLog.i(TAG, "GL_RENDERER ${gl.renderer}, GL ES ${gl.esMajor}.${gl.esMinor}" +
                    ", framebuffer fetch ${if (gl.framebufferFetch) "yes" else "no"}")
                else JLog.w(TAG, "probeGl gave nothing: GL family and ES version unknown")
            }
            libraLoads = runCatching { NativeBridge.slangAvailable() }.getOrDefault(false)
        }
        val family = GpuRules.family(vk?.vendor ?: 0, vk?.name ?: gl?.renderer ?: "", null)
        val core = coreFile(dirs)
        val features = core?.let { CoreFeatures.read(it, File(dirs.files, "core-features.json")) }
            ?: CoreFeatures.NONE
        val probe = Probe(vk, gl, surface, family, features, core?.absolutePath, libraLoads, failed(device, vk))
        val auto = probe.auto
        JLog.i(TAG, "gpu: ${vk?.let { "${it.name} Vulkan ${it.major}.${it.minor} driver ${it.driver} rangeMB ${it.storageRangeMb}" }
            ?: gl?.renderer ?: "unknown"}, family ${GpuRules.familyKey(family)}, vkSurface $surface: ${auto.rule}")
        device.edit()
            .putString("auto_renderer", auto.value)
            .putString("gpu_family", GpuRules.familyKey(family))
            .putBoolean("caps_vulkan", probe.vulkanRenderer)
            .putBoolean("caps_gl31", probe.vulkanRenderer || gl?.es31 == true)
            .apply()
        cached = probe
        return probe
    }

    // ---- a Vulkan driver that doesn't do ---------------------------------------------------------------------
    //
    // vk_failed names the driver no game could show a picture with; vk_try the one a game is starting on now, which only
    // stays when the process went down with it. Either way the next start is GLideN64's, until the driver is another.

    private fun driverKey(vk: VkProbe) = "${vk.name}|${vk.major}.${vk.minor}|${vk.driver}"

    private fun failed(device: KeyValueStore, vk: VkProbe?): Boolean {
        val key = driverKey(vk ?: return false)
        if (device.getString("vk_try", null) == key) {
            JLog.w(TAG, "the last game on $key ended before its first picture: GLideN64 from here on")
            device.edit().putString("vk_failed", key).remove("vk_try").commit()
        }
        return device.getString("vk_failed", null) == key
    }

    /** A game starts on Vulkan. Written at once: what comes next may take the process with it. */
    fun vulkanTried(device: KeyValueStore) { cached?.vk?.let { device.edit().putString("vk_try", driverKey(it)).commit() } }

    /** It showed a picture, or ended in good order. */
    fun vulkanWorks(device: KeyValueStore) { device.edit().remove("vk_try").apply() }

    fun vulkanFailed(device: KeyValueStore) {
        cached?.vk?.let { device.edit().putString("vk_failed", driverKey(it)).remove("vk_try").commit() }
    }

    /** The probe if this process already ran it (no GPU API touched). */
    fun cachedProbe(): Probe? = cached

    /**
     * The renderer a game starts with (section 1): Auto, the per-game rule,
     * then a Settings pick. Writes `renderer`/`auto_renderer` as Android's
     * game screen does; [settingsPick] is VideoKey.Renderer ("auto" = none).
     */
    fun resolveRenderer(dirs: AppDirs, device: KeyValueStore, settingsPick: String?,
                        md5: String?, vkSurface: Boolean? = null): GpuRules.Pick<String> {
        val probe = probe(dirs, device, vkSurface)
        val pick = GpuRules.Linux.resolve(probe.vk, probe.vkSurface, probe.family,
            settingsPick?.takeIf { it != "auto" && it.isNotEmpty() }, md5, probe.vkFailed)
        JLog.i(TAG, "renderer: ${pick.value} (${pick.rule})")
        device.edit().putString("renderer", pick.value)
            .putString("auto_renderer", probe.auto.value).apply()
        return pick
    }

    /**
     * The GPU switches for a game/warm-up (section 1): Linux's table (no
     * Android board name, so no pace-lead/fast-pace rows) with joey64-data's
     * per-family switches applied from the kept copy, as on Android.
     */
    fun settings(dirs: AppDirs, probe: Probe, upscale: Int): List<GpuRules.Setting> {
        val cpuinfo = try { File("/proc/cpuinfo").readText() } catch (_: Exception) { null }
        return GpuSwitches.apply(
            GpuRules.Linux.settings(probe.family, cpuinfo, VideoKey.refreshRate, upscale),
            GpuSwitches.cached(dirs.files), probe.family)
    }

    /** ResNote's family key, from the same probe (section 2). */
    fun rememberFamily(platform: com.joeysretro.joey64.launcher.host.JoeyPlatform) {
        val probe = probe(platform.dirs, platform.kv("device"))
        ResNote.remember(platform, GpuRules.familyKey(probe.family))
    }

    /**
     * Display modes at launcher/game start (section 11): read item 3's mode
     * list, set VideoKey's refresh answers, and in game mode ask for
     * [ScreenModes.topMode] when it differs. A one-mode panel is left alone.
     */
    fun updateDisplayModes(gameMode: Boolean): ScreenModes.Summary? {
        val flat = runCatching { Sdl.displayModes() }.getOrNull() ?: return null
        val modes = flat.toList().chunked(3).filter { it.size == 3 && it[0] > 0 }
            .map { ScreenModes.Mode(it[0], it[1], it[2].toFloat()) }
        if (modes.isEmpty()) return null
        val size = runCatching { Sdl.drawableSize() }.getOrNull()
        val hz = runCatching { Sdl.refreshHz() }.getOrDefault(0)
        val current = modes.firstOrNull { size != null && it.w == size[0] && it.h == size[1] && it.hz.toInt() == hz }
            ?: modes.firstOrNull { size != null && it.w == size[0] && it.h == size[1] }
            ?: modes.first()
        val summary = ScreenModes.update(modes, current, fastest = modes.maxOf { it.hz })
        JLog.i(TAG, "display: ${modes.size} mode(s), current ${current.w}x${current.h}@${current.hz}, " +
            "game rate ${summary.refreshHz} Hz, highRefresh ${summary.highRefresh}, bfiModes ${summary.bfiModes}")
        if (gameMode) {
            val devHz = System.getenv("N64_REFRESH")?.toFloatOrNull()
            val top = ScreenModes.topMode(modes, current, devHz)
            if (top != null && top != current) {
                val ok = runCatching { Sdl.setDisplayMode(top.w, top.h, top.hz.toInt()) }.getOrDefault(false)
                JLog.i(TAG, "display: asked for top mode ${top.w}x${top.h}@${top.hz}: ${if (ok) "set" else "refused, staying"}")
                if (ok) ScreenModes.update(modes, top, fastest = modes.maxOf { it.hz })
            }
        }
        return summary
    }

    /**
     * librashader's GL-runtime first-use check (section 7): compile a
     * two-pass stock preset into a 64x64 target through the preview path
     * and record `slang_gl` ok/error in the device prefs. Returns the
     * recorded answer (true passed, false failed, null couldn't check:
     * no librashader or no host). Only the first use per device runs it.
     */
    @Synchronized
    fun slangGlCheck(dirs: AppDirs, device: KeyValueStore): Boolean? {
        device.getString("slang_gl", null)?.let { return it == "ok" }
        if (!ensureHost(dirs)) return null
        if (!runCatching { NativeBridge.slangAvailable() }.getOrDefault(false)) return null
        val dir = File(dirs.cache, "slang-check").apply { mkdirs() }
        val shader = File(dir, "stock.slang")
        shader.writeText(STOCK_SLANG)
        val preset = File(dir, "stock.slangp")
        preset.writeText("shaders = 2\nshader0 = stock.slang\nshader1 = stock.slang\n")
        val err = arrayOfNulls<String>(1)
        var ok = false
        // On a thread of its own: the preview leaves its thread with no GL context, and here that
        // would be the shell's, whose library screen then stayed black for the whole first run.
        kotlin.concurrent.thread(name = "slang-check") {
            ok = runCatching {
                NativeBridge.slangPreview(preset.absolutePath, emptyArray(), FloatArray(0),
                    IntArray(64 * 64) { 0xFF808080.toInt() }, 64, 64, 64, 64, err)
            }.getOrNull() != null
            runCatching { NativeBridge.slangPreviewClose() }
        }.join()
        device.edit().putString("slang_gl", if (ok) "ok" else "error: ${err[0] ?: "preview failed"}").apply()
        JLog.i(TAG, "librashader GL check: ${if (ok) "ok" else "failed (${err[0]})"}")
        return ok
    }

    /** RetroArch's stock passthrough shader, two passes of it (section 7's check preset). */
    private val STOCK_SLANG = """
        #version 450

        layout(push_constant) uniform Push
        {
            mat4 MVP;
        } params;

        #pragma stage vertex
        layout(location = 0) in vec4 Position;
        layout(location = 1) in vec2 TexCoord;
        layout(location = 0) out vec2 vTexCoord;

        void main()
        {
            gl_Position = params.MVP * Position;
            vTexCoord = TexCoord;
        }

        #pragma stage fragment
        layout(location = 0) in vec2 vTexCoord;
        layout(location = 0) out vec4 FragColor;
        layout(set = 0, binding = 2) uniform sampler2D Source;

        void main()
        {
            FragColor = texture(Source, vTexCoord);
        }
    """.trimIndent() + "\n"
}
