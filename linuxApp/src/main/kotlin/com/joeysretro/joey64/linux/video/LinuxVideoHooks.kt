package com.joeysretro.joey64.linux.video

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.ports.TexConversion
import com.joeysretro.joey64.launcher.ports.VideoHooks
import com.joeysretro.joey64.video.ScreenTurn
import com.joeysretro.joey64.video.StoreFiles
import com.joeysretro.joey64.video.TexConvStatus
import com.joeysretro.joey64.video.TexPending
import com.joeysretro.joey64.video.TexResult
import com.joeysretro.joey64.video.VideoKey
import com.joeysretro.joey64.video.VideoStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import java.io.File

/**
 * Item 11's Linux ports: the launcher's video hooks and texture-pack
 * conversion, replacing the named stand-ins. Helpers are spawned where
 * Android calls TexConvert.kick / PipelineWarmup.kick (Joey64 opens, a
 * folder is added, the Video tab opens, the library import step), gated
 * by VideoCaps/CoreFeatures, and stopped before every game.
 */
class LinuxVideoHooks(private val platform: () -> JoeyPlatform) : VideoHooks {
    override val gameRunning: Boolean get() = com.joeysretro.joey64.linux.LinuxShell.gameRunning

    override fun onLauncherStart() {
        val p = platform()
        LinuxGpu.updateDisplayModes(gameMode = false)
        // Probe once before the first game (section 4) and kick helpers.
        Thread({
            LinuxVideoCaps.caps(p.dirs, p.kv("device"))
            kickTex(p)
            kickWarm(p)
        }, "j64-video-start").apply { isDaemon = true; start() }
    }

    override fun onLauncherResume() {
        val p = platform()
        LinuxGpu.updateDisplayModes(gameMode = false)
        Thread({ kickTex(p); kickWarm(p) }, "j64-video-resume")
            .apply { isDaemon = true; start() }
    }

    /**
     * Library rotation (item 11 section 12, item 13 section 10): Which way
     * Landscape/Portrait is itself; Auto (and the library following the
     * device) reads the IIO accelerometer where present, else Landscape.
     * An external display never turns. Main applies this at shell start.
     */
    override fun libraryOrientation(): Int {
        val display = com.joeysretro.joey64.linux.system.LinuxSystem.display
        if (display.external || !display.canTurn) return 0
        val p = platform()
        val store = VideoStore(File(p.dirs.files, "video"), preservePlatformOwned = true)
        return when (ScreenTurn.library(store.all())) {
            ScreenTurn.Turn.PORTRAIT -> ScreenTurn.PORTRAIT_DEGREES
            ScreenTurn.Turn.LANDSCAPE -> 0
            ScreenTurn.Turn.FREE, ScreenTurn.Turn.UNSPECIFIED ->
                if (com.joeysretro.joey64.linux.system.IioAccelerometer().portrait())
                    ScreenTurn.PORTRAIT_DEGREES else 0
        }
    }

    override fun applyLibraryTurn() {
        // The shell's display geometry is decided at start (item 13 open
        // question 4's rule for displays); a Which-way change applies at
        // the next launcher start.
        JLog.i(TAG, "library turn: ${libraryOrientation()} degrees at next launcher start")
    }

    /** The library import step's warm-up kick (blocks: called off the main thread). */
    override fun warmPipelines(headerKeys: List<String?>, md5s: List<String>?) {
        kickWarm(platform())
    }

    override fun refreshGpuData() {
        // Item 12 section 4: switches.json from joey64-data, as on
        // Android; drivers/order.json is never fetched on Linux.
        com.joeysretro.joey64.GpuSwitches.refresh(
            com.joeysretro.joey64.linux.LinuxOnline.env())
    }

