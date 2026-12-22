package com.joeysretro.joey64.launcher.ports

import com.joeysretro.joey64.StrId
import com.joeysretro.joey64.cheats.Cheat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Item 7 section 3: the feature ports the library screens and models call.
 * Each interface is in shared code; Android's actual in :app calls the
 * existing object unchanged, and until the owning item lands on Linux a
 * named `<Port>Unavailable` stand-in keeps the library usable without
 * showing a row that does nothing (UnavailablePortsTest lists them; the
 * owning item deletes its class).
 */

/**
 * Whether there is internet, and a call when a network comes up (box art
 * retries, RA sign-in again). Item 12 section 1: Android's
 * ConnectivityManager callbacks; Linux polls /sys/class/net and
 * /proc/net/route. [gateway] is the default IPv4 gateway (netplay's
 * NAT-PMP), null when there is none.
 */
interface NetworkState {
    fun hasInternet(): Boolean
    fun onAvailable(listener: () -> Unit)
    fun gateway(): String? = null
    /** Emits on each change; true = an internet-capable network came up. */
    val changes: kotlinx.coroutines.flow.Flow<Boolean>
        get() = com.joeysretro.joey64.platform.changesFlowOf(this)
}

/** Answers yes and never calls back, as Android's own fallback answers yes: a box-art run then fails as offline. */
object NetworkStateUnavailable : NetworkState {
    override fun hasInternet() = true
    override fun onAvailable(listener: () -> Unit) {}
}

/** The device's name and model for the netplay name, and its clock. */
interface LibraryDeviceInfo {
    /** The user-set device name, or null (the netplay name falls to the model, as on Android without one). */
    fun deviceName(): String?
    fun model(): String
    /** About › Device's value: model and system ("AYN Thor · Android 13", "… · Debian 12"). */
    fun system(): String = model()
    /** About › Device's panel line, and Copy device info's Device line. */
    fun detail(): String = model() + "."
    fun is24Hour(): Boolean
    /** When the process last closed at/after [savedAt] (Android's exit records), for the recovery card; null: unknown. */
    fun closedAtAfter(savedAt: Long): Long? = null
    /** A controller to play with is connected (a TV's remote isn't one). */
    fun controllerConnected(): Boolean = false
    /** Total RAM in bytes for the resolution note (Android ActivityManager; Linux /proc/meminfo), 0 unknown. */
    fun totalMemBytes(): Long = 0
}

/** 24-hour from the locale's time pattern (Linux's rule; Android asks DateFormat). */
fun localeIs24Hour(locale: Locale = Locale.getDefault()): Boolean {
    val pattern = (DateFormat.getTimeInstance(DateFormat.SHORT, locale) as? SimpleDateFormat)?.toPattern() ?: return false
    return pattern.contains('H') || pattern.contains('k')
}

/** Where a picker opens (item 7 section 5.4). Refs are stored references: tree URIs on Android, paths on Linux. */
interface PickerStarts {
    /** First run's ROMs folder start. */
    fun romsStart(): String?
    /** The RetroArch import's start. */
    fun retroArchStart(): String?
    /** The M64Plus FZ import's start. */
    fun fzStart(): String?
    /** Where Choose your Game Boy folder opens: above the first ROM folder, else the ROM picker's start. */
    fun gbGamesStart(romFolders: List<String>): String? {
        val first = romFolders.firstOrNull() ?: return romsStart()
        val parent = first.trim('/').substringBeforeLast('/', "")
        return if (parent.isEmpty()) romsStart() else "/$parent"
    }
    /** Where Choose your saves folder opens: RetroArch's saves folder. */
    fun gbSavesStart(): String? = retroArchStart()?.let { "$it/saves" }
    /** The folder holding [ref]'s first [folders] segment (RetroArch's saves/states pick opens at its parent). */
    fun ancestorStart(ref: String, folders: List<String>): String? {
        val parts = ref.trim('/').split('/').filter { it.isNotEmpty() }
        val at = parts.indexOfFirst { part -> folders.any { part.equals(it, ignoreCase = true) } }
        if (at < 0) return null
        return "/" + parts.take(at).joinToString("/")
    }
}

object PickerStartsUnavailable : PickerStarts {
    override fun romsStart(): String? = null
    override fun retroArchStart(): String? = null
    override fun fzStart(): String? = null
}

