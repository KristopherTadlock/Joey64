# UI foundation: popup host, back, lifecycle, on-screen keyboard and folder browser for shared screens

> Design only. Item 6 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

## Problem

PR 1 moved the theme, focus helpers, `Rail`, buttons, `ControllerTextField` and `SetupPage` into `:shared`, but held back the popup host and the screens "because their focus/popup/key behaviour cannot be verified without a device" (`docs/linux-port-design.md:1376-1378`). Every screen that items 7, 8 and 10 move sits on six Android-only foundations that have no JVM equivalent today. Paths below are under `app/src/main/java/com/joeysretro/joey64/launcher/` unless they start with `shared/`.

**1. The popup host is Android windows.** `components/JoeyDialog.kt` (758 lines) is the one popup shell. A card popup draws in the launcher's one popup window (`PopupHost`, `LocalPopupHost`, `PopupHostWindow`, `:188-249`); full-screen, side-panel and bare popups open their own `androidx.compose.ui.window.Dialog` (`:166-185`). The window is configured through Android's `Window` (`PopupWindowSetup`, `:257-300`): `TriggerKeys`/`LidTouch` window callbacks (`:264-266`), full-screen layout and zero window dim (`:267-269`), an 80 ms exit hold (`:270`, `res/anim/popup_hold.xml`), cross-window blur on Android 12+ (`:271-274`), hidden system bars (`:275-287`), keyboard mode on open and the popup-window count (`:293-299`). Keys are read from `event.nativeKeyEvent` as `android.view.KeyEvent` (`:468-548`): A and Select confirm on a release whose press the popup saw (`:484-503`), B closes on the same rule (`:504-511`), Up/Down wrap (`:512-524`), Start opens options and tracks the Select+Start chord (`:525-540`), other pad buttons are offered and swallowed (`:541-546`); a confirm is re-sent as a synthesised DPAD_CENTER through `view.dispatchKeyEvent` (`:497-500`). The keyboard state comes from window insets (`:358-361`, `:415`), TV mode from `Tv.isTv(view.context)` (`:315`, `:416`, `:477-482`), first focus waits for `LocalWindowInfo.isWindowFocused` (`:566-575`), and the full-screen back chip asks `Tv.hasTouch(ctx)` (`:605-606`). The launcher root is wrapped in `components/FocusSafeFrame.kt`, an Android `FrameLayout` that refuses a view-tree focus request that would crash Compose 1.8's `focusRestorer` (`:19-27`). `CLAUDE.md:102` records the popup rules this behaviour implements (F2: one shared window for cards, a swap keeps the window, B returns to the row the popup came from).

**2. The other components** in `components/` are mostly portable:

| File | Android-only use |
|---|---|
| `JoeyPage.kt` | imports `androidx.activity.compose.BackHandler` (`:4`) but already calls `PlatformBackHandler` (`:51`); uses `ControlBus` (item 5) |
| `JoeyToast.kt` | `rememberBadge` decodes with `BitmapFactory` into an `android.util.LruCache` of 300 (`:155-168`) |
| `ListPanel.kt` | reads `nativeKeyEvent` key codes and actions (`:253-255`, `:300-307`) |
| `ProgressLine.kt` | `SystemClock.elapsedRealtime()` for the elapsed/ETA line (`:46-48`) |
| `HintRow.kt` | `RemoteKeys` TV-remote hints (`:54-55`), `RemoteKeys` lives in `layout/Tv.kt:84` with Android `KeyEvent` code |
| `Chips.kt`, `Rows.kt`, `RowActions.kt`, `GameName.kt` | none: they read `LocalScreenLayout` (already shared) only |
| `FocusSafeFrame.kt` | the whole file is an Android `FrameLayout` |

`nativeKeyEvent` is read in 15 launcher files (21 uses), so every screen move hits the same problem as `JoeyDialog`.

**3. Back handling.** 19 call sites in 15 files use `androidx.activity.compose.BackHandler` directly: `LauncherActivity.kt:491, 551, 556`, `screens/CheatsScreen.kt:96`, `screens/RaTab.kt:286`, `screens/FzImportScreen.kt:87, 89`, `screens/NetplayScreens.kt:163`, `screens/SettingsScreen.kt:118`, `screens/GameSettingsScreen.kt:68`, `screens/SavesScreen.kt:143`, `screens/ControlsScreen.kt:144`, `screens/DataFolderStep.kt:95`, `screens/AchievementsScreen.kt:197`, `screens/SearchScreen.kt:84`, `screens/ImportScreen.kt:86, 89`, `screens/ScreenshotsScreen.kt:109`, `screens/FirstRunScreen.kt:96`. The shared expect `PlatformBackHandler` exists (`shared/src/commonMain/.../components/PlatformUi.kt:24`), its Android actual is `BackHandler` (`shared/src/androidMain/.../PlatformUiAndroid.kt:30-31`) and its JVM actual does nothing (`shared/src/jvmMain/.../PlatformUiJvm.kt:29-31`). Inside a popup, B goes to `DialogBackRegistry` first (`shared/.../components/Focus.kt:235-243`) and on a page to `TypingBackHandler` (`Focus.kt:292-293`). On Android a pad's B reaches these handlers because `Controls.translate` turns `BUTTON_B` into `KEYCODE_BACK` (`controls/Controls.kt:59-64`) in the activity's `KeyNormaliser` (`LauncherActivity.kt:95-104`); popup windows get raw pad codes first and normalise them themselves (`JoeyDialog.kt:96-99`).

**4. Lifecycle and view models.** `collectAsStateWithLifecycle` is used in 15 files (`LauncherActivity.kt` and `screens/` `AchievementsScreen`, `BiosPopups`, `CollectionPopups`, `FzImportScreen`, `ImportScreen`, `LibraryScreen`, `NetplayScreens`, `ProblemPopups`, `RaTab`, `SearchScreen`, `SettingsScreen`, `SpeechModelPopup`, `TvPopups`, `VoicePopups`). The launcher also uses `LifecycleResumeEffect` (`LauncherActivity.kt:365`, `:689`), `repeatOnLifecycle(RESUMED)` (`:694-699`), `LocalLifecycleOwner` (`:442`) and `LifecycleEventEffect(ON_STOP)` (`screens/LibraryScreen.kt:550`). Four models are `AndroidViewModel`s made by `by viewModels()` (`LauncherActivity.kt:99-102`): `LibraryModel` (`LibraryModel.kt:69`, with a `SavedStateHandle` holding the library view, focused game and scroll, `:134-165`), `ImportModel` (`ImportModel.kt:61`), `FzImportModel` (`FzImportModel.kt:50`) and `UpdateModel` (`update/UpdateModel.kt:19`). On Android that saved state is what brings the grid back to its place when a game restarts the process (`MainActivity.kt:4542-4545`, `afterLauncherSaved`). `LocalContext` is read in 44 files; across `launcher/` the `context.` receiver is used for `filesDir` (40), `contentResolver` (32), `startActivity` (17), `kv` (17), `getSystemService` (9), `packageName` (8), `strText` (7), `assets` (6), `cacheDir` (5) and others. `rememberWords()` is Android-only (`text/Words.kt:21-26`).

**5. Window token, key sender, touch mode.** The expects exist (`PlatformUi.kt:12`, `:16`, `:20`) with real Android actuals (`PlatformUiAndroid.kt:9`, `:12-21`, `:23-26`) and JVM placeholders: one fallback token for every composition (`PlatformUiJvm.kt:15`), a key sender and a touch-mode exit that do nothing (`:23`, `:26`).

