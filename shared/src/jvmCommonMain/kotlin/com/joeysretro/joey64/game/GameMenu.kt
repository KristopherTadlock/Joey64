package com.joeysretro.joey64.game

import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.NativeBridge
import com.joeysretro.joey64.Plurals
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.achievements.RaBridge
import com.joeysretro.joey64.achievements.RaHardcore
import com.joeysretro.joey64.achievements.RaPopups
import com.joeysretro.joey64.audio.AudioChoices
import com.joeysretro.joey64.audio.AudioKey
import com.joeysretro.joey64.controls.ConnectSettings
import com.joeysretro.joey64.controls.GameBoyFiles
import com.joeysretro.joey64.controls.HotkeyAction
import com.joeysretro.joey64.controls.PakSummary
import com.joeysretro.joey64.emulation.EmuChoices
import com.joeysretro.joey64.emulation.EmuKey
import com.joeysretro.joey64.emulation.PakPlay
import com.joeysretro.joey64.launcher.gamesettings.GameSettingsModel
import com.joeysretro.joey64.launcher.ingame.DisconnectChoice
import com.joeysretro.joey64.launcher.ingame.InGamePopup
import com.joeysretro.joey64.launcher.ingame.InGameTouch
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.MenuRow
import com.joeysretro.joey64.launcher.ingame.PauseActions
import com.joeysretro.joey64.launcher.ingame.PauseScreen
import com.joeysretro.joey64.launcher.ingame.SlotView
import com.joeysretro.joey64.launcher.screens.CheatsGame
import com.joeysretro.joey64.launcher.screens.hotkeyKey
import com.joeysretro.joey64.launcher.storage.DataFolders
import com.joeysretro.joey64.launcher.storage.PlaceKind
import com.joeysretro.joey64.onscreen.GameSetting
import com.joeysretro.joey64.onscreen.OnScreen
import com.joeysretro.joey64.onscreen.OnScreenStore
import com.joeysretro.joey64.platform.OnlineEnv
import com.joeysretro.joey64.saves.NoSpace
import com.joeysretro.joey64.states.GameStates
import com.joeysretro.joey64.states.StateSlots
import com.joeysretro.joey64.touch.TouchStore
import com.joeysretro.joey64.video.Picture
import com.joeysretro.joey64.video.Slang
import com.joeysretro.joey64.video.VideoApply
import com.joeysretro.joey64.video.VideoChoices
import com.joeysretro.joey64.video.VideoKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * What is over a running game and what its rows do: MainActivity's pause
 * menu, its pages, the questions and the cards, over the shared
 * [InGameUiModel]. The game itself is [GamePlay]'s, whose internals this
 * reaches for; a play that can draw nothing over the game has none of it.
 * Session thread, and so are the calls the pages make.
 */
internal class GameMenu(private val play: GamePlay, private val ui: InGameUiModel) : PauseActions {
    private val platform = play.platform
    private val controls = play.controls
    private val pops = play.pops
    private val host = play.host
    private val shell = play.shell
    private val ticker = play.ticker
    private val files = platform.dirs.files
    private val words = platform.words
    private fun word(id: StrId, vararg args: Any) = words.get(id, *args)

    var isOpen = false
        private set
    /** Achievements was opened by its hotkey, so B goes back to the game. */
    private var direct = false

    val cards = PadCards(controls, object : PadCards.Menu {
        override val playing get() = play.playing
        override val open get() = isOpen
        override val room get() = play.room
        override fun openForCard() = isOpen || open(force = true)
        override fun close() = this@GameMenu.close()
        override fun quit() = this@GameMenu.quit()
        override fun post(run: () -> Unit) = shell.post(run)
        override val touchReady get() = touch?.ready == true
        override fun touchNow() { touch?.layer?.showNow() }
        override fun reloadControls() = this@GameMenu.reloadControls()
    }, ui, play.controlsStore, platform.padRules, platform.connectedPads::byId, { platform.connectedPads.pads() })