/** RetroAchievements (item 12 on Linux). Signed out hides the Achievements place and its filter, as on Android. */
interface Achievements {
    data class Account(val display: String, val score: Int? = null, val softcore: Int? = null, val avatar: File? = null, val user: String = display)
    val account: StateFlow<Account?>
    sealed interface SignInState {
        data object Idle : SignInState
        data object Busy : SignInState
        data object Wrong : SignInState
        data class Failed(val message: String) : SignInState
    }
    val signInState: StateFlow<SignInState> get() = MutableStateFlow(SignInState.Idle)
    fun signIn(user: String, password: String) {}
    fun cancelSignIn() {}
    fun clearSignInError() {}
    fun signOut() {}
    /** RAOfflineProxy's address while it runs (Android only; caps.raOfflineProxy gates its choice). */
    val proxyHost: StateFlow<String?> get() = MutableStateFlow(null)
    fun unsentCount(): Int = 0
    fun recheckProxy() {}
    /** Hardcore can be picked (approved, or a debug dev switch). */
    val hardcoreAvailable: Boolean get() = false
    fun playUnlockSound(choice: com.joeysretro.joey64.achievements.UnlockSoundChoice, volume: Int) {}
    fun stopUnlockSound() {}
    /** Whether the user's own unlock sound file is there. */
    fun hasOwnUnlockSound(): Boolean = false
    /** Copies the picked file in as the own sound; null when it went in, else the line to show. Blocks. */
    fun importOwnUnlockSound(ref: String): String? = null
    val hardcoreWanted: Boolean get() = false
    val hardcoreOn: Boolean get() = false
    fun setHardcore(on: Boolean) {}
    /** Fetches which games have sets when that list is a day old; true when it changed. Blocks: call off the main thread. */
    fun refreshSetList(): Boolean = false
    /** Every library game's achievements before it's played. Blocks. */
    suspend fun fetchMissing() {}
    /** MD5s (lowercase) of games with a set, from the kept list. */
    fun setHashes(): Set<String> = emptySet()
    /** Debug builds' made-up account cache (game id to game/list JSON), else null. */
    val debugCache: Map<Long, Pair<String, String>>? get() = null
    /** The running game's RA info/list JSON ("null" when none). */
    fun gameInfo(): String = "null"
    fun achievementList(): String = "[]"
    /** A kept badge image file for [url], or null. */
    fun badgeKept(url: String): File? = null
    /** Waits for [url]'s badge to download. Blocks. */
    fun badgeAwait(url: String, timeoutMs: Long): File? = null
    /** Unofficial achievements are shown (RaSettings). */
    val unofficial: Boolean get() = false
    /** The "Unknown Emulator" warning pop-up is on (RaSettings). */
    val popWarning: StateFlow<Boolean> get() = MutableStateFlow(true)
    /** The running game's leaderboards (Hardcore only). */
    fun boards(): List<com.joeysretro.joey64.achievements.RaBoard> = emptyList()
    suspend fun boardEntries(board: Int, around: Boolean, first: Int = 1, count: Int = 10):
        com.joeysretro.joey64.achievements.RaEntries? = null
}

object AchievementsUnavailable : Achievements {
    override val account: StateFlow<Achievements.Account?> = MutableStateFlow(null)
}

/** Netplay rooms (item 12 on Linux): idle, no rooms. Types mirror PlayTogether's. */
interface Netplay {
    data class Me(val name: String, val device: String)
    data class Game(val title: String, val md5: String, val file: String, val places: Int = 4)
    enum class Reach { Looking, Anywhere, RouterSaidNo, SharedAddress, AllPortsTaken }
    data class Player(val slot: Int, val name: String, val device: String, val pingMs: Int?, val you: Boolean, val host: Boolean, val thisWifi: Boolean)
    sealed interface State
    data object Idle : State
    data class Hosting(val game: Game, val code: String?, val reach: Reach, val players: List<Player>, val public: Boolean) : State
    data class Connecting(val hostName: String?) : State
    data class InRoom(val hostName: String, val game: Game, val players: List<Player>, val hostPing: Int?) : State
    sealed interface Ended : State
    data class Closed(val hostName: String?) : Ended
    data class Full(val hostName: String?, val again: Target) : Ended
    data class Mismatch(val hostName: String?, val hostGame: Game, val mine: Game) : Ended
    data class Unreachable(val hostName: String?, val fromCode: Boolean = false) : Ended
    data class Target(val ip: String, val port: Int, val hostName: String?, val fromCode: Boolean = false)
    data class FoundRoom(val ip: String, val port: Int, val hostName: String, val device: String, val game: String, val md5: String,
                         val players: Int, val code: String, val pingMs: Int?, val seenAt: Long)
    data class Go(val md5: String, val join: String, val name: String, val key: String? = null)
    /** The host's start fields (PlayTogether.HostStart). */
    data class HostStart(val serve: String, val join: String, val name: String, val keys: String)

