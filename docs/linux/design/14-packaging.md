# Packaging: the `joey64 <rom>` CLI, the tarball, the capability probe and the parity walk

> Design only. Item 14 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

## Problem

Items 1 to 13 make Joey64 run on Linux. Nothing yet turns that into something a handheld firmware, a frontend or a user can install and start, and nothing proves that every Android feature arrived. Android has all three of these today:

**A frontend start contract.** Android takes a game from any app through `MainActivity`'s exported `VIEW` filter (`app/src/main/AndroidManifest.xml:60-75`, mime types octet-stream, zip, x-zip-compressed, x-7z-compressed), documented for frontends in `README.md:241-278`. Its rules:

- Extras from another app are dropped: only Joey64's own starts through the non-exported `.GameStart` alias carry the launcher's extras (`AndroidManifest.xml:76-82`; `MainActivity.kt:78-84` `fromJoey64`; the list `MainActivity.kt:6012-6016` `LAUNCHER_EXTRAS`; `README.md:252` "Extras: none").
- A start from another app is an "outside start" and Settings › Saves › Continue on Play applies: Never starts fresh, Always loads the picked state, Ask shows Pick where to start and B there closes the game screen back to the frontend (`MainActivity.kt:2570-2578` `outsideStart`, `:2588-2638` `checkOutsideStart`, `:2640-2644` B closes; `README.md:263-265`).
- Saves, states and per-game settings follow the file name (`README.md:257-260`).
- Play time and last played are recorded for a library game a frontend started, measured in uptime so time asleep is not play (`MainActivity.kt:2961-2966` sets `frontendPlay` only when the start has no library MD5; `:5659-5677` `recordFrontendPlay`; `:5679-5680` at session end; `README.md:266-267`).
- `files/recent.json` lists recently played games newest first, at most 50, written whole through a `.part` file at start and again at quit, for JoeyOS's Recently Played (`RecentlyPlayed.kt:10-21`, `:36-55` `merge`, `:81-92` `record`; called at `MainActivity.kt:3276-3277` and `:4474`).
- Quit returns to whatever started the game; Quit to: Exit Joey64 closes every Joey64 screen (`MainActivity.kt:4447-4479` `quitToLibrary`, `:4476-4477`; `QuitTo` in `shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/controls/ControlsModel.kt:384-387`; `README.md:268-269`).
- A game that does not start closes the game screen instead of leaving it black (`MainActivity.kt:3147-3156` `notStarted`).
- A 64DD disk from a frontend boots alone with the IPL; disks that also need a cartridge start only from the library, which pairs them (`README.md:270-272`; `MainActivity.kt:2367-2383` `resolveDdCart` returns null with no launcher extra; `:5999` "without it a disk boots alone").
- One game per process: a ROM sent while a game runs switches games through a fresh process, and a bare start while a game runs is ignored (`MainActivity.kt:159-163`; `RestartActivity` in its own process, `AndroidManifest.xml:114-121`).
- `file://` paths from GammaOS Nano are mapped to a folder grant (`launcher/storage/FileLaunch.kt:6-52`), and a start while GammaOS Nano holds DRM closes at once with a log line (`GammaOsNano.kt:5-21`; `MainActivity.kt:157-158`; `LauncherActivity.kt:235-236`). Both are Android-only mechanisms.

**A package with checked contents.** The release build refuses to ship a core, driver or library whose md5 is not the recorded one: `checkBundledFiles` (`app/build.gradle.kts:48-96`, wired into release builds at `:232`) reads the core's md5 from `core-version.txt` (`core-version.txt:1-7`, written by `devtools/bundle-core.sh:14-23`), refuses a core that lacks the netplay environment names (`app/build.gradle.kts:71-78`), checks `liblibrashader_capi.so` and `libvosk.so` (`:89-92`) and refuses unlisted driver files (`:82-88`). Licence texts ship in `app/src/main/assets/licenses/` and are listed in Settings › About › Open-source licences (`launcher/screens/LicencesPopups.kt:50-66` for `OssEntry`, `:75-151` for the list).

**Docs.** `README.md` has Building (`:280-291`) and Layout (`:293-302`); `CONTRIBUTING.md:48-56` states which source set may use what.

On Linux none of this exists. The port design fixes the shape: one aarch64 tarball with a trimmed JRE, `:linuxApp`, the host library, a core (a stock core in D2, joey64-core since plan open question 4 amended it), data tables and a launch script, system SDL2, Mesa and glibc assumed with versions stated (`docs/linux-port-design.md:994-998`, D9); a `joey64 <rom>` CLI with Android's save naming and continue rules (`:1002-1004`); exit codes for quit-to-launcher, quit-to-frontend and crash, a lock file for one instance, and a crash-loop guard (`:660-667`); a startup capability probe with visible diagnostics (`:1015-1027`); and scaling tiers chosen from probed RAM, GPU and panel, logged and overridable (`:620-628`, D12). The plan makes this item own the frontend launches row, the packaging row and the final parity walk (`docs/linux/design/00-plan.md:134-136`, `:219-220`).

## Goal

A handheld firmware or a user downloads one tarball from the fork's GitHub releases, which carry one for every tagged version from the first release on, unpacks it, runs `joey64` for the library or `joey64 <rom>` from a frontend, and gets Android's frontend behaviour with documented exit codes; the tarball's contents are checked like Android's release; the first start tells the user plainly what the device can and cannot do; and the item closes the port with a walked parity checklist in which every row has evidence.

## Shared core and platform layers