**6. Text entry.** `ControllerTextField` (shared, `shared/.../components/ControllerTextField.kt`) types through the system IME: `keyboard?.show()` after the window has focus (`:134-143`), `hide()` when typing stops (`:117-122`), B taken before the IME sees it (`onInterceptKeyBeforeSoftKeyboard`, `:192-200`), `KeyboardOptions` for password and GameShark-code fields (`:164-173`). `JoeyDialog` (`:415`) and `RaTab.kt:175`, `:273` place popups by `WindowInsets.isImeVisible`. A KMS handheld has no IME (port design §4.4 "Text entry", `docs/linux-port-design.md:579`). The call sites: search (`screens/SearchScreen.kt:89`), settings search (`screens/SettingsSearchPopup.kt:78`), RetroAchievements sign-in (`screens/RaTab.kt:204, 208, 301, 305`), cheat name and code (`screens/CheatsScreen.kt:412, 415`), collection name (`screens/CollectionPopups.kt:206`), controller profile and macro names (`screens/ControlsExtrasPopups.kt:381, 484`), picture preset name (`screens/PicturePopups.kt:704`), netplay name and host search (`screens/NetplayScreens.kt:333, 424`). Netplay room codes already use an in-app key grid, not the IME (`JoinByCodePopup`, `screens/NetplayScreens.kt:556-615`).

**7. Pickers.** Every folder and file choice opens Android's DocumentsUI through activity-result contracts (port design seam 6, `docs/linux-port-design.md:520`):