    companion object {
        private const val TAG = "Joey64Video"

        /**
         * Start --texconv when a pack waits, packs can convert here and none is running. With nothing to do the helper
         * was a whole JVM for three seconds, each time the Video tab opened (RG ARC-D, 2026-12-28). Any thread but the
         * one that draws.
         */
        fun kickTex(p: JoeyPlatform) {
            val caps = LinuxVideoCaps.caps(p.dirs, p.kv("device"))
            if (!caps.texturePacks) return
            if (HelperProcess.lockHeld(TexConvMain.lockFile(p.dirs.files))) return
            if (TexPending.pending(p).isEmpty()) return // as Android's TexConvert.kick
            HelperProcess.spawn("--texconv", heapMb = 96)
        }

        /** Start --warm when it can run here, isn't done, and none is running. */
        fun kickWarm(p: JoeyPlatform) {
            val caps = LinuxVideoCaps.caps(p.dirs, p.kv("device"))
            val probe = LinuxGpu.probe(p.dirs, p.kv("device"))
            if (!caps.vulkanRenderer || !probe.core.warmup) return
            val video = VideoStore(File(p.dirs.files, "video"), preservePlatformOwned = true).forGame(null)
            if (com.joeysretro.joey64.video.VideoChoices.isGl(video[VideoKey.Renderer])) return
            if (probe.trial?.avoids(picked = video[VideoKey.Renderer] == "parallel") == true) return
            if (HelperProcess.lockHeld(WarmMain.lockFile(p.dirs.files))) return
            if (p is com.joeysretro.joey64.linux.LinuxJoeyPlatform && WarmMain.done(p.dirs.files, p, probe)) return
            HelperProcess.spawn("--warm", heapMb = 128)
        }

        /** Before game mode (sections 8-9): no helper beside a game. */
        fun stopHelpersForGame(files: File) {
            TexConvMain.stopForGame(files)
            WarmMain.stopForGame(files)
        }
    }
}

/** Linux's TexConversion port: status/results files, helper kicks. */
class LinuxTexConversion(private val platform: () -> JoeyPlatform) : TexConversion {
    private val statusFlow = MutableStateFlow<TexConvStatus?>(null)
    override val status: StateFlow<TexConvStatus?> = statusFlow
    private val resultsFlow = MutableStateFlow<List<TexResult>>(emptyList())
    override val results: StateFlow<List<TexResult>> = resultsFlow

    override fun refresh() {
        val files = platform().dirs.files
        statusFlow.value = StoreFiles.readJson(File(files, "video/texpacks/status.json"))
            ?.let { try { TexConvStatus.of(it) } catch (_: Exception) { null } }
        resultsFlow.value = readResults(files)
    }

    override fun kick() {
        Thread({ LinuxVideoHooks.kickTex(platform()); refresh() }, "j64-tex-kick")
            .apply { isDaemon = true; start() }
    }

    override fun stopFor(packId: String) {
        // The runner notices a removed pack within a second (hold) and
        // stops that pack; nothing else to signal on Linux.
        refresh()
    }

    override fun resultShown(id: String) {
        val files = platform().dirs.files
        val file = TexConvMain.resultsFile(files)
        val kept = readResults(files).filter { it.id != id }
        try {
            if (kept.isEmpty()) file.delete()
            else {
                val arr = JSONArray()
                for (r in kept) arr.put(org.json.JSONObject()
                    .put("id", r.id).put("kind", r.kind)
                    .put("need", r.need).put("free", r.free).put("title", r.title))
                val part = File(file.parentFile, file.name + ".part")
                part.writeText(arr.toString())
                if (!part.renameTo(file)) { file.delete(); part.renameTo(file) }
            }
        } catch (_: Exception) {}
        resultsFlow.value = kept
    }

    companion object {
        fun readResults(files: File): List<TexResult> = try {
            val file = TexConvMain.resultsFile(files)
            if (!file.isFile) emptyList()
            else {
                val arr = JSONArray(file.readText())
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    TexResult(o.optString("id"), o.optString("kind"),
                        o.optLong("need"), o.optLong("free"),
                        o.optString("title").ifEmpty { o.optString("id") })
                }.filter { it.id.isNotEmpty() }
            }
        } catch (_: Exception) { emptyList() }
    }
}
