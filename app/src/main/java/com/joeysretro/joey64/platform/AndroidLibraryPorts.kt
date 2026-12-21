package com.joeysretro.joey64.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import com.joeysretro.joey64.MainActivity
import com.joeysretro.joey64.achievements.RaBridge
import com.joeysretro.joey64.achievements.current
import com.joeysretro.joey64.achievements.options
import com.joeysretro.joey64.achievements.RaGameList
import com.joeysretro.joey64.achievements.RaHardcore
import com.joeysretro.joey64.achievements.RaLibraryFetch
import com.joeysretro.joey64.cheats.Cheat
import com.joeysretro.joey64.cheats.CheatLists
import com.joeysretro.joey64.launcher.layout.Tv
import com.joeysretro.joey64.launcher.ports.Achievements
import com.joeysretro.joey64.launcher.ports.AppUpdater
import com.joeysretro.joey64.launcher.ports.CheatDownloads
import com.joeysretro.joey64.launcher.ports.LibraryDeviceInfo
import com.joeysretro.joey64.launcher.ports.LibraryPorts
import com.joeysretro.joey64.launcher.ports.Netplay
import com.joeysretro.joey64.launcher.ports.NetworkState
import com.joeysretro.joey64.launcher.ports.PickerStarts
import com.joeysretro.joey64.launcher.ports.ReportsPort
import com.joeysretro.joey64.launcher.ports.StateRequestsPort
import com.joeysretro.joey64.launcher.ports.VideoHooks
import com.joeysretro.joey64.launcher.ports.Voice
import com.joeysretro.joey64.launcher.storage.RomFolders
import com.joeysretro.joey64.launcher.storage.SrmSync
import com.joeysretro.joey64.netplay.PlayTogether
import com.joeysretro.joey64.netplay.RoomList
import com.joeysretro.joey64.reports.ReportPrefs
import com.joeysretro.joey64.reports.ReportSender
import com.joeysretro.joey64.saves.SettingsMirror
import com.joeysretro.joey64.staterequest.StateRequests
import com.joeysretro.joey64.staterequest.StateUpload
import com.joeysretro.joey64.voice.SpeechModels
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Item 7 section 3: Android's port actuals, each calling the existing
 * object unchanged. The moved screens and models read them through
 * JoeyPlatform.ports; the feature objects themselves move in items 11-13.
 */
private val portsCache = java.util.WeakHashMap<Context, LibraryPorts>()

fun androidLibraryPorts(context: Context): LibraryPorts {
    val app = context.applicationContext
    synchronized(portsCache) { portsCache[app]?.let { return it } }
    return buildAndroidLibraryPorts(app).also { synchronized(portsCache) { portsCache[app] = it } }
}

