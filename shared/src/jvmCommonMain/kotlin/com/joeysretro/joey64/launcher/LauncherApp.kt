package com.joeysretro.joey64.launcher

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.joeysretro.joey64.Drawables
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.components.FocusLanding
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.HintRow
import com.joeysretro.joey64.launcher.components.JoeyToast
import com.joeysretro.joey64.launcher.components.LauncherRail
import com.joeysretro.joey64.launcher.components.LocalFocusLanding
import com.joeysretro.joey64.launcher.components.PlatformBackHandler
import com.joeysretro.joey64.launcher.components.RailPlace
import com.joeysretro.joey64.launcher.components.keepPressedFocus
import com.joeysretro.joey64.launcher.layout.ProvideScreenLayout
import com.joeysretro.joey64.launcher.screens.FirstRunScreen
import com.joeysretro.joey64.launcher.screens.ImportScreen
import com.joeysretro.joey64.launcher.screens.LibraryScreen
import com.joeysretro.joey64.launcher.screens.UpdatePopup
import com.joeysretro.joey64.launcher.settings.SettingsStore
import com.joeysretro.joey64.launcher.settings.lastSettings
import com.joeysretro.joey64.launcher.theme.ConsoleColour
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import com.joeysretro.joey64.launcher.theme.shellPage
import com.joeysretro.joey64.launcher.update.UpdateModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun LauncherApp(model: LibraryModel, importModel: ImportModel, fzModel: FzImportModel, updates: UpdateModel, slots: LauncherSlots = LauncherSlots(), onRootBack: () -> Unit = {}) {
    val platform = com.joeysretro.joey64.launcher.host.LocalPlatform.current!!
    val store = remember { SettingsStore(platform.dirs) }
    val settings by store.settings.collectAsState(initial = lastSettings)
    val scope = rememberCoroutineScope()
    val s = settings
    JoeyTheme(s?.theme ?: com.joeysretro.joey64.launcher.theme.ThemeChoice.Dark, s?.consoleColour ?: ConsoleColour.Joey64) {
    // The launcher's one popup window (2026-11-12, F2): every card popup draws in it.
    val popupHost = remember { com.joeysretro.joey64.launcher.components.PopupHost() }
    CompositionLocalProvider(LocalLauncherSlots provides slots, com.joeysretro.joey64.launcher.components.LocalPopupHost provides popupHost,
        com.joeysretro.joey64.launcher.components.LocalTidyNames provides (s?.tidyNames ?: true)) {
    // A long press on a page's row offers its key-only actions (review sheet M30).
    com.joeysretro.joey64.launcher.components.ProvidePageRowActions {
        val landing = remember { FocusLanding() }
        // A controller screen first: focus shows at once, even after a tap opened the app.
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }

        // The whole window's shape decides the layout (one column, the bottom bar); debug builds can set another size.
        com.joeysretro.joey64.launcher.layout.DevFrame { com.joeysretro.joey64.launcher.layout.TvSafeArea(JoeyTheme.colors.page) { ProvideScreenLayout(Modifier.fillMaxSize()) {
        // The library keeps out of the camera cutout (Fold 8, 2026-12-07: the cover screen's camera sat over the UI;
        // from Android 15 the window is laid out behind it whatever it asks). The page colour still fills behind it.
        Box(Modifier.fillMaxSize().background(JoeyTheme.colors.page)
            .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.displayCutout)
            // Under a popup, focus stays on the row the popup came from (Global chip flash, Fold 8 2026-12-07).
            .keepPressedFocus()) {
        Column(Modifier.fillMaxSize().shellPage()) {
            if (s == null) return@Column
            val folders = s.romFolders.toList()
            if (folders.isNotEmpty()) {
                LifecycleResumeEffect(folders) {
                    model.resumed()
                    model.checkFolders(folders)
                    model.autoRefresh(folders)
                    onPauseOrDispose { }
                }
            }
            val home = folders.isNotEmpty() && s.setupDone
            // After a Language pick the launcher starts again in that language: back on Settings › Appearance, not the Library.
            var place by remember {
                mutableStateOf(if (platform.ports.reopenSettings()) RailPlace.Settings else RailPlace.Library)
            }
            val backHint = com.joeysretro.joey64.launcher.text.resString(Str.hint_back)
            var settingsHints by remember { mutableStateOf(listOf(Hint("B", backHint))) }
            var onRail by remember { mutableStateOf(false) }
            // Settings › Saves › Import from RetroArch: the first-run import pages again, then back to that tab.
            var importAgain by remember { mutableStateOf(false) }
            // Settings › Saves › Import from M64Plus FZ (approved mockup 2026-11-13 screen 7), and the first run's FZ pages.
            var fzAgain by remember { mutableStateOf(false) }
            var fzPickNow by remember { mutableStateOf(false) }
            var fzFirst by remember { mutableStateOf(false) }
            var fromFz by remember { mutableStateOf(false) }
            // First run, Back on the data folder step: the ROMs step again with the folders in use.
            var backToRoms by remember { mutableStateOf(false) }
            var importRow by remember { mutableStateOf("import") }
            var settingsTab by remember { mutableStateOf(com.joeysretro.joey64.launcher.screens.SettingsTab.entries.first()) }
            // Controls' Search settings (queue 39): Settings opens at the picked row, and B there goes back to Controls.
            var settingsSeek by remember { mutableStateOf<String?>(null) }
            var settingsFromControls by remember { mutableStateOf(false) }
            val controlsBack = remember { com.joeysretro.joey64.launcher.components.ControlsBack() }
            LaunchedEffect(place) { if (place != RailPlace.Settings) { settingsSeek = null; settingsFromControls = false } }
            // A texture pack notification tapped (approved mockup texpacks4): its game's Texture pack row in Settings › Video.
            val texOpen by platform.ports.texOpen.collectAsStateWithLifecycle()
            var texGame by remember { mutableStateOf<Pair<String, String>?>(null) }
            LaunchedEffect(texOpen) {
                texOpen?.let { g ->
                    texGame = g
                    settingsTab = com.joeysretro.joey64.launcher.screens.SettingsTab.Video
                    place = RailPlace.Settings
                    platform.ports.texOpen.value = null
                }
            }
            // Item 11 section 8: a texture pack finished converting (Linux's
            // results.json; Android notifies itself and this stays empty):
            // shown once as an in-app popup with the notification's strings.
            val texResults by platform.ports.tex.results.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) { platform.ports.tex.refresh() }
            texResults.firstOrNull()?.let { result ->
                val title = if (result.kind == "room")
                    com.joeysretro.joey64.launcher.text.resString(Str.texpack_model_note_room, result.title)
                else com.joeysretro.joey64.launcher.text.resString(Str.texpack_model_note_ready, result.title)
                val text = if (result.kind == "room")
                    com.joeysretro.joey64.launcher.text.resString(Str.texpack_model_note_room_text,
                        com.joeysretro.joey64.video.TexPacks.sizeLabel(result.need),
                        com.joeysretro.joey64.video.TexPacks.sizeLabel(result.free))
                else com.joeysretro.joey64.launcher.text.resString(Str.texpack_model_note_ready_text)
                com.joeysretro.joey64.launcher.components.JoeyDialog(
                    onDismiss = { platform.ports.tex.resultShown(result.id) },
                    hints = listOf(Hint("B", backHint)),
                ) {
                    com.joeysretro.joey64.launcher.components.JoeyRow(title, detail = text) {
                        platform.ports.tex.resultShown(result.id)
                    }
                }
            }
            val cheatsFor by model.cheatsFor.collectAsStateWithLifecycle()
            val gameSettingsFor by model.gameSettingsFor.collectAsStateWithLifecycle()
            val achievementsFor by model.achievementsFor.collectAsStateWithLifecycle()
            val savesFor by model.savesFor.collectAsStateWithLifecycle()
            val screenshotsFor by model.screenshotsFor.collectAsStateWithLifecycle()
            val raAccount by platform.ports.achievements.account.collectAsStateWithLifecycle()
            // Signed out with the Achievements page up: back to the library.
            LaunchedEffect(raAccount == null) { if (raAccount == null && place == RailPlace.Achievements) place = RailPlace.Library }
            // Signed in: the Has achievements filter's list, fetched again when a day old.
            LaunchedEffect(raAccount != null) { if (raAccount != null) model.refreshSetList() }
            // The top bar's tabs (approved Back order, 2026-11-11): B on a page's content focuses its tab, B on a
            // tab other than Library opens the Library with focus still on the bar, B on Library leaves Joey64.
            val bar = remember { com.joeysretro.joey64.launcher.components.BarFocus() }
            val barFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
            // The Library tab is focused once the Library is up (B on another tab).
            var barToLibrary by remember { mutableStateOf(false) }
            // After the Library's own landing (its LaunchedEffect arms one onto the first game, launched after this one), which is
            // dropped: B on a tab left focus on the grid's first game, not the Library tab (A8 2026-11-12, Thor).
            LaunchedEffect(barToLibrary, place) { if (barToLibrary && place == RailPlace.Library) {
                kotlinx.coroutines.yield()
                landing.landedAt = landing.armedAt
                bar.focus(RailPlace.Library); barToLibrary = false
            } }
            /** B on a page under the bar: its content → its tab; its tab → the Library (still on the bar), or out from the Library. */
            fun backFromPage() {
                when {
                    !onRail && bar.focus(place) -> {}
                    place == RailPlace.Library -> onRootBack()
                    else -> { place = RailPlace.Library; barToLibrary = true }
                }
            }
            // L1 / R1 move along the bar on every page under it (2026-11-11, option 1); popups, the pause menu
            // and the picture viewer are their own windows and keep L1 / R1 for themselves.
            val hiddenPlaces = buildSet {
                if (!model.netplayRoomsAvailable) add(RailPlace.Netplay)
            }
            val barPlaces = RailPlace.entries.filter { (it != RailPlace.Achievements || raAccount != null) && it != RailPlace.Search && it !in hiddenPlaces }
            val barNow by androidx.compose.runtime.rememberUpdatedState(barPlaces)
            val barLife = LocalLifecycleOwner.current.lifecycle
            DisposableEffect(home) {
                val h: (com.joeysretro.joey64.launcher.controls.Control) -> Boolean = h@{ ctl ->
                    // Only while the launcher is in front: a game's pause menu (another activity) keeps L1 / R1.
                    if (!barLife.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@h false
                    val step = when (ctl) { com.joeysretro.joey64.launcher.controls.Control.TabPrev -> -1
                        com.joeysretro.joey64.launcher.controls.Control.TabNext -> 1; else -> 0 }
                    if (step == 0 || !home || importAgain || fzAgain) false else {
                        val list = barNow
                        val i = list.indexOf(place).takeIf { it >= 0 } ?: 0
                        val to = list[(i + step + list.size) % list.size]
                        if (to != place) place = to
                        true
                    }
                }
                com.joeysretro.joey64.launcher.controls.ControlBus.bar = h
                onDispose { if (com.joeysretro.joey64.launcher.controls.ControlBus.bar === h) com.joeysretro.joey64.launcher.controls.ControlBus.bar = null }
            }
            // What the place area drew last, kept so B on a game's page can hold its picture over the library until the
            // options it goes back to have drawn their window (A8; without it the library showed undimmed for 2 frames).
            val graphics = androidx.compose.ui.platform.LocalGraphicsContext.current
            val pageLayer = remember { graphics.createGraphicsLayer() }
            DisposableEffect(Unit) { onDispose { graphics.releaseGraphicsLayer(pageLayer) } }
            var heldPage by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
            fun backFromGamePage(close: () -> Unit) {
                if (!model.backGoesToOptions()) { close(); return }
                scope.launch {
                    heldPage = runCatching { pageLayer.toImageBitmap() }.getOrNull()
                    model.onOptionsDrawn = { heldPage = null }
                    close()
                    // Let go when the options have drawn, or when the library knows they won't (the game went, nothing
                    // to reopen: LibraryScreen calls optionsDrawn then too), or when the place changes; no timer.
                }
            }
            // The place whose tab on the bar has focus, null while the bar hasn't: the page's panel shows its help (F5).
            var barPlace by remember { mutableStateOf<RailPlace?>(null) }
            // Cheats opens over the library or Search results (a game's options), and B goes back there; going anywhere on the rail closes it.
            LaunchedEffect(place) {
                if (heldPage != null && place != RailPlace.Library) { heldPage = null; model.onOptionsDrawn = null }
                model.closeCheats(); model.closeAchievements(); model.closeGameSettings(); model.closeSaves(); model.closeScreenshots()
                if (place != RailPlace.Search) model.forgetSearch()
                // Left Search another way (L1 / R1): the chip's landing is only for B.
                if (place != RailPlace.Search && place != RailPlace.Library) model.searchFromChip = false
            }
            if (home) UpdateChecks(updates)
            // The places along the top, or a bar along the bottom in portrait.
            // B on the Library's grid: its tab on the bar, the grid back at the top; B on the tab leaves Joey64.
            val libraryOpen = home && place == RailPlace.Library && !importAgain && !fzAgain && cheatsFor == null && achievementsFor == null &&
                gameSettingsFor == null && savesFor == null && screenshotsFor == null
            PlatformBackHandler(enabled = libraryOpen) { if (onRail) onRootBack() else { model.libraryToTop(); bar.focus(RailPlace.Library) } }
            com.joeysretro.joey64.launcher.components.RailLayout(Modifier.weight(1f).fillMaxWidth(), rail = { bottom ->
                // No bar during the first run (2026-11-12): its places did nothing there but looked as if they
                // would, and the setup pages get the whole screen. The debug setup pages leave it out too.
                val setupDebug by model.debugSetup.collectAsStateWithLifecycle()
                if (home && setupDebug == null) LauncherRail(if (home && place != RailPlace.Search) place else RailPlace.Library, bar, enabled = home,
                    showAchievements = home && raAccount != null, bottom = bottom, hidden = hiddenPlaces, onFocused = { onRail = it; if (!it) barPlace = null },
                    onPlaceFocused = { barPlace = it }) {
                    // A on the tab of the page that's up goes back into it, where it lands (the row you were on), as its
                    // hint "A Open" says (A8 2026-11-12, Thor: after B onto the tab, A did nothing on every page). A page
                    // with nothing marked to land on gets Down's place.
                    if (it != place) place = it
                    else {
                        landing.arm()
                        scope.launch {
                            androidx.compose.runtime.withFrameNanos { }
                            androidx.compose.runtime.withFrameNanos { }
                            if (landing.pending) { landing.landedAt = landing.armedAt; barFocusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Down) }
                        }
                    }
                }
            }) {
                    Box(Modifier.fillMaxSize().drawWithContent { pageLayer.record { this@drawWithContent.drawContent() }; drawLayer(pageLayer) }) {
                        // The focused place's help in the page's panel while the bar has focus (F5).
                        CompositionLocalProvider(LocalFocusLanding provides landing,
                            com.joeysretro.joey64.launcher.components.LocalPanelHelp provides
                                barPlace?.let { com.joeysretro.joey64.launcher.components.PanelInfo(
                                    com.joeysretro.joey64.launcher.text.resString(it.label), com.joeysretro.joey64.launcher.text.resString(it.help)) }) {
                            val debugPage by model.debugSetup.collectAsStateWithLifecycle()
                            when {
                                debugPage == "first-run" -> FirstRunScreen(model) { model.debugSetupPage(null) }
                                debugPage == "data" -> com.joeysretro.joey64.launcher.screens.DataFolderStep(debugOnly = true) { model.debugSetupPage(null) }
                                debugPage == "import" -> ImportScreen(importModel, s.dataFolder, debugOnly = true, firstRun = true) { model.debugSetupPage(null) }
                                debugPage == "ra-setup" -> com.joeysretro.joey64.launcher.screens.RaSetupStep(debugOnly = true) { model.debugSetupPage(null) }
                                !s.setupDone && backToRoms && folders.isNotEmpty() -> FirstRunScreen(model, initial = folders) { trees ->
                                    scope.launch {
                                        for (tree in trees) if (tree !in folders) { platform.storage.keep(tree, write = false); store.addRomFolder(tree) }
                                        // As Settings › Library's Remove: the read under way stops and the folder's files go, so its games
                                        // don't stay in the library (audit 0.2.9 low: first-run Back kept a removed folder's games).
                                        for (old in folders) if (old !in trees) { model.removeFolder(old.toString()); store.removeRomFolder(old.toString()); platform.storage.releaseIfUnused(old.toString()) }
                                        backToRoms = false
                                    }
                                }
                                folders.isEmpty() -> FirstRunScreen(model) { trees ->
                                    scope.launch {
                                        for (tree in trees) {
                                            platform.storage.keep(tree, write = false)
                                            store.addRomFolder(tree)
                                        }
                                    }
                                }
                                // Then where saves go (screens 3-4), then Import from RetroArch, offered once; Skip or Continue finishes first run.
                                !s.setupDone && !s.dataAsked -> com.joeysretro.joey64.launcher.screens.DataFolderStep(current = s.dataFolder, onBack = { backToRoms = true }) { scope.launch { store.setDataAsked() } }
                                // One page offers RetroArch and M64Plus FZ (approved FZ import mockup 2026-11-13); each Done offers the other.
                                !s.setupDone && !s.importAsked && fzFirst -> com.joeysretro.joey64.launcher.screens.FzImportScreen(fzModel, s.dataFolder, firstRun = true,
                                    onBack = { fzFirst = false; fromFz = true }, onRetroArch = { importModel.restart(); fzFirst = false; fromFz = false }) { scope.launch { store.setImportAsked() } }
                                !s.setupDone && !s.importAsked -> ImportScreen(importModel, s.dataFolder, firstRun = true, onFz = { fzModel.restart(); fzFirst = true }, fromFz = fromFz, onBack = { scope.launch { store.clearDataAsked() } }) { scope.launch { store.setImportAsked() } }
                                // Last, Sign in to RetroAchievements (approved D3 2026-11-11, rasetup1_mock.png); signed in already, it goes straight on.
                                !s.setupDone -> com.joeysretro.joey64.launcher.screens.RaSetupStep { scope.launch { store.setSetupDone() } }
                                fzAgain -> {
                                    PlatformBackHandler { fzAgain = false }
                                    com.joeysretro.joey64.launcher.screens.FzImportScreen(fzModel, s.dataFolder, firstRun = false, pickAtOnce = fzPickNow,
                                        onBack = { fzAgain = false; fzPickNow = false }) { fzAgain = false; fzPickNow = false }
                                }
                                importAgain -> {
                                    PlatformBackHandler { importAgain = false }
                                    ImportScreen(importModel, s.dataFolder) { importAgain = false }
                                }
                                gameSettingsFor != null -> androidx.compose.runtime.key(gameSettingsFor) {
                                    androidx.compose.runtime.CompositionLocalProvider(com.joeysretro.joey64.launcher.components.LocalTabsTakePageKeys provides true) {
                                        com.joeysretro.joey64.launcher.screens.GameSettingsScreen(gameSettingsFor!!, onHints = { settingsHints = it }) { backFromGamePage { model.closeGameSettings(back = true) } }
                                    }
                                }
                                // Saves | Screenshots, one page with two tabs (approved paksmenu mockup 2026-11-17, screen 2).
                                savesFor != null -> androidx.compose.runtime.key(savesFor) {
                                    com.joeysretro.joey64.launcher.screens.SavesTabsHost(savesFor!!, 0, { model.savesTab(it) }, { settingsHints = it }) { hints, tabs ->
                                        com.joeysretro.joey64.launcher.screens.SavesScreen(savesFor!!, onHints = hints,
                                            onPlay = { which, casual -> model.playWith(savesFor!!.game, which, casual) { s -> platform.games.start(s) } },
                                            tabs = tabs) { backFromGamePage { model.closeSaves(back = true) } }
                                    }
                                }
                                screenshotsFor != null -> androidx.compose.runtime.key(screenshotsFor) {
                                    com.joeysretro.joey64.launcher.screens.SavesTabsHost(screenshotsFor!!, 1, { model.savesTab(it) }, { settingsHints = it }) { hints, tabs ->
                                        com.joeysretro.joey64.launcher.screens.ScreenshotsScreen(screenshotsFor!!, onHints = hints, tabs = tabs,
                                            onEmpty = { model.savesTab(0) }) { backFromGamePage { model.closeScreenshots(back = true) } }
                                    }
                                }
                                cheatsFor != null -> androidx.compose.runtime.key(cheatsFor) {
                                    com.joeysretro.joey64.launcher.screens.CheatsScreen(cheatsFor!!, onHints = { settingsHints = it }) { backFromGamePage { model.closeCheats(back = true) } }
                                }
                                achievementsFor != null -> androidx.compose.runtime.key(achievementsFor) {
                                    com.joeysretro.joey64.launcher.screens.GameAchievementsScreen(achievementsFor!!, onHints = { settingsHints = it }) { backFromGamePage { model.closeAchievements(back = true) } }
                                }
                                place == RailPlace.Achievements -> com.joeysretro.joey64.launcher.screens.AchievementsScreen(onHints = { settingsHints = it }) { backFromPage() }
                                place == RailPlace.Settings -> androidx.compose.runtime.CompositionLocalProvider(com.joeysretro.joey64.launcher.components.LocalTabsTakePageKeys provides true) {
                                    androidx.compose.runtime.key(texGame, settingsSeek) {
                                        com.joeysretro.joey64.launcher.screens.SettingsScreen(updates, model, onHints = { settingsHints = it },
                                            onImport = { importModel.restart(); settingsTab = com.joeysretro.joey64.launcher.screens.SettingsTab.Saves; importRow = "import"; importAgain = true },
                                            onFzImport = { fzModel.restart(); settingsTab = com.joeysretro.joey64.launcher.screens.SettingsTab.Saves; importRow = "fzimport"; fzAgain = true },
                                            startTab = settingsTab,
                                            startRow = if (settingsTab == com.joeysretro.joey64.launcher.screens.SettingsTab.Saves) importRow else if (texGame != null) "tex" else null,
                                            startTarget = texGame, startSeek = settingsSeek) {
                                            if (settingsFromControls) { controlsBack.armed = true; place = RailPlace.Controls } else backFromPage()
                                            texGame = null
                                            if (place != RailPlace.Settings) settingsTab = com.joeysretro.joey64.launcher.screens.SettingsTab.entries.first()
                                        }
                                    }
                                }
                                place == RailPlace.Controls -> androidx.compose.runtime.CompositionLocalProvider(com.joeysretro.joey64.launcher.components.LocalTabsTakePageKeys provides true) {
                                    com.joeysretro.joey64.launcher.screens.ControlsScreen(onHints = { settingsHints = it },
                                        onSearchPick = { row ->
                                            com.joeysretro.joey64.JLog.i("Joey64Settings", "search from Controls: to ${'$'}{row.tab.name} › ${'$'}{row.label}")
                                            settingsTab = row.tab; settingsSeek = row.label; place = RailPlace.Settings; settingsFromControls = true
                                        }, back = controlsBack) { backFromPage() }
                                }
                                // Search is part of the Library (2026-11-12, not on the bar): B goes back to what opened
                                // it, the Search chip or the tile Y was pressed on (A8).
                                place == RailPlace.Search -> com.joeysretro.joey64.launcher.screens.SearchScreen(model, onHints = { settingsHints = it }) {
                                    place = RailPlace.Library
                                    landing.arm()
                                }
                                place == RailPlace.Netplay -> com.joeysretro.joey64.launcher.screens.NetplayScreen(model, onHints = { settingsHints = it }) { backFromPage() }
                                else -> LibraryScreen(model, updateAsking = updates.prompt.collectAsStateWithLifecycle().value != null,
                                    onFzAgain = { fzModel.restart(); fzPickNow = true; fzAgain = true }) { place = RailPlace.Search }
                            }
                        }
                        // B on a game's page that goes back to its options (A8): the page's last picture until they've drawn.
                        // On the page colour: the place area draws none of its own (the column under it does).
                        heldPage?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize().background(JoeyTheme.colors.page),
                            contentScale = androidx.compose.ui.layout.ContentScale.FillBounds) }
                        // "<game> is back in the library" (approved D7 2026-11-11, screen 4): at the bottom for 3 s.
                        model.libraryNote.collectAsStateWithLifecycle().value?.let { note ->
                            LaunchedEffect(note) { kotlinx.coroutines.delay(3_000L); model.libraryNoteSeen() }
                            com.joeysretro.joey64.launcher.components.JoeyToast(com.joeysretro.joey64.Drawables.ic_circle_check, note.label, note.text, "",
                                Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 12.dp))
                        }
                    }
            }
            val onPage = place == RailPlace.Settings || place == RailPlace.Controls || place == RailPlace.Search || place == RailPlace.Achievements ||
                place == RailPlace.Netplay || cheatsFor != null || achievementsFor != null || gameSettingsFor != null || savesFor != null || screenshotsFor != null
            // On the library's grid: what the focused tile plays, when it stands for several copies (approved mockup 2A).
            val tileEnd by model.tileEnd.collectAsStateWithLifecycle()
            val libraryChip by model.chipFocused.collectAsStateWithLifecycle()
            val searchChip by model.searchChipFocused.collectAsStateWithLifecycle()
            val letterRail by model.letterRailFocused.collectAsStateWithLifecycle()
            // The debug setup pages get the first run's row, not the library's under them.
            val setupShown by model.debugSetup.collectAsStateWithLifecycle()
            // First run after the ROMs step: Back goes to the previous page (2026-11-29), so the row says so
            //; not while saves are copying (Back waits) or on Sign in, where B is Skip (approved D3).
            val importStep by importModel.step.collectAsStateWithLifecycle()
            val fzStep by fzModel.step.collectAsStateWithLifecycle()
            val setupBack = setupShown == null && !s.setupDone && folders.isNotEmpty() && !backToRoms && when {
                !s.dataAsked -> true
                !s.importAsked && fzFirst -> (fzStep !is FzStep.Copying)
                !s.importAsked -> (importStep !is ImportStep.Copying)
                else -> false
            }
            // Sign in to RetroAchievements: B is Skip (approved D3), and the row says so (2026-11-29).
            val setupSkip = setupShown == null && !s.setupDone && folders.isNotEmpty() && !backToRoms && s.dataAsked && s.importAsked
            val hSelect = com.joeysretro.joey64.launcher.text.resString(Str.hint_select)
            val hSearch = com.joeysretro.joey64.launcher.text.resString(Str.hint_search)
            HintRow(when {
                setupBack -> listOf(Hint("A", hSelect), Hint("B", backHint))
                setupSkip -> listOf(Hint("A", hSelect), Hint("B", com.joeysretro.joey64.launcher.text.resString(Str.hint_skip)))
                !home || setupShown != null -> listOf(Hint("A", hSelect))
                importAgain || fzAgain -> listOf(Hint("A", hSelect), Hint("B", backHint))
                onRail -> listOf(Hint("A", com.joeysretro.joey64.launcher.text.resString(Str.hint_open)))
                // The held page keeps its hints too, until the options draw their own.
                onPage || heldPage != null -> settingsHints
                // The filter chip (it showed the grid's Play and Options, Thor 2026-11-12).
                libraryChip -> listOf(Hint("A", com.joeysretro.joey64.launcher.text.resString(Str.hint_change)), Hint("Y", hSearch, search = true))
                searchChip -> listOf(Hint("A", hSearch))
                letterRail != null -> listOf(Hint("▲▼", com.joeysretro.joey64.launcher.text.resString(letterRail!!)),
                    Hint("A", com.joeysretro.joey64.launcher.text.resString(Str.hint_jump)),
                    Hint("◀", com.joeysretro.joey64.launcher.text.resString(Str.hint_games)), Hint("B", backHint))
                else -> listOf(Hint("A", com.joeysretro.joey64.launcher.text.resString(Str.hint_play)),
                    Hint("Start", com.joeysretro.joey64.launcher.text.resString(Str.hint_options)), Hint("Y", hSearch, search = true))
            }, end = tileEnd.takeIf { home && setupShown == null && !importAgain && !fzAgain && !onRail && !onPage && heldPage == null })
            if (home) updates.prompt.collectAsStateWithLifecycle().value?.let { UpdatePopup(it, updates) }
            com.joeysretro.joey64.launcher.screens.NeedsControllerPopup(model)
            // A controller that connects: which player it is (approved newpad3 mockup 2026-11-17).
            com.joeysretro.joey64.launcher.screens.NewControllerHost(home && s?.setupDone == true && place != RailPlace.Controls && gameSettingsFor == null)
            // Netplay: a game's options › Netplay, and the room screens wherever a room was opened or joined.
            if (home && model.netplayRoomsAvailable) {
                com.joeysretro.joey64.launcher.screens.NetplayGamePopup(model)
                com.joeysretro.joey64.launcher.screens.NetplayRoomPopups(model)
            }
            // A netplay start that couldn't read its file says so on the Netplay page too (the library and Search draw their own).
            if (home && place != RailPlace.Library && place != RailPlace.Search) com.joeysretro.joey64.launcher.screens.StartFailedPopup(model)
        }
        // "Updated" in the window's top right corner, over the bar's empty end (2026-11-14: "should be top right
        // aligned"; it sat below the bar), on the library as before.
        if (s != null && s.romFolders.isNotEmpty() && s.setupDone) UpdatedToast(updates, Modifier.align(Alignment.TopEnd))
        }
        } } }
    }
    com.joeysretro.joey64.launcher.components.PopupHostWindow(popupHost)
    }
    }
}

/**
 * The updater's checks (plan, Phase 0b): on every fresh start and every 15 minutes while the
 * launcher is in front (a failed check is tried again a minute later), never while a game is up,
 * since the launcher is paused then. Coming back from Android's settings picks up a waiting install.
 */
@Composable
private fun UpdateChecks(updates: UpdateModel) {
    LifecycleResumeEffect(Unit) {
        updates.resumed()
        updates.autoCheck()
        onPauseOrDispose { }
    }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { delay(60_000L); updates.autoCheck() }
        }
    }
}

/** "Updated, Joey64 is now 0.3.0" on the first start after an update, for 5 seconds. */
@Composable
private fun UpdatedToast(updates: UpdateModel, modifier: Modifier) {
    val version = updates.updated.collectAsStateWithLifecycle().value ?: return
    LaunchedEffect(version) { delay(5_000L); updates.toastShown() }
    JoeyToast(Drawables.ic_circle_check, "Updated", "Joey64 is now $version", "What's new is in Settings \u203a About.", modifier)
}