    val state: StateFlow<State> get() = MutableStateFlow(Idle)
    val rooms: StateFlow<List<FoundRoom>> get() = MutableStateFlow(emptyList())
    val pings: StateFlow<Map<String, Int>> get() = MutableStateFlow(emptyMap())
    val go: StateFlow<Go?> get() = MutableStateFlow(null)
    val idle: Boolean get() = state.value is Idle
    /** Rooms can be offered at all (item 12: the bundled core exports the netplay hooks). */
    val roomsAvailable: Boolean get() = false
    fun initRooms() {}
    fun browse() {}
    fun stopBrowsing() {}
    fun watchRooms() {}
    fun unwatchRooms() {}
    fun leave() {}
    fun endedSeen() {}
    fun goTaken() {}
    fun host(me: Me, game: Game): Boolean = false
    fun join(me: Me, target: Target, mine: Game, findGame: (String) -> Game?) {}
    fun targetForCode(code: String): Target? = null
    fun startGame(): HostStart? = null
    fun debugRoom(game: Game) {}
    fun setPublic(public: Boolean) {}
}

object NetplayUnavailable : Netplay

/** The VRU speech model (item 13 on Linux): no VRU support, so a VRU game starts without the model ask. */
interface Voice {
    /** One model, mirroring SpeechModels.Model. */
    data class Model(val lang: String, val name: String, val file: String, val md5: String?, val bytes: Long,
                     val label: StrId, val withArticle: StrId) {
        val mb: Long get() = (bytes + 500_000) / 1_000_000
    }
    class Failed(val why: String, val res: StrId, val arg: Any? = null, cause: Throwable? = null) :
        java.io.IOException(why, cause)
    fun ready(gameCode: String?): Boolean = true
    fun supported(gameCode: String?): Boolean = false
    fun forCode(code: String?): Model? = null
    fun models(): List<Model> = emptyList()
    fun ready(m: Model): Boolean = true
    fun partBytes(m: Model): Long = 0
    fun downloadedAt(m: Model): Long = 0
    fun sizeOnDevice(m: Model): Long = 0
    fun isPikachu(code: String?): Boolean = code != null && code.length == 4 && code.substring(1, 3) == "PG"
    /** Blocks; throws [Failed]. */
    fun download(m: Model, progress: (Long, Long) -> Unit, alive: () -> Boolean) {}
    fun downloadFresh(m: Model, progress: (Long, Long) -> Unit, alive: () -> Boolean) {}
    fun remove(m: Model) {}
}

object VoiceUnavailable : Voice

/** State requests (item 12 on Linux): nothing asked. Types mirror StateRequests'. */
interface StateRequestsPort {
    enum class Kind { Gameplay, Problem }
    data class Wanted(val md5: String, val kind: Kind, val need: String, val title: String = "", val why: String = "")
    data class RingEntry(val path: String, val takenAt: Long, val drew3d: Boolean, val playAt: Long = 180)
    data class Ask(val wanted: Wanted, val state: RingEntry)
    enum class Answer { Yes, No, NotThisGame, Never }
    fun ringFor(md5: String): Boolean = false
    fun asking(): Boolean = false
    fun wanted(): Map<String, Wanted> = emptyMap()
    fun check(md5: String?): Ask? = null
    fun sweep() {}
    fun answer(ask: Ask, answer: Answer, saveName: String?) {}
    suspend fun uploadMaybeSend() {}
    /** About › Ask for save states is on. */
    fun askingOn(): Boolean = false
    fun setAsking(on: Boolean) {}
}

object StateRequestsUnavailable : StateRequestsPort

/** Opt-in reports (item 12 on Linux): off, never asked. */
interface ReportsPort {
    val on: Boolean get() = false
    val asked: Boolean get() = true
    fun setOn(on: Boolean) {}
    enum class Outcome { Sent, NothingToSend, Failed, DayLimit, SlowDown }
    suspend fun maybeSend(force: Boolean = false): Outcome? = null
    val lastSentAt: Long get() = 0
    val sentDayLabel: String? get() = null
    val shownId: String get() = ""
    fun newId() {}
}

