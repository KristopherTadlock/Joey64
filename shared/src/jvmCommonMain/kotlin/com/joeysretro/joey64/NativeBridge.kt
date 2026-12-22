package com.joeysretro.joey64

/**
 * JNI surface of libjoey64host.so. All calls are cheap; the emulator runs on its own native thread.
 * Shared by Android and Linux (design 02 section 8, open question 2 default): same package, same
 * object name, one declaration list binding the same Java_* symbols on both platforms. Android
 * calls [setSurface], Linux calls [setSurfaceHandle]; the other is not exported there.
 */
object NativeBridge : com.joeysretro.joey64.host.GameHost {
    init { com.joeysretro.joey64.host.HostLibrary.load() }

    /** The session log file every native log line is also written to (LogFiles); null closes it. */
    override external fun openLog(path: String?)

    /** One line from the Kotlin side into logcat and the session log (JLog). */
    override external fun log(prio: Int, tag: String, msg: String)

    /** dlopen the core and call retro_init. corePath = absolute path of the core .so. */
    override external fun loadCore(corePath: String, systemDir: String, saveDir: String): Boolean

    /**
     * An uncaught Java exception is about to end the process: write the game's save RAM if it changed since the last
     * write (the host's crash flush; a fatal native signal does the same itself). Nothing when no game is loaded.
     */
    override external fun crashFlush()

    /**
     * Load a ROM. Must be called after setSurface (Android) or setSurfaceHandle (Linux) so the HW context exists. saveName: the ROM's file
     * name without extension, as RetroArch names saves; empty = name the save by the ROM's hash.
     */
    override external fun loadGame(romPath: String, saveName: String, rg353p: Boolean): Boolean

    /**
     * Before loadGame: the cartridge to start with a 64DD disk (a romPath ending .ndd/.d64), "" for the disk alone.
     * F-Zero X Expansion Kit needs F-Zero X (Japan); other disks boot the 64DD IPL with no cartridge.
     */
    override external fun setDdCart(path: String)

    /**
     * Before loadGame: a 64DD disk's RetroAchievements hash, the MD5 of the whole disk file as dumped (rc_hash_n64 hashes
     * an .ndd unswapped), "" for a cartridge. Used for a disk on its own (a disk with a cartridge keeps the cartridge's hash,
     * as RetroAchievements keys the F-Zero X Expansion Kit subset); without it such a disk never loaded its set (report 1423).
     */
    override external fun setDiskHash(md5: String)

    /**
     * Before loadGame: each player's (port 1-4) Transfer Pak Game Boy game and save (files the core opens itself), ""
     * for none; four of each. The host starts the cartridge through the core's Transfer Pak subsystem and gives every
     * port its own pair (core tpak-ports: N64_TPAK_ROM_<n> / N64_TPAK_RAM_<n>, README work order (44)).
     */
    override external fun setTransferPak(gbRoms: Array<String>, gbSaves: Array<String>)

    /** Before loadGame: true = Vulkan (parallel-RDP/RSP), false = GLES3 (GLideN64). */
    override external fun setRenderer(vulkan: Boolean)

    /** Before loadGame: load a custom Vulkan driver (Turnip, malisx2) via libadrenotools. Dirs end with '/'; empty libName = none. */
    override external fun setVulkanDriver(driverDir: String, libName: String, hookDir: String, tmpDir: String)

    /**
     * Before loadGame: the first Vulkan GPU of the system driver (custom = false) or of the driver
     * given to setVulkanDriver, as "vendorID|apiMajor.minor|deviceName"; "" if none is usable.
     * A custom driver that fails here is skipped and the system driver used.
     */
    override external fun probeVulkan(custom: Boolean): String

    /** Pipeline warm-up (video/PipelineWarmup, in the :warm process): "<rc>|<what>", rc 0 built, 1 already there, < 0 failed. */
    /** The warm-up's progress while [warmPipelines] runs: built | queued shl 32, -1 when the core doesn't say. */
    override external fun warmProgress(): Long
    /** Asks the running warm-up to stop early and save what it built; false when the core can't. */
    override external fun warmStop(): Boolean
    override external fun warmPipelines(corePath: String, folder: String, list: String?, scale: Int, helpers: Int, force: Boolean): String