| Contract | Call site | Picks |
|---|---|---|
| `OpenDocumentTree` | `screens/FirstRunScreen.kt:72` | ROMs folder (first run), opened at `RomFolders.initialPickerUri` (`storage/RomFolders.kt:34-35`: the N64 folder in a volume's `ROMs`) |
| `OpenDocumentTree` | `screens/LibraryTab.kt:160` | Settings › Library › Add folder |
| `OpenDocumentTree` | `screens/DataFolderStep.kt:82` | data folder (first run), then `DataFolderMove` (write grant, `storage/DataFolderMove.kt:106`) |
| `OpenDocumentTree` | `screens/SavesTab.kt:140` | data folder (Settings › Saves) |
| `OpenDocumentTree` | `screens/ImportScreen.kt:79` | RetroArch folder, opened at `ImportModel.pickerUri()` |
| `OpenDocumentTree` | `screens/FzImportScreen.kt:83` | M64Plus FZ folder, opened at `FzImportModel.pickerUri()` |
| `OpenDocumentTree` | `screens/BiosPopups.kt:35` | folder holding the 64DD IPL |
| `OpenDocumentTree` | `screens/TransferPakPopups.kt:252` | Game Boy games folder |
| `OpenDocumentTree` | `screens/VideoTab.kt:248` | texture pack folder |
| `OpenDocumentTree` | `screens/SlangPopups.kt:127` | RetroArch shader folder |
| `OpenDocumentTree` | `screens/RaOverlayPopups.kt:143` | RetroArch overlay folder |
| `OpenDocument` | `screens/GamePopups.kt:347` | own box art (`image/*`) |
| `OpenDocument` | `screens/TransferPakPopups.kt:334` | one Game Boy game or save |
| `OpenDocument` | `screens/SavesTab.kt:132` | backup zip to restore |
| `OpenDocument` | `screens/VideoTab.kt:235` | GPU driver zip (hidden on Linux, D6) |
| `OpenDocument` | `screens/VideoTab.kt:254` | one texture pack file (.zip, .7z, .hts, .htc) |
| `OpenDocument` | `screens/PicturePopups.kt:721` | sides image |
| `OpenDocument` | `screens/RaTab.kt:666` | own unlock sound |
| `CreateDocument("application/zip")` | `screens/SavesTab.kt:116` | full backup, named `AppBackup.fileName()` |

Two more `OpenDocumentTree` uses are in the debug-only `app/src/debug/.../launcher/check/LauncherCheckActivity.kt:144, 157`, and the game screen asks for a ROM's folder with a raw `ACTION_OPEN_DOCUMENT_TREE` intent (`MainActivity.kt:5512`). The initial location is converted by `pickerStart` (`screens/PickerStart.kt:7-13`).

## Goal

The shared screens that items 7, 8 and 10 move run on both platforms on one foundation: popups, Back, lifecycle, view models, text entry and folder/file picking behave on Linux as they do on Android, in one Compose scene with no windows and no IME, while Android keeps today's behaviour exactly, including the focus, popup and key behaviour PR 1 could not verify, now checked on Android hardware.

## Shared core and platform layers

This item is mostly shared core by construction: the popup host and its rules, every component, the back dispatcher, the screen host, the services bundle, the on-screen keyboard and the folder and file browser are written once in `shared/src/jvmCommonMain` and run on both platforms. The platform layers hold only what touches an OS API: Android's windows (`Dialog`, `Window` flags, blur, system bars), its activity lifecycle and back dispatch, its system keyboard and DocumentsUI pickers, and the view-tree focus guard; on Linux the scene layer that stands in for a window, the shell-driven lifecycle owner and the mount table that lists storage roots. Where Android keeps its own mechanism (system keyboard, DocumentsUI, `BackHandler`) it is because that mechanism is the operating system's, not Joey64 code, so no Joey64 logic is written twice.

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| Popup host (`JoeyDialog`, `PopupHost`, `PopupFrame`, `PopupCard`, their key and focus rules) | `jcm/launcher/components/JoeyDialog.kt` with the `PopupWindow` expect | `am/launcher/components/PopupWindowAndroid.kt` (`Dialog` plus today's `PopupWindowSetup`) | `jm/launcher/components/PopupWindowJvm.kt` (a CMP `Dialog` layer) | Android popups are OS windows with flags, blur, system bars and an exit hold; Linux has one scene |
| Other components (`JoeyPage`, `Chips`, `Rows`, `RowActions`, `HintRow`, `GameName`, `ListPanel`, `ProgressLine`, `JoeyToast`), `RemoteKeys`, TV safe area | `jcm/launcher/components/`, `jcm/launcher/layout/` | none | none | nothing platform-specific once keys, clock and images go through the seams below |
| Key reads in popups and lists | item 5's `PadKeyEvent`, `padEvent()` expect, `PadKey.isGamepadButton` | `padEvent()` reads `nativeKeyEvent` | `padEvent()` reads the event the shell attaches | where the native event lives |
| Focus crash guard | the guard in `ScreenHost` | `FocusSafeFrame` (a `FrameLayout`) stays the root | none beyond the shared guard | the crash path is Android's view tree re-entering Compose focus |
| Back | `jcm/launcher/host/BackDispatcher.kt`, `PlatformBackHandler` expect | `BackHandler` (androidx) | JVM actual registering with `BackDispatcher` | Android's activity owns back dispatch |
| Lifecycle and view models | multiplatform lifecycle artifacts, `ScreenHost`, `joeyViewModel` | the activity's lifecycle and `by viewModels { factory }` | `jm/launcher/host/ShellLifecycleOwner.kt`, `ScreenHost`'s `ViewModelStore`, saved state through item 3's launch-state file | activity lifecycle and process-restart saved state are OS services |
| Services bundle | `jcm/launcher/host/JoeyPlatform.kt` | `AndroidJoeyPlatform(context)` in `:app` | built by `:linuxApp` from item 4's actuals | `Context` and its system services |
| TV and touch flags | `UiTraits`, folded into item 8's `PlatformCaps` | `Tv.isTv`, `Tv.hasTouch` | item 5's device list, item 13's display | OS feature checks |
| Window token, key sender, touch mode, clock, popup drawn | expects in `jcm` (`PlatformUi.kt`, `Clocks.kt`, `PopupDrawnEffect`) | today's View-based actuals, `SystemClock`, `ViewTreeObserver` | scene-based actuals, `System.nanoTime`, `withFrameNanos` | Android views versus one Compose scene |
| Words | `rememberWords` expect in `jcm/launcher/text/` | Android resources | `ResJvm` | the resource systems differ |
| Text entry | `TextEntry` seam, `OnScreenKeyboard.kt`, keyboard layouts | `SystemTextEntry` over the system keyboard | the shared keyboard, provided by `ScreenHost` | the system keyboard is the OS input method (the user's own keyboard and languages; open questions 2 and 3, decided) |
| Pickers | `Pickers.kt` expects, `PickedRef`, `FileFilter`, `PickerHost` | activity-result contracts over DocumentsUI | `PickerHost` opening the shared browser | Android storage access goes through DocumentsUI and its grants |
| Folder and file browser | `jcm/launcher/files/FileBrowser.kt`, `BrowserModel.kt`, `FolderLister` | none (DocumentsUI) | `java.nio` `FolderLister`, `jm/launcher/files/StorageRoots.kt` | roots come from `/proc/self/mounts` |

Shared-core share (an estimate from this design's file list): about 2,700 lines moved into shared code (the `components/` files except `FocusSafeFrame`, 2,641 lines, plus `RemoteKeys` and the TV safe area from `layout/Tv.kt`) and about 1,800 new shared lines (`ScreenHost`, `BackDispatcher`, `JoeyPlatform`, keyboard, browser), against about 400 lines in the Android layer (popup window setup moved verbatim, picker and text-entry actuals, `AndroidJoeyPlatform`) and about 600 in the Linux layer (popup layer, lifecycle owner, storage roots, JVM actuals). Roughly four fifths shared.

## Scope

- Move `JoeyDialog.kt` (with `PopupHost`, `PopupHostWindow`, `PopupFrame`, `PopupCard` and the popup text helpers) and the other `components/` files to `shared/src/jvmCommonMain`, with platform pieces behind expect/actuals.
- A JVM popup host on Compose scene layers, and its key, focus and back rules.
- A shared back dispatcher for the JVM, and in-place conversion of the 19 `BackHandler` call sites to `PlatformBackHandler`.
- The lifecycle seam: the multiplatform lifecycle and view-model artifacts in `jvmCommonMain`, a shell-driven lifecycle owner on Linux, a `ScreenHost` root composable, the `JoeyPlatform` services bundle that replaces `LocalContext` and `getApplication()`, and the four models' base class change.
- Real JVM actuals for the window token, key sender and touch-mode exit; new expects for pad key events, popup focus, popup drawn, elapsed time and `rememberWords`.
- The in-app on-screen keyboard (shared), its JVM text-entry actual, and the Android actual that keeps the system IME.
- The `Pickers` seam, its Android actuals over today's contracts, in-place conversion of the 19 call sites in the table, and the shared folder/file browser used on Linux.

## Not in scope

- The SDL2/KMS shell, the Compose scene, frame clock and `Dispatchers.Main`: item 1. This item needs item 1's scene to support layers (Risks).
- Pad and keyboard event translation, `KeyNormaliser`, `Controls`/`ControlBus`, `InputTrace`, `TriggerKeys`, `LidTouch`, touch as pointer: item 5. This item states what it needs from them.
- Storage, the picked-folder handle and its grant, app directories, `KeyValueStore` and DataStore actuals, the image codec, clipboard/share/URL actuals: item 4. The browser returns a path; item 4 opens it.
- Moving screens and models: items 7 (library, first run, popups), 8 (Settings, Controls), 10 (in game). This item moves only `components/` and converts call sites in place.
- The game screen's own popup host (`GameOverlay`) and the folder ask in `MainActivity.kt:5512`: items 10 and 9.
- TV detection on Linux (docked HDMI): item 13. This item only carries the flag.
- Chinese character input: not in the first release (open question 2, decided by Kristopher on 2026-12-21: Latin letters, digits and symbols only).

## Proposed design

Paths: `jcm/` is `shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/`, `am/` is `shared/src/androidMain/kotlin/com/joeysretro/joey64/`, `jm/` is `shared/src/jvmMain/kotlin/com/joeysretro/joey64/`. Package names do not change (port design §4.2), so every move is a file move.

### 1. Where the code goes

| From `app/.../launcher/` | To | Platform parts |
|---|---|---|
| `components/JoeyDialog.kt` | `jcm/launcher/components/JoeyDialog.kt` | `PopupWindow` expect (§2) |
| `components/JoeyPage.kt`, `Chips.kt`, `Rows.kt`, `RowActions.kt`, `HintRow.kt`, `GameName.kt`, `ListPanel.kt`, `ProgressLine.kt`, `JoeyToast.kt` | `jcm/launcher/components/` | `padEvent()` in `ListPanel`; `elapsedRealtimeMs()` in `ProgressLine`; `rememberBadge` over item 4's image codec with a size-bounded map of 300 entries in place of `LruCache` |
| `layout/Tv.kt` `RemoteKeys` (state, `hints`, `OkHold.step`, `:84-172`), `SAFE_SIDES`/`SAFE_ENDS` (`:56-57`) and `TvSafeArea` (`:72-77`, which reads `UiTraits` in place of `Tv.isTv`) | `jcm/launcher/layout/RemoteKeys.kt`, `TvLayout.kt` | `synth`/`fromPad`/`isOk`/`note` take `PadKeyEvent`; the `Tv` object's `Context` checks (`isTv`, `hasTouch`, `controllerConnected`) stay in `:app` and feed `UiTraits` (§2.8) |
| `text/Words.kt` `rememberWords`, `ContextWords` | expect in `jcm/launcher/text/`, actual `am/` (today's code) and `jm/` (over `ResJvm`) | |
| `components/FocusSafeFrame.kt` | stays in `:app` | Android root only (§2.7) |
| new | `jcm/launcher/host/ScreenHost.kt`, `BackDispatcher.kt`, `JoeyPlatform.kt`, `jcm/launcher/keyboard/`, `jcm/launcher/files/` | §3-§7 |

### 2. The popup host on Compose layers

**2.1 Shape.** `JoeyDialog`, `PopupSpec`, `PopupEntry`, `PopupHost`, `LocalPopupHost`, `PopupFrame` and `PopupCard` keep their code and rules. The two places that open an Android `Dialog` (`JoeyDialog.kt:170-185`, `:235-248`) call one new expect instead:

```kotlin
// jcm/launcher/components/PopupWindow.kt
@Composable expect fun PopupWindow(
    onDismissRequest: () -> Unit,   // Back with nothing else taking it: the top entry's requestClose()
    blur: Boolean,                  // false for side panels and bare popups, as PopupWindowSetup(blur = ...)
    content: @Composable () -> Unit,
)
```

**2.2 Android actual** (`am/launcher/components/PopupWindowAndroid.kt`): today's `Dialog(onDismissRequest, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnBackPress = true, dismissOnClickOutside = false))` followed by today's `PopupWindowSetup(blur)`, moved verbatim with its window callbacks, flags, blur, bar hiding, popup-window count and keyboard-mode request. Nothing an Android user sees or does changes; that is the Android device check list's job to prove.

**2.3 JVM actual** (`jm/launcher/components/PopupWindowJvm.kt`): Compose Multiplatform's common `Dialog` with `DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true, dismissOnClickOutside = false, scrimColor = Color.Transparent)`. In a Compose Multiplatform scene a `Dialog` is a layer of the same scene, drawn above the layers under it, with its own focus owner, and key events go to the top layer (inferred from CMP 1.8's scene-layer design; item 1's prototype confirms it in the hand-hosted scene before this item starts, see Risks). Inside the layer the actual provides:
- a new `LocalWindowToken` object per layer, so `PressedFocus` bookkeeping is per layer as it is per window on Android (`PlatformUiJvm.kt:15` already reads that local);
- a new `BackDispatcher` (§3) whose fallback is `onDismissRequest`;
- `PressedFocus.popupWindows++` on enter and `--` on dispose, and `InputMode.Keyboard` on open, as `PopupWindowSetup` does (`JoeyDialog.kt:295-299`);
- no window dim (JoeyDialog draws its own scrim, as on Android, `:269`);
- no blur: dim only, which is what Android shows where cross-window blur is off (`:271`; open question 4, decided);
- no exit hold. Android holds a closing window for 80 ms because the window under it draws its next screen a frame or two late (`res/anim/popup_hold.xml`); in one scene the layer under is recomposed in the same frame the popup leaves, so the bare-screen frames the hold covers cannot happen. The swap rule (F2) is unchanged: a card that takes another's place is the same `PopupHost` layer.

**2.4 Keys.** The key reads in `PopupCard` (`JoeyDialog.kt:468-548`) and in `ListPanel` change from `android.view.KeyEvent` fields to a shared struct, one for one:

```kotlin
// jcm/platform/PadKeyRead.kt; PadKeyEvent is item 5's (shared/src/commonMain/.../platform/InputEvents.kt)
expect fun androidx.compose.ui.input.key.KeyEvent.padEvent(): PadKeyEvent
fun PadKey.isGamepadButton(code: Int): Boolean   // Android's KeyEvent.isGamepadButton ranges, pinned by PadKeysTest
```

This item uses item 5's `PadKeyEvent` (`code`, `down`, `repeatCount`, `downTime`, `canceled`, `fromPad`, `scanCode`) rather than defining a second struct of its own, so one key event type serves the input translator and the popups on both platforms. The Android actual reads `nativeKeyEvent` exactly as today. The JVM actual reads the native event item 5's shell attaches to each Compose key event (item 5 builds a `PadKeyEvent` per SDL/evdev event, with Android's codes per `shared/src/commonMain/.../platform/PadKeys.kt`, and `downTime` equal for a press and its release). `DPAD_MOVES` (`:578-579`) becomes a set of `PadKey` codes. The confirm that `PopupCard` re-sends (`:497-500`, `:477-482`) goes through `rememberKeySender()` (§5) with `PadKey.DPAD_CENTER`, posted after the current dispatch as `view.post` does. `InputTrace.key(native, "card")` (`:473`) becomes a call to `PopupKeyTrace.hook`, a function the shell installs (Android: `InputTrace.key`; Linux: item 5's trace).

**2.5 Raw codes in popups.** On Android a popup window receives raw pad codes and normalises them itself, while the activity's `KeyNormaliser` translates A/Select to DPAD_CENTER and B to BACK only for the main window. In one scene the shell must keep that split: `ScreenHost.dispatchKey` (§4.3) sends raw pad codes to the scene while `PressedFocus.popupWindows > 0`, and passes keys through item 5's `KeyNormaliser` otherwise. Back (Escape, or a pad key item 5 maps to `PadKey.BACK`) in a popup layer goes to that layer's `BackDispatcher`, whose fallback is `requestClose()`, as Android's Dialog turns Back into `onDismissRequest`.

**2.6 Focus on open.** `PopupCard` waits for the window's focus before entering the card (`:566-575`) and `ControllerTextField` waits for it before typing (`:139`). Both read a new expect `rememberPopupFocused(): Boolean`: Android returns `LocalWindowInfo.current.isWindowFocused` (unchanged); JVM returns true when this layer is the top layer of the scene and the scene has focus (the shell reports focus loss on suspend, item 13).

**2.7 The focus crash guard.** `FocusSafeFrame` exists because Android's view tree re-enters Compose focus after a node leaves (`FocusSafeFrame.kt:12-17`). There is no view tree on Linux; the only path that re-enters the scene's focus from outside is the shell's own "request focus on the root" after a layer closes or after resume. `ScreenHost` wraps that call in the same guard (catch `IllegalStateException` whose message holds "FocusRequester is not initialized", log `Joey64Focus`, refuse), so the Linux root behaves as `FocusSafeFrame` does. `FocusSafeFrame` stays the Android root.

**2.8 TV and touch flags.** `Tv.isTv(view.context)` and `Tv.hasTouch(ctx)` in the popup code become reads of `LocalUiTraits.current` (`isTv`, `hasTouch`), a `UiTraits` value `ScreenHost` provides. Android fills it from `Tv.isTv` and `Tv.hasTouch` (unchanged, `layout/Tv.kt:35-37`, `:49`); Linux fills `hasTouch` from item 5's device list (ARC-D true, ARC-S false) and `isTv` from item 13's docked-display signal, false until item 13 lands. Everything TV-only (`RemoteKeys`, the OK-hold, the TV safe area) therefore stays off on a Linux handheld. When item 8 lands, `UiTraits` is folded into its `PlatformCaps` record (`isTv` and `hasTouch` become its `tv` and `touchscreen`, and `ScreenHost` provides `LocalPlatformCaps` in place of `LocalUiTraits`), so one capability record, built once per platform, decides TV and touch for popups, tabs and search alike instead of two records holding the same facts.

**2.9 Popup drawn.** `GamePopups.kt:170-174` lets go of the held page picture when the options window has drawn, through `ViewTreeObserver.OnDrawListener`. A new expect `PopupDrawnEffect(onDrawn: () -> Unit)` replaces it: Android keeps the listener; JVM calls `onDrawn` after the first frame that drew the layer (`withFrameNanos` twice, the first frame composes, the second has been drawn). Item 7 switches the call.

### 3. Back

**3.1 Dispatcher.** `jcm/launcher/host/BackDispatcher.kt`, a copy of Android's `OnBackPressedDispatcher` rule: handlers are kept in registration order; a Back goes to the newest enabled handler; with none enabled it goes to the dispatcher's fallback. One dispatcher belongs to the screen layer (fallback: `ScreenHost`'s `onRootBack`) and one to each popup layer (fallback: the layer's `onDismissRequest`, §2.3). `LocalBackDispatcher` names the current layer's.

**3.2 JVM actual of `PlatformBackHandler`.** Registers `onBack` with `LocalBackDispatcher.current` in a `DisposableEffect`, updates `enabled` and the lambda on every recomposition (as `BackHandler` does with `rememberUpdatedState`), and removes it on dispose. The Android actual stays `BackHandler`.

**3.3 Which key is Back.** Item 5 delivers `PadKey.BACK` for the pad's B on the screen layer (as `Controls.translate` does) and for Escape. `ScreenHost` hands a `BACK` key-up that the scene did not consume to the top layer's dispatcher, which is where Android's activity turns an unconsumed `KEYCODE_BACK` into `onBackPressed`. A text field being typed in still takes B first: `ControllerTextField`'s intercept (`:192-200`) runs before the keyboard (§6.4), and inside popups `DialogBackRegistry` still runs first through `requestClose()` (`JoeyDialog.kt:214-223`).

**3.4 Root back.** On Android the last Back on the Library's tab finishes the activity (`LauncherActivity.kt:434`, `:491`). `ScreenHost(onRootBack = ...)` takes that action from the caller; item 7 passes "leave Joey64" (Android: `finish()`; Linux: item 3's exit to the frontend).

**3.5 Call sites.** The 19 `BackHandler` calls listed in the Problem become `PlatformBackHandler` with the same arguments, in place, in this item. On Android the actual is the same `BackHandler`, so the change is a rename; the files then move without a back change in items 7 and 8. `JoeyPage.kt:4`'s unused import goes.

### 4. Lifecycle, view models and the ScreenHost

**4.1 Lifecycle library.** `jvmCommonMain` gains JetBrains' multiplatform builds of `lifecycle-runtime-compose`, `lifecycle-viewmodel-compose` and `lifecycle-viewmodel-savedstate`, at the version that matches CMP 1.8.2 (`gradle/libs.versions.toml:23`) and the Android `lifecycle-runtime-compose` 2.9.1 already used (`:15`). On Android these artifacts resolve to the same `androidx.lifecycle` classes the app uses now, with the same package names, so `collectAsStateWithLifecycle`, `LifecycleResumeEffect`, `LifecycleEventEffect`, `repeatOnLifecycle`, `ViewModel`, `viewModelScope` and `SavedStateHandle` compile unchanged in moved files and behave identically on Android. A dex inventory check (as PR 1's §6) shows the APK gains no second copy. Open question 1, decided by Kristopher on 2026-12-21.

**4.2 The Linux lifecycle owner.** `jm/launcher/host/ShellLifecycleOwner.kt`: a `LifecycleOwner` over a `LifecycleRegistry` that the shell drives, provided as `LocalLifecycleOwner` by `ScreenHost`:

| Shell event | Lifecycle | Android counterpart |
|---|---|---|
| launcher mode starts, scene built | `ON_CREATE` | `onCreate` |
| first frame presented | `ON_START`, `ON_RESUME` | `onStart`, `onResume` |
| suspend begins (item 13) | `ON_PAUSE`, `ON_STOP` | screen off: `onPause`, `onStop` |
| resume from suspend (item 13) | `ON_START`, `ON_RESUME` | `onStart`, `onResume` |
| game start hands off (item 3's re-exec) | `ON_PAUSE`, `ON_STOP`, saved state written (§4.4), `ON_DESTROY` | the game covers the launcher: `onPause`, `onStop`, `onSaveInstanceState`, later process restart |
| quit to the frontend | `ON_PAUSE`, `ON_STOP`, `ON_DESTROY` | `finish()` |

`LibraryScreen.kt:550`'s `ON_STOP` effect (a started game's tile takes its new place while hidden) and `LauncherActivity.kt:199-205` therefore run before the re-exec, as they run before the game covers the launcher on Android.

**4.3 ScreenHost.** `jcm/launcher/host/ScreenHost.kt`:

```kotlin
@Composable fun ScreenHost(
    platform: JoeyPlatform, traits: UiTraits, onRootBack: () -> Unit,
    content: @Composable () -> Unit,
)
```

It provides `LocalPlatform`, `LocalUiTraits`, the screen layer's `LocalBackDispatcher`, `LocalTextEntry` (§6), the `PickerHost` (§7) and, on the JVM, `LocalLifecycleOwner`, `LocalViewModelStoreOwner` and `LocalKeyInjector`. On the JVM it also owns `dispatchKey(event)`: the on-screen keyboard first when it is up (§6.4), then the scene, raw in popups and normalised otherwise (§2.5), then unconsumed Back to the dispatcher (§3.3). Android wraps `LauncherApp` in it inside the existing `FocusSafeFrame`/`ComposeView` (`LauncherActivity.kt:326-330`) and keeps its activity's key path; item 10 wraps the game overlay in it.

**4.4 View models.** The four models change base class from `AndroidViewModel(app)` to `ViewModel()` and take a `JoeyPlatform` in place of `Application` (`getApplication()` calls become `platform` members, item 7's work for `LibraryModel`, `ImportModel`, `FzImportModel`, `UpdateModel`). One helper creates them on both platforms:

```kotlin
@Composable inline fun <reified M : ViewModel> joeyViewModel(crossinline make: (JoeyPlatform, SavedStateHandle) -> M): M
```

Android: `LauncherActivity` keeps `by viewModels { factory }`, with a factory that reads `createSavedStateHandle()` from the creation extras, so the `SavedStateHandle` restores across a process restart exactly as now. Linux: `ScreenHost`'s `ViewModelStore` lives for the launcher process; `onCleared` runs at `ON_DESTROY`. The `SavedStateHandle` is persisted through item 3's launch-state file: at hand-off `ScreenHost` writes every registered handle's entries (String, Int, Long, Boolean, the types `LibraryModel` stores, `:134-165`) under the model's key; at the next launcher start it reads them back into the new handle and deletes them, so a game's return brings the grid back to the same view, game and scroll as Android's restart does. Anything else in a handle is not persisted and is logged.

**4.5 JoeyPlatform.** `jcm/launcher/host/JoeyPlatform.kt` names what screens and models take from `Context` today, each member an item 4 seam (or a later item's), so moved code stops seeing `Context`:

| Today | `JoeyPlatform` member | Actual owned by |
|---|---|---|
| `context.filesDir`, `cacheDir`, `noBackupFilesDir`, `getExternalFilesDirs` | `dirs: AppDirs` | item 4 |
| `context.kv(name)` | `kv(name): KeyValueStore` | PR 1 (Android), item 4 (JVM) |
| `context.assets` | `assets: BundledAssets` | PR 1, item 4 |
| `context.contentResolver` on picked folders and files | `storage` (item 4's picked-folder seam) | item 4 |
| `strText`, `getString`, `resources` | `words: Words` | §1 |
| share, open URL, clipboard via `startActivity`/system services | `share`, `urls`, `clipboard` | PR 1, item 4 |
| `context.startActivity(gameIntent)` | `games: GameStarter` | item 7 (port), items 3 and 9 (Linux) |
| `packageName`, `BuildConfig` | `build: BuildInfo` | item 4 |

`AndroidJoeyPlatform(context)` in `:app` builds it from the existing classes (`platform/AndroidSeams.kt`, `AndroidKeyValueStore`); Linux's is built by `:linuxApp` from item 4's actuals. Moved files read `LocalPlatform.current` where they read `LocalContext.current`; files that stay in `:app` are untouched.

### 5. Window token, key sender, touch mode, clock

- `rememberWindowToken()`: JVM reads `LocalWindowToken`, which `ScreenHost` sets for the screen layer and `PopupWindow` sets per popup layer (§2.3).
- `rememberKeySender()`: JVM returns a sender that posts a down and an up `PadKeyEvent` with the code to `LocalKeyInjector`, which `ScreenHost` feeds into `dispatchKey` on the next loop turn (the `view.post` of `PopupCard`, and `StepButton`'s tap).
- `rememberLeaveTouchMode()`: JVM calls `LocalInputModeManager.current.requestInputMode(InputMode.Keyboard)`, which is what leaving touch mode means in Compose; item 5's translator already switches to keyboard mode on any pad key.
- `expect fun elapsedRealtimeMs(): Long` (`jcm/platform/Clocks.kt`): Android `SystemClock.elapsedRealtime()`; JVM `System.nanoTime() / 1_000_000`. Used by `ProgressLine` and by item 7's moved callers, so a `Progress` start and its display share one clock.

### 6. The on-screen keyboard

**6.1 Seam.**

```kotlin
// jcm/launcher/keyboard/TextEntry.kt
interface TextEntry {
    val keyboardUp: State<Boolean>
    fun open(session: TextSession)
    fun close(session: TextSession)
}
class TextSession(
    val kind: Kind,                       // Text, Password, Code
    val value: () -> TextFieldValue, val onValueChange: (TextFieldValue) -> Unit,
    val onDone: () -> Unit,               // ImeAction.Done: onSubmit or stopTyping(moveOn = true), ControllerTextField:174
    val onCancel: () -> Unit,             // B: stopTyping(moveOn = false), ControllerTextField:196
    val maxLength: Int? = null,
) { enum class Kind { Text, Password, Code } }
val LocalTextEntry: ProvidableCompositionLocal<TextEntry>
```

`ControllerTextField` calls `LocalTextEntry.current.open(...)` where it calls `keyboard?.show()` today (`:141`) and `close` where it calls `hide()` (`:120`). `JoeyDialog`'s `riseWithKeyboard` (`:415`) and `RaTab.kt:175, 273` read `LocalTextEntry.current.keyboardUp` in place of `WindowInsets.isImeVisible`; the `DialogIme` bridge (`:650-654`) reads it too.

**6.2 Android actual.** `SystemTextEntry`: `open` is `LocalSoftwareKeyboardController.show()`, `close` is `hide()`, `keyboardUp` is `WindowInsets.isImeVisible`. The system keyboard stays the Android keyboard. The shared keyboard is compiled into the APK and reachable only in debug builds, through the existing `SHOW` debug receiver (`LauncherActivity.kt:288-311`) with `what=osk-on` / `osk-off`, so it can be checked on Android hardware; release builds behave as today. Android users get no setting for it (open question 3, decided by Kristopher on 2026-12-21).

**6.3 The keyboard.** `jcm/launcher/keyboard/OnScreenKeyboard.kt`, drawn by `ScreenHost` in its own topmost scene layer, docked to the bottom above the hint row, at most 45% of the screen height, in the theme's surface and chip colours with `KeyCap`-style keys (as `JoinByCodePopup`'s, `NetplayScreens.kt:606-615`). The field stays visible: a popup with `atTop`/`riseWithKeyboard` moves as it does over the system keyboard, and on a page `ScreenHost` brings the focused field into view above the keyboard (inferred match of Android's default soft-input behaviour; `AndroidManifest.xml:88` sets no `windowSoftInputMode`).

Layouts (`jcm/launcher/keyboard/KeyLayouts.kt`, plain data, tested):

| Layout | Rows | Used for |
|---|---|---|
| Letters | `q`-`p`, `a`-`l`, Shift `z`-`m` Backspace, then `?123` Space `.` Done | Text, Password |
| Symbols | `1`-`0`, `@ # $ % & * - + ( )`, `! " ' : ; / ? _ ,` Backspace, then `ABC` Space `.` Done | Text, Password (e-mail-style RetroAchievements names, cheat names) |
| Code | `0`-`9`, `A`-`F`, Space, New line, Backspace, Done | Code (GameShark: `8018ED10 0001`; `ControllerTextField` keeps upper case, `:165-169`) |

Shift applies to one letter, a second Shift locks it, as phone keyboards do. Key labels that are words (Space, Done, New line) come from `strings.xml`; new strings fall back to English until translated, as the port design's language row says (`docs/linux-port-design.md` §3.2).

**6.4 Pad and touch.** While the keyboard is up `ScreenHost.dispatchKey` gives it every key before the scene, which is the system IME's place in Android's order: B is offered to the field's intercept first, exactly as `onInterceptKeyBeforeSoftKeyboard` (`ControllerTextField.kt:192-200`) sees it before the IME, so B stops typing and its key-up is eaten.

| Input | Action |
|---|---|
| D-pad, left stick | move the key highlight; left/right wrap within a row; held keys repeat at item 5's UI repeat rate |
| A | type the highlighted key |
| X | backspace (as Join by code's X Delete, `NetplayScreens.kt:571`) |
| Y | space |
| L1 / R1 | cursor left / right |
| L2 | next layout (Letters, Symbols) |
| Select | Shift |
| Start | Done (`onDone`); in a Code field, a new line, with Done on its key |
| B | `onCancel` (stop typing, keyboard closes) |
| Up on the top row | `onCancel`, focus stays on the box (as `ControllerTextField.kt:205`) |
| a tap on a key (ARC-D) | type it; a tap outside the keyboard is the scene's |
| a hardware keyboard's printable key | typed into the session; Enter is Done, Escape is B |

The hint row shows the keyboard's hints while it is up (A Type, X Delete, Y Space, Start Done, B Close), reusing `hint_type`, `hint_delete` and the other existing hint strings.

**6.5 Passwords.** The field keeps its masking (`PasswordVisualTransformation`, `ControllerTextField.kt:164`) and its eye toggle (`:227-235`). For a `Password` session the keyboard never shows the typed character anywhere (no key pop-up, no echo line), and `TextSession` values are not logged.

**6.6 Room codes.** `JoinByCodePopup` keeps its own key grid on both platforms (it never used the IME), so netplay codes need nothing from this keyboard.

### 7. Pickers and the folder and file browser

**7.1 Seam.** Activity-result launchers must be registered during composition, so the seam is three expect composables (`jcm/launcher/files/Pickers.kt`):

```kotlin
data class PickedRef(val value: String, val name: String)   // Android: the URI string; Linux: the absolute path
data class FileFilter(val mimes: List<String>, val extensions: Set<String>)
interface PickLauncher { fun launch(start: String?) }       // start: a stored ref, as pickerStart takes today
@Composable expect fun rememberFolderPicker(needWrite: Boolean, onResult: (PickedRef?) -> Unit): PickLauncher
@Composable expect fun rememberFilePicker(filter: FileFilter, onResult: (PickedRef?) -> Unit): PickLauncher
@Composable expect fun rememberSaveFilePicker(mime: String, suggestedName: () -> String, onResult: (PickedRef?) -> Unit): PickLauncher
```

The Android actuals are today's contracts: `OpenDocumentTree` with `pickerStart(start)` (`PickerStart.kt:7-13`), `OpenDocument` with `filter.mimes`, `CreateDocument(mime)` with `suggestedName()`. The callbacks get `PickedRef(uri.toString(), "")` and the call site turns it back into the `Uri` it uses today, so every Android call site behaves as now. `needWrite` changes nothing on Android: grants stay with each call site's existing `RomFolders.keep(..., write)` call.

**7.2 Call-site conversion.** The 19 call sites in the Problem's table switch to the seam in place, in this item, with their filters written out (`GamePopups.kt:365`: `image/*` and `.png .jpg .jpeg .webp .bmp`; `SavesTab.kt:192`: `application/zip, application/octet-stream` and `.zip`; `VideoTab.kt:254`: today's mime list and `.zip .7z .hts .htc`; `RaTab.kt:666`: today's list and `.ogg .mp3 .wav .flac`; `TransferPakPopups.kt:334`: today's list and `.gb .gbc .sav .srm .zip`). `needWrite` is true for the two data-folder pickers (`DataFolderStep.kt:82`, `SavesTab.kt:140`) and the Game Boy folder (`TransferPakPopups.kt:252`, where saves are written back), false elsewhere. The debug `LauncherCheckActivity` and `MainActivity.kt:5512` are not converted (Android-only tools; item 9 owns the game screen's ask).

**7.3 JVM actuals.** Each `launch` asks the `PickerHost` (provided by `ScreenHost`) to open the browser; the result arrives through the same callback, `null` on B at the top. The browser is a full-screen `JoeyDialog` (`fullScreen = true`), so it is its own layer with its own card host, contains focus, and B steps out of it like any page.

**7.4 Roots** (`jm/launcher/files/StorageRoots.kt`), shown when the browser opens with no start, and as the top level above any folder:
- every mount in `/proc/self/mounts` whose mount point is under `/media`, `/mnt`, `/run/media` or `/storage`, whose filesystem is `vfat`, `exfat`, `ext4`, `f2fs`, `btrfs`, `ntfs3` or `fuseblk`, and which is a directory the process can read;
- the folders named in `JOEY64_ROOTS` (colon-separated), a generic hint a firmware package may set (item 15);
- the data folder (item 4) and `$HOME` when it exists and is readable.

A root is named by its filesystem label (the `/dev/disk/by-label` link to its device) when there is one, else its last path segment. The start folder without a stored start follows Android's rule: `RomFolderRules.startFolder` (shared) over each root's `ROMs` folder, so first run opens at the N64 folder in `ROMs` as `RomFolders.initialPickerUri` does (`RomFolders.kt:34-35`).

**7.5 The browser screen** (`jcm/launcher/files/FileBrowser.kt`, model `BrowserModel.kt` over a `FolderLister` interface; the JVM lister uses `java.nio.file`):
- title: what is being picked, from the call site (the strings the screens already show around the pick); a breadcrumb line (`SD card › ROMs › n64`, the style `FolderLook.place` uses, `LibraryModel.kt:57`);
- folder mode: first row "Use this folder"; then `..`, then folders A to Z (case-insensitive, dot-folders hidden), then the folder's files dimmed and not focusable, so the user sees what the folder holds;
- file mode: folders, then only files whose extension is in the filter; A on a file picks it;
- save mode: folders, then a name row (`ControllerTextField`, prefilled with `suggestedName()`, typed with §6's keyboard) and "Save here"; an existing name asks before replacing;
- writable state: a folder the process cannot write (`Files.isWritable` false, or its mount is `ro`) carries a "Read only" `RowTag`; with `needWrite`, "Use this folder" is disabled there with a `PopupWarnNote` saying why, and a probe file is created and deleted before a writable answer is trusted (exFAT on a card can refuse what `isWritable` allows);
- unreadable folders are shown dimmed;
- keys: A open or pick, B up one level (out at the top level), L2/R2 a page (`ListPager`), Start "Use this folder" in folder mode; touch taps rows; hints in the hint row;
- listing runs on `Dispatchers.IO` and is cancelled when the user moves on; a slow card shows "Looking…" (the existing string) after 300 ms;
- the result is the absolute path, normalised, and the display name for the call site.

**7.6 Share as save.** On Linux a "share" saves a copy to a chosen folder (port design §3.2, screenshots and reports rows). Item 4's Linux `ShareService` actual calls `PickerHost.saveCopy(file, suggestedName)`, which opens the browser in save mode and copies the file there.

### 8. Order of work inside the item

One PR, in commits that each build and pass the gates: (1) `padEvent()` over item 5's `PadKeyEvent`, clock, `rememberWords`, `UiTraits`, the real JVM `PlatformUi` actuals; (2) `BackDispatcher` and the 19 `BackHandler` renames; (3) the lifecycle artifacts and `ScreenHost` with `JoeyPlatform`; (4) `PopupWindow` and the `components/` move; (5) `TextEntry` and the keyboard; (6) `Pickers`, the 19 call sites and the browser. Commits 2, 4 and 6 change Android code and carry their part of the Android check list.

## Dependencies

- PR 1 (`refactor/shared-architecture` at 73097018): `PlatformUi` expects, `Focus.kt`, `ControllerTextField`, the resource ids, `KeyValueStore`.
- Item 1: the Compose scene with layers, `Dispatchers.Main`, frame clock, scene focus; the prototype must show a CMP `Dialog` layer receiving keys and focus in the hand-hosted scene.
- Item 4: `AppDirs`, `KeyValueStore` JVM actual, the picked-folder seam that opens a `PickedRef`, image codec (badges), share/clipboard/URL actuals, the data folder location.
- Item 5: `PadKeyEvent` per event with Android codes, `KeyNormaliser` and `Controls`/`ControlBus` in shared, B and Escape as `PadKey.BACK`, UI key repeat, touch device presence, the input trace hook.
- Item 3: the launch-state file that carries `SavedStateHandle` across the re-exec, and exit to the frontend.
- Item 13 (later): suspend events for the lifecycle owner; docked display for `isTv`.
- thimsy-os facts for device checks: ARC-D has a Goodix touchscreen and 2 GB (`linux/board/rk3566/devices/anbernic-rg-arc-d.json:12, 23-26`); ARC-S has no touchscreen and 1 GB (`anbernic-rg-arc-s.json:12, 23-24`); both 480x640 panels rotated 90 degrees (`anbernic-rg-arc-d.json:14-16`).

## Risks

- **Scene layers in a hand-hosted scene.** If item 1 finds that CMP's `Dialog` layers do not get keys or focus in the shell's scene, the JVM `PopupWindow` falls back to drawing each popup in an overlay slot at `ScreenHost`'s root (one `Box` above the content), with focus containment from `PopupCard`'s existing `onExit = cancelFocusChange()` (`JoeyDialog.kt:453-465`) and key routing by `ScreenHost`. Chameleon found the in-composition overlay a dead end on Android (`JoeyDialog.kt:75-77`) because of Android windows; the fallback is JVM-only and keeps Android on windows.
- **Android churn.** Moving `JoeyDialog` and converting 19 back and 19 picker call sites touches the code PR 1 refused to move unverified. Every Android change is a rename or a verbatim move behind an Android actual, CI runs on every commit, and the Android check list below is run on hardware when a device is at hand (plan open question 5: CI is the merge bar).
- **Raw versus normalised keys.** If `ScreenHost` normalises keys in a popup (or fails to in a page), A, B and Start act twice or not at all. Host tests pin the split.
- **Multiplatform lifecycle versions.** A JetBrains lifecycle build that does not match the Android 2.9.1 line could change the Android dependency tree; the dex inventory check catches a duplicate, and the version is pinned in the catalog.
- **Keyboard size at 640x480.** Four rows of keys at a readable size leave about half the screen; popups with `riseWithKeyboard` already handle this on phones in landscape. Checked on the ARC.
- **The browser on removable media.** A card pulled while browsing, or an exFAT folder with thousands of files: listing is cancellable, errors show as an unreadable folder, and large folders page.

## Testing

### Host

- `shared/src/jvmTest/.../launcher/host/BackDispatcherTest.kt`: newest enabled handler wins; disabled handlers are skipped; fallback runs with none; removal on dispose; one dispatcher per layer and the top layer first.
- `.../launcher/host/ShellLifecycleOwnerTest.kt`: the event table in §4.2, in order, including hand-off and suspend.
- `.../launcher/host/SavedStatePersistTest.kt`: a handle with `LibraryModel`'s keys written at hand-off and read back at start; unsupported types logged and skipped; entries deleted after reading.
- `.../launcher/host/ScreenHostKeysTest.kt` (a headless Compose scene with `runComposeUiTest` on the JVM): raw codes reach a popup and normalised codes reach a page; an unconsumed Back reaches the dispatcher; the keyboard sees keys first and B reaches the field's intercept before it.
- `.../launcher/components/JoeyDialogTest.kt` (headless scene): A confirms only on a release whose press it saw; B closes; a must-answer popup ignores B; Up on the first row of a `wrap` popup reaches the last; Start runs `onOptions`; Select+Start chord ordering; a swap keeps one layer; focus lands on the `initialFocus` row and returns to the pressed row after close.
- `.../launcher/keyboard/KeyLayoutsTest.kt` and `OnScreenKeyboardTest.kt`: every layout's rows and keys; Shift once and locked; Code layout upper case and new line; X deletes at the cursor; `maxLength` respected; a Password session records no typed text.
- `.../launcher/files/BrowserModelTest.kt` over a temp directory tree: sorting, dot-folders hidden, filters by extension (case-insensitive), read-only tagging, the write probe, up at the top level, save-mode replace prompt.
- `.../launcher/files/StorageRootsTest.kt`: parsing fixture `/proc/self/mounts` text (a card at `/media/sd`, an `ro` mount, `tmpfs` ignored), `JOEY64_ROOTS`, labels, and `RomFolderRules.startFolder` over roots.
- `app/src/test/.../platform/PadKeysTest.kt` (existing): extended to pin `PadKey.isGamepadButton` against `KeyEvent.isGamepadButton`.
- `ComposeResourcesParityTest` (existing) covers the new keyboard and browser strings.

### Device

On the RG ARC-D and ARC-S with thimsy-os, using a build of item 7's library (or a test screen when item 7 is not yet merged):

1. A card popup over the library opens with focus on its marked row; A, B, Start and Up/Down wrap behave as on Android; a swap (Options to Details) shows no bare frame.
2. A popup over a full-screen page (a page's own layer) closes back to the page's row.
3. B on a page goes back one level; B on the Library tab leaves Joey64 to the frontend.
4. Start a game and come back: the grid is on the same view, game and scroll.
5. Suspend and resume from the library: lists keep collecting; no duplicate update checks.
6. Search: A on the field opens the keyboard; type, delete, space, Done; B closes the keyboard with one press; the result list follows the text.
7. RetroAchievements sign-in (ARC-D, Wi-Fi): the password is masked, the eye shows it, the keyboard shows no typed character.
8. Add a cheat code with the Code layout: upper-case hex and a new line.
9. ARC-D: type by touch; ARC-S: everything above with the pad only.
10. First run: the browser opens at the card's `ROMs/n64` (or `ROMs`), picks the folder, and the game count appears.
11. Data folder: a read-only folder cannot be used; the card's root can.
12. Own box art: the file browser shows only images and picks one.
13. Full backup: save mode with the suggested name on the card; restore lists it.
14. Pull the card while the browser lists it: the browser shows it unreadable and does not hang.

Android device checks (an Android handheld with a pad and touch, for example the AYN Thor named throughout `CLAUDE.md`, and an Android TV device), to run when a device is at hand; CI is what gates the merge (plan open question 5):

1. Every popup kind (card, swap, full-screen, side panel, bare editor) opens, draws, dims, blurs where it did, and closes with the 80 ms hold as before.
2. A, Select, B, Start, Select+Start, L1/R1, X/Y in popups act as before; a release left over from the opening key does nothing.
3. Focus on open lands on the marked row, not the first; focus returns to the pressed row after close.
4. Back (system and pad B) on every page converted in §3.5 does what it did.
5. Analog-only triggers still press L2/R2 in popups; lid touch filtering still works.
6. TV: the remote's OK and Hold OK in popups; hints show remote names; no back chip without a touchscreen.
7. The system keyboard opens, types and closes in every `ControllerTextField` call site; `riseWithKeyboard` popups rise.
8. Debug build: `osk-on` shows the shared keyboard in Search and in New collection; `osk-off` restores the system keyboard.
9. Each of the 19 converted picker call sites opens DocumentsUI at the same place, with the same file types, and its result does what it did.
10. A game started from the library and closed returns to the same grid place after the process restart.
11. The APK's dex inventory has no second `androidx.lifecycle` copy.

## Acceptance criteria

- [ ] `JoeyDialog.kt` and the `components/` files listed in §1 are in `shared/src/jvmCommonMain`; `:app` keeps only `FocusSafeFrame` and Android actuals.
- [ ] No `BackHandler` call remains outside `PlatformUiAndroid.kt`; no `ActivityResultContracts.OpenDocument*`/`CreateDocument` remains outside the Android `Pickers` actuals and the two named exceptions.
- [ ] The JVM `PlatformUi` actuals are real; `PlatformUiJvm.kt`'s placeholders are gone.
- [ ] `ScreenHost`, `BackDispatcher`, `ShellLifecycleOwner`, `JoeyPlatform`, `TextEntry`, the keyboard, `Pickers` and the browser exist with the host tests above passing.
- [ ] The four models compile against `ViewModel` with `JoeyPlatform` (their moves are item 7's; this item proves the base class on `LibraryModel`'s factory path).
- [ ] CI passes on the PR; the Android check list's results are recorded in the PR when it has been run (plan open question 5).
- [ ] Linux device checks 1 to 14 pass on the ARC-D; checks 1 to 6, 8, 10 to 14 on the ARC-S.

## Success criteria

- A screen moved by items 7, 8 or 10 needs no Android type for popups, Back, lifecycle, text entry or picking, and behaves the same on both platforms.
- A Linux handheld user can type every text Joey64 asks for and pick every folder and file it needs, with the pad alone.
- An Android user notices nothing.

## Open questions

1. **Lifecycle and view models on the JVM.** Decided by Kristopher on 2026-12-21: (a), JetBrains' multiplatform `lifecycle-*` artifacts in `jvmCommonMain`, which are the androidx classes on Android, because moved files keep their code unchanged. The option not taken was (b), own thin seams (`ScreenLifecycle`, `collectAsStateOnScreen`, a `JoeyModel` base) with Android actuals wrapping androidx, which would have rewritten 15 files' state collection for no behaviour gain.
2. **Chinese input on Linux.** Android users type Chinese through their system keyboard; Joey64 has zh-CN and zh-TW translations but no input method of its own. Decided by Kristopher on 2026-12-21: (a), Latin letters, digits and symbols only, with the keyboard's labels translated, for the first release, because a dictionary adds megabytes and a candidate bar to a 1 GB device, and game titles in ROM sets are Latin. The option not taken was (b), pinyin (zh-CN) and zhuyin (zh-TW) input with a bundled dictionary.
3. **The shared keyboard on Android.** Decided by Kristopher on 2026-12-21: (a), debug builds only; Android always uses the system keyboard, because a setting adds a row and a test matrix. The option not taken was (b), a setting (Settings › Appearance › On-screen keyboard: System / Joey64) for Android devices whose system keyboard is poor with a pad, which can be raised again if Android users ask.
4. **Blur behind popups on Linux.** Decided by Kristopher on 2026-12-21: (a), dim only, as Android shows where cross-window blur is off, because a full-screen blur every frame a popup is open costs GPU time on a Mali-G52 that the library scroll needs, and dim-only is already an Android look. The option not taken was (b), blurring the layer under the popup with a Skia blur.
