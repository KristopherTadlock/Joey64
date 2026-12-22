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
        network = androidOnlineEnv(app).network,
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
        achievements = com.joeysretro.joey64.launcher.ports.onlineAchievements(androidOnlineEnv(app)),
        netplay = com.joeysretro.joey64.launcher.ports.onlineNetplay(androidOnlineEnv(app)),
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
        stateRequests = com.joeysretro.joey64.launcher.ports.onlineStateRequests(androidOnlineEnv(app)),
        reports = com.joeysretro.joey64.launcher.ports.onlineReports(androidOnlineEnv(app)),
        cheatDownloads = com.joeysretro.joey64.launcher.ports.onlineCheatDownloads(androidOnlineEnv(app)),
        updater = com.joeysretro.joey64.launcher.ports.onlineUpdater(
            androidOnlineEnv(app),
            canInstallNow = { com.joeysretro.joey64.launcher.update.AndroidUpdateInstall.canInstall(app) },
            openInstallSetting = { com.joeysretro.joey64.launcher.update.AndroidUpdateInstall.openInstallSetting(app) },
            openInstaller = { apk -> com.joeysretro.joey64.launcher.update.AndroidUpdateInstall.openInstaller(app, apk) },
            install = { apk -> com.joeysretro.joey64.launcher.update.AndroidUpdateInstall.install(app, apk) },
        ),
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
