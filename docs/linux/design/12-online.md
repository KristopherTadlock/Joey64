# Online on Linux: RetroAchievements, netplay, data feeds, reports, updater

> Design only. Item 12 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

## Problem

Everything Joey64 does over the network is Kotlin in `:app` that reaches Android through `Context` (preferences, files), `ConnectivityManager`, `WifiManager`, `MediaPlayer`, `ApplicationExitInfo`, `Build` and broadcast receivers. The HTTP itself is `java.net.HttpURLConnection` and the native halves (rcheevos, the netplay server, UPnP and NAT-PMP) are portable C++. Evidence on `refactor/shared-architecture` at 7309701:

- **RetroAchievements.** `RaBridge` (`app/.../achievements/RaBridge.kt`) is the Kotlin half of the host's rc_client: `serverCall` does each rcheevos request over HTTP and answers through JNI (`:442`), events arrive as JSON in `onEvent` (`:588`). `init` takes a `Context` (`:108`), registers a `ConnectivityManager` callback to sign in again and send waiting unlocks when the network returns (`:128`), and loads the account from `SignInStore` (`:138`), sealed with the Android Keystore. The User-Agent names Android: `agentFor` builds `"Joey64/$app (Android $android) mupen64plus_next_libretro/$core $clause"` (`:661-662`). `RaBadges`, `RaCache`, `RaGameList`, `RaLeaderboards`, `RaLibraryFetch`, `RaPopups`, `RaSettings`, `RaUnlockQueue` use `Context` only for files and preferences. `OfflineUnlocks.kt` is already shared.
- **Hardcore.** `RaHardcore.available` is `APPROVED || (BuildConfig.DEBUG && File(filesDir, "dev_hardcore").exists())` (`RaHardcore.kt:35`); debug builds also switch it mid-game by `adb shell am broadcast -a com.joeysretro.joey64.HARDCORE` (`MainActivity.kt:5870`, `:5889`). The port design asks for this path to be redesigned for Linux, with the unknown-emulator warning kept (§3.2 row "RA leaderboards/subsets/unlock sounds/hardcore gating"; the warning's switch is `RaPopups.kt:173-174`).
- **RAOfflineProxy.** `RaProxyStatus` watches the proxy app's content provider with a `ContentObserver` (`RaProxyStatus.kt:21`, `:66`); `RetroAchievementsHostOverrideReceiver` takes an exported broadcast (`AndroidManifest.xml:122-130`). D6: no RAOfflineProxy on Linux.
- **Unlock sound.** `UnlockSound.play` and `importOwn` use `MediaPlayer` (`UnlockSound.kt:41`, `:53`, `:98`); the bundled sounds are `res/raw/unlock_{chime,coin,ping}.wav`.
- **Netplay.** `PlayTogether` sends LAN beacons on UDP 45000 (`netplay/PlayTogether.kt:38`), opens rooms on 45000-45007, takes a `WifiManager.MulticastLock` (`:135`) and a low-latency `WifiLock` (`:121`). `RoomList` talks to the rooms worker (`RoomList.kt:28`). `RouterAddress` reads the default gateway from `ConnectivityManager` for NAT-PMP, "since Android's main route table that libnatpmp reads has none" (`RouterAddress.kt:7-12`, `:14-20`). The player's model comes from `Build.MODEL` and `Build.MANUFACTURER` (`launcher/LibraryModel.kt:1623-1626`), the default name from `Settings.Global "device_name"` (`:1613`). Rooms need joey64-core: the host looks up `joey64_netplay_rb_*` and `joey64_netplay_abort` in the core (`cpp/libretro_host.cpp:2110-2119`, `:4329`) and the core reads `N64_NETPLAY` itself (`:3801-3808`); a stock core (D2) has neither.
- **Box art and feeds.** `ScreenScraper` is shared but gets its developer login from `BuildConfig.SS_DEV_ID`/`SS_DEV_PASSWORD` through `AndroidShell.install` (`app/.../JLog.kt:26-28`; `app/build.gradle.kts:119-120`). `JoeyCovers`, `CheatLists`, `StateRequests`, `GpuSwitches`, `GpuOrder` fetch joey64-data files through `DataFeed` (shared), each with a debug-only base file in `files/`.
- **Reports.** `ReportSender` fills `ReportJson.Device` from `Build.MANUFACTURER`, `MODEL`, `SOC_MODEL`, `SDK_INT`, `BOARD`, `HARDWARE` and the display (`reports/ReportSender.kt:166-170`, `:621-626`); the GPU name from `probeVulkan` while no game runs (`:92-95`). Crash causes come from `ApplicationExitInfo` and tombstones (`LogFiles.kt:158-187`, `ReportSender.kt:488-494`). `DeviceModes` reads maker speed modes from `Settings.System` (`reports/DeviceModes.kt:21`). Report text is cleaned of paths by a regex that knows Android's roots (`ReportSender.kt:530`).
- **Share logs.** `LogFiles.zip` writes `cache/share/joey64-logs-<time>.zip` (`LogFiles.kt:212`) and Settings hands it to `AndroidShareService` (`launcher/screens/SettingsScreen.kt:541`).
- **State requests.** `StateRequests.awaitQuit` waits for the host's `meta.json` with an `android.os.FileObserver` (`staterequest/StateRequests.kt:169`); `StateUpload` posts the state (`StateUpload.kt:135-155`).
- **Updater.** `AppUpdates` reads GitHub releases of `JoeysRetroHandhelds/joey64` (`launcher/update/AppUpdates.kt:38`, `:133`), downloads an APK (`:161`) and hands it to `PackageInstaller` (`:239-249`); `Releases.parse` only accepts an asset named `Joey64-<version>.apk` (`shared/.../update/Releases.kt:15`). D6: notify only on Linux.
- **Connectivity.** `LibraryModel` registers a default-network callback to retry box art (`LibraryModel.kt:93-97`, `:497`) and asks `NET_CAPABILITY_INTERNET` (`:522-525`).

## Goal

On a Linux handheld every online feature Joey64 has on Android works the same way, from the same shared code, against the same servers (Open question 1, decided: Joey64's own report, log, state and room servers included): RetroAchievements with offline unlocks, Hardcore gating, leaderboards, badges and unlock sounds; netplay rooms, LAN discovery and router port opening wherever the core supports rooms; box art, covers, cheat lists and data feeds; opt-in reports, whole logs, share logs and state requests; and an update check that tells the user a newer build exists, inside a firmware image too, read from the fork's releases that carry the Linux tarballs (Open questions 2 and 3, decided). Rows with no Linux backend (RAOfflineProxy, installing an update) are hidden. What Linux sends is listed endpoint by endpoint below.

## Shared core and platform layers

Almost all of this item is a move: the RetroAchievements client, netplay rooms and discovery, box art and feeds, reports, state requests and the update check are plain Kotlin over `HttpURLConnection` and the portable host, so they go to `shared/src/jvmCommonMain` and both platforms run one copy. The platform layers are the seams of section 1, and each holds only the operating-system call behind it: network state, device identity, playing a sound file, the Wi-Fi locks, crash history and installing an update.

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| RetroAchievements client, badges, cache, lists, leaderboards, pop-ups, settings, unlock queue, Hardcore rules | `jvmCommonMain` `achievements/*`; rcheevos in the portable host | none | none | nothing platform-specific |
| User-Agent | `jvmCommonMain` `agentFor(app, os, core, clause)` | passes `"Android <release>"` through `DeviceInfo.os` | passes `"Linux <release>"` | nothing platform-specific beyond the OS string |
| Dev Hardcore switch | `jvmCommonMain` `DevSwitches` and `RaHardcore.available` | `files/dev_<name>` | `--dev` flag or `JOEY64_DEV` | how a debug flag reaches the process |
| RAOfflineProxy | none | `RaProxyStatus`, the override receiver | none (D6) | another Android app's content provider and broadcast |
| Unlock sounds | `jvmCommonMain` `UnlockSound` over `SoundPlayer` | `MediaPlayer` | host `playEffect` with vendored decoders, mixed into SDL audio | Android's `MediaPlayer` decodes every format a user may have imported there (AAC among them), which the vendored decoders do not; Linux has no system player |
| Network state | `NetworkState` interface; every caller shared | `ConnectivityManager` callbacks | `/sys/class/net` and `/proc/net/route` poll | OS network APIs |
| Device identity | `DeviceInfo` interface; report and netplay callers shared | `Build.*`, `Settings.Global`, `Settings.System` | device tree, DMI, `uname`, governors | OS APIs |
| Netplay rooms, LAN discovery, router address | `jvmCommonMain` `netplay/PlayTogether.kt`, `RoomList.kt`, `RouterAddress.kt`, `NetplayScreens.kt`; host server, UPnP, NAT-PMP | `NetLocks`: multicast and low-latency Wi-Fi locks | `NetLocks` no-op | Wi-Fi locks are Android API |
| Box art, covers, cheat lists, feeds | `jvmCommonMain` `launcher/boxart/*`, `cheats/CheatLists.kt`, `DataFeed` | none | none | nothing platform-specific |
| Reports, whole logs | `jvmCommonMain` `reports/*` | none | none | nothing platform-specific |
| Crash evidence | `jvmCommonMain` `CrashEvidence` over `ExitHistory` | `getHistoricalProcessExitReasons`, tombstones | item 3's `exits.json` and crash marker | where the OS records how a process ended |
| Share logs | `jvmCommonMain` `LogFiles.zip`, `ShareService` seam | share sheet | save to a chosen folder (item 4, item 6) | OS share APIs |
| State requests | `jvmCommonMain` `staterequest/*` and the `FileWatch` implementation over `java.nio.file.WatchService` | none | none | nothing platform-specific (section 1) |
| Update check | `jvmCommonMain` check part of `AppUpdates`, `Releases`, `UpdatePopups.kt`, over `UpdateTarget` | `UpdateTarget` with the APK pattern; download, `PackageInstaller`, `UpdateStatusActivity` | `UpdateTarget` with the tarball pattern and the fork's release feed, `canInstall` false | installing a package is OS-specific (D6) |
| Popups of this item | `jvmCommonMain` `UpdatePopups.kt`, `ReportsPopups.kt`, `StateRequestPopup.kt` on item 6's popup host | none | none | nothing platform-specific |
| TLS check | none | none | `linuxApp` `TlsReachTest.kt` | only the trimmed JRE needs checking |

Shared-core share: an estimate from the move lists of sections 2 to 8. About 40 files move to `jvmCommonMain` (11 RA files, 4 netplay files, 6 box-art and cheat-list files, 9 report files, the state-request files, the update check and 3 popup files), several thousand lines; the Android layer is the seam actuals wrapping today's code, `RaProxyStatus`, the receiver, the installer and `UpdateStatusActivity`; the Linux layer is the `NetworkState`, `DeviceInfo`, `SoundPlayer`, `ExitHistory` and `UpdateTarget` actuals, roughly 500 lines, plus about 300 lines of host `playEffect` and its vendored decoders. Roughly 85% shared.

## Scope

- Moving `achievements/*` (except `RaProxyStatus` and the receiver), `netplay/PlayTogether.kt`, `RoomList.kt`, `RouterAddress.kt`, `cheats/CheatLists.kt`, `launcher/boxart/{BoxArt,JoeyCovers,CoverMirror,CoverImages,BoxArtFixes}.kt`, `reports/*`, `staterequest/*` and the check part of `launcher/update/*` into `jvmCommonMain`.
- New seams: `NetworkState`, `DeviceInfo`, `SoundPlayer`, `FileWatch`, `UpdateTarget`.
- The Linux actuals of those seams in `:linuxApp`.
- The netplay screens (`NetplayScreens.kt`) and this item's popups (`UpdatePopups.kt`, `ReportsPopups.kt`, `StateRequestPopup.kt`) moved to shared code on item 6's popup host.
- Hardcore activation on Linux; the RA User-Agent for Linux.
- The endpoint list and Linux's request contents.
- The Android side of the moves, with its device check list.

## Not in scope

- The credential store (RA token at rest) and build info (versions, debug flag, ScreenScraper login): item 4. This item calls them.
- Settings › RetroAchievements and other Settings rows, including hiding the Offline unlocks choice and the update rows: item 8 (this item names the rows).
- Per-game Achievements and box art pages: item 7. In-game pop-ups, challenge badges and the net chip drawing: item 10. RA and netplay inside a running game (start, hardcore reset, pause wait): item 9.
- The native host's rcheevos, netplay server, UPnP and NAT-PMP builds: item 2.
- Speech model downloads (`voice/SpeechModels.kt`, joey64-data `vru/`): item 13; it uses `DataFeed` and `NetworkState` from here.
- The trimmed JRE's module list and the tarball: item 14 (this item states what TLS needs from it).
- Wi-Fi setup and state display: item 13 and the firmware.

## Proposed design

### 1. Seams

All in `shared/src/commonMain/.../platform/`, Android actuals wrapping today's code, Linux actuals in `linuxApp/src/main/kotlin/.../platform/`:

```kotlin
interface NetworkState {                     // LibraryModel.kt:93-97, :522-525; RaBridge.kt:128
    fun online(): Boolean                    // an internet-capable network is up now
    val changes: kotlinx.coroutines.flow.Flow<Boolean>   // emits on each change; true = came up
    fun gateway(): String?                   // default IPv4 gateway (RouterAddress)
}
interface DeviceInfo {                       // Build.* users: ReportSender, LibraryModel, RaBridge, LogFiles
    val maker: String?; val model: String?; val soc: String?; val board: String?; val hardware: String?
    val os: String                           // "Android 14" or "Linux 6.6.58"
    val androidSdk: Int?                     // null on Linux
    fun speedModes(): Map<String, String>    // DeviceModes.read
    fun deviceName(): String?                // Settings.Global device_name; null on Linux
}
interface SoundPlayer {                      // UnlockSound
    fun play(file: java.io.File?, bundled: String?, gain: Float)
    fun stop()
    fun canPlay(file: java.io.File): Boolean // importOwn's check
}
interface FileWatch {                        // StateRequests.awaitQuit; one shared implementation (below)
    fun awaitRename(dir: java.io.File, name: String, maxMs: Long, ready: () -> Boolean): Boolean
}
```

- **NetworkState on Linux.** A background coroutine reads `/sys/class/net/*/operstate` and `/proc/net/route` every 5 s while a Joey64 process runs. Online is "an interface other than `lo` is `up` and the main table has a default route"; `gateway()` is that route's gateway (the hex field, little-endian). No netlink, no DNS probe: Android's capability flag is not a reachability test either, and every caller already copes with a failed request.
- **DeviceInfo on Linux.** `maker` and `model` from `/sys/firmware/devicetree/base/model` (split at the first space when the first word is a known maker, else `maker` null), falling back to `/sys/class/dmi/id/{sys_vendor,product_name}`; `soc` and `board` from `/proc/device-tree/compatible` (the last entry is the SoC, the first the board); `hardware` null; `os` from `uname` release; `speedModes()` reads the CPU and GPU governors (`/sys/devices/system/cpu/cpufreq/policy*/scaling_governor`, `/sys/class/devfreq/*/governor`) as `cpu_governor`, `gpu_governor`, read only, as `DeviceModes` reads only. `LogFiles`' session header uses the same fields.
- **SoundPlayer on Linux.** A host call, `NativeBridge.playEffect(path: String, gain: Float)`, decodes WAV, Ogg Vorbis, MP3 and FLAC with single-file public-domain or MIT-0 decoders vendored in `cpp/third_party/` (`dr_wav`, `dr_mp3`, `dr_flac`, `stb_vorbis`) and mixes the result into item 2's SDL audio output after the game's samples, at the gain `UnlockSound` already computes (`(v/100)^2`). In launcher mode (Settings' preview) the host opens a short-lived SDL audio device for the one sound. `canPlay` decodes the first frame. A user's own sound Android took but Linux cannot decode (AAC, for instance) plays nothing and logs once; the Settings row says nothing new, since the file is the user's.
- **FileWatch on both platforms.** One implementation in `jvmCommonMain`, `platform/WatchFileWatch.kt`: `java.nio.file.WatchService` (inotify) on the ring folder, `ENTRY_CREATE` for `meta.json` (a rename into place is a create), keeping today's order of reading after the watch starts (`StateRequests.kt:172-177`). Android has `java.nio.file` from API 26 and Joey64's `minSdk` is 29 (`app/build.gradle.kts:105`), so Android uses it too in place of `android.os.FileObserver` (`StateRequests.kt:169`); that its `WatchService` is inotify-backed is inferred, and Android check 5 confirms the state request still asks right after quit. This changes the design from a Linux actual beside Android's `FileObserver` to one shared implementation; the `FileWatch` interface stays only so a test can pass a fake. On Linux, re-exec (item 3) means the game process has ended before the launcher runs, so the first read usually finds `quitAt` and no wait happens.

### 2. RetroAchievements

- **Move.** `RaBridge`, `RaBadges`, `RaCache`, `RaGameList`, `RaLeaderboards`, `RaLibraryFetch`, `RaPopups`, `RaSettings`, `RaUnlockQueue`, `RaHardcore`, `UnlockSound` go to `shared/src/jvmCommonMain/.../achievements/` with `Context` replaced by item 4's app dirs and `KeyValueStore`. The file names under `files/ra/`, `files/sounds/` and the `ra` preferences keep their names (D7).
- **Network.** `RaBridge.init` subscribes to `NetworkState.changes` instead of the callback at `:128`; the same `signInAgain("back online"); sendLater(5_000)` runs on true.
- **Account.** `SignInStore` is item 4's credential store; `RaBridge` calls it as now. The password is never kept or logged.
- **Processes.** On Android the launcher and the game share one rc_client in one process. On Linux, game mode replaces the launcher process (item 3), so there is still one `RaBridge` at a time: game mode signs in with the kept token at start, as Android does after a `RestartActivity` restart, and unlocks with no answer go to `RaUnlockQueue`'s file, which the launcher sends once it is back (`sendUnsent`, `:522`).
- **User-Agent.** `agentFor(app, os, core, clause)` takes the OS string from `DeviceInfo.os`: `"Joey64/<version> (Linux 6.6.58) mupen64plus_next_libretro/<core> rcheevos/<version>"`. Android passes `"Android ${Build.VERSION.RELEASE}"`, so its string is unchanged. `<core>` is read from the bundled core's record by today's `coreVersionOf` (`RaBridge.kt:653-659`: `v<version>` for a `rel-` branch, else the commit's 7 characters). Item 14 writes `core-version-linux.txt` for joey64-core at the branch and commit of Android's `core-version.txt` (plan open question 4), so the field is joey64-core's commit, the same one Android sends for that release; on the stock-core fallback build it is that core's commit.
- **Hardcore on Linux.** `RaHardcore.available` becomes `APPROVED || (BuildInfo.debug && DevSwitches.on("hardcore"))`. `DevSwitches` reads the dev flags of the process: on Android, `files/dev_<name>` as today; on Linux, `--dev hardcore` on the `joey64` command line or `JOEY64_DEV=hardcore` in the environment of a debug tarball, carried into game mode across the re-exec by item 3. No file switch, no broadcast. Mid-game changes use the pause menu's Hardcore row (item 10), which exists for everyone once Hardcore is available. Release tarballs ignore the flag. The unknown-emulator warning, its pop-up and its Off switch stay as they are (`RaPopups.kt:173-174`).
- **RAOfflineProxy.** Not built on Linux: no `RaProxyStatus`, no receiver. `OfflineBy.Proxy` read from a restored `ra` preference is treated as `OfflineBy.Joey64` for the route (`OfflineRoute.of`) and left stored. Item 8 hides the Offline unlocks choice and keeps its value line ("Joey64 · 2 waiting").
- **Badges and pictures** go through item 4's image codec.

### 3. Netplay

- **Move.** `PlayTogether`, `RoomList`, `RouterAddress` and `NetplayScreens.kt` move to shared code. `PlayTogether` takes a small `NetLocks` (Android: the multicast lock and the low-latency Wi-Fi lock as today; Linux: no-op, since Linux delivers broadcast and multicast to an open socket without a lock).
- **Who you are.** `LibraryModel.netplayMe` builds `Me(name, DeviceInfo.model)`. The default name is the RA name, else `DeviceInfo.deviceName()` (null on Linux: there is no user-set device name, and the hostname is the firmware's), else the model.
- **Router.** `RouterAddress.set` sets `N64_NETPLAY_GW` from `NetworkState.gateway()` (Linux: `/proc/net/route`), so the log line and the env are the same as on Android even though libnatpmp could read the table itself on Linux.
- **Sockets.** UDP 45000 for beacons and the room ports 45000-45007 (UDP and the TCP lobby) are plain Java sockets and the host's server; nothing is Android-specific. A firmware firewall would block them; none is assumed (port design §7.1's reference image), and the room screen's existing "no room port free" line covers a refused bind.
- **When rooms exist.** Rooms need the core's netplay protocol. The host cannot ask the core, so the launcher reads the bundled core's exported symbols with `CoreFeatures` (item 11, section 10): `netplay` is true only when the core exports `joey64_netplay_abort` and `joey64_netplay_rb_window`. joey64-core exports both (`cpp/libretro_host.cpp:2110`, `:4329` find them by `dlsym`), so with the core Linux bundles (plan open question 4) it is true and rooms, LAN discovery and router port opening work as on Android. On the stock-core fallback build (item 14) it is false: the Play together entry points (library and game page, item 7; Netplay name row, item 8) are hidden, a frontend launch with netplay arguments starts the game alone with the log line "this core has no netplay rooms", and `N64_NETPLAY`/`N64_NETPLAY_SERVE` are never set. Rollback and adaptive delay are host plumbing over the same exports and follow the same flag.

### 4. Box art, covers, cheat lists, data feeds

- `BoxArt`, `JoeyCovers`, `CoverMirror`, `CoverImages`, `BoxArtFixes`, `CheatLists` move to shared code; image decoding through item 4's codec; the data folder's `boxart/` and `cheats/` keep their layout (D7).
- `ScreenScraper`'s scrambled login is installed by `:linuxApp` from item 4's build info, which reads the same `screenscraper.devId` and `screenscraper.devPassword` local properties at build time and scrambles them with the same key (`ScreenScraper.kt:22`). A build without them leaves `ScreenScraper.usable` false, as an Android build without them does.
- `DataFeed` is already shared. On Linux it serves `JoeyCovers`' index, `CheatLists`' index and lists, `StateRequests`' wanted list and `GpuSwitches`' `switches.json`. `GpuOrder`'s `drivers/order.json` is never fetched on Linux (no drivers, D6). `PipelineRecords` is debug-only on both.
- Debug base files (`files/dev_*_base`) stay the debug override on both platforms.
- `LibraryModel`'s box-art retry subscribes to `NetworkState.changes` (item 7 moves `LibraryModel`; this item supplies the seam).

### 5. Reports, whole logs, crash evidence

- **Move.** `Reports`, `ReportSender`, `SessionLogs`, `CrashEvidence`, `DeviceModes`, `ImportRecords`, `LibraryRecords`, `StartFailRecords`, `SteadyPlay` go to shared code. The consent, the daily limit, the event format and `Tombstone` (already shared) are unchanged.
- **Device block.** `ReportSender` fills `ReportJson.Device` from `DeviceInfo` and the display seam (item 3): on Linux `maker`, `model`, `soc`, `board` as section 1, `hardware` absent, `android` absent (the field is only written for 21-99, `Reports.kt:360`), `screenW`/`screenH` from the panel mode, `dpi` from the DRM connector's size when known, `gpu`/`driver` from the last game's `probeVulkan` result in the `device` prefs (`report_gpu`, `report_driver`), and `gl`/`glVersion` from item 11's `probeGl` when there is no Vulkan. No new field is added: the reports server keeps only the device fields it names and drops any other (`server/reports/src/validate.js:302-327`), so an `os` field would never be stored. A Linux report is the one with board and SoC from the device tree and no `android` value, which the server takes as missing (`validate.js:40-41`, `:316`).
- **Path cleaning.** `cleanText`'s root list (`ReportSender.kt:530`) gains `media|run|root|userdata|roms|opt`, and the data folder's and ROM folders' own paths are replaced first, whatever they are. On Android this masks more and changes no other text.
- **Crash evidence.** No `ApplicationExitInfo` or tombstones on Linux. `CrashEvidence` takes a list of `Exit` from a `ExitHistory` seam: Android reads `getHistoricalProcessExitReasons` as now; Linux reads item 3's exit record (the wrapper that sees a game-mode process end writes `files/logs/exits.json`: pid, log name, time, exit code or signal) and, when item 3's crash guard wrote one, the crash marker `files/logs/<log name>-crash.txt` (signal, fault address, backtrace), which fills `summary` and `frames` the way `Tombstone.summary` does. Categories map: a signal is `native crash`; exit code 137 or `SIGKILL` with the kernel's OOM line in the marker is `low memory`; a planned restart exit code (item 14's table) is `planned`.
- **Whole logs** (`SessionLogs.uploadReady`, `POST /v1/log`) are unchanged.

### 6. Share logs

`LogFiles.zip` is unchanged. The Settings action calls the shared `ShareService` (`platform/Seams.kt`) instead of `AndroidShareService` directly. On Linux, item 4's `ShareService` actual is "save to a chosen folder": item 6's browser opens in save mode at the data folder, the zip is copied there as `joey64-logs-<time>.zip`, and a pop-up says where it went. Nothing is sent anywhere.

### 7. State requests

`StateRequests` and `StateUpload` move to shared code; `awaitQuit` uses `FileWatch`. The wanted list, the two checks, the popup text and the upload's form fields (`md5`, `kind`, `app`, `state`, `save`, `StateUpload.kt:153-155`) are unchanged.

### 8. Updater: check and notify

- `AppUpdates` splits: the check (`check`, `checkDue`, `retryWait`, `skip`, `testing`, `justUpdated`, `notes`) moves to shared code over an `UpdateTarget`:

```kotlin
interface UpdateTarget {
    val installed: String                  // build info's version
    val feed: String                       // build info's release feed: Android today's FEED; Linux the fork's (section 8)
    val assetPattern: Regex                // Android: Joey64-<v>.apk; Linux: joey64-<v>-linux-aarch64.tar.zst or .tar.gz (item 14's names), ignoring case as today
    val canInstall: Boolean                // Android true (not Play); Linux false
}
```

  `Releases.parse` takes the pattern instead of its fixed `ASSET` (`Releases.kt:15`); Android passes today's, so it is unchanged.
- **Linux behaviour.** The check runs on the same schedule (fresh start, then every 15 minutes in the library, the same back-off). A newer release with a Linux asset shows the update pop-up with its version and release notes and one action, "OK", plus a line saying how this install is updated: "Download it from the release page on a computer" (new string). No download, no install, no `UpdateStatusActivity`. Skip this version and Testing builds work as on Android. `justUpdated` still shows the "Updated to ..." toast after the user installs a new tarball.
- **Feed.** The repository the check reads is a build-info value (Open question 2, decided). Android's builds keep today's `https://api.github.com/repos/JoeysRetroHandhelds/joey64` (`AppUpdates.kt:38`), so Android is unchanged. Linux tarball builds set it to the fork's releases, `https://api.github.com/repos/KristopherTadlock/joey64`, which carry a Linux tarball for every tagged version from the first release on (item 14, its open question 1, decided). The debug override `files/dev_update_feed` (`AppUpdates.kt:110-114`) works on both.
- **Firmware images.** There is no marker file and no launch flag that turns the check off (Open question 3, decided). A Joey64 installed by a firmware package, thimsy-os's included (item 15), checks the same feed and shows the same notify-only pop-up and About rows as a tarball a user unpacked; the firmware still decides which version its image carries.

### 9. Endpoints and what Linux sends

| Endpoint | Android source | Request | Linux difference |
|---|---|---|---|
| `https://retroachievements.org/dorequest.php` (rc_client: login, game data, sessions, unlocks, leaderboards, pings) | `RaBridge.serverCall` `:442`; `sendUnsent` `:522` | form POSTs built by rcheevos; User-Agent | User-Agent's OS part `Linux <release>` and joey64-core's commit (the fallback build's own commit when that ships) |
| same, `r=systemgames&s=2` | `RaGameList.kt:61` | game list for the library's RA marks | none |
| same, `r=achievementsets`, `r=unlocks` | `RaLibraryFetch.kt:67`, `:71` | per-game sets and unlocks at import | none |
| `https://media.retroachievements.org/...` (badges, avatar) | `RaBadges.kt:68`, `RaBridge.kt:362-372` | GET | none |
| `https://api.screenscraper.fr/api2/jeuInfos.php`, `jeuRecherche.php`, `mediaJeu.php` | `ScreenScraper.kt:20`, `:59`, `:68`; `BoxArt.kt:310-312` | dev login, `softname=joey64`, md5, CRC, size, file name | none (the login comes from item 4's build info) |
| `https://raw.githubusercontent.com/JoeysRetroHandhelds/joey64-data/release/boxart/index.tsv` and covers | `JoeyCovers.kt:73-74` | GET, `User-Agent: Joey64/<v>` | none |
| `.../release/dist/index.json`, `dist/<src>/<key>.json` | `CheatLists.kt:178`, `:217-218` | GET, ETag | none |
| `.../release/wanted/wanted.json` | `StateRequests.kt:338-339` | GET, ETag | none |
| `.../release/drivers/switches.json` | `GpuSwitches.kt:91` | GET, ETag | none |
| `.../release/drivers/order.json` | `GpuOrder.kt:92` | GET, ETag | never fetched (D6) |
| `.../release/vru/...` | `SpeechModels.kt:53` | model downloads | item 13 |
| `https://joey64-reports.joeysretrohandhelds.workers.dev/v1/report` | `ReportSender.kt:32`, `:297` | JSON: install id, app, core, device block, events | device block per section 5 |
| same, `/v1/log?id=<id>` | `SessionLogs.kt:118` | gzipped cleaned log | Linux log text |
| same, `/v1/state` | `StateUpload.kt:135` | multipart: md5, kind, app, state, save | none |
| `https://joey64-rooms.joeysretrohandhelds.workers.dev/rooms` GET, POST, `DELETE /rooms/<id>` | `RoomList.kt:68`, `:117`, `:110`; secret header `:128` | room id, secret, name, device, game, md5, players, code | `device` is `DeviceInfo.model`; only with `CoreFeatures.netplay` |
| `https://api.github.com/repos/<feed>/releases/latest` (or `?per_page=20`) | `AppUpdates.kt:38`, `:133` | GET | feed is the fork's, `KristopherTadlock/joey64` (section 8); no asset download |
| LAN: UDP broadcast to port 45000; room ports 45000-45007 | `PlayTogether.kt:38`, `:228-242` | beacon (port, host name, device, game, md5, players, code) | `device` from `DeviceInfo` |
| Router: UPnP (SSDP multicast) and NAT-PMP to the gateway | `cpp/upnp.cpp`; `RouterAddress.kt` | port mapping | gateway from `/proc/net/route` |

### 10. TLS and the trimmed JRE

Every endpoint above is HTTPS through `HttpURLConnection`. Item 14's trimmed JRE must keep `lib/security/cacerts` (part of `java.base`) and the elliptic-curve provider (`jdk.crypto.ec` on JDK 17 to 21; inside `java.base` from JDK 22, inferred), without which handshakes with Cloudflare-fronted and GitHub hosts fail. This item adds `linuxApp/src/test/.../TlsReachTest.kt`, run by item 14's check against the trimmed JRE: one HEAD or GET to each host in section 9 (skipped offline) and a handshake-only test against a local server with an ECDSA certificate.

## Dependencies

- PR 1: `DataFeed`, `ScreenScraper`, `OfflineUnlocks`, `RaLists`, `Releases`, `Tombstone`, `NetStats`, the netplay helpers already shared; `ShareService`, `UrlOpener`.
- Item 2: rcheevos, the netplay server, UPnP and NAT-PMP on Linux; `playEffect` lives in its SDL audio backend.
- Item 3: game-mode re-exec, the exit record and crash marker, dev flags across the re-exec, the display seam.
- Item 4: credential store, build info (version, debug, ScreenScraper login, update feed), app dirs, `KeyValueStore`, image codec, `ShareService` and `UrlOpener` actuals.
- Item 6: popup host, folder browser in save mode. Item 7: the library and game page entry points. Item 8: the RA, About and update rows. Item 9: RA and netplay in game.
- Item 11: `CoreFeatures`, `probeGl`.
- Plan open question 4: joey64-core as the bundled core, built from its public repository (item 14). Rooms stay hidden only on the stock-core fallback build.
- Item 13: Speech models, Wi-Fi state. Item 14: the JRE modules, `core-version-linux.txt` for joey64-core (or the stock-core fallback build), the tarball asset names, the exit-code table, and the fork's releases that carry a Linux tarball for every tagged version (the update feed of section 8).

## Risks

- **Linux clients on Joey64's servers.** Linux builds add a new kind of client to Joey64's reports, rooms and state servers, as Kristopher decided (Open question 1). The reports server accepts a device block with no `android` value (`server/reports/src/validate.js:40-41`, `:316`), so nothing is refused; tools that group reports by Android version will show Linux reports with none (inferred; device check 10 records what the server stores).
- **RetroAchievements' view of a new OS.** RA's emulator recognition goes by the client name; a Linux User-Agent is assumed to be accepted as Joey64 (inferred). Device check 3 confirms no unknown-emulator warning appears in Casual.
- **No Wi-Fi low-latency lock.** Handheld Wi-Fi power saving can add tens of milliseconds to netplay; Linux has no unprivileged equivalent of `WIFI_MODE_FULL_LOW_LATENCY`. The net chip's ping shows it; item 13 may expose power save through the firmware.
- **Crash evidence depends on item 3.** Without a crash marker, Linux reports say "native crash" with a signal and no frames.
- **Moves change Android.** RA, netplay, reports, state requests and the update check move; the Android check list covers each.

## Testing

### Host

- `shared/src/jvmTest/.../achievements/AgentTest.kt`: `agentFor` with `"Android 14"` gives today's string; with `"Linux 6.6.58"` the Linux one.
- `RaHardcoreTest.kt`: `available` for approved, debug with and without the dev switch, release with the switch.
- `OfflineRouteLinuxTest.kt`: a stored `Proxy` routes as Joey64 on Linux and stays stored.
- `linuxApp/src/test/.../LinuxNetworkStateTest.kt`: fixture `/proc/net/route` and `operstate` trees: up with default route, up without, only `lo`, gateway parsing.
- `LinuxDeviceInfoTest.kt`: device-tree fixtures (an RK3566 handheld, a board with no model), DMI fallback, governors.
- `ReportDeviceTest.kt`: a Linux `DeviceInfo` gives a device block with no `android`, `hardware` absent, `gl` only without Vulkan; `cleanText` masks `/media/...`, `/userdata/...` and the data folder path.
- `CrashEvidenceLinuxTest.kt`: exit records and crash markers to `Exit` (signal, OOM kill, planned restart, no marker).
- `ReleasesAssetTest.kt`: the Android pattern unchanged; the Linux pattern picks `Joey64-0.3.0-linux-aarch64.tar.gz`; a release with only an APK is not newer on Linux.
- `UpdateTargetTest.kt`: the Linux target's feed is the build-info value (the fork's releases) and Android's is today's `FEED`; `canInstall` false gives the notify-only pop-up model; no setting or file stops the check.
- `NetplayGateTest.kt`: with `CoreFeatures.netplay` false the room entry points are off and no netplay env is set.
- `FileWatchTest.kt` (shared, in `shared/src/jvmTest`): a rename into place ends the wait; a timeout returns false; a rename between the first read and the watch is not missed.
- `TlsReachTest.kt` as section 10.
- Host C++ (item 2's runner): `play_effect_test` decodes each bundled WAV and an Ogg, MP3 and FLAC fixture to the expected sample counts.

### Device

Linux, RG ARC-D and ARC-S with thimsy-os, on Wi-Fi:

1. Sign in to RetroAchievements; the account block shows the avatar; quit and reopen: still signed in (credential store).
2. A game with a set: unlock pop-up with each unlock sound (Chime, Ping, Coin, an own OGG file), at the set volume, mixed over the game's sound.
3. No unknown-emulator warning pop-up beyond what Android shows in Casual; the log's User-Agent names Linux.
4. Turn Wi-Fi off, earn an unlock, quit: Offline unlocks shows "Joey64 · 1 waiting"; Wi-Fi on: it is sent within a minute and the line clears.
5. Leaderboards list and a submission; badges cached and shown offline.
6. Debug tarball with `--dev hardcore`: the Hardcore row appears; a release tarball with the flag: it does not.
7. Box art for a fresh library (ScreenScraper and Joey64 covers); Wi-Fi off during a scan, then on: the retry starts by itself.
8. Cheat list download for a game.
9. With joey64-core (the core item 14 bundles): an ARC-D hosts a public room, an Android device joins by the list and by code, LAN discovery shows the room on a second Linux device, the router mapping is logged, and an ARC-D joins a room an Android device hosts. With the stock-core fallback build: no Play together entries anywhere.
10. Reports on: a session report reaches the server and the whole log follows; the device block as section 5, stored with no Android version.
11. Kill game mode with `SIGSEGV` and `SIGKILL`: the next report's diagnostics say native crash and killed.
12. Share logs saves a zip into a chosen folder; it opens on a computer.
13. A wanted game played three minutes in 3D: the state request asks after quit; Yes uploads.
14. With a newer release carrying a Linux tarball on the fork's releases: the pop-up shows with notes and no download; Skip hides it. The same on the thimsy-os image's packaged Joey64 (item 15): the check runs and the rows show.

Android (Odin 2 Portal or Thor):

1. RA sign-in, unlocks, sounds, offline queue, leaderboards, RAOfflineProxy route and host-override nudge unchanged.
2. Netplay room host and join, LAN discovery with the multicast lock, public list.
3. Box art, covers, cheat lists, feeds.
4. Reports, whole logs, a native crash's tombstone summary; share logs opens the share sheet.
5. State request ask (right after quit, through the shared `FileWatch`) and upload; updater check, download and install.

## Acceptance criteria

- [ ] The listed RA, netplay, box art, reports, state request and update-check files are in `jvmCommonMain`; `:app` keeps only `RaProxyStatus`, the receiver, `UpdateStatusActivity`, the installer and the seams' Android actuals.
- [ ] `NetworkState`, `DeviceInfo`, `SoundPlayer`, `UpdateTarget` exist with Android and Linux actuals, and `FileWatch` has one shared implementation used by both; no shared file imports `android.*`.
- [ ] Linux shows no RAOfflineProxy choice and no install action; with joey64-core it shows the Play together entries and rooms work with Android devices; on the stock-core fallback build it shows no Play together entry.
- [ ] Hardcore on Linux needs `APPROVED` or a debug build's `--dev hardcore`; no file or broadcast switch exists on Linux.
- [ ] Every endpoint in section 9 is called only from shared code, and the table matches the code.
- [ ] The trimmed JRE passes `TlsReachTest`.
- [ ] Host tests pass; Linux device checks 1 to 14 pass on both ARC models (9 as far as the core allows); CI passes; Android checks 1 to 5 are recorded when run (plan open question 5: CI is the merge bar).

## Success criteria

- A player on an ARC signs in once, earns achievements online and offline, and sees them on retroachievements.org as from any Joey64.
- Box art, cheat lists and feeds arrive on Linux as on Android, and a Linux report can be told from an Android one and read by the same tools.
- No Linux row offers something Linux cannot do: no proxy, no installer, no rooms without a core that has them.

## Open questions

1. **Joey64's write endpoints from Linux builds.** Reports, whole logs, state uploads and public room listings go to Joey64's Cloudflare workers. Decided by Kristopher on 2026-12-21 ("Same as Android"): (a), Linux builds send to them exactly as Android does, with the device block of section 5, so Settings' Send reports and Ask for save states rows, the state-request ask and public rooms are on Linux as on Android. The plan's D8 still means that the design sends no code or pull requests upstream; using Joey64's servers is the exception Kristopher made (00-plan, decisions carried forward). The options not taken were (b), sending nothing to the workers with those rows hidden and rooms LAN-or-code only, and (c), workers Kristopher runs, named by a build-info address.
2. **Which release feed a Linux build checks.** Decided on 2026-12-21 by consequence of Kristopher's decisions on Open question 3 and item 14's open question 1: (b), the feed is a build-info value and Linux tarball builds point it at the fork's releases (`KristopherTadlock/joey64`), which carry the Linux tarballs. Kristopher chose to keep the check on Linux and to publish tarballs from the start, so the feed must be the fork's releases. The options not taken were (a), Android's feed (`JoeysRetroHandhelds/joey64`), which has no Linux asset, so the check would never offer anything, and (c), no update check on Linux.
3. **A marker that a firmware package manages updates.** Decided by Kristopher on 2026-12-21 ("Keep update check"): (a), no marker file and no launch flag; every Linux install of Joey64 checks and notifies, the thimsy-os image's package included (item 15). The options not taken were (b), a marker file a firmware package installs, after which Joey64 skips the check and hides the rows, and (c), a launch flag `--updates-managed` doing the same.
