# Joey64 on Linux: shared-architecture design

Status: design, decisions resolved 2026-12-19 (see §10.1), reviewed in
three rounds before any implementation code. Written against upstream
`JoeysRetroHandhelds/Joey64` `main` at `5449f7d1` ("Keep texture pack names
when moving verified packs into a populated folder", versionName 0.2.17).
This document is the first commit of the refactor branch described in §8,
alone, so the approach can be agreed before code moves — which is what
CONTRIBUTING.md asks for on anything bigger than a fix. No code in either
PR is written yet; §8 is the plan this document asks agreement on.

This document proposes adding a Linux build target to Joey64 by first
refactoring the Android app onto a shared architecture (common UI, common
build configuration, common file structure, platform details behind
seams), then adding Linux as a second target on that architecture. It is
written so the refactor can be reviewed on its own, with no Linux code in
it, and so the Linux port that follows is mostly new platform code rather
than changes to shared code.

## 1. Goals and non-goals

### Goals

1. **Shared architecture.** One codebase: the UI, the build imports and
   configuration, and the file structure are common to Android and Linux.
   Platform details (windowing, input devices, audio output, filesystem
   access, packaging) differ, behind explicit seams.
2. **Android functionally unchanged.** The refactor PR changes no
   behaviour, no package/application id (`com.joeysretro.joey64`), no
   settings or data formats, and no feature set. Existing installs update
   over it and notice nothing.
3. **Linux handhelds first, desktop later.** The target is Linux-based
   handhelds like Anbernic's: aarch64, a built-in pad and panel, usually
   no desktop session or compositor, an SD card for storage. The Linux
   build is Joey64, not a cut-down port: same library, same settings
   screens, same in-game menu, same controller-first navigation. Where
   a feature is inherently Android-specific (see §3.3), the Linux build
   either does the equivalent thing the Linux way or the difference is
   named in the parity checklist, never silently dropped. A desktop
   Linux build (windowed, Wayland/X11) is a later target on the same
   architecture, not the design centre (§7.1). There is **no hardware
   floor** (decision D12): no minimum RAM, GPU, panel or SoC class
   gates a handheld out. The build scales down as far as reasonably
   possible across the handheld range — capability is probed at
   runtime and defaults, caches and rendering paths adapt in tiers
   (§4.5, §7.1) — and the numeric targets in §9 are measurement
   targets that show where each device class lands, not pass/fail
   gates that exclude devices.
4. **Two PRs.** PR 1 is the refactor of the Android build to make sharing
   possible; it contains no Linux code and stands alone. PR 2, stacked on
   PR 1, is the Linux target.
5. **Upstream acceptance is the hope.** Every choice below is weighed for
   reviewability by the maintainer: small mechanical commits separated
   from semantic ones, existing conventions kept (see §2.7), and no
   changes whose only justification is the port when a smaller seam would
   do. No upstream merge request is instigated until the owner of this
   fork says so; the work is structured so that request, when it comes,
   is easy to review and approve.

### Non-goals

- No new features, redesigns, or behaviour fixes bundled into either PR.
  Anything found along the way is filed separately.
- No iOS, macOS, or Windows target. The architecture should not preclude
  them, but nothing is built or tested for them.
- No coupling to any particular handheld firmware or distribution. The
  port targets "a Linux handheld" as a class — KMS/DRM display, evdev/
  SDL input, ALSA-class audio, plain filesystem paths — and a specific
  firmware integration (e.g. thimsy-os's linux-next image, or a
  PortMaster-style package) is a later, separate step that consumes the
  Linux build. Firmware-specific services (brightness, suspend, battery)
  go through a seam that degrades gracefully when they are absent
  (§7.7), so no firmware's conventions leak into shared code.
- No change to the core's repository or release process. The core stays
  an external libretro `.so` the host loads (§2.3, §7.6, decision D2).

## 2. Current state (survey of upstream `main` @ `5449f7d1`)

### 2.1 Shape of the repo

A single Gradle module. `settings.gradle.kts` includes only `:app`;
root `build.gradle.kts` declares Android Gradle Plugin 8.13.2, Kotlin
2.2.21 and the Kotlin Compose plugin. There is no version catalog;
versions are inline (root plugins, and the Compose BOM
`2025.06.00` plus a handful of pinned AndroidX artifacts in
`app/build.gradle.kts`). `gradle.properties` is two lines
(`android.useAndroidX`, official Kotlin code style).

```
app/src/main/java/com/joeysretro/joey64/   Kotlin app (see 2.2)
app/src/main/cpp/                          C++ libretro host (see 2.3)
app/src/main/res/                          strings (en, zh-CN, zh-TW), vector
                                           drawables, Rubik fonts, sounds
app/src/main/assets/                       data tables (pakdb.tsv, blocklists/,
                                           boxart/, licenses/, ...), drivers/
                                           (bundled Vulkan drivers, not committed)
app/src/main/jniLibs/arm64-v8a/            core .so etc. (not committed)
app/src/test/                              JVM unit tests, mirroring packages
gamedb/games.json                          per-game fixes database
server/                                    Cloudflare Workers (reports, netplay rooms)
devtools/                                  core bundling, driver/shader/data builders
docs/                                      releasing.md, audits, controller notes
```

### 2.2 The Kotlin app

Kotlin + Jetpack Compose + Material 3. Two activities, and the split
between them matters for this design:

- `launcher/LauncherActivity.kt` (~700 lines, `ComponentActivity`) — the
  home: first run, box-art library, settings, controls, netplay lobby.
  Screens live in `launcher/screens/` (~55 files: `LibraryScreen`,
  `SettingsScreen`, `VideoTab`, `ControlsScreen`, `NetplayScreens`,
  `FirstRunScreen`, ...), shared components in `launcher/components/`
  (`JoeyPage`, `JoeyDialog`, `Rows`, `Rail`, focus handling), theme in
  `launcher/theme/`.
- `MainActivity.kt` (~5,700 lines, plain `Activity`,
  `SurfaceHolder.Callback2`) — the game screen. It owns the surface, the
  input dispatch, lifecycle, GPU/driver/renderer selection, and hosts
  the Compose in-game UI (`launcher/ingame/PauseScreens.kt`,
  `InGamePopups.kt`) over the game picture. This is by far the most
  Android-coupled file in the repo.
- `NativeBridge.kt` (~355 lines) — the JNI surface of the C++ host:
  `loadCore`, `loadGame`, renderer/driver selection, display/look/
  colour/sharpening setters, input, states, stats. One Android type
  leaks into the signature (`android.view.Surface`); the rest is
  primitives, strings and arrays.

Feature packages beside those: `controls/` (models, `ControlsStore`,
`AutoMap`, `PlayerInput`, `StickFeel`, Transfer Pak), `video/`
(`VideoSettings`, texture packs, user drivers, `Picture`), `saves/`,
`states/`, `cheats/`, `achievements/` (RetroAchievements incl. offline
queue and RAOfflineProxy), `netplay/` (rooms, rollback capability),
`reports/` (opt-in telemetry, session logs), `touch/` (touch controls +
layout editor), `voice/` (VRU speech models), `emulation/`, `audio/`,
plus top-level `GpuRules.kt` (per-GPU renderer/driver/tuning tables),
`RomFiles.kt`, `LogFiles.kt`, `Controllers.kt`.

Dependencies (all in `app/build.gradle.kts`): Compose BOM 2025.06.00
(ui, foundation, material3, tooling), `activity-compose`,
`lifecycle-runtime-compose`, `core-ktx`, `datastore-preferences` 1.0.0,
`documentfile`, Apache Commons Compress + XZ for Java (.7z ROMs), JUnit
+ `org.json` for tests. Notably absent: no DI framework, no navigation
library, no image-loading library, no Room — state is hand-rolled
(`LibraryModel`, `SettingsStore` flows), persistence is DataStore +
raw SQLite + JSON files (below). That absence is good news for sharing:
there is little framework surface to port.

### 2.3 The native host and the core

`app/src/main/cpp/` is a C++17 libretro frontend (`joey64host`), built
by CMake (`CMakeLists.txt`, NDK 27.3, arm64-v8a only):

- `libretro_host.cpp` — dlopens the core, environment callbacks, run
  thread, input state, pacing, run-ahead/rewind/fast-forward plumbing.
- `vk_context.*`, `vk_post.*`, `vk_look.*` — Vulkan frontend for
  parallel-RDP (the core creates the device through the libretro Vulkan
  negotiation interface; the host owns instance/swapchain/blit and the
  colour/sharpening/look post passes).
- `egl_context.*` — EGL/GLES3 context + FBO for GLideN64, same post
  passes in GLSL (`shaders/look_gl.frag`, `post_gl.frag`).
- `audio_out.*` — AAudio low-latency output, SPSC ring, resampler,
  stall watchdog; blocking write is the audio sync.
- `achievements.cpp` (rcheevos), `netplay_server.cpp` + `upnp.cpp`
  (miniupnpc + libnatpmp), `rewind.*`/`state_ring.*`, `texpack_build.cpp`,
  `vru.cpp` (microphone/speech), `hitch_monitor.*`, `joeylog.*`,
  `thermal.*`, `perf_hint.*`, `gpu_clock_pin.*`, `gpu_counters.*`,
  `third_party/libadrenotools` (custom Vulkan driver loading),
  `sevenz_jni.c` + LZMA SDK (a separate small library the launcher
  loads for .7z scanning).

The core itself is **not in this repo**: `joey64-core` (a fork of
libretro's mupen64plus-libretro-nx, with parallel-RDP/RSP, netplay,
arMLEt and handheld tuning) is built separately and copied in by
`devtools/bundle-core.sh`; `core-version.txt` records branch/commit/md5
(currently `corepush-1215` @ `ad57eebf`), and a release build refuses to
pack a core or bundled driver whose md5 doesn't match the record
(`checkBundledFiles`). The app finds the core as
`libjoey64_libretro_android.so` in `jniLibs/arm64-v8a/` (not committed).
Bundled Vulkan drivers (Turnip builds, malisx2, PanVK) likewise live
uncommitted in `assets/drivers/`. librashader and libvosk are bundled
`.so`s. Android 10+ (minSdk 29), targetSdk 36, arm64-v8a only; a `play`
build type removes the GitHub updater, user drivers and preview
pictures for Google Play.

### 2.4 Settings and data formats

- **Launcher settings**: DataStore Preferences (`launcher_settings`,
  plus SharedPreferences stores for device/GPU-trial state,
  `launcher/settings/SettingsStore.kt`), exposed as a Flow of
  `LauncherSettings`. ROM/data folders are stored as SAF tree URIs.
- **Library database**: raw SQLite (`launcher/data/LibraryDb.kt`,
  schema v10, deliberately kept to SQLite 3.22 SQL): games by MD5,
  files by URI, play sessions, collections, achievement cache.
- **Per-area JSON files** in the app's files dir / picked data folder:
  `controls/` (`all.json`, `games/<save name>.json`, `hotkeys.json`,
  `connecting.json`, `seen.txt`), `video/`, `emulation/`, `audio/`
  settings in the same global + per-game pattern; saves, states
  (RetroArch format), screenshots, cheats, BIOS, box art, texture packs
  and a settings copy in the data folder, whose layout is already
  designed to be picked up by a fresh install.
- **Strings**: Android `res/values/strings.xml` (+ `values-zh-rCN`,
  `values-zh-rTW`, each with a `lang.xml` marker). CONTRIBUTING.md
  documents translation as "copy strings.xml, translate, add lang.xml,
  run `:app:testDebugUnitTest`" — a workflow any resource move must
  reckon with (decision D4).
- **Assets**: TSV/JSON data tables under `assets/` and `gamedb/`,
  read at runtime; vector drawables and Rubik fonts under `res/`.

### 2.5 Platform coupling, honestly assessed

Most Kotlin logic is plain Kotlin over `java.io.File`, JSON and flows —
the extensive JVM unit-test tree (`app/src/test/`, mirroring the
packages) proves much of it already runs off-device. The Android
coupling concentrates in identifiable places:

1. `MainActivity` (surface, input events, lifecycle, intents,
   vibrator, window insets, process-restart game switching).
2. SAF: `DocumentFile`/tree URIs for ROM, Game Boy, BIOS and data
   folders (`launcher/storage/`: `RomFolders`, `DataFolder`,
   `TreeWalk`, `Channels`, ...), `content://` game launches from
   frontends, FileProvider sharing.
3. `InputDevice` identity and key/axis codes throughout `controls/`
   (descriptor-based pad identity, built-in pad tables, Xbox/Nintendo
   layout toggles read from `Settings.System`).
4. Compose Android specifics: `LocalContext`, `R.string`/`R.drawable`
   references, activity-result launchers (file/folder pickers),
   `androidx.lifecycle` ViewModels, DataStore's Android artifact.
5. Native: AAudio, `ANativeWindow` surfaces for both renderers,
   libadrenotools driver loading, Android perf/thermal/GPU-clock APIs,
   logcat, JNI itself.
6. Services: GitHub-release updater + package installer, foreground
   service for texture-pack conversion, notifications, share sheet,
   RAOfflineProxy provider/receiver, opt-in reports with device
   identifiers, per-app language setting.

None of this is unusual, and the seams in §4 map onto this list almost
one-to-one.

### 2.6 Tests and CI

JVM unit tests only (`./gradlew :app:testDebugUnitTest`), extensive and
package-mirrored; a few native checks live in `devtools/`
(`pace_lead_test.cpp`, `utf16_test.cpp`, Python tests). There is **no
CI** for builds/tests (`.github/workflows/` contains only
`release-discord.yml`); releases are built by hand per
`docs/releasing.md` (Android Studio JDK, NDK 27.3, signing key outside
the repo). Any verification story for these PRs (§9) has to be honest
about that: the maintainer's device testing is the real gate today.

### 2.7 Conventions worth keeping

- GPL-3.0-or-later; core GPLv2+, libraries as noted in README.
- Commit subjects are plain descriptive sentences ("Recover empty
  working saves from the data folder before launch"), no prefixes, no
  issue numbers. Code comments explain *why*, with dates and device
  evidence; the same voice in docs.
- CONTRIBUTING.md: "For anything bigger than a fix, open an issue first
  so we can agree on the approach. Screens and settings follow a shared
  design, and new ones are drawn and agreed before they're built."
  A Linux port is exactly the kind of change that rule exists for; this
  document is written to be that conversation, whenever it happens (decision D8).
- README discloses AI use in development. These PRs should be equally
  plain about how they were made, in the PR text, not in code noise.

- `CLAUDE.md` conventions also apply: internal notes/queue
  material belong in the private notes repo, and the public repo
  carries no queue items, dates or device ids. This document is
  therefore fork-side until trimmed for upstream (§8).
- The maintainer builds by hand on Windows/Android Studio with a
  warm local Gradle cache (versions in the build files are the
  cached ones; the root build forces `error_prone_annotations`
  for that cache). New plugins are a cache/network event for that
  workflow and are priced as such in §8.

## 3. Feature inventory and parity matrix

### 3.1 Inventory (from README + code, grouped)

Library (box-art grid, ScreenScraper + own covers, version folding,
search/favourites/collections/filters/sort, per-game saves +
screenshots pages, continue-where-you-quit), first run + RetroArch /
M64Plus FZ import, BIOS (64DD IPL by MD5), video (parallel-RDP Vulkan /
GLideN64 GLES, bundled/user GPU drivers, resolution to 8x, texture
packs, picture shape/crop/zoom/trim, look/colour/sharpening, stacked
shaders + RetroArch .slangp via librashader, sides/bezels/overlays,
settings previews, in-game picture panel), controls (4 players, auto
mapping, remapping + profiles, C-buttons on either stick, stick feel,
tap-to-hold/turbo/macros, paks incl. Transfer Pak/Bio Sensor/Mouse,
touch controls + editor, hotkeys, disconnect pause), playing (states
incl. incremental, rewind, fast-forward/slow motion/frame advance,
GameShark cheats, RetroAchievements + offline unlocks, per-game
emulation settings, audio settings, stats overlay, pop-ups), netplay
(rooms, LAN discovery, UPnP/NAT-PMP, rollback or adaptive delay),
64DD, VRU voice (offline vosk models), data safety (recovery states,
save backups, full backup zip, picked data folder), settings search,
languages (en/zh-CN/zh-TW), updater, opt-in reports + share-logs,
frontend launches, Android TV layout.

### 3.2 Parity plan per feature

Rows marked † depend on joey64-core; with the stock core of
decision D2 they are absent or degraded as stated, and their
settings rows are hidden rather than doing nothing (§3.3).

No hardware floor (D12) applies to this matrix as a whole: a row is
not dropped because a device is small. Where capability matters —
cover-cache size, texture-pack conversion concurrency, shader and
resolution *defaults*, rewind depth, stats fields — the setting and
the feature stay, the automatic/default value scales with probed
capability, and any reduction the user did not choose is visible in
the UI rather than silent. A user setting that a given device cannot
sustain (8x resolution on a weak GPU, say) behaves as it does on
Android: their choice, their frame rate, not a row removed by a
device allowlist.

| Feature | Linux plan | Hard? |
|---|---|---|
| Library, covers, collections, search, filters | Shared UI + logic; folders are plain paths | No |
| ScreenScraper box art, cheat downloads, RA, data feed | Shared HTTP logic; credential-store + image-codec seams; driver-ranking feed data ignored on Linux; trimmed-JRE TLS trust store verified | Medium |
| First run, RetroArch/FZ import | Shared screens; folder browser seam; both FZ layouts; Transfer Pak write-back preserved | Medium |
| parallel-RDP (Vulkan) | Host Vulkan code is mostly portable; surface creation is the seam (SDL2 Vulkan surface) | Medium |
| GLideN64 (GLES3) | EGL on handheld Mesa (KMS/GBM); `egl_context` needs a non-Android window seam | Medium |
| Bundled/user GPU drivers, driver trial/speed check | **Not applicable**: Linux uses Mesa/system Vulkan. Settings row hidden on Linux; `GpuRules` gains a Linux profile (renderer choice by GPU features, no driver chain) | Decision (D6) |
| Texture packs incl. background conversion | Shared logic; conversion runs in a separate process mode (as Android's `:texconv` does, because the core is opened there, never beside a running game) + progress in UI | Medium |
| Shaders, .slangp (librashader), bezels, look/colour | librashader is Rust/C API for Linux but its GL runtime wants desktop OpenGL 3.3+, not GLES — aarch64 build + GLES-path viability verified before PR 2 (§10); Vulkan runtime for parallel-RDP path | Medium |
| Controls: mapping, profiles, stick feel, paks, hotkeys | Shared model; device identity/events via SDL2 gamecontroller + evdev names; identity mapping to existing `controls/*.json` needs care (§7.4) | Medium |
| Text entry (search, sign-in, cheats, names) | In-app on-screen keyboard, shared UI (§4.4) | Medium |
| Touch controls + editor | Shared UI; simultaneous multi-touch via SDL finger events (not single pointer), editor gestures, lid-press filtering. Keep | Medium |
| States, rewind, FF/slow/frame-advance, cheats, RA | Host + shared logic; rcheevos portable | Low |
| Netplay rooms/rollback † | Host netplay + miniupnpc/libnatpmp portable; LAN broadcast on Linux sockets. With stock core: rooms unavailable, row hidden | Medium |
| Per-game fixes (`gamedb/games.json`: auto settings/patches/renderer, widescreen & 60 fps codes) † | Shared data + logic; core-applied parts degrade with stock core, named per game | Medium |
| Run-ahead, pipeline pre-build † | Host plumbing shared; benefit depends on core; cache in data folder | Medium |
| 64DD + BIOS folder/IPL-by-MD5 discovery | Shared scanning incl. ROM folders/zips; file plumbing shared | Low |
| Transfer Pak / Bio Sensor | Shared; GB save sync-back to RetroArch folders preserved | Medium |
| N64 Mouse | Relative pointer capture on KMS designed in shell | Medium |
| ROM formats & scanning (.zip/.7z, auto-notice vs rescan) | Shared logic; watch semantics on exFAT (inotify limits) designed, manual rescan always available | Medium |
| Emulation settings (overclock, CPU core, Expansion Pak, save type, frame skip, VI refresh) | Shared settings; thermal fallback row is Android-only, hidden on Linux | Low |
| Audio settings (volume/mute/mono/FF sound/latency) | Shared; "play alongside other apps" has no Linux equivalent, row hidden | Low |
| Appearance (theme, pop-up theme, cover size/names), settings search, reset, per-game copy/reset | Shared UI; theme Match-system resolves to Dark on KMS (no system theme) | Low |
| On-screen stats overlay | Shared UI; fields platform-sourced (battery/temp/RAM/driver via sysfs), omitted when unmeasurable | Medium |
| Screenshots (capture, per-game page, view/delete) | Shared; share = save to chosen folder via image-codec seam | Low |
| RA leaderboards/subsets/unlock sounds/hardcore gating | Shared logic; hardcore activation path redesigned for Linux (no broadcast/debug-file), unknown-emulator warning kept | Medium |
| State requests (opt-in state+save upload) | Shared, same opt-in and privacy copy | Low |
| About/licences/credits, Report-ID | Shared; copy-to-clipboard is in-app buffer, with save-to-folder as the handheld exit | Low |
| VRU voice | vosk has Linux builds; microphone via SDL2/ALSA seam; model download shared | Medium |
| Recovery states, backups, data folder | Shared; same on-disk layout (§7.5) | Low |
| Updater | No APK installer on Linux: check-and-notify only; installation is the firmware/packaging's job (D6/D9) | Decision |
| Opt-in reports, share logs | Shared logic; device fields differ; share = save zip to a chosen folder | Low |
| RAOfflineProxy | Android app; on Linux, direct RA + offline queue only | Decision (D6) |
| Frontend launches | CLI `joey64 <rom>`: Continue-on-Play prompt, quit-to-frontend, play-time recording, held-picture transition; 64DD disks needing a cartridge refuse with a message (library-only, as Android) | Medium |
| Docked/TV layout | Applies on Linux when docked to HDMI external display (§7.2) | Medium |
| Xbox/Nintendo layout switch, lid, second screen | Layout switch is a Linux input requirement (evdev codes change); lid/second-screen per firmware seam | Medium |
| Per-app language | In-app language setting; Linux uses it. New Linux-only strings (keyboard, folder browser, diagnostics) fall back to English until translated, named in PR | Low |

### 3.3 Android-only by nature

Bundled Vulkan drivers and libadrenotools, the Play build type,
REQUEST_INSTALL_PACKAGES updater flow, SAF permission model, Android TV
banner/leanback, RAOfflineProxy, `Settings.System` layout toggles,
thermal/perf-hint/GPU-clock pinning as implemented (Linux equivalents
exist but are different work, §7.7). These stay in the Android shell;
shared code must not reference them, and the Linux UI must not show
rows that do nothing.


## 4. Proposed shared architecture

### 4.1 Choice in one paragraph

**Kotlin Multiplatform + Compose Multiplatform for the shared code, with
a purpose-built SDL2/KMS shell on Linux** — not Compose Multiplatform's
desktop window. The launcher/settings/controls UI and all feature logic
move to `commonMain` and are literally the same composables and code on
both platforms; Android-only and Linux-only code lives in
`androidMain`/`jvmMain` (and the existing `:app` Android shell) behind
the seams in §4.4. On Linux the shared Compose UI is rendered by Skia
(Skiko ships a Linux arm64 runtime) into the same SDL2 surface the game
uses, with SDL2 on its KMS/DRM driver: no compositor, no X11/Wayland
session, no AWT window. The C++ host stays C++ and is shared the same
way: a portable host core with per-platform surface/audio/input glue,
called from Kotlin through the existing `NativeBridge` shape (JNI on
both platforms). This remains the only option that satisfies "common
UI, common build imports, common file structure" without rewriting or
forking the UI (§5) — handheld-first changes the *shell*, not the
sharing strategy.

Two honest costs come with it, both measured by a prototype before
PR 2 feature work (§4.5, §9): a JVM must run on the handheld
(trimmed, bundled JRE; footprint and startup measured across the
handheld range, against stated targets), and driving a Compose
scene outside a window — rendering, input dispatch, focus — is our
code to write and maintain, using Compose Multiplatform's scene APIs
rather than its desktop window. There is no hardware floor for the
prototype to pass (D12): it produces a measured scaling curve, and
the architecture is revisited only if that curve shows the JVM shell
cannot be made to scale — launcher and game mode unable to run
sequentially without OOM/swap thrash, or startup/scroll unusable,
across a broad class of in-scope handhelds even after the §4.5
tier tuning — in which case the native-shell fallback (§5) is
weighed with those numbers in hand. A single small device landing
in a degraded tier is not that trigger. PR 1 is unaffected either
way, which is the point of doing the refactor first.

### 4.2 Module layout: before → after

Before: one module, `:app`, everything inside.

After (PR 1 creates this shape with Android plus a compile-only
`jvm()` target; PR 2 adds `:linuxApp` and the Linux actuals):

```
settings.gradle.kts          include(":shared", ":app")   (+ ":linuxApp" in PR 2)
gradle/libs.versions.toml    NEW: version catalog (common build imports)
shared/                      NEW: Kotlin Multiplatform library
  src/commonMain/kotlin/com/joeysretro/joey64/...
                             seam interfaces, pure models (thin)
  src/commonMain/composeResources/   generated from res/values (§4.7)
  src/jvmCommonMain/kotlin/... shared JVM code: most UI and logic
                             (see below), org.json, JDBC/DataStore wiring
  src/androidMain/kotlin/... Android actuals: SAF storage, InputDevice,
                             DataStore/SQLite Android drivers, pickers
  src/jvmMain/kotlin/...     (PR 2) JVM actuals only; handheld-specific
                             actuals are injected from :linuxApp (§4.4)
  src/commonTest/ + jvmTest/ + androidUnitTest/
                             the existing tests, split by what they use
app/                         Android shell, much thinner: manifest,
                             MainActivity game screen, LauncherActivity
                             hosting the shared UI, updater, services,
                             cpp/ host (Android glue), res/ leftovers
linuxApp/                    (PR 2) handheld entry point: SDL2/KMS shell,
                             Compose scene host, main(), packaging inputs
app/src/main/cpp/            C++ libretro host: portable core +
                             android/ and linux/ glue (§4.6, decision D11)
```

Package names do not change: `com.joeysretro.joey64.*` everywhere, so
moves are file moves, not renames, and diffs stay readable. `:app`
keeps its name, applicationId, versioning, signing and build types
(debug/release/play) exactly as now.

One structural honesty note: both targets are JVM bytecode, but
`commonMain` is platform-agnostic Kotlin — no `java.*`. The current
code uses `java.io.File` in 79 files and `org.json` in 55, so most
shared code cannot live in `commonMain` as-is. The layout therefore
has an intermediate `jvmCommonMain` source set
(`dependsOn(commonMain)`; `androidMain` and `jvmMain` depend on it)
holding the bulk of the shared UI and logic, with `commonMain` thin:
seam interfaces and pure models. `org.json:json` becomes a real
dependency of `jvmCommonMain`; Android keeps using the framework
copy, and a test pins that both parse the app's files identically.
This is still one shared codebase with common file structure — the
source-set name records that the sharing is between two JVM
platforms, which is the truth of this port.

Dependency configurations are specified per source set in PR 1 —
`org.json` compile-only for Android, implementation for
`jvmCommonMain`/`jvmTest`, so no duplicate ships in the APK
(proven by the §6 dex inventory) — and `:shared` pins minSdk 29
with lint/NewApi in the PR 1 gate, since desktop-JVM `java.*`
APIs absent on Android API 29 are exactly what `jvmTest` cannot
catch. A source-set hierarchy diagram goes in the PR body.

Normative PR 1 scope, stated once here and referenced by §6/§8/§9:
logic and UI move to `jvmCommonMain` (not `commonMain`, except seam
interfaces/pure models); tests split `jvmTest` (most),
`androidUnitTest` (those importing `android.*`), `commonTest`
(only genuinely platform-free); a compile-only `jvm()` target
exists in PR 1 (§6, with the maintainer trade-off in §8); Android
keeps reading `res/` through `R.*` at runtime in PR 1, with shared
code calling a resource accessor seam whose Android actual is
`R.*`-backed and whose generated-resources actual is
compile-checked on the JVM target — so no generated resources are
packaged into the APK in PR 1 and no call site is half-shared.

### 4.3 What is common, what is platform

Common (`commonMain` + `jvmCommonMain`): every screen and component; `LibraryModel` and
library logic; settings models and stores' logic; controls model,
auto-map tables, stick feel, hotkeys; video/emulation/audio settings
models; saves/states/cheats/achievements/netplay/reports logic;
`RomFiles`, `GpuRules` tables (with per-platform profiles); string/
drawable/font resources; the `NativeBridge` interface shape.

Platform (`androidMain`, `jvmMain`, injected handheld actuals, shells): activity/display
hosting; folder/file picking; storage access (SAF URIs vs paths);
input device enumeration and event translation; DataStore and SQLite
driver wiring; notifications/share/updater; microphone; rumble output;
the game-screen surface and lifecycle; native library loading.

### 4.4 The seams

Each seam is a small interface in `commonMain` with an Android actual
that wraps today's code unchanged in behaviour, and (PR 2) a Linux
actual. Named here by responsibility, not final API:

1. **Storage** — list/read/write/watch picked folders and files.
   Android: SAF `DocumentFile`/tree URIs (today's `launcher/storage/`).
   Linux: plain paths. Shared code stops seeing URIs; a picked folder
   is an opaque handle + display name. *This is the largest seam*:
   `LibraryDb.files.uri`, settings' folder URIs and `content://`
   launches all pass through it. Android stored values must keep
   working byte-for-byte (§6).
2. **App directories** — files/cache/data-folder roots. Android:
   `Context` dirs + picked data folder. Linux: XDG dirs + picked data
   folder, same internal layout (§7.5).
3. **Settings persistence** — DataStore Preferences is already
   multiplatform-capable; the seam is just providing the file path per
   platform, keeping the same file name and keys.
4. **Library database** — same schema v10 and SQL; Android
   `SQLiteOpenHelper` vs JDBC SQLite driver (aarch64 native) behind a tiny
   executor interface. Schema and migrations untouched in PR 1.
5. **Input devices** — enumerate pads, identity, buttons/axes events,
   rumble. Android: `InputDevice` + key/motion events (today's
   `PadDevices`/`PlayerInput` translation). Linux: SDL2 gamecontroller
   (identity by GUID + name) and keyboard. The *model* (players,
   mappings, profiles, hotkeys) is common; only event translation and
   identity are platform. Saved `controls/*.json` must load on both
   (decision D10).
6. **Pickers and dialogs** — folder/file pick, save-file pick.
   Android: activity-result contracts. Linux handheld: an in-app
   folder/file browser in shared UI (there is no system picker on a
   KMS handheld), with the same screen flow around it; desktop later
   can add a native dialog behind the same seam.
7. **Game host** — `NativeBridge` as a common interface; Android JNI
   actual is today's object; Linux JNI actual loads the same host
   library built for Linux. `Surface` leaves the common signature:
   surface attach/detach becomes platform calls in each shell.
8. **Platform services** — notifications/progress, share/save-zip,
   open-URL, updater check, microphone permission, keep-awake,
   fullscreen/orientation, exit/restart-process. Each is a one-or-two
   method interface; Android actuals wrap today's code.
9. **Logging** — `JLog`/`LogFiles` session logs are common; the sink
   (logcat vs stderr/file) is platform. Log format unchanged.

Handheld-specific actuals (SDL input/display, KMS shell, platform
services) are **injected from `:linuxApp`** into shared code through
these interfaces, not compiled into `jvmMain`: `:shared` must not
depend on the shell, `jvmMain` stays JVM-common (so the later
desktop target inherits no KMS assumptions), and SDL bindings live
in one small JNI shim owned by `:linuxApp` — there is no standard
Java SDL binding to depend on. Threading is part of the design, not
an implementation detail: one shell thread owns SDL, the Compose
scene, a custom `Dispatchers.Main` (dispatcher use is mostly
`Dispatchers.IO`, ~150 sites, whose pool size on a handheld is
bounded in the shell proof;
the JVM default would drag in Swing/AWT, exactly what the shell
avoids) and the frame clock; the host run thread and audio callback
are native and communicate through the existing `NativeBridge`
shape; the SDL window handle reaches the C++ host through one
named handoff at surface attach. A threading diagram is a PR 2
shell-proof deliverable, reviewed before feature work.

The seam list is checked against §2.5's coupling list; the less
obvious entries are named here so they are not discovered mid-move:
10. **Lifecycle host** — `AndroidViewModel`/`SavedStateHandle`/
    `collectAsStateWithLifecycle`/`BackHandler` have no direct
    multiplatform equivalent; shared screens take lifecycle and
    back handling as injected state/events, Android actuals wrap
    today's behaviour.
11. **Scene platform context** — a hand-hosted Compose scene needs
    clipboard, text-input service, semantics and window-info
    implementations; on handheld, clipboard is an in-app buffer and
    text input is the on-screen keyboard (below).
12. **Image codec** — box art/screenshot/preview decoding
    (`BitmapFactory` today) behind a seam; Skia codecs on Linux.
13. **Bundled assets** — data tables read synchronously from
    Android assets today; the seam keeps synchronous reads (files
    beside the app on Linux) rather than forcing async resource
    loading through shared code.
14. **Build info** — `BuildConfig` values (play flag, git stamp,
    translation list) become an injected seam, since `:shared` is
    single-variant while `:app` has debug/release/play.
15. **Credential store** — RA sign-in uses AndroidKeyStore today; a
    handheld has no secret service, so the Linux actual is a
    stated design (file in the data folder, permissions 0600,
    named in the parity checklist), not an afterthought.

**Text entry** gets a design, because search, RA sign-in, cheat
codes, collection names and netplay codes all need it on a pad-only
device with no IME: an in-app on-screen keyboard as shared UI,
usable on both platforms, driven by the same focus system. It is a
parity-table row, not an invisible assumption.

**UI input translation is shared code.** Android navigation depends
on key normalisation (repeat timers, trigger-axis repeats,
touch-mode exit), stick-to-D-pad synthesis and focus
initialise/restore; that translator moves to shared code with unit
tests (synthetic pad events in, key events out), and each platform
feeds it raw events. The Linux shell additionally deduplicates a
built-in pad that presents as both keyboard and gamepad, and
defines hotplug/focus-loss behaviour.

### 4.5 The display shell and the game screen

Android today: `LauncherActivity` (Compose) starts `MainActivity`
(surface + Compose overlay for pause menu/pop-ups); switching games
restarts the process (`RestartActivity`). Linux handheld mirrors that
shape with one SDL2/KMS surface and no windows at all:

- **Launcher mode**: the shared Compose UI rendered by Skia into the
  SDL2 KMS/DRM surface at panel resolution. SDL2 events (built-in pad,
  external pads, keyboard, touchscreen) are translated into the same
  key/pointer events the Android UI already consumes, so the shared
  focus system and controller-first navigation are unchanged.
  Rendering prefers Skia on SDL2's EGL/GLES context; a software-raster
  scene uploaded as a texture is the fallback if GL interop with
  Skiko proves unreliable on handheld Mesa drivers. Panel rotation
  (several handheld panels are portrait-native) and density are
  presentation concerns in the shell: the shared UI always sees the
  logical landscape/square geometry Android sees, and touch
  coordinates are transformed to match. Skia GL interop is
  designed, not assumed: SDL2 KMS/DRM provides an EGL/GLES context
  while Skiko's JVM runtime is built for desktop GL, so the shell
  assembles Skia's GL interface from `eglGetProcAddress` and the
  shell proof runs on a GLES-only image with an `ldd` inventory of
  the Skiko native library recorded. The GL path is required for

  the frame budget; software raster is a degraded diagnostic mode
  with its own stated target, not a silent fallback. Scaling tiers
  (D12) are selected from probed capability at startup — available
  RAM, GPU/renderer features, panel size — never from a device
  allowlist: constrained tier caps JVM heap and cover/image caches,
  disables cover prefetch and non-essential animation, and lowers
  automatic resolution/shader defaults; standard and roomy tiers
  raise those caps toward the Android defaults. Tier choice is
  logged, shown in diagnostics, and overridable in settings; it
  changes defaults and cache sizes, never the feature set (§3.2).
  Presentation is invalidation-driven — an idle launcher does not flip frames
  at panel refresh and drain the battery — and the logical UI
  width policy (640×480 to 1920×1080 panels) is stated in the
  shell proof, with rotation owned by the shell in launcher mode
  and by the renderers' post passes in game mode.
- **Game mode**: the same binary re-executes itself in game mode —
  process isolation for game switching and crash recovery exactly as
  Android's restart does, without two JVMs resident — the property
  that lets the same design scale down to the smallest handhelds
  in scope, where two resident JVMs would not fit at all. The C++
  host + core render Vulkan (parallel-RDP) or
  EGL/GLES3 (GLideN64) to the SDL2 surface; quitting re-execs back to
  launcher mode. Transition cost is JVM startup, mitigated by a
  trimmed JRE and class-data sharing, and measured in the prototype.
- **In-game menu and pop-ups** are the same composables Android
  shows, composited over the game picture. On Android they are
  separate `ComposeView` windows SurfaceFlinger composites; no such
  compositor exists here, and Skia cannot draw into the core's
  Vulkan swapchain, so the mechanism is explicit: the Compose scene
  renders CPU-raster to an RGBA bitmap, uploaded as a texture into
  both renderers' post passes (new overlay-texture support in
  `vk_post` and `egl_context` — this does not exist today). The
  game is paused under the menu, so menu frames are dirty-checked
  and uploaded on change; pop-ups/badges/stats update at a bounded
  rate. Upload bandwidth at panel resolution and texture lifecycle
  ownership (host owns the texture; Kotlin owns the bitmap) are
  shell-proof measurements. On a handheld there is no second
  window to fall back to; compositing is the design, not an option
  (decision D3). Input routing while the menu is up goes to the
  Compose scene; while it is down, to the game.

The re-exec contract is specified, not implied: launch state
(selected game, library position, return target) in a state file
in the data folder; exit codes distinguish quit-to-launcher,
quit-to-frontend (a `joey64 <rom>` launch returns to the firmware
frontend, as Android frontend launches do) and crash; a lock file
enforces single instance; SDL/DRM teardown and console restore
happen in a stated order on every path, with a crash-loop guard
that falls back to the launcher with a visible error.

This shell is the single biggest technical unknown in the port. PR 2
proves it first, before feature work, measured against the stated
targets (§9) on aarch64 hardware spanning the handheld range —
reference devices are measurement points across that range, not a
floor (D12). Provisional target numbers, to be confirmed or revised
with measurements in the shell proof: launcher resident memory
≤ 300 MB, game-mode JVM resident ≤ 250 MB alongside host+core,
cold start to library ≤ 3 s, launcher↔game transition ≤ 2 s,
library scroll at panel refresh. Devices that miss a target are
reported in their tier with the measured number and the tuning
applied, not excluded; the shell proof fails the JVM-shell approach
only on the §4.1 criterion (cannot scale across a broad class even
after tier tuning), which is what would trigger weighing the
native-shell fallback. JVM configuration is a
shell-proof deliverable: trimmed module set (no `java.desktop`
sneaking back via Skiko or coroutines), heap/GC flags (`-Xmx`,
serial GC), dispatcher thread-pool sizes, native-library extraction
path (never a noexec SD card), and class-data sharing with its
archive regeneration/invalidation on update.

### 4.6 The C++ host

The host is already most of the way to portable: libretro callbacks,
Vulkan/GLES rendering, post passes, rewind, achievements, netplay and
UPnP are platform-neutral C++; Android enters through AAudio,
`ANativeWindow`, libadrenotools, perf/thermal/clock APIs, logcat and
JNI registration. PR 1 does **not** move the host (Android build must
not churn); it only introduces the Kotlin-side `NativeBridge` seam.
PR 2 adds a Linux CMake target for the same sources: one
CMakeLists with an `if(ANDROID)` platform branch (libadrenotools
and `android log aaudio` link only on Android), platform files
(`audio_out_android.cpp` / `audio_out_sdl.cpp`, surface creation)
selected by CMake, a logging shim header replacing the
`android/log.h` includes in common files, and a surface-handle
type abstraction where `ANativeWindow` sits in renderer
signatures today. JNI linkage is by exact class name
(`NativeBridge`, `RaBridge`, `TexBuild`, `NativeSevenZ`), so the
Linux actuals keep those exact names/packages or PR 2 switches to
`RegisterNatives` — stated in the PR, not discovered by a silent
link failure. The sevenz helper gains a path-based entry beside
its SAF-shaped fd-based one. Whether the host moves to a top-level
`host/` folder is cosmetic; recommendation is to leave it in
`app/src/main/cpp/` in PR 1 and only reconsider in PR 2 if the Linux
build needs it (decision D11: leave it).

### 4.7 Build configuration sharing

- A **version catalog** (`gradle/libs.versions.toml`) replaces inline
  versions, so Android and Linux import the same Kotlin/Compose/
  DataStore versions from one place. This is the "common build
  imports" requirement made concrete, and is a mechanical PR 1 commit.
- Kotlin Multiplatform + Compose Multiplatform plugins join the root
  plugin block; Android Gradle Plugin stays as is. Compose
  Multiplatform's Android target consumes the same Compose BOM line
  the app uses today; versions must be chosen so the Android Compose
  runtime does not change behaviour (pin and verify, §9).
- Dependencies that are Android-only stay in `:app`/`androidMain`
  (`activity-compose`, `documentfile`, `core-ktx`); JVM-common ones
  (Commons Compress, XZ, `org.json`) live in `jvmCommonMain`;
  coroutines, currently transitive, becomes explicit in the catalog.

Resource ownership: canonical `res/` stays in `:app` in PR 1 —
translators' paths, `R` namespace, locale-config generation,
pseudo-locales and `BuildConfig.TRANSLATIONS` are untouched. The
generator is a build task in `:shared` reading the `res/values*`
files as declared inputs (a file dependency, not a project
dependency on `:app`, so no cycle) and emitting Compose resources
for the JVM target. Drawables/fonts/raw sounds stay Android
resources in PR 1 behind the same accessor seam; their Linux
forms (vector → Compose vector, Rubik font file, raw audio) are
PR 2 work with their own parity checks, as are `res/anim`,
`res/xml` and mipmaps, which are Android-shell concerns. The
call-site rewrite is quantified in the PR: replacing `R.string`
references with the accessor is a semantic edit, so it lands as
its own commit in `:app` before any file moves, keeping moved
files edit-free and rename detection honest.

Resource generation (decision D4) is designed here because naive
generation corrupts text: 3,269 strings, 85 plurals, hundreds of
`\'` escapes and `%%`, and float format specs that Compose
resources do not substitute the way Android does. The generator
transforms escapes/`%%`/format specs by stated rules, maps
qualifiers (`values-zh-rCN` → Compose form), generates the
translation list, and a parity test renders every key through both
Android and generated resources and compares. Android keeps reading
`res/` at runtime in PR 1 (no APK duplication: generated resources
are not packaged into the APK until a platform needs them), so
translators' workflow and the shipped APK are untouched.

Versions are pinned as a matrix in PR 1 — Kotlin 2.2.21, AGP
8.13.2, Gradle 8.14.3, Compose BOM 2025.06.00 today — with the
Compose Multiplatform version chosen against them and the Android
Compose runtime version stated before/after. Two known traps:
DataStore 1.0.0 is not multiplatform (that arrived in 1.1.0), so
§4.4 item 3 includes a DataStore upgrade as its own
behaviour-risk commit with file-compatibility verification, not a
file-path seam; and the shared module's Android plugin form
(`com.android.library` + `androidTarget()` vs the newer KMP
library plugin) is `com.android.library` + `androidTarget()` —
the conservative form matching today's variant/resource model —
verified with a clean-cache Android Studio sync and
`assembleRelease`/`bundlePlay` at the documented heap, on the
maintainer's Windows/Android Studio workflow as far as it can be
reproduced here.

## 5. Alternatives considered

1. **Kotlin Multiplatform + Compose Multiplatform, SDL2/KMS shell
   (chosen).** The UI is already Compose; this shares it literally,
   including on a handheld with no compositor, because the shell —
   not a desktop window — presents it. Android churn is module moves
   + seams, not rewrites. Costs: a bundled JVM on the handheld
   (footprint/startup targets across the range, §4.5), scene-hosting
   code we own,
   resource generation (§4.7), and a new plugin in the build the
   maintainer must accept.
2. **Compose Multiplatform desktop window under a compositor**
   (require Wayland/X11, e.g. a kiosk compositor, on the handheld).
   Less shell code, but it makes every handheld firmware carry a
   compositor for one app, couples the port to desktop-session
   assumptions (focus, stacking, file dialogs) the target class
   doesn't have, and still needs the game-surface compositing of
   §4.5. It is the right shell for the later desktop target, behind
   the same seams; wrong as the handheld-first design. Rejected for
   PR 2, kept as the desktop-later path.
3. **Shared Kotlin logic only, separate UIs** (Android Compose stays;
   Linux UI in SDL2/ImGui or similar). Least Android churn, but forks
   every screen forever and directly violates the common-UI goal.
   Rejected.
4. **Rewrite the app in a cross-platform native toolkit** (Qt, SDL +
   custom UI, Rust/egui...). Throws away a working, device-tested app
   and its test suite; upstream acceptance near zero. Rejected.
5. **Android app under a compatibility layer on Linux** (Waydroid-style
   or an Android runtime). Not a Linux build, no handheld story, and
   nothing upstream could merge. Rejected.
6. **Kotlin/Native Linux target.** Compose Multiplatform has no
   supported Kotlin/Native Linux UI target; this collapses to
   option 3 with worse tooling. Rejected.

Two further options were weighed and set aside for PR 2, recorded
so the trade-off is visible: a bundled kiosk compositor (cage/
wlroots) would provide surfaces, rotation and input, at the cost
of shipping and supporting a compositor in every firmware image —
shell code we own versus a compositor we bundle; and a native
(no-JVM) game-mode process with the JVM only in the launcher,
which attacks the memory footprint directly but splits the in-game
menu from the shared UI process — that native game-mode process,
and a fully native shell, are the named fallbacks if the shell
proof's scaling curve meets the §4.1 criterion. GraalVM native-image was
considered and rejected: Compose/Skiko reflection and JNI surface
make it a research project, not a port. SDL3 (better KMS/DRM and
Vulkan support than SDL2) is kept as a later swap behind the shell
seam; SDL2 is chosen for firmware availability today.

## 6. Android-unchanged guarantees (PR 1)

Must not change: applicationId/package, version scheme, signing, build
types (incl. `play`), manifest components and permissions, every
settings key and file format (DataStore files, SQLite schema v10,
`controls/*.json`, video/emulation/audio JSON, data-folder layout),
save/state naming, string contents, screen layouts and navigation,
input behaviour, renderer/driver selection, update flow.

How PR 1 proves it:

- **Commit discipline**: mechanical moves (file moves, module creation,
  catalog extraction) in their own commits with no edits inside moved
  files; semantic seam extractions in separate commits, each naming
  the behaviour it preserves. `git log --follow` and rename detection
  keep review honest.
- **Tests**: the existing suite splits per §4.2 and must pass
  unmodified in substance; `:app:testDebugUnitTest` stays the
  command CONTRIBUTING.md promises translators (delegating alias).
  New seam tests only where a seam replaces logic.
- **Artifact comparison**: normalized before/after for debug APK,
  release APK and play bundle — merged manifest, permissions/
  features/providers, resource table, asset and native-lib hashes,
  dex class/method inventory (proving no duplicate `org.json`
  ships), R8 mapping/keep-rule audit, dependency tree, size by
  category — with an explicit allowlist (build time, git stamp,
  signing) and every other delta explained in the PR body.
  Resolved Compose/lifecycle/savedstate versions are stated
  before/after; any bump is its own commit with device evidence.
- **Upgrade over install**: install the base build, seed library/
  settings/controls/SAF folders/saves, upgrade in place with the
  same signer, and verify grants, settings, library, game launch
  (library, frontend `content://`, `.GameStart` alias rules),
  pause/states, updater row, RA receiver, texture-pack service.
  A manifest identity checklist (activity FQCNs, alias, processes,
  exported flags, FileProvider authority, intent filters) is a
  PR 1 invariant. Fixture files from the base build (library DB,
  settings, controls, SharedPreferences stores) are opened by the
  PR 1 build and diffed; URI round-trip is property-tested.
- **DataStore**: golden-file tests — fixture written by 1.0.0 read
  by the new version, written by the new read by 1.0.0 (rollback),
  corrupt-file behaviour, same absolute path asserted. If rollback
  is not safe, that is stated in the issue/PR, not discovered.
- **Device evidence pack** in the PR body: checklist mapped 1:1
  to this section's invariants with device/Android/GPU named,
  before/after screenshots and semantics of main screens (en +
  zh, pseudo-locale, font scale, TV layout — a gate, not
  optional), artifact/dependency diffs, upgrade result, and an
  explicit device-checks-owed list. Expected commit count and
  diff size are stated up front in the issue.
- No Linux code and no new user-visible strings in PR 1. PR 1 does
  add a compile-only `jvm()` target to `:shared` — nothing shipped,
  no Linux actuals — because with an Android target alone, shared
  code purity is unchecked and every leak would surface in PR 2 as
  shared-code churn. The PR 1 gate includes
  `:shared:compileKotlinJvm` and `:shared:jvmTest`. If a change only
  makes sense for Linux, it waits for PR 2.

## 7. Linux target design (PR 2)

### 7.1 Target class

Linux handhelds first (decision D1): aarch64 SoCs of the class
Anbernic and similar ship, built-in pad and panel (landscape, square
and portrait-native-rotated panels all exist), SD-card storage,
Mesa graphics, no desktop session assumed. No hardware floor
(decision D12): the class spans an order of magnitude of RAM and
GPU capability, and the design answer is runtime capability probing
plus the §4.5 scaling tiers, not a minimum-spec line. The smallest
devices get smaller caches, lower automatic defaults and longer
starts, visibly; they do not get a refusal. The one hard boundary
is functional, not a floor: a device with no usable display/input
path through SDL2 KMS/DRM + evdev, or no aarch64 Linux userland,
cannot run a Linux build of anything, and §7.7's probe says so
plainly instead of black-screening. The reference environment
is a Buildroot-style handheld image: glibc, systemd or a simple init,
KMS/DRM display, evdev input, ALSA/PipeWire-class audio. Desktop
Linux (x86_64/aarch64, Wayland/X11 window) is a later target reusing
`jvmMain` and the seams, with a window shell instead of the KMS
shell; nothing in PR 2 may assume a desktop session, a compositor, a
system file picker, or x86_64.

### 7.2 Display and rendering

One SDL2 surface on the KMS/DRM driver, panel-native mode, vsync
page flips. Launcher and in-game menu: shared Compose UI via Skia
(§4.5). Game: Vulkan surface for parallel-RDP, EGL/GLES3 for
GLideN64 where Mesa provides it; frame pacing from vsync + the
host's existing pacing logic, with the Android compositor-deadline
input replaced by a Linux presentation-timing seam
(VK_GOOGLE_display_timing / DRM timestamps where available). GPU
selection: system Mesa/Vulkan driver only; renderer Auto by GPU
features (the `GpuRules` profile for Linux), no bundled drivers, no
trial chain (decision D6). Resolution/look/shader settings are the
same settings with the same ranges; only the *automatic* defaults
scale by tier (§3.2, §4.5). External display/dock: SDL2 display
enumeration behind the display seam; a second screen is used if the firmware exposes
it, never required.

### 7.3 Audio

SDL2 audio device (ALSA or PipeWire/Pulse backend as the firmware
provides) behind the `AudioOut` seam, preserving the ring,
resampler, latency modes and stall watchdog semantics; AAudio's
exclusive low-latency path has no direct equivalent, so latency
numbers will differ and settings copy must not promise Android
figures. The sync design is stated because AAudio's blocking
write *is* today's pacing sync and SDL audio is callback/queue
based: who blocks whom, underrun behaviour, device rate changes
and headphone-jack hotplug are designed in PR 2, not tuned after.
Volume keys are platform services (§7.7), not audio-engine
concerns.

### 7.4 Input

The built-in pad is the primary controller and must work with zero
setup: SDL2 gamecontroller where the firmware exposes it as a
gamepad, evdev fallback for pads that present as keyboard/joystick
hybrids (common on handhelds), with a built-in mapping table for
known handheld pads in the same spirit as Android's built-in pad
tables. External USB/Bluetooth pads via SDL2 gamecontroller;
keyboard for hotkeys/menu navigation where present; touchscreen as
pointer for touch controls and the editor. The shared controls
model keeps players/mappings/profiles/hotkeys; pad identity on
Linux is SDL GUID + name (or evdev name). Mappings and profiles
carry over via the data folder; device bindings are per-platform
(decision D10). Rumble via SDL2/evdev force-feedback where the
hardware has it, silently absent where it doesn't.

### 7.5 Filesystem and settings

Plain paths, no SAF. Default roots follow the handheld convention
of the data folder on the SD card; XDG directories
(`~/.config/joey64`, `~/.local/share/joey64`) are the fallback when
no card/data folder is picked, and the in-app folder browser
(§4.4 item 6) picks ROM/Game Boy/BIOS/data folders. Inside the
data folder the layout is **identical to Android's** — saves,
states, screenshots, BIOS, box art, texture packs, settings copy —
so a synced or moved card works from both (decision D7). Settings
files keep names, keys and formats; folder references are the one
platform-specific value (SAF URI vs path), stored per platform,
never synced into the other platform's settings copy. exFAT SD

The settings copy and `controls/all.json` are single synced
artifacts containing platform-specific values (folder references,
pad bindings, GPU driver selection), so the sync layer filters
by key: each platform writes only its own keys and preserves the
other platform's untouched — designed and round-trip tested
(§9), since clobbering is exactly the data loss D7 exists to
prevent.
cards, read-only system partitions and sudden card removal are
normal handheld conditions the storage seam must survive with the
same recovery behaviour Android has.

### 7.6 The core on Linux

The host loads a libretro core `.so` by path, as on Android
(decision D2). `joey64-core` is a separate (currently private)
repo, and its changes (netplay env protocol, arMLEt, parallel-RDP
tuning) are load-bearing for several features. PR 2 therefore:
designs for any core by path; bundles a stock
mupen64plus-libretro-nx aarch64 Linux core; and names in the parity
checklist what that loses (netplay rooms as implemented, some
per-game fixes) until/unless upstream publishes a Linux
joey64-core build, which would drop in through the same
`core-version.txt` + md5 mechanism. "All the features" is true of
the app and host; the core-dependent rows are honest about the
core they were tested with.

### 7.7 Packaging and platform services

First package (decision D9): one aarch64 tarball a handheld firmware
or user can unpack — trimmed bundled JRE, `:linuxApp`, host
library, stock core, data tables, launch script — with system
SDL2/Mesa/glibc as the only assumed libraries, versions stated.
One package for the whole range, not per-device builds: the §7.7
capability probe and §4.5 tiers do the adapting at runtime (D12).
Firmware packaging (Buildroot package, PortMaster-style port,
image integration) is downstream of PR 2, as is desktop packaging
(tarball/AppImage) for the later desktop target. `joey64 <rom>`
CLI for frontends, same save naming/continue rules as Android
frontend launches. Platform services behind seams, each degrading
gracefully: brightness/volume (sysfs/ALSA), battery and charging
(sysfs), suspend/resume (logind or firmware signal; designed as a state
machine — save flush ordering, DRM master loss, Vulkan/EGL
surface invalidation and recreation on resume, pad/audio
reacquire — mirroring what Android spreads across lifecycle and
surface callbacks), lid/
power-button, Wi-Fi state display only (configuration is the
firmware's job), thermal/perf stats from sysfs where readable —
shown when measurable, omitted rather than faked.

Startup runs a capability probe with user-visible diagnostics —
SDL2 drivers compiled in (KMS/DRM and Vulkan support are build
options, and Vulkan on KMS/DRM additionally needs an ICD exposing
`VK_KHR_display`, which PanVK/Turnip support varies on), GL vs
GLES availability, writable data roots (handheld `$HOME` is often
root-owned or read-only; the folder browser starts at mount
points and SD roots), and exFAT locking/fsync behaviour for
DataStore/SQLite, and the resulting scaling tier. Minimum
SDL2/Mesa versions are stated in the package — a software
requirement of the build, not a hardware floor (D12); a firmware
that cannot meet them gets a clear message, not a black screen,
and older-but-usable library versions degrade features (named in
diagnostics) rather than refusing to start where that is safe.

## 8. PR plan

### PR 1 — refactor to shared architecture (no Linux code)

First commit: this design document, alone. Then, in dependency
order, every commit passing the stated gate — no "where the
toolchain allows" (toolchains get installed, §9):

1. Version catalog extraction (mechanical; the root build's
   offline-cache `error_prone_annotations` force keeps working).
   Gate: `:app:testDebugUnitTest`, `assembleDebug`.
2. DataStore upgrade to the pinned multiplatform version, alone
   and separately revertible, with golden-file compatibility and
   rollback tests (§6). Gate: as above.
3. Resource accessor seam introduced in place in `:app`
   (`R.*`-backed), call sites converted. Gate: as above.
4. Remaining seams introduced in place in `:app`, one seam per
   commit, tests green each time. Gate: as above.
5. `:shared` skeleton: KMP + compile-only `jvm()` target, plugin
   form and version matrix as pinned in §4.7. Gate: plus
   `:shared:compileKotlinJvm`.
6. Resource generator + parity test (§4.7), generated resources
   compile-checked on the JVM target, not packaged in the APK.
7. Leaf-first package moves to `jvmCommonMain`, each package with
   its tests in the same commit; `internal` visibility changes
   called out per commit. Gate: plus `:shared:jvmTest`.
8. UI moves last (components/theme, then screens);
   `LauncherActivity` becomes a thin host.
9. CONTRIBUTING/CLAUDE.md source-set rules; `:app:testDebugUnitTest`
   kept working as a delegating alias so the translator workflow
   in CONTRIBUTING does not change.

Explicitly out of PR 1: Linux actuals, SDL2, `:linuxApp`, any
behaviour change, any string change, host C++ changes.

### PR 2 — Linux handheld target (stacked on PR 1)

1. **Shell proof first, in two halves** (§4.5), both measured
   against the §9 target table, across the handheld range, before
   feature work: (a) launcher — `:linuxApp` skeleton, SDL2/KMS
   surface, shared UI rendering and navigating with the built-in
   pad; (b) game-mode spike — host Linux build, stock core loading,
   one Vulkan and one GLES game, in-game menu overlay composited,
   audio running, re-exec round trip. Missing a target on a device
   class puts that class in a degraded tier with the number
   reported (D12); the design is revisited only if the §4.1
   scaling criterion is met, or a capability the design assumes is
   absent across the range — e.g. `VK_KHR_display` missing on
   every measurement device, losing parallel-RDP with no fallback
   designed — rather than worked around per device.
2. Game mode completion: renderer Auto profile, stats fields,
   suspend/resume state machine.
3. Linux actuals for the remaining seams: storage/paths, input
   identity, audio, database/settings drivers, folder browser,
   platform services (§7.7).
4. Feature completion against the §3.2 checklist, in checklist
   order, each row ticked with its evidence.
5. Packaging (D9), CLI launch, docs (README Linux section, building
   for handheld Linux), parity checklist in the PR body with
   anything not-yet named and reasoned.

### Reviewability strategy

PR 1 is the upstream conversation: it must be obviously behaviour-
preserving to a maintainer who may never want the Linux port. That
means small commits, moves that rename-detect, comments in the repo's
existing voice explaining why each seam is where it is, and this
document up front. PR 2 is additive: new target, new files, shared-code
changes only where a seam was missed — each such change called out in
the PR body as a PR 1 follow-up the maintainer can judge separately.

Upstream sequence, when the fork owner authorizes contact
(decision D8): issue first, per CONTRIBUTING — problem and Linux
desirability, KMP/CMP + compile-only JVM target + DataStore
upgrade as explicit asks, drawn mockups for the new screens (on-
screen keyboard, folder browser), PR 1/PR 2 split, maintenance
offer — maintainer agreement, then PR 1 referencing the issue.
The compile-only JVM target is put to the maintainer as a
trade-off with three options: (a) JVM target plus a minimal CI
workflow proposed alongside, (b) JVM target behind a Gradle
property, off by default, purity-check loss admitted, (c) no JVM
target in PR 1 and PR 2 absorbs leak-fix churn. Artifact/download
and sync-time cost are measured on a clean Gradle home and stated.
This document is fork-side working material; the upstream-facing
variant is trimmed of fork-owner framing and downstream-firmware
references before it is linked anywhere.

If Linux is declined, PR 1 is withdrawn rather than landed for
its own sake: its Android-only benefits (version catalog, in-place
seams) are structured as separately cherry-pickable early commits
the maintainer may take or leave, and the KMP module, JVM target
and resource generator have a one-commit removal path if PR 2 is
abandoned. Cost of ownership is stated plainly: after PR 1, new
screens/dependencies follow source-set rules (documented in
CONTRIBUTING/CLAUDE.md as part of PR 1), Kotlin/CMP/AGP/BOM
versions upgrade together, and a named owner — the fork owner,
until upstream says otherwise — owns JVM-target breakage and
KMP/CMP upgrades. Seam rationale lives in commit messages and
this document, not inside moved files.

Disclosure, matching the README's own standard, goes in the issue
and both PRs: tools used to produce the design and code, who
human-reviewed them, what verification was actually run, and
device-testing status stated honestly (including "none yet" when
true). Commit subjects keep the repo's plain-sentence convention;
no trailers unless upstream asks for them.

## 9. Testing and verification

Per PR, honestly scoped:

- **Development machine**: toolchains get installed as the work
  requires them — JDK, Gradle, Android SDK/NDK, SDL2, aarch64
  cross-compilers — rather than "not installed" being treated as a
  verification limit. Work is verified by building and running it
  wherever that is possible: unit tests, APK builds and comparison,
  JVM-target compile and tests, Linux host cross-compile, shell
  proof under KMS/DRM emulation (vkms) or a virtual display —
  which proves logic, layout and input translation, and proves
  nothing about Skia-GLES interop on handheld Mesa,
  `VK_KHR_display`, panel rotation or pad presentation; those
  stay device checks. Cross-compile proves compilation, not
  running. The genuinely unverifiable-here list is
  short and named: real handheld hardware behaviour (panel, pad,
  suspend, thermals), Android device behaviour, and anything
  depending on the private joey64-core. Nothing in either PR may
  claim those were tested when they weren't; everything else is
  expected to be run, not argued.
- **CI**: upstream has none for builds. These PRs should not smuggle
  in a CI system; a minimal workflow (unit tests + JVM compile) can
  be proposed separately if the maintainer wants it. Until then,
  verification is local + maintainer device testing, as today.
- **PR 1**: per-commit gates as listed in §8 (including
  lint/NewApi from the `:shared` commit on, and the DataStore
  commit's golden tests); artifact comparison and device evidence
  pack exactly as §6 specifies — §6 is normative, this section
  does not shrink it. Device evidence is owed by the fork owner
  before upstream contact, on named hardware; until then PR 1 is
  honestly incomplete fork-side. PR 2's device matrix owed-list
  (GPU families, panel rotations, pad presentations) is sized
  against the README's Android device table, not one device.
- **PR 2 shell proof targets** — one table, referenced by §4.5/§8.
  No hardware floor (D12): fixture is a measurement range — named
  handhelds spanning the class (smallest-RAM device available,
  a mid-range device, a roomy device), panel-native resolution,
  500-game library with covers, warm SD card — and every metric is
  reported per device/tier as a scaling curve, not as pass/fail
  against a floor. Targets: launcher RSS (steady state, after
  scroll) ≤ 300 MB; game-mode total resident (JVM + host + core +
  rewind ring) ≤ 900 MB; cold start exec → interactive library
  ≤ 3 s; launcher → first game frame and game → interactive
  launcher ≤ 2 s each; library scroll frame time p95 ≤ panel
  frame interval (capped at 60 Hz for measurement); overlay menu
  upload ≤ 1 frame at bounded 30 Hz pop-up updates;
  software-raster diagnostic mode ≥ 15 fps library scroll.
  Where a device misses a target, the report states the measured
  number, the tier tuning applied, and the resulting experience —
  degraded and named beats excluded. The only failure that stops
  PR 2 is the §4.1 scaling criterion. Input-to-photon is reported
  with method (high-speed camera) against the Android build on
  comparable hardware, not gated on an unmeasurable "one frame"
  claim.
- **PR 2**: `jvmTest` + `commonTest`; dev-machine-verifiable and
  required: data-folder round trip Android fixture → Linux →
  back (D7), controls JSON both ways (D10), backup/restore round
  trip, resource parity test, netplay two-instance loopback,
  RA/ScreenScraper/feed against mock servers, headless SDL
  dummy-driver integration with a fake libretro core, native host
  tests (rewind/pace/utf16 + devtools Python), exFAT-image
  DataStore/SQLite locking tests. Linux build from clean
  checkout documented and reproduced; game mode measured across
  the handheld range (smallest available device included; Vulkan +
  GLES paths, built-in pad, suspend/resume, SD-card data folder,
  tier behaviour at each point); parity checklist rows each
  with a stated check. Device checks owed are listed in the PR
  body, not implied done.

## 10. Risks, unknowns, decisions

Risks: JVM footprint/startup on small-RAM handhelds — with no
hardware floor (D12) this is the sharpest tension in the design:
a trimmed JRE + Compose/Skia launcher has a real resident floor of
its own, and on a 1 GB-class device shared with host+core+rewind
the constrained tier may mean small caches, slow cold starts and
no headroom for texture-pack conversion beside anything. The
mitigations are the §4.5 tiers, re-exec process isolation, and
honest per-tier reporting; the shell proof is PR 2's first step
precisely so the scaling curve is measured before feature work,
and §4.1 states what curve would trigger the native-shell
fallback instead of quietly raising a floor later; Compose scene
hosting outside a window is our code, on scene APIs that may shift between Compose
Multiplatform versions; Skia GL interop on handheld Mesa drivers
(software-raster fallback exists, at a frame-rate cost); built-in
pad presentation varies by firmware (evdev fallback + mapping
tables); Compose Multiplatform version coupling to the Android
Compose BOM; resource generation touching the translation workflow
(D4); SAF-URI storage seam touching library/settings formats (§6);
core availability on Linux (D2); maintainer appetite — CONTRIBUTING
asks for an issue first, and the honest answer may be "not now",
which is why PR 1 is structured to be withdrawn cleanly if
Linux is declined (§8). Handheld-first
cuts both ways there: it is the maintainer's own device class, and
it is also more shell code than a desktop window would have been.
SDL2 vs SDL3: SDL2, for handheld firmware availability; the shell
seam keeps SDL3 a later swap.

Further named risks, each with its mitigation section:
`VK_KHR_display` absence on some Mesa/ICD combinations killing
Vulkan on KMS (§7.7 probe, §8 shell proof); exFAT fsync/locking
and sudden card removal (§7.5, §9 image tests); plaintext RA
credential file and zip/.7z extraction safety for ROMs, texture
packs and backup restore (§4.4.15, shared extraction code audited
for path traversal); suspend/resume state machine (§7.7); SDL2
build-option variance across firmwares (§7.7 probe); JRE
redistribution notices and stock-core provenance/licence in the
tarball, including host↔core env-protocol mismatch behaviour
(degrade with a message, never crash); native-library provenance
for Linux aarch64 (Skiko, librashader — including its desktop-GL
requirement on the GLES path — libvosk, JDBC SQLite). Those
library checks are doable on the development machine now, before
PR 2, by installing toolchains and building/fetching the
artifacts; they are a pre-PR-2 verification list, not a discovery
for mid-port.

### 10.1 Decisions (resolved 2026-12-19)

- **D1. Target class**: Linux handhelds first (Anbernic-class),
  desktop later. (§1, §7.1)
- **D2. Core**: any core by path; bundle stock
  mupen64plus-libretro-nx aarch64 core in PR 2; name the gaps. (§7.6)
- **D3. In-game menu**: Compose composited over the game picture;
  no second window exists on the target. (§4.5)
- **D4. Strings/resources**: `strings.xml` stays canonical;
  shared resources are generated from it in PR 1 so the documented
  translation workflow is untouched. (§4.7)
- **D5. Base**: latest upstream `main` @ `5449f7d1` (0.2.17).
- **D6. Parity exceptions**: no bundled GPU drivers/driver trial on
  Linux, updater notify-only, no RAOfflineProxy, touch controls
  kept. (§3.2)
- **D7. Data folder**: identical layout both platforms; folder
  references per-platform. (§7.5)
- **D8. Upstream approach**: this document as PR 1's first commit
  in the fork; issue text prepared locally; nothing sent upstream
  until the fork owner says so.
- **D9. Packaging**: handheld-installable aarch64 tarball first;
  firmware and desktop packaging later. (§7.7)
- **D10. Controls identity**: mappings/profiles carry over; pad
  bindings per-platform. (§7.4)
- **D11. Host location**: C++ host stays in `app/src/main/cpp/`
  through both PRs. (§4.6)
- **D12. No hardware floor** (2026-12-19, superseding the earlier
  2 GB RAM gate-floor language wherever it appeared): no
  minimum-spec exclusion across Linux handhelds; scale down as far
  as reasonably possible via runtime capability probing and
  §4.5 tiers; §9 numbers are measurement targets per device
  class, reference devices are measurement points across the
  range, and only the §4.1 scaling criterion — not a device
  missing a target — revisits the JVM-shell architecture.
  (§1, §3.2, §4.1, §4.5, §7.1, §8, §9)

### 10.2 Open questions the handheld pivot creates

None of these block the architecture choice; each is answered by
the PR 2 shell proof or by device testing, and is recorded here so
it is not rediscovered late:

Measurement-device choice does block §9 measurability and is
needed before the shell proof; the rest are
decided-pending-device-confirmation (trimmed JRE in tarball,
suspend contract as designed in §7.7). There is no RAM floor to
confirm (D12).

- Which handhelds form the §9 measurement range — in particular
  the smallest-RAM device available to measure the constrained
  tier on, since that end of the curve is where D12 bites?
- Does the reference firmware expose the built-in pad as SDL
  gamecontroller, evdev joystick, or keyboard — and is there a
  system SDL2 with KMS/DRM, or must SDL2 be bundled?
- Suspend/resume contract: logind, firmware signal, or process
  freeze — and who owns the power button?
- Is a trimmed JRE acceptable in firmware images, or must the
  runtime be a system package the firmware provides?

## Appendix: survey notes

Upstream `main` @ `5449f7d1`, 1,059 files, ~43 MB clone; tags to
v0.2.17; a `cand-1217` remote branch also exists. Single Gradle module
`:app`; Kotlin 2.2.21, AGP 8.13.2, Compose BOM 2025.06.00, NDK
27.3.13750724, minSdk 29, target/compileSdk 36, arm64-v8a only,
versionName 0.2.17 / versionCode 26. `MainActivity.kt` ~5,700 lines,
`LauncherActivity.kt` ~700, `NativeBridge.kt` ~355. No build/test CI.
Core recorded in `core-version.txt`: joey64-core branch
`corepush-1215` @ `ad57eebf`, md5 `4c8764008d55ef3ee11c02e9cdab9fbd`,
`.so` not committed. thimsy-os pins the v0.2.14 APK as its Android
default N64 emulator (hotkeys F2/F4/F6/F8, first-run seeding); none of
that is upstream-shaped and none of it enters these PRs.

## Appendix: PR 1 implementation notes and deviations

Recorded as PR 1 landed, where the implementation differs from the design
above or adds a mechanism the design did not name. The PR description
carries the same list for reviewers who do not read this far.

- **Typed resource ids (§4.7).** Shared code names strings, plurals,
  drawables and fonts by generated ids (`Str`, `Plurals`, `Drawables`,
  `FontRes`), not by `R` ids. Each id is a value class (`StrId`,
  `PluralId`, `DrawableId`, `FontId`) wrapping a stable FNV-1a hash of the
  resource name, so it cannot be passed to an Android API expecting an `R`
  id (the first version used plain sequential `Int`s, and review found
  call sites doing exactly that — `stringResource(Str.…)` compiles and
  crashes) and inserting a string renumbers nothing. On Android a
  generated `ResTable` translates an id back to the exact `R` id it always
  was; on the JVM target a generated `ResJvm` maps it to the Compose
  resource. Nothing persists these ids. A unit test re-derives the hashes,
  checks the tables agree, scans for Android resource-id sinks outside the
  actuals, and fails on dead resources (the typed ids are the real guard;
  the scan catches a future Int carrier reopening the class). Float format specs
  (`%1$.1f`), which Compose resources cannot express, are recorded by the
  generator in a table the JVM `resString`/`resPlural` actuals apply.
  Strings with a literal `%` (`formatted="false"`) are recorded too:
  every resolver refuses format args for them, and the no-arg form never
  runs the formatter, so a literal `%` cannot crash formatting.
- **KeyValueStore seam (beyond seam 3).** Seam 3 covers DataStore; the many
  `SharedPreferences` sites got their own seam, `KeyValueStore`, mirroring
  the SharedPreferences contract 1:1 (editor batches, apply/commit, typed
  `all()`), with an Android actual that delegates without caching, so the
  `shared_prefs/*.xml` files are byte-identical.
- **LibraryDb executor seam.** `LibraryDb`'s logic moved to `jvmCommonMain`
  over a `SqlExecutor`/`SqlSession`/`RowCursor` seam; the Android actual is
  the same `SQLiteOpenHelper` (schema, WAL, foreign keys, upgrade steps
  verbatim), so `library.db` is unchanged.
- **Seams live in `jvmCommonMain`, not all in `commonMain` (§4.4).** The
  seam interfaces that need `File`/`InputStream` forced the file's source
  set; Clipboard and UrlOpener sit beside them for now and can move down
  when a non-JVM target exists. `Words`, `JLog`, `PadKey`/`PadAxis` and the
  `KeyValueStore`/`SqlExecutor` contracts are in `commonMain`. The seams
  that exist in PR 1 (BundledAssets, Clipboard, ShareService, UrlOpener)
  are wired at real call sites; the design's other seams (picked folder,
  pad identity, app dirs, build info, credential store) arrive with PR 2's
  shell, where a second implementation can show whether the shape fits.
- **JVM actuals exist in PR 1 (§4.2).** The compile-only `jvm()` target has
  real actuals where they are trivial (resource text, float formatting, the
  one-window token) and named stubs where PR 2 owns the work (`resPainter`
  draws nothing, `resFontFamily` is the platform default, back handling is
  a no-op). Generated Compose resources live in a `customDirectory`
  under `build/generated`, not in `commonMain/composeResources`, so Android
  never packages the resources runtime.
- **Screens mostly stay in `:app` for now.** The theme, first components
  and all clean logic packages moved; the screens and `JoeyDialog` are held
  because their focus/popup/key behaviour cannot be verified without a
  device, and moving them unverified would break PR 1's unchanged
  guarantee. They move package by package as each is device-checked, or in
  PR 2 behind the same seams.
- **Lint/NewApi is not yet in the gate (§4.2, §9).** `minSdk = 29` is pinned
  on `:shared` so lint can catch desktop-JVM APIs absent on the oldest
  Android, but nothing runs lint yet; wiring it (and fixing what it finds in
  pre-existing code) is left as a named follow-up rather than silently
  expanding PR 1.