    /** After a loadGame on GL (no Vulkan): "GL_RENDERER|GL_VERSION" as the GL context read them; "" if none was made. */
    override external fun glInfo(): String

    /** Item 11 section 2: "renderer|version|extensions" from a throwaway surfaceless context. Linux only,
     *  and only when there is no Vulkan device; Android never calls it (the host returns ""). */
    override external fun probeGl(): String

    /** Item 11 section 7: librashader's full path (Linux init); Android never calls it. */
    external fun setLibrashaderPath(path: String)

    /** Item 12 section 2: the unlock sound on Linux, mixed into the SDL audio after the game
     *  samples (a short-lived device for the launcher preview). Android uses MediaPlayer and
     *  never calls these. False when the file doesn't decode. */
    external fun playEffect(path: String, gain: Float): Boolean
    external fun stopEffect()
    /** Whether [path] decodes (WAV/Ogg Vorbis/MP3/FLAC): the own-sound import's check. */
    external fun canPlayEffect(path: String): Boolean

    /** Sharp display: whole-number nearest prescale, then linear to the screen. Any time. */
    override external fun setSharp(on: Boolean)

    /** Settings › Video: the picture's shape W:H (0:0 = stretch), integer scaling, black frame insertion. Before the surface. */
    override external fun setDisplay(aspW: Int, aspH: Int, integer: Boolean, bfi: Boolean)

    /** Touch controls in portrait: the picture's top in per mille of the screen's height (-1: centred, as without them). Any time. */
    override external fun setPortraitTop(perMille: Int)
    /** Fill the camera cutout Off: the cutout's safe insets (px of a refW x refH window) the picture keeps out of; zeros for none. */
    override external fun setSafeArea(l: Int, t: Int, r: Int, b: Int, refW: Int, refH: Int)

    /** A panel down the right over the paused game: per mille of the window's width it covers (0 none); showAgain shows it. */
    override external fun setPanelRight(perMille: Int)

    /** Android's compositor deadline in microseconds (video/PaceDeadline; 0 not known), for the dev switch N64_PACE_DEADLINE=1. */
    override external fun setPaceDeadline(us: Int)

    /** Settings › Video › Crop edges: lines of the N64's 240 off every edge (0 off); the next present shows it. */
    /** Crop edges: tenths of a line of 240 off every edge (GameCrop.tenthsOf); clears [setCropEdges]'s, keeps [setZoom]'s. */
    override external fun setCrop(tenths: Int)
    /** Crop edges › Zoom: the picture this many percent bigger, only what runs off the screen cut; 100 off (display_opts.h zoomCut). */
    override external fun setZoom(percent: Int)
    /** A game's own crop for each edge (video/GameCrop.kt EDGES): tenths of a line of 240; all 0 leaves [setCrop]'s. */
    override external fun setCropEdges(left: Int, top: Int, right: Int, bottom: Int)

    /** Crop edges › Trim the game's border: on cuts off the black a game leaves around its own picture; the next present shows it. */
    override external fun setTrim(on: Boolean)
    /** The game's measured border for the whole play ([com.joeysretro.joey64.video.GameTrim]), ten thousandths; [on] false: none measured. */
    override external fun setTrimFixed(left: Int, top: Int, right: Int, bottom: Int, on: Boolean)

    /** The game's own border as the core last reported it: left, top, right, bottom in ten thousandths (all 0: none). */
    override external fun viTrim(): IntArray?

    /** Settings › Video › Colour: brightness, contrast, saturation in percent (-50..50), gamma in tenths (5..20). Any time. */
    override external fun setColour(brightness: Int, contrast: Int, saturation: Int, gamma: Int)

    /** Settings › Video › Sharpening: 0 off, 1 CAS, 2 FSR, 3 SGSR; strength in percent. Any time. */
    override external fun setSharpen(mode: Int, strength: Int)