    private var touch: GameTouch? = null
    private val room = if (!play.room) null else GameRoom(host, ui, pops, ticker, { play.envView("N64_NETPLAY") }, object : GameRoom.Menu {
        override val open get() = isOpen
        override val quitting get() = play.quitting
        override fun open() { this@GameMenu.open() }
        override fun hostClosed() { play.netEnded = NET_HOST_CLOSED; ui.screen = null; shell.quit() }
        override fun touchActive(on: Boolean) { touch?.layer?.setActive(on && active()) }
    })
    private val onScreenStore = OnScreenStore(File(files, "onscreen"))
    private val stats = GameStats(words, ui, host, ticker, { platform.system }, object : GameStats.About {
        override val device get() = shell.about().device
        override val driver get() = shell.about().driver
        override val renderer get() = if (play.picture.parallel) "parallel-RDP ${play.picture.upscale ?: "1x"}" else if (com.joeysretro.joey64.video.VideoApply.glide64(play.picture.video, false)) "Glide64" else "GLideN64"
        override val app get() = "Joey64 ${platform.build.versionName} (${platform.build.gitCommit})"
        override val density get() = shell.about().density
        override fun game() = settingsInUse()
        override fun sideBar(): Int {
            val (w, h) = shell.screen()
            val (aw, ah) = VideoApply.aspect(play.picture.video, play.picture.shape)
            if (w <= 0 || h <= 0 || aw <= 0 || ah <= 0) return 0
            return ((w - minOf(w.toDouble(), h.toDouble() * aw / ah)) / 2).toInt()
        }
    })
    private val prepare = GamePrepare(host, ui, ticker, { ui.title }, { controls.hotkeys.button }, { play.gone || play.quitting }) { isOpen }
    private val scope = CoroutineScope(Dispatchers.Default)
    private var raPopups: RaPopups? = null

    // ---- the start and the end -----------------------------------------------------------------------------

    fun begin(online: OnlineEnv?, startPops: List<InGamePopup>) {
        ui.title = play.launch.title ?: play.saveName
        ui.saveSlotName = pops.slotName(play.currentSlot())
        ui.onScreen = onScreenStore.read()
        for (p in startPops) ui.show(p)
        // "Play will always ... Change it in Settings › Saves", once, as the game opens.
        play.launch.playNote?.let { pops.pop("playnote", InGamePopup.Kind.PlayNote, word(Str.ingame_playnote_label), it, word(Str.ingame_playnote_line)) }
        noSticksNote()
        if (platform.caps.touchscreen) touch = GameTouch(host, controls, ui, ticker, { play.quitting }, { open() }, play::hotkey,
            { blocked(HotkeyAction.FastForward) }, ::emptyTap, { JLog.i(TAG, it) })
        applyTouch(fresh = true)
        controls.padUsed = { touch?.layer?.controllerUsed() }
        if (online != null) achievements(online)
        if (play.launch.title == null && play.saveName.isNotEmpty()) play.onStates {
            // A frontend's game: the library's name for it, when it is there.
            platform.libraryDb.gameWithFile(play.saveName, GameStates::saveNameOf)?.title?.let { t -> shell.post { ui.title = t } }
        }
        stats.apply(ui.onScreen)
        room?.start()
        if (play.picture.parallel) prepare.watch()
        begun = true
        shell.post { cardsAtStart() }
    }

    private var begun = false
    private var cardsAsked = false
    /** The cards about the controllers of the start, once: the game is up, and the shell knows which are here. */
    fun cardsAtStart() {
        if (cardsAsked || !begun || !play.playing || !shell.padsRead()) return
        cardsAsked = true
        cards.atStart()
    }

