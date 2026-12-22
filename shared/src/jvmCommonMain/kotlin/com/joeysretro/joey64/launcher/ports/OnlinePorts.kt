package com.joeysretro.joey64.launcher.ports

import com.joeysretro.joey64.achievements.RaBadges
import com.joeysretro.joey64.achievements.RaBridge
import com.joeysretro.joey64.achievements.RaGameList
import com.joeysretro.joey64.achievements.RaHardcore
import com.joeysretro.joey64.achievements.RaLeaderboards
import com.joeysretro.joey64.achievements.RaLibraryFetch
import com.joeysretro.joey64.achievements.RaSettings
import com.joeysretro.joey64.achievements.UnlockSound
import com.joeysretro.joey64.cheats.Cheat
import com.joeysretro.joey64.cheats.CheatLists
import com.joeysretro.joey64.launcher.update.AppUpdates
import com.joeysretro.joey64.launcher.update.Releases
import com.joeysretro.joey64.netplay.PlayTogether
import com.joeysretro.joey64.netplay.RoomList
import com.joeysretro.joey64.platform.OnlineEnv
import com.joeysretro.joey64.reports.ReportPrefs
import com.joeysretro.joey64.reports.ReportSender
import com.joeysretro.joey64.staterequest.StateRequests
import com.joeysretro.joey64.staterequest.StateUpload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Item 12: the online ports over the shared feature objects, built the
 * same way on Android and Linux from the process [OnlineEnv]. The
 * platform layers differ only in the env's seams (and the updater's
 * install hooks, Android-only).
 */

fun onlineAchievements(env: OnlineEnv): Achievements = object : Achievements {
    private val _account = MutableStateFlow<Achievements.Account?>(null)
    override val account: StateFlow<Achievements.Account?> = _account
    init {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            RaBridge.account.collect { now ->
                _account.value = now?.let { Achievements.Account(it.display, it.score, it.softcore, it.avatar, it.user) }
            }
        }
    }
    private val _signIn = MutableStateFlow<Achievements.SignInState>(Achievements.SignInState.Idle)
    override val signInState: StateFlow<Achievements.SignInState> = _signIn
    init {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            RaBridge.signInState.collect { now ->
                _signIn.value = when (now) {
                    RaBridge.SignInState.Idle -> Achievements.SignInState.Idle
                    RaBridge.SignInState.Busy -> Achievements.SignInState.Busy
                    RaBridge.SignInState.Wrong -> Achievements.SignInState.Wrong
                    is RaBridge.SignInState.Failed -> Achievements.SignInState.Failed(now.message)
                }
            }
        }
    }
    override fun signIn(user: String, password: String) = RaBridge.signIn(user, password)
    override fun cancelSignIn() = RaBridge.cancelSignIn()
    override fun clearSignInError() = RaBridge.clearSignInError()
    override fun signOut() = RaBridge.signOut()
    override val proxyHost: StateFlow<String?> get() = RaBridge.proxyHost
    override fun unsentCount(): Int = RaBridge.unsentCount()
    override fun recheckProxy() = RaBridge.recheckProxy()
    override val hardcoreAvailable: Boolean get() = RaHardcore.available(env)
    override fun playUnlockSound(choice: com.joeysretro.joey64.achievements.UnlockSoundChoice, volume: Int) =
        UnlockSound.play(env, choice, volume)
    override fun stopUnlockSound() = UnlockSound.stop()
    override fun hasOwnUnlockSound(): Boolean = UnlockSound.ownFile(env).isFile
    override fun importOwnUnlockSound(ref: String): String? = UnlockSound.importOwn(env, ref)
    override val hardcoreWanted: Boolean get() = RaHardcore.wanted(env)
    override val hardcoreOn: Boolean get() = RaHardcore.on()
    override fun refreshSetList(): Boolean = RaGameList.refreshIfOld(env, RaBridge.agent)
    override suspend fun fetchMissing() { RaLibraryFetch.fetchMissing(env, RaBridge.agent) }
    override fun setHashes(): Set<String> = RaGameList.hashes(env).orEmpty()
    override val debugCache: Map<Long, Pair<String, String>>? get() = RaBridge.debugCache
    override fun gameInfo(): String = RaBridge.gameInfo()
    override fun achievementList(): String = RaBridge.achievementList()
    override fun badgeKept(url: String): File? = RaBadges.kept(env, url)
    override fun badgeAwait(url: String, timeoutMs: Long): File? = RaBadges.await(env, url, timeoutMs)
    override val unofficial: Boolean get() = RaSettings.current(env.kv).unofficial
    private val _popWarning = MutableStateFlow(true)
    override val popWarning: StateFlow<Boolean> = _popWarning
    init {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            RaSettings.options(env.kv).collect { _popWarning.value = it?.popWarning ?: true }
        }
    }
    override fun boards(): List<com.joeysretro.joey64.achievements.RaBoard> = RaLeaderboards.list()
    override suspend fun boardEntries(board: Int, around: Boolean, first: Int, count: Int):
        com.joeysretro.joey64.achievements.RaEntries? = RaLeaderboards.entries(board, around, first, count)
}

