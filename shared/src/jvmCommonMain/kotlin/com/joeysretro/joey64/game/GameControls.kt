package com.joeysretro.joey64.game

import com.joeysretro.joey64.controls.ControlsSet
import com.joeysretro.joey64.controls.ControlsStore
import com.joeysretro.joey64.controls.DeviceChoice
import com.joeysretro.joey64.controls.FastForwardMode
import com.joeysretro.joey64.controls.HotkeyAction
import com.joeysretro.joey64.controls.Hotkeys
import com.joeysretro.joey64.controls.Macro
import com.joeysretro.joey64.controls.PadInfo
import com.joeysretro.joey64.controls.PadProfiles
import com.joeysretro.joey64.controls.PadRules
import com.joeysretro.joey64.controls.Pak
import com.joeysretro.joey64.controls.PakDb
import com.joeysretro.joey64.controls.PlayerInput
import com.joeysretro.joey64.controls.RumbleRouter
import com.joeysretro.joey64.controls.SlowMode
import com.joeysretro.joey64.controls.Vibrators
import com.joeysretro.joey64.controls.turboMask
import com.joeysretro.joey64.host.GameHost
import com.joeysretro.joey64.platform.BundledAssets
import com.joeysretro.joey64.platform.KeyValueStore
import com.joeysretro.joey64.platform.PadAxis
import com.joeysretro.joey64.platform.PadKey
import com.joeysretro.joey64.platform.PadKeyEvent
import com.joeysretro.joey64.platform.PadMotionEvent

/**
 * The controls of a running game, moved out of MainActivity's rules with no
 * platform type: which controller plays as which player, each player's
 * buttons, stick, triggers and paks, the hotkeys, turbo, macros and rumble.
 * The shell feeds it [PadKeyEvent]s and [PadMotionEvent]s; it feeds the
 * [host]. Everything here runs on the session thread.
 *
 * Two things MainActivity does with a card have no card here yet: a
 * controller Joey64 has not seen takes the first free player (MainActivity
 * with "Don't ask"), and a controller that goes lets its buttons go while
 * the game runs on. Both are the in-game UI's to change.
 */