    private fun achievements(online: OnlineEnv) {
        fun ui(run: () -> Unit) = shell.post { if (!play.gone) run() }
        // RetroAchievements no longer takes the kept sign-in: said once the game is up.
        scope.launch { RaBridge.expired.collect { gone -> if (gone) ui {
            pops.pop("ra", InGamePopup.Kind.Account, word(Str.ingame_ra_expired_label), word(Str.ingame_ra_expired), "") } } }
        raPopups = RaPopups(online, show = { p -> ui { this.ui.show(p) } }, hide = { key -> ui { this.ui.hide(key) } },
            badges = { ids, f, timers -> ui { this.ui.setChallengeBadges(ids, f, timers) } },
            screenshot = { play.onStates { if (play.gameStates?.screenshot() == null) JLog.w(TAG, "screenshot on unlock: not saved") } },
        ).also { RaBridge.listeners += it }
        if (RaBridge.offThisGame) pops.pop("ra", InGamePopup.Kind.AchievementsOff, "", word(Str.ingame_ra_off), word(Str.ingame_ra_off_line))
    }

    /** The first game on a device with no sticks: what the D-pad and the hold button do, once on this device. */
    private fun noSticksNote() {
        val p = controls.controls.players[0]
        val rules = platform.padRules
        val hold = p.cHold ?: return
        if (p.device != com.joeysretro.joey64.controls.DeviceChoice.BuiltIn || !p.stick.usesDPad || !rules.noSticks(rules.builtIn())) return
        val kv = platform.kv("device")
        if (kv.getBoolean("nosticks_note", false)) return
        kv.edit().putBoolean("nosticks_note", true).apply()
        val names = com.joeysretro.joey64.controls.InputNames
        val keys = com.joeysretro.joey64.controls.N64Button.C.mapNotNull { (p.buttons[it] as? com.joeysretro.joey64.controls.PadInput.Key)?.code }
            .map { names.key(words, it, null) }.sorted().joinToString(" ")
        pops.pop("nosticks", InGamePopup.Kind.NoSticks, word(Str.ingame_nosticks_title), word(Str.ingame_nosticks_dpad),
            word(Str.ingame_nosticks_line, names.key(words, hold.code, null), keys), stayMs = 8_000)
    }

    /** The game went off the screen, or came back: nothing is measured while it's away. */
    fun shown(on: Boolean) { stats.shown(on); touch?.layer?.setActive(on && active()) }

    /** The play ends: nothing more is shown, and what listens lets go. */
    fun end() {
        room?.stop(); stats.stop()
        raPopups?.stop(); raPopups = null
        scope.cancel()
        touch?.close(ui); touch = null
        ui.screen = null
    }

    // ---- open and close ------------------------------------------------------------------------------------

    /** Touch controls take touches only while the game plays with nothing over it. */
    private fun active() = !isOpen && !play.quitting && ui.screen == null

    /**
     * Pauses the game and opens the menu over it. [force]: Joey64's own pauses (a controller gone, no space) aren't the
     * player's, so RetroAchievements' limit doesn't hold them. [retry]: what to do once a held pause is allowed.
     */
    fun open(force: Boolean = false, retry: (() -> Unit)? = null): Boolean {
        if (!play.playing) return false
        if (!force && !isOpen && heldBack { if (!play.quitting && !isOpen) (retry ?: { open(); Unit })() }) return false
        isOpen = true
        direct = false
        host.pause(true)
        controls.putAway()
        ui.screen = PauseScreen.Menu()
        touch?.layer?.setActive(false)
        return true
    }

    private fun close() {
        ui.screen = null
        isOpen = false
        direct = false
        // Resume goes on after the Pause hotkey too.
        controls.pauseOver()
        play.goOn()
        touch?.layer?.setActive(active())
        // The next controller card waits for this one.
        if (cards.waiting) shell.post { cards.next() }
    }