object ReportsUnavailable : ReportsPort

/** Cheat-list downloads (item 12 on Linux): the download row is hidden; own and imported cheats work. */
interface CheatDownloads {
    val available: Boolean get() = false
    /** Which games have widescreen/60 fps codes, by header key, from the kept index. */
    fun extrasByKey(): Map<String, Set<String>> = emptyMap()
    /** How many games the kept lists have widescreen / 60 fps codes for; null when no index is kept. */
    fun extrasCounts(): Pair<Int, Int>? = null
    suspend fun prefetch(keys: Collection<List<String>>) {}
    suspend fun sourcesForGame(keys: List<String>, download: Boolean): Map<String, List<Cheat>>? = null
    sealed interface Outcome {
        data class Found(val cheats: List<Cheat>) : Outcome
        data object None : Outcome
        data object Offline : Outcome
    }
    suspend fun forGame(keys: List<String>, download: Boolean): Outcome = Outcome.Offline
}

object CheatDownloadsUnavailable : CheatDownloads

/** The updater (item 12 on Linux, notify-only): no checks, no prompt, no toast. */
interface AppUpdater {
    sealed interface Check {
        data class Newer(val release: com.joeysretro.joey64.launcher.update.Releases.Release) : Check
        data object UpToDate : Check
        data object Failed : Check
    }
    val available: Boolean get() = false
    val testing: Boolean get() = false
    val justUpdated: String? get() = null
    val installedVersion: String get() = ""
    val installedCode: Long get() = 0
    val lastCheck: Long get() = 0
    fun checkDue(): Boolean = false
    suspend fun check(): Check = Check.Failed
    fun skipped(): String? = null
    fun skip(version: String) {}
    fun setTesting(on: Boolean) {}
    suspend fun download(release: com.joeysretro.joey64.launcher.update.Releases.Release, onBytes: (Long) -> Unit): File =
        throw java.io.IOException("no updater")
    /** The installed version's release notes, kept when it was downloaded. */
    fun notes(version: String): String? = null
    fun canInstall(): Boolean = false
    fun openInstallSetting() {}
    fun openInstaller(apk: File): Boolean = false
    fun install(apk: File): Boolean = false
}

object AppUpdaterUnavailable : AppUpdater

/** Video hooks the launcher kicks on resume (item 11 on Linux): no-ops. */
interface VideoHooks {
    fun onLauncherResume() {}
    fun onLauncherStart() {}
    fun libraryOrientation(): Int? = null
    /** All games' Screen orientation changed: turn the library now (Android: LauncherActivity.applyTurn; item 13 on Linux). */
    fun applyLibraryTurn() {}
    /** Ask for the notification permission (texture-pack conversion); the answer is the system's. */
    fun askNotifications() {}
    /** The library's pipeline warm-up kick (Android: PipelineRecords/PipelineWarmup). Blocks: call off the main thread. */
    fun warmPipelines(headerKeys: List<String?>, md5s: List<String>?) {}
    /** The per-GPU data refresh on resume (Android: GpuOrder/GpuSwitches). Blocks. */
    fun refreshGpuData() {}
    /** A game is running in this process (Android: MainActivity.gameRunning). */
    val gameRunning: Boolean get() = false
    /** The TV's Bluetooth pairing page can be opened (Android TV); its row is hidden where it can't. */
    val bluetoothSettingsAvailable: Boolean get() = false
    fun openBluetoothSettings(): Boolean = false
    /** Calls [listener] when a controller connects or changes; returns the unregister. */
    fun onControllerChanged(listener: () -> Unit): () -> Unit = {}
}

object VideoHooksUnavailable : VideoHooks

/**
 * Texture-pack conversion (item 11 on Linux): the background converter's
 * status and kicks for Settings › Video. Android delegates TexConvert;
 * Linux reads the status file and its kick is a named stand-in until
 * item 11's converter lands (packs still add and list).
 */
interface TexConversion {
    val status: StateFlow<com.joeysretro.joey64.video.TexConvStatus?> get() = MutableStateFlow(null)
    /** Finished conversions to tell the user about once (Linux results.json; Android notifies itself). */
    val results: StateFlow<List<com.joeysretro.joey64.video.TexResult>> get() = MutableStateFlow(emptyList())
    /** The popup for [id] was shown: forget that result (deletes its results.json entry on Linux). */
    fun resultShown(id: String) {}
    fun refresh() {}
    fun kick() {}
    fun stopFor(packId: String) {}
    /** The notification question may be asked now (caps.notificationAsk gates it first). */
    fun shouldAsk(): Boolean = false
    fun asked() {}
}

