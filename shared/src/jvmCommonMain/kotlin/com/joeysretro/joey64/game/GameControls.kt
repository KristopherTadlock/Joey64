package com.joeysretro.joey64.game

import com.joeysretro.joey64.controls.ControlsSet
import com.joeysretro.joey64.controls.ControlsStore
import com.joeysretro.joey64.controls.DeviceChoice
import com.joeysretro.joey64.controls.FastForwardMode
import com.joeysretro.joey64.controls.HotkeyAction
import com.joeysretro.joey64.controls.Hotkeys
import com.joeysretro.joey64.controls.Macro
import com.joeysretro.joey64.controls.N64Button
import com.joeysretro.joey64.controls.PadInfo
import com.joeysretro.joey64.controls.PadProfiles
import com.joeysretro.joey64.controls.PadRoster
import com.joeysretro.joey64.controls.PadRules
import com.joeysretro.joey64.controls.Pak
import com.joeysretro.joey64.controls.PakDb
import com.joeysretro.joey64.controls.PlayerInput
import com.joeysretro.joey64.controls.RumbleRouter
import com.joeysretro.joey64.controls.SlowMode
import com.joeysretro.joey64.controls.Vibrators
import com.joeysretro.joey64.controls.turboMask
import com.joeysretro.joey64.host.GameHost
import com.joeysretro.joey64.netplay.NetplayWords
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
 * Who plays on which controller is [PadRoster]'s to decide. What a card
 * asks goes to [cards]; without them (nothing can be drawn over the game) a
 * controller Joey64 has not seen takes the first free player, and one that
 * goes lets its buttons go while the game runs on. What is only shown goes
 * to [shows].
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
        /** A macro's button was pressed, and Hardcore keeps macros off. */
        fun macroRefused() {}
        /** In a netplay room, [action] waits until the player leaves it. True when it does (and was said). */
        fun blocked(action: HotkeyAction): Boolean = false
        /** RetroAchievements' limit on pauses in Hardcore. True: held, and [retry] runs once it's allowed. */
        fun pauseHeldBack(retry: () -> Unit): Boolean = false
        /** This play is in a netplay room: no card may stop the game. */
        fun room(): Boolean = false
        /** A dev start: no controller cards at the start. */
        fun devStart(): Boolean = false
    }

    /** What the controls have to show over the game; the in-game UI draws it. */
    interface Shows {
        /** Fast-forward at [percent]; 0: off. */
        fun fastForward(percent: Int) {}
        /** Slow motion at [percent]; 0: off. */
        fun slowMotion(percent: Int) {}
        /** The rewind hotkey went down or up. */
        fun rewinding(held: Boolean) {}
        /** The rewind hotkey, with Rewind off in Controls. */
        fun rewindOff() {}
        /** The Pause hotkey stopped the game, or let it go on. */
        fun paused(on: Boolean) {}
        /** [buttons] repeat ([on]) or not; none: no player has turbo buttons. */
        fun turbo(buttons: Set<N64Button>, on: Boolean) {}
        /** The D-pad was swapped to the N64's ([swapped]) or back; null: no player's stick is on it. */
        fun dpad(swapped: Boolean?) {}
        /** The buttons held by a tap, by player; empty: none. */
        fun held(by: List<Pair<Int, Set<N64Button>>>) {}
        /** A controller connected and plays as [player] (-1: as no one). */
        fun connected(name: String, player: Int) {}
    }

    /** The cards about controllers ([PadCards]). */
    internal interface Cards {
        /** Ask which player [id] is; [event]: it connected just now. */
        fun offer(id: Int, event: Boolean)
        /** [id]'s card is up or waits. */
        fun pending(id: Int): Boolean
        fun gone(id: Int)
        fun disconnected(what: PadRoster.Gone)
        /** [player]'s own controller is back. */
        fun back(player: Int)
    }

    var shows: Shows = object : Shows {}
    internal var cards: Cards? = null
    /** A controller was used for player 1: the touch controls hide for it. */
    internal var padUsed: () -> Unit = {}

    var controls: ControlsSet = ControlsSet.defaults()
        private set
    var hotkeys: Hotkeys = Hotkeys()
        private set

    private var saveName = ""
    private val players = Array(4) { PlayerInput(controls.players[it]) }
    /** Which controller plays as which player. */
    internal val roster = PadRoster(rules) { store.padSeen(it) }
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
        roster.clearAssignments()
        portsPresent = 1
        for (i in 1..3) if (controls.players[i].plugged) portsPresent = portsPresent or (1 shl i)
        host.setPortsPresent(portsPresent)
        options.set("mupen64plus-alt-map", "True")
        options.set("mupen64plus-astick-deadzone", "0") // PlayerInput applies the player's own
        // Stick feel's Range and octagon gate reach past 80: the core maps 32767 to 120 (PlayerInput.toRetroStick).
        options.set("mupen64plus-astick-sensitivity", "150")
        this.md5 = md5
        this.assets = assets
        for (i in 0..3) {
            paks[i] = pakFor(i)
            options.set(pakKey(i), paks[i]?.core ?: "bio")
        }
        log("controls: " + controls.players.mapIndexed { i, p ->
            "P${i + 1} ${deviceLabel(p.device)}" + if (p.plugged) " (${p.pak.name})" else ""
        }.joinToString(", ") + if (saveName.isNotEmpty() && store.game(saveName) != null) ", the game's own" else "")
    }

    private var md5: String? = null
    private var assets: BundledAssets? = null
    /** Each player's pak as the core has it; null: the Bio Sensor. */
    private val paks = Array<Pak?>(4) { Pak.Controller }
    private fun pakKey(i: Int) = "mupen64plus-pak${i + 1}"

    /** What each player has in the controller now, null for one with no controller (the pause menu's Paks row). */
    fun paksIn(): List<Pak?> = controls.players.mapIndexed { i, p -> if (p.plugged) paks[i] ?: Pak.None else null }

    private fun pakFor(i: Int): Pak? {
        val picked = controls.players[i].pak
        val assets = assets ?: return picked
        // The Bio Sensor (Tetris 64) takes the pak slot on Auto: no Rumble or Controller Pak there.
        if (PakDb.bioSensor(i, picked, md5)) { log("P${i + 1}: Auto pak for this game: the Bio Sensor"); return null }
        val pak = PakDb.resolve(picked, PakDb.load(assets), PakDb.loadTransferAuto(assets), PakDb.loadControllerOnly(assets), md5)
        if (picked == Pak.Rumble && pak == Pak.Controller)
            log("P${i + 1}: Rumble Pak picked, this game knows only the Controller Pak: Controller Pak")
        return pak
    }

    /**
     * Controls changed over the paused game (MainActivity.reloadControls): the players, hotkeys and ports follow at once,
     * and a pak change reaches the core with the next frame.
     */
    fun reload() {
        controls = store.forGame(saveName.ifEmpty { null })
        hotkeys = store.hotkeys()
        input.hotkeys = hotkeys
        applyRewind()
        if (slowMotion) host.setSlowMotion(hotkeys.slowSpeed)
        for (i in 0..3) { players[i].setup = controls.players[i]; players[i].release(); push(i) }
        applyTurbo()
        roster.clearAssignments()
        var ports = 1
        for (i in 1..3) if (controls.players[i].plugged) ports = ports or (1 shl i)
        if (ports != portsPresent) { portsPresent = ports; host.setPortsPresent(ports) }
        for (i in 0..3) {
            if (PakDb.bioSensor(i, controls.players[i].pak, md5)) continue // still the Bio Sensor, set at the start
            val pak = pakFor(i)
            // Live: the game is loaded, and the emulation thread reads the options.
            if (pak != paks[i]) { paks[i] = pak; host.setOptionsLive(arrayOf(pakKey(i)), arrayOf(pak?.core ?: "bio")) }
        }
        log("controls: changed in game, " + controls.players.mapIndexed { i, p -> "P${i + 1} ${deviceLabel(p.device)} (${paks[i]?.name ?: "Bio Sensor"})" }.joinToString(", "))
    }

    private fun deviceLabel(d: DeviceChoice) = when (d) {
        DeviceChoice.BuiltIn -> "built in"; DeviceChoice.None -> "none"; is DeviceChoice.Pad -> d.name
    }

    // ---- controllers and players ---------------------------------------------------------------------------

    private fun padContext() = PadRoster.Context(controls, gameLoaded = play.inGame(), quitting = play.quitting(), overlayUp = cards != null,
        netRoom = play.room(), cardsOffAtStart = cards == null || play.devStart() || play.room(), ask = store.connecting().ask,
        builtInPresent = rules.builtIn() != null)

    /** The player [id] plays as, or -1. A controller seen for the first time may be given a free player, or asked about. */
    fun playerFor(id: Int): Int {
        roster.playerOf(id)?.let { return it }
        val dev = padById(id)
        // Keyboards play as player 1.
        if (dev == null || !rules.isPad(dev)) return 0
        val builtIn = rules.isBuiltIn(dev)
        val p = when (val c = roster.playerFor(dev, id, padContext())) {
            is PadRoster.Claim.Player -> { if (c.claimed != null) give(dev, c.player); c.player }
            PadRoster.Claim.AskCard -> { cards?.offer(id, event = false); -1 }
            PadRoster.Claim.NoPlayer -> -1
        }
        // One waiting for the new controller card is marked seen by its answer.
        if (!builtIn && cards?.pending(id) != true) store.markPadSeen(dev.identity)
        val ids = "%04x:%04x".format(dev.vendor, dev.product)
        log("controls: ${dev.name} ($ids) is " + if (p >= 0) "player ${p + 1}"
            else "no player's" + if (builtIn) " (no player has Built-in controls)" else "")
        return p
    }

    /** A new controller plays as [free], who had None: Auto mapped, and saved to All games so it stays theirs. */
    private fun give(dev: PadInfo, free: Int) {
        val choice = rules.choiceFor(dev)
        val all = store.all()
        val setup = rules.autoSetup(dev, choice, keep = all.players[free])
        store.saveAll(all.with(free, setup))
        val own = saveName.isNotEmpty() && store.game(saveName) != null
        controls = controls.with(free, if (own) controls.players[free].copy(device = choice) else setup)
        players[free].setup = controls.players[free]
        applyTurbo()
        plug(free, true)
        log("controls: new controller ${dev.name} given to player ${free + 1}")
    }

    /** Player [p]'s port has a controller in it, or not. True when that changed. */
    private fun plug(p: Int, on: Boolean): Boolean {
        val now = if (on) portsPresent or (1 shl p) else portsPresent and (1 shl p).inv()
        if (now == portsPresent) return false
        portsPresent = now
        host.setPortsPresent(now)
        return true
    }

    /** A device went. The player it drove lets go of everything, unless another of theirs is still here. */
    fun padGone(id: Int) {
        input.padGone(id)
        analogTriggers.remove(id)
        stickCals.remove(id)?.save(stickPrefs)
        if (lastPad == id && input.hotkeyHeld) input.buttonLost()
        cards?.gone(id)
        val p = roster.playerOf(id)
        val gone = roster.gone(id, padContext())
        if (p == null || p < 0 || roster.assignments().values.any { it == p }) return
        players[p].release()
        push(p)
        log("controls: player ${p + 1}'s controller went")
        cards?.disconnected(gone)
    }

    /** A controller connected (it has settled): a player's own one back, one to ask about, or one that plays at once. */
    fun padConnected(id: Int) {
        val dev = padById(id) ?: return
        val now = padContext()
        val owner = if (rules.isPad(dev) && !rules.isBuiltIn(dev)) roster.ownerOf(dev, now) else -1
        val wasOnBuiltIn = owner >= 0 && roster.isOnBuiltIn(owner)
        val wasUnplugged = owner >= 0 && roster.wasUnplugged(owner)
        when (val c = roster.connected(dev, now, store.connecting())) {
            is PadRoster.Connected.Back -> {
                if (wasOnBuiltIn) { players[c.player].release(); players[c.player].setup = controls.players[c.player]; push(c.player) }
                if (wasUnplugged) plug(c.player, true)
                log("controls: ${dev.name} is back, player ${c.player + 1} plays on it again")
                cards?.back(c.player)
            }
            PadRoster.Connected.AskCard -> cards?.offer(id, event = true)
            is PadRoster.Connected.Plays -> {
                if (c.claimed != null) give(dev, c.player)
                store.markPadSeen(dev.identity)
                shows.connected(dev.name, c.player)
            }
            PadRoster.Connected.Ignored -> {}
        }
    }

    /** Who [PadRoster.atStart] has to ask about: players whose controller isn't here, and controllers Joey64 may not know. */
    internal fun atStart() = roster.atStart(pads(), padContext())

    /** Player [p] lets go of everything (a card about their controller comes up). */
    internal fun letGo(p: Int) { players[p].release(); push(p) }

    /** Use built-in controls: this device's own controls play as [p] until their controller is back. */
    internal fun playOnBuiltIn(p: Int): Boolean {
        val own = pads().filter { rules.isBuiltIn(it) }
        if (own.isEmpty()) return false
        roster.useBuiltIn(p, own.map { it.id })
        players[p].release()
        players[p].setup = rules.autoSetup(own.first(), DeviceChoice.BuiltIn, keep = controls.players[p])
        log("controls: player ${p + 1} on the built-in controls until their controller is back")
        return true
    }

    /** Carry on without them: [p]'s port is unplugged until their controller is back. */
    internal fun carryOnWithout(p: Int) {
        letGo(p)
        roster.carryOnWithout(p, unplug = plug(p, false))
        log("controls: carrying on without player ${p + 1} until their controller is back")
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
        if (p == 0 && raw.down && raw.fromPad) padUsed()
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
        // A stick pushed on purpose, not a resting one's jitter.
        if (p == 0 && USED_AXES.any { kotlin.math.abs(a[it]) > 0.5f }) padUsed()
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
        if (adaptive) setFastForward(true, adaptivePercent())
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
        showHeld()
    }

    private var heldShown: List<Pair<Int, Set<N64Button>>> = emptyList()
    private fun showHeld() {
        var by = emptyList<Pair<Int, Set<N64Button>>>()
        for (p in 0..3) players[p].latched().let { if (it.isNotEmpty()) by = by + (p to it) }
        if (by == heldShown) return
        heldShown = by
        shows.held(by)
    }

    /** The touch controls' buttons and stick are player 1's too. */
    internal fun touch(bits: Int, stick: Pair<Float, Float>?) {
        players[0].touchBits = bits; players[0].touchStick = stick
        push(0)
    }

    /** A touch macro button: the macro of player 1's named [name], played as its own button would. */
    internal fun touchMacro(name: String?, down: Boolean) {
        val m = players[0].setup.macros.firstOrNull { it.name == name }
        if (m == null) { if (down) log("touch: no macro named $name for Player 1"); return }
        if (down) playMacro(0, m) else if (m.repeat) host.stopMacro(0, false)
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
        // In a room, neither edge of what would change the game's course acts; its press is said.
        if (play.room() && (if (down) play.blocked(action) else NetplayWords.blockedLine(action) != null)) return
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
        if (play.room() && play.blocked(action)) return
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

    /** A menu or a card takes the pad: what is held lets go, and nothing shakes behind it. */
    internal fun putAway() {
        input.releaseAll()
        releaseHeldHotkeys()
        setRumbling(0)
        releaseAll()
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

    internal fun setFastForward(on: Boolean, percent: Int = hotkeys.ffSpeed) {
        host.setFastForwardSpeed(percent)
        if (on != fastForward) { fastForward = on; host.setFastForward(on) }
        if (on && slowMotion) setSlowMotion(false) // straight to fast-forward
        // Adaptive's speed follows the trigger, so the same chip is shown again with each new speed.
        val shown = if (on) percent else 0
        if (shown != ffShown) { ffShown = shown; shows.fastForward(shown) }
    }
    private var ffShown = 0

    private fun fastForwardKey(down: Boolean) {
        if (hotkeys.ffMode == FastForwardMode.Toggle) { if (down) setFastForward(!fastForward); return }
        ffHeld = down
        setFastForward(down, if (hotkeys.ffAdaptive) adaptivePercent() else hotkeys.ffSpeed)
    }

    private fun ffTrigger(): Int = if (hotkeys.keys[HotkeyAction.FastForward] == PadKey.BUTTON_L2) 0 else 1
    private fun adaptivePercent() = Hotkeys.adaptiveSpeed(triggerDepth[ffTrigger()], hotkeys.ffSpeed)

    internal fun setSlowMotion(on: Boolean) {
        if (on == slowMotion) return
        if (on && hardcore()) { play.refused(HotkeyAction.SlowMotion); return }
        slowMotion = on
        if (on && fastForward) { ffHeld = false; setFastForward(false) }
        host.setSlowMotion(if (on) hotkeys.slowSpeed else 0)
        shows.slowMotion(if (on) hotkeys.slowSpeed else 0)
    }

    private fun slowMotionKey(down: Boolean) {
        if (hotkeys.slowMode == SlowMode.Toggle) { if (down) setSlowMotion(!slowMotion); return }
        slowHeld = down
        setSlowMotion(down)
    }

    /** Gives the host the rewind settings, only when they changed (a change starts the recording over). */
    internal fun applyRewind() {
        val t = Triple(hotkeys.rewindOn && !hardcore(), hotkeys.rewindEvery, hotkeys.rewindSeconds * 60 / hotkeys.rewindEvery)
        if (t == rewindApplied) return
        rewindApplied = t
        host.setRewind(t.first, t.second, t.third)
    }

    private fun rewind() {
        if (rewindHeld) return
        if (hardcore()) { play.refused(HotkeyAction.Rewind); return }
        if (!hotkeys.rewindOn) { log("rewind: off in Controls > Hotkeys"); shows.rewindOff(); return }
        rewindHeld = true
        if (fastForward) { ffHeld = false; setFastForward(false) }
        host.setRewinding(true)
        shows.rewinding(true)
    }

    internal fun rewindRelease() {
        if (!rewindHeld) return
        rewindHeld = false
        host.setRewinding(false)
        shows.rewinding(false)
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

    /** The pause menu's Press GameShark button: held for [ms]. */
    internal fun pressGameShark(ms: Long) {
        gameSharkUp?.cancel()
        gameShark(true)
        gameSharkUp = ticker.after(ms) { gameSharkUp = null; gameShark(false) }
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
        if (!paused && play.pauseHeldBack { if (!play.menuOpen() && !paused) togglePause() }) return
        paused = !paused
        if (paused) {
            host.pause(true)
            setRumbling(0)
            releaseAll()
        } else if (play.shown()) {
            host.pause(false)
            setRumbling(host.rumble())
        }
        shows.paused(paused)
        log("pause hotkey: ${if (paused) "paused" else "going on"}")
    }

    /** The pause menu closes: the game goes on, after the Pause hotkey too. */
    internal fun pauseOver() {
        if (!paused) return
        paused = false
        shows.paused(false)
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
        val all = connectedPlayers().flatMap { players[it].setup.let { s -> s.turbo - s.latch } }.toSet()
        if (all.isEmpty()) { log("turbo: no turbo buttons set"); shows.turbo(all, false); return }
        turboOn = !turboOn
        host.setTurboOn(turboOn)
        log("turbo " + if (turboOn) "on" else "off")
        shows.turbo(all, turboOn)
    }

    private fun swapDPad() {
        val who = connectedPlayers().filter { players[it].setup.stick.usesDPad }
        if (who.isEmpty()) { log("swap D-pad: no player's stick is on the D-pad"); shows.dpad(null); return }
        dpadSwapped = !dpadSwapped
        // Let go first, so a direction held across the swap doesn't stay pressed on the other side.
        for (i in who) players[i].release()
        for (p in players) p.dpadSwapped = dpadSwapped
        for (i in who) push(i)
        log("swap D-pad: " + if (dpadSwapped) "N64 D-pad" else "stick")
        shows.dpad(dpadSwapped)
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
        if (hardcore()) { log("macro: off in Hardcore"); play.macroRefused(); return }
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

    internal fun stopMacros() {
        for (p in 0..3) host.stopMacro(p, true)
        macroKeys.clear()
    }

    // ---- rumble --------------------------------------------------------------------------------------------

    private val rumble = vibrators?.let { RumbleRouter(it) }

    /** The core's motors changed (a bit per player); nothing shakes while the game is paused or out of sight. */
    fun rumbleChanged(mask: Int) = setRumbling(if (play.shown() && !play.menuOpen() && !paused) mask else 0)

    private fun setRumbling(mask: Int) {
        rumble?.setRumbling(mask, { controls.players[it].rumbleStrength },
            { rumble.motorFor(it, controls, roster.assignments(), lastPad, pads(), rules) })
    }

    companion object {
        private val USED_AXES = intArrayOf(PadAxis.X, PadAxis.Y, PadAxis.Z, PadAxis.RZ, PadAxis.HAT_X, PadAxis.HAT_Y, PadAxis.LTRIGGER, PadAxis.RTRIGGER)
        const val GAMESHARK_MIN_MS = 200L
        const val VOLUME_STEP = 5
        const val VOLUME_FIRST_REPEAT_MS = 400L
        const val VOLUME_REPEAT_MS = 150L
    }
}