    /**
     * Settings › Video's Shader, Sides of the picture, Overlay and Colour's colour-blind help (look.glsl):
     * [ids] up to four shaders in order (0 none, 1 sharp pixels, 2 smooth, 3 CRT light, 4 CRT heavy,
     * 5 LCD grid, 6 NTSC composite), [params] 8 settings (0..255) per shader; scale 0 Auto, 1 the game's
     * size, 2 2x, 3 3x, 4 the screen's; sides 0 none, 1 blurred game, 2 Joey64 frame, 3 your image;
     * colourBlind 0 off, 1 red-, 2 green-, 3 blue-weak; overlay opacity in percent (0 off); place in
     * tenths of a percent of the window (placeW 0 = centred). Any time.
     */
    override external fun setLook(ids: IntArray, params: IntArray, scale: Int, sides: Int, colourBlind: Int, overlay: Int,
                         placeX: Int, placeY: Int, placeW: Int)

    /** Paused: draws the last picture again with the display settings as they are now (the in-game Picture panel). */
    override external fun showAgain()

    /**
     * Where an [imgW] x [imgH] picture goes in a [winW] x [winH] window with the display settings now: x, y, w, h, then
     * the pixels that come off its left, top, right and bottom (the game's border [trim], saved with the picture, and
     * Crop edges). Any time.
     */
    override external fun pictureRect(winW: Int, winH: Int, imgW: Int, imgH: Int, trim: IntArray?): IntArray

    /** The sides (slot 0) or overlay (slot 1) image as RGBA8, top row first; null clears it. Any time. */
    override external fun setLookImage(slot: Int, rgba: ByteArray?, w: Int, h: Int)

    /**
     * Your own RetroArch preset (video/Slang.kt): the .slangp the game draws with (null: none) and the settings
     * changed from the preset's own ([names] with [values]). Colour goes before it, Sides and Overlay after;
     * Sharpening is off. Any time.
     */
    override external fun setSlang(path: String?, names: Array<String>, values: FloatArray)

    /** How the newest preset loaded: "ok\n<path>", "error\n<path>\n<message>", or "" before it was tried. */
    override external fun slangStatus(): String

    /** False when librashader isn't in this build (its .so is built separately, devtools/build-librashader.sh). */
    override external fun slangAvailable(): Boolean

    /** A preset's settings, six strings each: name, description, the preset's value, minimum, maximum, step. {"!", message} on failure. */
    override external fun slangParams(path: String): Array<String>

    /** The preset drawn on [argb] (w x h) at outW x outH, on a context of its own; null with err[0] the message. */
    override external fun slangPreview(path: String, names: Array<String>, values: FloatArray, argb: IntArray, w: Int, h: Int,
                              outW: Int, outH: Int, err: Array<String?>): IntArray?

    /** Frees the previews' context (the popups closed). */
    override external fun slangPreviewClose()

    /** Android: the game Surface (or null). Declared Any? so shared code needs no Android type; JNI short names carry no parameter types. */
    external fun setSurface(surface: Any?)
    /** Linux: a HostWindow handle from the shell (item 3), or 0 to detach. The host takes the handle's reference. */
    external fun setSurfaceHandle(handle: Long)
    /** The surface set by setSurface changed size (e.g. once the system bars are hidden). */
    override external fun surfaceResized(w: Int, h: Int)
    override external fun start()
    override external fun pause(paused: Boolean)
    /** Frame advance: while paused, the game runs one more frame (without sound) and stays paused. */
    override external fun stepFrame()
    /**
     * Stops the game. False when the core was stuck in a frame and didn't stop within 3 s (Thor 2026-11-13): it was
     * left behind and this process can't start a game again.
     */
    override external fun stop(): Boolean
    /** How long the core has been in its current frame, 0 between frames: seconds means it's stuck. */
    override external fun coreStuckMs(): Long
    /** parallel-RDP's pipeline compiles: running now in the low 16 bits, finished so far above them; -1 on an older core. */
    override external fun coreCompiling(): Long
    /** parallel-RDP's Preparing graphics wait: done (bits 0-15), total (16-31), state (32-39: 0 none, 1 waiting, 2 compiling); -1 on an older core. */
    override external fun corePrepare(): Long
    /** Stops that wait: the game starts and the rest builds while it runs. */
    override external fun corePrepareSkip()
    /** Vulkan: failed swapchain creates in a row, 0 once one is made (and on GLES). The run loop tries every 250 ms. */
    override external fun swapchainFails(): Int
    /** The last loadGame failed because Vulkan gave no device (not the game's fault); Linux plays on GLideN64 then. */
    external fun vulkanFailed(): Boolean
    /** Times the game turned the Voice Recognition Unit's microphone on this play (vru.cpp). */
    override external fun vruMicAsks(): Int

