# Settings and Controls screens in shared code
> Design only. Item 8 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

Paths below are short: `screens/` is `app/src/main/java/com/joeysretro/joey64/launcher/screens/`, `app/` before a package
is `app/src/main/java/com/joeysretro/joey64/`, and `shared/` is `shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/`.
Line numbers are at `73097018`.

## Problem

Every Settings tab and every Controls page is Android code in `:app`. PR 1 moved only the tab list
(`shared/launcher/screens/SettingsTab.kt:6-16`) and the settings models (`shared/audio/AudioSettings.kt`,
`shared/emulation/EmulationSettings.kt`, `shared/video/VideoSettings.kt`, `shared/controls/*`, `shared/touch/TouchModel.kt`);
its appendix says "Screens mostly stay in `:app` for now". On the Linux shell there is no Settings page and no Controls page.

What is still in `:app` (12,006 lines in 32 files, measured with `wc -l`; all of `TouchScreens.kt` counted):

| Group | Files | Android ties (evidence) |
|---|---|---|
| Settings host | `screens/SettingsScreen.kt` (`SettingsScreen` :101, tab switch :212-221, reset :252-319, `SettingsTabs` :348, `AboutTab` :410) | `collectAsStateWithLifecycle` :416; `BuildConfig.PLAY` :418, :476; `Build.MODEL`/`SOC_MODEL`/`VERSION` :623-637; share sheet :541 |
| Appearance | `screens/AppearanceTab.kt` | Language finds the `Activity` and calls `AppLanguage.choose` :93-96 (`LocaleManager`, `app/launcher/text/AppLanguage.kt:63-70`) |
| Video | `screens/VideoTab.kt`, `PicturePopups.kt`, `CropPopups.kt`, `SlangPopups.kt`, `RaOverlayPopups.kt`, `TexPackScreens.kt`, `DriverPopups.kt`, `DriverConfirmPopup.kt`, `PacingDisplay.kt` | TV hides Orientation and Cutout :432-438; notification permission :486-490; Add a driver gated by `UserDrivers.allowed` :745 (`app/video/UserDrivers.kt:41`, `!BuildConfig.PLAY`); launcher turn through `LauncherActivity` :1033-1036; `DisplayMetrics` in `PicturePopups.kt:826-827` |
| Emulation, Audio, On screen | `screens/EmulationTab.kt`, `AudioTab.kt`, `OnScreenTab.kt` | none in the files; Thermal fallback row `EmulationTab.kt:224-225`, Play alongside other apps `AudioTab.kt:119`; On screen's store `app/onscreen/OnScreen.kt:188-189` takes a `Context` |
| Saves, Library, RetroAchievements | `screens/SavesTab.kt`, `LibraryTab.kt`, `RaTab.kt` | activity-result pickers `SavesTab.kt:116,132,140`, `LibraryTab.kt:160`, `RaTab.kt:665-666`; `BitmapFactory` `RaTab.kt:8` |
| Search, reset, pickers, licences | `screens/SettingsSearch.kt`, `SettingsSearchPopup.kt`, `ResetTabPopup.kt`, `GamePickers.kt`, `LicencesPopups.kt` | `KeyEvent` constants only; `Context` for asset text `LicencesPopups.kt:154` |
| Controls | `screens/ControlsScreen.kt` (`ControlsScreen` :141, `GameControlsPage` :170, header chips :507-541, Connecting :1216, Hotkeys :1256), `ControlsExtrasPopups.kt`, `StickFeelPopup.kt`, `PaksPopup.kt`, `TransferPakPopups.kt`, `ControllerDiagram.kt`, `NewControllerPopup.kt` | `android.view.InputDevice` and `PadDevices` :276-353, :1597-1628; `Vibrator` :1106-1115; `Tv.hasTouch` :539, `Tv.hasVibrator` :566, :793; `InputManager` listener `NewControllerPopup.kt:4-8` |
| Touch settings page | `screens/TouchScreens.kt` (`TouchControlsPage` :103-232; the editor `TouchEditor` :241 is item 10's) | `BitmapFactory` :6-7 |
| Stores | `app/onscreen/OnScreen.kt`, `app/touch/TouchStore.kt` | only the `Context` constructors (`OnScreen.kt:6,189`, `TouchStore.kt:3,16`) |

Settings search keeps its own row list by hand (`SettingsSearch.kt:17-25`, rows :71-202), checked against the tabs by
`app/src/test/.../launcher/screens/SettingsSearchTest.kt`. Android already hides rows by platform in four scattered ways:
`Tv.isTv` (`VideoTab.kt:433`), `Tv.hasTouch` (`ControlsScreen.kt:539`), `Tv.hasVibrator` (`ControlsScreen.kt:566`) and
`BuildConfig.PLAY` (`SettingsScreen.kt:476`, `UserDrivers.kt:41`), all defined in `app/launcher/layout/Tv.kt:35-53`. Linux
needs more such rows (port design §3.2, §3.3: "the Linux UI must not show rows that do nothing"), and search does not
know about any of them: on a TV, search still lists Screen orientation (`SettingsSearch.kt:85-86`).

## Goal

The Settings page (all nine tabs, search, reset, the per-game chip) and the Controls page (Player 1 to 4, Hotkeys,
Connecting, the header chips and every popup they open, and the touch controls' settings page) are shared Compose code
that runs on Android unchanged and on the Linux shell. Each row either behaves as on Android, works the Linux way named in
the table below, or is hidden on Linux for a stated reason. One shared capability record decides every hidden row, for the
tabs and for search alike.

## Shared core and platform layers

Settings and Controls become shared Compose code in `shared/src/jvmCommonMain` and run on both platforms; the stores and
the capability record they read are shared too. The platform layers hold only the few facts and actions that come from
the OS: which capabilities the device has (Android's `Tv` checks and `BuildConfig.PLAY`, Linux's input devices and display),
applying a language (Android's `LocaleManager`), and the Android `Context` helpers that keep `:app` callers compiling. Every
other dependency goes through seams that earlier items already made shared (item 4's storage and codec, item 5's pad rules,
item 6's `JoeyPlatform`, pickers and popups, item 7's ports), so this item adds no Linux copy of any screen or rule.

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| Settings host, nine tabs, search, reset, pickers, licences popup | `shared/launcher/screens/` | none | none | nothing platform-specific |
| Controls pages, popups, controller diagram, touch settings page | `shared/launcher/screens/` | none | none | nothing platform-specific |
| Capability record and row gates | `PlatformCaps` (`shared/src/commonMain/.../platform/PlatformCaps.kt`, with the Android builder `androidCaps(...)`), `SettingsRows.kt` | `app/platform/AndroidPlatformCaps.kt` reading `Tv` and `BuildConfig.PLAY` | `PlatformCaps` actual in `:linuxApp` | the inputs are OS feature checks and build flavours |
| Pad facts in Controls (`layouts`, `face`, `noSticks`, `autoSetup`, rumble) | item 5's `PadRules`, `PadProfiles`, `RumbleRouter` over `PadInfo` | item 5's `InputDevice` adapter | item 5's registry | device descriptions come from the OS |
| Device list, new-controller hotplug | item 5's `ConnectedPads` | item 5's listener adapter | item 5's registry | device listeners are an OS API |
| Stores (`OnScreenStore`, `TouchStore`, `InGamePopup`) | `shared/onscreen/`, `shared/touch/`, `shared/launcher/ingame/` | `Context` helper functions | none | `filesDir` comes from `Context` |
| Language | `AppLanguageService` seam | wraps `AppLanguage` (`LocaleManager`) | item 13 (stores the tag until then) | applying a locale is an OS API |
| Library turn | item 7's `VideoHooks` port | `LauncherActivity.applyTurn` | items 11 and 13 | screen orientation is an OS API |
| About's device text | item 7's `DeviceInfo` port, extended with `system` and `detail` | `Build` | device tree or DMI, `/etc/os-release`, kernel release | each OS reports itself |
| Share, clipboard, URLs, assets, build info | item 6's `JoeyPlatform` (`LocalPlatform`) | PR 1's Android actuals | item 4's actuals | OS services |
| Licence entries | `Licences` provider | today's `OSS_ENTRIES` | item 14's list | each build ships different libraries |

Shared-core share (an estimate from this design's file list): about 12,000 lines in 32 files move to shared code, plus
the new `PlatformCaps` and `SettingsRows`, against about 150 lines in the Android layer (caps reader, language actual,
`Context` helper functions, licence list provider) and about 100 in the Linux layer (caps actual, language stand-in).
Nearly all shared.

## Scope

- Move the 32 files above (of `TouchScreens.kt`, only the settings page) to `shared/src/jvmCommonMain` (same package names), with their Android calls replaced by the
  seams named in §3.
- `PlatformCaps`: the capability record, its Android actual (reproducing today's four conditions exactly) and its Linux
  actual's static values.
- `SettingsRows`: one row table with a visibility gate per row, used by the tabs and by search.
- `OnScreenStore` and `TouchStore` moved, and `InGamePopup` with its `Kind` enum (the data class only), which
  `OnScreen.kt`'s `PopSwitch` needs.
- The Linux behaviour table (§2), and the Android device check list for the moved screens.

## Not in scope

- The popup host `JoeyDialog`, back and lifecycle seams, the in-app keyboard and the folder and file browser: item 6.
- The library, per-game pages (`GameSettingsScreen`), first run and imports, `LibraryModel`, `GameLauncher`, the
  data-folder move and backups' logic, and `SettingsStore`/`LauncherSettings`: item 7. Item 8 calls them.
- Pad events, pad identity, rumble output, capture of a pressed button, hotplug: item 5. Item 8 uses item 5's pad seam. How a player's controller choice is saved (controller binding): separate controller binding work, platform-local, not in this design (05 §5).
- The touch controls editor (`TouchEditor`, `TouchScreens.kt:241` on) and the in-game popups' drawing: item 10.
- What Video rows do on Linux (renderer Auto, shaders, texture-pack conversion, previews, rotation, BFI rates): item 11.
- RetroAchievements client, updater, reports, logs and state requests' logic: item 12.
- Language, theme, docked display, orientation source, audio latency mapping, thermal and stats readings: item 13. Item 8
  defines the caps fields and seams item 13 fills.
- Linux licence entries for the libraries the tarball ships: item 14.

## Proposed design

### 1. PlatformCaps

New `shared/src/commonMain/kotlin/com/joeysretro/joey64/platform/PlatformCaps.kt`:

```kotlin
enum class PlatformKind { Android, Linux }

/** What this build on this device can do. Rows are hidden by these, never by checking the platform. */
data class PlatformCaps(
    val kind: PlatformKind,
    val tv: Boolean,                 // Android TV, or a Linux shell drawing on an external display (item 13)
    val touchscreen: Boolean,        // touch controls' chip and page
    val deviceMotor: Boolean,        // Rumble on's "This device"
    val displayCutout: Boolean,      // Fill the camera cutout
    val screenTurn: Boolean,         // Screen orientation can turn the screen (item 13)
    val updateCheck: Boolean,        // About's Check for updates (false in the Play build)
    val selfInstall: Boolean,        // an update can be installed by the app (false on Linux: notify-only, D6)
    val userDrivers: Boolean,        // GPU driver row, Add a driver, GPU driver notes (D6)
    val audioFocus: Boolean,         // Play alongside other apps
    val thermalGovernor: Boolean,    // Thermal fallback
    val raOfflineProxy: Boolean,     // Offline unlocks' RAOfflineProxy choice (D6)
    val notificationAsk: Boolean,    // texture-pack conversion's notification question
)

val LocalPlatformCaps = compositionLocalOf<PlatformCaps> { error("no PlatformCaps") }

interface PlatformCapsSource { val caps: StateFlow<PlatformCaps> }   // for code outside composition
```

Android actual (`app/platform/AndroidPlatformCaps.kt`), built once per activity from today's checks, so Android shows
exactly the rows it shows now. The actual only reads the four inputs (`Tv.isTv`, `Tv.hasTouch`, `Tv.hasVibrator`,
`BuildConfig.PLAY`); the rules that turn them into the record below are a shared function,
`androidCaps(tv, touch, motor, play)` in `PlatformCaps.kt`, so `PlatformCapsTest` runs them on the JVM and no rule is
kept in `:app`:

| Field | Android value | Today's source |
|---|---|---|
| `tv` | `Tv.isTv(ctx)` | `Tv.kt:35-37` |
| `touchscreen` | `Tv.hasTouch(ctx)` | `Tv.kt:49` |
| `deviceMotor` | `Tv.hasVibrator(ctx)` | `Tv.kt:52-53` |
| `displayCutout`, `screenTurn` | `!tv` | `VideoTab.kt:432-433` |
| `updateCheck`, `userDrivers` | `!BuildConfig.PLAY` | `SettingsScreen.kt:476`, `UserDrivers.kt:41` |
| `selfInstall`, `audioFocus`, `thermalGovernor`, `raOfflineProxy`, `notificationAsk` | `true` | always shown today |

Linux actual (`linuxApp`, item 1's module): `kind = Linux`, `updateCheck = true`, and `false` for `selfInstall`,
`userDrivers`, `audioFocus`, `thermalGovernor`, `raOfflineProxy`, `notificationAsk`, `displayCutout`. `touchscreen` is true
when item 5 finds a touchscreen (the ARC-D's Goodix panel, none on the ARC-S); `deviceMotor` when item 5 finds a built-in
force-feedback motor. `tv` and `screenTurn` start `false` and item 13 sets them from the display. The record is a
`StateFlow` because `tv` can change when a display is plugged in (item 13); screens read it through `LocalPlatformCaps`.

`Tv.isTv/hasTouch/hasVibrator` stay for Android-only callers (`MainActivity`, `TexConvert`); the moved screens use only
`PlatformCaps`, and so does `JoeyDialog` (moved by item 6) for its three `Tv` calls (`app/launcher/components/JoeyDialog.kt:315,416,606`)
once this item lands. `PlatformCaps` absorbs item 6's `UiTraits` (its `isTv` and `hasTouch` are `tv` and `touchscreen`
here, and `ScreenHost` provides `LocalPlatformCaps` in place of `LocalUiTraits`), so one record per platform decides
TV and touch for popups, tabs and search, rather than two records holding the same facts. No screen file contains a platform check.

### 2. The row table

Every Settings row and its Linux behaviour. "Same" means the shared screen and the same file keys on both platforms.
"Linux way" names what replaces the Android mechanism. "Hidden" rows are absent from the tab and from search; their stored
values stay in the files untouched (D7), so a card moved back to Android keeps them.

| Tab › section | Row | Linux | How, or why hidden |
|---|---|---|---|
| Appearance › Language | Language | Linux way | In-app setting in the `language` prefs, key `tag` (`AppLanguage.kt:32-33`), through the `AppLanguageService` seam (§5); item 13 applies it, no `LocaleManager` |
| Appearance › Theme | Theme | Linux way | Same choices; Match system resolves to Dark on KMS (item 13, port design §3.2) |
| Appearance › Theme | Console colours | Same | |
| Appearance › During play | Pop-ups | Same | |
| Video › Picture | Resolution, Aspect ratio, Crop, Widescreen, 60 fps (50 fps), Integer scaling | Same | Item 11 draws them |
| Video › Picture | Screen orientation (and its Use it for) | Linux way | Shown when `screenTurn`; the shell turns the scene, item 11 draws the game turned, item 13 reports the panel's own turn; the launcher turn at `VideoTab.kt:1033-1036` goes through item 13's `ScreenTurn` seam |
| Video › Picture | Fill the camera cutout | Hidden | `displayCutout` false: KMS panels have no cutout, the row would do nothing (§3.3) |
| Video › Look | Colour, Sharpening, Shader, Texture packs, Sides, Overlay | Same | Item 11 |
| Video › Look | Black frame insertion | Same | Greyed "Needs a 120 Hz screen" unless `VideoKey.bfiModes` (`VideoSettings.kt:105-110`), which item 11 sets from the DRM modes |
| Video › Advanced | Renderer | Linux way | Auto picks by the `GpuRules` Linux profile (item 11); parallel-RDP needs a Vulkan device |
| Video › Advanced | GPU driver, and Add a driver in its popup | Hidden | `userDrivers` false: Mesa only, no bundled drivers or trial (D6) |
| Video › Advanced | Frame pacing | Linux way | Same choices; timed pacing uses item 3's presentation timing |
| Video › Advanced | N64 filters | Same | |
| Video (popup) | Texture packs' notification question | Hidden | `notificationAsk` false: no notifications on KMS; item 11 shows conversion progress in the app |
| Emulation › Console | Expansion Pak, Save type | Same | |
| Emulation › Speed | Fast-forward speed and mode, Slow motion speed and mode, Rewind, Rewind back | Same | |
| Emulation › Speed | Thermal fallback | Hidden | `thermalGovernor` false: port design §3.2; the governor is Android's AThermal (`app/src/main/cpp/thermal.h:3-12`); item 13 |
| Emulation › Advanced | Run-ahead, Frame skip, Overclock, CPU core, VI refresh | Same | Core-dependent rows follow `CoreFeatures` (item 11): present with joey64-core (plan open question 4), hidden only on the stock-core fallback build (item 9) |
| Audio › Sound | Volume, Mute, Mono | Same | |
| Audio › Sound | Play alongside other apps | Hidden | `audioFocus` false: no audio focus on Linux (port design §3.2; Android's focus request is `MainActivity.kt:5480-5499`) |
| Audio › Fast-forward | Fast-forward sound | Same | |
| Audio › Advanced | Latency | Linux way | Auto, Low, Safe mapped to SDL buffer sizes by item 13; the copy names no figures (`strings.xml:2831-2836`), so it stays |
| On screen › Stats | Stats, Graph, Position, Size, Background, Lines | Same | Lines a device cannot measure are left out of the overlay, not faked (item 13, port design §7.7) |
| On screen › Pop-ups | Save states, Screenshots, Reset, Hotkeys, Speed, Controller, Start-up, Achievement unlocks, Achievement progress, Start banner, Always shown | Same | |
| On screen › Pop-ups | GPU driver notes | Hidden | `userDrivers` false: these pop-ups report the driver trial (`strings.xml:1285`), which Linux lacks (D6) |
| Saves › When you quit | Save state on quit, Continue on Play, Continue from, Quit saves to keep | Same | |
| Saves › States | Increment, Save states to keep | Same | |
| Saves › Backups | Back up saves | Same | |
| Saves › Your data | Back up Joey64 | Linux way | Zip written into a folder picked in item 6's browser, in place of `CreateDocument` (`SavesTab.kt:116`) |
| Saves › Your data | Restore | Linux way | Zip picked in item 6's browser, in place of `OpenDocument` (`SavesTab.kt:132`) |
| Saves › Your data | Import from RetroArch, Import from M64Plus FZ | Same | Item 7's screens |
| Saves › Your data | Data folder | Linux way | Plain path from item 6's browser, in place of `OpenDocumentTree` (`SavesTab.kt:140`); the reference is per-platform (D7, item 4) |
| Saves › Advanced | Recovery state | Same | |
| Library › Show | Sort, Regions, Hidden games | Same | |
| Library › Covers | Cover size, Names, Name style, Tidy names | Same | |
| Library › Games | ROM folders | Linux way | Folders from item 6's browser (`LibraryTab.kt:160`); paths stored per platform (item 4) |
| Library › Games | Look for new games, Look now | Same | Item 7's shared scan, read on launcher start as on Android (no watcher; item 7 open question 2) |
| Library › 64DD BIOS | 64DD IPL | Linux way | File from item 6's browser |
| Library › Downloads | Download box art, Box art quality, Download cheats | Same | Item 12 |
| RetroAchievements › Account | Sign-in page, Achievements, Sign out | Same | Text through item 6's keyboard; Y shows the password as on Android (`RaTab.kt:195`) |
| RetroAchievements › Account | Offline unlocks | Linux way | `raOfflineProxy` false: no RAOfflineProxy (D6); an information row with Joey64's queue (`OfflineRoute.rowValue`, `shared/achievements/OfflineUnlocks.kt:38-41`), no choice (open question 1, decided) |
| RetroAchievements › Play, More, Pop-ups | Hardcore, Encore, Spectator, Unofficial, Screenshot, Badges, Rich presence, Unlocks, Progress, Challenges, Leaderboards, Start summary, Warning, Pop-up place, Badge place, Stay | Same | Item 12 |
| RetroAchievements › Sound | Unlock sound, Volume | Same | "Your own sound" picks the file in item 6's browser (`RaTab.kt:665-666`) |
| About | Check for updates | Linux way | Notify-only (D6, item 12); `updateCheck` |
| About | Version (seven taps: testing builds) | Same | Item 12 |
| About | Core, Renderer | Same | Text from `core-version.txt` and the `device` prefs (`SettingsScreen.kt:613-622,640-644`) |
| About | Device | Linux way | `DeviceInfo` seam: device-tree model (else DMI product name), `/etc/os-release` `PRETTY_NAME`, kernel release, in place of `Build.*` (`SettingsScreen.kt:623-637`) |
| About | Copy device info | Linux way | Item 4's in-app clipboard; same text with the Linux device line |
| About | Share logs | Linux way | The zip saved into a folder from item 6's browser, through item 4's `ShareService` actual (port design §3.2) |
| About › Reports | Send reports, Ask for states | Same | Item 12 |
| About › Licence, Credits | Free software, Source, Open-source licences, Box art, Game list, Cheats, Controllers, What's new | Same | Licence list per platform: item 14 supplies Linux's entries (`LicencesPopups.kt:114` names AndroidX); Source opens through item 4's `UrlOpener` |
| Settings page | Search (Y), Reset tab (Start), per-game chip and its game picker | Same | Search lists only shown rows (§3) |

Controls rows:

| Page | Row or chip | Linux | How, or why hidden |
|---|---|---|---|
| Header | All games / game chip, Player 1-4, Hotkeys, Connecting tabs | Same | |
| Player chips | Auto map, View controller, Profiles | Same | Layouts and face buttons from item 5's pad seam |
| Player chips | Touch controls (Player 1) | Linux way | Shown when `touchscreen`, as `ControlsScreen.kt:539` does with `Tv.hasTouch`: the ARC-D shows it, the ARC-S does not |
| Player › Controller | Controller | Linux way | The controller list comes from item 5's device facts (identity, name, built in or external, connect and disconnect); how the choice is saved is the separate controller binding work's, platform-local and off the SD card (Kristopher, 2026-12-21; 05 §5) |
| Player › Buttons, D-pad and C, Stick | every binding row, C buttons, Hold for C, Stick, Dead zone, Stick feel | Same | Key codes are Android's numbers on both (`PadKeys.kt`) |
| Player › Pak | Pak, Transfer Pak setup, Bio Sensor | Same | Game Boy folders from item 6's browser |
| Player › Extras | Rumble on | Same | "This device" shown when `deviceMotor` (today `ControlsScreen.kt:564-570`, :791-797) |
| Player › Extras | Rumble strength | Linux way | "Full only" when the motor has no strength control; `rumbleStrengthWorks` (`ControlsScreen.kt:1106-1115`) asks item 5's seam, which answers true for SDL rumble (it takes a magnitude) |
| Player › Extras | Tap to hold, Turbo, Macros | Same | |
| Hotkeys | Hotkey button, every action row | Same | |
| Connecting | Ask which player, Built-in controller taken | Same | |
| Popups | New controller | Same | Item 5's shared `ConnectedPads` on both platforms, in place of the popup's own `InputManager` listener (`NewControllerPopup.kt:100-114`) |
| Touch controls page | Showing, Layouts, Stick, Buttons sections | Same | Reached only through the chip above; the editor is item 10's |

### 3. One gate for tabs and search

New `shared/launcher/screens/SettingsRows.kt`:

```kotlin
enum class RowGate { Always, Turn, Cutout, UpdateCheck, Drivers, AudioFocus, Thermal, NotificationAsk }
fun RowGate.shown(c: PlatformCaps): Boolean = when (this) {
    RowGate.Always -> true; RowGate.Turn -> c.screenTurn; RowGate.Cutout -> c.displayCutout
    RowGate.UpdateCheck -> c.updateCheck; RowGate.Drivers -> c.userDrivers; RowGate.AudioFocus -> c.audioFocus
    RowGate.Thermal -> c.thermalGovernor; RowGate.NotificationAsk -> c.notificationAsk
}
```

- `SearchRow` (`SettingsSearch.kt:26-45`) gains `gate: RowGate = RowGate.Always`; `rows(words)` becomes
  `rows(words, caps)` and drops rows whose gate is not shown. The rows that get a gate: Screen orientation, Fill the camera
  cutout, GPU driver, GPU driver notes, Thermal fallback, Play alongside other apps, Check for updates.
- Search uses the same caps as the tabs on both platforms (open question 3, decided by Kristopher on 2026-12-21: (a)), so
  Android TV's search no longer finds Screen orientation and Fill the camera cutout, which its Video tab does not show.
  There is no Android-only copy of the caps for search.
- Each tab writes `if (RowGate.X.shown(caps))` around the same rows. `SettingsSearchTest` gains a check that every row
  with a gate in `SettingsSearch` has that gate's name next to the row's string in the tab's source, as it already checks
  the string resources.
- Hidden rows keep their keys: a tab never writes a hidden row's value, and the tabs' read-modify-write keeps unshown
  keys as today (`AudioTab.kt:67-68`, `EmulationTab.kt:109-110` save `store.all() + (k to value)`; `RaSettings.kt:158`
  writes `offlineBy` back from the options it read).
- Values of hidden rows are ignored on Linux where they would matter: `apps` (item 13), `thermal` (`EmulationSettings.kt:244`
  sets `N64_THERMAL_GOV` only from that value; item 9 does not pass it on Linux), `driver` (item 11), `offlineBy` Proxy
  read as Joey64 (item 12).

### 4. Moving the files

- Each file moves to `shared/launcher/screens/` with its package unchanged, so `:app` callers only lose an import path.
  Done in the order of their dependencies: search, reset, pickers, licences; Appearance, Emulation, Audio, On screen;
  Saves, Library, RetroAchievements; Video and its popups; Controls and its popups; the Settings host last.
- `Context` uses become seams: assets through `BundledAssets` (PR 1); files directories through item 4's `AppDirs`;
  `kv(...)` through `KeyValueStore`; `BitmapFactory` through item 4's image codec; `collectAsStateWithLifecycle` and the
  activity-result launchers through item 6's lifecycle and picker seams; `AndroidShareService`, `AndroidClipboard`,
  `AndroidUrlOpener` through the PR 1 interfaces, read from item 6's `LocalPlatform` (`JoeyPlatform`'s `share`,
  `clipboard`, `urls`, `assets`, `build`); changed from a second `LocalPlatformServices` composition local, so screens
  of items 7 and 8 reach platform services one way.
- `android.view.KeyEvent.KEYCODE_*` constants become `PadKey` (`shared/src/commonMain/.../platform/PadKeys.kt`), whose
  numbers are the same.
- `PadDevices` and `android.view.InputDevice` (`ControlsScreen.kt:276-353,683-694,1024-1027,1597-1628`) become item 5's pad
  seam: `pads()`, `builtIn()`, `deviceFor(choice)`, `layouts(pad)`, `face(pad)`, `noSticks(pad)`, `choiceFor(pad)`,
  `autoSetup(pad, choice, keep)`, `firstSet(tv)`, `hasRumble(pad)`, `rumbleStrength(pad)`, over item 5's `PadInfo`. Those
  calls are item 5's shared `PadRules`, `PadProfiles` and `RumbleRouter`/`Vibrators` (`hasAmplitudeControl`), and the
  list of pads is item 5's `ConnectedPads`; the only platform part is how a `PadInfo` is built (Android from
  `InputDevice`, Linux from item 5's registry). This changed from keeping today's `app/controls/PadDevices.kt` as an
  Android-only actual, since item 5 moves its rules into shared code.
- `AboutInfo.read` (`SettingsScreen.kt:610-645`) splits: core text from `BundledAssets`, device text from item 7's
  `DeviceInfo` port, which this item extends with `system` and `detail` next to its `model`; Android's actual adds
  today's `Build` code to item 7's. One port and one actual per platform, not a second `DeviceInfo` seam, so the
  device-tree and DMI reads on Linux are written once.
- `BuildConfig.PLAY` and `BuildConfig.GIT_COMMIT` reads go through item 4's build-info seam and `PlatformCaps`.
- `turnLibrary` (`VideoTab.kt:1033-1036`) calls item 7's `VideoHooks` port (its library-turn call, the same hook the
  launcher uses on resume); Android's actual is `LauncherActivity.applyTurn`, Linux's comes from items 11 and 13. Changed
  from a second `ScreenTurn` interface, which would also have shadowed the existing `video.ScreenTurn` object's name.
- `OnScreen.kt` moves whole to `shared/onscreen/OnScreen.kt` without the `Context` constructor; `:app` keeps
  `fun OnScreenStore(context: Context) = OnScreenStore(File(context.filesDir, "onscreen"))` as a top-level function so
  callers compile unchanged. The same for `TouchStore` (`File(File(filesDir, "controls"), "touch")`). Files stay
  `files/onscreen/onscreen.json` and `files/controls/touch/all.json`, `games/<save>.json`.
- `InGamePopup` (the data class and `Kind`, `app/launcher/ingame/InGamePopups.kt:44` on; that file imports no Android
  API) moves to `shared/launcher/ingame/InGamePopup.kt`, so `PopSwitch` (`OnScreen.kt:162-185`) compiles there; the
  composables in that file stay for item 10.
- `TouchScreens.kt` splits: `TouchControlsPage`, `touchRowHelp`, `TRow`, `TStepRow`, `touchPageHints` (:101-232) move;
  the rest stays for item 10.
- `LicencesPopups.kt` takes its entry list from a `Licences` provider: Android passes today's `OSS_ENTRIES`; item 14
  supplies Linux's.

### 5. Seams item 8 defines and item 13 fills

```kotlin
interface AppLanguageService {          // Appearance › Language
    fun choices(): List<String>         // "", "en", then translations (AppLanguage.kt:40)
    fun chosen(): String
    fun choose(tag: String)             // applies; may restart the UI scene
}
```

The library turn is not a seam of this item: it goes through item 7's `VideoHooks` port (§4).

Android's actual wraps `AppLanguage` (`choose` needs the `Activity`: the actual finds it as `AppearanceTab.kt:93-96`
does). Until item 13 lands, the Linux actual stores the tag (taking effect at the next start), and `VideoHooks` does
nothing on turn.

### 6. Threading and state

Unchanged from Android: stores are read and written on the caller's coroutine as today (`AudioStore.write`,
`OnScreenStore.save` write `.part` then rename); `DataFolderMove` and backups run on `Dispatchers.IO` (item 4 bounds the
pool). The `PlatformCaps` flow is collected on the shell's main dispatcher (port design §4.4).

### 7. Delivery

The item lands as two stacked PRs (open question 2, decided by Kristopher on 2026-12-21), each merged once CI passes
(plan open question 5). The split is for easier review and for placing a regression in a smaller change, not for separate
Android device passes:

- **8a, Settings:** `PlatformCaps` and its two actuals, `SettingsRows`, the Settings host and its nine tabs with their
  popups, search, reset, the game pickers and licences, and the stores (`OnScreenStore`, `TouchStore`, `InGamePopup`).
  Linux device checks 1 to 4, 7 and 8 and Android checks 1 to 4 and 7 to 9 cover it.
- **8b, Controls:** the Controls pages and their popups, the controller diagram, the new-controller popup and the touch
  controls' settings page from `TouchScreens.kt`. Linux device checks 5 and 6 and Android checks 5 and 6 cover it.

Each PR's Android checks are run when a device is at hand.

## Dependencies

- PR 1: `SettingsTab`, the settings models, typed resource ids, `KeyValueStore`, `BundledAssets`, `Clipboard`,
  `ShareService`, `UrlOpener`, `PadKeys`.
- Item 4: `AppDirs`, the picked-folder seam, image codec, build info, clipboard and share actuals.
- Item 5: the pad seam, capture, hotplug, rumble capability, touchscreen and motor detection.
- Item 6: `JoeyDialog` without Android windows, back and lifecycle, pickers, the folder and file browser, the keyboard.
- Item 7: `LibraryModel`, `LibraryDb` usage, `GameLauncher`, `SettingsStore`, `DataFolders`/`DataFolderMove`, `AppBackup`.
- Items 11, 12, 13 fill rows marked Linux way; item 8 works before them with the stubs named in §5.
- thimsy-os facts used for checks only: ARC-D has a touchscreen and the ARC-S none; both have a PWM motor
  (`linux/board/rk3566/devices/anbernic-rg-arc-{d,s}.json`, `touch`, `vibrator`).

## Risks

- **Android regressions.** About 12,000 lines of focus, popup and key behaviour move at once. Mitigation: moves only (no
  rewrites) file by file, CI on every step, the Android device check list below when a device is at hand, and the split into 8a and 8b (§7).
- **A gate drifts between tab and search.** Guarded by the `SettingsSearchTest` gate check.
- **Hidden rows and data.** A tab that rebuilt a store map from shown rows only would drop the Android-only keys. Guarded by
  the round-trip tests below.
- **Item order.** Items 11 to 13 land after item 8; until then a few Linux-way rows use stubs (language at next start, no
  turn). The parity checklist (item 14) is walked after 13.

## Testing

### Host

- `shared/src/jvmTest/.../launcher/screens/PlatformCapsTest.kt`: the Android caps built from fake `Tv`/`PLAY` inputs give
  today's four conditions (TV hides orientation and cutout; Play hides Check for updates and Add a driver; no touch hides the
  chip; no motor drops This device).
- `SettingsSearchTest.kt` (moved to `shared/src/jvmTest`): every row's strings still used in its tab; every gated row's gate
  named beside it; with phone caps the row list equals today's list (golden file from `73097018`); with Linux caps (`screenTurn`
  false) the seven gated rows are absent and nothing else is; with Android TV caps Screen orientation and Fill the camera
  cutout are absent from search as from the tab (open question 3).
- `SettingsRowsTest.kt`: each `RowGate` against each caps field.
- `HiddenKeysRoundTripTest.kt`: an `audio/all.json` with `apps: on`, an `emulation/all.json` with `thermal: on`, a
  `video/all.json` with `driver: turnip-25`, the RetroAchievements prefs with `offlineBy` = `Proxy` (`app/achievements/RaSettings.kt:113,158`); change a shown row through the
  tab models on Linux caps; the hidden keys are byte-for-byte unchanged.
- `OnScreenStoreTest.kt`, `TouchStoreTest.kt`: read and write against fixtures written by the Android app.
- Compose UI tests on the JVM (`runComposeUiTest`) with a fake pad: open Settings, step through each tab, open each popup
  and close it with Back, run a search and jump to the row; with Linux caps no hidden row is reachable.

### Device

Linux (RG ARC-D and ARC-S, thimsy-os, after items 1 to 7):

1. Each of the nine tabs opens with the pad; every shown row changes and the file changes as on Android.
2. Search for "driver", "cutout", "thermal", "alongside": no hidden row is found; "volume" finds Audio's Volume.
3. Reset each resettable tab, globally and for one game.
4. Back up Joey64 to a folder on the card, Restore it, move the data folder, add a ROM folder, pick the 64DD IPL and an
   unlock sound, all through the browser.
5. Controls: change a binding for Player 1, a hotkey, Connecting's two rows; Profiles save and load; Auto map.
6. ARC-D: the Touch controls chip shows and its page changes the touch file. ARC-S: no chip.
7. About: Device shows the device-tree model and the system; Copy device info then paste in a keyboard field; Share logs
   writes the zip into the chosen folder.
8. A card moved to an Android device: Settings and Controls show the same values; the hidden keys kept their values.

Android (every check on a handheld with touch, and 9 also on a TV or with the debug `files/dev_tv` file, `Tv.kt:32-33`):

1. Each tab and each row as before; the panel help, dots and greyed rows unchanged.
2. Search lists the same rows as the previous build; Y and Start work; per-game chip and Pick a game.
3. Back up, Restore, Data folder, ROM folders, 64DD BIOS, own unlock sound: the system pickers open and the result applies.
4. Language change restarts the screens in the new language and returns to Settings.
5. Controls on Player 1 to 4, Hotkeys, Connecting; New controller popup on plugging a pad; Rumble on with and without a
   motor; Rumble strength "Full only" on a pad without amplitude control.
6. Touch controls page from the chip; the editor still opens (item 10's code, unmoved).
7. About: Check for updates (not in the Play build), Copy device info, Share logs through the share sheet.
8. On screen stats and pop-up switches apply in game.
9. TV: no Screen orientation or cutout rows on Video, and search does not find them either (open question 3, decided).

## Acceptance criteria

- [ ] The files of the Problem table (the touch page only from `TouchScreens.kt`) are in `shared/src/jvmCommonMain`; `:app` keeps only the `Context` helper functions
      and the Android actuals.
- [ ] No moved file imports `android.*`, `BuildConfig` or `Tv`; `grep -rn 'PlatformKind' shared/src/jvmCommonMain/.../screens`
      finds nothing.
- [ ] `PlatformCaps` has an Android actual giving today's rows and a Linux actual with the values in §1.
- [ ] The host tests above pass in the shared JVM test task and in the fork's CI job.
- [ ] Linux device checks 1 to 8 pass on the ARC-D, and 1 to 5 and 8 on the ARC-S.
- [ ] The item lands as 8a and 8b with the files §7 gives each; CI passes on each; Android checks 1 to 9 are recorded in
      the PR §7 assigns them to when they have been run (plan open question 5: CI is the merge bar).
- [ ] Search drops gated rows by the same caps as the tabs on Android too; no Android-only caps copy exists.

## Success criteria

- A Linux user changes every setting and control that does something on their device with the pad alone, and sees no row
  that does nothing.
- An Android user sees no difference, apart from TV search, which no longer finds the two rows the TV's Video tab does
  not show.
- Settings and controls files move between the two platforms without losing a value.

## Open questions

1. **Offline unlocks on Linux.** The RAOfflineProxy choice does not exist (D6). Decided by Kristopher on 2026-12-21: (a),
   keep the row as an information row showing Joey64's queue ("Joey64 · 2 waiting"), with no choice, the nearest to
   Android's visible row and count, since it is the one place outside Sign out that shows unlocks still waiting. The
   option not taken was (b), hiding the row.
2. **One PR or two.** About 12,000 lines move (the 32 files of the Problem table). Decided by Kristopher on 2026-12-21:
   (b), 8a Settings tabs, search and stores, then 8b Controls and the touch page (§7). With CI as the merge bar (plan open
   question 5), the reason is easier review and placing a regression in a smaller change, not separate Android device
   passes. The option not taken was (a), one PR as the plan listed.
3. **TV search change on Android.** Gating search by the same rule hides Screen orientation and the cutout row from search
   on Android TV, which today lists them though the tab does not. Decided by Kristopher on 2026-12-21: (a), gate search
   on both platforms, since finding a row that is not on the tab is a bug, the fix is one line in the check list, and
   both platforms then run the same gate with no Android-only caps copy (Kristopher's rule of 2026-12-21: keep reusable
   code in a shared core). The option not taken was (b), keeping Android's search as it is.
