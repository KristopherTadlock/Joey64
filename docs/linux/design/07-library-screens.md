# Library screens: the library, game pages, first run, imports, BIOS and box art in shared code

> Design only. Item 7 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

## Problem

Joey64 opens to its library: a box-art grid with a letter rail, search, filters and collections, a game's options popup with its versions, details and box art, the per-game pages (game settings, saves, screenshots, cheats, achievements), and, on a first start, the first-run pages (ROMs folder, data folder, RetroArch and M64Plus FZ import, RetroAchievements sign-in). All of it is in `:app`, written against Android. Paths below are under `app/src/main/java/com/joeysretro/joey64/` unless they start with `shared/`.

**The router.** `LauncherActivity.kt` hosts everything. `LauncherApp` (`:334-680`) sets the theme (`:341`), the popup host, the top bar (the places are the shared `RailPlace`, `shared/src/jvmCommonMain/.../launcher/components/Rail.kt:37`; the bar's list hides Achievements while signed out, `LauncherActivity.kt:440`), and then one `when` that picks the page (`:520-607`): debug setup pages, the first-run steps in order (`FirstRunScreen`, `DataFolderStep`, `FzImportScreen`, `ImportScreen`, `RaSetupStep`), the import pages opened again from Settings, the per-game pages (`GameSettingsScreen`, `SavesScreen`, `ScreenshotsScreen`, `CheatsScreen`, `GameAchievementsScreen`), the bar's places (`AchievementsScreen`, `SettingsScreen`, `ControlsScreen`, `SearchScreen`, `NetplayScreen`) and the `LibraryScreen` by default. Below it are the hint row (`:644-660`) and the launcher-wide popups (`:661-669`: update prompt, needs-a-controller, new controller, netplay, start failed). The activity itself does work on its lifecycle that a Linux shell must also do: settings-copy sync on start (`:158-164`), library orientation (`:169-171`), refresh-rate read and texture-pack conversion kick on resume (`:173-185`), settings-copy push and "the started game takes its place" on stop (`:199-205`), and leaving the app with `finish()` on the last Back (`:434`, `:491`).

**The screens** (line counts on `73097018`):

| File | Lines | What | Android ties |
|---|---|---|---|
| `launcher/screens/LibraryScreen.kt` | 883 | `LibraryScreen` (`:115`), `GamesGrid` (`:293`), `GameTile` (`:659`), `OfflinePopup` (`:718`), `CarryOnPopup` (`:736`), `PickStartPopup` (`:747`), `RecoveryPopup` (`:849`) | games start with `context.startActivity` (`:145`, `:148`, `:154`, `:178-180`, `:389`, `:625`); `nativeKeyEvent` (`:593-601`); `LifecycleEventEffect(ON_STOP)` (`:550`) |
| `launcher/screens/LetterRail.kt` | 309 | the letter rail | `nativeKeyEvent` (`:225`) |
| `launcher/screens/SearchScreen.kt` | 111 | Search | `BackHandler` (`:84`), `startActivity` (`:45-52`) |
| `launcher/screens/CollectionPopups.kt` | 226 | Show, collection options, add to collection, name popup | RetroAchievements account (`:79`) |
| `launcher/screens/GamePopups.kt` | 370 | game options, Versions (`:250`), Details (`:276`), `BoxArtPopup` (`:344`) | `OpenDocument` (`:347`), `ViewTreeObserver` draw listener (`:170-174`) |
| `launcher/screens/GamePickers.kt` | 194 | pick another game (copy settings) | `android.view.KeyEvent` |
| `launcher/screens/GameSettingsScreen.kt` | 396 | the per-game settings frame (`:66`) | `BackHandler` (`:68`); embeds Settings' tabs (`:248-252`) |
| `launcher/screens/SavesScreen.kt`, `SavesTabs.kt` | 376, 61 | saves and states of a game | `BackHandler` (`:143`) |
| `launcher/screens/ScreenshotsScreen.kt` | 260 | screenshots of a game | `BackHandler` (`:109`); share by `Intent.ACTION_SEND` (`:128-134`) |
| `launcher/screens/CheatsScreen.kt` | 432 | a game's cheats | `BackHandler` (`:96`) |
| `launcher/screens/AchievementsScreen.kt` | 695 | Achievements place (`:110`) and a game's (`:125`) | `BackHandler` (`:197`) |
| `launcher/screens/FirstRunScreen.kt`, `DataFolderStep.kt` | 162, 143 | first run's ROMs and data-folder steps | `OpenDocumentTree` (`:72`, `:82`) |
| `launcher/screens/ImportScreen.kt`, `FzImportScreen.kt`, `FzAgainPopup.kt` | 232, 266, 43 | the imports | `OpenDocumentTree`; `DateFormat.is24HourFormat` (`ImportScreen.kt:212`, `FzImportScreen.kt:238`) |
| `launcher/screens/RaTab.kt` `RaSetupStep` | `:253-335` | first run's RetroAchievements sign-in | `BackHandler` (`:286`), IME insets (`:273`) |
| `launcher/screens/ProblemPopups.kt`, `BiosPopups.kt`, `UpdatePopups.kt`, `ReportsPopups.kt`, `VoicePopups.kt`, `TvPopups.kt`, `HardcorePopups.kt`, `StateRequestPopup.kt`, `SpeechModelPopup.kt` | 195, 118, 104, 134, 88, 63, 36, 161, 108 | start failed, netplay ended, lost folder, needs BIOS, needs cartridge, update prompt, reports, voice model, needs a controller, play from state, state request | `Intent` for game starts; `TvPopups.kt:34-62` registers an `InputManager` listener and opens `Settings.ACTION_BLUETOOTH_SETTINGS` |

**The models.** `LibraryModel.kt` (1,934 lines) is an `AndroidViewModel` with a `SavedStateHandle` (`:69`; view, focused game and scroll kept in it, `:134-165`). It registers a `ConnectivityManager` callback to retry box art when a network comes up (`:93-97`, `:497`, `:519`) and asks it whether there is internet (`:522-525`, which answers yes on any error); it reads the device's name from `Settings.Global` `device_name` (`:1613`) and its model from `Build` (`:1623-1626`) for the netplay name; it times waits with `SystemClock`; and every game start ends in an `android.content.Intent` passed to `start: (Intent) -> Unit` (`:762`, `:819`, `:852`, `:884`, `:1237`, `:1263`, `:1409`, `:1426`, `:1437`, `:1477-1479`), built by `GameLauncher.intentFor` (`launcher/library/GameLauncher.kt:36-69`: `MainActivity.gameStart`, `ACTION_VIEW` on a document or a `FileProvider` URI of an unpacked copy (`:176`), extras for the load state, 64DD disk and cartridge, source, title, MD5, game code and state ring) plus extras the model adds (`LibraryModel.kt:1486` casual state, `:888` play note, `:1710-1713` and `:1739-1741` netplay). `ImportModel.kt:61` and `FzImportModel.kt:50` are `AndroidViewModel`s that build their picker start with `DocumentsContract` (`ImportModel.kt:69-78`, `FzImportModel.kt:60`) and read picked folders through `TreeSpace(app.contentResolver, tree)` (`ImportModel.kt:92`, `:141`; `FzImportModel.kt:81`, `:145`).

**Scanning.** `LibraryScanner.scan` takes tree URIs (`launcher/library/LibraryScanner.kt:58`), lists each through `RomFolders.scan` over SAF (`:76-77`, `launcher/storage/RomFolders.kt:95-123`: `RomFolderRules.foldersToScan`, a walk to depth 4, `RomFolderRules.isRomName`), and reads files through the `ContentResolver` (`:255`, `:272`, `:330`, `:368`); 7z files go to the native reader by file descriptor (`:320`, `launcher/library/NativeSevenZ.kt:52-57`, `ParcelFileDescriptor`). There is no file watcher on Android: the library reads its folders when the launcher comes to the front (`LifecycleResumeEffect`, `LauncherActivity.kt:365-370`), as Settings › Library › Look for new games says (`LookFor.Start`, `Daily`, `Asked`: `shared/.../launcher/library/LibraryArrange.kt:58-62`, `:294-298`; `LibraryModel.autoRefresh`, `:990-1013`), always when the folder list changed, and on Look now (`:1026`).

**Box art.** `launcher/boxart/BoxArt.kt` scales and re-encodes covers with `BitmapFactory` and `Bitmap.compress(JPEG, 90)` (own image `:77-91`, downloads `:376-388`); `CoverImages.kt` decodes for the grid into an `android.util.LruCache` of an eighth of the heap (`:19-21`, `:37`); `JoeyCovers.kt` and `ScreenScraper` (already shared) fetch over `HttpURLConnection` (`JoeyCovers.kt:56-69`); `CoverMirror.kt` keeps covers in the data folder (`:19-20`).

**BIOS, data folder, TV.** `launcher/storage/BiosImport.kt` identifies 64DD IPLs by the MD5 of their big-endian bytes and writes them to the data folder's `bios/` (`:4-24`, picked folder `:182`, picked files `:194`, `OpenableColumns`); `BiosSync.kt` copies `bios/` to `files/system/Mupen64plus` before a disk starts (`:23-29`). `launcher/storage/DataFolderMove.kt` moves the data folder (write grant, `:106`). `launcher/layout/Tv.kt` detects a TV with `UiModeManager` and leanback (`:35-37`).

**What the screens reach in `:app` outside `launcher/`.** Measured by grepping the files above for fully qualified uses: `achievements/RaBridge`, `RaHardcore`, `RaLeaderboards`, `RaGameList`, `RaLibraryFetch`, `RaBadges`, `RaSettings`; `netplay/PlayTogether`, `RoomList`; `voice/SpeechModels`; `staterequest/StateRequests`, `StateUpload`; `reports/ReportSender`, `Reports` (`ReportPrefs`), `LibraryRecords`, `ImportRecords`; `saves/SettingsMirror`, `SaveManager`, `GameScreenshots`, `TransferBackups`; `states/GameStates`; `cheats/GameCheats`, `CheatLists`; `video/TexConvert`, `PipelineWarmup`, `PipelineRecords`, `ScreenTurn`, `ScreenRefresh`, `DriverMirror`; `controls/PadDevices`, `TriggerKeys`, `LidTouch`; `touch/TouchStore`. Everything else they use (settings stores, `LibraryDb`, `RomReader`, `ArchiveReader`, `ScreenScraper`, `CoverKeys`, `StateFormat`, `SavesSettings`, `Cheats`, `RaLists`) is already in `shared/`.

On Linux none of this runs: there is no `Activity`, `Intent`, `ContentResolver`, `ConnectivityManager`, `BitmapFactory` or DocumentsUI.

## Goal

On a Linux handheld Joey64 opens to the same library, with the same grid, letter rail, search, filters, collections, game options, per-game pages, first-run pages, imports, BIOS handling, box art and popups, driven by the same shared composables and models as Android, reading the same data folder (port design D7). Android keeps its behaviour exactly, checked on hardware.

## Shared core and platform layers

This item is the largest move into the shared core: the router, every library screen and popup, the four models, the scanner, the game-start decision, box art, BIOS and data-folder logic and the per-game data classes go to `shared/src/jvmCommonMain` and run on both platforms. What remains in a platform layer is the thin actual behind each port: on Android the existing `:app` objects (`Intent`, `ContentResolver` and SAF, `ConnectivityManager`, `Settings.Global` and `Build`, `NativeSevenZAndroid`'s file-descriptor opener (item 2 moved `NativeSevenZ`'s decoding half to the shared core), the system share sheet, DocumentsUI starts); on Linux plain paths, `/proc` and `/sys` reads and, until their items land, named stand-ins. Logic that today sits inside an Android file is lifted out behind a hook rather than copied for Linux (the ROM scan's sequence, §5.1; the connected-pads check, §9).

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| Router (`LauncherApp`, hint row, launcher-wide popups, activity duties) | `jcm/launcher/LauncherApp.kt`, `LauncherSlots.kt` | `LauncherActivity` hosting it, passing `:app` slots | `:linuxApp` hosting it | the activity and its window are Android's; slots are temporary until items 8 and 12 |
| Library, search, collections, game popups, per-game pages, first run, imports, popups | `jcm/launcher/screens/` | none | none | nothing platform-specific |
| Models (`LibraryModel`, `ImportModel`, `FzImportModel`, `UpdateModel`) | `jcm/launcher/` over `JoeyPlatform` and ports | port actuals | port actuals or stand-ins | none in the models themselves |
| Game start | `GameStart`, `GameStarter`, `GameLauncher.startFor` | `AndroidGameStarter` building today's `Intent` | item 9's controller entry writing item 3's launch-state file | how a game process is started is an OS mechanism |
| ROM scan | `LibraryScanner`, `RomScan` (the flow of `RomFolders.scan`), `RomFolderRules`, `TreeWalk`, `ScanPlanner` | `ScanTree` over `TreeSpace` (SAF) | `jm/launcher/library/PathScanTree.kt` over `java.nio.file` | listing a folder is SAF on Android and the file system on Linux |
| 7z reads | `NativeSevenZReader` seam, `SevenZGate`, `NativeSevenZ`'s decoding half (moved by item 2) | `NativeSevenZAndroid` opens by file descriptor | item 2's `openPath` | `ParcelFileDescriptor` is Android's |
| Picker starts | `PickerStarts` port, `RomFolderRules.startFolder` | `DocumentsContract` URIs | first root plus folder (item 6 roots) | DocumentsUI start URIs |
| Box art | `jcm/launcher/boxart/` over item 4's image codec, `CoverImages` LRU | `platform.imageBudget` = heap / 8 | tier budget (item 1) | heap versus Skia memory |
| Network state, device info | `NetworkState`, `DeviceInfo` ports | `ConnectivityManager`, `Settings.Global`, `Build`, `DateFormat` | stand-in (item 13), device tree or DMI, locale | OS services |
| Feature ports (achievements, netplay, voice, state requests, reports, cheat downloads, updater, video hooks) | interfaces in `jcm/launcher/ports/` | today's `:app` objects | owning items 11 to 13, `<Port>Unavailable` until then | the features' own platform work is their items' |
| BIOS, data-folder move, data classes | `jcm/launcher/storage/`, `states/`, `saves/`, `cheats/`, `touch/`, `reports/` | none (item 4's storage actuals) | none (item 4's) | nothing platform-specific |
| Needs-a-controller check | item 5's `ConnectedPads` | item 5's listener adapter | item 5's registry | device listeners are an OS API |
| Screenshot share | `ShareService.shareDocument` | `ACTION_SEND` chooser | save a copy through item 6's browser | the share sheet is Android's |

Shared-core share (an estimate from this design's file list): about 11,600 lines move to shared code, against about 500 lines of Android actuals (`AndroidGameStarter`, the Android `ScanTree`, the port actuals that call existing objects) and about 600 lines of Linux actuals and stand-ins (`PathScanTree`, `PickerStarts`, `DeviceInfo`, the `<Port>Unavailable` classes). Over nine tenths shared.

## Scope

- Move to `shared/src/jvmCommonMain`: `LauncherApp` (the router, its hint row and launcher-wide popups), the screens and popups in the Problem's table, `RaSetupStep` (out of `RaTab.kt` into its own file), `LibraryModel`, `ImportModel`, `FzImportModel`, `UpdateModel`, `GameStartFailed`, `library/` (`GameLauncher`, `LibraryScanner`, `LibraryViews`), `boxart/`, `storage/BiosImport`, `BiosSync`, `DataFolderMove`, `gamesettings/GameSettingsModel`, and the `:app` data classes the library pages need (`states/GameStates`, `saves/SaveManager`, `GameScreenshots`, `TransferBackups`, `cheats/GameCheats`, `touch/TouchStore`, `reports/LibraryRecords`, `ImportRecords`).
- Ports (interfaces in shared, Android actuals over the existing `:app` objects) for what later items move: RetroAchievements, netplay, voice, state requests, report sending, cheat downloads, updater, video hooks.
- The game-start seam: `GameStart` and `GameStarter` in place of `Intent`.
- Path-based scanning on Linux, with the native 7z reader by path.
- Box art and image decoding over item 4's image codec.
- The Linux duties of `LauncherActivity`, assigned.
- Converting the moved files from `LocalContext`, `getApplication()` and `android.*` to item 6's `LocalPlatform`/`JoeyPlatform` and seams.

## Not in scope

- The popup host, Back, lifecycle, view-model base, on-screen keyboard and folder browser: item 6.
- Storage over paths, the picked-folder handle, app directories, `KeyValueStore` and DataStore files, JDBC `library.db`, the image codec, the settings-copy sync (`SettingsMirror`): item 4.
- Settings tabs, Controls, the new-controller popup and the tab bodies `GameSettingsScreen` embeds: item 8.
- Starting the game process and the game session (states in game, quit save, Transfer Pak write-back at game end in `controls/GameBoyFiles.kt`, the ROM-folder ask in `MainActivity.kt:5512`): items 3 and 9.
- Network fetching on Linux (TLS, proxies, offline queue) for box art, cheat lists, RetroAchievements, netplay, reports and the updater: item 12. This item moves the box-art code, whose HTTP is already plain `HttpURLConnection`; item 12 proves it on Linux.
- The voice model download and microphone: item 13. Docked HDMI as "TV": item 13. Texture-pack conversion, pipeline warm-up and orientation on Linux: item 11.
- The Netplay page and room popups: item 12.

## Proposed design

Paths: `jcm/` is `shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/`, `am/` is `shared/src/androidMain/...`, `jm/` is `shared/src/jvmMain/...`. Packages do not change, so every move is a file move (port design §4.2).

### 1. What moves where

| From | To | Changes on the way |
|---|---|---|
| `launcher/LauncherActivity.kt` `LauncherApp`, `UpdateChecks`, `UpdatedToast` (`:334-708`) | `jcm/launcher/LauncherApp.kt` | takes `LauncherSlots` (§2); `finish()` becomes item 6's `onRootBack` |
| `launcher/screens/` files in the Problem's table, `RaSetupStep` | `jcm/launcher/screens/` (`RaSetupStep.kt` new) | `LocalContext` to `LocalPlatform`; `startActivity` to `GameStarter`; `nativeKeyEvent` to item 6's `padEvent()`; pickers already converted by item 6 |
| `launcher/LibraryModel.kt`, `ImportModel.kt`, `FzImportModel.kt`, `update/UpdateModel.kt`, `GameStartFailed.kt` | `jcm/launcher/` | `ViewModel()` with `JoeyPlatform` (item 6 §4.4); ports (§3) |
| `launcher/library/GameLauncher.kt`, `LibraryScanner.kt`, `LibraryViews.kt` | `jcm/launcher/library/` | `GameStart` (§4); `RomScan` over a `ScanTree` (§5); assets through `BundledAssets` |
| `launcher/library/NativeSevenZ.kt` | already split by item 2: the decoding half is in `jvmCommonMain`, `NativeSevenZAndroid.kt` (the descriptor opener) stays in `:app` | installed into the shared `NativeSevenZReader` (already the seam, `shared/.../library/NativeSevenZReader.kt`) |
| `launcher/boxart/*.kt` | `jcm/launcher/boxart/` | image codec (§6) |
| `launcher/storage/BiosImport.kt`, `BiosSync.kt`, `DataFolderMove.kt` | `jcm/launcher/storage/` | item 4's storage and `AppDirs` |
| `launcher/gamesettings/GameSettingsModel.kt` | `jcm/launcher/gamesettings/` | stores from `AppDirs` (`:61-63`) |
| `states/GameStates.kt`, `saves/SaveManager.kt`, `GameScreenshots.kt`, `TransferBackups.kt`, `cheats/GameCheats.kt`, `touch/TouchStore.kt`, `reports/LibraryRecords.kt`, `ImportRecords.kt` | same packages under `jcm/` | `Context` to `AppDirs`/`KeyValueStore`; `GameStates.decodePicture` (`states/GameStates.kt:718`) and `GameScreenshots` decoding to the image codec; `SystemClock` to item 6's `elapsedRealtimeMs()` |
| `screens/ControlsScreen.kt` `ControlsSink`, `ControlsBack` (`:121-140`) | `jcm/launcher/components/ControlsSink.kt` | none (used by `GameSettingsScreen`, `CheatsScreen` and `ControlsScreen`) |

Their unit tests move with them, to `shared/src/jvmTest` when they import no `android.*` and to `androidUnitTest` otherwise, as PR 1 split tests: `launcher/storage/BiosImportTest`, `BiosSyncTest`, `launcher/library/LibraryViewsTest`, `ScanFailuresTest`, `ScanWindowTest`, `ZipCompatTest`, `DdCartTest`, `FzReadTest`, `launcher/boxart/CoverRunTest`, `CustomCoverSizeTest`, `JoeyCoversTest`, `launcher/gamesettings/GameSettingsModelTest`, `launcher/NetEndedTest`, `StopWhilePlayingTest`, `ProgressTest`, `launcher/screens/LibraryLettersTest`, `saves/SaveManagerTest`, `TransferBackupsTest`, `states/RecoveryTest` (all under `app/src/test/java/com/joeysretro/joey64/`). `PickerStartTest` and `launcher/layout/TvTest` stay with their Android code.

### 2. The router and the places that move later

`LauncherApp` keeps its state, its `when` and its order of first-run steps verbatim. The pages it shows that other items move are passed in, so the router can be shared before they are:

```kotlin
// jcm/launcher/LauncherSlots.kt
class LauncherSlots(
    val settings: (@Composable (SettingsArgs) -> Unit)?,            // item 8; Android: SettingsScreen
    val controls: (@Composable (ControlsArgs) -> Unit)?,            // item 8; Android: ControlsScreen
    val gameSettingsTab: (@Composable (GameSettingsTabArgs) -> Unit)?, // item 8; Android: the Video/Emulation/Audio tabs, GameSettingsScreen.kt:248-252
    val newControllerHost: (@Composable (enabled: Boolean) -> Unit)?, // item 8; Android: NewControllerHost
    val netplayPage: (@Composable (NetplayArgs) -> Unit)?,          // item 12; Android: NetplayScreen
    val netplayPopups: (@Composable () -> Unit)?,                   // item 12; Android: NetplayGamePopup, NetplayRoomPopups
)
```

Android's `LauncherActivity` passes the `:app` composables, so Android shows exactly what it shows now. On Linux a null slot hides its place: `barPlaces` (`LauncherActivity.kt:440`) also leaves out a place whose slot is null, and a game page's rows that open a null slot are hidden (port design §3.3: no row that does nothing). Each later item fills its slot with the shared screen and deletes the slot once both platforms use the shared one. The rest of `LauncherApp` is unchanged: the bar, `BarFocus`, the held page picture (it uses item 6's `PopupDrawnEffect` in place of the draw listener), the hint row, the toasts.

`ScreenHost` (item 6) wraps it on both platforms with `onRootBack` = leave Joey64: Android `finish()`, Linux item 3's quit to the frontend.

The activity's duties, and who does them on Linux:

| `LauncherActivity` today | Linux |
|---|---|
| `SettingsMirror.sync` on start, `pushSoon` on stop (`:162`, `:200`) | item 4's settings-copy sync, called from `LauncherApp`'s `LifecycleStartEffect`, so both platforms run it from shared code |
| `model.hiddenBehindGame()` on stop (`:202`) | the same call in that effect; item 6's lifecycle owner stops before the re-exec |
| `applyTurn` (orientation, `:169-171`, `:175`), `ScreenRefresh.update` (`:178`), texture conversion kick (`:180-184`) | `VideoHooks` port (§3), item 11 |
| `DriverMirror.syncSoon`, `VideoChoices.gpuFamily` | Android only (no driver choice on Linux, D6) |
| `Controllers.init`, `TriggerKeys`/`LidTouch` window callbacks, key and touch dispatch | item 5 |
| `AppLanguage.apply` (`:215-219`) | item 13 |
| `LogFiles.start` | item 4's log sink, item 12's logs |
| `GammaOsNano.holdsScreens` (`:236`), system bars, debug broadcast receivers | Android only |

### 3. Models and ports

The four models take `JoeyPlatform` (item 6 §4.5) and the ports below; `getApplication()` and `Context` disappear from them. A port is an interface in `jcm/launcher/ports/`; its Android actual in `:app` calls the existing object unchanged; its Linux actual comes from the item that owns the feature, and until then a stated stand-in keeps the library usable without showing a row that does nothing.

| Port | Calls the screens make today (counted in the moved files) | Android actual | Linux owner; stand-in until then |
|---|---|---|---|
| `GameStarter` | every `start: (Intent) -> Unit` | §4 | items 3 and 9; none (the library needs it to play) |
| `NetworkState` | `hasInternet()`, `onAvailable(listener)` (`LibraryModel.kt:93-97`, `:497`, `:519`, `:522-525`) | today's `ConnectivityManager` code | item 13's network state; answers yes and never calls back, as Android's own fallback answers yes (`:525`): a box-art run then fails as offline and the existing Offline outcome shows the popup |
| `DeviceInfo` | device name, model (`:1613`, `:1623-1626`), 24-hour clock (`ImportScreen.kt:212`, `FzImportScreen.kt:238`) | `Settings.Global`, `Build`, `DateFormat.is24HourFormat` | here: no user-set name (null, so the chain falls to the model, as on an Android device without one); model from `/proc/device-tree/model`, else `/sys/class/dmi/id/product_name`; 24-hour from the locale's time pattern |
| `Achievements` | `RaBridge` account, sign-in, sign-in state, game info, list, cache; `RaHardcore` wanted/on; `RaLeaderboards`; `RaGameList`; `RaLibraryFetch`; `RaBadges`; `RaSettings` | those objects | item 12; account always null: the Achievements place and "Has achievements" filter hide as they do signed out (`LauncherActivity.kt:440`, `CollectionPopups.kt:79`), and first run skips `RaSetupStep` |
| `Netplay` | `PlayTogether` state, host, join, browse, start, ended; `RoomList` | those objects | item 12; idle, no rooms; rooms follow `CoreFeatures.netplay`: present with joey64-core (plan open question 4), hidden only on the stock-core fallback build |
| `Voice` | `SpeechModels` ready, download, remove, progress | `SpeechModels` | item 13; reports no VRU support, so a VRU game starts without the model ask (logged) |
| `StateRequestsPort` | `StateRequests` check/ask/answer/ring, `StateUpload.maybeSend` | those objects | item 12; nothing asked |
| `ReportsPort` | `ReportSender.maybeSend`, `ReportPrefs` on/ask | those objects | item 12; reports off, never asked |
| `CheatDownloads` | `CheatLists` fetch outcome | `CheatLists` | item 12; the download row hidden, the game's own and imported cheats work |
| `AppUpdater` | `AppUpdates` check, skip, download, install, testing, installed version | `AppUpdates` | item 12 (notify-only, D6); no checks, no prompt, no toast |
| `VideoHooks` | `PipelineRecords.prefetch`, `PipelineWarmup.kick`, `TexConvert.openPanel`/`kick`/`playing`, `ScreenTurn.library`, `ScreenRefresh.update` | those objects | item 11; no-ops |

### 4. Starting a game

`GameLauncher.intentFor` (`launcher/library/GameLauncher.kt:36-69`) becomes `startFor(game, loadState): GameStart?`, keeping its choice of file, its unpacking of `.zip`/`.7z` into the game cache (the last `KEEP` kept), its 64DD cartridge lookup and its state-ring rule. What it returns is data, not an `Intent`:

```kotlin
// jcm/launcher/library/GameStart.kt
data class GameStart(
    val rom: Rom,                         // Rom.Picked(ref) a file in a ROM folder; Rom.Unpacked(file) the cached copy
    val loadState: String? = null, val isDisk: Boolean = false,
    val ddCart: String? = null, val needsCart: String? = null,
    val sourceRef: String, val sourceName: String, val title: String, val md5: String, val gameCode: String? = null,
    val stateRing: Boolean = false, val casualState: Boolean = false, val playNote: String? = null,
    val netplay: NetplayStart? = null,    // host, join, name, keys, key (LibraryModel.kt:1710-1713, :1739-1741)
)
interface GameStarter { fun start(s: GameStart) }
```

Every `start: (Intent) -> Unit` in the model and screens becomes `start: (GameStart) -> Unit`, and the screens pass `platform.games::start` where they passed `context::startActivity`. Where the model reads an extra back (`intent.getBooleanExtra(GameLauncher.EXTRA_IS_DISK)`, `LibraryModel.kt:1488`) it reads the field. The Android actual (`:app`, `launcher/library/AndroidGameStarter.kt`) builds the `Intent` exactly as today: `MainActivity.gameStart(context)` (`MainActivity.kt:5961`), `ACTION_VIEW`, the data URI (a picked file's URI, or `FileProvider` for an unpacked copy, `GameLauncher.kt:176`), `FLAG_GRANT_READ_URI_PERMISSION`, and each field as the extra it was, with the same names. A host test pins field-to-extra names. The Linux actual is item 9's controller entry: it writes item 3's launch-state file with the same fields (paths in place of URIs) and asks item 3's shell to re-exec into game mode. Everything that happens before a start (Continue on Play, recovery, hardcore from a state, BIOS and cartridge asks, voice model, controller asks) stays in the shared model and is identical on both platforms.

### 5. Scanning on Linux

**5.1 Listing.** `LibraryScanner.scan` takes the folder refs (strings) and lists each through a shared `RomScan.scan` (`jcm/launcher/library/RomScan.kt`): the body of `RomFolders.scan` (`launcher/storage/RomFolders.kt:95-124`) lifted out of Android, keeping its steps and its failure handling: the picked folder's name and top-level listing, `RomFolderRules.foldersToScan(pickedName, dirs)`, the skipped folders, a strict walk or a lenient one to depth 4 through `TreeWalk.walk` (`shared/.../storage/TreeWalk.kt:10`), a folder that fails to list counted as incomplete so its games are kept (`LibraryScanner.kt:72-78`), and `RomFolderRules.isRomName` with skipped files recorded the same way. It works over a small `ScanTree` interface: `pickedName`, `listOrNull(dir)`, `walkOrNull(dir)`, `walkLenient(dir, failed)`, `fileRef(id)` and `keepUnder(parent, id)`. Android's `ScanTree` (`:app`) wraps `TreeSpace` and keeps the external-storage document-id rule for the folders to keep (`RomFolders.kt:106-107`); Linux's (`jm/launcher/library/PathScanTree.kt`) lists with `java.nio.file`, where a path's parent is its prefix. This changed from a Linux-only lister that re-applied the same rules, so the scan's sequence exists once for both platforms and only the listing is per platform. The `uri` and `treeUri` stored in `library.db` are item 4's Linux folder references (paths); `library.db` is per platform (item 4), so no Android row ever holds a path.

**5.2 Reading.** File reads go through item 4's picked-folder seam (`openRead`, `openChannel`), which on Linux opens the file. Zips are read by the shared `ArchiveReader` over a `FileChannel`, as on Android. 7z files use the shared `NativeSevenZReader` seam: on Linux the shell installs a reader over item 2's native 7z entry, which opens the file by path (no `ParcelFileDescriptor`); without it, `SevenZGate` falls back to the Java reader as an Android build without the native library does.

**5.3 When to read.** As Android: no watcher. The library reads on the launcher's resume per Look for new games (`LookFor.Start` every time, `Daily` once a day, `Asked` only on Look now), always when the folder list changed, and on Look now. On Linux every return from a game is a new launcher process (item 3), so "When Joey64 starts" reads after every game, which is also what Android does on every resume of the launcher; unchanged files are skipped by `ScanPlanner` as on Android. An inotify watch is not added (open question 2, decided): Android has none, the scan is incremental, and inotify on a removable exFAT card misses changes made while the card was elsewhere.

**5.4 First-run and import starts.** `FirstRunScreen`'s start (`RomFolders.initialPickerUri`) and the import pickers' starts (`ImportModel.pickerUri`, `FzImportModel.pickerUri`) become a `PickerStarts` port: Android builds today's `DocumentsContract` URIs; Linux returns the first root (item 6 §7.4) with a `ROMs/<n64 folder>` per `RomFolderRules.startFolder`, a `RetroArch` folder or an `M64Plus` folder at its top, else no start. `FolderLook.place` ("SD card › ROMs › n64") is built from item 6's root label and the path segments.

### 6. Box art and images

- `CoverImages` keeps its cache key logic and `version` counter; the cache becomes a size-bounded LRU map (by decoded bytes, `width * height * 4`) whose budget comes from `platform.imageBudget`: Android `maxMemory / 8` as now (`CoverImages.kt:19`); Linux the scaling tier's cover-cache size (item 1, port design §4.5: "constrained tier caps ... cover/image caches"), since Skia images live outside the Java heap.
- Decoding, bounds-only reads, sampled decodes, scaling and JPEG quality 90 (`BoxArt.kt:77-91`, `:376-388`) go through item 4's image codec, which offers exactly those operations (`bounds`, `decode(sample)`, `scale(width, height)`, `encodeJpeg(quality)`). `BoxArt.customSample` and `customHeight` (`:413-421`) keep the sizes, so a cover made on Linux has the same file name, size and format in the data folder as on Android.
- `JoeyCovers` and `ScreenScraper` keep their HTTP code; `BuildConfig.DEBUG`/`VERSION_NAME` (`JoeyCovers.kt:49`, `:60`) come from item 4's `BuildInfo`. Item 12 proves them on Linux.
- `CoverMirror` uses item 4's data-folder `FileSpace`; covers written on one platform are found on the other (D7).

### 7. First run, imports, BIOS, data folder

- First run's steps and their order are the router's and unchanged. Pickers are item 6's; on Linux they open the shared browser.
- `ImportModel` and `FzImportModel` read the picked folder through item 4's `FileSpace` for that ref (`TreeSpace` on Android, a plain-folder `DirSpace` on Linux); the shared importers (`RetroArchImport`, `FzImport`, `FzSaves`, `ImportStateBackup`) are already in `shared/`.
- `BiosImport.importFolder` and `import` take refs and read through the same seam; display names come from the seam in place of `OpenableColumns`. `BiosSync.systemDir` is `AppDirs.files/system/Mupen64plus` on both platforms, which item 9 hands to the core as its system directory.
- `DataFolderMove` runs the shared `DataMover` between two `FileSpace`s; on Linux the target was checked writable by item 6's browser (`needWrite`) and is probed again before the move starts, as a card can turn read-only.

### 8. Per-game pages

- `GameSettingsScreen` keeps its left column (This game, Reset, Copy to another game through `GamePickers`) and fills the right column's tab with `LauncherSlots.gameSettingsTab`; `InGameGameSettings` (`GameSettingsScreen.kt:79`) stays with item 10.
- `SavesScreen` and `ScreenshotsScreen` read through the moved `GameStates`, `SaveManager` and `GameScreenshots` over the data folder. Screenshot share goes through `ShareService`: a new `shareDocument(ref, mime)` member carries `GameScreenshots.shareUri`'s two cases (`saves/GameScreenshots.kt:49-55`, a `FileProvider` URI for internal storage, the tree document URI for a picked data folder); the Android actual sends the same `ACTION_SEND` chooser as `ScreenshotsScreen.kt:128-134`, and the Linux actual (item 4) saves a copy to a folder picked in item 6's browser.
- `CheatsScreen` uses the moved `GameCheats`; downloading lists is the `CheatDownloads` port.
- `AchievementsScreen` and `GameAchievementsScreen` read the `Achievements` port and show on Linux once item 12 signs in.

### 9. Popups

All the popups in the table move with the library: `OfflinePopup`, `CarryOnPopup`, `PickStartPopup`, `RecoveryPopup`, `StartFailedPopup`, `NetEndedPopup`, `LostFolderPopup`, `NeedsBiosPopup`, `NeedsCartPopup`, `UpdatePopup`, the three reports popups, `NeedsVoicePopup`, `VoiceProgress`, `SpeechModelPopup`, `NeedsControllerPopup`, `PlayFromStateCard`, `StateRequestPopup`, `FzAgainPopup`. Their rules (one card at a time, notes that wait until no card is open, `CLAUDE.md:102`) are in their code and move with it. Two need a Linux decision: `NeedsControllerPopup` learns of a connected pad from item 5's shared `ConnectedPads` on both platforms, in place of the `InputManager` listener it registers itself (`TvPopups.kt:40-49`), so the popup has one code path and Android's listener lives in item 5's adapter (changed from a Linux-only device list), and its "Bluetooth settings" row (`TvPopups.kt:54-59`) is hidden on Linux, where Joey64 has no system settings page to open; the popup only shows when `UiTraits.isTv` is true, which on Linux waits for item 13.

### 10. Delivery

The item is about 11,600 lines of Android code. It lands as three stacked PRs (open question 1, decided by Kristopher on 2026-12-21), each merged once CI passes (plan open question 5), in commits that each build and pass. The split is for easier review and for placing a regression in a smaller change, not for separate Android device passes:

- **7a, ports, data and models:** (1) ports, `GameStart`, `DeviceInfo`, `NetworkState`, Android actuals, `start: (GameStart) -> Unit` in place (no moves yet); (2) data classes (`GameStates`, `SaveManager`, `GameScreenshots`, `TransferBackups`, `GameCheats`, `TouchStore`, records) and the box-art and BIOS logic; (3) `LibraryScanner`, `GameLauncher`, the four models; (4) the Linux actuals `PathScanTree` and `DeviceInfo`. Android checks 4 to 9 cover it.
- **7b, screens:** (5) the library screens and popups; (6) per-game pages. Android checks 2, 3 and 10 to 12 cover it.
- **7c, first run, imports and the router:** (7) first run and imports; (8) `LauncherApp` and `LauncherSlots`; (9) the Linux actual `PickerStarts`. Android checks 1, 13 and 14 cover it. The Linux launcher shows the library from 7c on, so the Linux device checks run on 7c.

Each PR's Android checks are run when a device is at hand, as the whole list was.

## Dependencies

- Item 6: `ScreenHost`, `JoeyPlatform`/`LocalPlatform`, `PlatformBackHandler` (already converted), the popup host, `padEvent()`, `PopupDrawnEffect`, `elapsedRealtimeMs()`, the on-screen keyboard (search, collection names, cheat codes, sign-in), the pickers and browser, `UiTraits`.
- Item 4: storage seam over paths, folder refs, `AppDirs`, `KeyValueStore`, DataStore paths, JDBC `library.db`, the image codec, `BuildInfo`, `ShareService` Linux actual, settings-copy sync.
- Item 5: pad device list (needs-a-controller), `ControlBus` in shared.
- Item 2: the native 7z entry on Linux, by path.
- Item 1: the scaling tier's cache budget.
- Items 3 and 9: `GameStarter`'s Linux actual (launch-state file, re-exec, game controller). Until they land, Linux shows the library but cannot start a game.
- Items 8, 11, 12, 13: the slots and ports in §2 and §3.
- thimsy-os facts for device checks: the RG ARC-D and ARC-S use an SD card for ROMs and data; the ARC-S has no Wi-Fi (`linux/catalog/devices/anbernic-rg-arc-s.json:25`), so its box art comes only from the data folder's mirror or the user's own images.

## Risks

- **Size.** 11,600 lines of churn in the Android launcher is the largest change in the stack. Mitigations: three stacked PRs (7a to 7c), verbatim moves, ports whose Android actuals call the old objects, the commit order above, CI on every commit, and the Android check list on hardware when a device is at hand (plan open question 5: CI is the merge bar).
- **Intent equivalence.** A missed or renamed extra changes what the game screen does (a 64DD disk without its cartridge, a state not loaded, netplay without keys). The field-to-extra test and device checks 10 to 14 cover each extra.
- **Ports that drift.** A port whose stand-in hides a row can leave the row hidden after its item lands. Each port's Linux stand-in is one class named `<Port>Unavailable`, and an acceptance test lists them; the owning item deletes its class.
- **Scan speed on a card.** The JVM walk on exFAT over thousands of files is slower than SAF on some phones and faster on others; the scan is incremental and runs in the background with the existing progress line. Measured in device check 5.
- **Cover memory on 1 GB.** The grid's decoded covers are the launcher's largest allocation. The tier budget bounds them; device check 3 measures resident memory on the ARC-S while scrolling.

## Testing

### Host

- `shared/src/jvmTest/.../launcher/library/RomScanTest.kt`: over a fake `ScanTree`, the same results `RomFolders.scan` gives today for a picked `ROMs` folder, a picked `n64` folder, a failed subfolder (strict: an error; lenient: incomplete, siblings kept) and a failed root.
- `shared/src/jvmTest/.../launcher/library/PathScanTreeTest.kt`: scanned through `RomScan`, a temp tree with `ROMs/n64`, nested folders to depth 5, `.z64`/`.v64`/`.n64`/`.zip`/`.7z`, dot files and non-ROMs: the folders chosen and files kept follow the same rules `FolderRulesTest` pins for Android (`foldersToScan`, `isRomName`), walked to depth 4 as `TreeSpace.walk` is (`launcher/storage/TreeSpace.kt:324`); an unreadable subfolder marks the walk incomplete and keeps its games.
- `.../launcher/library/LibraryScannerPathTest.kt`: a full scan into an in-memory `LibraryDb` (JDBC SQLite, item 4) twice: the second reads nothing; a changed file is read again; a removed file goes; zips and 7z (Java reader) hash to the expected MD5s.
- `.../launcher/library/GameStartExtrasTest.kt`: every `GameStart` field maps to the extra name the Android actual sets, and the names equal `MainActivity`'s constants (string table pinned).
- `.../launcher/LibraryModelFlowsTest.kt` with fake ports: `autoRefresh` per `LookFor`; the offline popup once per scan when the cover run reports Offline; Continue on Play, recovery and play-from-state produce the expected `GameStart`; a 64DD disk without its IPL asks for the BIOS; `netplayDefaultName` falls from RetroAchievements name to device name to model.
- `.../launcher/boxart/CoverImagesBudgetTest.kt`: eviction by bytes; a replaced file's old decode does not fill the new key.
- `.../launcher/boxart/BoxArtCodecTest.kt` (JVM codec): an own image wider than `CUSTOM_WIDTH` is scaled and saved as JPEG at the sizes `CustomCoverSizeTest` pins.
- `.../launcher/ports/UnavailablePortsTest.kt`: lists the Linux stand-ins, so an item that lands its actual must delete one.
- `.../launcher/DeviceInfoLinuxTest.kt`: model from a device-tree fixture (trailing NUL removed) and from a DMI fixture.
- The moved tests named in §1, run on the JVM.

### Device

On the RG ARC-D and ARC-S with thimsy-os (after items 3 and 9 for checks that start games):

1. First run with an SD card holding `ROMs/n64`: the browser opens there; "Found N N64 games"; the data folder step; imports offered; RetroAchievements step skipped until item 12.
2. The grid shows covers from the data folder's mirror and own images; the letter rail jumps; L2/R2 page.
3. ARC-S: scroll the whole library of 500 games with covers; resident memory stays within the tier's budget (recorded).
4. Search with the on-screen keyboard; Show with filters and a new collection named with the keyboard.
5. Settings › Library › Look now after copying a new ROM to the card: "1 new game"; with Look for new games at When Joey64 starts, a new ROM appears after returning from a game.
6. A game's options: Versions, Details, Box art (own image from the card), Add to collection, Hide.
7. Saves page and Screenshots page of a played game; Share saves a copy to a chosen folder.
8. Cheats page: add a code, turn it on; the game uses it (item 9).
9. RetroArch import from a card with RetroArch saves; FZ import; Done counts match the files.
10. Play a game; quit to the library: the grid is on the same game, and the game moved to its Recently played place.
11. Play from a state slot; Continue on Play's popup; recovery after a forced kill of the game process.
12. A 64DD disk: needs BIOS (pick a folder with the IPL), needs the cartridge.
13. Pull the SD card while the library is up and put it back: the lost-folder popup, Try again.
14. Move the data folder to a second folder on the card; saves follow; a read-only folder is refused.
15. A card moved to an Android device (and back) keeps covers, saves, states, screenshots, cheats and collections' games where the files are named the same (D7).

Android device checks (an Android handheld with a pad and touch, and an Android TV device), to run when a device is at hand; CI is what gates the merge (plan open question 5):

1. First run from a clean install, every step, with DocumentsUI as before.
2. The grid, letter rail, search, Show, collections, game options, Versions, Details, Box art, as before, including the held page picture when B goes back to the options (no undimmed frames).
3. Every per-game page opens from a game's options and B returns to the options on the same row.
4. Starts: plain ROM, zip, 7z, from a state, Continue on Play (Ask, Always, Never), recovery, play from state in hardcore, 64DD with and without the cartridge, a VRU game without its model, netplay host and join.
5. The game screen receives the same extras (compare `adb logcat` start lines before and after).
6. Look for new games at each setting; Look now's results; a folder with a dropped grant shows the lost-folder popup.
7. Box art: a ScreenScraper run, Joey64 covers, own image, the offline popup with Wi-Fi off, a run resumed when Wi-Fi returns.
8. BIOS import from a folder and from library files; the disk starts.
9. Data folder move both ways; full backup and restore.
10. Screenshot share opens the system share sheet from internal storage and from a picked data folder.
11. Update prompt (debug `SHOW` `update`), reports ask, state request ask, voice model ask, as before.
12. TV: needs-a-controller popup and its Bluetooth settings row; TV safe area.
13. Settings and Controls reached from the bar and from a game's settings page, through the slots.
14. Rotate (portrait and landscape layouts, `turn-portrait`/`turn-landscape` debug) and return from a game process restart: library place kept.

## Acceptance criteria

- [ ] The files in §1 are in `shared/`; `:app`'s `launcher/` keeps only `LauncherActivity` (the Android shell), Android actuals, `layout/Tv.kt`'s `Context` checks, `NativeSevenZAndroid`, `RomFolders`/`TreeSpace` (the Android `ScanTree` and storage) and the screens items 8, 10 and 12 own.
- [ ] No moved file imports `android.*`, `LocalContext` or `Intent`.
- [ ] Every port has an Android actual over the existing object and a named Linux stand-in or actual; `UnavailablePortsTest` lists the stand-ins.
- [ ] Host tests above pass on the JVM; the moved unit tests pass where they now live.
- [ ] The item lands as 7a, 7b and 7c with the commits §10 gives each; CI passes on each of them; Android device checks 1 to 14 are recorded in the PR §10 assigns them to when they have been run (plan open question 5).
- [ ] Linux device checks 1 to 7, 9, 13 to 15 pass on the ARC-D and ARC-S (where Wi-Fi is not needed) from 7c on; 8, 10 to 12 once items 3 and 9 land.

## Success criteria

- A Linux handheld user sets Joey64 up, browses, searches, sorts and curates the library, and opens every per-game page with the pad alone, with the same screens as on Android.
- A card moved between an Android and a Linux device shows the same library content from the same files.
- Android behaviour is unchanged, with the shared screens running on it.

## Open questions

1. **One PR or three.** The plan makes each item one PR; this one moves about 11,600 lines. Decided by Kristopher on 2026-12-21: (b), three stacked PRs: 7a ports, data classes, scanner and models; 7b library screens, popups and per-game pages; 7c first run, imports and the router (§10), as the SeedlessDS screens item split into 21a to 21c. With CI as the merge bar (plan open question 5), the reason is easier review and placing a regression in a smaller change, not separate Android device passes. The option not taken was (a), one PR with the same commit order.
2. **Noticing new games on Linux.** Android reads folders on the launcher's resume per Look for new games and has no watcher. Decided by Kristopher on 2026-12-21: (a), match Android with no watcher, since every return from a game already starts a new launcher that reads, and inotify on a removable exFAT card does not see changes made in another device. The option not taken was (b), an inotify watch on the ROM folders while the launcher is up.
3. **The netplay name's device name on Linux.** Android falls from the RetroAchievements name to the user-set device name to the maker and model. Decided by Kristopher on 2026-12-21: (a), no device name on Linux, so the model ("Anbernic RG ARC-D") follows the RetroAchievements name, as an Android device without a set name behaves, because firmware hostnames are build defaults that would show the same name for every player. The option not taken was (b), the hostname.
