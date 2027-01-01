package com.joeysretro.joey64.game

import com.joeysretro.joey64.DiskFixes
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.Plurals
import com.joeysretro.joey64.RecentlyPlayed
import com.joeysretro.joey64.RomFiles
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.achievements.RaBridge
import com.joeysretro.joey64.achievements.RaCache
import com.joeysretro.joey64.achievements.RaHardcore
import com.joeysretro.joey64.audio.AudioKey
import com.joeysretro.joey64.audio.AudioSettings
import com.joeysretro.joey64.audio.AudioStore
import com.joeysretro.joey64.cheats.CheatLists
import com.joeysretro.joey64.cheats.CheatLogic
import com.joeysretro.joey64.cheats.GameCheats
import com.joeysretro.joey64.controls.ControlsStore
import com.joeysretro.joey64.controls.GameBoyFiles
import com.joeysretro.joey64.controls.HotkeyAction
import com.joeysretro.joey64.controls.Pak
import com.joeysretro.joey64.controls.PakDb
import com.joeysretro.joey64.controls.PakSummary
import com.joeysretro.joey64.controls.Vibrators
import com.joeysretro.joey64.emulation.CountPerOpOne
import com.joeysretro.joey64.emulation.EmuApply
import com.joeysretro.joey64.emulation.EmuKey
import com.joeysretro.joey64.emulation.EmuSettings
import com.joeysretro.joey64.emulation.EmuStore
import com.joeysretro.joey64.emulation.ExpansionPak
import com.joeysretro.joey64.emulation.PakPlay
import com.joeysretro.joey64.host.GameHost
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.ingame.InGamePopup
import com.joeysretro.joey64.launcher.ingame.InGameUiModel
import com.joeysretro.joey64.launcher.ingame.PauseActions
import com.joeysretro.joey64.launcher.library.RomByteOrder
import com.joeysretro.joey64.launcher.library.RomHeader
import com.joeysretro.joey64.launcher.library.RomReader
import com.joeysretro.joey64.launcher.storage.BiosSync
import com.joeysretro.joey64.launcher.storage.DataFolderMove
import com.joeysretro.joey64.launcher.storage.DataFolders
import com.joeysretro.joey64.launcher.storage.SaveNames
import com.joeysretro.joey64.launcher.storage.SrmSync
import com.joeysretro.joey64.netplay.NetplayWords
import com.joeysretro.joey64.netplay.RollbackCap
import com.joeysretro.joey64.netplay.RoomCodes
import com.joeysretro.joey64.platform.OnlineEnv
import com.joeysretro.joey64.saves.NoSpace
import com.joeysretro.joey64.saves.SaveBackups
import com.joeysretro.joey64.saves.SavesOptions
import com.joeysretro.joey64.saves.SavesStore
import com.joeysretro.joey64.states.FramePicture
import com.joeysretro.joey64.states.GameStates
import com.joeysretro.joey64.states.StateSlots
import com.joeysretro.joey64.video.ExtrasOn
import com.joeysretro.joey64.video.GameCrop
import com.joeysretro.joey64.video.GameExtras
import com.joeysretro.joey64.video.GameTrim
import com.joeysretro.joey64.video.PictureStore
import com.joeysretro.joey64.video.SlangStore
import com.joeysretro.joey64.video.TexPacks
import com.joeysretro.joey64.video.VideoApply
import com.joeysretro.joey64.video.VideoChoices
import com.joeysretro.joey64.video.VideoKey
import com.joeysretro.joey64.video.VideoSettings
import com.joeysretro.joey64.video.VideoStore
import com.joeysretro.joey64.voice.SpeechModels
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * What a play does between the shell and the host: MainActivity's start,
 * settings, saves, states and hotkeys over [JoeyPlatform] and [GameHost],
 * with no window, activity or signal in it. The order of a start is
 * [GameSession]'s, which calls this as its [GameSession.Work].
 *
 * The session thread runs everything here but [states] (save states, the
 * data folder's copy of the save RAM) and [io] (pictures), as MainActivity
 * splits it. Methods that answer whether something was saved wait for it.
 */
class GamePlay(
    internal val platform: JoeyPlatform,
    internal val launch: GameLaunch,
    internal val host: GameHost,
    internal val shell: Shell,
    internal val ticker: Ticker,
    private val states: Executor,
    io: Executor,
    vibrators: Vibrators? = null,
    /** RetroAchievements and the cheat lists; null plays without either. */
    internal val online: OnlineEnv? = null,
    /** What is drawn over the game; null: nothing can be, and the game plays with no menu, pop-up or card. */
    ui: InGameUiModel? = null,
) : GameSession.Work {
    /** What only the shell knows. */
    interface Shell {
        fun core(): File?
        /** The screen the game is on, as the player sees it: width, height. */
        fun screen(): Pair<Int, Int>
        /** Runs [run] on the session thread. */
        fun post(run: () -> Unit)
        /** The Quit hotkey, or the menu's row. */
        fun quit()
        /** The play goes on in a new one ([next]): a setting that is read only at the start, or Hardcore. */
        fun restart(next: GameLaunch) {}
        /** The renderer hasn't shown a picture yet and may be what ends the process ([rendererWorks] says when it has). */
        fun rendererOnTrial(): Boolean = false
        fun about(): About = About()
        /**
         * The controllers that are here at the start are known. A shell that answers no calls [GamePlay.padsRead] once they
         * are: until then nobody is told that a controller is missing.
         */
        fun padsRead(): Boolean = true
    }

    /** The device, for the stats overlay. */
    data class About(val device: String = "", val driver: String = "", val density: Float = 1f)

    /** Why the game didn't start, for the shell's message; null while it may. */
    var refused: String? = null
        private set
    /** GameStartFailed's reason for [refused], when it has one of its own. */
    var refusedNeed: Need? = null
        private set
    enum class Need { Bios, Cart, Unreadable }
    /** The core's code for a room that ended under the play (GameStartFailed.netEnded); 0: none did. */
    var netEnded = 0
        internal set

    private val files = platform.dirs.files
    private val cache = platform.dirs.cache
    private val saves = File(files, "saves")
    internal val room = launch.trusted && (launch.netplayHost != null || launch.netplayJoin != null)
    val saveName: String = saveNameOf(launch)
    /** The MD5 the launcher gave, before the ROM is read. */
    val knownMd5 = launch.md5?.takeIf { it.isNotEmpty() } ?: launch.knownMd5?.takeIf { it.isNotEmpty() }

    private var emu = EmuSettings.DEFAULTS
    private var opts = SavesOptions()
    internal var audioAtStart: AudioSettings? = null
        private set
    private var reserved = false
    internal var gone = false
        private set
    /** Off the screen (the session's pause); the menu's and the Pause hotkey's are their own. */
    private var paused = false
    internal var quitting = false
        private set
    private var running = false
    /** A game is up and stays: what is over it may pause it. */
    internal val playing: Boolean get() = running && !quitting && !gone
    internal val savesOptions: SavesOptions get() = opts
    internal val emuAtStart: EmuSettings get() = emu
    internal var videoAtStart = VideoSettings.DEFAULTS
        private set
    /** The shader took the source size at the start, so the game draws at 1x. */
    internal var nativeAtStart = false
        private set

    /** The game's MD5 (.z64 order), known once it was read. */
    var md5: String? = knownMd5
        private set

    internal val pops = GamePops(platform.words, ui, host, ticker, { controls.hotkeys })
    internal val controlsStore = ControlsStore(File(files, "controls"))
    val picture: GamePicture = GamePicture(platform, host, io, shell::post, shell::screen, { gone }, { listOfNotNull(saveName, launch.title) }).also { it.pops = pops }
    val controls: GameControls = GameControls(
        host, controlsStore, platform.padRules, platform.connectedPads::byId,
        { platform.connectedPads.pads() }, platform.kv("sticks"), ticker,
        object : GameControls.Play {
            override fun inGame() = running
            override fun quitting() = quitting
            override fun shown() = !paused
            override fun menuOpen() = menu?.isOpen == true
            /** With no menu to show, its button stops the game and lets it go on. */
            override fun openMenu() { menu?.open() ?: controls.togglePause() }
            override fun hotkey(action: HotkeyAction) = this@GamePlay.hotkey(action)
            override fun volume(step: Int) = stepVolume(step)
            override fun refused(action: HotkeyAction) { JLog.i(TAG, "$action: off in Hardcore"); pops.hardcoreRefused(action) }
            override fun macroRefused() = pops.hardcoreRefused(Str.ingame_hardcore_off_macros)
            override fun blocked(action: HotkeyAction) = menu?.blocked(action) ?: (NetplayWords.blockedLine(action) != null)
            override fun pauseHeldBack(retry: () -> Unit) = menu?.heldBack(retry) == true
            override fun room() = room
            override fun devStart() = launch.dev != null
        },
        vibrators, log = { JLog.i(TAG, it) },
    )
    private val menuModel = ui
    private val menu: GameMenu? = ui?.let { GameMenu(this, it) }
    /** The rows of what is over the game, for the shell that draws it. */
    val actions: PauseActions? get() = menu
    init { controls.shows = pops; controls.cards = menu?.cards }

    override fun menuOpen() = menu?.isOpen == true
    /** Back, and a frontend's own way to the menu. */
    fun openMenu() { menu?.open() }
    fun openTap(t: InGameUiModel.Tap) { menu?.openTap(t) }
    /** The fingers on the screen turned out to be the closing lid's. */
    fun touchTakenBack() { menu?.touchTakenBack() }
    /** The controllers of the start are known now ([Shell.padsRead]). */
    fun padsRead() { menu?.cardsAtStart() }

    // ---- before the core ---------------------------------------------------------------------------------

    override fun reserve(): Boolean {
        reserved = DataFolderMove.openGame()
        if (!reserved) refused = "Joey64 is moving its data folder"
        return reserved
    }

    override fun stores() {
        GameStates.commitAllLater(platform)
        val video = File(files, "video")
        emu = EmuStore(File(files, "emulation"), video).forGame(saveName)
        picture.video = VideoStore(video).forGame(saveName)
        videoAtStart = picture.video
        opts = SavesStore(File(files, SavesStore.DIR)).read()
    }

    override fun settingsEnv(): Map<String, String> {
        val low = AudioStore(File(files, "audio")).forGame(saveName).latencyMode == 1
        return VideoApply.of(picture.video, true, audioLow = low).env + EmuApply.of(emu, true, room = room).env
    }

    /** The parallel-RDP Resolution this start asks for (dev opts, else Settings › Video), for the GPU switches. */
    fun upscale(): Int = launch.dev?.opts?.split(',')?.map { it.split('=', limit = 2) }
        ?.firstOrNull { it.size == 2 && it[0].trim() == CoreOptions.UPSCALE_KEY }?.get(1)?.trim()?.removeSuffix("x")?.toIntOrNull()
        ?: picture.video.int(VideoKey.Resolution)

    /** Settings › Video's Renderer for this game. */
    fun rendererPick(): String = picture.video[VideoKey.Renderer]

    override fun coreOptions(options: CoreOptions, env: GameEnv, parallel: Boolean) {
        picture.parallel = parallel
        platform.kv("device").edit().putString("renderer", if (parallel) "parallel" else if (VideoApply.glide64(picture.video, false)) "glide64" else "gliden64")
            .putBoolean("smoother", env.view("N64_SMOOTHER") == "1").apply()
        val video = picture.video
        val slang1x = parallel && !room && video.int(VideoKey.Resolution) > 1 && shaderNative(video)
        nativeAtStart = slang1x
        if (slang1x) JLog.i(TAG, "shader: ${video[VideoKey.Shader]} takes the source size, so the game draws at native 1x for it")
        val apply = VideoApply.of(video, parallel)
        options.setAll(apply.coreOptions, native1x = slang1x)
        if (parallel) picture.upscale = if (room || slang1x) "1x"
            else options.capUpscaling(CoreOptions.UPSCALE_KEY, apply.coreOptions[CoreOptions.UPSCALE_KEY] ?: "1x")
        for ((k, v) in options.setDevOpts(launch.dev?.opts)) if (k == CoreOptions.UPSCALE_KEY && parallel && !room) picture.upscale = v
        picture.gameCode = GameCrop.keyOf(launch.gameCode, launch.md5)
        launch.dev?.cheats?.split(';')?.filter { it.isNotBlank() }?.forEach { host.addCheat(it) }
        this.options = options
    }
    private var options: CoreOptions? = null

    /** [v]'s shader takes the source size: the game has to draw at native 1x for it. */
    internal fun shaderNative(v: VideoSettings) = SlangStore(platform).wantsNative(v[VideoKey.Shader], PictureStore(File(files, "video")))

    override fun loadCore(): Boolean {
        val core = shell.core() ?: run { refused = "no core in this install"; return false }
        val system = File(files, "system").apply { mkdirs() }
        saves.mkdirs()
        if (host.loadCore(core.absolutePath, system.absolutePath, saves.absolutePath)) return true
        refused = "the core ${core.name} didn't load"
        return false
    }

    // ---- Continue on Play ----------------------------------------------------------------------------------

    /** The state picked for a start from outside the library; null: a fresh start. */
    private var outsideLoad: String? = null

    /**
     * Settings › Saves › Continue on Play for a start from another app. Ask is asked by the shell before the play is made
     * ([StartPick]); one that couldn't ask goes on from what the question would have had first.
     */
    override fun outsideStart(answer: (Boolean) -> Unit) {
        if (launch.loadState == null && !room && !launch.hardcorePlay && saveName.isNotEmpty()) outsideLoad = try { StartPick.goOn(platform, opts, saveName, newStates()) }
            catch (e: Exception) { JLog.e(TAG, "Continue on Play: this game's states can't be read: $e"); null }
        picked = true
        answer(true)
    }
    private var picked = false

    /** This start once more, on another renderer: from the same place, not asked or picked for again. */
    fun again(): GameLaunch = if (picked && launch.outsideStart) launch.copy(loadState = askedLoad(), outsideStart = false) else launch

    private fun askedLoad(): String? = launch.loadState ?: outsideLoad

    /** Hardcore wanted and Continue asked for the auto or recovery state: the game starts fresh in Hardcore instead. */
    private fun hardcoreFresh(): Boolean = askedLoad().let { it == GameLaunch.STATE_AUTO || it == GameLaunch.STATE_RECOVERY } &&
        !launch.casualState && !room && online?.let { RaHardcore.wanted(it) } == true

    private fun startLoad(): String? = if (room || hardcoreFresh()) null else askedLoad()

    // ---- prepare -------------------------------------------------------------------------------------------

    private class Prepared(val rom: String, val disk: Boolean, val ddCart: String?, val header: RomHeader?,
                           val extras: ExtrasOn, val tpak: List<Pair<String, String>>?, val cheats: List<String>)
    private var prepared: Prepared? = null
    /** What the start has to say, shown once the game is up. */
    private val startPops = ArrayList<InGamePopup>()
    /** The game's file as the core reads it, for a restart. */
    private var romRead: String? = null
    internal var cheatKeys: List<String> = emptyList()
        private set
    private var extrasOn = ExtrasOn.NONE
    internal val fpsCode: Boolean get() = extrasOn.fps

    override fun prepare() {
        prepared = try { prepareGame() } catch (e: Exception) {
            JLog.e(TAG, "the game can't be got ready: " + e.stackTraceToString())
            refused = refused ?: "its file can't be read (${e.message ?: e.javaClass.simpleName})"
            refusedNeed = refusedNeed ?: Need.Unreadable
            null
        }
    }

    private fun prepareGame(): Prepared? {
        online?.let { RaHardcore.startPlay(it, casualState = startLoad() != null, netplay = room, asked = launch.hardcorePlay) }
        if (hardcoreFresh()) {
            JLog.i(TAG, "Hardcore: ${askedLoad()} not loaded, the game starts fresh")
            startPops += InGamePopup("hcfresh", InGamePopup.Kind.Hardcore, pops.word(Str.ingame_hardcore_label), pops.word(Str.ingame_hardcore_continue_fresh),
                pops.word(Str.ingame_hardcore_saves_load))
        }
        if (launch.wasHardcore) startPops += InGamePopup("hardcore", InGamePopup.Kind.HardcoreOff, pops.word(Str.ingame_hardcore_off_label),
            pops.word(Str.ingame_hardcore_off_casual), pops.word(Str.ingame_hardcore_off_restart))
        var rom = resolveRom() ?: run { refused = refused ?: "no N64 game in it"; refusedNeed = Need.Unreadable; return null }
        val disk = RomFiles.isDiskName(rom)
        if (disk) BiosSync.refresh(platform)
        val cart = if (disk) resolveDdCart() else null
        if (disk && cart == null && launch.ddCart != null) { refused = "the disk's cartridge didn't unpack"; refusedNeed = Need.Cart; return null }
        // A picked data folder's save RAM comes into files/saves, where the core reads it; then a copy of it is kept.
        SrmSync.pull(platform, saveName)
        SaveBackups.maybeBackUp(DataFolders.current(platform).space, saveName, opts.backups, opts.backupsKeep)
        unreadableSave()?.let { refused = "its save ${it.name} can't be read"; return null }
        var diskMd5: String? = null
        if (disk) try {
            val f = File(rom)
            DiskFixes.fixFor(f, knownMd5)?.let { (m, fix) ->
                diskMd5 = m
                val work = if (f.canonicalPath.startsWith(cache.canonicalPath + File.separator)) f
                    else File(diskFolder(), f.name).also { f.copyTo(it, true); rom = it.absolutePath }
                JLog.i(TAG, DiskFixes.apply(fix, work, File(saves, "${f.name}.disk_save")))
            }
        } catch (e: Exception) { JLog.e(TAG, "64DD: disk fix failed: $e") }
        md5 = knownMd5 ?: diskMd5 ?: File(rom).inputStream().buffered(256 * 1024).use {
            if (disk) RomReader.readDisk(it)?.md5 else RomReader.read(it)?.md5
        }
        romRead = rom
        val header = readHeader(if (disk) cart.orEmpty() else rom)
        cheatKeys = listKeys(header)
        val cheats = if (saveName.isEmpty()) emptyList() else GameCheats(saveName, DataFolders.current(platform).space).read().codeLines()
        return Prepared(rom, disk, cart, header, extras(header), if (disk) null else transferPak(), cheats)
    }

    /**
     * The game's save, when it's there and can't be read: the core would take it for a game never saved, and write a new
     * one over it at the first save.
     */
    private fun unreadableSave(): File? = SaveNames.names(saveName).map { File(saves, it) }.firstOrNull { f ->
        f.exists() && try { f.inputStream().use { it.read() }; false } catch (e: IOException) { JLog.e(TAG, "saves: ${f.name}: $e"); true }
    }

    /** The game as the core reads it: its own file when that is a plain ROM, else unpacked to the cache. */
    private fun resolveRom(): String? {
        if (launch.trusted) launch.romPath?.let { return it.takeIf { File(it).isFile } }
        val given = File(launch.rom ?: return null)
        if (!given.isFile) { refused = "there is no such file"; return null }
        val head = given.inputStream().use { it.readNBytes(4) }
        if (!RomFiles.isDiskName(given.name) && RomFiles.isRom(head)) return given.absolutePath
        val out = File(cache, "current.rom")
        val inner = RomFiles.extract(given, out, given.name) ?: return null
        if (inner.isNotEmpty()) JLog.i(TAG, "ROM $inner from archive ${given.name}")
        return placeDisk(inner.ifEmpty { given.name }, out)
    }

    private fun diskFolder() = File(cache, "dd").apply { mkdirs(); listFiles()?.forEach { it.delete() } }

    /** A 64DD disk goes to cache/dd/<save name>.<ext>: the core names the disk's save after the disk's file. */
    private fun placeDisk(name: String, out: File): String {
        if (!RomFiles.isDiskName(name) || saveName.isEmpty()) return out.absolutePath
        val ext = name.substringAfterLast('.')
        if (ext != ext.lowercase()) {
            val old = File(saves, "$saveName.$ext.disk_save"); val now = File(saves, "$saveName.${ext.lowercase()}.disk_save")
            if (old.isFile && !now.exists() && old.renameTo(now)) JLog.i(TAG, "64DD: disk save ${old.name} renamed ${now.name}")
        }
        val disk = File(diskFolder(), "$saveName.${ext.lowercase()}")
        if (!out.renameTo(disk)) { out.copyTo(disk, true); out.delete() }
        return disk.absolutePath
    }

    private fun resolveDdCart(): String? {
        val given = File(launch.ddCart ?: return null)
        val out = File(cache, "dd-cart.rom")
        return try { RomFiles.extract(given, out, given.name)?.let { out.absolutePath } }
            catch (e: Exception) { JLog.e(TAG, "64DD cartridge ${given.name}: $e"); null }
    }

    private fun readHeader(rom: String): RomHeader? = if (rom.isEmpty()) null else try {
        val buf = File(rom).inputStream().use { it.readNBytes(0x40) }
        if (buf.size < 0x40) throw IOException("short ROM")
        (RomByteOrder.of(buf) ?: throw IOException("not an N64 ROM")).toBigEndian(buf, buf.size)
        RomReader.parseHeader(buf)
    } catch (e: Exception) { JLog.e(TAG, "can't read the ROM header: $e"); null }

    private fun listKeys(h: RomHeader?): List<String> = try { h?.let { CheatLogic.keys(CheatLogic.keyOf(it)) } ?: emptyList() }
        catch (e: Exception) { JLog.e(TAG, "cheats: can't key the ROM header: $e"); emptyList() }

    /** The widescreen and 60 fps codes this play uses. */
    private fun extras(h: RomHeader?): ExtrasOn {
        val v = picture.video
        fun lists(): ExtrasOn {
            val keys = listKeys(h)
            if (keys.isEmpty()) return ExtrasOn.NONE
            if (room) return ExtrasOn.NONE.copy(log = "off in a netplay room")
            if (v[VideoKey.Widescreen] == "off" && v[VideoKey.Fps] == "off") return ExtrasOn.NONE
            val env = online ?: return ExtrasOn.NONE.copy(log = "no lists here")
            val lists = kotlinx.coroutines.runBlocking { CheatLists(env).sourcesForGame(keys, download = false) }
                ?: return ExtrasOn.NONE.copy(log = "lists not downloaded")
            return ExtrasOn.of(GameExtras.from(lists, keys.first()), v, RaHardcore.on())
        }
        return ExtrasOn.withOwnMode(lists(), h?.gameCode, v, RaHardcore.on())
    }

    /** Each player's Game Boy game and save for the Transfer Pak, four pairs by port; null: no player has one. */
    private fun transferPak(): List<Pair<String, String>>? {
        if (saveName.isEmpty()) return null
        val players = ControlsStore(File(files, "controls")).forGame(saveName).players
        val tags = GameBoyFiles.tagsFor(players, GameBoyFiles.keptTags(platform))
        GameBoyFiles.keepTags(platform, players.map { p -> p.gbGame?.name?.takeIf { p.pak == Pak.Transfer } }, tags)
        return players.mapIndexed { i, p ->
            val game = p.gbGame
            if (p.pak != Pak.Transfer || game == null) return@mapIndexed "" to ""
            val rom = GameBoyFiles.copyGame(platform, game.uri, game.name, File(cache, "tpak/p${i + 1}").apply { mkdirs() })
            val ram = rom?.let { GameBoyFiles.saveCopy(platform, saveName, game.name, p.gbSave?.uri, i + 1, tags[i]) { SrmSync.retire(platform, it) } }
            // Never with another save in its place: this player's Transfer Pak is empty this play.
            if (rom == null || ram == null) { JLog.e(TAG, "Transfer Pak, player ${i + 1}: ${game.name} or its save can't be read, empty this play"); return@mapIndexed "" to "" }
            JLog.i(TAG, "Transfer Pak, player ${i + 1}: ${game.name}, playing ${ram.name}")
            rom.absolutePath to ram.absolutePath
        }.takeIf { l -> l.any { it.first.isNotEmpty() } }
    }

    // ---- launch --------------------------------------------------------------------------------------------

    override fun launch(env: GameEnv, options: CoreOptions): Boolean {
        val p = prepared ?: return false
        prepared = null
        val hc = RaHardcore.on()
        host.setDdCart(p.ddCart ?: "")
        // RetroAchievements hashes a disk as the whole file: the dump's MD5, before any DiskFixes bytes.
        host.setDiskHash(if (p.disk) md5 ?: "" else "")
        host.setTransferPak(Array(4) { p.tpak?.get(it)?.first ?: "" }, Array(4) { p.tpak?.get(it)?.second ?: "" })
        gameEnv = env
        extrasOn = p.extras
        transferAtStart = if (p.disk) null else controlsStore.forGame(saveName).players.map { PakSummary.transferKey(it) }
        controls.begin(saveName, md5, platform.assets, options)
        applyCheats(p, hc)
        audioAtStart = applyAudio()

        val code = p.header?.gameCode
        picture.shape = p.extras.shape
        picture.gameCode = GameCrop.keyOf(code, md5)
        val trim = GameTrim.of(code)
        host.setTrimFixed(trim?.get(0) ?: 0, trim?.get(1) ?: 0, trim?.get(2) ?: 0, trim?.get(3) ?: 0, trim != null)
        picture.applyDisplay()
        picture.apply()
        JLog.i(TAG, "widescreen / 60 fps: ${p.extras.log}")

        emulationOptions(options, code, hc, p.extras.fps)
        online?.let { RaBridge.init(it); RaBridge.gameStarting() }
        val pack = if (picture.parallel && platform.caps.video.texturePacks) p.header?.packName?.takeIf { it.isNotEmpty() }?.let {
            try { GameTexPack.setUp(platform, it, videoAtStart[VideoKey.TexPack]) } catch (e: Exception) { JLog.e(TAG, "texture packs: ${e.stackTraceToString()}"); null }
        } else null
        pack?.let { startPops += it.pop }
        packPicture = pack?.picture
        val memMb = platform.ports.device.totalMemBytes() shr 20
        env.apply(GameEnv.phase2(launch.dev?.env, GameEnv.Phase2(
            texPackDir = pack?.dir?.path, texPackWarm = pack?.warm?.path, texPackMb = pack?.dir?.let { TexPacks.bufferMb(memMb) },
            room = room, netplayGateway = if (room) online?.network?.gateway() else null,
            // How many inputs ahead this device can guess: the room picks rollback or its shared delay from it.
            rollbackCap = if (room) RollbackCap.of(memMb, RollbackCap.maxCpuMhz(), platform.kv("device").getString("gpu_family", null)) else null,
            stateRingDir = md5?.takeIf { launch.stateRing && !room }?.let { File(files, "states/ring/$it").path },
            gameCode = code?.takeIf { p.header.codeFromTable },
            drcList = blockList(p.header).path,
            mouse = PakDb.mouse(md5),
            cacheHome = cache.path,
            vruModel = SpeechModels.forCode(code)?.takeIf { SpeechModels.ready(files, it) }?.let { SpeechModels.dir(files, it).path },
        )))
        if (host.loadGame(p.rom, saveName, false)) return true
        refused = "the core refused it"
        return false
    }

    /** Where a picture of the game with its texture pack goes, a minute in; null: it has one, or no pack. */
    private var packPicture: File? = null
    private fun takePackPicture() {
        val to = packPicture ?: return
        if (paused || controls.paused || menuOpen()) { once("packshot", PACK_SHOT_AGAIN_MS) { takePackPicture() }; return }
        packPicture = null
        onStates {
            val png = host.captureFrame(1_500)?.let { FramePicture.encodePng(it, 640) } ?: return@onStates
            to.parentFile?.mkdirs()
            File(to.path + ".part").let { it.writeBytes(png); it.renameTo(to) }
        }
    }

    private var gameEnv: GameEnv? = null
    internal fun envView(key: String): String? = gameEnv?.view(key)
    /** Each player's Transfer Pak as the game started with it. */
    internal var transferAtStart: List<String>? = null
        private set

    private fun applyCheats(p: Prepared, hc: Boolean) {
        if (saveName.isEmpty()) return
        host.setHardcoreCodes(listOfNotNull(p.extras.widescreenLine).toTypedArray())
        if (room) {
            JLog.i(TAG, "cheats: ${p.cheats.size} left on, not used in a netplay room")
            if (RoomCodes.says(true, p.cheats, videoAtStart[VideoKey.Widescreen], videoAtStart[VideoKey.Fps]))
                startPops += InGamePopup("npcodes", InGamePopup.Kind.NetBlocked, pops.word(Str.ingame_netplay_room_label), pops.word(Str.ingame_netplay_codes_off),
                    pops.word(Str.ingame_netplay_same_game))
            return
        }
        if (hc) {
            p.extras.widescreenLine?.let { host.addCheat(it) }
            if (p.cheats.isNotEmpty()) {
                JLog.i(TAG, "cheats: ${p.cheats.size} left on, not used in Hardcore")
                startPops += InGamePopup("hccheats", InGamePopup.Kind.Hardcore, pops.word(Str.ingame_hardcore_label),
                    platform.words.plural(Plurals.ingame_hardcore_cheats_off, p.cheats.size, p.cheats.size), pops.word(Str.ingame_hardcore_cheats_casual))
            }
            return
        }
        val lines = RoomCodes.lines(false, p.cheats, p.extras.codeLines)
        for (l in lines) host.addCheat(l)
        JLog.i(TAG, "cheats: ${lines.size} on")
    }

    /** Settings › Emulation: Overclock, CPU core, Expansion Pak (never Off for a game that needs it). Dev opts win. */
    private fun emulationOptions(options: CoreOptions, code: String?, hc: Boolean, fps: Boolean) {
        val hangs = CountPerOpOne.hangs(code)
        val needed = ExpansionPak.needed(code)
        pakNeeded = needed
        // Hardcore plays run at Normal speed whatever Overclock says, and with Auto VI refresh.
        val drops = EmuApply.hardcoreDrops(emu)
        fasterThanN64 = !hc && (drops && !hangs || emu[EmuKey.ViRefresh].toIntOrNull() != null && !room)
        overclockSetAside = drops && (hc || hangs)
        if (drops && hc) startPops += InGamePopup("hcoverclock", InGamePopup.Kind.Hardcore, pops.word(Str.ingame_hardcore_label),
            pops.word(Str.ingame_hardcore_overclock_off), pops.word(Str.ingame_hardcore_overclock_line))
        val off = emu[EmuKey.ExpansionPak] == "off" && !needed
        val fromState = startLoad() != null
        // A start from a state of an 8 MB play keeps 8 MB though the setting is Off (PakPlay).
        val marker = PakPlay.marker(files, saveName)
        val keepEight = !room && PakPlay.keepEight(off, fromState, marker.exists())
        if (keepEight) JLog.i(TAG, "Expansion Pak: off for this game, but this start loads a state of an 8 MB play: 8 MB until a fresh start")
        if (!room) try {
            when (PakPlay.markAfter(!off || keepEight, fromState)) {
                true -> { marker.parentFile?.mkdirs(); if (!marker.exists()) marker.writeText("8") }
                false -> marker.delete()
                null -> {}
            }
        } catch (e: IOException) { JLog.e(TAG, "Expansion Pak marker: $e") }
        val apply = EmuApply.of(emu, needed || keepEight, hc, room = room, gameCode = code)
        val dev = launch.dev?.opts
        options.setAll(apply.coreOptions, dev)
        // A 60 fps code makes the game's CPU work harder: counter factor 1, unless Overclock is set.
        if (fps && !apply.overclockSet && !hangs && dev?.contains(COUNT_PER_OP) != true) options.set(COUNT_PER_OP, "1")
        JLog.i(TAG, "emulation ($code): ${apply.coreOptions}")
    }

    internal var pakNeeded = false
        private set
    /** Overclocked, or with a VI refresh of its own: Hardcore turned on needs a new start. */
    internal var fasterThanN64 = false
        private set
    internal var overclockSetAside = false
        private set

    /** The recompiler's block list, one file a game, started from the shipped one. */
    private fun blockList(h: RomHeader?): File {
        val list = File(File(files, "blocklists").apply { mkdirs() }, "$saveName.txt")
        val key = listKeys(h).firstOrNull()
        if (!list.exists() && key != null) try {
            val part = File(list.path + ".part")
            platform.assets.open("blocklists/$key.txt").use { i -> part.outputStream().use { o -> i.copyTo(o) } }
            if (part.renameTo(list)) JLog.i(TAG, "block list: started from the shipped list for $key")
        } catch (e: java.io.FileNotFoundException) { // none shipped for this game
        } catch (e: Exception) { JLog.e(TAG, "block list: shipped list for $key: $e") }
        return list
    }

    // ---- running -------------------------------------------------------------------------------------------

    private var st: GameStates? = null
    internal val gameStates: GameStates? get() = st
    @Volatile private var startLoadFailed = false
    private var raCache: RaCache? = null
    private val timers = HashMap<String, Ticker.Handle>()
    private var startedAt = 0L
    private var startedMs = 0L
    private var drawnAtStart = 0

    private fun newStates() = GameStates(platform, saveName, host = { host })

    override fun started() {
        running = true
        startedAt = System.currentTimeMillis(); startedMs = nowMs()
        drawnAtStart = host.framesDrawn()
        if (!picture.parallel) {
            val gl = host.glInfo().split('|', limit = 2)
            platform.kv("device").edit().putString("report_gl", gl[0]).putString("report_glver", gl.getOrNull(1).orEmpty()).apply()
        }
        online?.let { env -> raCache = RaCache(env).also { RaBridge.listeners += it } }
        every("saveram", SAVE_RAM_POLL_MS) { checkSaveRam() }
        if (saveName.isNotEmpty()) st = newStates()
        menu?.begin(online, startPops)
        startPops.clear()
        if (packPicture != null) once("packshot", PACK_SHOT_MS) { takePackPicture() }
        val states = st ?: return
        startLoad()?.let { which ->
            onStates {
                val recovery = which == GameLaunch.STATE_RECOVERY
                if (recovery) recoveryTry()
                startLoadFailed = !when {
                    which == GameLaunch.STATE_AUTO -> states.load(StateSlots.AUTO)
                    recovery -> states.loadRecovery()
                    else -> which.removePrefix(GameLaunch.STATE_SLOT).toIntOrNull()?.let { states.load(it) } ?: false
                }
                if (startLoadFailed) JLog.e(TAG, "states: $which didn't load, the game started from power-on")
                else if (recovery) { val from = host.framesDrawn(); shell.post { recoveryPlays(from) } }
            }
        }
        onStates { recordRecent() }
        every("srm", SRM_PUSH_MS) { onStates { SrmSync.push(platform, saveName) } }
        if (room) return
        val minutes = opts.recoveryMinutes
        if (minutes > 0) every("recovery", minutes * 60_000L) {
            if (!paused && !controls.paused && !menuOpen() && !quitting) onStates { keepRecovery(states, "periodic") }
        } else onStates { states.clearRecovery() }
    }

    // A recovery state is offered once if the game goes down with it (StartPick.recoveryTried). What a renderer that never
    // showed a picture takes down is not the state's doing: its turn is only written once the renderer has shown one.
    private val tryLock = Any()
    private var tryDue = 0L
    private fun recoveryTry() {
        val at = StartPick.recoveryAt(platform, saveName)
        synchronized(tryLock) {
            val open = shell.rendererOnTrial()
            tryDue = if (open) at else 0L
            if (!open) StartPick.recoveryTried(platform, saveName, at)
        }
    }

    /** Any thread: the renderer has shown a picture. */
    fun rendererWorks() = synchronized(tryLock) { StartPick.recoveryTried(platform, saveName, tryDue); tryDue = 0L }

    /** Pictures for a while since the state went in, [from] on: it is good. */
    private fun recoveryPlays(from: Int) {
        if (gone || quitting) return
        once("recoverygood", RECOVERY_GOOD_MS) {
            if (host.framesDrawn() - from >= RECOVERY_GOOD_FRAMES) synchronized(tryLock) { tryDue = 0L; StartPick.recoveryGood(platform, saveName) }
            else recoveryPlays(from)
        }
    }

    private fun every(name: String, ms: Long, run: () -> Unit) {
        timers[name] = ticker.after(ms) { if (!gone) { every(name, ms, run); run() } }
    }

    private fun once(name: String, ms: Long, run: () -> Unit) {
        timers[name] = ticker.after(ms) { if (!gone) run() }
    }

    internal fun onStates(job: () -> Unit) = states.execute {
        try { job() } catch (e: Exception) { JLog.e(TAG, "states: " + e.stackTraceToString()) }
    }

    /** Runs [job] on the state thread and waits for its answer; [late] when it isn't there in [ms] or failed. */
    private fun <T> waitStates(ms: Long, late: T, job: () -> T): T {
        val task = FutureTask(job)
        states.execute(task)
        return try { task.get(ms, TimeUnit.MILLISECONDS) } catch (e: Exception) { JLog.e(TAG, "states: no answer in $ms ms ($e)"); late }
    }

    private var saveRamWarned = false
    private fun checkSaveRam() {
        val failed = host.saveRamFailed()
        if (failed == 0L) { saveRamWarned = false; return }
        if (saveRamWarned || menuOpen()) return
        JLog.e(TAG, "saves: the game's save can't be written now ($failed bytes needed); trying again")
        saveRamWarned = true
        menu?.noSpace(NoSpace.What.GameSave, failed)
    }

    override fun pause(paused: Boolean) {
        this.paused = paused
        host.pause(paused)
        if (!paused) controls.rumbleChanged(host.rumble())
        menu?.shown(!paused)
    }
    /** Back on the screen with the menu open, or stopped by the Pause hotkey: closing that is what lets it go on. */
    override fun gpuLost() = pops.pop("gpulost", InGamePopup.Kind.Problem, pops.word(Str.ingame_gpu_lost_label), pops.word(Str.ingame_gpu_lost),
        pops.word(Str.ingame_gpu_lost_line))
    override fun shownPaused() { paused = false; menu?.shown(true) }
    /** The menu closed: the game goes on, unless it's off the screen or ending. */
    internal fun goOn() {
        if (paused || quitting) return
        host.pause(false)
        controls.rumbleChanged(host.rumble())
    }
    override fun pauseHeld() = controls.paused
    override fun releaseInputs() = controls.hidden()
    override fun startLoadFailed() = startLoadFailed
    override fun saveOnQuit() = opts.saveOnQuit

    // ---- the ending ----------------------------------------------------------------------------------------

    /** A state that had to be written and isn't on disk (yet): a play that ends so didn't end clean. */
    @Volatile private var stateLost = false

    /** nanoTime by which the process has to be gone; null: nothing presses. */
    @Volatile private var goneBy: Long? = null
    /** The system closes Joey64 and gives it [ms] for everything: what has to be written may take most of that. */
    fun closeWithin(ms: Long) { if (goneBy == null) goneBy = System.nanoTime() + ms * 1_000_000L }
    /** What is left of that; null: nothing presses. */
    private fun msLeft(): Long? = goneBy?.let { (it - System.nanoTime()) / 1_000_000L }
    /** How long a recovery state is waited for: what comes after it in a close by the system still needs its time. */
    private fun recoveryWait() = maxOf(RECOVERY_WAIT_MS, (msLeft() ?: 0L) - AFTER_RECOVERY_MS)

    override fun saveRecovery(why: String): Boolean {
        val states = st ?: return false
        if (opts.recoveryMinutes <= 0 || startLoadFailed || room) return false
        // Lost until it's in: one that comes later than it is waited for counts all the same. In its first moments a game
        // has no state to give, and nothing to lose either.
        if (host.framesRun() > STATE_FRAMES) stateLost = true
        return waitStates(recoveryWait(), false) { keepRecovery(states, why) }
    }
    private fun keepRecovery(states: GameStates, why: String) = states.saveRecovery(why).also { if (it) stateLost = false }

    override fun quitSave(save: QuitRules.QuitSave): Boolean {
        quitting = true
        raCache?.keepNow()
        val states = st ?: return false
        if (save == QuitRules.QuitSave.SaveOnQuitOff) stateLost = false // no place is wanted kept
        if (save != QuitRules.QuitSave.Take) { JLog.i(TAG, "states: no quit save ($save)"); return false }
        val shot = waitStates(QUIT_WAIT_MS, null) { states.takeQuit() }
            ?: run { stateLost = host.framesRun() > STATE_FRAMES; return false }
        val keep = opts.quitSaves
        GameStates.writeLater(saveName) {
            quitUnwritten = true // until it's in, whatever goes wrong on the way
            if (states.writeQuit(shot, keep)) { quitUnwritten = false; stateLost = false; states.clearRecovery() }
            else { JLog.e(TAG, "states: the quit save couldn't be written, the recovery state is kept") }
        }
        return true
    }
    @Volatile private var quitUnwritten = false

    override fun recordRecentlyPlayed() = onStates { recordRecent() }
    private fun recordRecent() {
        val file = File(launch.rom ?: launch.sourceUri ?: return)
        RecentlyPlayed.record(files, RecentlyPlayed.entryForFile(file, launch.title))
    }

    override fun stopRecoveryTick() { timers.remove("recovery")?.cancel() }
    override fun clearRecovery() { st?.clearRecovery() }

    /**
     * The data folder's copy of the save RAM. One that can't be written now goes out at the next start (SrmSync). The
     * [last] is waited for (a 64DD disk's is 65 MB, read back after): the process ends after it, and a copy cut off leaves
     * the card with the save from before.
     */
    override fun pushSaveRam(last: Boolean) {
        if (saveName.isEmpty() || !running) return
        if (!last) { waitStates(PUSH_WAIT_MS, false) { SrmSync.push(platform, saveName); true }; return }
        val push = FutureTask { SrmSync.push(platform, saveName) }
        states.execute(push)
        val until = nowMs() + LAST_PUSH_WAIT_MS
        while (true) {
            // In short looks: the system may ask for the close only now.
            val ms = minOf(until - nowMs(), msLeft() ?: Long.MAX_VALUE, 200L)
            if (ms <= 0) break
            try { push.get(ms, TimeUnit.MILLISECONDS); return } catch (e: TimeoutException) { continue }
            catch (e: Exception) { JLog.e(TAG, "saves: the data folder's copy: $e"); return }
        }
        JLog.e(TAG, "saves: the data folder's copy isn't finished; it goes out at the next start")
    }

    /** Stops the game. True when the core ended by itself and the save RAM's last write is on disk. */
    override fun stopHost(): Boolean {
        quitting = true
        menu?.end()
        for (t in timers.values) t.cancel()
        timers.clear()
        // A quit save that didn't get written: while the game is still there, its place is kept as a recovery state.
        if (!GameStates.awaitWrites(saveName, WRITE_WAIT_MS)) quitUnwritten = true
        if (quitUnwritten) st?.let { s ->
            stateLost = true
            waitStates(recoveryWait(), false) { keepRecovery(s, "the quit save wasn't written") }
        }
        if (host.framesDrawn() == 0) host.corePrepareSkip() // or the core first builds all of the game's pipelines
        val stopped = host.stop()
        RaHardcore.gameEnded()
        val unsaved = host.saveRamFailed()
        if (!stopped) JLog.e(TAG, "the core didn't stop: its last save may be missing")
        if (unsaved != 0L) JLog.e(TAG, "saves: the game's last save couldn't be written ($unsaved bytes needed)")
        return stopped && unsaved == 0L
    }

    override fun awaitWrites(): Boolean {
        val ok = GameStates.awaitWrites(saveName, WRITE_WAIT_MS)
        // A recovery state still on its way in: nothing else is as recent.
        if (stateLost && running) waitStates((msLeft() ?: LATE_STATE_MS).coerceAtLeast(0L), false) { true }
        GameStates.stopCommits()
        return ok && !stateLost && !quitUnwritten
    }

    override fun releaseFolder() {
        gone = true
        raCache?.stop()
        recordPlay()
        if (reserved) { reserved = false; DataFolderMove.closeGame() }
    }

    /** A play the library didn't start, added to it when the ROM is a library game (play time, last played). */
    private fun recordPlay() {
        val hash = md5 ?: return
        if (!running || launch.md5 != null) return
        val seconds = (nowMs() - startedMs) / 1000
        if (seconds <= 0) return
        try {
            val id = platform.libraryDb.gameIdByMd5(hash)
            if (id != null) platform.libraryDb.recordPlay(id, startedAt, seconds)
            JLog.i(TAG, "play from outside the library: " + if (id == null) "not a library game" else "$seconds s recorded")
        } catch (e: Exception) { JLog.w(TAG, "play from outside the library: not recorded ($e)") }
    }

    val framesDrawn: Long get() = (host.framesDrawn() - drawnAtStart).coerceAtLeast(0).toLong()

    // ---- hotkeys -------------------------------------------------------------------------------------------

    internal fun hotkey(action: HotkeyAction) {
        when (action) {
            HotkeyAction.Save -> save()
            HotkeyAction.Load -> load()
            HotkeyAction.NextSlot -> stepSlot(1)
            HotkeyAction.PrevSlot -> stepSlot(-1)
            HotkeyAction.Mute -> toggleMute()
            HotkeyAction.UpscaleUp -> stepUpscale(1)
            HotkeyAction.UpscaleDown -> stepUpscale(-1)
            HotkeyAction.NextShader -> picture.nextShader()
            HotkeyAction.ShaderToggle -> picture.toggleShader()
            HotkeyAction.Screenshot -> screenshot()
            HotkeyAction.UndoLoad -> undoLoad()
            HotkeyAction.UndoSave -> undoSave()
            HotkeyAction.Reset -> reset()
            HotkeyAction.Quit -> shell.quit()
            HotkeyAction.Stats -> menu?.stepStats()
            HotkeyAction.Achievements -> menu?.openAchievementsHotkey()
            else -> JLog.i(TAG, "$action: has nothing to show on this device")
        }
    }

    private val slotKey = "slot/$saveName"
    internal fun currentSlot() = platform.kv("states").getInt(slotKey, 1).coerceIn(1, StateSlots.SLOT_MAX)
    private fun setCurrentSlot(slot: Int) {
        if (slot !in 1..StateSlots.SLOT_MAX) return
        platform.kv("states").edit().putInt(slotKey, slot).apply()
        menuModel?.saveSlotName = pops.slotName(slot)
    }

    /** A state was saved, or loaded, by hand in this play: what Undo says when there is nothing left to undo. */
    private var savedByHand = false
    private var loadedByHand = false

    private fun save() {
        controls.letGoHeld()
        if (opts.increment) saveIncrement() else saveTo(currentSlot())
    }

    /** To the slot after the newest, which becomes the one in use. [taken]: the game may go on; always called before the word on it. */
    internal fun saveIncrement(taken: () -> Unit = {}) {
        val s = st ?: return taken()
        onStates { save(s, s.incrementSlot(), taken) }
    }

    /** Any thread: [taken] comes from the state thread. */
    internal fun saveTo(slot: Int, taken: () -> Unit = {}) {
        val s = st ?: return taken()
        onStates { save(s, slot, taken) }
    }

    private fun save(s: GameStates, slot: Int, taken: () -> Unit) {
        val ok = try { s.save(slot, taken) } finally { taken() }
        val inc = opts.increment
        if (ok && inc) s.trimSlots(opts.incrementKeep, slot)
        JLog.i(TAG, "save state: slot $slot ${if (ok) "saved" else "NOT saved"}")
        shell.post {
            if (ok) { savedByHand = true; setCurrentSlot(slot); pops.saved(slot, twoLines = inc) }
            else if (menu?.noSpace(NoSpace.What.State, s.failedNeed, pops.slotName(slot)) != true) pops.notSaved(slot)
        }
    }

    private fun load() {
        if (st == null) return
        if (RaHardcore.on()) { JLog.i(TAG, "load: off in Hardcore"); pops.hardcoreRefused(Str.ingame_hardcore_off_load); return }
        controls.letGoHeld()
        loadFrom(currentSlot(), inMenu = false)
    }

    internal fun loadFrom(slot: Int, taken: () -> Unit = {}, inMenu: Boolean = true) {
        val s = st ?: return taken()
        onStates {
            val at = s.savedAt(slot)
            if (at == null) {
                taken()
                JLog.i(TAG, "load state: slot $slot is empty")
                shell.post { pops.empty(slot) }
                return@onStates
            }
            val ok = try { s.load(slot, undoable = true) } finally { taken() }
            // Loaded by hand: the game is somewhere real again, so quitting writes the auto slot.
            if (ok) startLoadFailed = false
            JLog.i(TAG, "load state: slot $slot ${if (ok) "loaded" else "not loaded"}")
            shell.post {
                if (ok) { loadedByHand = true; if (inMenu) setCurrentSlot(slot); pops.loaded(slot, at) } else pops.notLoaded(slot)
            }
        }
    }

    private fun undoLoad() {
        val s = st ?: return
        if (RaHardcore.on()) { pops.hardcoreRefused(Str.ingame_hardcore_off_undo_load); return }
        controls.letGoHeld()
        onStates {
            val slot = s.undoLoad()
            JLog.i(TAG, "undo load: ${slot ?: "nothing to undo"}")
            shell.post { pops.undoLoad(slot, loadedByHand) }
        }
    }

    private fun undoSave() {
        val s = st ?: return
        onStates {
            val u = s.undoSave()
            JLog.i(TAG, "undo save: ${u?.slot ?: "nothing to undo"}")
            shell.post { pops.undoSave(u?.slot, u?.savedAt, savedByHand) }
        }
    }

    private fun screenshot() {
        val s = st ?: return
        onStates {
            val name = s.screenshot()
            JLog.i(TAG, "screenshot: ${name ?: "not saved"}")
            shell.post { if (name != null || menu?.noSpace(NoSpace.What.Screenshot, s.failedNeed) != true) pops.screenshot(name != null) }
        }
    }

    /** The console's reset button, between frames; [after]: before the word on it. */
    internal fun reset(after: () -> Unit = {}) = onStates {
        val ok = host.resetGame(STATE_TIMEOUT_MS)
        if (!ok) JLog.e(TAG, "reset wasn't served")
        shell.post { after(); pops.reset(ok) }
    }

    private fun stepSlot(by: Int) {
        val s = st ?: return
        val from = currentSlot()
        onStates {
            val top = maxOf(StateSlots.COUNT, s.usedSlots().lastOrNull() ?: 0, from)
            val slot = (from - 1 + by).mod(top) + 1
            val at = s.savedAt(slot)
            shell.post { setCurrentSlot(slot); JLog.i(TAG, "slot $slot"); pops.slot(slot, at) }
        }
    }

    // ---- changed over the paused game ----------------------------------------------------------------------

    internal fun videoNow(): VideoSettings = VideoStore(File(files, "video")).forGame(saveName)
    internal fun emuNow(): EmuSettings = EmuStore(File(files, "emulation"), File(files, "video")).forGame(saveName)
    internal fun audioNow(): AudioSettings = audioStore().forGame(saveName)

    /**
     * Back from Game settings: what can change while the game runs does now; the rows read only at the start keep the
     * values the game started with until it starts again.
     */
    internal fun applySettings() {
        val was = VideoApply.of(picture.video, picture.parallel).coreOptions
        val next = VideoSettings(videoNow().values.filterKeys { it !in VideoKey.AT_START } + videoAtStart.values.filterKeys { it in VideoKey.AT_START })
        picture.video = next
        picture.applyDisplay()
        picture.apply()
        val changed = VideoApply.of(next, picture.parallel).coreOptions.filter { (k, v) -> was[k] != v && launch.dev?.opts?.contains("$k=") != true }
        for ((k, v) in changed) options?.set(k, v)
        if (changed.isNotEmpty()) JLog.i(TAG, "game settings: core options now $changed")
        applyAudio()
    }

    /** The cheats left on, to the core between frames: the page's last change is written first, then read. */
    internal fun sendCheats() = onStates {
        GameCheats.awaitWrites()
        if (RaHardcore.on()) { JLog.i(TAG, "cheats: not changed in Hardcore"); return@onStates }
        if (room) return@onStates
        // The widescreen and 60 fps codes the game started with stay with the cheats.
        val lines = GameCheats(saveName, DataFolders.current(platform).space).read().codeLines() + extrasOn.codeLines
        host.setCheats(lines.toTypedArray())
        JLog.i(TAG, "cheats: ${lines.size} on")
    }

    /**
     * Restart now, for a setting read only at the start: the game's place is kept as the recovery state, which the new
     * play loads; [fresh] starts it from the beginning instead.
     */
    internal fun restartForSettings(fresh: Boolean) {
        val rom = romRead ?: return
        if (!playing) return
        quitting = true
        host.pause(true)
        stopRecoveryTick()
        val hardcore = RaHardcore.on()
        onStates {
            val saved = RestartRules.savesForRestart(fresh, startLoadFailed, room) && st?.saveRecovery("restart") == true
            JLog.i(TAG, "game settings: restarting, ${if (fresh) "fresh" else if (saved) "its place kept" else "its place NOT kept"}")
            shell.post { shell.restart(RestartRules.forSettings(launch, rom, saveName, md5, fresh, saved, hardcore,
                sourceUri = launch.sourceUri ?: launch.rom, sourceName = launch.sourceName ?: launch.rom?.let { File(it).name })) }
        }
    }

    /** Hardcore turned on in a play faster than an N64: the core takes its speed only at a start. */
    internal fun restartInHardcore() {
        val rom = romRead ?: return
        if (!playing) return
        quitting = true
        host.pause(true)
        stopRecoveryTick()
        JLog.i(TAG, "Hardcore turned on in an overclocked play: the game starts again at Normal speed")
        shell.restart(RestartRules.inHardcore(launch, rom, saveName, md5,
            sourceUri = launch.sourceUri ?: launch.rom, sourceName = launch.sourceName ?: launch.rom?.let { File(it).name }))
    }

    private fun audioStore() = AudioStore(File(files, "audio"))

    private fun applyAudio(): AudioSettings {
        val a = audioStore().forGame(saveName)
        host.setAudio(a.volume, a.on(AudioKey.Mute), a.on(AudioKey.Mono), a.ffMode, (audioAtStart ?: a).latencyMode)
        return a
    }

    /** 5% louder or quieter, saved where Settings › Audio would: the game's own Volume if it has one, else All games'. */
    private fun stepVolume(step: Int) {
        if (saveName.isEmpty()) return
        val store = audioStore()
        val own = store.game(saveName)?.takeIf { it.containsKey(AudioKey.Volume) }
        val now = store.forGame(saveName).volume
        val next = (if (step > 0) (now / 5 + 1) * 5 else ((now + 4) / 5 - 1) * 5).coerceIn(0, 100)
        pops.volume(next, thisGame = own != null)
        if (next == now) return
        if (own != null) store.saveGame(saveName, own + (AudioKey.Volume to next.toString()))
        else store.saveAll(store.all() + (AudioKey.Volume to next.toString()))
        applyAudio()
        JLog.i(TAG, "volume hotkey: $now -> $next (${if (own != null) "this game" else "All games"})")
    }

    private fun toggleMute() {
        val store = audioStore()
        val muted = !store.forGame(saveName).on(AudioKey.Mute)
        store.saveAll(store.all() + (AudioKey.Mute to if (muted) "on" else "off"))
        applyAudio()
        JLog.i(TAG, "mute hotkey: sound ${if (muted) "off" else "on"}")
        pops.mute(muted)
    }

    /** Resolution one step up or down for this play: parallel-RDP reads it between frames, GLideN64 only at start. */
    private fun stepUpscale(step: Int) {
        val now = picture.upscale
        val options = options
        if (!picture.parallel || now == null || options == null) { JLog.i(TAG, "upscale hotkey: GLideN64 reads its resolution at the start only"); pops.resolutionFixed(); return }
        val list = CoreOptions.UPSCALES
        val top = list.indexOf(options.capUpscaling(CoreOptions.UPSCALE_KEY, list.last()))
        val next = list.getOrNull(list.indexOf(now).coerceAtLeast(0) + step)?.takeIf { list.indexOf(it) <= top }
            ?: return pops.resolutionEnd(highest = step > 0)
        picture.upscale = next
        options.set(CoreOptions.UPSCALE_KEY, next)
        picture.apply() // Auto follows the resolution
        JLog.i(TAG, "upscale hotkey: $now -> $next for this play")
        pops.resolution(next, VideoChoices.label(platform.words, VideoKey.Resolution, videoAtStart[VideoKey.Resolution]))
    }

    private fun nowMs() = System.nanoTime() / 1_000_000L

    companion object {
        /** The save's name: the launcher's, else the ROM file's without its extension, as RetroArch names saves. */
        fun saveNameOf(launch: GameLaunch): String = (launch.saveName?.takeIf { it.isNotEmpty() } ?: launch.sourceName?.let(GameStates::saveNameOf)
            ?: (launch.romPath ?: launch.rom)?.let { GameStates.saveNameOf(File(it).name) }).orEmpty()
            .replace('/', '_').replace('\\', '_').let { if (it == "." || it == "..") "_" else it }

        private const val TAG = "Joey64Play"
        private const val PACK_SHOT_MS = 60_000L
        private const val PACK_SHOT_AGAIN_MS = 15_000L
        private const val COUNT_PER_OP = "mupen64plus-CountPerOp"
        private const val SRM_PUSH_MS = 30_000L
        private const val SAVE_RAM_POLL_MS = 3_000L
        private const val STATE_TIMEOUT_MS = 10_000
        /** Frames before a game can be asked for a state (the host's own readiness comes well inside it). */
        private const val STATE_FRAMES = 300
        /** A recovery state is good after this long and this many pictures. */
        private const val RECOVERY_GOOD_MS = 10_000L
        private const val RECOVERY_GOOD_FRAMES = 60
        // With the player looking on. A close by the system may take all it gives ([closeWithin]) but what comes after:
        // the folder's copy, the host's stop (3 s at most) and its last write.
        private const val RECOVERY_WAIT_MS = 2_000L
        private const val AFTER_RECOVERY_MS = 4_500L
        private const val PUSH_WAIT_MS = 1_500L
        /** A state still being written when everything else is done. */
        private const val LATE_STATE_MS = 10_000L
        /** Nothing but the next close waits behind it, and only a folder that hangs takes this long. */
        private const val LAST_PUSH_WAIT_MS = 60_000L
        private const val QUIT_WAIT_MS = 11_000L
        private const val WRITE_WAIT_MS = 20_000L
    }
}