    private var held = false
    /**
     * RetroAchievements' pause limit in Hardcore: a pause asked for too soon is held until it's allowed, with no message.
     * Its frames are counted as the host runs them; after 10 s without them rc_client is asked again.
     */
    fun heldBack(retry: () -> Unit): Boolean {
        if (!RaHardcore.on()) return false
        val wait = RaBridge.pauseWait()
        if (wait <= 0) return false
        if (held) return true
        held = true
        JLog.i(TAG, "Hardcore: pause held for $wait frames")
        val until = host.hostEvent(NativeBridge.EVENT_FRAME) + wait
        Thread({
            host.waitHostEvent(NativeBridge.EVENT_FRAME, until, 10_000)
            shell.post { held = false; if (!play.gone && !heldBack(retry)) retry() }
        }, "joey64-pausehold").apply { isDaemon = true; start() }
        return true
    }

    /** A tap on an achievement pop-up, the badges or the timer opens Achievements there; on Sign-in expired, the sign-in. */
    fun openTap(t: InGameUiModel.Tap) {
        val signIn = InGameTouch.signsIn(t)
        if (signIn) ui.hide("ra")
        if (!open(retry = { openTap(t) })) return
        if (signIn) { ui.screen = PauseScreen.SignIn; return }
        val popup = (t as? InGameUiModel.Tap.Popup)?.popup
        val board = when {
            t is InGameUiModel.Tap.Timer -> PauseScreen.RUNNING_BOARD
            popup?.kind == InGamePopup.Kind.Leaderboard || popup?.kind == InGamePopup.Kind.LeaderboardResult -> popup?.key?.substringAfter('-', "")?.toIntOrNull()
            else -> null
        }
        val id = when {
            t is InGameUiModel.Tap.Badges -> t.newest
            board != null -> null
            else -> popup?.key?.substringAfter('-', "")?.toIntOrNull()
        }
        ui.screen = PauseScreen.Achievements(id, board = board)
    }

    /** A tap on no touch control: on a pop-up under them, it opens it as on the game itself. */
    private fun emptyTap(downX: Float, downY: Float, upX: Float, upY: Float) {
        if (ui.screen != null) return
        val down = ui.tapAt(downX, downY)?.takeIf { InGameTouch.opensAchievements(it) } ?: return
        if (ui.tapAt(upX, upY) == down) openTap(down)
    }

    fun openAchievementsHotkey() {
        if (isOpen) return
        if (RaBridge.gameInfo() == "null" && RaBridge.debugCache == null) {
            val out = RaBridge.account.value == null
            pops.pop("achievements", InGamePopup.Kind.NoAchievements, word(Str.ingame_ach_label), word(if (out) Str.ingame_ach_signed_out else Str.ingame_ach_none),
                word(if (out) Str.ingame_ach_sign_in else Str.ingame_ach_no_set))
            return
        }
        if (!open(retry = { openAchievementsHotkey() })) return
        direct = true
        ui.screen = PauseScreen.Achievements(toGame = true)
    }

    /** In a room, a hotkey for something that changes the game's course says it waits until you leave. */
    fun blocked(action: HotkeyAction): Boolean {
        if (!play.room) return false
        val line = com.joeysretro.joey64.netplay.NetplayWords.blockedLine(action) ?: return false
        JLog.i(TAG, "netplay: $action refused in a room")
        pops.netBlocked(line)
        return true
    }

    // ---- the menu's rows -----------------------------------------------------------------------------------

    override fun resume() { if (!askRestart()) close() }

    // With Increment save state automatically on, Save state makes a new slot, as the hotkey does (no picker).
    override fun openSave() {
        if (!play.savesOptions.increment) { openPicker(save = true); return }
        ui.screen = null
        closing { taken -> play.saveIncrement(taken) }
    }
    override fun openLoad() = openPicker(save = false)

    /** Runs [save], which says when the menu may close: once the moment is taken, at the latest before it says how it went. */
    private fun closing(save: (taken: () -> Unit) -> Unit) {
        var closed = false
        fun shut() = shell.post { if (!closed) { closed = true; close() } }
        save(::shut)
    }