private fun buildAndroidLibraryPorts(app: Context): LibraryPorts {
    return LibraryPorts(
        network = object : NetworkState {
            override fun hasInternet(): Boolean = try {
                val cm = app.getSystemService(ConnectivityManager::class.java)
                cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            } catch (e: Exception) { true }
            override fun onAvailable(listener: () -> Unit) {
                app.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(n: Network) = listener()
                    })
            }
        },
        device = object : LibraryDeviceInfo {
            override fun deviceName(): String? =
                try { Settings.Global.getString(app.contentResolver, "device_name") } catch (e: Exception) { null }
            override fun model(): String {
                val m = Build.MODEL.orEmpty(); val maker = Build.MANUFACTURER.orEmpty()
                return if (m.startsWith(maker, ignoreCase = true) || maker.isBlank()) m else "$maker $m"
            }
            override fun system(): String = "${model()} · Android ${Build.VERSION.RELEASE}"
            override fun detail(): String {
                val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL?.takeIf { it.isNotBlank() && it != Build.MODEL } else null
                return listOfNotNull(model(), soc, "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}).").joinToString(" · ")
            }
            override fun is24Hour(): Boolean = DateFormat.is24HourFormat(app)
            override fun closedAtAfter(savedAt: Long): Long? =
                if (Build.VERSION.SDK_INT < 30) null else try {
                    app.getSystemService(android.app.ActivityManager::class.java)
                        ?.getHistoricalProcessExitReasons(app.packageName, 0, 0)
                        ?.map { it.timestamp }?.filter { it >= savedAt }?.minOrNull()
                } catch (e: Exception) { null }
            override fun controllerConnected(): Boolean = Tv.controllerConnected(app)
            override fun totalMemBytes(): Long = try {
                val am = app.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
            } catch (e: Exception) { 0 }
        },
        pickerStarts = object : PickerStarts {
            override fun romsStart(): String = RomFolders.initialPickerUri(app).toString()
            override fun retroArchStart(): String? =
                android.provider.DocumentsContract.buildDocumentUri(
                    RomFolders.EXTERNAL_STORAGE,
                    com.joeysretro.joey64.launcher.storage.RomFolderRules.PRIMARY + ":RetroArch",
                ).toString()
            override fun fzStart(): String =
                android.provider.DocumentsContract.buildDocumentUri(
                    RomFolders.EXTERNAL_STORAGE,
                    com.joeysretro.joey64.launcher.storage.RomFolderRules.PRIMARY + ":M64Plus",
                ).toString()
            override fun gbGamesStart(romFolders: List<String>): String? {
                val docId = romFolders.firstOrNull()?.let {
                    try { android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(it)) } catch (e: Exception) { null } }
                if (docId != null && docId.contains('/')) return android.provider.DocumentsContract.buildDocumentUri(
                    RomFolders.EXTERNAL_STORAGE, docId.substringBeforeLast('/')).toString()
                return RomFolders.initialPickerUri(app).toString()
            }
            override fun gbSavesStart(): String = android.provider.DocumentsContract.buildDocumentUri(
                RomFolders.EXTERNAL_STORAGE, "primary:RetroArch/saves").toString()
            override fun ancestorStart(ref: String, folders: List<String>): String? {
                val uri = android.net.Uri.parse(ref)
                val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
                val path = docId.substringAfter(':', "").split('/').filter { it.isNotEmpty() }
                val at = path.indexOfFirst { part -> folders.any { part.equals(it, ignoreCase = true) } }
                if (at < 0) return null
                return android.provider.DocumentsContract.buildDocumentUri(
                    uri.authority, docId.substringBefore(':') + ":" + path.take(at).joinToString("/")).toString()
            }
        },
        achievements = object : Achievements {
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
            override val hardcoreAvailable: Boolean get() = RaHardcore.available(app)
            override fun playUnlockSound(choice: com.joeysretro.joey64.achievements.UnlockSoundChoice, volume: Int) =
                com.joeysretro.joey64.achievements.UnlockSound.play(app, choice, volume)
            override fun stopUnlockSound() = com.joeysretro.joey64.achievements.UnlockSound.stop()
            override fun hasOwnUnlockSound(): Boolean =
                com.joeysretro.joey64.achievements.UnlockSound.ownFile(app).isFile
            override fun importOwnUnlockSound(ref: String): String? =
                com.joeysretro.joey64.achievements.UnlockSound.importOwn(app, android.net.Uri.parse(ref))
            override val hardcoreWanted: Boolean get() = RaHardcore.wanted(app)
            override val hardcoreOn: Boolean get() = RaHardcore.on()
            override fun refreshSetList(): Boolean = RaGameList.refreshIfOld(app, RaBridge.agent)
            override suspend fun fetchMissing() { RaLibraryFetch.fetchMissing(app, RaBridge.agent) }
            override fun setHashes(): Set<String> = RaGameList.hashes(app).orEmpty()
            override val debugCache: Map<Long, Pair<String, String>>? get() = RaBridge.debugCache
            override fun gameInfo(): String = RaBridge.gameInfo()
            override fun achievementList(): String = RaBridge.achievementList()
            override fun badgeKept(url: String): java.io.File? =
                com.joeysretro.joey64.achievements.RaBadges.kept(app, url)
            override fun badgeAwait(url: String, timeoutMs: Long): java.io.File? =
                com.joeysretro.joey64.achievements.RaBadges.await(app, url, timeoutMs)
            override val unofficial: Boolean
                get() = com.joeysretro.joey64.achievements.RaSettings.current(app).unofficial
            private val _popWarning = MutableStateFlow(true)
            override val popWarning: StateFlow<Boolean> = _popWarning
            init {
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                    com.joeysretro.joey64.achievements.RaSettings.options(app).collect {
                        _popWarning.value = it?.popWarning ?: true
                    }
                }
            }
            override fun boards(): List<com.joeysretro.joey64.achievements.RaBoard> =
                com.joeysretro.joey64.achievements.RaLeaderboards.list()
            override suspend fun boardEntries(board: Int, around: Boolean, first: Int, count: Int):
                com.joeysretro.joey64.achievements.RaEntries? =
                com.joeysretro.joey64.achievements.RaLeaderboards.entries(board, around, first, count)
        },
        netplay = AndroidNetplay(app),
        voice = object : Voice {
            private fun m(m: Voice.Model) = SpeechModels.Model(m.lang, m.name, m.file, m.md5, m.bytes, m.label, m.withArticle)
            private fun m(m: SpeechModels.Model) = Voice.Model(m.lang, m.name, m.file, m.md5, m.bytes, m.label, m.withArticle)
            override fun supported(gameCode: String?): Boolean = SpeechModels.forCode(gameCode) != null
            override fun ready(gameCode: String?): Boolean =
                SpeechModels.forCode(gameCode)?.let { it.md5 == null || SpeechModels.ready(app, it) } ?: true
            override fun forCode(code: String?): Voice.Model? = SpeechModels.forCode(code)?.let { m(it) }
            override fun models(): List<Voice.Model> = listOf(m(SpeechModels.ENGLISH), m(SpeechModels.JAPANESE))
            override fun ready(m: Voice.Model): Boolean = SpeechModels.ready(app, m(m))
            override fun partBytes(m: Voice.Model): Long = SpeechModels.partBytes(app, m(m))
            override fun downloadedAt(m: Voice.Model): Long = SpeechModels.downloadedAt(app, m(m))
            override fun sizeOnDevice(m: Voice.Model): Long = SpeechModels.sizeOnDevice(app, m(m))
            override fun download(m: Voice.Model, progress: (Long, Long) -> Unit, alive: () -> Boolean) =
                try { SpeechModels.download(app, m(m), progress, alive) }
                catch (e: SpeechModels.Failed) { throw Voice.Failed(e.why, e.res, e.arg, e.cause) }
            override fun downloadFresh(m: Voice.Model, progress: (Long, Long) -> Unit, alive: () -> Boolean) =
                try { SpeechModels.downloadFresh(app, m(m), progress, alive) }
                catch (e: SpeechModels.Failed) { throw Voice.Failed(e.why, e.res, e.arg, e.cause) }
            override fun remove(m: Voice.Model) { SpeechModels.remove(app, m(m)) }
        },
        stateRequests = object : StateRequestsPort {
            private fun wanted(w: StateRequests.Wanted) = StateRequestsPort.Wanted(
                w.md5, StateRequestsPort.Kind.valueOf(w.kind.name), w.need, w.title, w.why)
            private fun ask(a: StateRequests.Ask) = StateRequestsPort.Ask(
                wanted(a.wanted), StateRequestsPort.RingEntry(a.state.path, a.state.takenAt, a.state.drew3d, a.state.playAt))
            private fun ask(a: StateRequestsPort.Ask) = StateRequests.Ask(
                StateRequests.Wanted(a.wanted.md5, StateRequests.Kind.valueOf(a.wanted.kind.name), a.wanted.need, a.wanted.title, a.wanted.why),
                StateRequests.RingEntry(a.state.path, a.state.takenAt, a.state.drew3d, a.state.playAt))
            override fun ringFor(md5: String): Boolean = StateRequests.ringFor(app, md5)
            override fun asking(): Boolean = StateRequests.asking(app)
            override fun wanted(): Map<String, StateRequestsPort.Wanted> =
                StateRequests.wanted(app).mapValues { wanted(it.value) }
            override fun check(md5: String?): StateRequestsPort.Ask? =
                md5?.let { StateRequests.check(app, it) }?.let { ask(it) }
            override fun sweep() = StateRequests.sweep(app)
            override fun answer(ask: StateRequestsPort.Ask, answer: StateRequestsPort.Answer, saveName: String?) =
                StateRequests.answer(app, ask(ask), StateRequests.Answer.valueOf(answer.name), saveName)
            override suspend fun uploadMaybeSend() { StateUpload.maybeSend(app) }
            override fun askingOn(): Boolean = StateRequests.asking(app)
            override fun setAsking(on: Boolean) = StateRequests.setAsking(app, on)
        },
        reports = object : ReportsPort {
            override val on: Boolean get() = ReportPrefs.on(app)
            override val asked: Boolean get() = ReportPrefs.asked(app)
            override fun setOn(on: Boolean) = ReportPrefs.setOn(app, on)
            override suspend fun maybeSend(force: Boolean): ReportsPort.Outcome? =
                ReportSender.maybeSend(app, force)?.let { ReportsPort.Outcome.valueOf(it.name) }
            override val lastSentAt: Long get() = ReportPrefs.lastSentAt(app)
            override val sentDayLabel: String? get() = ReportPrefs.sentDayLabel(ReportPrefs.lastSentDay(app))
            override val shownId: String get() = ReportPrefs.shownId(app)
            override fun newId() { ReportPrefs.newId(app) }
        },
        cheatDownloads = object : CheatDownloads {
            override val available: Boolean = true
            override fun extrasByKey(): Map<String, Set<String>> = CheatLists(app).extrasByKey()
            override fun extrasCounts(): Pair<Int, Int>? = CheatLists(app).extrasCounts()
            override suspend fun prefetch(keys: Collection<List<String>>) = CheatLists(app).prefetch(keys)
            override suspend fun sourcesForGame(keys: List<String>, download: Boolean): Map<String, List<Cheat>>? =
                CheatLists(app).sourcesForGame(keys, download)
            override suspend fun forGame(keys: List<String>, download: Boolean): CheatDownloads.Outcome =
                when (val r = CheatLists(app).forGame(keys, download)) {
                    is CheatLists.Outcome.Found -> CheatDownloads.Outcome.Found(r.cheats)
                    CheatLists.Outcome.None -> CheatDownloads.Outcome.None
                    CheatLists.Outcome.Offline -> CheatDownloads.Outcome.Offline
                }
        },
        updater = object : AppUpdater {
            override val available: Boolean = true
            override val testing: Boolean get() = com.joeysretro.joey64.launcher.update.AppUpdates.testing(app)
            override val justUpdated: String? get() = com.joeysretro.joey64.launcher.update.AppUpdates.justUpdated(app)
            override val installedVersion: String get() = com.joeysretro.joey64.launcher.update.AppUpdates.installedVersion(app)
            override val installedCode: Long get() = com.joeysretro.joey64.launcher.update.AppUpdates.installedCode(app)
            override val lastCheck: Long get() = com.joeysretro.joey64.launcher.update.AppUpdates.lastCheck(app)
            override fun checkDue(): Boolean = com.joeysretro.joey64.launcher.update.AppUpdates.checkDue(app)
            override suspend fun check(): AppUpdater.Check =
                when (val r = com.joeysretro.joey64.launcher.update.AppUpdates.check(app)) {
                    is com.joeysretro.joey64.launcher.update.AppUpdates.Check.Newer -> AppUpdater.Check.Newer(r.release)
                    com.joeysretro.joey64.launcher.update.AppUpdates.Check.UpToDate -> AppUpdater.Check.UpToDate
                    com.joeysretro.joey64.launcher.update.AppUpdates.Check.Failed -> AppUpdater.Check.Failed
                }
            override fun skipped(): String? = com.joeysretro.joey64.launcher.update.AppUpdates.skipped(app)
            override fun skip(version: String) = com.joeysretro.joey64.launcher.update.AppUpdates.skip(app, version)
            override fun setTesting(on: Boolean) = com.joeysretro.joey64.launcher.update.AppUpdates.setTesting(app, on)
            override suspend fun download(
                release: com.joeysretro.joey64.launcher.update.Releases.Release, onBytes: (Long) -> Unit,
            ): java.io.File = com.joeysretro.joey64.launcher.update.AppUpdates.download(app, release, onBytes)
            override fun notes(version: String): String? =
                com.joeysretro.joey64.launcher.update.AppUpdates.notes(app, version)
            override fun canInstall(): Boolean = com.joeysretro.joey64.launcher.update.AppUpdates.canInstall(app)
            override fun openInstallSetting() = com.joeysretro.joey64.launcher.update.AppUpdates.openInstallSetting(app)
            override fun openInstaller(apk: java.io.File): Boolean =
                com.joeysretro.joey64.launcher.update.AppUpdates.openInstaller(app, apk)
            override fun install(apk: java.io.File): Boolean =
                com.joeysretro.joey64.launcher.update.AppUpdates.install(app, apk)
        },
        video = object : VideoHooks {
            override fun warmPipelines(headerKeys: List<String?>, md5s: List<String>?) {
                try { com.joeysretro.joey64.video.PipelineRecords.prefetch(app, headerKeys) }
                catch (e: Exception) { com.joeysretro.joey64.JLog.w("Joey64Warm", "pipeline records: $e") }
                com.joeysretro.joey64.video.PipelineWarmup.kick(app, md5s)
            }
            override fun applyLibraryTurn() {
                // The launcher activity applies it on resume/start; a live change
                // is picked up there. Direct: broadcast through the activity if present.
                com.joeysretro.joey64.launcher.LauncherActivity.applyTurnNow()
            }
            override fun askNotifications() {
                com.joeysretro.joey64.launcher.LauncherActivity.askNotificationsNow()
            }
            override fun refreshGpuData() {
                com.joeysretro.joey64.GpuOrder.refresh(app)
                com.joeysretro.joey64.GpuSwitchesAndroid.refresh(app)
            }
            override val gameRunning: Boolean get() = MainActivity.gameRunning
            override val bluetoothSettingsAvailable: Boolean = true
            override fun openBluetoothSettings(): Boolean =
                listOf(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS, android.provider.Settings.ACTION_SETTINGS)
                    .any { action -> try { app.startActivity(android.content.Intent(action).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (e: Exception) { false } }
            override fun onControllerChanged(listener: () -> Unit): () -> Unit {
                val im = app.getSystemService(android.hardware.input.InputManager::class.java)
                val l = object : android.hardware.input.InputManager.InputDeviceListener {
                    override fun onInputDeviceAdded(id: Int) = listener()
                    override fun onInputDeviceRemoved(id: Int) {}
                    override fun onInputDeviceChanged(id: Int) = listener()
                }
                im?.registerInputDeviceListener(l, android.os.Handler(android.os.Looper.getMainLooper()))
                return { im?.unregisterInputDeviceListener(l) }
            }
        },
        settingsBroughtIn = SettingsMirror.broughtIn,
        pushAllSaves = { SrmSync.pushAll(app) },
        forgetSaveSync = { SrmSync.forget(app) },
        paksLabel = { name -> com.joeysretro.joey64.launcher.screens.paksLabel(AndroidJoeyPlatform(app), name) },
        saveManager = { _, name -> com.joeysretro.joey64.saves.SaveManager(app, name) },
        settingsMoved = { old, onLoading -> SettingsMirror.moved(app, old, onLoading) },
        driversMoved = { com.joeysretro.joey64.video.DriverMirror.sync(app) },
        reopenSettings = { com.joeysretro.joey64.launcher.text.AppLanguage.takeReopen(app) },
        texOpen = com.joeysretro.joey64.video.TexConvert.openPanel,
        tex = object : com.joeysretro.joey64.launcher.ports.TexConversion {
            private val _status = MutableStateFlow<com.joeysretro.joey64.video.TexConvStatus?>(null)
            override val status: StateFlow<com.joeysretro.joey64.video.TexConvStatus?> = _status
            init {
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                    androidx.compose.runtime.snapshotFlow { com.joeysretro.joey64.video.TexConvert.status.value }
                        .collect { _status.value = it }
                }
            }
            override fun refresh() = com.joeysretro.joey64.video.TexConvert.refresh(app)
            override fun kick() = com.joeysretro.joey64.video.TexConvert.kick(app)
            override fun stopFor(packId: String) = com.joeysretro.joey64.video.TexConvert.stopFor(app, packId)
            override fun shouldAsk(): Boolean = com.joeysretro.joey64.video.TexConvert.shouldAsk(app)
            override fun asked() = com.joeysretro.joey64.video.TexConvert.asked(app)
        },
        onDriverAdded = { com.joeysretro.joey64.video.DriverMirror.syncSoon(app) },
        onDriverRemoved = { name -> com.joeysretro.joey64.video.DriverMirror.removed(app, name) },
        onTexPackRemoved = { id ->
            try {
                app.getSystemService(android.app.NotificationManager::class.java)
                    ?.cancel(com.joeysretro.joey64.video.TexConvertService.resultId(id))
            } catch (e: Exception) {}
        },
    )
}

