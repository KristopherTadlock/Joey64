package com.joeysretro.joey64.launcher

import com.joeysretro.joey64.states.commitAllLater
import com.joeysretro.joey64.launcher.components.PlatformBackHandler

import com.joeysretro.joey64.platform.kv

import com.joeysretro.joey64.Drawables
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.theme.ConsoleColour
import com.joeysretro.joey64.launcher.theme.shellPage
import com.joeysretro.joey64.launcher.settings.lastSettings
import com.joeysretro.joey64.LogFiles
import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.joeysretro.joey64.R
import com.joeysretro.joey64.launcher.components.JoeyToast
import com.joeysretro.joey64.launcher.screens.SettingsScreen
import com.joeysretro.joey64.launcher.screens.ControlsScreen
import com.joeysretro.joey64.launcher.screens.UpdatePopup
import com.joeysretro.joey64.launcher.update.UpdateModel
import kotlinx.coroutines.delay
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.joeysretro.joey64.launcher.components.FocusLanding
import com.joeysretro.joey64.launcher.components.keepPressedFocus
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.HintRow
import com.joeysretro.joey64.launcher.components.LauncherRail
import androidx.compose.runtime.DisposableEffect
import com.joeysretro.joey64.launcher.components.LocalFocusLanding
import com.joeysretro.joey64.launcher.components.RailPlace
import com.joeysretro.joey64.controls.filter
import com.joeysretro.joey64.controls.padEvent
import com.joeysretro.joey64.controls.padMotion
import com.joeysretro.joey64.controls.toKeyEvent
import com.joeysretro.joey64.launcher.controls.UiInput
import com.joeysretro.joey64.launcher.controls.UiInputAdapterRules
import com.joeysretro.joey64.launcher.layout.ProvideScreenLayout
import com.joeysretro.joey64.launcher.screens.FirstRunScreen
import com.joeysretro.joey64.launcher.screens.ImportScreen
import com.joeysretro.joey64.launcher.screens.LibraryScreen
import com.joeysretro.joey64.launcher.settings.SettingsStore
import com.joeysretro.joey64.launcher.storage.RomFolders
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer

/**
 * The app's home (plan, decision 2): first run (a ROMs folder, then Import from RetroArch) until
 * it's finished, then the library.
 * Opening Joey64 from its icon lands here; a frontend or file manager that hands over a ROM goes
 * straight to the game screen (MainActivity), as before.
 */
// RestrictedApi: androidx.core's ComponentActivity marks its override of the public
// Activity.dispatchKeyEvent as library-internal, so lint flags the override and the super call.
@SuppressLint("RestrictedApi")
class LauncherActivity : ComponentActivity() {
    companion object {
        /**
         * Between onStart and onStop: the game screen's process restart waits until Android has saved the library's
         * state (MainActivity.afterLauncherSaved), or the library is dropped from the task when the process goes.
         */
        @Volatile var started = false
    }