    private fun openPicker(save: Boolean) {
        val st = play.gameStates ?: return
        val now = play.currentSlot()
        play.onStates {
            val views = slotViews(st)
            // Save: the slot it saves to. Load: the newest state, the one most likely wanted.
            val focus = if (save) now else views.filter { it.savedAt != null }.maxByOrNull { it.savedAt!! }?.slot ?: now
            val pending = if (save) st.undoSavePending() else null
            val back = if (save || RaHardcore.on()) null else st.undoLoadSlot()
            val undo = when {
                pending != null -> pops.slotName(pending.slot) + word(Str.common_separator) + (pending.savedAt?.let { pops.date(it) } ?: word(Str.ingame_undo_row_empty))
                back != null -> word(Str.ingame_undo_row_before, pops.slotName(back).lowercase())
                else -> null
            }
            shell.post { if (isOpen && ui.screen != null) ui.screen = PauseScreen.Picker(save, views, focus, undo, pending?.slot ?: back) }
        }
    }

    /** The picker's cells: each slot's date and its picture, shrunk for its cell. */
    private fun slotViews(st: GameStates): List<SlotView> = st.slotFiles().let { all ->
        // Increment save state automatically: the numbered slots newest first.
        if (!play.savesOptions.increment) all
        else all.filter { it.slot == StateSlots.AUTO } + all.filter { !StateSlots.isAuto(it.slot) }.sortedByDescending { it.slot } +
            all.filter { it.slot != StateSlots.AUTO && StateSlots.isAuto(it.slot) }
    }.map { f -> SlotView(f.slot, pops.slotName(f.slot), f.savedAt, f.picture?.let { GameStates.decodePicture(it, 2) }) }

    override fun pick(save: Boolean, slot: Int) {
        ui.screen = null
        if (!save && RaHardcore.on()) { close(); pops.hardcoreRefused(Str.ingame_hardcore_off_load); return }
        closing { taken -> if (save) play.saveTo(slot, taken) else play.loadFrom(slot, taken) }
    }

    override fun undo(save: Boolean) {
        close()
        play.hotkey(if (save) HotkeyAction.UndoSave else HotkeyAction.UndoLoad)
    }

    override fun openGameSettings() { ui.screen = PauseScreen.GameSettings(play.saveName) }
    override fun pictureChanged() = play.picture.picked(play.videoNow())
    override fun closeGameSettings() {
        play.applySettings()
        reloadControls()
        backTo(MenuRow.GameSettings)
    }
    override val gameSettingsLabel: String get() = GameSettingsModel(platform).summary(play.saveName).label

    override fun openPaks() { ui.screen = PauseScreen.Paks(play.saveName) }
    override fun closePaks() { reloadControls(); backTo(MenuRow.Paks) }
    override val paksLabel: String get() = PakSummary.label(words, controls.paksIn())

    override fun openCheats() {
        val keys = controls.hotkeys
        val xbox = platform.padRules.let { it.xboxLetters(it.builtIn()) }
        val gameShark = keys.keys[HotkeyAction.GameShark]?.let { hotkeyKey(words, keys.button, xbox) + " + " + hotkeyKey(words, it, xbox) }
        ui.screen = PauseScreen.Cheats(CheatsGame(ui.title, play.saveName, play.cheatKeys), gameShark)
    }
    override fun closeCheats() { play.sendCheats(); backTo(MenuRow.Cheats) }
    override fun pressGameShark() {
        play.sendCheats()
        close()
        controls.pressGameShark(GAMESHARK_PRESS_MS)
    }

    override fun openAchievements() { ui.screen = PauseScreen.Achievements() }
    override fun closeAchievements() { if (direct) close() else backTo(MenuRow.Achievements) }
    override fun closeSignIn() = close()

