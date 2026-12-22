package com.joeysretro.joey64.game

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.NativeBridge
import com.joeysretro.joey64.host.GameHost
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.video.GameCrop
import com.joeysretro.joey64.video.Picture
import com.joeysretro.joey64.video.PictureImages
import com.joeysretro.joey64.video.PictureStore
import com.joeysretro.joey64.video.RaOverlay
import com.joeysretro.joey64.video.RaOverlayStore
import com.joeysretro.joey64.video.ShaderSetup
import com.joeysretro.joey64.video.Slang
import com.joeysretro.joey64.video.SlangStore
import com.joeysretro.joey64.video.VideoApply
import com.joeysretro.joey64.video.VideoKey
import com.joeysretro.joey64.video.VideoSettings
import java.io.File
import java.util.concurrent.Executor

/**
 * How a running game is shown: the rows of Settings › Video the host takes
 * at any time (shape, crop, colour, sharpening, shader, sides, overlay),
 * and the hotkeys that change them for this play. MainActivity's
 * applyVideoDisplay, applyPicture and applySlang with no platform type.
 * Session thread; images and preset copies are read on [io].
 */
class GamePicture(
    private val platform: JoeyPlatform,
    private val host: GameHost,
    private val io: Executor,
    private val post: (() -> Unit) -> Unit,
    /** The screen the game is on, as the player sees it: width, height. */
    private val screen: () -> Pair<Int, Int>,
    /** The play is over: an answer that comes later is dropped. */
    private val gone: () -> Boolean,
    /** What a matching RetroArch overlay is looked up by. */
    private val names: () -> List<String>,
) {
    var video = VideoSettings.DEFAULTS
    var parallel = false
    /** The shape a widescreen code asks for. */
    var shape: Pair<Int, Int>? = null
    var gameCode: String? = null
    /** parallel-RDP's Resolution in this play ("2x"); null on GLideN64. */
    var upscale: String? = null

    /** What the player is told; null while nothing can be shown. */
    internal var pops: GamePops? = null

    private var playShader: String? = null
    private var shaderOff = false
    private val imageKeys = arrayOfNulls<String>(2)
    @Volatile private var slangKey: String? = null
    private var raKey: String? = null
    private var raUse: Picture.RaUse? = null

    private val store get() = PictureStore(File(platform.dirs.files, "video"))

    fun applyDisplay() {
        val v = video
        val (aw, ah) = VideoApply.aspect(v, shape)
        host.setDisplay(aw, ah, v.on(VideoKey.Integer), v.on(VideoKey.Bfi))
        GameCrop.send(gameCode, v, host)
        host.setTrim(v.on(VideoKey.Trim))
        host.setColour(v.int(VideoKey.Brightness), v.int(VideoKey.Contrast), v.int(VideoKey.Saturation), v.int(VideoKey.Gamma))
        host.setSharpen(v.sharpenMode(parallel), v.int(VideoKey.SharpenStrength))
    }

    private fun autoSharp(v: VideoSettings): Boolean {
        val res = (if (parallel) upscale?.removeSuffix("x")?.toIntOrNull() else null) ?: v.int(VideoKey.Resolution)
        return Picture.autoSharp(res, screen().let { minOf(it.first, it.second) })
    }

    fun apply(video: VideoSettings = this.video) {
        val s = playShader?.let { VideoSettings(video.values + (VideoKey.Shader to it)) } ?: video
        val pictures = store
        val setup = if (shaderOff) ShaderSetup(emptyList()) else Picture.setup(s, pictures::preset, autoSharp(s))
        val n = Picture.native(s, setup, overlayFor(s))
        host.setLook(n.ids, n.params, n.scale, n.sides, n.colourBlind, n.overlay, n.placeX, n.placeY, n.placeW)
        handImage(0, n.sidesImage, pictures)
        handImage(1, n.overlayImage, pictures)
        applySlang(setup.slang, setup.slangParams)
        host.showAgain()
        JLog.i(TAG, "picture: ${setup.stack.size} shaders, scale ${setup.scale}, sides ${n.sides}, overlay ${n.overlay}%, colour-blind ${n.colourBlind}")
    }

    /** The Shader value in use, this play's Next shader included; null: switched off by its hotkey. */
    val shader: String? get() = if (shaderOff) null else playShader ?: video[VideoKey.Shader]

    /** The pause menu's Picture panel changed something: its pick replaces this play's Next shader and Shader on/off. */
    fun picked(v: VideoSettings) {
        playShader = null
        shaderOff = false
        apply(v)
    }

    /** Next shader (hotkey): Auto, None, the built-ins, then the presets, for this play. */
    fun nextShader() {
        val list = Picture.cycle(store.presets().map { it.name }, video[VideoKey.Shader])
        val now = playShader ?: video[VideoKey.Shader]
        playShader = list[(list.indexOf(now) + 1).mod(list.size)]
        shaderOff = false
        apply()
        JLog.i(TAG, "next shader hotkey: $playShader for this play")
        pops?.nextShader(Picture.valueLabel(platform.words, list[(list.indexOf(now) + 1).mod(list.size)]), (list.indexOf(now) + 1).mod(list.size), list.size)
    }

    /** Shader on/off (hotkey): no shader for this play, and back. */
    fun toggleShader() {
        shaderOff = !shaderOff
        apply()
        JLog.i(TAG, "shader hotkey: ${if (shaderOff) "off" else "on"} for this play")
        pops?.shaderSwitched(shader?.let { Picture.valueLabel(platform.words, it) })
    }

    /** A sides (0) or overlay (1) image to the host, read on [io] when it changed. */
    private fun handImage(slot: Int, what: String?, pictures: PictureStore) {
        val f = what?.takeIf { it != Picture.FRAME }?.let { if (it.startsWith("/")) File(it) else File(pictures.imagesDir, it) }
        val key = when { what == null -> null; f == null -> "frame"; else -> "${f.name}:${f.lastModified()}:${f.length()}" }
        if (key == imageKeys[slot]) return
        imageKeys[slot] = key
        if (key == null) { host.setLookImage(slot, null, 0, 0); return }
        val (a, b) = screen()
        val sw = maxOf(a, b, 1); val sh = minOf(a, b)
        io.execute {
            val img = try {
                if (f == null) PictureImages.frame(960, (960L * sh / sw).toInt().coerceAtLeast(1)) else PictureImages.load(platform.codec, f)
            } catch (e: Exception) { JLog.e(TAG, "picture: ${f?.name ?: "the frame"} can't be read: $e"); null }
            if (gone()) return@execute
            host.setLookImage(slot, img?.bytes, img?.w ?: 0, img?.h ?: 0)
            host.showAgain()
        }
    }

    /** The RetroArch overlay this game uses, or null (none, or its copy and hole are still worked out on [io]). */
    private fun overlayFor(s: VideoSettings): Picture.RaUse? {
        if (s[VideoKey.Sides] != "retroarch") { raKey = null; raUse = null; return null }
        val sel = s[VideoKey.SidesRa]
        val overlays = RaOverlayStore(platform)
        val value = when {
            RaOverlay.isOverlay(sel) -> sel
            RaOverlay.isMatch(sel) -> overlays.matchFor(names())
            else -> null
        } ?: run {
            if (raKey != NO_OVERLAY) pops?.noOverlay(Picture.SIDES_OTHER.firstOrNull { it.value == s[VideoKey.SidesRaOther] }?.label(platform.words))
            raKey = NO_OVERLAY; raUse = null
            return null
        }
        val (sw, sh) = screen()
        val portrait = sh > sw
        val place = overlays.place(value)
        val key = "$value|$portrait|$place"
        if (key == raKey) return raUse
        raKey = key; raUse = null
        io.execute {
            val err = overlays.ensure(value)
            val img = if (err == null) overlays.imageFile(value, portrait) else null
            val spot = place ?: img?.let { overlays.holeOf(it) }?.let { (hole, iw, ih) -> hole?.let { RaOverlay.placeIn(it, iw, ih, sw, sh) } }
            post {
                if (gone() || raKey != key) return@post
                if (img == null) { JLog.e(TAG, "RetroArch overlay ${RaOverlay.name(value)}: ${err ?: "its image isn't there"}"); if (err == null) overlays.fail(value, "its image isn't there"); pops?.overlayFailed(RaOverlay.name(value)); return@post }
                JLog.i(TAG, "RetroArch overlay ${RaOverlay.name(value)}: ${img.name}, game at ${spot ?: "the middle"}")
                raUse = Picture.RaUse(img.path, spot)
                apply()
            }
        }
        return null
    }

    /** Your own RetroArch preset to the host: its copy in files/video/slang/ first, then how it loaded. */
    private fun applySlang(value: String?, params: Map<String, Float>) {
        val ids = params.keys.toTypedArray()
        val values = FloatArray(ids.size) { params.getValue(ids[it]) }
        val key = value?.let { it + "|" + Slang.paramsString(params) }
        if (key == slangKey) return
        val newPreset = value != slangKey?.substringBefore('|')
        slangKey = key
        if (value == null) { host.setSlang(null, ids, values); return }
        val slang = SlangStore(platform)
        io.execute {
            val err = slang.ensure(value)
            val file = slang.localFile(value)
            post {
                if (gone() || slangKey != key) return@post
                if (err != null) { slangFailed(value, err); return@post }
                host.setSlang(file.path, ids, values)
                host.showAgain()
                if (newPreset) checkSlang(value, file.path)
            }
        }
    }

    /**
     * Waits for the host's word on [path] on its own thread: 2 minutes for the first answer (the chain is built at the
     * first frame shown, and a big preset compiles for long), then on for the play, as a chain may fail later.
     */
    private fun checkSlang(value: String, path: String) {
        fun mine() = !gone() && slangKey?.substringBefore('|') == value
        Thread({
            val end = System.nanoTime() / 1_000_000L + 120_000
            var ok = false
            while (mine()) {
                val seen = host.hostEvent(NativeBridge.EVENT_SLANG)
                val st = host.slangStatus().split('\n', limit = 3)
                if (st.size >= 2 && st[1] == path) {
                    if (st[0] == "error" && st.size >= 3) { post { if (mine()) slangFailed(value, st[2]) }; return@Thread }
                    if (st[0] == "ok" && !ok) { ok = true; post { if (mine()) SlangStore(platform).loaded(value) } }
                }
                val left = if (ok) 60_000L else end - System.nanoTime() / 1_000_000L
                if (left <= 0) { JLog.i(TAG, "RetroArch preset $value: no answer from the host in 2 minutes"); return@Thread }
                host.waitHostEvent(NativeBridge.EVENT_SLANG, seen + 1, left.toInt())
            }
        }, "joey64-slang").apply { isDaemon = true; start() }
    }

    private fun slangFailed(value: String, message: String) {
        JLog.e(TAG, "RetroArch preset $value didn't load: $message")
        SlangStore(platform).fail(value, message)
        pops?.shaderFailed(Slang.name(value), Slang.plainError(platform.words, message))
    }

    private companion object {
        const val TAG = "Joey64Video"
        const val NO_OVERLAY = "none"
    }
}