    private val isTv by lazy { com.joeysretro.joey64.launcher.layout.Tv.isTv(this) }
    // The shared UI input translator (item 5): repeat, stick/hat navigation, triggers and the
    // key normaliser are shared stages; this adapter drops the framework's repeats, consumes
    // joystick motion, and reads repeat timing from ViewConfiguration. The TV remote's OK
    // stays Android's, intercepted in dispatchKeyEvent.
    private var uiInput: UiInput? = null
    private fun ui(): UiInput = uiInput ?: UiInput(
        scheduler = com.joeysretro.joey64.controls.HandlerScheduler(),
        clock = { android.os.SystemClock.uptimeMillis() },
        timing = { com.joeysretro.joey64.controls.AndroidRepeatTiming(this) },
        leaveTouchMode = {
            val v = window.decorView
            if (v.isInTouchMode) (v.findFocus() ?: v).requestFocusFromTouch()
        },
        deviceName = { id -> android.view.InputDevice.getDevice(id)?.name ?: "unknown device" },
        triggerKeys = com.joeysretro.joey64.controls.TriggerKeys.ui,
        sink = { super.dispatchKeyEvent(it.toKeyEvent()) },
    ).also { uiInput = it }
    private val okHold = com.joeysretro.joey64.launcher.layout.RemoteKeys.OkHold(android.view.ViewConfiguration.getLongPressTimeout().toLong())
    // Item 6 section 4.4: the models take JoeyPlatform; the factory reads
    // createSavedStateHandle() from the creation extras, so LibraryModel's
    // saved state restores across a process restart exactly as now.
    private val joeyPlatform by lazy { com.joeysretro.joey64.platform.AndroidJoeyPlatform(applicationContext) }
    private val model: LibraryModel by viewModels {
        com.joeysretro.joey64.launcher.host.joeyViewModelFactory(joeyPlatform) { platform, saved -> LibraryModel(platform, saved) }
    }
    private val importModel: ImportModel by viewModels {
        com.joeysretro.joey64.launcher.host.joeyViewModelFactory(joeyPlatform) { platform, _ -> ImportModel(platform) }
    }
    private val fzModel: FzImportModel by viewModels {
        com.joeysretro.joey64.launcher.host.joeyViewModelFactory(joeyPlatform) { platform, _ -> FzImportModel(platform) }
    }
    private val updates: UpdateModel by viewModels {
        com.joeysretro.joey64.launcher.host.joeyViewModelFactory(joeyPlatform) { platform, _ -> UpdateModel(platform) }
    }
    // Debug builds only (item 6 section 6.2): SHOW what=osk-on shows the
    // shared keyboard, osk-off restores the system keyboard.
    private val oskDebug = androidx.compose.runtime.mutableStateOf(false)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        InputTrace.key(event)
        com.joeysretro.joey64.launcher.layout.RemoteKeys.note(event.padEvent(), isTv)
        // A TV remote's OK: a press on release, Hold OK is Start (Android's branch, as before).
        if (isTv && okHold.handle(event.padEvent(), click = {
                super.dispatchKeyEvent(com.joeysretro.joey64.launcher.layout.RemoteKeys.synth(down = true).toKeyEvent())
                super.dispatchKeyEvent(com.joeysretro.joey64.launcher.layout.RemoteKeys.synth(down = false).toKeyEvent())
            }, hold = {
                if (!com.joeysretro.joey64.launcher.components.RowActions.holdOnPage())
                    com.joeysretro.joey64.launcher.controls.ControlBus.dispatch(
                        com.joeysretro.joey64.launcher.controls.Control.Options)
            })) return true
        // The framework's repeats are dropped; the shared stage repeats (item 5 section 6).
        if (UiInputAdapterRules.dropKey(event.repeatCount)) return true
        return ui().key(event.padEvent())
    }

    private val lidTouch = com.joeysretro.joey64.controls.LidTouch()
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        InputTrace.touch(ev)
        return lidTouch.filter(ev) { super.dispatchTouchEvent(it) } ?: super.dispatchTouchEvent(ev)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        InputTrace.mark("window focus ${if (hasFocus) "gained" else "lost"}")
        // Again on every return: Android's folder picker (first run, Add folder) and other apps' screens bring the
        // status and navigation bars back, and they stayed over the launcher (portrait check 2026-12-05 on the PC
        // emulator: the bottom bar's names were under the navigation bar after the first-run folder pick).
        if (hasFocus) hideSystemBars() else uiInput?.focusLost()
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onPause() {
        InputTrace.mark("pause")
        super.onPause()
    }

    // Input trace (InputTrace): the screen going off and on, and controllers coming and going, around a lid close.
    private val screenEvents = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: android.content.Intent) {
            InputTrace.mark(when (i.action) { android.content.Intent.ACTION_SCREEN_OFF -> "screen off"
                android.content.Intent.ACTION_SCREEN_ON -> "screen on"; else -> "unlocked" })
        }
    }
    private val padEvents = object : android.hardware.input.InputManager.InputDeviceListener {
        private fun name(id: Int) = android.view.InputDevice.getDevice(id)?.let { "'${it.name}' id $id" } ?: "id $id"
        override fun onInputDeviceAdded(id: Int) = InputTrace.mark("input device added ${name(id)}")
        override fun onInputDeviceRemoved(id: Int) = InputTrace.mark("input device removed id $id")
        override fun onInputDeviceChanged(id: Int) = InputTrace.mark("input device changed ${name(id)}")
    }

    // A controller's stick moved: its hints again (a TV remote has no stick). Joystick motion
    // is consumed by the shared stages (stick/hat to D-pad, triggers), so the framework makes
    // no focus moves of its own.
    override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean {
        if (isTv && event.isFromSource(android.view.InputDevice.SOURCE_JOYSTICK)) com.joeysretro.joey64.launcher.layout.RemoteKeys.padMoved()
        if (UiInputAdapterRules.consumeMotion(event.source, event.action))
            return ui().motion(event.padMotion())
        return super.dispatchGenericMotionEvent(event)
    }

    private var raFake: android.content.BroadcastReceiver? = null
    private var debugShow: android.content.BroadcastReceiver? = null

    // A picked data folder holds a copy of the settings (SettingsMirror): a changed copy comes in
    // when the launcher comes up, and changes (Settings, a game's pause menu or hotkeys) go out.
    override fun onStart() {
        super.onStart()
        started = true
        // Settings that came in: every screen starts again, so none keeps (and later saves) the old ones.
        com.joeysretro.joey64.saves.SettingsMirror.sync(this) { runOnUiThread { if (!isFinishing && !isDestroyed) recreate() } }
        com.joeysretro.joey64.video.DriverMirror.syncSoon(this)
    }

    // Texture packs (approved mockup texpacks4): with the launcher up no game is played, so a conversion waiting on one
    // goes on, and PNG packs still to convert start (a pack that waited for room is tried again).
    /** Screen orientation's Use it for (orient mockup 2026-12-07): the library held one way, or turning with the device. */
    fun applyTurn() {
        requestedOrientation = com.joeysretro.joey64.video.ScreenTurn.library(com.joeysretro.joey64.video.VideoStore(java.io.File(filesDir, "video")).all())
    }

    override fun onResume() {
        super.onResume()
        applyTurn()
        // Again on every resume (2026-11-29: devices with a 60/120 Hz switch): a rate changed in the system's settings
        // while Joey64 was in the background reaches Frame pacing's Auto and Black frame insertion's greying.
        com.joeysretro.joey64.video.ScreenRefresh.update(this)
        InputTrace.mark("resume")
        val app = applicationContext
        Thread {
            com.joeysretro.joey64.video.TexConvert.playing(app, null)
            com.joeysretro.joey64.video.TexConvert.kick(app)
        }.start()
    }

    // A conversion notification tapped: Settings › Video with that game's chip, on its Texture pack row.
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        texOpen(intent)
    }

    private fun texOpen(i: android.content.Intent?) {
        val save = i?.getStringExtra(com.joeysretro.joey64.video.TexConvert.EXTRA_SAVE) ?: return
        com.joeysretro.joey64.video.TexConvert.openPanel.value = save to (i.getStringExtra(com.joeysretro.joey64.video.TexConvert.EXTRA_TITLE) ?: save)
        i.removeExtra(com.joeysretro.joey64.video.TexConvert.EXTRA_SAVE)
    }

    override fun onStop() {
        com.joeysretro.joey64.saves.SettingsMirror.pushSoon(this)
        // A game it started covers it now: the game takes its new place in the list while hidden, from Search too.
        model.hiddenBehindGame()
        super.onStop()
        started = false
    }

    override fun onDestroy() {
        try { unregisterReceiver(screenEvents) } catch (_: IllegalArgumentException) {}
        getSystemService(android.hardware.input.InputManager::class.java)?.unregisterInputDeviceListener(padEvents)
        raFake?.let { unregisterReceiver(it) }
        debugShow?.let { unregisterReceiver(it) }
        super.onDestroy()
    }

    // English plurals and digits where the app has no translation for the device's language (AppLanguage, issue #10).
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        com.joeysretro.joey64.AndroidShell.install(base)
        com.joeysretro.joey64.launcher.text.AppLanguage.apply(this, base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.joeysretro.joey64.video.ScreenRefresh.update(this)
        super.onCreate(savedInstanceState)
        com.joeysretro.joey64.Controllers.init(this)
        applyTurn()
        // Settings' GPU driver lists only this GPU family's drivers (VideoChoices.driversFor).
        com.joeysretro.joey64.video.VideoChoices.gpuFamily = com.joeysretro.joey64.video.VideoChoices.familyOf(this.kv("device"))
        // The session log (files/logs) starts here when the app opens to the launcher, so first run, the
        // import and library reads are in what a tester sends, not only what happens once a game is up.
        LogFiles.start(this, intent)
        com.joeysretro.joey64.JLog.i("Joey64", com.joeysretro.joey64.launcher.text.AppLanguage.logLine(this, baseContext))
        // GammaOS Nano still holds the screens: nothing drawn here would show (2026-12-06).
        if (com.joeysretro.joey64.GammaOsNano.holdsScreens()) { com.joeysretro.joey64.JLog.w("Joey64", com.joeysretro.joey64.GammaOsNano.WHY); finish(); return }
        InputTrace.mark("library opened")
        // system broadcasts only (screen on / off, unlocked), so not exported
        val screenFilter = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_SCREEN_OFF); addAction(android.content.Intent.ACTION_SCREEN_ON)
            addAction(android.content.Intent.ACTION_USER_PRESENT)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(screenEvents, screenFilter, android.content.Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenEvents, screenFilter)
        getSystemService(android.hardware.input.InputManager::class.java)?.registerInputDeviceListener(padEvents, null)
        texOpen(intent)
        // Thermal fallback moved from Video to Emulation (2026-11-08): the store moves an older Video file's
        // value over as it opens, before Video can write that file again without it.
        com.joeysretro.joey64.emulation.EmuStore(java.io.File(filesDir, "emulation"), java.io.File(filesDir, "video"))
        // Quit saves staged in Joey64's own storage that a process ended before they were in the data folder.
        com.joeysretro.joey64.states.GameStates.commitAllLater(this)
        // RetroAchievements: the kept account signs in now, so Settings shows it with its points.
        com.joeysretro.joey64.achievements.RaBridge.init(this)
        // Debug builds: adb shell am broadcast -a com.joeysretro.joey64.RA_FAKE --ez on true shows the
        // signed-in RetroAchievements tab with a made-up account (no sign-in, nothing sent).
        if (com.joeysretro.joey64.BuildConfig.DEBUG) {
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                    // --ez hold true|false alone: sign-in waits at "Signing in…" and sends nothing.
                    if (i.hasExtra("hold")) com.joeysretro.joey64.achievements.RaBridge.debugHoldSignIn = i.getBooleanExtra("hold", false)
                    else com.joeysretro.joey64.achievements.RaBridge.debugFakeAccount(i.getBooleanExtra("on", true))
                }
            }
            val filter = android.content.IntentFilter("com.joeysretro.joey64.RA_FAKE")
            androidx.core.content.ContextCompat.registerReceiver(this, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
            raFake = receiver
            // adb shell am broadcast -a com.joeysretro.joey64.SHOW --es what <screen>: a screen that can't
            // otherwise be reached without changing the device's setup, with made-up data, for checks (light
            // mode). update, update-downloading, update-permission, update-failed (add -testing for a
            // testing build): the updater's prompts, whose buttons only close them. first-run, data, import:
            // the setup pages, shown over the library (nothing on them is kept); none goes back.
            // art-line, art-busy, art-offline, art-off: the Library's box art line with made-up state (nothing fetched).
            // boxart-reset: every downloaded or not-found cover is looked up again now (custom and
            // hidden ones stay), for checking the box-art source; the old files are overwritten as found.
            // size: the launcher laid out at another screen's size, `--es size 512x384` (dp; off goes back).
            // lost-folder: the first ROM folder counts as one that can't be reached (its games greyed, the popup asks
            // again); Try again or lost-folder-off brings it back.
            // reports-ask: the reports question over the library; reports-send: a report now, even if one
            // went today (to files/dev_reports_base when it exists, e.g. a local wrangler dev through adb reverse).
            // net-reach-<n>: the next rooms take UPnP state n (upnp.h: 3 no router, 4 refused, 5 shared address,
            // 6 every outside port taken) instead of the router's; net-reach-off goes back.
            // net-room: Your room for the first game with a made-up second player, nothing hosted (Close the room ends it);
            // net-joining: "Joining Sam's room…" with nothing behind it (B cancels).
            // turn-portrait, turn-landscape: the launcher asks Android for that orientation, the same configuration
            // change as turning the device (GitHub issue 15), without touching the device's rotation settings; turn-off
            // gives it back to the sensor.
            val show = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                    val what = i.getStringExtra("what") ?: return
                    if (what.startsWith("turn-")) requestedOrientation = when (what) {
                        "turn-portrait" -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        "turn-landscape" -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                    else if (what == "size") com.joeysretro.joey64.launcher.layout.DevScreen.size = com.joeysretro.joey64.launcher.layout.DevScreen.parse(i.getStringExtra("size"))
                    else if (what == "boxart-reset") model.debugResetArt()
                    else if (what == "warmup") com.joeysretro.joey64.video.PipelineWarmup.kick(applicationContext, i.getStringExtra("md5s")?.split(',')?.filter { it.isNotBlank() })
                    else if (what.startsWith("art-")) model.debugArtLine(what)
                    else if (what == "reports-ask") model.debugAskReports()
                    else if (what == "state-ask" || what == "state-ask-problem") model.debugAskState(what.endsWith("problem"))
                    else if (what == "reports-send") model.debugSendReports()
                    else if (what == "lost-folder" || what == "lost-folder-off") model.debugLostFolder(what == "lost-folder")
                    else if (what.startsWith("net-reach-")) com.joeysretro.joey64.netplay.PlayTogether.debugRouterState = what.removePrefix("net-reach-").toIntOrNull()
                    else if (what == "net-room") model.debugRoom()
                    else if (what == "net-joining") com.joeysretro.joey64.netplay.PlayTogether.debugJoining()
                    else if (what.startsWith("net-")) model.debugNetEnded(what)
                    else if (what == "osk-on") oskDebug.value = true
                    else if (what == "osk-off") oskDebug.value = false
                    else if (what.startsWith("update")) updates.debugShow(what) else model.debugSetupPage(what.takeIf { it == "first-run" || it == "data" || it == "import" || it == "ra-setup" })
                }
            }
            val showFilter = android.content.IntentFilter("com.joeysretro.joey64.SHOW")
            androidx.core.content.ContextCompat.registerReceiver(this, show, showFilter, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
            debugShow = show
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // No bar backgrounds: while a popup window has focus, Android takes the launcher's hide flags off, and its
        // theme's black navigation-bar band was drawn over the bottom tabs' names under the popup (portrait check
        // 2026-12-05 on the PC emulator, Android 10). The bars themselves stay hidden by the focused popup. The old
        // theme doesn't draw bar backgrounds itself, so Android painted a plain black band there; with this flag the
        // window draws them, in the transparent colours below.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        hideSystemBars()
        // Popup keys trace through the shared hook (item 6 section 2.4).
        com.joeysretro.joey64.platform.PopupKeyTrace.hook = { event, where ->
            InputTrace.key(event.toKeyEvent(), where)
        }
        // Inside a FocusSafeFrame: a focus request from the view tree that finds a Compose element gone is refused there.
        setContentView(com.joeysretro.joey64.launcher.components.FocusSafeFrame(this).apply {
            addView(androidx.compose.ui.platform.ComposeView(this@LauncherActivity).apply {
                setContent {
                    val osk by oskDebug
                    val textEntry = androidx.compose.runtime.remember(osk) {
                        if (osk) com.joeysretro.joey64.launcher.keyboard.SharedTextEntry()
                        else com.joeysretro.joey64.launcher.keyboard.SystemTextEntry()
                    }
                    com.joeysretro.joey64.launcher.host.ScreenHost(
                        platform = joeyPlatform,
                        textEntry = textEntry,
                        onRootBack = { finish() },
                    ) {
                        LauncherApp(model, importModel, fzModel, updates, slots = com.joeysretro.joey64.launcher.LauncherSlots(
                            settings = { a -> androidx.compose.runtime.key(a.startTarget, a.startSeek) {
                                com.joeysretro.joey64.launcher.screens.SettingsScreen(a.updates, a.library, onHints = a.onHints,
                                    onImport = a.onImport, onFzImport = a.onFzImport, startTab = a.startTab,
                                    startRow = a.startRow, startTarget = a.startTarget, startSeek = a.startSeek, onClose = a.onClose) } },
                            controls = { a -> com.joeysretro.joey64.launcher.screens.ControlsScreen(onHints = a.onHints,
                                onSearchPick = { row -> a.onSearchPick(row.tab, row.label) }, back = a.back, onClose = a.onClose) },
                            gameSettingsTab = { a -> com.joeysretro.joey64.launcher.screens.GameSettingsTabSlot(a) },
                            gameControls = { a -> com.joeysretro.joey64.launcher.screens.GameControlsPage(a.saveName, a.title, a.player, a.sink, a.onHints, a.inGame, a.onSearch) },
                            paks = { name, title, onClose -> com.joeysretro.joey64.launcher.screens.PaksPopup(name, title, onClose) },
                            settingsSearch = { gameSave, onDismiss, onPick ->
                                com.joeysretro.joey64.launcher.screens.SettingsSearchPopup(onDismiss = onDismiss, gameSave = gameSave) { row -> onPick(row.tab, row.label, row.also) } },
                            newControllerHost = { enabled -> com.joeysretro.joey64.launcher.screens.NewControllerHost(enabled) },
                            netplayPage = { a -> com.joeysretro.joey64.launcher.screens.NetplayScreen(a.model, onHints = a.onHints, onClose = a.onClose) },
                            netplayPopups = { m -> com.joeysretro.joey64.launcher.screens.NetplayGamePopup(m); com.joeysretro.joey64.launcher.screens.NetplayRoomPopups(m) },
                        ), onRootBack = { finish() })
                    }
                }
            })
        })
    }
}