/** PlayTogether/RoomList behind the Netplay port, mirroring state into the port's types. */
fun onlineNetplay(env: OnlineEnv): Netplay = object : Netplay {
    private fun game(g: PlayTogether.Game) = Netplay.Game(g.title, g.md5, g.file, g.places)
    private fun game(g: Netplay.Game) = PlayTogether.Game(g.title, g.md5, g.file, g.places)
    private fun target(t: PlayTogether.Target) = Netplay.Target(t.ip, t.port, t.hostName, t.fromCode)
    private fun target(t: Netplay.Target) = PlayTogether.Target(t.ip, t.port, t.hostName, t.fromCode)
    private fun player(p: PlayTogether.Player) =
        Netplay.Player(p.slot, p.name, p.device, p.pingMs, p.you, p.host, p.thisWifi)
    private fun state(s: PlayTogether.State): Netplay.State = when (s) {
        is PlayTogether.Idle -> Netplay.Idle
        is PlayTogether.Hosting -> Netplay.Hosting(game(s.game), s.code,
            Netplay.Reach.valueOf(s.reach.name), s.players.map { player(it) }, s.public)
        is PlayTogether.Connecting -> Netplay.Connecting(s.hostName)
        is PlayTogether.InRoom -> Netplay.InRoom(s.hostName, game(s.game), s.players.map { player(it) }, s.hostPing)
        is PlayTogether.Closed -> Netplay.Closed(s.hostName)
        is PlayTogether.Full -> Netplay.Full(s.hostName, target(s.again))
        is PlayTogether.Mismatch -> Netplay.Mismatch(s.hostName, game(s.hostGame), game(s.mine))
        is PlayTogether.Unreachable -> Netplay.Unreachable(s.hostName, s.fromCode)
    }
    private val _state = MutableStateFlow<Netplay.State>(Netplay.Idle)
    override val state: StateFlow<Netplay.State> = _state
    private val _rooms = MutableStateFlow<List<Netplay.FoundRoom>>(emptyList())
    override val rooms: StateFlow<List<Netplay.FoundRoom>> = _rooms
    private val _go = MutableStateFlow<Netplay.Go?>(null)
    override val go: StateFlow<Netplay.Go?> = _go
    override val pings: StateFlow<Map<String, Int>> get() = PlayTogether.pings
    override val roomsAvailable: Boolean get() = env.coreFeatures().netplay
    init {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        scope.launch { PlayTogether.state.collect { _state.value = state(it) } }
        scope.launch {
            PlayTogether.rooms.collect { rs ->
                _rooms.value = rs.map { Netplay.FoundRoom(it.ip, it.port, it.hostName, it.device, it.game, it.md5, it.players, it.code, it.pingMs, it.seenAt) }
            }
        }
        scope.launch { PlayTogether.go.collect { _go.value = it?.let { g -> Netplay.Go(g.md5, g.join, g.name, g.key) } } }
    }
    override fun initRooms() = RoomList.init(env)
    override fun browse() = PlayTogether.browse(env)
    override fun stopBrowsing() = PlayTogether.stopBrowsing()
    override fun watchRooms() = RoomList.watch()
    override fun unwatchRooms() = RoomList.unwatch()
    override fun leave() = PlayTogether.leave()
    override fun endedSeen() = PlayTogether.endedSeen()
    override fun goTaken() = PlayTogether.goTaken()
    override fun host(me: Netplay.Me, game: Netplay.Game): Boolean =
        PlayTogether.host(env, PlayTogether.Me(me.name, me.device), game(game))
    override fun join(me: Netplay.Me, target: Netplay.Target, mine: Netplay.Game, findGame: (String) -> Netplay.Game?) =
        PlayTogether.join(PlayTogether.Me(me.name, me.device), target(target), game(mine)) { md5 -> findGame(md5)?.let { game(it) } }
    override fun targetForCode(code: String): Netplay.Target? = PlayTogether.targetForCode(code)?.let { target(it) }
    override fun startGame(): Netplay.HostStart? =
        PlayTogether.startGame()?.let { Netplay.HostStart(it.serve, it.join, it.name, it.keys) }
    override fun debugRoom(game: Netplay.Game) = PlayTogether.debugRoom(game(game))
    override fun setPublic(public: Boolean) = PlayTogether.setPublic(public)
}