    override fun reset() {
        ui.screen = null
        play.reset { close() }
    }
    override fun quit() { ui.screen = null; shell.quit() }
    override fun prepareQuit() { prepare.skip(); shell.quit() }
    override val quitLabel: String get() = word(controls.hotkeys.quitTo.menuRow)

    override fun backToMenu(from: MenuRow) { ui.screen = PauseScreen.Menu(from) }
    private fun backTo(from: MenuRow) { if (isOpen) backToMenu(from) }

    private fun reloadControls() {
        controls.reload()
        applyTouch(fresh = false)
    }

    private fun applyTouch(fresh: Boolean) {
        val t = touch ?: return
        val (w, h) = shell.screen()
        t.layer.resize(w.toFloat(), h.toFloat())
        t.apply(TouchStore(File(files, "controls/touch")).forGame(play.saveName.ifEmpty { null }), fresh, platform.connectedPads.pads().isNotEmpty())
        t.layer.setActive(active())
    }

    /** The fingers on the screen were the closing lid's. */
    fun touchTakenBack() { touch?.takenBack() }

    // ---- Hardcore ------------------------------------------------------------------------------------------

    // On: always (its locks, and the row to turn it off). Off: the row only where it can be turned on, signed in.
    override val hardcore: Boolean? get() = when {
        RaHardcore.on() -> true
        play.room || play.online?.let { RaHardcore.available(it) } != true || RaBridge.account.value == null -> null
        else -> false
    }
    override fun hardcoreRow() {
        if (RaHardcore.on()) { close(); hardcoreMidGame(false) } else ui.screen = PauseScreen.HardcoreOn
    }
    override fun hardcoreOn(restart: Boolean) {
        if (!restart) { backToMenu(MenuRow.Hardcore); return }
        close()
        hardcoreMidGame(true)
    }

    private fun hardcoreMidGame(on: Boolean) {
        // The core takes its CPU speed and VI timing only at a start, so such a play starts again fresh, in Hardcore.
        if (on && play.fasterThanN64) { play.restartInHardcore(); return }
        RaHardcore.setMidGame(on)
        if (on) { controls.stopMacros(); controls.setSlowMotion(false); controls.rewindRelease() } else pops.hardcoreOff()
        controls.applyRewind()
    }

    // ---- the restart question ------------------------------------------------------------------------------

    /** Values the question was asked for, by row: once each. */
    private val asked = HashMap<String, String>()
    private class Row(val id: String, val name: String, val value: String)

    /** The start-only rows whose saved value differs from the one the game started with. */
    private fun pendingAtStart(): List<Row> {
        val out = ArrayList<Row>()
        val was = play.videoAtStart
        val v = play.videoNow()
        for (k in VideoKey.entries) if (k in VideoKey.AT_START && v[k] != was[k]) out += Row("v:" + k.name, rowName(k.name), VideoChoices.label(words, k, v[k]))
        // A shader that takes the source size changes the resolution the game draws at, which is set only at the start.
        if (play.picture.parallel && v.int(VideoKey.Resolution) > 1 && v[VideoKey.Resolution] == was[VideoKey.Resolution] && play.shaderNative(v) != play.nativeAtStart)
            out += Row("v:Shader", word(Str.video_row_shader), Picture.valueLabel(words, v[VideoKey.Shader]))
        val e = play.emuNow()
        for (k in EmuKey.entries) {
            if (e[k] == play.emuAtStart[k]) continue
            // The Expansion Pak turned on comes at the next fresh start; turned off, the card asks to restart fresh.
            if (k == EmuKey.ExpansionPak && !PakPlay.asksRestart(play.emuAtStart[k], e[k], play.pakNeeded)) continue
            out += Row("e:" + k.name, rowName(k.name), EmuChoices.label(words, k, e[k]))
        }
        // A Transfer Pak's Game Boy game loads only when the game starts.
        play.transferAtStart?.let { started ->
            play.controlsStore.forGame(play.saveName).players.forEachIndexed { i, p ->
                val key = PakSummary.transferKey(p)
                if (key.isNotEmpty() && key != started[i]) out += Row("t:$i", word(Str.ingame_restart_tpak_row, i + 1), p.gbGame?.let { GameBoyFiles.title(it.name) }.orEmpty())
            }
        }
        val a = play.audioNow()
        play.audioAtStart?.let { start -> for (k in AudioKey.entries)
            if (k in AudioKey.AT_START && a[k] != start[k]) out += Row("a:" + k.name, rowName(k.name), AudioChoices.label(words, k, a[k])) }
        return out
    }