    /** Times opening the capture device failed this play (item 13: no microphone). */
    override external fun vruMicFailed(): Int

    /** Hottest thermal zone in Celsius (item 13 section 6; NaN on Android/unknown). */
    override external fun thermalHottestC(): Double

    /** Thermal status on AThermal's scale (item 13 section 6), -1 unknown. */
    override external fun thermalStatus(): Int

    /** Before loadGame: override a core option (M3's profile DB will call this). */
    override external fun setOption(key: String, value: String)

    /** Core options for the running game (Game settings from the pause menu): the emulation thread takes them between frames, a paused game on resume. */
    override external fun setOptionsLive(keys: Array<String>, values: Array<String>)

    /** Before loadGame: GameShark code ("ADDRESS VALUE" pairs, any separator), applied at load. */
    override external fun addCheat(code: String)

    /** Before loadGame: the codes Hardcore keeps (the widescreen code, 2026-11-16); they go in [addCheat] too, for Casual. */
    override external fun setHardcoreCodes(codes: Array<String>)
    /** Every cheat at once, one per string (its codes joined): a running game takes them between frames, a paused one on resume. */
    override external fun setCheats(codes: Array<String>)
    /** The GameShark cartridge's button down or up (its codes run only while it's down); between frames. */
    override external fun setGameShark(down: Boolean)

    /** Debug: write RDRAM (as the core stores it) to path after the current frame. */
    override external fun dumpRam(path: String)

