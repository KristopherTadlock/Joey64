package com.joeysretro.joey64.host

/**
 * Item 9 section 2: the native host as a shared interface, so the game
 * session and every shared caller take a [GameHost] and host tests run
 * against a fake. [com.joeysretro.joey64.NativeBridge] is the one
 * implementation; its declarations keep their names and signatures, so
 * every JNI symbol resolves unchanged on Android and Linux and no file in
 * app/src/main/cpp changes for this.
 *
 * The surface hand-off stays off the interface: Android passes its
 * android.view.Surface to NativeBridge.setSurface, Linux passes item 3's
 * window handle to NativeBridge.setSurfaceHandle.
 */
interface GameHost {
    fun openLog(path: String?)
    fun log(prio: Int, tag: String, msg: String)
    fun loadCore(corePath: String, systemDir: String, saveDir: String): Boolean
    fun crashFlush()
    fun loadGame(romPath: String, saveName: String, rg353p: Boolean): Boolean
    fun setDdCart(path: String)
    fun setDiskHash(md5: String)
    fun setTransferPak(gbRoms: Array<String>, gbSaves: Array<String>)
    fun setRenderer(vulkan: Boolean)
    fun setVulkanDriver(driverDir: String, libName: String, hookDir: String, tmpDir: String)
    fun probeVulkan(custom: Boolean): String
    fun warmProgress(): Long
    fun warmStop(): Boolean
    fun warmPipelines(corePath: String, folder: String, list: String?, scale: Int, helpers: Int, force: Boolean): String
    fun glInfo(): String
    /** Item 11 section 2: "renderer|version|extensions" from a surfaceless context (Linux; Android never calls it). */
    fun probeGl(): String = ""
    fun setSharp(on: Boolean)
    fun setDisplay(aspW: Int, aspH: Int, integer: Boolean, bfi: Boolean)
    fun setPortraitTop(perMille: Int)
    fun setSafeArea(l: Int, t: Int, r: Int, b: Int, refW: Int, refH: Int)
    fun setPanelRight(perMille: Int)
    fun setPaceDeadline(us: Int)
    fun setCrop(tenths: Int)
    fun setZoom(percent: Int)
    fun setCropEdges(left: Int, top: Int, right: Int, bottom: Int)
    fun setTrim(on: Boolean)
    fun setTrimFixed(left: Int, top: Int, right: Int, bottom: Int, on: Boolean)
    fun viTrim(): IntArray?
    fun setColour(brightness: Int, contrast: Int, saturation: Int, gamma: Int)
    fun setSharpen(mode: Int, strength: Int)
    fun setLook(ids: IntArray, params: IntArray, scale: Int, sides: Int, colourBlind: Int, overlay: Int, placeX: Int, placeY: Int, placeW: Int)
    fun showAgain()
    fun pictureRect(winW: Int, winH: Int, imgW: Int, imgH: Int, trim: IntArray?): IntArray
    fun setLookImage(slot: Int, rgba: ByteArray?, w: Int, h: Int)
    fun setSlang(path: String?, names: Array<String>, values: FloatArray)
    fun slangStatus(): String
    fun slangAvailable(): Boolean
    fun slangParams(path: String): Array<String>
    fun slangPreview(path: String, names: Array<String>, values: FloatArray, argb: IntArray, w: Int, h: Int, outW: Int, outH: Int, err: Array<String?>): IntArray?
    fun slangPreviewClose()
    fun surfaceResized(w: Int, h: Int)
    fun start()
    fun pause(paused: Boolean)
    fun stepFrame()
    fun stop(): Boolean
    fun coreStuckMs(): Long
    fun coreCompiling(): Long
    fun corePrepare(): Long
    fun corePrepareSkip()
    fun swapchainFails(): Int
    fun vruMicAsks(): Int
    /** Item 13: capture-device open failures (Linux's "No microphone" pop-up). */
    fun vruMicFailed(): Int = 0
    /** Item 13 section 6: hottest thermal zone in Celsius (Linux; NaN unknown/Android). */
    fun thermalHottestC(): Double = Double.NaN
    /** Thermal status on AThermal's scale, -1 unknown. */
    fun thermalStatus(): Int = -1
    fun setOption(key: String, value: String)
    fun setOptionsLive(keys: Array<String>, values: Array<String>)
    fun addCheat(code: String)
    fun setHardcoreCodes(codes: Array<String>)
    fun setCheats(codes: Array<String>)
    fun setGameShark(down: Boolean)
    fun dumpRam(path: String)
    fun framesRun(): Int
    fun coreShutDown(): Int
    fun saveRamFailed(): Long
    fun netplayInfo(): IntArray
    fun netplayPlayers(): String
    fun netplayOutside(): String
    fun netplayUpnpOpen(port: Int)
    fun netplayUpnpClose()
    fun framesDrawn(): Int
    fun contentFps(): Double
    fun frameTimes(out: FloatArray): Int
    fun workTotals(out: DoubleArray)
    fun sessionStats(out: DoubleArray): Int
    fun rumble(): Int
    fun waitRumble(wasMask: Int, timeoutMs: Int): Int
    fun hostEvent(kind: Int): Long
    fun waitHostEvent(kind: Int, until: Long, timeoutMs: Int): Long
    fun saveState(timeoutMs: Int): ByteArray?
    fun stateProgress(): ByteArray?
    fun stateVru(): ByteArray?
    fun captureFrame(timeoutMs: Int): ByteArray?
    fun resetGame(timeoutMs: Int): Boolean
    fun loadState(data: ByteArray, achv: ByteArray?, vru: ByteArray?, timeoutMs: Int): Boolean
    fun setFastForward(on: Boolean)
    fun setFastForwardSpeed(percent: Int)
    fun setSlowMotion(percent: Int)
    fun setRewind(on: Boolean, every: Int, maxMoments: Int)
    fun setRewinding(held: Boolean)
    fun rewindInfo(): IntArray
    fun setAudio(volume: Int, mute: Boolean, mono: Boolean, ffSound: Int, latency: Int)
    fun setButtons(port: Int, mask: Int)
    fun playMacro(port: Int, masks: IntArray, sx: IntArray, sy: IntArray, frames: IntArray, repeat: Boolean)
    fun stopMacro(port: Int, now: Boolean)
    fun setTurbo(port: Int, mask: Int, perSecond: Int)
    fun setTurboOn(on: Boolean)
    fun forgetTaps(port: Int, mask: Int)
    fun setDevEnv(kvs: String)
    fun setAnalog(port: Int, index: Int, x: Int, y: Int)
    fun setPortsPresent(mask: Int)
}

/**
 * How the host library is loaded (item 9 section 2, port design seam 7).
 * Android keeps the default; :linuxApp sets [loader] to System.load of
 * item 2's path before the session starts, after env phase 1 (section 5).
 * NativeBridge's init calls [load], so the loader must be set before any
 * code touches NativeBridge.
 */
object HostLibrary {
    var loader: () -> Unit = { System.loadLibrary("joey64host") }
    private var loaded = false

    @Synchronized
    fun load() {
        if (loaded) return
        loader()
        loaded = true
    }
}