object TexConversionUnavailable : TexConversion

/** The ports one platform hands the library. Android builds its own in :app; Linux takes the stand-ins until their items land. */
class LibraryPorts(
    val network: NetworkState = NetworkStateUnavailable,
    val device: LibraryDeviceInfo,
    val pickerStarts: PickerStarts = PickerStartsUnavailable,
    val achievements: Achievements = AchievementsUnavailable,
    val netplay: Netplay = NetplayUnavailable,
    val voice: Voice = VoiceUnavailable,
    val stateRequests: StateRequestsPort = StateRequestsUnavailable,
    val reports: ReportsPort = ReportsUnavailable,
    val cheatDownloads: CheatDownloads = CheatDownloadsUnavailable,
    val updater: AppUpdater = AppUpdaterUnavailable,
    val video: VideoHooks = VideoHooksUnavailable,
    val tex: TexConversion = TexConversionUnavailable,
    /** A user driver was added/removed: mirror it to/from the data folder (Android: DriverMirror). */
    val onDriverAdded: () -> Unit = {},
    val onDriverRemoved: (String) -> Unit = {},
    /** A texture pack was removed: cancel its result notification (Android). */
    val onTexPackRemoved: (String) -> Unit = {},
    /** Bumped when a bring-in replaced the library lists (Android: SettingsMirror.broughtIn). */
    val settingsBroughtIn: StateFlow<Int> = MutableStateFlow(0),
    /** Pushes every picked-folder working copy back (Android: SrmSync.pushAll). Blocks. */
    val pushAllSaves: () -> Boolean = { true },
    /** Forgets the working-copy sync stamps after a data-folder switch (Android: SrmSync.forget). */
    val forgetSaveSync: () -> Unit = {},
    /** One game's Saves page data (Android: SrmSync/Transfer Pak hooks; Linux plain until item 9). */
    /** The Paks row's value for a game (item 8's PaksPopup on Android; empty on Linux until then). */
    val paksLabel: (String) -> String = { "" },
    val saveManager: (com.joeysretro.joey64.launcher.host.JoeyPlatform, String) -> com.joeysretro.joey64.saves.SaveManager =
        { platform, name -> com.joeysretro.joey64.saves.SaveManager(platform, name) },
    /** The settings' copy follows a data-folder move (Android: SettingsMirror.moved). */
    val settingsMoved: suspend (oldTree: String?, onLoading: () -> Unit) -> Unit = { _, _ -> },
    /** Added GPU drivers follow a data-folder move (Android: DriverMirror.sync). */
    val driversMoved: suspend () -> Unit = {},
    /** True once after a language pick restarted the launcher (Android: AppLanguage.takeReopen). */
    val reopenSettings: () -> Boolean = { false },
    /** A texture-pack notification's game to open in Settings (Android: TexConvert.openPanel). */
    val texOpen: kotlinx.coroutines.flow.MutableStateFlow<Pair<String, String>?> =
        kotlinx.coroutines.flow.MutableStateFlow(null),
) {
    companion object {
        /** The Linux stand-ins still in place, by name: an item that lands its actual deletes one (and this list shrinks). */
        val UNAVAILABLE = listOf(
            "VoiceUnavailable",
        )
    }
}

/** A device info with no user-set name and a fixed model (tests, and Linux before its actual is read). */
class FixedDeviceInfo(private val model: String) : LibraryDeviceInfo {
    override fun deviceName(): String? = null
    override fun model(): String = model
    override fun is24Hour(): Boolean = localeIs24Hour()
}

/** The model from a device-tree file's bytes: NUL-terminated, trimmed. */
fun deviceTreeModel(bytes: ByteArray): String? =
    bytes.decodeToString().trim('\u0000', ' ', '\n', '\r', '\t').takeIf { it.isNotEmpty() }

/** Linux's model: /proc/device-tree/model, else the DMI product name. */
fun linuxModel(
    deviceTree: File = File("/proc/device-tree/model"),
    dmi: File = File("/sys/class/dmi/id/product_name"),
): String {
    runCatching { deviceTreeModel(deviceTree.readBytes()) }.getOrNull()?.let { return it }
    runCatching { dmi.readText().trim().takeIf { it.isNotEmpty() } }.getOrNull()?.let { return it }
    return "Linux handheld"
}