    /** Emulated frames since start (wraps); the FPS counter samples it. */
    override external fun framesRun(): Int
    /**
     * The core shut down, so no frames come: 0 it didn't, 1 it couldn't start the game (a damaged disk or disk save),
     * 2 it couldn't load the 64DD IPL BIOS (none for the disk's region), 3 netplay lost its connection to the room,
     * and a netplay join that failed before the game started (the game is never played alone): 4 the room can't be
     * reached (or isn't a Joey64 room), 5 the room turned the player down (taken or full), 6 this ROM isn't the host's; 7 the GPU stopped answering mid-game (VkContext::lost, code audit 3, M12); 9 as 2, for a development disk (it needs IPL_DEV.n64 or IPL.n64).
     */
    override external fun coreShutDown(): Int
    /** Bytes of save RAM the last write couldn't put on disk (a full disk, or another write error); 0 once one is written. */
    override external fun saveRamFailed(): Long
    /**
     * Netplay (Play together's extras, or dev env N64_NETPLAY / N64_NETPLAY_SERVE): [in a room 1/0, hosting it 1/0,
     * players joined (bit per player, the host only), status (bit 0 de-synced, bits 1-4 player 1-4 left), the paused
     * player 1-4 or 0, the player this game waits for 1-4 or 0, this game's own player 1-4 (0 = not in a room),
     * the room's input delay in frames now (0 = not known yet; with N64_NETPLAY_SERVE=port:players:auto it moves
     * between 2 and 12 as the connection needs)].
     */
    override external fun netplayInfo(): IntArray
    /**
     * The room's players, "1|AYN Thor|18;2|Odin 3|24" (player number; name, from env N64_NETPLAY_NAME or the device
     * model; that player's own ping to the room in ms, smoothed, the host's ~0). Once a second; "" until the first list.
     * This game's own player number is netplayInfo()[6].
     */
    override external fun netplayPlayers(): String
    /**
     * The hosted room's port on the router (UPnP), "<state> <ip:port>": state 0 off, 1 looking, 2 open (players
     * outside join at ip:port), 3 no UPnP router answered, 4 the router refused, 5 opened but the router is behind
     * another NAT (players outside still can't reach it). The address is empty until 2 or 5.
     */
    override external fun netplayOutside(): String
    /**
     * Play together's room screen: opens [port] (TCP and UDP) on the router by UPnP before the game, read back through
     * [netplayOutside]; the game's room server on the same port keeps that mapping. [netplayUpnpClose] removes it.
     */
    override external fun netplayUpnpOpen(port: Int)
    override external fun netplayUpnpClose()
    /** New frames presented since start (wraps): what the game drew, without repeats. */
    override external fun framesDrawn(): Int
    /** The game's native frame rate (NTSC ~60, PAL 50), for the speed percentage. */
    override external fun contentFps(): Double
    /** The newest frame times in ms (each frame's work, without waits), oldest first, into [out]; returns how many. */
    override external fun frameTimes(out: FloatArray): Int
    /** Auto's speed check: [0] the work of every frame not fast-forwarded (ms), [1] how many, since the game loaded. */
    override external fun workTotals(out: DoubleArray)
    /**
     * Send reports: the run's numbers since the game loaded into [out] (14 or more); returns how many.
     * 0 audio underruns, 1 poll->display ms mean (-1 none, OpenGL), 2 its max (0-2 from the 11th second on, past the boot), 3 highest thermal status
     * (-1 unknown), 4 highest headroom (-1 unknown), 5 Thermal fallback slowdowns, 6 parallel-RDP sync 1/0,
     * 7 CPU core interpreter 1 / dynarec 0, 8 ms from loading to the first frame (-1 none yet), 9 frames timed,
     * 10 95th and 11 99th percentile frame time in whole ms (-1 none), 12 frames over 33 ms,
     * 13 average GPU draw ms per frame in the last stats window (-1 unavailable),
     * 14 raw audio underruns (process total), 15 longest frame over 33 ms since this call last ran (0 if none).
     */
    override external fun sessionStats(out: DoubleArray): Int

    /** Which players' Rumble Pak motors are on: bit p for player p+1. */
    override external fun rumble(): Int

    /** Blocks until the motors on ([rumble]'s bits) are no longer [wasMask], or [timeoutMs] passes; returns them. */
    override external fun waitRumble(wasMask: Int, timeoutMs: Int): Int

    /** HostEvents kinds (host_events.h): the host counts each; the app waits for a count instead of polling. */
    const val EVENT_SLANG = 0
    const val EVENT_UPNP = 1
    const val EVENT_ROOM_SERVER = 2
    const val EVENT_FRAME = 3
    /** How many of [kind] so far. */
    override external fun hostEvent(kind: Int): Long
    /** Blocks (off the main thread) until [kind]'s count reaches [until], [timeoutMs] at most; the count then. */
    override external fun waitHostEvent(kind: Int, until: Long, timeoutMs: Int): Long

    /**
     * The core's save state (its own data, before RetroArch's wrapping: StateFiles), taken between
     * frames, also while paused. Null if the game isn't running or it took over [timeoutMs].
     */
    override external fun saveState(timeoutMs: Int): ByteArray?

    /**
     * The achievements' progress taken with this thread's last [saveState] (RetroArch's ACHV block),
     * once; null with no achievement set loaded.
     */
    override external fun stateProgress(): ByteArray?

    /**
     * A Voice Recognition Unit game's word list taken with this thread's last [saveState] (Joey64's "VRU " block in the
     * state file), once; null when the game has sent none (every other game).
     */
    override external fun stateVru(): ByteArray?

    /**
     * The last frame the core drew, between frames (also while paused): 8 bytes of width and height
     * (little-endian u32), then top-down RGBA8 rows (Screenshots). Null if there's none yet.
     */
    override external fun captureFrame(timeoutMs: Int): ByteArray?