fun onlineStateRequests(env: OnlineEnv): StateRequestsPort = object : StateRequestsPort {
    private fun wanted(w: StateRequests.Wanted) = StateRequestsPort.Wanted(
        w.md5, StateRequestsPort.Kind.valueOf(w.kind.name), w.need, w.title, w.why)
    private fun ask(a: StateRequests.Ask) = StateRequestsPort.Ask(
        wanted(a.wanted), StateRequestsPort.RingEntry(a.state.path, a.state.takenAt, a.state.drew3d, a.state.playAt))
    private fun ask(a: StateRequestsPort.Ask) = StateRequests.Ask(
        StateRequests.Wanted(a.wanted.md5, StateRequests.Kind.valueOf(a.wanted.kind.name), a.wanted.need, a.wanted.title, a.wanted.why),
        StateRequests.RingEntry(a.state.path, a.state.takenAt, a.state.drew3d, a.state.playAt))
    override fun ringFor(md5: String): Boolean = StateRequests.ringFor(env, md5)
    override fun asking(): Boolean = StateRequests.asking(env)
    override fun wanted(): Map<String, StateRequestsPort.Wanted> =
        StateRequests.wanted(env).mapValues { wanted(it.value) }
    override fun check(md5: String?): StateRequestsPort.Ask? =
        md5?.let { StateRequests.check(env, it) }?.let { ask(it) }
    override fun sweep() = StateRequests.sweep(env)
    override fun answer(ask: StateRequestsPort.Ask, answer: StateRequestsPort.Answer, saveName: String?) =
        StateRequests.answer(env, ask(ask), StateRequests.Answer.valueOf(answer.name), saveName)
    override suspend fun uploadMaybeSend() { StateUpload.maybeSend(env) }
    override fun askingOn(): Boolean = StateRequests.asking(env)
    override fun setAsking(on: Boolean) = StateRequests.setAsking(env, on)
}

fun onlineReports(env: OnlineEnv): ReportsPort = object : ReportsPort {
    override val on: Boolean get() = ReportPrefs.on(env)
    override val asked: Boolean get() = ReportPrefs.asked(env)
    override fun setOn(on: Boolean) = ReportPrefs.setOn(env, on)
    override suspend fun maybeSend(force: Boolean): ReportsPort.Outcome? =
        ReportSender.maybeSend(env, force)?.let { ReportsPort.Outcome.valueOf(it.name) }
    override val lastSentAt: Long get() = ReportPrefs.lastSentAt(env)
    override val sentDayLabel: String? get() = ReportPrefs.sentDayLabel(ReportPrefs.lastSentDay(env))
    override val shownId: String get() = ReportPrefs.shownId(env)
    override fun newId() { ReportPrefs.newId(env) }
}

fun onlineCheatDownloads(env: OnlineEnv): CheatDownloads = object : CheatDownloads {
    override val available: Boolean = true
    override fun extrasByKey(): Map<String, Set<String>> = CheatLists(env).extrasByKey()
    override fun extrasCounts(): Pair<Int, Int>? = CheatLists(env).extrasCounts()
    override suspend fun prefetch(keys: Collection<List<String>>) = CheatLists(env).prefetch(keys)
    override suspend fun sourcesForGame(keys: List<String>, download: Boolean): Map<String, List<Cheat>>? =
        CheatLists(env).sourcesForGame(keys, download)
    override suspend fun forGame(keys: List<String>, download: Boolean): CheatDownloads.Outcome =
        when (val r = CheatLists(env).forGame(keys, download)) {
            is CheatLists.Outcome.Found -> CheatDownloads.Outcome.Found(r.cheats)
            CheatLists.Outcome.None -> CheatDownloads.Outcome.None
            CheatLists.Outcome.Offline -> CheatDownloads.Outcome.Offline
        }
}

/** The updater port; [install] hooks are Android's (Linux's defaults refuse: notify-only). */
fun onlineUpdater(
    env: OnlineEnv,
    canInstallNow: () -> Boolean = { env.update.canInstall },
    openInstallSetting: () -> Unit = {},
    openInstaller: (File) -> Boolean = { false },
    install: (File) -> Boolean = { false },
): AppUpdater = object : AppUpdater {
    override val available: Boolean = true
    override val testing: Boolean get() = AppUpdates.testing(env)
    override val justUpdated: String? get() = AppUpdates.justUpdated(env)
    override val installedVersion: String get() = AppUpdates.installedVersion(env)
    override val installedCode: Long get() = AppUpdates.installedCode(env)
    override val lastCheck: Long get() = AppUpdates.lastCheck(env)
    override fun checkDue(): Boolean = AppUpdates.checkDue(env)
    override suspend fun check(): AppUpdater.Check =
        when (val r = AppUpdates.check(env)) {
            is AppUpdates.Check.Newer -> AppUpdater.Check.Newer(r.release)
            AppUpdates.Check.UpToDate -> AppUpdater.Check.UpToDate
            AppUpdates.Check.Failed -> AppUpdater.Check.Failed
        }
    override fun skipped(): String? = AppUpdates.skipped(env)
    override fun skip(version: String) = AppUpdates.skip(env, version)
    override fun setTesting(on: Boolean) = AppUpdates.setTesting(env, on)
    override suspend fun download(release: Releases.Release, onBytes: (Long) -> Unit): File =
        AppUpdates.download(env, release, onBytes)
    override fun notes(version: String): String? = AppUpdates.notes(env, version)
    override fun canInstall(): Boolean = canInstallNow()
    override fun openInstallSetting() = openInstallSetting()
    override fun openInstaller(apk: File): Boolean = openInstaller(apk)
    override fun install(apk: File): Boolean = install(apk)
}