/** PlayTogether/RoomList behind the Netplay port, mirroring state into the port's types. */
private class AndroidNetplay(private val app: Context) : Netplay {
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
    override fun initRooms() = RoomList.init(app)
    override fun browse() = PlayTogether.browse(app)
    override fun stopBrowsing() = PlayTogether.stopBrowsing()
    override fun watchRooms() = RoomList.watch()
    override fun unwatchRooms() = RoomList.unwatch()
    override fun leave() = PlayTogether.leave()
    override fun endedSeen() = PlayTogether.endedSeen()
    override fun goTaken() = PlayTogether.goTaken()
    override fun host(me: Netplay.Me, game: Netplay.Game): Boolean =
        PlayTogether.host(app, PlayTogether.Me(me.name, me.device), game(game))
    override fun join(me: Netplay.Me, target: Netplay.Target, mine: Netplay.Game, findGame: (String) -> Netplay.Game?) =
        PlayTogether.join(PlayTogether.Me(me.name, me.device), target(target), game(mine)) { md5 -> findGame(md5)?.let { game(it) } }
    override fun targetForCode(code: String): Netplay.Target? = PlayTogether.targetForCode(code)?.let { target(it) }
    override fun startGame(): Netplay.HostStart? =
        PlayTogether.startGame()?.let { Netplay.HostStart(it.serve, it.join, it.name, it.keys) }
    override fun debugRoom(game: Netplay.Game) = PlayTogether.debugRoom(game(game))
    override fun setPublic(public: Boolean) = PlayTogether.setPublic(public)
}
