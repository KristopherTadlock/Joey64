# System services on Linux
> Design only. Item 13 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

Paths below are short: `app/` is `app/src/main/java/com/joeysretro/joey64/`, `cpp/` is `app/src/main/cpp/`, `shared/`
is `shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/`, and thimsy-os paths are under `linux/` in that repository.
Line numbers are at `73097018`.

## Problem

Joey64 leans on Android for every service around the game: sound policy, the microphone, battery, the screen, sleep,
language and the TV layout. None of it exists on the Linux shell.

| Service | Android today (evidence) | On Linux now |
|---|---|---|
| Audio settings | Shared model (`shared/audio/AudioSettings.kt:16-30`, files `files/audio/all.json` and `games/<save>.json` :92-95); host gets volume, mute, mono, fast-forward sound and latency mode (:74-77, `cpp/libretro_host.cpp:4176-4180`); latency is AAudio's ring target, Auto 20 ms growing to 150, Low 10 ms, Safe 60 ms (`cpp/audio_out.h:27-29`, `cpp/audio_out.cpp:128-130`); "Play alongside other apps" is audio focus (`app/MainActivity.kt:5470-5499`) | Model compiles; no backend (item 2), no focus |
| Voice (VRU) | Mic recorded with AAudio, 16 kHz mono, an input preset (`cpp/vru.cpp:140-165`); vosk loaded by `dlopen("libvosk.so")` (:204-207), Android's arm64 build pinned by md5 (`app/build.gradle.kts:91-92`); models downloaded to `files/system/vru/<lang>/` (`app/voice/SpeechModels.kt:16-21,53,63-66`); `RECORD_AUDIO` asked at a VRU game's start (`MainActivity.kt:1547-1564`) and a "Microphone off" pop-up when the game listens without it (:1343-1359, :3076) | No libvosk build, no capture, no permission model |
| Battery and charging | `ACTION_BATTERY_CHANGED` for the stats line (`app/StatsOverlay.kt:181-186`) and the session log (`app/LogFiles.kt:126-128`) | Nothing |
| Stats readings | CPU from `/proc/stat` (`StatsOverlay.kt:169`), GPU busy from kgsl files (:177-179, :197), RAM from `ActivityManager` (:188-194) | `/proc/stat` works; the rest is Android or Adreno |
| Thermal | AThermal through `libandroid.so` (`cpp/thermal.h:3-24`, `cpp/thermal.cpp:36-47`); Thermal fallback sets `N64_THERMAL_GOV` (`shared/emulation/EmulationSettings.kt:244`) | `dlopen` fails, readings empty (`thermal.cpp:39-40,79`) |
| Volume, brightness, power, lid | Android's: a capture never takes volume or power keys ("Volume and power stay Android's", `app/launcher/controls/PadCapture.kt:35-37`); Joey64 sets no brightness; screen off pauses the activity | Nobody reads them |
| Suspend and resume | Activity and surface callbacks | No trigger (the state machine is item 3's) |
| Keep awake | `FLAG_KEEP_SCREEN_ON` while a game runs (`MainActivity.kt:174`) | Nothing |
| Network state | `ConnectivityManager` callbacks and checks (`app/launcher/LibraryModel.kt:93-97,522-525`, `app/achievements/RaBridge.kt:127-128`); Wi-Fi locks for netplay | Nothing |
| Language | Per-app language through `LocaleManager` on Android 13+, `language` prefs key `tag` before (`app/launcher/text/AppLanguage.kt:32-34,51-57,63-70`); English where no translation, plurals and digits included (:101-107); translation list from `BuildConfig.TRANSLATIONS` (`app/build.gradle.kts:121-134`) | No setting; the JVM font is the platform default (`shared/src/jvmMain/.../launcher/text/ResTextJvm.kt:55-57`), with no CJK fallback |
| Theme | Match system is `isSystemInDarkTheme()` (`shared/launcher/theme/Theme.kt:72-76`) | On a KMS shell that reads no system theme |
| TV layout | `UiModeManager` television or `FEATURE_LEANBACK` (`app/launcher/layout/Tv.kt:35-37`); safe area (:55-67, :72-77) | No docked state |
| Orientation | Activity orientation from Which way (`app/video/ScreenTurn.kt:17-21`) | Nothing |

On thimsy-os, the first target, the firmware already owns several of these: `thimsy-session` reads the power key, the
volume keys and the lid without a grab (`docs/linux/DECISIONS.md:554`, G3b-21), sets the ALSA volume (:546, G3b-13), sets
brightness on request (:547, G3b-14), and puts the device to sleep after stopping the game's process group (:548, G3b-15).
There is no init system with logind (`linux/configs/fragments/common.fragment:39`, `BR2_INIT_NONE=y`). The ARC panel is a
480x640 panel turned 90 degrees (`linux/board/rk3566/devices/anbernic-rg-arc-d.json:16`), both ARCs have an HDMI output
(`:213`), and only the ARC-D has a touchscreen (`:24`; ARC-S `:24`).

## Goal

Each service above works on a Linux handheld the way Android's does, through a shared seam with an Android actual that
wraps today's code and a Linux actual in `:linuxApp`. Where a device or firmware lacks a service, Joey64 shows nothing for
it rather than a made-up value (port design §7.7: "shown when measurable, omitted rather than faked"), and where the
firmware already owns a key or a policy, Joey64 leaves it alone.

## Shared core and platform layers

Every service here has two halves: a rule or a format, which is the same on both platforms, and a reading or an action, which goes through an operating-system API. The first half lives in the shared core (`shared/src/commonMain` for the seams, `shared/src/jvmCommonMain` for the models, rules, parsers and screens, the portable C++ host for the mix stage, the recogniser and the thermal governor), and the second is a thin actual per platform. Where a source is a plain Linux kernel file that Android also reads today (`/proc/stat`, the GPU busy files, `/proc/meminfo`), the reader itself is shared and both actuals call it.

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| Audio settings and rows | `shared/audio/AudioSettings.kt` (jvmCommonMain), item 8's Audio tab | audio focus (`MainActivity.kt:5470-5499`) | none; the focus row is hidden through `PlatformCaps.audioFocus` | audio focus is an Android service with no Linux equivalent |
| Mix stage and ring (volume, mute, mono, fast-forward sound, latency targets) | `cpp/audio_out.*` ring and mix (portable host, `audio_out.h:20-29`) | AAudio device file | SDL device file with the per-mode buffer size (item 2's split) | the audio device API only |
| Voice recogniser | `cpp/vru.cpp` (buffer, vosk calls, `dlopen("libvosk.so")`, :204-224) | AAudio capture and input preset (:140-165) | SDL capture through item 2's capture seam | the capture API; input presets are Android's |
| libvosk | the same C API; one `devtools/fetch-vosk.sh` with a target argument | vosk-android 0.3.75's arm64 library (`fetch-vosk.sh:9-14`) | vosk's Linux aarch64 release | a different binary per libc; only the download and its md5 differ |
| Speech models and voice pop-ups | `shared/voice/SpeechModels.kt`, `VoicePopups.kt`, `SpeechModelPopup.kt` (moved, jvmCommonMain) | none | none | nothing platform-specific |
| Microphone access | `MicAccess` seam (commonMain); the `MicOff` pop-up (item 9) | `RECORD_AUDIO` check and request (`MainActivity.kt:1547-1564`) | says granted; availability is the capture device | Android's permission model |
| Seams | `shared/platform/SystemServices.kt`: `Battery`, `PowerInfo`, `ThermalInfo`, `StatsSources` (item 9's `DeviceStats`), `NetworkState`, `KeepAwake`, `SystemEvents`, `Displays`, `SystemTheme` | actuals in `app/platform/` | actuals in `:linuxApp` | each actual reads an operating-system source |
| CPU and GPU load | `StatsText` parsers (already shared, `onscreen/StatsText.kt:128-143`) and a new `shared/platform/ProcStats.kt` that reads `/proc/stat` and the GPU busy files, lifted out of `StatsOverlay.kt:168-180,197` | calls `ProcStats` with today's two GPU files | calls `ProcStats` with the devfreq and fdinfo sources added | nothing platform-specific in the reader; which GPU files exist is the device's |
| RAM | `shared/platform/MemInfo.kt`, a `/proc/meminfo` parser (also usable by `NativeSevenZ.kt:37-41` and item 14's probe) | `ActivityManager` (`StatsOverlay.kt:188-194`), unchanged | `MemInfo` | Android's figure comes from a system service and stays as it is |
| Battery | `Battery` model; the session log's battery line text (`LogFiles.kt:124-129`) built from it | `ACTION_BATTERY_CHANGED` | `/sys/class/power_supply` | the source is an Android broadcast or a kernel class |
| Thermal | `cpp/thermal.h` interface and governor; the zone reader and trip mapping in one portable file (`cpp/thermal_zones.cpp`) | AThermal (`thermal.cpp:36-47`), `PowerManager` status for the log | the host's zone reader, read by the Kotlin `ThermalInfo` actual through item 2's JNI | AThermal is Android's API; zones are the kernel's view |
| Volume, brightness, power keys | the rule that a capture refuses them (`PadCapture.kt:35-37`, `PadKeys`) | Android owns them | key nodes read without a grab (item 5's reader); the optional `SystemControls` (ALSA, backlight) | firmware and kernel interfaces |
| Sleep and resume | `SystemEvent` flow; item 3's shared state machine consumes it | screen-off broadcast, activity callbacks | power and lid nodes, the uptime gap, logind's signal | the event sources are the operating system's |
| Keep awake | `KeepAwake` seam | `FLAG_KEEP_SCREEN_ON` (`MainActivity.kt:174`) | `systemd-inhibit` where logind runs | an operating-system API |
| Network state | `NetworkState` seam; its consumers (cover retry, RetroAchievements reconnect) are shared | `ConnectivityManager` | `/proc/net/route` and `/sys/class/net` | an operating-system API |
| Language | new `shared/launcher/text/LanguageRules.kt` (jvmCommonMain): the choices, names, the `language` key-value file (`tag`, `reopen_settings`), the restore guard, the English-where-no-translation rule and the log line, lifted out of `AppLanguage.kt:37-48,78,87-92,102-107,129-140` | `LocaleManager`, configuration overrides, `recreate()` | POSIX locale variables, `Locale.setDefault`, the scene rebuild | how a language is applied is the toolkit's and the operating system's |
| Fonts | the Rubik faces and `resFontFamily` (expect) | system font fallback | a bundled CJK fallback face | Android's system fonts cover CJK; a KMS JVM has no system fonts |
| Theme | `LocalSystemTheme` in `Theme.kt` | `isSystemInDarkTheme()` | Dark | a KMS shell has no system theme |
| TV layout | `TvSafeArea` and the safe margins (moved by item 6, `06-ui-foundation.md:93`), every reader of `PlatformCaps.tv` | `Tv.isTv` (`Tv.kt:35-37`) | `Displays.current.external` from item 1's SDL shim | display and UI mode are operating-system facts |
| Screen orientation | Which way setting and item 8's `ScreenTurn` seam | activity orientation (`ScreenTurn.kt:17-21`) | the shell's scene turn and the IIO accelerometer | window orientation and sensors are operating-system APIs |

Shared-core share (an estimate from this design's file list): about 700 lines shared, most of them moved (the speech models and both voice pop-ups, about 450; `LanguageRules`, about 90; `ProcStats`, `MemInfo` and the seams, about 140; the thermal zone reader, about 80, portable C++), against about 150 lines of Android wrappers and about 650 lines of Linux actuals (power, network, events, displays, keep-awake, system controls, the language and font actuals). Roughly half of the item's new or moved code is shared.

## Scope

- Audio settings on Linux: what each Audio row does, the latency mapping to SDL, the hidden focus row.
- VRU: SDL capture use, a Linux aarch64 libvosk, the speech models moved to shared code, mic absence.
- `SystemServices` seams and their Linux actuals: power and battery, thermal, system keys (volume, brightness, power, lid),
  sleep and resume detection, keep-awake, network state, stats readings, display state (docked, panel turn).
- Language on Linux (the `AppLanguageService` Linux actual of item 8), CJK fonts, the Match-system theme, the TV layout
  when docked, Screen orientation's Linux source.
- Values for the `PlatformCaps` fields item 8 leaves to this item: `tv`, `screenTurn`.

## Not in scope

- The SDL audio backend, ring, resampler and stall watchdog, and the C++ capture seam: item 2.
- The suspend and resume state machine (save flush order, DRM master loss, surface recreation, pad and audio reacquire),
  and which display the shell draws on: items 3 and 1.
- Moving the Settings tabs, `PlatformCaps` itself, `RowGate`: item 8. The stats overlay's drawing: item 10.
- Game rotation and refresh, BFI rates, GPU driver name: item 11. RetroAchievements, netplay and LAN discovery that use the
  network state: item 12.
- thimsy-os's own inhibitor, hotkey profile and any thimsy-session protocol: item 15.
- Performance hints and GPU clock pinning (`cpp/perf_hint.cpp`, `cpp/gpu_clock_pin.cpp`): Android-only by nature (port design
  §3.3), built out by item 2.

## Proposed design

### 1. Audio settings

`AudioSettings` is already shared, so the tab (item 8) writes the same keys to the same files. On Linux:

| Row (key) | Linux |
|---|---|
| Volume (`volume`), Mute (`mute`), Mono (`mono`), Fast-forward sound (`ff_sound`) | Same: the host's mix stage applies them in the ring before the device (`audio_out.h:24-26`, `writeFast` :20-23), which item 2 keeps for SDL |
| Play alongside other apps (`apps`) | Hidden (`PlatformCaps.audioFocus` false). Linux has no audio focus; ALSA and PipeWire mix or block by their own configuration. The stored value is kept and never read on Linux |
| Latency (`latency`) | Auto, Low and Safe keep the ring targets of `audio_out.h:27-29` (the ring is the host's, unchanged). The SDL device buffer is sized per mode: Low 256 frames, Auto 512, Safe 1024 at the device rate. These are starting values; device check 2 measures underruns per mode on the ARC and they are adjusted there |

The latency choices' text names no milliseconds (`app/src/main/res/values/strings.xml:2831-2836`, and
`audio_latency_help` :1255), so it stays as written; no Linux string may add Android's figures (port design §7.3). The
setting is read when the stream opens (`AudioKey.AT_START`, `AudioSettings.kt:29`), as on Android.

### 2. Voice (VRU)

- **Capture.** `vru.cpp`'s `openMic` uses item 2's capture seam: SDL `SDL_OpenAudioDevice(name, 1, ...)` at 16 kHz, mono,
  S16, callback into the same buffer (`kMaxSamples`, `vru.cpp:40`). Input presets (`N64_VRU_PRESET`, :150-159) are
  Android's and are ignored on Linux.
- **No microphone.** Linux has no permission question. If SDL lists no capture device or the open fails, the host counts
  it (item 2 adds `NativeBridge.vruMicFailed()` beside `vruMicAsks()`), and the game runs hearing nothing, as `vru.cpp:10-12`
  already does without vosk. The micoff watch (`MainActivity.kt:1343-1359`, moved by item 9) then shows the `MicOff` pop-up
  with new Linux wording, `ingame_mic_none_label` "No microphone" and `ingame_mic_none_*` "Pikachu can't hear you: this
  device has no microphone." (English until translated, port design §3.2 last row). Card 3 of the voice flow, Android's
  own microphone question (`app/launcher/screens/VoicePopups.kt:30-36`), does not exist on Linux.
- **libvosk.** The Linux aarch64 build of the same C API from alphacephei's vosk-api releases (`vosk-linux-aarch64`, Apache
  2.0), fetched by the existing `devtools/fetch-vosk.sh` with a new `TARGET=linux-aarch64` (its own URL, checksum, md5 and
  destination beside Android's, `fetch-vosk.sh:9-14`), rather than a Linux copy of the script (changed for the shared core). `vru.cpp` loads it unchanged
  (`dlopen("libvosk.so")`, :204); the launch script puts the package's `lib/` on the library path (item 14). The functions
  it needs (:210-217) are in that API; a missing optional one is already handled (:219-224, :243). The release's version
  and its glibc floor are checked against the target firmware in the first implementation step.
- **Speech models.** `SpeechModels.kt` moves to `shared/voice/SpeechModels.kt`. Its `Context` uses become item 4's
  `AppDirs.files` (root `files/system/vru/`, :63) and build info (`DEBUG` and `dev_vru_base`, :55-61). URL, md5s, `.part`
  resume and the `.ok` mark are unchanged, so a card carries a downloaded model between platforms. `VoicePopups.kt` and
  `SpeechModelPopup.kt` move with it; `NeedsVoicePopup`'s `start: (Intent) -> Unit` becomes item 7's game-start callback.
- `RECORD_AUDIO` handling becomes a `MicAccess` seam: Android's actual is today's check and request; Linux's says
  granted, and availability is the capture device.

### 3. The seams

New `shared/platform/SystemServices.kt`; Android actuals in `app/platform/`, Linux actuals in `:linuxApp`
(`linuxApp/src/main/kotlin/.../platform/linux/`), injected by the shell (port design §4.4).

```kotlin
data class Battery(val percent: Int?, val charging: Boolean?, val tempC: Double?)
interface PowerInfo { fun battery(): Battery? }                       // null: no battery
interface ThermalInfo { fun hottestC(): Double?; fun status(): Int }  // status as thermal.h, -1 unknown
data class StatsReadings(val cpuBusy: Int?, val gpuBusy: Int?, val ramUsedGb: Double?, val ramTotalGb: Double?)
interface StatsSources { fun read(wantLoad: Boolean, wantRam: Boolean): StatsReadings }
interface NetworkState { val online: StateFlow<Boolean>; val wifi: StateFlow<WifiState> }   // display only
interface KeepAwake { fun hold(why: String): AutoCloseable }
sealed interface SystemEvent { object ScreenOff; object ScreenOn; object SleepSoon; data class Resumed(val sleptMs: Long) }
interface SystemEvents { val events: SharedFlow<SystemEvent> }
data class DisplayState(val external: Boolean, val connector: String?, val panelTurn: Int, val canTurn: Boolean)
interface Displays { val current: StateFlow<DisplayState> }
interface SystemTheme { fun isDark(): Boolean }
```

Two readers are shared, not per platform (changed for the shared core): `shared/platform/ProcStats.kt` holds the `/proc/stat`
read and the GPU busy files of `StatsOverlay.kt:168-180,197`, with the parsing it already does in `StatsText`, and takes the
list of GPU sources from its caller; `shared/platform/MemInfo.kt` parses `/proc/meminfo` (`MemTotal`, `MemAvailable`).
Both are plain kernel files, readable the same way on Android and on Linux.

Android actuals wrap today's code: `PowerInfo` the battery intent, `StatsSources` the three readers of `StatsOverlay.kt` (CPU
and GPU through `ProcStats`, RAM still from `ActivityManager`),
`NetworkState` the `ConnectivityManager` callback, `KeepAwake` the window flag, `SystemEvents` the screen-off broadcast
the launcher already registers, `Displays` `Tv.isTv`, `SystemTheme` `isSystemInDarkTheme()`. Behaviour on Android is
unchanged.

### 4. Linux actuals

| Seam | Source | When absent |
|---|---|---|
| `PowerInfo` | `/sys/class/power_supply/*` with `type` = `Battery`: `capacity`, `status` (Charging, Full, Discharging), `temp` (tenths of a degree) | No battery node: `null`; the stats Battery line and the log's battery line are left out |
| `ThermalInfo` | The host's zone reader (§6), through item 2's JNI: `/sys/class/thermal/thermal_zone*/temp` (millidegrees), the hottest zone; status from that zone's trip points: below the first `passive` trip 0, at or above it 2, at `hot` 3, at `critical` 4 (an inferred mapping onto AThermal's scale, used for logs and reports only). The Kotlin actual does not read the zones itself, so there is one reader (changed for the shared core); it is read in game sessions, where the host is loaded (inferred from item 3's process model) | No zones: `hottestC` null, status -1, as `thermal.cpp` gives now |
| `StatsSources` | CPU: `/proc/stat` through the shared `ProcStats`, as Android. GPU: `ProcStats` with the two files of `StatsOverlay.kt:197` if readable, then a devfreq node whose name holds `gpu` with a `load` file (`NN@FREQ`, vendor kernels). Mainline Panfrost has no busy file; DRM fdinfo engine time on the process's own render node is tried on the ARC's 6.12 kernel in device check 6 and added only if it reads non-zero. RAM: the shared `MemInfo`, `MemTotal` minus `MemAvailable` (Android: total minus available, `StatsOverlay.kt:190-193`) | GPU unmeasured: the Load line shows CPU alone |
| `NetworkState` | Online: a default route in `/proc/net/route` on an interface whose `operstate` is `up`. Wi-Fi: an interface with `/sys/class/net/<if>/wireless`, connected when `up`. Polled every 2 s by one coroutine | No Wi-Fi interface: `WifiState.None` (the ARC-S may have none) |
| `KeepAwake` | Where logind runs (`/run/systemd/seats` exists) and `systemd-inhibit` is on the path: a child `systemd-inhibit --what=idle --who=Joey64 --why=<why> sleep infinity`, killed on close | No logind: does nothing; a firmware's own inhibitor is item 15's |
| `SystemEvents` | Keys and lid: input nodes whose `capabilities/key` has `KEY_POWER` or `capabilities/sw` has `SW_LID`, read without a grab, minus gamepads (item 5's evdev reader). Power press or lid closed: `ScreenOff`; lid opened: `ScreenOn`. Resume: every 1 s compare `/proc/uptime` (counts sleep) with `System.nanoTime()` (does not); a gap over 2 s is `Resumed(gap)`. A process stopped by a signal or a cgroup freeze without sleep makes no gap, so it is no resume. `SleepSoon`: only where logind runs, from its `PrepareForSleep` signal through the shell's JNI shim (libsystemd's sd-bus loaded at run time) | No readable key node: no `ScreenOff`; the resume check works on every kernel |
| `Displays` | Item 1's SDL shim: the display the shell draws on and its connector; `external` when the connector is HDMI or DisplayPort; `panelTurn` from the panel's orientation, which the shell already applies (the ARC is turned 90 degrees) | No connector name: `external` false |
| `SystemTheme` | `true` (Dark): a KMS shell has no system theme (port design §3.2) | |

Item 3 consumes `SystemEvents`: `ScreenOff` is what Android's screen-off pause is, and `Resumed` starts its resume path.
Joey64 never puts the system to sleep and never takes a key from the firmware (§5).

### 5. Volume, brightness and power keys

Android's rule is that these keys are the system's (`PadCapture.kt:35-37`), and Joey64 sets no brightness. On Linux the
same holds by default: Joey64 opens key nodes without `EVIOCGRAB`, never writes the mixer or the backlight, and a capture
still refuses `KEY_VOLUMEUP`, `KEY_VOLUMEDOWN` and `KEY_POWER` (their Android key codes, `PadKeys.kt`). On thimsy-os the
session does all three (G3b-11 to G3b-14).

For a firmware that handles none of them, a `SystemControls` actual owns them (open question 1, decided by Kristopher on
2026-12-21: (b)): volume keys step the
ALSA `Master` (or the first playback element) by 5% through the shell's JNI shim (alsa-lib), with Joey64's own volume
pop-up (`InGamePopup.Kind.Volume`); brightness keys step `/sys/class/backlight/*/brightness` within `max_brightness`, if
writable (else logged once and ignored). It is off unless the launch sets `JOEY64_SYSTEM_KEYS=joey64`, so nothing changes
where a firmware owns the keys, thimsy-os included. The power key stays the firmware's either way: Joey64 never suspends
the device.

### 6. Thermal

`thermal.cpp` gains a Linux reader beside the AThermal one (item 2's platform split compiles one or the other). The zone
parsing and trip mapping are in one portable file, `cpp/thermal_zones.cpp` (file reads only), which the host tests build on
the dev machine; the Linux reader reads the zones as §4 and gives `status()` and `text()` (", thermal <status>, <C> C") for the stats log line and reports.
The Kotlin `ThermalInfo` actual reads `status()` and a new hottest-zone value through item 2's JNI, beside the thermal status
`sessionStats` already returns (`NativeBridge.kt:250`). `headroom()` stays NaN. The governor exists but nothing turns it on: the Thermal fallback row is hidden
(`PlatformCaps.thermalGovernor` false, port design §3.2), and the shell does not pass `N64_THERMAL_GOV` (open question 3, decided).

### 7. Language

The rules move to the shared core and both platforms call them (changed for the shared core): `shared/launcher/text/LanguageRules.kt`
(jvmCommonMain) holds `available()` and `choices()` from build info's translation list, `name(tag)`, reading and writing the
`language` key-value file (`tag`, `reopen_settings`) through PR 1's `KeyValueStore`, the restore guard (a tag with no
translation is left alone), `takeReopen`, `needsEnglish(language, country, translated)` and the log line's text, lifted out of
`AppLanguage.kt:37-48,78,87-92,102-107,129-140`. Android's `AppLanguage` keeps only `LocaleManager`, the configuration
overrides, `recreate()` and its resources cache, and calls `LanguageRules` for the rest, so its behaviour is unchanged.
`LinuxAppLanguage` implements item 8's `AppLanguageService` on the same rules:

- Stored in the `language` key-value file, keys `tag` and `reopen_settings`, as Android before 13 (`AppLanguage.kt:32-34`);
  item 4's `KeyValueStore` writes it as `language.xml` in the same prefs format, so a restored backup or the settings copy
  carries it (`AppLanguage.restore`, :77-84, called from `app/saves/AppBackup.kt:350`).
- Match system (`""`): the first set of `LC_ALL`, `LC_MESSAGES`, `LANG`, parsed (`zh_TW.UTF-8` to `zh-TW`; `C` or `POSIX`
  to `en`).
- English where there is no translation: a language not `en` and not in the translation list resolves as English, plurals
  and digits included, as `needsEnglish` does (:101-107). The list is the same `TRANSLATIONS` value, carried by item 4's
  build info for `:linuxApp`.
- Applying: `Locale.setDefault` before the shell builds the Compose scene; `choose(tag)` writes the tag and the reopen
  flag, then asks the shell to rebuild the scene, which opens on Settings (`takeReopen`, `app/launcher/LauncherActivity.kt:375`),
  as Android 13 restarts the screens. That the JVM resources follow `Locale.getDefault()` is inferred from Compose
  Multiplatform's resource environment; item 1's shell proof confirms it.
- Fonts: the bundled Rubik faces do not cover Chinese. The JVM `resFontFamily` actual (the stub at `ResTextJvm.kt:55-57`)
  gets a fallback face for CJK, one full Noto Sans CJK face in one weight (OFL), bundled by item 14 (open question 2,
  decided), so zh-CN and zh-TW text and CJK game names draw on a firmware without system CJK fonts.

### 8. Theme

`isDark(MatchSystem)` (`Theme.kt:75`) reads a `LocalSystemTheme` composition local instead of calling
`isSystemInDarkTheme()` directly. Android provides `isSystemInDarkTheme()`, so nothing changes there; Linux provides Dark.
Pop-ups' Match theme follows (`PopupTheme.resolve`, `Theme.kt:26`).

### 9. Docked display and TV layout

`PlatformCaps.tv` (item 8) is `Displays.current.external` on Linux. With it, the shared code that reads `tv` behaves as on
Android TV: the safe area (`Tv.kt:55-67`, the in-game windows' margins), the TV dialog look, hidden Screen orientation and
cutout rows. The decision is taken when the shell starts on a display; Joey64 runs one game per process (item 3), so a
plug-in takes effect at the next start, and the shell does not move its picture to a display plugged in while it runs
(open question 4, decided). TV-only Android pieces with no Linux meaning stay off: the remote's hints (a remote is a pad without
face buttons, which item 5 does not report on Linux) and Bluetooth settings in "Connect a controller".

### 10. Screen orientation

`PlatformCaps.screenTurn` is `DisplayState.canTurn` and not `external` (a TV is always landscape, as `app/launcher/screens/VideoTab.kt:432`
says): `canTurn` is true when the shell can draw the scene at each quarter turn (item 1 applies the panel's own turn
already, so it can). Which way maps to: Landscape, the panel's natural landscape; Portrait, a
quarter turn from it; Auto, an IIO accelerometer (`/sys/bus/iio/devices/*/in_accel_*`) when one exists, else Landscape.
"Either way up" (`strings.xml:2557,2559`) needs that sensor too; without it the picture keeps one way up. Item 11 draws the
game turned; the launcher's turn goes through item 8's `ScreenTurn` seam (open question 5, decided: the row stays).

### 11. What Android changes

`Theme.kt`'s Match system through `LocalSystemTheme`; `SpeechModels`, `VoicePopups`, `SpeechModelPopup` moved to shared;
`AppLanguage` calling the shared `LanguageRules`; `StatsOverlay`'s CPU and GPU readers replaced by calls to the shared
`ProcStats`; `fetch-vosk.sh` taking a target;
`StatsSources`, `PowerInfo`, `NetworkState`, `KeepAwake`, `MicAccess` actuals wrapping today's code at their call sites
(`StatsOverlay.kt`, `LogFiles.kt`, `LibraryModel.kt`, `RaBridge.kt`, `MainActivity.kt:174`, `:1547-1564`). Each is a
wrapper, not a rewrite.

## Dependencies

- PR 1: `KeyValueStore`, typed strings, `AudioSettings`, `PadKeys`.
- Item 1: the shell, its SDL/JNI shim (displays, ALSA and sd-bus calls), scene rebuild. Item 2: SDL audio backend, the
  capture seam, `vruMicFailed`, thermal split. Item 3: the sleep state machine that consumes `SystemEvents`.
- Item 4: `AppDirs`, build info (translations, debug), key-value files. Item 5: evdev reading and the gamepad filter.
- Item 8: `PlatformCaps`, `AppLanguageService`, `ScreenTurn`, the hidden rows. Item 9 moves the micoff watch; item 10
  draws stats from `StatsSources`; item 11 rotates the game; item 14 packages libvosk and the CJK font.
- thimsy-os facts: thimsy-session owns power, volume, brightness and sleep (DECISIONS G3b-11 to G3b-15, G3b-21); no logind;
  ARC panel turned 90 degrees, HDMI on both, touch on the ARC-D only (device files above).

## Risks

- **Two owners of a key.** A Joey64 that grabbed the power or volume key would break the firmware's sleep and volume. The
  default never grabs and never writes the mixer.
- **Sleep without notice.** On thimsy-os the game is stopped, then the device sleeps, with no signal to Joey64; only the
  resume is seen. Saves rely on item 3's write-as-you-go rules, not on a pre-sleep flush.
- **libvosk and glibc.** The upstream aarch64 build may need a newer glibc than a firmware ships; then VRU hears nothing,
  as on Android without the library, and diagnostics name it (item 14's probe).
- **GPU load on Panfrost** may have no readable source; the Load line then shows CPU only, by design.
- **Font size.** A full CJK face is several megabytes in the package (open question 2, decided: disk on the card is
  cheaper than tofu in a game name); it is loaded only when text needs a glyph Rubik lacks.
- **Locale switch on the JVM** may not reach every cached string; the scene rebuild is the guard, confirmed in item 1.

## Testing

### Host

In `linuxApp/src/test/` (JUnit, fixture trees under `testdata/sysfs/`):

- `PowerSupplyReaderTest`: battery with capacity, status and temp; two supplies (AC and battery); no battery; unreadable
  `temp`.
- `LinuxThermalInfoTest`: the actual passes the host's readings through (a fake bridge), and gives null and -1 when the host
  reports none. The zone parsing and the trip mapping (hottest zone, 0, 2, 3, 4, no zones -1) are tested once, in the `cpp/`
  host test below.
- `StatsSourcesTest`: the Linux actual's source order (kgsl files, devfreq, none) and a missing GPU (null).
- `NetRouteTest`: default route present and absent, interface down, wireless detection.
- `SystemControlsTest` (fake mixer through the JNI seam, a temp `backlight/` tree): without `JOEY64_SYSTEM_KEYS` nothing is
  written and no key is handled; with `joey64`, volume up and down step the mixer 5% within 0-100% and raise the volume
  pop-up, brightness keys step `brightness` within `max_brightness`, an unwritable `brightness` is logged once and
  ignored, and the power key is never handled.
- `ResumeGapTest`: fake uptime and monotonic clocks: a 30 s sleep reports `Resumed(30000)`; a stopped process (both
  clocks move) reports nothing.
- `InputCapsTest`: capability bitmaps pick power and lid nodes and skip a gamepad.
- `PosixLocaleTest`: `zh_CN.UTF-8`, `zh_TW`, `C`, `POSIX`, unset, `fr_FR` (English, not a translation).
- `LinuxAppLanguageTest`: tag round trip through the key-value file in Android's XML format, the reopen flag once,
  `restore` refusing a tag with no translation.

In `shared/src/jvmTest/`: `ProcStatsTest` (`/proc/stat` deltas, kgsl percentage and devfreq `load` parsing on fixture
files, the caller's source list honoured), `MemInfoTest` (`MemTotal`, `MemAvailable`, a missing field), `LanguageRulesTest`
(choices from a translation list, the restore guard, the reopen flag once, `needsEnglish` for `en`, the pseudo-locales and an
untranslated `fr`, the log line), `SpeechModelsTest` (paths under `files/system/vru/`, `.part` resume, md5 refusal, the `.ok`
mark) and `ThemeTest` (Match system dark with Linux's provider, follows the provider on Android). In `cpp/` host tests
(item 2's ctest job): the Linux thermal reader on fixture zones.

### Device

Linux (RG ARC-D and ARC-S, thimsy-os):

1. Audio tab: Play alongside other apps is absent; Volume, Mute, Mono and Fast-forward sound apply at once in game.
2. Latency Low, Auto and Safe: 5 minutes of Super Mario 64 each, underruns from the session log; no crackle at Auto.
3. Hey You, Pikachu! with the English model downloaded on the device: with a USB or built-in microphone, a word is
   recognised; with none, the "No microphone" pop-up shows once and the game runs.
4. Volume keys and power key during a game: the firmware's volume and sleep work as without Joey64; Joey64 shows no volume
   pop-up and does not react to the keys in a capture.
5. Sleep with the power key in a game, wake after 30 s: the log shows `Resumed` with the gap; item 3's resume runs.
6. Stats overlay with Custom lines: Battery with percent, RAM, Load with CPU (and GPU if a source reads); nothing shows a
   made-up value; device-check note of which GPU source read on the 6.12 kernel.
7. Language: Chinese (Simplified), then Chinese (Traditional), then Match system with `LANG=zh_TW.UTF-8` and with `LANG=C`;
   text draws with no missing glyphs; a backup restored on Android keeps the choice.
8. Theme Match system is Dark.
9. ARC-D with a TV on HDMI, started docked: the TV safe area and dialogs; Screen orientation absent. Unplugged and started
   again: the handheld layout.
10. Screen orientation Portrait in the launcher and in a game: both turned a quarter; Landscape back.
11. ARC-S: no Wi-Fi interface reported if the hardware has none; RetroAchievements says offline as on Android.
12. Started with `JOEY64_SYSTEM_KEYS=joey64` and the firmware's own volume and brightness handling stopped: volume keys
    change the ALSA volume in 5% steps with Joey64's volume pop-up, brightness keys change the backlight, the power key
    does nothing in Joey64; without the variable, check 4's result.

Android (a handheld and, for 4, a TV or `files/dev_tv`):

1. Stats overlay lines as before (battery, temperature, RAM, CPU and GPU load on an Adreno device).
2. Hey You, Pikachu!: the microphone question at start, the "Microphone off" pop-up when declined, model download and
   resume after cancel.
3. Theme Match system follows the device's dark mode.
4. TV: TV layout and safe area as before.
5. Covers retry when the network comes back; RetroAchievements reconnects; the session log's battery line.
6. The screen stays on during a game.
7. Language (the shared `LanguageRules`): pick Chinese (Simplified), then English, then Match system on a device set to
   French: text, plurals and digits as before; the launcher reopens on Settings once; the session log's language line reads
   as before.

## Acceptance criteria

- [ ] `SystemServices.kt` seams exist with Android actuals wrapping today's code and Linux actuals in `:linuxApp`.
- [ ] No Linux actual grabs an input node, writes the mixer or the backlight unless `JOEY64_SYSTEM_KEYS=joey64`; with it,
      `SystemControls` steps the mixer and the backlight and never handles the power key.
- [ ] The Linux font fallback is one bundled full Noto Sans CJK face in one weight.
- [ ] `SpeechModels` and the two voice popups are shared; a model downloaded on one platform is used by the other.
- [ ] `LanguageRules`, `ProcStats` and `MemInfo` are in `shared/src/jvmCommonMain` and both platforms call them; no Linux
      file repeats their logic, and the thermal zones are read in one place (the host).
- [ ] libvosk for Linux aarch64 is fetched by md5 and loads on the ARC (log line `VRU:` without "not loaded").
- [ ] Every stats line either shows a measured value or is left out on the ARC-D and ARC-S.
- [ ] Host tests above pass in the fork's CI job; Linux device checks 1 to 10 and 12 pass on the ARC-D, 1 to 8 and 10 to 12 on
      the ARC-S; CI passes; Android checks 1 to 7 are recorded when run (plan open question 5: CI is the merge bar).

## Success criteria

- On a Linux handheld, sound settings, voice, battery and stats, sleep and wake, language, theme, docking and orientation
  behave as on Android, or are absent where the device cannot do them, never wrong.
- The firmware keeps its keys and its sleep; Joey64 never fights it.
- A card moved between platforms keeps the language, audio settings and speech models.

## Open questions

1. **Who owns volume, brightness and power keys.** Decided by Kristopher on 2026-12-21: (b), the firmware by default, as
   Android (`PadCapture.kt:35-37`), with Joey64's `SystemControls` taking volume and brightness when
   `JOEY64_SYSTEM_KEYS=joey64` is set by a firmware that has no handler (§5), since it changes nothing where a firmware
   owns the keys and makes Joey64 usable where none does. The option not taken was (a), the firmware always, with Joey64
   never grabbing or writing them.
2. **CJK font coverage.** Decided by Kristopher on 2026-12-21: (b), bundle one full CJK face (Noto Sans CJK, OFL, one
   weight), as Android draws any CJK text, game names included, since tofu in a Japanese game name is a visible defect
   and disk on the card is cheaper than RAM. The option not taken was (a), a CJK face cut to the glyphs of the zh-CN and
   zh-TW strings, with system fonts through fontconfig for anything else.
3. **Thermal fallback on Linux.** Decided by Kristopher on 2026-12-21: (a), hidden, as the port design decided (§3.2),
   for this item; the readings make the other option a small later change once trip points are seen on real devices. The
   option not taken was (b), showing the row and driving the existing governor from the sysfs trip points of §6.
4. **Docked switch timing.** Decided by Kristopher on 2026-12-21: (a), TV layout decided when the shell starts, taking
   effect at the next start after plugging in, since one game runs per process and Android TV does not change mode while
   running. The option not taken was (b), moving to the external display and relaying out live on hotplug, which needs
   item 3's surface recreation and a KMS mode change on hotplug.
5. **Screen orientation on Linux.** Decided by Kristopher on 2026-12-21: (a), keep the row, matching Android: the shell
   draws the scene turned and item 11 the game, since the shell already turns the ARC's portrait panel, so Portrait costs
   only a second turn. The option not taken was (b), hiding the row because panels are fixed.