    /**
     * Resuming after Game settings changed a row read only at the start: asks once per change whether to restart. True
     * when the question is up instead of the game. In a room a restart would leave it: no question there.
     */
    private fun askRestart(): Boolean {
        if (play.gameStates == null || play.room) return false
        val rows = pendingAtStart()
        if (rows.all { asked[it.id] == it.value }) return false
        for (r in rows) asked[r.id] = r.value
        val names = rows.map { word(Str.ingame_restart_item, it.name, it.value) }
        val list = if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + word(Str.controls_list_and) + names.last()
        ui.screen = when {
            // A state of this 8 MB play can't load into 4 MB, so the card asks to restart fresh.
            rows.any { it.id == "e:" + EmuKey.ExpansionPak.name } -> PauseScreen.Restart(word(Str.pause_restart_pak_off_text), fresh = true)
            rows.all { it.id.startsWith("t:") } -> PauseScreen.Restart(word(Str.ingame_restart_tpak_only))
            else -> PauseScreen.Restart(word(if (names.size == 1) Str.ingame_restart_applies_one else Str.ingame_restart_applies_many, list))
        }
        return true
    }

    private fun rowName(key: String): String = when (key) {
        "Driver" -> Str.ingame_restart_row_driver; "Pacing" -> Str.ingame_restart_row_pacing; "Thermal" -> Str.ingame_restart_row_thermal
        "Supersample" -> Str.ingame_restart_row_supersample; "NativeTexLod" -> Str.ingame_restart_row_native_tex_lod
        "NativeTexRect" -> Str.ingame_restart_row_native_tex_rect; "Apps" -> Str.ingame_restart_row_apps; "Fps" -> Str.ingame_restart_row_fps
        "CpuCore" -> Str.ingame_restart_row_cpu_core; "ExpansionPak" -> Str.ingame_restart_row_expansion_pak; "RunAhead" -> Str.ingame_restart_row_run_ahead
        "FrameSkip" -> Str.ingame_restart_row_frame_skip; "Resolution" -> Str.ingame_restart_row_resolution; "Renderer" -> Str.ingame_restart_row_renderer
        "AsyncShaders" -> Str.ingame_restart_row_async_shaders
        "Widescreen" -> Str.ingame_restart_row_widescreen; "TexPack" -> Str.ingame_restart_row_tex_pack; "Overclock" -> Str.ingame_restart_row_overclock
        "Latency" -> Str.ingame_restart_row_latency; "ViRefresh" -> Str.ingame_restart_row_vi_refresh; "SaveType" -> Str.ingame_restart_row_save_type
        else -> null
    }?.let { word(it) } ?: key

    override fun restartNow() { ui.screen = null; play.restartForSettings(fresh = false) }
    override fun restartFresh() { ui.screen = null; play.restartForSettings(fresh = true) }
    override fun restartLater() = close()

    // ---- the cards -----------------------------------------------------------------------------------------

    override fun disconnectChoice(choice: DisconnectChoice) = cards.choose(choice)
    override fun newPadPick(player: Int) = cards.answer(player)
    override fun newPadSettings(settings: ConnectSettings) = play.controlsStore.saveConnecting(settings)
    override fun closeNoSpace() = close()