Most of this item is Linux packaging by nature: a process started by argv, a lock file, a POSIX launch script, a tarball with a JRE and a probe of the Linux display stack have no Android counterpart. What is behaviour rather than packaging stays in the shared core: every frontend-start rule is item 9's shared session controller, which both the Android intent and the Linux CLI call; `RecentlyPlayed` moves to `shared/src/jvmCommonMain`; the About and licences screens stay one shared screen fed by per-platform lists; and the release check of the bundled files, with the scripts that record the core and vosk, is one piece of build logic with a target for each platform, not a Linux copy.

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| Frontend-start rules (outside start, Continue on Play, file-name saves, play time, 64DD alone, not started) | item 9's session controller (jvmCommonMain), from `MainActivity.kt:2570-2644,2961-2966,3147-3156,5659-5680` | the exported `VIEW` filter and the `.GameStart` alias (`AndroidManifest.xml:60-82`) | `LaunchArgs` to `FrontendStart(path)`, `outside = true` | how a start arrives: an intent or an argv |
| Play-time clock | item 9's `recordFrontendPlay` logic | `SystemClock.uptimeMillis` (`MainActivity.kt:2966,5666`) | `System.nanoTime()` | the clock call only |
| Session end to the caller | item 9's end reasons | `finish()` and `finishAffinity()` | `ExitCode` table | process exit codes are how a Linux caller hears the end |
| Single instance | none | Android's task model hands a ROM to the running game (`MainActivity.kt:159-163`) | `InstanceLock` (`flock`) and the script's lock | an operating-system lock |
| Launch script and mode loop | none | Android starts processes itself | `bin/joey64` | it runs before any JVM exists |
| Recently played | `RecentlyPlayed.kt` (`merge`, `Entry`, `record(File)`), moved from `RecentlyPlayed.kt:23-55,81-92` | `pathFromDocumentId`, `pathOf(Uri)` (`:61-78`), `getExternalFilesDir(null)` | item 4's app files folder, `file://` URIs | Android's document URIs |
| Release check of bundled files | one task class in a new `buildSrc/` (`BundledFileCheck`): md5 against a record, the `core-version` reader, the netplay name scan, the licence-file rule, moved out of `app/build.gradle.kts:48-96` | `:app`'s `checkBundledFiles` configures it with `jniLibs` and `assets/drivers` | `:linuxApp`'s `checkLinuxBundledFiles` configures it with the tarball tree and adds the `DT_NEEDED` check | which files each package carries |
| Core and vosk records | `devtools/bundle-core.sh` and `devtools/fetch-vosk.sh`, one field writer each, with a `TARGET` argument | `TARGET=android-arm64` (today's paths, `bundle-core.sh:7-9`, `fetch-vosk.sh:9-14`) | `TARGET=linux-aarch64`, writing `core-version-linux.txt` | a different binary per ABI and libc |
| Data tables and resources | `app/src/main/assets` (one tree) and the `:shared` Compose resources, read through item 4's `BundledAssets` | APK assets | `share/joey64/assets` | file location only |
| Tarball, JRE, CDS | none | the APK | `linuxTarball`, jlink | the package format |
| Capability probe | `MemInfo` (item 13's shared `/proc/meminfo` parser) | none | `CapabilityProbe` through item 2's JNI to SDL, EGL and Vulkan | it probes the Linux display stack |
| Device info rows | item 8's About screen and its `DeviceInfo` seam (`08-settings-controls-screens.md:243-244`) | today's `Build` code | the probe's report as the `DeviceInfo` Linux actual | the source of the facts |
| Scaling tiers | none | none (Android has no tiers) | `ScalingTier` and the script's heap choice | a Linux decision (D12); Android sizes by its own memory class |
| Licences list | `OssEntry` list with a platform field, in `LicencesPopups.kt` as item 8 moves it | Android entries | Linux entries | which components each package ships |

Shared-core share (an estimate from this design's file list): about 250 lines shared (the `RecentlyPlayed` move, about 70; `BundledFileCheck`, about 90, moved from `:app`; the scripts' target arguments and the `OssEntry` platform field, about 40; the frontend rules themselves are item 9's and not counted here), against about 1,100 lines of Linux layer (`LaunchArgs`, `ExitCode`, `InstanceLock`, `CapabilityProbe`, `ScalingTier`, the launch script, the tarball task and `check-linux-deps.py`) and about 20 lines of Android layer. Roughly a fifth of the item's new or moved code is shared, which is what packaging allows.

## Scope

- The CLI: arguments, the frontend-start path into item 9's session controller, exit codes, single instance, `--probe`, `--version`.
- `RecentlyPlayed` moved to shared code and written on Linux.
- The launch script and its mode loop around item 3's process model.
- The tarball: jlink JRE, CDS archive handling, `:linuxApp` jars, host libraries, joey64-core with a Linux `core-version` record (the stock core as the fallback build), data tables, licences, `REQUIREMENTS`, `SOURCE.txt`, a Gradle task that builds it and a Linux `checkBundledFiles`.
- The capability probe and the scaling tiers.
- Docs: README Linux section, `docs/linux/building.md`, CONTRIBUTING source-set rules.
- `docs/linux/parity-checklist.md`, the walked parity map.
- The distribution posture: a not-official Linux tarball on the fork's GitHub releases for every tagged version, from the first release on, and the release steps.

## Not in scope

- The process model itself (re-exec, restart, crash guard, signal handling, suspend): item 3. This item's launch script runs item 3's modes and relays its codes.
- The JVM flag set and the trimmed module list: item 1 measures and names them; this item packages them.
- Where settings, caches and the data folder live, and the per-platform folder references: item 4.
- Continue on Play, quit saves, play-time recording and state loading as logic: item 9 moves them out of `MainActivity` into the shared session controller. This item calls that controller as a frontend start and tests the result.
- The About and licences screens: item 8. This item supplies the licence files and the list entries for Linux.
- Renderer Auto, Vulkan use and what the tier does to video defaults: item 11. Netplay row gating for a core without the netplay branch: item 12. VRU and its library: item 13.
- Anything thimsy-os specific (the Buildroot package, the emulator definition, first-run seeding): item 15.
- Desktop Linux packaging (D1, port design §7.7).

## Proposed design

### 1. The CLI

`joey64` with no game starts launcher mode (the library), as Android's app icon opens `LauncherActivity` (`AndroidManifest.xml:87-98`). With a game it is a frontend start:

```
joey64                       the library
joey64 [--] <game file>      play this game, then return to the caller
joey64 --probe               print the capability report as JSON, exit 0
joey64 --version             print version, fork commit, core commit, exit 0
joey64 --help
```

- `<game file>` is a plain path (relative paths resolved against the working folder). Accepted files are Android's: `.z64`, `.n64`, `.v64`, plain or in `.zip`/`.7z` (the first N64 ROM inside), `.ndd` and `.d64` disks (`README.md:251`). A file that does not exist, is a folder, or cannot be read gives exit 2 and one stderr line.
- No option passes game data. Android drops another app's extras (`MainActivity.kt:6012-6016`); the CLI has no `--state`, `--title`, `--cart` or netplay flags, so a frontend cannot name a state, a room or a cartridge. Joey64's own game starts never go through the CLI: they are item 3's internal mode switch with its launch state file.
- The parsed request is `FrontendStart(path: File)`, handed to item 9's controller with `outside = true`, the same flag `MainActivity.outsideStart` computes. From there item 9's shared code applies Continue on Play, the file-name save naming, the dropped extras rule and `frontendPlay`, exactly as `MainActivity.kt:2570-2644` and `:2961-2966` do.
- Play time on Linux is measured with `System.nanoTime()` (CLOCK_MONOTONIC, which stops during suspend), matching Android's `uptimeMillis` (`MainActivity.kt:5660-5667`).
- A 64DD disk boots alone, as on Android (`README.md:270-272`; open question 2, decided).
- `FileLaunch` (SAF document ids) and `GammaOsNano` (Android system properties) stay in `:app`. Linux needs no path-to-grant mapping. The GammaOS Nano guard's purpose, never hanging on a display another process holds, is the probe's DRM check (section 6).

New files: `linuxApp/src/main/kotlin/com/joeysretro/joey64/linux/cli/LaunchArgs.kt` (parsing, pure), `cli/ExitCode.kt` (the table below), `cli/InstanceLock.kt`.

### 2. Exit codes

The caller sees one process. Codes it can see:

| Code | Meaning | Android equivalent |
|---|---|---|
| 0 | Normal end: Quit (to Library or Exit Joey64) after a frontend start, B on Pick where to start, or leaving the library | `finish()` / `finishAffinity()` back to the frontend (`MainActivity.kt:4476-4477`, `:2644`) |
| 2 | Bad arguments, or the file is missing or unreadable before anything starts | none (an intent with no readable data) |
| 3 | The game did not start: unreadable ROM, core refused it, disk with no IPL BIOS. A one-line reason on stderr and in the session log | `notStarted` closes the screen (`MainActivity.kt:3147-3156`) |
| 4 | Another Joey64 is running (section 3) | none: Android hands the ROM to the running game; Linux refuses (open question 3, decided) |
| 5 | No usable display, input or GL path: the probe's fatal result (section 6) | the GammaOS Nano guard's close (`GammaOsNano.kt:10-11`) |
| 70 | Crash: an uncaught error in either mode, or the crash-loop guard gave up | a process death |
| 128+n | Killed by signal n (the shell's convention; SIGTERM is handled and ends with 0 after the recovery state and save RAM are written, with no quit save, item 3's open question 1) | Android killing the process |

Internal codes between modes (to launcher, to game, restart game) are item 3's and never reach a caller: the launch script (section 4) consumes them. This doc reserves 10 to 19 for them; if item 3's doc names other values, item 3's values win and the script follows.

Quit to Library after a frontend start ends the process with 0, as Android's `finish()` returns to the frontend (`README.md:268`): a frontend-started process never opens the library.

### 3. Single instance

`InstanceLock` takes `flock(LOCK_EX | LOCK_NB)` on `joey64.lock` in item 4's runtime folder (`$XDG_RUNTIME_DIR/joey64`, else the cache folder). The kernel drops the lock when the process dies, so `kill -9` leaves no stale lock. The lock is held across mode switches: the launch script holds it, not the JVM, so a re-exec cannot lose it. A second `joey64` while one runs gets exit 4 with "Joey64 is already running (pid N)". Android instead hands a ROM to the running game (`MainActivity.kt:159`); on bare KMS only one process owns the display, so the second start can only come from a shell. Open question 3, decided by Kristopher on 2026-12-21: refuse with exit 4.

### 4. The launch script

`bin/joey64` is POSIX `sh` (no bash on minimal images). It:

1. Resolves its own folder (`readlink -f "$0"`), so the tarball runs from anywhere, including a read-only `/usr` or `/opt`. It writes nothing beside itself.
2. Takes the lock (`flock` from util-linux, else a `mkdir` lock with a pid file, checked for a live pid).
3. Picks the heap tier from `/proc/meminfo` and the override (section 7), and builds the JVM options from item 1's table for that tier.
4. Sets `-Djava.library.path` and Skiko's `skiko.library.path` to the tarball's `lib/native`, so nothing is extracted to `$HOME` or to a `noexec` card (port design `:682-688`).
5. Runs the CDS step (section 5).
6. Runs `jre/bin/java ... -jar lib/app/joey64.jar "$@"` and loops on item 3's internal codes: "to game" runs the JVM in game mode with item 3's state file, "to launcher" runs launcher mode, "restart game" runs game mode again. Each turn starts a fresh JVM after the last has exited, so two JVMs are never resident (port design `:634-637`). Any other code leaves the loop and becomes the script's exit code.
7. Counts crashes: three exits of 70 in 60 s from game mode started by the library return to launcher mode with item 3's visible error; from a frontend start the first 70 is returned to the caller at once.
8. Traps SIGTERM, SIGINT and SIGHUP, forwards each to the running JVM and waits for it, and starts no further mode after one. A firmware's close step (SIGTERM, then SIGKILL after a grace) therefore reaches item 3's handler, which writes the recovery state and save RAM (no quit save, item 3's open question 1, decided) before the JVM exits; the script then exits with the JVM's code.

The script is short enough to read in one sitting and is tested with a fake `java` (Testing).

### 5. The tarball (D9)

Built by `./gradlew :linuxApp:linuxTarball` into `linuxApp/build/dist/joey64-<versionName>-linux-aarch64.tar.zst` (a `.tar.gz` beside it for firmwares without zstd). Layout:

```
joey64-<version>-linux-aarch64/
  bin/joey64                      the launch script
  jre/                            jlink image (legal/ kept)
  lib/app/*.jar                   :linuxApp, :shared (jvm), Compose, Skiko, kotlinx, sqlite-jdbc, xz, commons-compress
  lib/native/libjoey64host.so     item 2's host
  lib/native/libjoey64sevenz.so   the 7z helper with its path entry (port design §4.6)
  lib/native/liblibrashader_capi.so
  lib/native/libvosk.so
  lib/native/libskiko-linux-arm64.so, libsqlitejdbc.so   unpacked from their jars
  lib/core/mupen64plus_next_libretro.so
  share/joey64/assets/            app/src/main/assets minus drivers/ and licenses/
  share/joey64/licenses/          section 9
  share/joey64/core-version-linux.txt
  share/joey64/REQUIREMENTS       system libraries and minimum versions
  share/joey64/SOURCE.txt         fork commit, core commit, JDK build, librashader, vosk, each with its source URL
  share/joey64/VERSION
```

- **JRE.** `jlink --add-modules <item 1's list> --strip-debug --no-header-files --no-man-pages --compress=zip-6 --generate-cds-archive` from a pinned aarch64 JDK's jmods (provider, version and sha256 recorded in `gradle/libs.versions.toml` and `SOURCE.txt`). `jlink` copies each module's licence files into `jre/legal/`, which ship as they are. A Gradle check fails the build when the module list gains `java.desktop` (port design `:684-685`).
- **CDS.** The jlink step writes a base archive for the JDK's own classes into `jre/lib/server/`. The app's classes get a dynamic archive, one per mode because launcher and game load different classes; the launcher's is made while a script walks through its pages (`devtools/linux/cds-walk.txt`). A release ships them in `lib/cds/joey64-<mode>.jsa` (`devtools/linux/add-cds.sh`; changed from the first-run archive, which the JVM writes only as a run ends, with the user waiting to get home). They are made with the jars' times at 0, which the JVM takes for "don't compare", since an image gives the files a time of its own. They fit only the folder they were made in, `/usr/lib/joey64` (`lib/cds/place`). Without a shipped one, or in another folder: `-XX:+AutoCreateSharedArchive -XX:SharedArchiveFile=<cache>/joey64-<version>-<mode>.jsa`. The version in the name invalidates it on update; the script deletes `joey64-*.jsa` files of other versions. The JVM rejects and rebuilds an archive whose classpath changed, so a stale file costs one slow start, never a crash. The cache folder is item 4's.
- **Data tables.** Everything in `app/src/main/assets` (`blocklists/`, `boxart/`, `fznames.tsv`, `gametrim.tsv`, `n64-players.tsv`, `pakdb.tsv`, `pakonly.tsv`, `pipelines/`, `savetypes.tsv`, `tpakauto.tsv`, `tpakdb.tsv`) except `drivers/` (D6). Item 4's `BundledAssets` actual reads `share/joey64/assets`. Compose resources (strings, drawables, fonts, raw sounds) are inside the `:shared` jar, generated from `res/` (D4).
- **The core (D2, amended by plan open question 4).** joey64-core, the core Android bundles, built for aarch64 glibc from the commit Android's `core-version.txt` records (today `branch: claude/shader-prod-1220`, `commit: 959868eb5ff7...`, `core-version.txt:3-4`), with `GLES3=1` (the flag of Android's build, `CLAUDE.md:24`) and parallel-RDP and parallel-RSP built in, so one core serves GLideN64 on GLES and parallel-RDP where Vulkan exists. It is recorded by the existing `devtools/bundle-core.sh` run with `TARGET=linux-aarch64`, which takes the Linux source and destination and writes the same field block (`devtools/bundle-core.sh:14-23`) to another file, rather than a Linux copy of the script (changed for the shared core). It writes `core-version-linux.txt` with the same fields (`repo`, `branch`, `commit`, `uncommitted`, `built`, `md5`) plus `flags:` (the make flags). `repo`, `branch` and `commit` are those of Android's `core-version.txt` for the same release, and the release check fails when they differ, so both platforms ship one core version. The source is cloned from joey64-core's public repository (JoeysRetroHandhelds/joey64-core, GPLv2 or later); no Linux build of it has been tried yet, and the README documents only ndk-build, so the first one may need build changes in the core (for example ARM fast paths switched on only under `__ANDROID__`, inferred). This design contacts no one (D8).
- **The fallback core.** For a joey64-core commit that does not build on Linux, `docs/linux/building.md` keeps the recipe for a stock `mupen64plus-libretro-nx` built from a pinned commit with the same flags and recorded the same way (`repo: libretro/mupen64plus-libretro-nx`). It is a fallback build only: `CoreFeatures` (item 11, section 10) reads which joey64-core extensions the core exports and hides the rows it lacks (netplay rooms in item 12, texture packs and warm-up in item 11), and the check below writes `netplay: no` into the record so item 12 hides the rooms from that fact as well. Any other core still loads by path (port design §7.6, D2's "any core by path").
- **Host libraries** are item 2's build output. `libvosk.so` comes from vosk's Linux aarch64 release and `liblibrashader_capi.so` from a Linux build of the pinned librashader, each fetched or built by the existing `devtools/fetch-vosk.sh` and `devtools/build-librashader.sh` with `TARGET=linux-aarch64`, which records its md5 beside Android's (changed for the shared core: one script per component, a target each).
- **One release check, two configurations.** The body of `checkBundledFiles` (`app/build.gradle.kts:48-96`) moves into a task class `BundledFileCheck` in a new `buildSrc/`, with inputs for the files, their recorded md5s, the core-version file, the netplay names and the licence folder; `:app` configures it with today's inputs, so Android's release check passes and fails as before, with the same messages (changed for the shared core, rather than a second copy of the md5 and core-version code in `:linuxApp`).
- **`checkLinuxBundledFiles`** (`linuxApp/build.gradle.kts`), a `BundledFileCheck` wired before `linuxTarball`: the core's md5 against `core-version-linux.txt`; for a joey64-core record, that the core reads `N64_NETPLAY` and `N64_NETPLAY_KEY`, with Android's check and message (`app/build.gradle.kts:71-78`), and that its `branch` and `commit` match `core-version.txt`; for the fallback record, `netplay: no` in place of that refusal; vosk's and librashader's md5; every ELF's `DT_NEEDED` is in the tarball or on `REQUIREMENTS`' list (`devtools/check-linux-deps.py`, reading ELF headers with `readelf`); no Android-only file (`libadrenotools`, `libc++_shared.so`, anything under `assets/drivers`); a licence file for every bundled component (section 9).

**System libraries assumed** (listed in `REQUIREMENTS` with the versions item 1 and item 2 confirm; the values here are provisional): glibc 2.31 or newer (the tarball is built against that baseline in a pinned sysroot); SDL 2.26 or newer with the KMSDRM video driver (SDL2 or sdl2-compat); Mesa with EGL, GLES 3.0 or newer and GBM; the Vulkan loader `libvulkan.so.1`, optional; ALSA or PipeWire through SDL; libudev for hotplug through SDL. A missing optional library turns features off with a named reason in the probe; a missing required one ends with exit 5 and the message in section 6.

**Where it installs.** Anywhere: `/opt/joey64` with `/usr/bin/joey64` as a symlink is the README's suggestion, and a firmware package may use `/usr/lib/joey64`. Nothing is written under the install folder. **Where data goes** is item 4's: settings and the library database in its config and data folders (XDG, port design §7.5), the cache (CDS archives, unpacked archives, `cache/launch`-equivalent) in its cache folder, the data folder (saves, states, screenshots, box art, BIOS) where the user or a firmware points it, identical in layout to Android's (D7).

### 6. The capability probe (port design §7.7)

`linuxApp/src/main/kotlin/com/joeysretro/joey64/linux/probe/CapabilityProbe.kt` runs at every start before the first frame, in the JVM, through small JNI calls into the host (item 2) for SDL, EGL and Vulkan. It returns a `CapabilityReport` (data class, serialisable to JSON):

| Check | How | What it decides |
|---|---|---|
| SDL video drivers compiled in, and whether KMSDRM initialises | `SDL_GetNumVideoDrivers`/`SDL_GetVideoDriver`, then `SDL_VideoInit` on the chosen one | fatal when none gives a display |
| Display ownership | KMSDRM init failing with `EACCES`/`EBUSY` on the DRM master | fatal, "another program is using the display", instead of a hang (the GammaOS Nano guard's case) |
| GL versus GLES | EGL client APIs, the GLES context version, the renderer string, whether a desktop GL context can be made | GLideN64 needs GLES 3.0 (item 11); librashader's desktop GL need on the GLES path is reported (port design `:1244-1247`) |
| Vulkan | `dlopen("libvulkan.so.1")`, physical devices, `VK_KHR_display` on the device, whether SDL was built with Vulkan (`SDL_Vulkan_LoadLibrary`) | parallel-RDP is offered only when all are present (item 11); on RK3566 they are absent on today's thimsy-os image (00-plan `:193-197`, thimsy-os D11) and present once item 15's T3 adds PanVK, the loader and SDL2's Vulkan (Kristopher's plan for Vulkan, 2026-12-21); the probe reports what the image has |
| Writable roots | create, write, `fsync`, rename and delete a probe file in item 4's config, data, cache folders and the data folder | an unwritable config or cache folder is fatal with its path; an unwritable data folder sends the user to the folder picker, as Android's missing grant does |
| exFAT locking | `statfs` type of the data folder and of the database folder; a `fcntl` lock and a shared `mmap` of a file there | reported; item 4 keeps SQLite and DataStore off a filesystem that fails, and the log names why |
| Memory, CPU, panel | `/proc/meminfo` MemTotal and MemAvailable through item 13's shared `MemInfo` parser, core count and cluster sizes from sysfs, the panel mode from SDL | the tier (section 7) |
| Input | SDL game controllers and joysticks present, evdev nodes readable | reported; no pad is not fatal (keyboard and touch still work) |

**Visible diagnostics.** The report is logged as one block at the top of every session log (item 12's logs), printed by `joey64 --probe`, and shown in Settings › About › Device info (item 8 owns the screen): the report is the Linux actual of item 8's `DeviceInfo` seam (`model`, `system`, `detail`), so the About screen stays one shared screen and only its source differs (changed for the shared core, rather than Linux-only rows in the screen). A fatal result is shown on the panel when any display path works: an SDL software renderer on KMSDRM draws the message in plain text for 10 seconds or until a button press, then the process exits 5. When no display path works at all, the message goes to stderr, the session log and `/dev/console`, and the process exits 5. Older but usable library versions turn the affected feature off and say so in the report; they never stop the start (port design `:1022-1027`).

### 7. Scaling tiers (port design §4.5, D12)

Three tiers, never a refusal and never a different feature set:

| Tier | Chosen when (provisional, tuned by item 1's measurements) | What it sets |
|---|---|---|
| Constrained | MemTotal under 1.5 GiB, or GLES below 3.1 with no Vulkan | item 1's smallest heap, small cover and image caches, no cover prefetch, reduced animation, lower automatic resolution and shader defaults (item 11) |
| Standard | otherwise | item 1's middle heap and caches; Android's default animation |
| Roomy | MemTotal 4 GiB or more, and Vulkan with `VK_KHR_display` or a panel over 1280x720 | Android's defaults for caches and automatic video defaults |

- The ARC-S (1 GB) is constrained and the ARC-D (2 GB) is standard by these rules, on today's image (GLES 3.1, no Vulkan) and on one with PanVK alike: memory decides both, and Vulkan alone does not lift a 2 GB device to Roomy.
- `ScalingTier.choose(report: CapabilityReport, override: Tier?): TierChoice` is pure and returns the tier and the reasons ("MemTotal 987 MiB < 1.5 GiB"). The reasons are logged and shown with the report.
- Heap comes first: the launch script needs it before the JVM starts, so it reads MemTotal itself and the override file. The JVM's full probe may lower other defaults further (a 2 GB device with GLES 2 only) but never changes the heap of a running JVM.
- Override: a Linux-only setting (item 8 places the row, in Settings › About › Device info beside the report) written to `linux.json` in item 4's config folder as `{"tier": "constrained"|"standard"|"roomy"|null}`, and the environment variable `JOEY64_TIER` for a firmware or a test. Android never reads or writes `linux.json`, so D7's identical-data rule holds.
- A tier changes defaults only where the user has not set the value; a value the user set is theirs on every tier.

### 8. Recently played on Linux

`RecentlyPlayed.merge` and `Entry` (`RecentlyPlayed.kt:23-55`) move to `shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/RecentlyPlayed.kt` unchanged; `pathFromDocumentId` and `pathOf(Uri)` stay in `:app` (`RecentlyPlayed.kt:61-78`); `record` takes a `File` folder instead of a `Context` (Android passes `getExternalFilesDir(null)`, `RecentlyPlayed.kt:82`). On Linux the folder is item 4's app files folder, the file is `recent.json`, `uri` is `file://` plus the absolute path and `path` is the absolute path, which `pathOf` already reads for a `file` URI (`RecentlyPlayed.kt:74`). Item 9's controller calls `record` at start and at quit, where `MainActivity.kt:3276-3277` and `:4474` call it. This, the shared release check (section 5) and the scripts' `TARGET` argument are the only changes to the Android build in this item.

### 9. Licences

`share/joey64/licenses/` holds every file of `app/src/main/assets/licenses/` that a Linux component uses, plus new files: the JDK's `legal/` notices (GPL-2.0 with the Classpath Exception and the third-party notices it lists), Skiko and Skia (Apache-2.0 and BSD-3-Clause), Compose Multiplatform and kotlinx (Apache-2.0, `apache-2.0.txt` already exists), sqlite-jdbc (Apache-2.0, SQLite public domain), SDL2 (zlib, used from the system), and the stock core's notice (GPL-2.0, `mupen64plus.txt` and the others the Android entries already name). `OssEntry` (`LicencesPopups.kt:55-66`) gains a platform field so the Linux list shows the Linux entries and hides Android-only ones (libadrenotools, Turnip and PanVK as bundled drivers, malisx2, AndroidX); item 8 moves the screen. Rubik's OFL notice (`rubik-ofl.txt`) ships unchanged because the font ships unchanged. `SOURCE.txt` gives the corresponding-source location for every GPL and LGPL component at its exact revision.

### 10. Docs

- `README.md`: a "Linux handhelds" section after "Starting games from a frontend", with the CLI table in the shape of `README.md:245-252` (command, files, options: none), the same bullets as `:254-272` in their Linux form (plain paths, Continue on Play, play time, quitting, 64DD), the exit codes, where data goes, the requirements, the devices tested, and the not-official notice (section 11).
- `docs/linux/building.md`: building for handheld Linux: JDK and Gradle, the aarch64 cross toolchain and sysroot for item 2's host, the Linux core and library scripts, `:linuxApp:linuxTarball`, how to run the host tests, and "Releasing": building the tagged commit, writing `SHA256SUMS`, and attaching the tarballs, the sums and the core's source archive to the tag's release (section 11).
- `CONTRIBUTING.md` "Where code lives" (`CONTRIBUTING.md:48-56`) gains three lines: `shared/src/jvmMain` holds the JVM (Linux) actuals only, and `linuxApp/` holds the Linux shell, CLI, probe and packaging; Linux-only code goes there and never behind a platform check in `commonMain` or `jvmCommonMain`, as Android-only code stays in `androidMain` and `app/`. The third says that `buildSrc/` holds build logic both packages use (section 5's `BundledFileCheck`).

### 11. Distribution posture

- **Published from the start** (open question 1, decided by Kristopher on 2026-12-21). Every tagged version of the fork (`KristopherTadlock/joey64`), from the first release on, has a GitHub release carrying `joey64-<versionName>-linux-aarch64.tar.zst` and the `.tar.gz` beside it, a `SHA256SUMS` file for both, and joey64-core's source archive at the recorded commit (the corresponding-source offer, see Risks). Publishing does not wait for the device checks. The release title and notes say "Joey64 for Linux, not an official Joey64 release", as the tarball does.
- **How a release is made.** The tarball is built from the tagged commit with `./gradlew :linuxApp:linuxTarball`, so `checkLinuxBundledFiles` runs first and an unchecked tarball cannot be built, and the files are attached to the tag's release; `docs/linux/building.md` has the steps under "Releasing" (section 10). Item 12's Linux update check reads these releases (item 12 section 8), and item 15's T1 pins one of these tarballs by SHA-256.
- No official naming: the tarball, `--version`, the About screen and the README say "Joey64 for Linux, built from the KristopherTadlock fork; not an official Joey64 release". The program name `joey64` and the data layout stay Joey64's, so data moves between platforms (D7).
- D8 still means that the design sends no code or pull requests upstream. The fork's own releases are not upstream contact; Linux builds' use of Joey64's servers is item 12's (its open question 1, decided).

### 12. The parity checklist walk

`docs/linux/parity-checklist.md` is the item's final artefact. It has one row for each row of the plan's parity map (`docs/linux/design/00-plan.md:103-137`) and for each screen in the inventory the items name, with columns: feature, owning item, status, evidence, devices. Status is one of "same", "Linux way: <reason>" or "decided exception: <decision>" (00-plan `:219-220`). Evidence is a host test name, a device check number from the owning item's doc with the device and date, or the decision (D6, an open question's answer). A row with no evidence is "not done", and the item is not accepted while one exists. `ParityChecklistTest` keeps the file and the plan's map in step.

## Dependencies

- Items 1 to 13, all of them (00-plan `:88`): item 1 (JVM options, module list, measurements behind the tier thresholds), item 2 (host libraries, JNI for the probe), item 3 (modes and internal codes), item 4 (folders, `BundledAssets`, the runtime folder), item 5 (input facts for the probe), item 8 (About, Device info, licences screen), item 9 (the session controller the CLI calls), items 11 to 13 (the rows the probe's facts turn on and off).
- PR 1 (`refactor/shared-architecture`): `:shared`, the resource generator, `jvmCommonMain`.
- Decisions D2 (amended by plan open question 4), D6, D7, D8, D9, D12.
- joey64-core's public repository at the commit Android's `core-version.txt` records (plan open question 4), and a working Linux build of it.
- Item 15 consumes the tarball, the CLI and the exit codes.

## Risks

- **JVM start on the ARC-S.** A frontend start pays a cold JVM start before the first frame. CDS and the jlink image are the mitigation; item 1's numbers decide whether the 3 s target holds. A frontend with a short first-frame timeout needs it raised (item 15 sets 60 s).
- **Tarball size.** A trimmed JRE, Skiko, the core, vosk and librashader together are likely 120 to 180 MB unpacked (inferred, measured by the first build). Firmwares with a small root partition need the install on the card; the tarball runs from anywhere for that reason.
- **glibc and SDL baselines.** Building against an old glibc sysroot can conflict with a JDK built for a newer one; the JDK's own glibc floor is recorded in `REQUIREMENTS`. A firmware's SDL2 without KMSDRM or without Vulkan support is a probe result, not a crash.
- **CDS on a read-only or full cache.** The archive is an optimisation: when it cannot be written the JVM runs without it and the log says so.
- **Licence completeness.** Each new jar brings its own notices. `checkLinuxBundledFiles` fails on a component without a licence file, and the list of components comes from the Gradle runtime classpath, not by hand.
- **joey64-core on Linux and its source.** No Linux build of joey64-core has been tried; if one fails, the tarball carries the stock-core fallback build, with `CoreFeatures` hiding what that core lacks. A tarball carrying joey64-core owes its corresponding source (the core is GPLv2 or later): `SOURCE.txt` names the public repository and commit, and the release also attaches the core's source archive at that commit, so the offer holds even if the repository later goes private.
- **Published before the device checks.** Tarballs go out from the first release, before every check here has passed on both ARC models (open question 1, decided). A broken release can reach users who download it, and item 12's check tells Linux users about each new one; the not-official label stays on every release, and item 15's T1 moves its SHA-256 pin only when thimsy-os chooses.
- **The fork's release workflow.** The fork carries upstream's `.github/workflows/release-discord.yml`, which runs on every published release that is not a pre-release (`:2-4`, `:9`) and posts it to the webhook in the `DISCORD_WEBHOOK` secret (`:14`, `:29`). Forks do not get upstream's secrets, so on the fork it posts nothing and the job fails (inferred); the first Linux release confirms that nothing reaches upstream's Discord.
- **Exit code drift with item 3.** Two docs naming codes can disagree; item 3's values win and the script test pins them.

## Testing

### Host

- `linuxApp/src/test/kotlin/com/joeysretro/joey64/linux/cli/LaunchArgsTest.kt`: no args is the library; a path is a frontend start; relative paths, spaces and non-ASCII names; a missing file, a folder and an unreadable file give exit 2; `--` before a name starting with `-`; unknown options give 2; `--probe`, `--version`, `--help`.
- `cli/ExitCodeTest.kt`: each session end from item 9's controller double maps to its code: Quit to Library and Exit after a frontend start give 0; B on Pick where to start gives 0; not started gives 3 with its reason; an uncaught error gives 70.
- `cli/InstanceLockTest.kt`: a second lock in another process fails with the first's pid; a killed holder (`kill -9`) frees the lock.
- `cli/FrontendStartTest.kt` against item 9's controller with a fake host: Continue on Play Never, Always and Ask behave as `README.md:263-265`; B on Ask ends with 0 and starts nothing; play time is recorded for a library game only, in monotonic time; a frontend start never opens the library; a 64DD disk starts with no cartridge.
- `shared/src/jvmTest/.../RecentlyPlayedTest.kt`: the existing `app/src/test/java/com/joeysretro/joey64/RecentlyPlayedTest.kt` cases moved, plus a `file://` entry, the 50-entry cap and the `.part` rename.
- `probe/CapabilityProbeTest.kt`: `/proc/meminfo`, cpu cluster and `statfs` fixtures; Vulkan absent, loader present with no `VK_KHR_display`, and present; unwritable folders (chmod on temp folders); report JSON round trip.
- `probe/ScalingTierTest.kt`: 1 GiB GLES 3.1 is constrained, with or without Vulkan; 2 GiB GLES 3.1 is standard, with or without Vulkan; 8 GiB with Vulkan is roomy; `linux.json` and `JOEY64_TIER` override; reasons are listed.
- `linuxApp/src/test/sh/joey64-script-test.sh` (plain `sh`, a fake `java` that exits with scripted codes): the mode loop, one JVM at a time, the crash guard (three 70s in 60 s back to the launcher; a frontend start returns 70 at once), the CDS file name and stale-archive removal, the heap option per tier, nothing written under the install folder (run from a read-only bind).
- `devtools/test_check_linux_deps.py`: the dependency check on small fixture ELFs (`readelf` output fixtures, no build needed).
- `buildSrc/src/test/kotlin/BundledFileCheckTest.kt`: on a fixture tree, a wrong md5, a missing file, a core without `N64_NETPLAY` or `N64_NETPLAY_KEY`, an unlisted driver file and a missing licence each fail with Android's message; Android's configuration and Linux's configuration both run the same class.
- `devtools/` script checks: `bundle-core.sh` and `fetch-vosk.sh` with no `TARGET` write Android's paths and fields exactly as today; with `TARGET=linux-aarch64` they write the Linux file names.
- `:linuxApp:checkLinuxBundledFiles` on a fixture tree: a wrong core md5, a joey64-core record whose commit differs from `core-version.txt`, a joey64-core without the netplay names, a missing licence and a stray `assets/drivers` file each fail; a stock-core fallback record passes and gains `netplay: no`.
- `ParityChecklistTest.kt` (`:linuxApp` test): every row of 00-plan's parity map is in the checklist, every status is one of the three forms, every row has evidence.
- `./gradlew :app:testDebugUnitTest` still passes (the `RecentlyPlayed` move).

### Device

On an RG ARC-D and an RG ARC-S with thimsy-os (from a shell first, from Nano after item 15):

1. Unpack the tarball to `/storage` and to a read-only location; `joey64 --version` and `joey64 --probe` run from both; nothing is written beside the install.
2. `joey64 --probe` reports KMSDRM, GLES 3.1 (Panfrost), the writable roots, exFAT on the games drive, and tier constrained on the ARC-S and standard on the ARC-D. Vulkan: on today's image "no Vulkan" and Joey64 still starts and plays (the no-Vulkan path); on an image with item 15's T3, the Mali-G52 PanVK device, `VK_KHR_display` and SDL's Vulkan support, with the same tiers.
3. `joey64` opens the library; leaving it ends with 0.
4. `joey64 /path/game.z64`, `.zip` and `.7z` start the game; Quit (to Library) returns to the shell with 0; with Quit to: Exit, also 0.
5. Continue on Play Never, Always and Ask from a shell start; B on Pick where to start returns 0 with nothing started.
6. A library game started from the shell gains play time and goes to the top of Recently played; a game not in the library is not recorded; `recent.json` has the entry with `file://` URI and path.
7. A 64DD disk starts alone with the IPL BIOS set; F-Zero X Expansion Kit from the shell starts alone, as on Android (open question 2); with no BIOS the exit is 3 with the reason.
8. A second `joey64` while one runs exits 4; after `kill -9` of the first, a new start works.
9. `kill -9` during a game: exit 137 to the shell; three crashes in a minute from the library land in the library with the error.
10. Cold start time with and without the CDS archive, first and second run after an update (version bump).
11. Run while another program holds the display: the message is on the console and the exit is 5, within 5 seconds.
12. `JOEY64_TIER=roomy` on the ARC-S: the log names the override; the game still runs.
13. Settings › About › Open-source licences lists the Linux entries; every text opens.
14. The first published release: download its tarball on a computer, check it against `SHA256SUMS`, copy it to the device and unpack it; checks 1 and 3 pass with it, and `joey64 --version` names the release's version and the not-official notice.

Android device check list (the `RecentlyPlayed` move), on one Android handheld:

1. A library start and a frontend start (ES-DE or adb) each put the game at the top of `Android/data/com.joeysretro.joey64/files/recent.json`, with the same fields as before.
2. Quit rewrites the entry's `lastPlayed`.
3. `./gradlew :app:assembleRelease` with the recorded core, drivers and libraries passes the release check; with a core of another md5 it fails with today's message.

## Acceptance criteria

- [ ] `joey64`, `joey64 <rom>`, `--probe`, `--version` and `--help` behave as section 1, and the exit codes are section 2's (or item 3's for the internal ones).
- [ ] A frontend start goes through item 9's controller as an outside start; no CLI option carries game data.
- [ ] One Joey64 at a time; a killed process leaves no stale lock.
- [ ] `:linuxApp:linuxTarball` builds the tarball of section 5 from a clean checkout, and `checkLinuxBundledFiles` runs before it.
- [ ] `core-version-linux.txt` records joey64-core at the branch and commit of Android's `core-version.txt`, with its md5 and flags; the build fails on a different core file, a different commit, or a joey64-core without `N64_NETPLAY` and `N64_NETPLAY_KEY`.
- [ ] `docs/linux/building.md` keeps the stock-core fallback recipe; a fallback record carries `netplay: no` and passes the check.
- [ ] `checkBundledFiles` and `checkLinuxBundledFiles` are two configurations of one `BundledFileCheck` class; Android's release check passes and fails as before. `bundle-core.sh` and `fetch-vosk.sh` serve both targets; no Linux twin of either exists.
- [ ] `REQUIREMENTS`, `SOURCE.txt` and `licenses/` are complete for every bundled component.
- [ ] The probe runs at every start, its report is in the log, `--probe` and Device info; fatal results show a message and exit 5.
- [ ] The tier is chosen, logged with reasons and overridable; no feature is removed by a tier.
- [ ] `RecentlyPlayed` is shared and Android's file is byte-identical in shape.
- [ ] README Linux section, `docs/linux/building.md` (with "Releasing") and the CONTRIBUTING lines are written.
- [ ] Every tagged release of the fork, from the first on, carries the Linux tarballs (`.tar.zst` and `.tar.gz`), `SHA256SUMS` and joey64-core's source archive, labelled not official in the title and notes.
- [ ] `docs/linux/parity-checklist.md` has every parity-map row with a status and evidence; `ParityChecklistTest` passes.
- [ ] Host tests pass; device checks 1 to 14 pass on both ARC models; CI passes; the Android checks are recorded when run (plan open question 5: CI is the merge bar).

## Success criteria

- A firmware or a user installs Joey64 on a Linux handheld from one tarball downloaded from the fork's releases and starts games from its own frontend with Android's rules.
- A device that cannot run Joey64 says why on its screen or console, never a black screen.
- The 1 GB ARC-S runs with the constrained tier and the 2 GB ARC-D with the standard one, each named in the log.
- The parity checklist has no silent row: each is same, Linux way with its reason, or a decided exception (00-plan `:219-220`).

## Open questions

1. **Publishing release tarballs from the fork.** Decided by Kristopher on 2026-12-21 ("From the start"): (b), the fork's GitHub releases carry a Linux tarball for each tagged version from the first release on, labelled not official, without the condition the recommendation had added of waiting until the device checks pass (section 11). Item 12's Linux update check reads these releases, and item 15's T1 pins one by SHA-256, as thimsy-os's Android build pins a released Joey64 binary (`OWNER_DECISIONS_45.md` joey64-3). The option not taken was (a), source only, as SeedlessDS's fork decided: the tarball built by whoever needs it.
2. **A 64DD disk that needs a cartridge, started from a frontend.** Android boots the disk alone with the IPL (`README.md:270-272`, `MainActivity.kt:5999`), which for F-Zero X Expansion Kit and Dezaemon DD reaches no game. Decided by Kristopher on 2026-12-21: (a), the same on Linux, so both platforms behave alike. The options not taken were (b), refusing with exit 3 and "start <disk> from Joey64's library, which pairs it with its cartridge", and (c), looking the cartridge up in the library as `GameLauncher.cartFor` does and starting both; either is a behaviour change for both builds and belongs upstream (D8).
3. **A second `joey64 <rom>` while one runs.** Android switches the running game to the new ROM (`MainActivity.kt:159`). Decided by Kristopher on 2026-12-21: (a), refuse with exit 4 (section 3), because on bare KMS a frontend is not on screen while Joey64 runs, so the second start can only come from a shell. The option not taken was (b), handing the path to the running instance over a socket in the runtime folder, which then switches games as item 3's restart does; it can follow if a firmware needs it.
