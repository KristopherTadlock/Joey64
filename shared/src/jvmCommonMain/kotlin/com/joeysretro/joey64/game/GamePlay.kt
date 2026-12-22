package com.joeysretro.joey64.game

import com.joeysretro.joey64.DiskFixes
import com.joeysretro.joey64.JLog
import com.joeysretro.joey64.RecentlyPlayed
import com.joeysretro.joey64.RomFiles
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
import com.joeysretro.joey64.controls.Vibrators
import com.joeysretro.joey64.emulation.CountPerOpOne
import com.joeysretro.joey64.emulation.EmuApply
import com.joeysretro.joey64.emulation.EmuKey
import com.joeysretro.joey64.emulation.EmuSettings
import com.joeysretro.joey64.emulation.EmuStore
import com.joeysretro.joey64.emulation.ExpansionPak
import com.joeysretro.joey64.emulation.PakPlay
import com.joeysretro.joey64.host.GameHost
import com.joeysretro.joey64.launcher.alwaysSlot
import com.joeysretro.joey64.launcher.host.JoeyPlatform
import com.joeysretro.joey64.launcher.library.RomByteOrder
import com.joeysretro.joey64.launcher.library.RomHeader
import com.joeysretro.joey64.launcher.library.RomReader
import com.joeysretro.joey64.launcher.storage.BiosSync
import com.joeysretro.joey64.launcher.storage.DataFolderMove
import com.joeysretro.joey64.launcher.storage.DataFolders
import com.joeysretro.joey64.launcher.storage.SaveNames
import com.joeysretro.joey64.launcher.storage.SrmSync
import com.joeysretro.joey64.netplay.RoomCodes
import com.joeysretro.joey64.platform.OnlineEnv
import com.joeysretro.joey64.saves.ContinueOnPlay
import com.joeysretro.joey64.saves.SaveBackups
import com.joeysretro.joey64.saves.SavesOptions
import com.joeysretro.joey64.saves.SavesStore
import com.joeysretro.joey64.states.GameStates
import com.joeysretro.joey64.states.StateSlots
import com.joeysretro.joey64.video.ExtrasOn
import com.joeysretro.joey64.video.GameCrop
import com.joeysretro.joey64.video.GameExtras
import com.joeysretro.joey64.video.GameTrim
import com.joeysretro.joey64.video.PictureStore
import com.joeysretro.joey64.video.SlangStore
import com.joeysretro.joey64.video.VideoApply
import com.joeysretro.joey64.video.VideoKey
import com.joeysretro.joey64.video.VideoStore
import com.joeysretro.joey64.voice.SpeechModels
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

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
    private val platform: JoeyPlatform,
    private val launch: GameLaunch,
    private val host: GameHost,
    private val shell: Shell,
    private val ticker: Ticker,
    private val states: Executor,
    io: Executor,
    vibrators: Vibrators? = null,
    /** RetroAchievements and the cheat lists; null plays without either. */
    private val online: OnlineEnv? = null,
) : GameSession.Work {
    /** What only the shell knows. */
    interface Shell {
        fun core(): File?
        /** The screen the game is on, as the player sees it: width, height. */
        fun screen(): Pair<Int, Int>
        /** Runs [run] on the session thread. */
        fun post(run: () -> Unit)
        /** The Quit hotkey. */
        fun quit()
    }

    /** Why the game didn't start, for the shell's message; null while it may. */
    var refused: String? = null
        private set

    private val files = platform.dirs.files
    private val cache = platform.dirs.cache
    private val saves = File(files, "saves")
    private val room = launch.trusted && (launch.netplayHost != null || launch.netplayJoin != null)
    /** The save's name: the launcher's, else the ROM file's without its extension, as RetroArch names saves. */
    val saveName: String = (launch.saveName?.takeIf { it.isNotEmpty() } ?: launch.sourceName?.let(GameStates::saveNameOf)
        ?: (launch.romPath ?: launch.rom)?.let { GameStates.saveNameOf(File(it).name) }).orEmpty()
        .replace('/', '_').replace('\\', '_').let { if (it == "." || it == "..") "_" else it }
    /** The MD5 the launcher gave, before the ROM is read. */
    val knownMd5 = launch.md5?.takeIf { it.isNotEmpty() } ?: launch.knownMd5?.takeIf { it.isNotEmpty() }

    private var emu = EmuSettings.DEFAULTS
    private var opts = SavesOptions()
    private var audioAtStart: AudioSettings? = null
    private var reserved = false
    private var gone = false
    private var paused = false
    private var quitting = false
    private var running = false

    /** The game's MD5 (.z64 order), known once it was read. */
    var md5: String? = knownMd5
        private set

    val picture: GamePicture = GamePicture(platform, host, io, shell::post, shell::screen, { gone }, { listOfNotNull(saveName, launch.title) })
    val controls: GameControls = GameControls(
        host, ControlsStore(File(files, "controls")), platform.padRules, platform.connectedPads::byId,
        { platform.connectedPads.pads() }, platform.kv("sticks"), ticker,
        object : GameControls.Play {
            override fun inGame() = running
            override fun quitting() = quitting
            override fun shown() = !paused
            /** No pause menu yet: its button stops the game and lets it go on. */
            override fun openMenu() = controls.togglePause()
            override fun hotkey(action: HotkeyAction) = this@GamePlay.hotkey(action)
            override fun volume(step: Int) = stepVolume(step)
            override fun refused(action: HotkeyAction) { JLog.i(TAG, "$action: off in Hardcore") }
        },
        vibrators, log = { JLog.i(TAG, it) },
    )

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
        platform.kv("device").edit().putString("renderer", if (parallel) "parallel" else "gliden64")
            .putBoolean("smoother", env.view("N64_SMOOTHER") == "1").apply()
        val video = picture.video
        val slang1x = parallel && !room && video.int(VideoKey.Resolution) > 1 &&
            SlangStore(platform).wantsNative(video[VideoKey.Shader], PictureStore(File(files, "video")))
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
     * Settings › Saves › Continue on Play for a start from another app. Ask has no pop-up to ask with yet, so it goes on
     * from what the pop-up would have picked first: the state Continue from names.
     */
    override fun outsideStart(answer: (Boolean) -> Unit) {
        if (launch.loadState == null && !room && saveName.isNotEmpty()) outsideLoad = try { pickState() }
            catch (e: Exception) { JLog.e(TAG, "Continue on Play: this game's states can't be read: $e"); null }
        answer(true)
    }

    private fun pickState(): String? {
        if (opts.continueOnPlay == ContinueOnPlay.Never) { JLog.i(TAG, "Continue on Play: Never, a fresh start"); return null }
        val all = newStates().slotFiles()
        val slot = alwaysSlot(all, opts.continueFrom)
        val slotAt = slot?.let { n -> all.firstOrNull { it.slot == n }?.savedAt } ?: 0L
        // A recovery state means the last play didn't end with a quit (power off, a crash, a stop by the system). It's
        // offered once: one that brings the game down with it would otherwise start it that way every time.
        val rec = GameStates.Recovery.find(platform.dirs, saveName)
        val tried = platform.kv("states").getLong("recovery_try/$saveName", 0L)
        if (rec != null && rec.savedAt > slotAt && rec.savedAt != tried) {
            platform.kv("states").edit().putLong("recovery_try/$saveName", rec.savedAt).commit()
            JLog.i(TAG, "Continue on Play: the last play didn't end with a quit, going on from its recovery state")
            return GameLaunch.STATE_RECOVERY
        }
        JLog.i(TAG, "Continue on Play: ${opts.continueOnPlay}, ${if (slot == null) "no state, a fresh start" else "slot $slot"}")
        return when (slot) { null -> null; StateSlots.AUTO -> GameLaunch.STATE_AUTO; else -> GameLaunch.STATE_SLOT + slot }
    }

    private fun askedLoad(): String? = launch.loadState ?: outsideLoad

    /** Hardcore wanted and Continue asked for the auto or recovery state: the game starts fresh in Hardcore instead. */
    private fun hardcoreFresh(): Boolean = askedLoad().let { it == GameLaunch.STATE_AUTO || it == GameLaunch.STATE_RECOVERY } &&
        !launch.casualState && !room && online?.let { RaHardcore.wanted(it) } == true

    private fun startLoad(): String? = if (room || hardcoreFresh()) null else askedLoad()

    // ---- prepare -------------------------------------------------------------------------------------------

    private class Prepared(val rom: String, val disk: Boolean, val ddCart: String?, val header: RomHeader?,
                           val extras: ExtrasOn, val tpak: List<Pair<String, String>>?, val cheats: List<String>)
    private var prepared: Prepared? = null

    override fun prepare() {
        prepared = try { prepareGame() } catch (e: Exception) {
            JLog.e(TAG, "the game can't be got ready: " + e.stackTraceToString())
            refused = refused ?: "its file can't be read (${e.message ?: e.javaClass.simpleName})"
            null
        }
    }

    private fun prepareGame(): Prepared? {
        online?.let { RaHardcore.startPlay(it, casualState = startLoad() != null, netplay = room, asked = launch.hardcorePlay) }
        if (hardcoreFresh()) JLog.i(TAG, "Hardcore: ${askedLoad()} not loaded, the game starts fresh")
        var rom = resolveRom() ?: run { refused = refused ?: "no N64 game in it"; return null }
        val disk = RomFiles.isDiskName(rom)
        if (disk) BiosSync.refresh(platform)
        val cart = if (disk) resolveDdCart() else null
        if (disk && cart == null && launch.ddCart != null) { refused = "the disk's cartridge didn't unpack"; return null }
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
        val header = readHeader(if (disk) cart.orEmpty() else rom)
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
        env.apply(GameEnv.phase2(launch.dev?.env, GameEnv.Phase2(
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

    private fun applyCheats(p: Prepared, hc: Boolean) {
        if (saveName.isEmpty()) return
        host.setHardcoreCodes(listOfNotNull(p.extras.widescreenLine).toTypedArray())
        if (room) { JLog.i(TAG, "cheats: ${p.cheats.size} left on, not used in a netplay room"); return }
        if (hc) {
            p.extras.widescreenLine?.let { host.addCheat(it) }
            if (p.cheats.isNotEmpty()) JLog.i(TAG, "cheats: ${p.cheats.size} left on, not used in Hardcore")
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
        if (saveName.isEmpty()) return
        val states = newStates()
        st = states
        startLoad()?.let { which ->
            onStates {
                startLoadFailed = !when {
                    which == GameLaunch.STATE_AUTO -> states.load(StateSlots.AUTO)
                    which == GameLaunch.STATE_RECOVERY -> states.loadRecovery()
                    else -> which.removePrefix(GameLaunch.STATE_SLOT).toIntOrNull()?.let { states.load(it) } ?: false
                }
                if (startLoadFailed) JLog.e(TAG, "states: $which didn't load, the game started from power-on")
            }
        }
        onStates { recordRecent() }
        every("srm", SRM_PUSH_MS) { onStates { SrmSync.push(platform, saveName) } }
        if (room) return
        val minutes = opts.recoveryMinutes
        if (minutes > 0) every("recovery", minutes * 60_000L) {
            if (!paused && !controls.paused && !quitting) onStates { states.saveRecovery("periodic") }
        } else onStates { states.clearRecovery() }
    }

    private fun every(name: String, ms: Long, run: () -> Unit) {
        timers[name] = ticker.after(ms) { if (!gone) { every(name, ms, run); run() } }
    }

    private fun onStates(job: () -> Unit) = states.execute {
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
        if (failed != 0L && !saveRamWarned) JLog.e(TAG, "saves: the game's save can't be written now ($failed bytes needed); trying again")
        saveRamWarned = failed != 0L
    }

    override fun pause(paused: Boolean) {
        this.paused = paused
        host.pause(paused)
        if (!paused) controls.rumbleChanged(host.rumble())
    }
    override fun pauseHeld() = controls.paused
    override fun releaseInputs() = controls.hidden()
    override fun startLoadFailed() = startLoadFailed
    override fun saveOnQuit() = opts.saveOnQuit

    // ---- the ending ----------------------------------------------------------------------------------------

    /** A state that had to be written and wasn't: this play didn't end clean. */
    @Volatile private var stateLost = false

    override fun saveRecovery(why: String): Boolean {
        val states = st ?: return false
        if (opts.recoveryMinutes <= 0 || startLoadFailed || room) return false
        val ok = waitStates(RECOVERY_WAIT_MS, false) { states.saveRecovery(why) }
        // In its first moments a game has no state to give, and nothing to lose either.
        if (ok) stateLost = false else if (host.framesRun() > STATE_FRAMES) stateLost = true
        return ok
    }

    override fun quitSave(save: QuitRules.QuitSave): Boolean {
        quitting = true
        raCache?.keepNow()
        val states = st ?: return false
        if (save != QuitRules.QuitSave.Take) { JLog.i(TAG, "states: no quit save ($save)"); return false }
        val shot = waitStates(QUIT_WAIT_MS, null) { states.takeQuit() }
            ?: run { stateLost = host.framesRun() > STATE_FRAMES; return false }
        val keep = opts.quitSaves
        GameStates.writeLater(saveName) {
            quitUnwritten = true // until it's in, whatever goes wrong on the way
            if (states.writeQuit(shot, keep)) { quitUnwritten = false; states.clearRecovery() }
            else { JLog.e(TAG, "states: the quit save couldn't be written, the recovery state is kept") }
        }
        return true
    }
    @Volatile private var quitUnwritten = false

    override fun recordRecentlyPlayed() = onStates { recordRecent() }
    private fun recordRecent() {
        val file = File(launch.rom ?: return)
        RecentlyPlayed.record(files, RecentlyPlayed.entryForFile(file, launch.title))
    }

    override fun stopRecoveryTick() { timers.remove("recovery")?.cancel() }
    override fun clearRecovery() { st?.clearRecovery() }

    /** The data folder's copy of the save RAM. One that can't be written now goes out at the next start (SrmSync). */
    override fun pushSaveRam() {
        if (saveName.isNotEmpty() && running) waitStates(PUSH_WAIT_MS, false) { SrmSync.push(platform, saveName); true }
    }

    /** Stops the game. True when the core ended by itself and the save RAM's last write is on disk. */
    override fun stopHost(): Boolean {
        quitting = true
        for (t in timers.values) t.cancel()
        timers.clear()
        // A quit save that didn't get written: while the game is still there, its place is kept as a recovery state.
        if (!GameStates.awaitWrites(saveName, WRITE_WAIT_MS)) quitUnwritten = true
        if (quitUnwritten) st?.let { s -> if (!waitStates(RECOVERY_WAIT_MS, false) { s.saveRecovery("the quit save wasn't written") }) stateLost = true }
        val stopped = host.stop()
        RaHardcore.gameEnded()
        val unsaved = host.saveRamFailed()
        if (!stopped) JLog.e(TAG, "the core didn't stop: its last save may be missing")
        if (unsaved != 0L) JLog.e(TAG, "saves: the game's last save couldn't be written ($unsaved bytes needed)")
        return stopped && unsaved == 0L
    }

    override fun awaitWrites(): Boolean {
        val ok = GameStates.awaitWrites(saveName, WRITE_WAIT_MS)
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

    private fun hotkey(action: HotkeyAction) {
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
            HotkeyAction.Screenshot -> st?.let { s -> onStates { JLog.i(TAG, "screenshot: ${s.screenshot() ?: "not saved"}") } }
            HotkeyAction.UndoLoad -> if (!RaHardcore.on()) st?.let { s -> controls.letGoHeld(); onStates { JLog.i(TAG, "undo load: ${s.undoLoad() ?: "nothing to undo"}") } }
            HotkeyAction.UndoSave -> st?.let { s -> onStates { JLog.i(TAG, "undo save: ${s.undoSave()?.slot ?: "nothing to undo"}") } }
            HotkeyAction.Reset -> onStates { if (!host.resetGame(STATE_TIMEOUT_MS)) JLog.e(TAG, "reset wasn't served") }
            HotkeyAction.Quit -> shell.quit()
            else -> JLog.i(TAG, "$action: has nothing to show on this device yet")
        }
    }

    private val slotKey = "slot/$saveName"
    private fun currentSlot() = platform.kv("states").getInt(slotKey, 1).coerceIn(1, StateSlots.SLOT_MAX)
    private fun setCurrentSlot(slot: Int) {
        if (slot in 1..StateSlots.SLOT_MAX) platform.kv("states").edit().putInt(slotKey, slot).apply()
    }

    private fun save() {
        val s = st ?: return
        controls.letGoHeld()
        val slot = currentSlot()
        onStates {
            // Increment save state automatically: to the slot after the newest, which becomes the one in use.
            val to = if (opts.increment) s.incrementSlot() else slot
            val ok = s.save(to)
            if (ok && opts.increment) { s.trimSlots(opts.incrementKeep, to); shell.post { setCurrentSlot(to) } }
            JLog.i(TAG, "save hotkey: slot $to ${if (ok) "saved" else "NOT saved"}")
        }
    }

    private fun load() {
        val s = st ?: return
        if (RaHardcore.on()) { JLog.i(TAG, "load: off in Hardcore"); return }
        controls.letGoHeld()
        val slot = currentSlot()
        onStates {
            val ok = s.savedAt(slot) != null && s.load(slot, undoable = true)
            if (ok) startLoadFailed = false
            JLog.i(TAG, "load hotkey: slot $slot ${if (ok) "loaded" else "not loaded (empty or unreadable)"}")
        }
    }

    private fun stepSlot(by: Int) {
        val s = st ?: return
        val from = currentSlot()
        onStates {
            val top = maxOf(StateSlots.COUNT, s.usedSlots().lastOrNull() ?: 0, from)
            val slot = (from - 1 + by).mod(top) + 1
            shell.post { setCurrentSlot(slot); JLog.i(TAG, "slot $slot") }
        }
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
    }

    /** Resolution one step up or down for this play: parallel-RDP reads it between frames, GLideN64 only at start. */
    private fun stepUpscale(step: Int) {
        val now = picture.upscale
        val options = options
        if (!picture.parallel || now == null || options == null) { JLog.i(TAG, "upscale hotkey: GLideN64 reads its resolution at the start only"); return }
        val list = CoreOptions.UPSCALES
        val top = list.indexOf(options.capUpscaling(CoreOptions.UPSCALE_KEY, list.last()))
        val next = list.getOrNull(list.indexOf(now).coerceAtLeast(0) + step)?.takeIf { list.indexOf(it) <= top } ?: return
        picture.upscale = next
        options.set(CoreOptions.UPSCALE_KEY, next)
        picture.apply() // Auto follows the resolution
        JLog.i(TAG, "upscale hotkey: $now -> $next for this play")
    }

    private fun nowMs() = System.nanoTime() / 1_000_000L

    companion object {
        private const val TAG = "Joey64Play"
        private const val COUNT_PER_OP = "mupen64plus-CountPerOp"
        private const val SRM_PUSH_MS = 30_000L
        private const val SAVE_RAM_POLL_MS = 3_000L
        private const val STATE_TIMEOUT_MS = 10_000
        /** Frames before a game can be asked for a state (the host's own readiness comes well inside it). */
        private const val STATE_FRAMES = 300
        // A stop by the system gives five seconds for all of these together, the host's own stop included.
        private const val RECOVERY_WAIT_MS = 2_000L
        private const val PUSH_WAIT_MS = 1_500L
        private const val QUIT_WAIT_MS = 11_000L
        private const val WRITE_WAIT_MS = 20_000L
    }
}