    /**
     * Something that couldn't be written ([need] bytes) on a full disk: the card over the paused game says so. False
     * (nothing shown) when there's room, so the failure was something else.
     */
    fun noSpace(what: NoSpace.What, need: Long, slot: String? = null): Boolean {
        if (need <= 0 || !play.playing) return false
        // The game's own save is written to Joey64's own files first (a picked data folder gets a copy).
        val folder = if (what == NoSpace.What.GameSave) null else DataFolders.current(platform).treeUri
        val picked = folder?.let { platform.storage.place(it) }
        val free = picked?.let { it.freeBytes ?: return false } ?: files.usableSpace
        if (!NoSpace.isFull(free, need)) return false
        val kind = if (picked == null) PlaceKind.Internal else PlaceKind.entries.firstOrNull { it.name == picked.kind } ?: PlaceKind.Named
        JLog.e(TAG, "not enough space: $what needs $need bytes, $kind storage has $free free")
        cards.putBack()
        if (!isOpen && !open(force = true)) return false
        ui.screen = PauseScreen.NoSpace(NoSpace.text(words, what, slot, picked?.name ?: word(Str.storage_internal), kind, free, need))
        return true
    }

    // ---- netplay -------------------------------------------------------------------------------------------

    override val inRoom: Boolean get() = play.room
    override val netLine: String? get() = room?.waiting(pops)
    override fun netMenu() { open() }
    override fun netCarryOn() = close()
    override fun netLeave() { JLog.i(TAG, "netplay: leaving the room"); quit() }

    // ---- the stats -----------------------------------------------------------------------------------------

    fun stepStats() {
        val o = onScreenStore.update { it.copy(stats = it.nextStats) }
        ui.onScreen = o
        stats.apply(o)
        pops.pop("stats", InGamePopup.Kind.Stats, word(Str.ingame_stats_label), word(o.stats.label), word(o.stats.detail), stayMs = 2_000)
    }

    /** The stats' THIS GAME: the settings that change how this play runs, only those not at their default. */
    private fun settingsInUse(): List<GameSetting> = buildList {
        fun row(name: StrId, value: String) = add(GameSetting(word(name), value))
        val v = play.picture.video
        val res = if (play.room) 1 else if (play.picture.parallel) play.picture.upscale?.removeSuffix("x")?.toIntOrNull() ?: 1 else v.int(VideoKey.Resolution)
        if (res > 1) add(GameSetting(word(Str.stats_game_resolution), "${res}x", key = GameSetting.RESOLUTION))
        if (!play.room) {
            play.envView("N64_RUNAHEAD")?.toIntOrNull()?.coerceIn(0, 4)?.takeIf { it > 0 }?.let { row(Str.stats_game_run_ahead, "$it") }
            when (play.envView("N64_FRAMESKIP")) {
                "2" -> row(Str.stats_game_frame_skip, word(Str.stats_game_when_behind))
                "1" -> row(Str.stats_game_frame_skip, word(Str.stats_game_every_other))
            }
        }
        play.picture.shape?.let { (w, h) -> row(Str.stats_game_widescreen, "$w:$h") }
        if (play.fpsCode) row(Str.stats_game_60fps, word(Str.common_on))
        val shader = play.picture.shader
        if (shader == null) row(Str.stats_game_shader, word(Str.common_off))
        else if (shader != VideoKey.Shader.default) row(Str.stats_game_shader, if (Slang.isSlang(shader)) Slang.name(shader) else Picture.valueLabel(words, shader))
        val clock = play.emuAtStart[EmuKey.Overclock]
        if (clock != EmuKey.Overclock.default && !play.overclockSetAside)
            row(Str.stats_game_overclock, EmuChoices.overclock.firstOrNull { it.value == clock }?.label(words) ?: clock)
    }

    private companion object {
        const val TAG = "Joey64Play"
        const val GAMESHARK_PRESS_MS = 1_000L
        /** GameStartFailed's code for a room its host closed. */
        const val NET_HOST_CLOSED = 8
    }
}