    /** The console's reset button (pause menu, Reset), between frames, also while paused. */
    override external fun resetGame(timeoutMs: Int): Boolean

    /**
     * Puts a state taken by [saveState] (or unwrapped from a RetroArch state) back, between frames,
     * with the achievements' progress saved with it ([achv]; null: they start over) and a VRU game's word list
     * ([vru]; null: the list stays as it is).
     * Right after [start] it waits until the core can take it (about half a second of boot).
     */
    override external fun loadState(data: ByteArray, achv: ByteArray?, vru: ByteArray?, timeoutMs: Int): Boolean

    /** Fast-forward: no vsync, capped at 4x; its sound follows setAudio (muted by default). */
    override external fun setFastForward(on: Boolean)

    /** Fast-forward's speed in percent of normal (100 to 400; the thermal cap still applies). Any thread. */
    override external fun setFastForwardSpeed(percent: Int)

    /** Slow motion (approved 2026-11-08): percent of full speed (10-99), 0 = off. Its sound follows setAudio's
     *  fast-forward sound, slower and lower. Fast-forward wins while both are on. Any thread. */
    override external fun setSlowMotion(percent: Int)

    /** Rewind recording: on, a moment every [every] frames, at most [maxMoments] kept. A change starts it over;
     *  applied on the emulation thread before its next frame. Any thread. */
    override external fun setRewind(on: Boolean, every: Int, maxMoments: Int)

    /** The rewind hotkey held (goes back while held, the game goes on from there when let go). Any thread. */
    override external fun setRewinding(held: Boolean)

    /** [moments that can still be gone back to, most kept, frames gone back since the press, 1 at the oldest]. */
    override external fun rewindInfo(): IntArray

    /** Settings › Audio: volume 0-100, mute, mono, fast-forward sound (0 mute, 1 quieter, 2 full) apply at once;
     *  latency (0 auto, 1 low, 2 safe) when the audio stream opens, so call it before loadGame. Any thread. */
    override external fun setAudio(volume: Int, mute: Boolean, mono: Boolean, ffSound: Int, latency: Int)

    /** RETRO_DEVICE_ID_JOYPAD_* bitmask for N64 [port] 0..3 (Controls, `PlayerInput.buttons`). */
    override external fun setButtons(port: Int, mask: Int)

    /**
     * Controls extras' macro on [port]: step i holds RetroPad bits [masks] and the N64 stick ([sx], [sy], libretro
     * range, 0 = the player's own stick) for [frames] polls; [repeat] plays it again until [stopMacro]. Any thread.
     */
    override external fun playMacro(port: Int, masks: IntArray, sx: IntArray, sy: IntArray, frames: IntArray, repeat: Boolean)

    /** Stops [port]'s macro: [now] at once, else a repeating one after its pass. */
    override external fun stopMacro(port: Int, now: Boolean)

    /** Turbo (approved mockup 2026-11-08): [port]'s RetroPad bits in [mask] repeat while held, [perSecond] presses a second. Any thread. */
    override external fun setTurbo(port: Int, mask: Int, perSecond: Int)

    /** The Turbo hotkey: every player's turbo off for this play, or on again. Any thread. */
    override external fun setTurboOn(on: Boolean)

    /** Takes back [port]'s presses in [mask] (a closing lid's touch, LidTouch): a sub-frame tap isn't held for the game. Any thread. */
    override external fun forgetTaps(port: Int, mask: Int)

    /** Debug ENV broadcast: "KEY=value,KEY2=" dev switches the game thread sets between frames (dev_env.h). Any thread. */
    override external fun setDevEnv(kvs: String)

    /** Analog sticks in libretro range -32768..32767 for [port]. index 0 = left, 1 = right (C-buttons). */
    override external fun setAnalog(port: Int, index: Int, x: Int, y: Int)

    /** Ports with a controller plugged in, a bit per port (player 1 always): at [loadGame], or between frames while a game runs. */
    override external fun setPortsPresent(mask: Int)
}