class GameControls(
    private val host: GameHost,
    private val store: ControlsStore,
    private val rules: PadRules,
    /** A connected device by its id; null for one that isn't announced. */
    private val padById: (Int) -> PadInfo?,
    private val pads: () -> List<PadInfo>,
    /** The `sticks` store: each pad's stick reach. */
    private val stickPrefs: KeyValueStore,
    private val ticker: Ticker,
    private val play: Play,
    vibrators: Vibrators? = null,
    private val hardcore: () -> Boolean = { com.joeysretro.joey64.achievements.RaHardcore.on() },
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val log: (String) -> Unit = {},
) {
    /** The play around the controls: what a hotkey asks for that isn't the controls' own. */
    interface Play {
        /** The game runs in this session (a hotkey before that is nobody's). */
        fun inGame(): Boolean
        fun quitting(): Boolean
        /** The game screen is shown (not asleep or in the background). */
        fun shown(): Boolean = true
        fun menuOpen(): Boolean = false
        fun openMenu()
        /** Save, load, slots, undo, screenshot, reset, quit, mute, resolution, shaders, stats, achievements. */
        fun hotkey(action: HotkeyAction)
        /** The volume, [step] percent louder or quieter. */
        fun volume(step: Int)
        /** A hotkey Hardcore keeps off was pressed. */
        fun refused(action: HotkeyAction) {}
    }

    var controls: ControlsSet = ControlsSet.defaults()
        private set
    var hotkeys: Hotkeys = Hotkeys()
        private set

    private var saveName = ""
    private val players = Array(4) { PlayerInput(controls.players[it]) }
    /** Device id to player (-1: no player has it). */
    private val playerOfDevice = HashMap<Int, Int>()
    private val stickCals = HashMap<Int, PadProfiles.StickCal>()
    private var lastPad = 0
    var portsPresent = 1
        private set

    /** Per input device: bit 1 its left trigger's axis has moved, bit 2 its right one's (its key copies are then left out). */
    private val analogTriggers = HashMap<Int, Int>()
    private val triggerDepth = FloatArray(2)

    // ---- start -------------------------------------------------------------------------------------------

    /** The controls for this start, given to the core before it loads the game (MainActivity.applyControls). */
    fun begin(saveName: String, md5: String?, assets: BundledAssets, options: CoreOptions, tv: Boolean = false) {
        this.saveName = saveName
        if (!store.hasAll()) store.saveAll(rules.firstSet(tv))
        // Players saved without buttons (a file with only some settings) get this device's own first-run buttons.
        else if (!store.fillButtonsFrom(rules.firstSet(tv)))
            rules.fixStickless(store.all())?.let { store.saveAll(it); log("controls: this device has no sticks, moved to the stickless setup") }
        rules.fixToggleFaceOnce(store, log)
        controls = store.forGame(saveName.ifEmpty { null })
        hotkeys = store.hotkeys()
        input.hotkeys = hotkeys
        applyRewind()
        for (i in 0..3) players[i].setup = controls.players[i]
        turboOn = true
        applyTurbo()
        dpadSwapped = false
        for (p in players) p.dpadSwapped = false
        playerOfDevice.clear()
        portsPresent = 1
        for (i in 1..3) if (controls.players[i].plugged) portsPresent = portsPresent or (1 shl i)
        host.setPortsPresent(portsPresent)
        options.set("mupen64plus-alt-map", "True")
        options.set("mupen64plus-astick-deadzone", "0") // PlayerInput applies the player's own
        // Stick feel's Range and octagon gate reach past 80: the core maps 32767 to 120 (PlayerInput.toRetroStick).
        options.set("mupen64plus-astick-sensitivity", "150")
        for (i in 0..3) options.set("mupen64plus-pak${i + 1}", pakFor(i, md5, assets))
        log("controls: " + controls.players.mapIndexed { i, p ->
            "P${i + 1} ${deviceLabel(p.device)}" + if (p.plugged) " (${p.pak.name})" else ""
        }.joinToString(", ") + if (saveName.isNotEmpty() && store.game(saveName) != null) ", the game's own" else "")
    }

    private fun pakFor(i: Int, md5: String?, assets: BundledAssets): String {
        val picked = controls.players[i].pak
        // The Bio Sensor (Tetris 64) takes the pak slot on Auto: no Rumble or Controller Pak there.
        if (PakDb.bioSensor(i, picked, md5)) { log("P${i + 1}: Auto pak for this game: the Bio Sensor"); return "bio" }
        val pak = PakDb.resolve(picked, PakDb.load(assets), PakDb.loadTransferAuto(assets), PakDb.loadControllerOnly(assets), md5)
        if (picked == Pak.Rumble && pak == Pak.Controller)
            log("P${i + 1}: Rumble Pak picked, this game knows only the Controller Pak: Controller Pak")
        return pak.core!!
    }

    private fun deviceLabel(d: DeviceChoice) = when (d) {
        DeviceChoice.BuiltIn -> "built in"; DeviceChoice.None -> "none"; is DeviceChoice.Pad -> d.name
    }

    // ---- controllers and players ---------------------------------------------------------------------------

    /** The player [id] plays as, or -1. A controller seen for the first time may be given a free player. */
    fun playerFor(id: Int): Int {
        playerOfDevice[id]?.let { return it }
        val dev = padById(id)
        // Keyboards play as player 1.
        if (dev == null || !rules.isPad(dev)) return 0
        var p = controls.players.indexOfFirst { it.device is DeviceChoice.Pad && rules.matches(it.device, dev) }
        val builtIn = rules.isBuiltIn(dev)
        // This device's own controls play only as the player set to Built-in controls: with none, they play as no one.
        if (p < 0) p = if (builtIn) controls.players.indexOfFirst { it.device == DeviceChoice.BuiltIn } else claimFreePlayer(dev)
        playerOfDevice[id] = p
        if (!builtIn) store.markPadSeen(dev.identity)
        val ids = "%04x:%04x".format(dev.vendor, dev.product)
        log("controls: ${dev.name} ($ids) is " + if (p >= 0) "player ${p + 1}"
            else "no player's" + if (builtIn) " (no player has Built-in controls)" else "")
        return p
    }

    /**
     * A controller no player has: with no built-in pad here, it plays as the built-in player; else, the first time
     * Joey64 sees it, the first player with None gets it, Auto mapped, saved to All games so it stays theirs. One seen
     * before whose player was set to None stays unused.
     */
    private fun claimFreePlayer(dev: PadInfo): Int {
        val builtInPlayer = controls.players.indexOfFirst { it.device == DeviceChoice.BuiltIn }
        if (builtInPlayer >= 0 && rules.builtIn() == null && playerOfDevice.values.none { it == builtInPlayer }) return builtInPlayer
        if (store.padSeen(dev.identity)) return -1
        val free = controls.players.indexOfFirst { it.device == DeviceChoice.None }
        if (free < 0) return -1
        val choice = rules.choiceFor(dev)
        val all = store.all()
        val setup = rules.autoSetup(dev, choice, keep = all.players[free])
        store.saveAll(all.with(free, setup))
        val own = saveName.isNotEmpty() && store.game(saveName) != null
        controls = controls.with(free, if (own) controls.players[free].copy(device = choice) else setup)
        players[free].setup = controls.players[free]
        applyTurbo()
        if (portsPresent and (1 shl free) == 0) {
            portsPresent = portsPresent or (1 shl free)
            host.setPortsPresent(portsPresent)
        }
        log("controls: new controller ${dev.name} given to player ${free + 1}")
        return free
    }

    /** A device went. The player it drove lets go of everything, unless another of theirs is still here. */
    fun padGone(id: Int) {
        input.padGone(id)
        analogTriggers.remove(id)
        stickCals.remove(id)?.save(stickPrefs)
        if (lastPad == id && input.hotkeyHeld) input.buttonLost()
        val p = playerOfDevice.remove(id) ?: return
        if (p < 0 || playerOfDevice.values.any { it == p }) return
        players[p].release()
        push(p)
        log("controls: player ${p + 1}'s controller went")
    }

    /** Switches the rumble and stick calibration to the pad that sent the last input. */
    private fun usePad(id: Int): PadProfiles.StickCal {
        lastPad = id
        return stickCals.getOrPut(id) {
            val dev = padById(id)
            val profile = PadProfiles.profile(dev)
            log("pad: ${dev?.name} (%04x:%04x), profile ${profile.name}".format(dev?.vendor ?: 0, dev?.product ?: 0))
            PadProfiles.StickCal(dev?.identity ?: "unknown", profile.stickReach, stickPrefs)
        }
    }

    // ---- input ---------------------------------------------------------------------------------------------

    /** A key of any device. True when a hotkey, a macro or a player took it. */
    fun key(raw: PadKeyEvent): Boolean {
        val code = rules.faceKey(padById(raw.device), raw.code)
        if (input.key(if (code == raw.code) raw else raw.copy(code = code))) return true
        val p = playerFor(raw.device)
        if (PadKey.isGamepadButton(code) || p >= 0) usePad(raw.device)
        if (p < 0 || !players[p].uses(code)) return false
        // A trigger whose axis has moved on this pad gives the game its axis only (past Stick feel's threshold): its key
        // copy, which many pads send at the first touch, would press L2 / R2 on a light squeeze. A release goes through.
        val moved = analogTriggers[raw.device] ?: 0
        val axisTrigger = (code == PadKey.BUTTON_L2 && moved and 1 != 0) || (code == PadKey.BUTTON_R2 && moved and 2 != 0)
        if (!raw.down) players[p].key(code, false) else if (!axisTrigger) players[p].key(code, true)
        push(p)
        return true
    }

    /** Sticks, hat and analog triggers of a pad (MainActivity.dispatchGenericMotionEvent). */
    fun motion(e: PadMotionEvent): Boolean {
        val a = e.axes
        val cal = usePad(e.device)
        if (input.hotkeyHeld) input.hat(a[PadAxis.HAT_X], a[PadAxis.HAT_Y])
        val p = playerFor(e.device)
        if (p < 0) return false
        val pad = players[p]
        val (lx, ly) = cal.apply(0, a[PadAxis.X], a[PadAxis.Y])
        val (rx, ry) = cal.apply(1, a[PadAxis.Z], a[PadAxis.RZ])
        pad.setAxes(lx, ly, rx, ry)
        // With the hotkey button held, the hat's directions are hotkeys and don't reach the game (as the D-pad keys).
        pad.setHat(if (input.hotkeyHeld) 0f else a[PadAxis.HAT_X], if (input.hotkeyHeld) 0f else a[PadAxis.HAT_Y])
        val lt = maxOf(a[PadAxis.LTRIGGER], a[PadAxis.BRAKE])
        val rt = maxOf(a[PadAxis.RTRIGGER], a[PadAxis.GAS])
        triggerDepth[0] = lt; triggerDepth[1] = rt
        input.triggerAxes(e.device, lt, rt)
        val moved = (if (lt > 0.05f) 1 else 0) or (if (rt > 0.05f) 2 else 0)
        val was = analogTriggers[e.device] ?: 0
        if (moved and was.inv() != 0) {
            analogTriggers[e.device] = was or moved
            // A key copy pressed before its axis moved: let go of it, the axis holds the trigger from now on.
            if (moved and 1 != 0) pad.key(PadKey.BUTTON_L2, false)
            if (moved and 2 != 0) pad.key(PadKey.BUTTON_R2, false)
        }
        // Adaptive fast-forward: the speed follows the trigger, which the game doesn't see while it's the hotkey.
        val adaptive = ffHeld && hotkeys.ffAdaptive
        if (adaptive) host.setFastForwardSpeed(adaptivePercent())
        pad.setTriggers(
            if (input.axisHotkey(PadKey.BUTTON_L2) || adaptive && ffTrigger() == 0) 0f else lt,
            if (input.axisHotkey(PadKey.BUTTON_R2) || adaptive && ffTrigger() == 1) 0f else rt)
        push(p)
        return true
    }

    private fun push(p: Int) {
        val pad = players[p]
        host.setButtons(p, pad.buttons())
        val (x, y) = pad.stick()
        host.setAnalog(p, 0, PlayerInput.toRetroStick(x), PlayerInput.toRetroStick(y))
    }

    fun releaseAll() {
        stopMacros()
        for (p in 0..3) { players[p].release(); push(p); host.setAnalog(p, 1, 0, 0) }
    }

    /** A save state or load: buttons held by a tap and macros playing stop; buttons pressed now stay pressed. */
    fun letGoHeld() {
        stopMacros()
        for (p in 0..3) { players[p].releaseLatches(); push(p) }
    }

    /** The screen goes (sleep, the background, the end): what is held lets go, and the sticks' reach is kept. */
    fun hidden() {
        input.buttonLost()
        input.releaseAll()
        releaseHeldHotkeys()
        releaseAll()
        setRumbling(0)
        for (c in stickCals.values) c.save(stickPrefs)
    }

    // ---- hotkeys -------------------------------------------------------------------------------------------

    private val input = HotkeyInput(hotkeys, object : HotkeyInput.Callbacks {
        override fun inGame() = play.inGame()
        override fun quitting() = play.quitting()
        override fun menuOpen() = play.menuOpen()
        override fun openMenu() = play.openMenu()
        override fun hotkeyEdge(action: HotkeyAction, down: Boolean, repeat: Boolean) = edge(action, down, up = !down && !repeat)
        override fun hotkeyTap(action: HotkeyAction) = tap(action)
        override fun hotkeyButtonReleased() = releaseHeldHotkeys()
        override fun gameSharkHeld() = gameSharkDown
        override fun gameSharkRelease() = letGoGameShark()
        override fun volumeHeld() = volumeStep != 0
        override fun volumeRelease() = volumeKey(0, false)
        override fun macroKeyUp(code: Int) = macroUp(code)
        override fun macroKey(device: Int, code: Int, down: Boolean, withHotkey: Boolean) = macroDown(playerFor(device), code, down, withHotkey)
        override fun playerFor(device: Int) = this@GameControls.playerFor(device)
        override fun padHasNoBack(device: Int) = padById(device)?.let { !it.hasKey(PadKey.BACK) } == true
    })

    private fun edge(action: HotkeyAction, down: Boolean, up: Boolean) {
        if (play.quitting()) return
        when (action) {
            HotkeyAction.GameShark -> if (down) { gameSharkUp?.cancel(); gameShark(true) } else if (up) letGoGameShark()
            HotkeyAction.FastForward -> if (down || up) fastForwardKey(down)
            HotkeyAction.SlowMotion -> if (down || up) slowMotionKey(down)
            HotkeyAction.Rewind -> if (down) rewind() else if (up) rewindRelease()
            HotkeyAction.VolumeUp, HotkeyAction.VolumeDown ->
                if (down || up) volumeKey(if (action == HotkeyAction.VolumeUp) VOLUME_STEP else -VOLUME_STEP, down)
            HotkeyAction.PauseMenu -> if (down && !play.menuOpen()) play.openMenu()
            else -> if (down) tap(action)
        }
    }

    private fun tap(action: HotkeyAction) {
        if (play.quitting()) return
        when (action) {
            HotkeyAction.PauseMenu -> if (!play.menuOpen()) play.openMenu()
            HotkeyAction.FastForward -> setFastForward(!fastForward)
            HotkeyAction.SlowMotion -> setSlowMotion(!slowMotion)
            HotkeyAction.Rewind, HotkeyAction.GameShark -> {} // both edges, in edge()
            HotkeyAction.VolumeUp -> play.volume(VOLUME_STEP)
            HotkeyAction.VolumeDown -> play.volume(-VOLUME_STEP)
            HotkeyAction.Pause -> togglePause()
            HotkeyAction.FrameAdvance -> frameAdvance()
            HotkeyAction.Turbo -> toggleTurbo()
            HotkeyAction.DPadSwap -> swapDPad()
            else -> play.hotkey(action)
        }
    }

    private fun releaseHeldHotkeys() {
        letGoGameShark()
        if (ffHeld) { ffHeld = false; setFastForward(false) }
        if (slowHeld) { slowHeld = false; setSlowMotion(false) }
        rewindRelease()
        volumeKey(0, false)
    }

    // ---- fast-forward, slow motion, rewind -----------------------------------------------------------------

    var fastForward = false
        private set
    var slowMotion = false
        private set
    private var ffHeld = false
    private var slowHeld = false
    private var rewindHeld = false
    private var rewindApplied: Triple<Boolean, Int, Int>? = null

    private fun setFastForward(on: Boolean, percent: Int = hotkeys.ffSpeed) {
        host.setFastForwardSpeed(percent)
        if (on != fastForward) { fastForward = on; host.setFastForward(on) }
        if (on && slowMotion) setSlowMotion(false) // straight to fast-forward
    }

    private fun fastForwardKey(down: Boolean) {
        if (hotkeys.ffMode == FastForwardMode.Toggle) { if (down) setFastForward(!fastForward); return }
        ffHeld = down
        setFastForward(down, if (hotkeys.ffAdaptive) adaptivePercent() else hotkeys.ffSpeed)
    }

    private fun ffTrigger(): Int = if (hotkeys.keys[HotkeyAction.FastForward] == PadKey.BUTTON_L2) 0 else 1
    private fun adaptivePercent() = Hotkeys.adaptiveSpeed(triggerDepth[ffTrigger()], hotkeys.ffSpeed)

    private fun setSlowMotion(on: Boolean) {
        if (on == slowMotion) return
        if (on && hardcore()) { play.refused(HotkeyAction.SlowMotion); return }
        slowMotion = on
        if (on && fastForward) { ffHeld = false; setFastForward(false) }
        host.setSlowMotion(if (on) hotkeys.slowSpeed else 0)
    }

    private fun slowMotionKey(down: Boolean) {
        if (hotkeys.slowMode == SlowMode.Toggle) { if (down) setSlowMotion(!slowMotion); return }
        slowHeld = down
        setSlowMotion(down)
    }

    /** Gives the host the rewind settings, only when they changed (a change starts the recording over). */
    private fun applyRewind() {
        val t = Triple(hotkeys.rewindOn && !hardcore(), hotkeys.rewindEvery, hotkeys.rewindSeconds * 60 / hotkeys.rewindEvery)
        if (t == rewindApplied) return
        rewindApplied = t
        host.setRewind(t.first, t.second, t.third)
    }

    private fun rewind() {
        if (rewindHeld) return
        if (hardcore()) { play.refused(HotkeyAction.Rewind); return }
        if (!hotkeys.rewindOn) { log("rewind: off in Controls > Hotkeys"); return }
        rewindHeld = true
        if (fastForward) { ffHeld = false; setFastForward(false) }
        host.setRewinding(true)
    }

    private fun rewindRelease() {
        if (!rewindHeld) return
        rewindHeld = false
        host.setRewinding(false)
    }

    // ---- the GameShark button and the volume ---------------------------------------------------------------

    private var gameSharkDown = false
    private var gameSharkSince = 0L
    private var gameSharkUp: Ticker.Handle? = null

    private fun gameShark(down: Boolean) {
        if (down == gameSharkDown) return
        if (down && hardcore()) { play.refused(HotkeyAction.GameShark); return }
        gameSharkDown = down
        if (down) gameSharkSince = clockMs()
        host.setGameShark(down)
    }

    /** A tap shorter than [GAMESHARK_MIN_MS] still holds the button that long, so the game sees it. */
    private fun letGoGameShark() {
        gameSharkUp?.cancel(); gameSharkUp = null
        if (!gameSharkDown) return
        val left = GAMESHARK_MIN_MS - (clockMs() - gameSharkSince)
        if (left > 0) gameSharkUp = ticker.after(left) { gameSharkUp = null; gameShark(false) } else gameShark(false)
    }

    /** The volume hotkey held: a step now, then one every [VOLUME_REPEAT_MS] after [VOLUME_FIRST_REPEAT_MS]. 0: none held. */
    private var volumeStep = 0
    private var volumeRepeat: Ticker.Handle? = null

    private fun volumeKey(step: Int, down: Boolean) {
        if (!down) { volumeRepeat?.cancel(); volumeRepeat = null; volumeStep = 0; return }
        if (volumeStep == step) return
        volumeRepeat?.cancel()
        volumeStep = step
        play.volume(step)
        volumeRepeat = ticker.after(VOLUME_FIRST_REPEAT_MS) { repeatVolume() }
    }

    private fun repeatVolume() {
        if (volumeStep == 0) return
        play.volume(volumeStep)
        volumeRepeat = ticker.after(VOLUME_REPEAT_MS) { repeatVolume() }
    }

    // ---- pause ---------------------------------------------------------------------------------------------

    /** Stopped by the Pause hotkey, until it's pressed again. */
    var paused = false
        private set

    fun togglePause() {
        if (play.menuOpen()) return
        paused = !paused
        if (paused) {
            host.pause(true)
            setRumbling(0)
            releaseAll()
        } else if (play.shown()) {
            host.pause(false)
            setRumbling(host.rumble())
        }
        log("pause hotkey: ${if (paused) "paused" else "going on"}")
    }

    /** Frame advance: running, it pauses (as Pause); paused by a hotkey, one more frame each press. */
    private fun frameAdvance() {
        if (play.menuOpen()) return
        if (hardcore()) { play.refused(HotkeyAction.FrameAdvance); return }
        if (paused) host.stepFrame() else togglePause()
    }

    // ---- turbo and the D-pad swap --------------------------------------------------------------------------

    /** The Turbo hotkey's switch, for this play only: the next game starts with it on. */
    private var turboOn = true
    private var dpadSwapped = false

    /** Each player's turbo buttons and speed to the host (a button held by a tap doesn't repeat). */
    private fun applyTurbo() {
        for (i in 0..3) players[i].setup.let { s -> host.setTurbo(i, turboMask(s.turbo, s.latch), s.turboSpeed) }
        host.setTurboOn(turboOn)
    }

    private fun connectedPlayers() = (0..3).filter { controls.players[it].device != DeviceChoice.None }

    private fun toggleTurbo() {
        if (connectedPlayers().all { players[it].setup.let { s -> s.turbo - s.latch }.isEmpty() }) { log("turbo: no turbo buttons set"); return }
        turboOn = !turboOn
        host.setTurboOn(turboOn)
        log("turbo " + if (turboOn) "on" else "off")
    }

    private fun swapDPad() {
        val who = connectedPlayers().filter { players[it].setup.stick.usesDPad }
        if (who.isEmpty()) { log("swap D-pad: no player's stick is on the D-pad"); return }
        dpadSwapped = !dpadSwapped
        // Let go first, so a direction held across the swap doesn't stay pressed on the other side.
        for (i in who) players[i].release()
        for (p in players) p.dpadSwapped = dpadSwapped
        for (i in who) push(i)
        log("swap D-pad: " + if (dpadSwapped) "N64 D-pad" else "stick")
    }

    // ---- macros --------------------------------------------------------------------------------------------

    /** The key that started a macro, with its player, until it's let go. */
    private val macroKeys = HashMap<Int, Pair<Int, Macro>>()

    private fun macroDown(p: Int, code: Int, down: Boolean, withHotkey: Boolean): Boolean {
        if (!down || p < 0) return false
        val m = Macro.forKey(players[p].setup.macros, code, withHotkey) ?: return false
        if (code !in macroKeys) { playMacro(p, m); macroKeys[code] = p to m } // a held key's repeats start it once
        return true
    }

    private fun playMacro(p: Int, m: Macro) {
        if (hardcore()) { log("macro: off in Hardcore"); return }
        val s = m.steps
        host.playMacro(p, IntArray(s.size) { s[it].mask() },
            IntArray(s.size) { PlayerInput.toRetroStick(s[it].stickXY().first) },
            IntArray(s.size) { PlayerInput.toRetroStick(s[it].stickXY().second) },
            IntArray(s.size) { s[it].frames }, m.repeat)
        log("macro: P${p + 1} ${m.name}, ${s.size} steps${if (m.repeat) ", repeating" else ""}")
    }

    /** A macro's button let go: a repeating one stops after its pass; a Once one plays to its end. */
    private fun macroUp(code: Int): Boolean {
        val (p, m) = macroKeys.remove(code) ?: return false
        if (m.repeat) host.stopMacro(p, false)
        return true
    }

    private fun stopMacros() {
        for (p in 0..3) host.stopMacro(p, true)
        macroKeys.clear()
    }

    // ---- rumble --------------------------------------------------------------------------------------------

    private val rumble = vibrators?.let { RumbleRouter(it) }

    /** The core's motors changed (a bit per player); nothing shakes while the game is paused or out of sight. */
    fun rumbleChanged(mask: Int) = setRumbling(if (play.shown() && !play.menuOpen() && !paused) mask else 0)

    private fun setRumbling(mask: Int) {
        rumble?.setRumbling(mask, { controls.players[it].rumbleStrength },
            { rumble.motorFor(it, controls, playerOfDevice, lastPad, pads(), rules) })
    }

    companion object {
        const val GAMESHARK_MIN_MS = 200L
        const val VOLUME_STEP = 5
        const val VOLUME_FIRST_REPEAT_MS = 400L
        const val VOLUME_REPEAT_MS = 150L
    }
}
