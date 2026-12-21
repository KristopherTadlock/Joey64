# Joey64 on Linux: the port plan after PR 1

> Design only. Item 0 of 15 in the Linux port stack. No code in this PR.
> Base: `refactor/shared-architecture` (PR #1) at `73097018`. Every later
> item is its own draft PR stacked on this one, holding one design doc.

## Problem

`docs/linux-port-design.md` (the "port design") plans the Linux work as one
PR 2 stacked on PR 1 (§8, "PR 2 — Linux handheld target"). PR 1 has since
landed its refactor (`:shared`, seams, resource ids, logic and theme moves),
and its own appendix records what it did not do: "Screens mostly stay in
`:app` for now", and "the design's other seams (picked folder, pad identity,
app dirs, build info, credential store) arrive with PR 2's shell"
(`docs/linux-port-design.md`, "Appendix: PR 1 implementation notes").

What is left is far larger than one reviewable PR. Measured on
`refactor/shared-architecture` at `73097018`:

| Area | Still Android-only | Already shared |
|---|---|---|
| Launcher UI | 102 files, about 30,600 lines under `app/.../launcher/` (every screen, popup and the popup host `JoeyDialog`) | theme, focus, `Rail`, buttons, `ControllerTextField`, `SetupPage`, the `SettingsTab` enum |
| Game screen | `MainActivity.kt` (6,051 lines), `GameOverlay`, `StatsOverlay`, `NetChip`, `TouchLayer`, `PauseScreens.kt`, `InGamePopups.kt`, `RestartActivity` | `PlayerInput`, hotkey model, touch model, stats text, state format, slot dates |
| Native host | `app/src/main/cpp`, 19,775 lines of C++ built only by the NDK; 97 `Java_..._NativeBridge_*` entry points, AAudio, `ANativeWindow`, `android/log.h` | none (not moved, decision D11) |
| Feature logic | RA bridge and HTTP, netplay rooms and LAN beacons, box art loaders, updater, reports sender, texture-pack service, speech models | settings models and stores, `LibraryDb` over `SqlExecutor`, ROM reading, importers, ScreenScraper client, `DataFeed`, `GpuRules` |
| Seams | picked folder, app dirs, pad identity, pickers, platform services, lifecycle/back, image codec, build info, credential store: not present | `KeyValueStore`, `SqlExecutor`, `BundledAssets`, `Clipboard`, `ShareService`, `UrlOpener`, resource accessors, `PlatformUi` (JVM stubs) |

Counts: `app/src/main/java` holds 208 Kotlin files (61,084 lines); the
`:shared` main source sets hold 120. Evidence for each row is in the item
that ports it.

## Goal

Joey64 runs on Linux handhelds with every feature, screen, menu and
behaviour it has on Android, as the port design's §3.2 matrix states, built
from the same shared code, with the exceptions the owner already decided
(D6: no bundled GPU drivers or driver trial, updater notify-only, no
RAOfflineProxy; touch controls kept). The work is split into items small
enough to review, each with a design a reviewer can hold the
implementation to.

## Shared core first

Kristopher's rule for this port (2026-12-21): "try to keep as much reusable
code in a core implementation between Android and Linux as you can." Every
item is shaped by it:

- **One shared core, two thin platform layers.** Logic, models, screens and
  game-session behaviour live in `:shared` (`commonMain` for seam
  interfaces and pure models, `jvmCommonMain` for the rest). The Android
  layer is `shared/src/androidMain` plus the `:app` shell; the Linux layer
  is `shared/src/jvmMain` plus `:linuxApp`. A platform layer holds only what
  calls an operating-system API: windows and surfaces, input events, audio
  devices, storage access, pickers, system services.
- **The native host is one portable core.** `app/src/main/cpp` stays one
  source tree (D11). The portable part (libretro frontend, renderers' post
  passes, rewind, states, netplay, achievements, audio ring and resampler)
  builds for both platforms; per-platform files are small and chosen by
  CMake (logging sink, surface creation, audio device, microphone).
- **Moving beats copying.** Where Linux needs something that exists only in
  `:app` today, the item moves it into `:shared` behind a seam, so Android
  runs the same code, rather than writing a Linux copy. Where an Android
  component draws with Views or Canvas and Linux needs a Compose version,
  the recommendation is that Android switches to the shared Compose one,
  with CI as the bar for merging (open question 5).
- **Each doc shows the split.** Every item has a "Shared core and platform
  layers" section: a table of each piece, what is shared, what each
  platform layer holds, and why that part cannot be shared.

## How the plan follows the SeedlessDS port

The SeedlessDS port is the model for structure, not for the UI runtime:

- **Where code lives.** As Kristopher decided for SeedlessDS (thimsy-os
  #138: "all SeedlessDS Linux code ... lives in the owner's fork, and
  thimsy-os only packages the build"), all Joey64 Linux code lives in this
  fork. thimsy-os gets only a package, an emulator definition, a hotkey
  profile and Nano's path seams (item 15).
- **Android is the reference.** "Where Android has a defined behaviour,
  Linux matches it" (#142's owner decision). Each item names the Android
  source it matches and the files Android writes, so a card moved between
  an Android device and a Linux device keeps its data (port design D7).
- **Doc shape.** Every item uses the shape of thimsy-os's
  `docs/linux/design/parity-*.md`: Problem with file evidence, Goal, Scope,
  Not in scope, Proposed design, Dependencies, Risks, Testing (host and
  device), Acceptance criteria, Success criteria, Open questions with a
  default and a recommendation.
- **Platform model.** SeedlessDS's fork design keeps a KMP `:shared` UI on
  a JVM shell with a measured scaling prototype first (SeedlessDS
  `docs/linux-port-design.md` §5, D2). Joey64's port design decided the
  same (D1, D3, D12), so item 1 is that prototype. thimsy-os's SeedlessDS
  items (#138, #142) chose a native C frontend with Dear ImGui screens
  instead; for Joey64, Kristopher chose the shared Compose UI on
  2026-12-21 (question 1).

## The items

Each item is one draft PR, except items 7 and 8, which land as stacked PRs
(7a to 7c, 8a and 8b; decided by Kristopher on 2026-12-21). Its branch is
`linux/NN-name`, stacked on the previous item's branch, and its doc is
`docs/linux/design/NN-name.md`.

| # | Item | What it builds | Needs |
|---|---|---|---|
| 0 | This plan | the index, the order, the open questions | PR 1 |
| 1 | Shell proof | `:linuxApp`, the SDL2/KMS shell, the shared Compose UI drawn by Skia on GLES, pad navigation, JVM configuration, measurements on real handhelds. A gate for everything after it | 0 |
| 2 | Native host on Linux | `app/src/main/cpp` built for aarch64 Linux: CMake platform split, logging shim, surface-handle type, SDL2 audio backend, JNI loading from the JVM, host tests, a fork CI job | 1 |
| 3 | Game mode | the process model (re-exec into game mode, restart, crash guard), Vulkan and GLES surfaces on KMS, the UI overlay texture in both renderers, presentation timing, suspend and resume | 1, 2 |
| 4 | Platform actuals | JVM actuals: plain-path storage and the picked-folder seam, app dirs, `KeyValueStore` writing Android's XML, DataStore paths, JDBC SQLite, credential store, build info, image codec, bundled assets, log sink, clipboard/share/URL | 1 |
| 5 | Input | SDL2 pads and evdev fallback, pad identity, the shared UI input translator, hotplug, built-in pad tables, rumble, touch as pointer, keyboard; not controller bindings, which Kristopher decided on 2026-12-21 are platform-local, off the SD card and covered by separate controller binding work | 1, 4 |
| 6 | UI foundation | the popup host without Android windows, back and lifecycle seams, ViewModel replacement, the in-app on-screen keyboard, the folder and file browser | 4, 5 |
| 7 | Library screens | library grid, search, collections, per-game pages, first run, imports, BIOS and box art, moved to shared code with their models; three stacked PRs: 7a ports, data and models, 7b screens and per-game pages, 7c first run, imports and the router | 6 |
| 8 | Settings and Controls | every Settings tab and the Controls pages in shared code, with the table of Android-only rows hidden on Linux; two stacked PRs: 8a Settings, search and stores, 8b Controls and the touch page | 6, 7 |
| 9 | Game session | `MainActivity`'s game logic as a shared controller: start, restart, quit and Continue on Play, states and recovery, hotkey dispatch, settings to native, netplay and RA in game | 3, 5 |
| 10 | In-game UI | pause menu, pop-ups, badges, stats overlay, net chip, held picture, touch controls and their editor, drawn through item 3's overlay | 6, 9 |
| 11 | Video | renderer Auto for Linux, `GpuRules` Linux profile, shaders and librashader, texture-pack conversion helper, pipeline warm-up, previews, rotation and refresh | 3, 8 |
| 12 | Online | RetroAchievements, netplay rooms and LAN discovery, box art and data feed, cheat lists, reports and logs, state requests, updater notify-only | 4, 9 |
| 13 | System services | audio settings, VRU microphone and models, battery, brightness, volume keys, power and lid, thermal, language, theme, docked display | 3, 4 |
| 14 | Packaging | `joey64 <rom>` CLI, exit codes, the tarball with a trimmed JRE (on the fork's releases from the first), capability probe and tiers, licences, README, the walked parity checklist | all above |
| 15 | thimsy-os integration | the matching thimsy-os PRs: Buildroot package, emulator definition, hotkey profile, first-run seed, path seams, Button Map reader, BIOS slot | 14 |

Order reasoning: item 1 decides whether the JVM shell scales (port design
§4.1), so nothing is built on it before it passes. Items 2 to 5 are
platform plumbing that adds files and changes no shared behaviour. Items 6
to 10 move Android code into `:shared`, which changes the Android build, so
each carries an Android check list, run by hand when a device is at hand;
CI is what gates them (open question 5). Items 11 to 13 fill in
feature rows. Items 14 and 15 ship it.

## Parity map

Every row of the port design's §3.2 matrix, and every screen and menu found
in the inventory, has one owning item:

| Feature (port design §3.2 and inventory) | Item |
|---|---|
| Library grid, letter rail, search, filters, sort, favourites, collections, version folding, hidden games | 7 |
| Per-game pages: game settings, saves, screenshots, cheats, achievements; game options popup | 7, 8 |
| First run, data folder, RetroArch and M64Plus FZ import, Transfer Pak write-back | 7 |
| BIOS and 64DD IPL by MD5 | 7 |
| Box art: ScreenScraper, Joey64 covers, own image, mirror | 7 (screens), 12 (network) |
| Settings tabs: Appearance, Video, Emulation, Audio, On-screen, Saves, Library, RetroAchievements, About; settings search; reset | 8 |
| Controls: players 1-4, hotkeys, connecting, profiles, auto map, stick feel, tap to hold, turbo, macros, paks | 8 (screens), 5 (input) |
| Touch controls and editor | 10 (in game), 8 (settings page), 5 (touch input) |
| Text entry (search, sign-in, cheat codes, names, room codes) | 6 |
| Folder and file picking | 6 (browser), 4 (seam) |
| parallel-RDP (Vulkan), GLideN64 (GLES) | 3, 11 |
| GPU drivers, driver trial, speed check | 11 (hidden on Linux, D6) |
| Texture packs and background conversion | 11 |
| Shaders, `.slangp`, sides, overlays, look, colour, sharpening, crop, trim | 11 |
| Pause menu and every sub-page | 10 |
| In-game pop-ups, challenge badges, stats overlay, net chip, held picture | 10 |
| Hotkeys and their dispatch, fast-forward, slow motion, rewind, frame advance | 9 |
| States, quit save, recovery, Continue on Play, undo | 9 |
| Restart flows (settings, Hardcore, trial), one game per process | 3, 9 |
| Cheats in game, GameShark button | 9, 10 |
| RetroAchievements, hardcore, offline unlocks, leaderboards, unlock sounds | 12, 9 |
| Netplay rooms, LAN discovery, UPnP and NAT-PMP, rollback | 12, 2 (native) |
| Emulation and audio settings | 8, 13 |
| VRU voice | 13 |
| Recovery, save backups, full backup and restore, data folder moves | 7, 4 |
| Updater (notify-only, D6) | 12 |
| Opt-in reports, share logs, state requests | 12 |
| About, licences, credits, device info | 8, 14 |
| Language, theme, docked/TV layout | 13 |
| Frontend launches (`joey64 <rom>`) | 14 |
| Battery, brightness, volume, suspend, lid, Wi-Fi state, thermal stats | 13 |
| Packaging, capability probe, tiers | 14 |
| thimsy-os package and Nano integration | 15 |

## Decisions carried forward

The port design's D1 to D12 (resolved 2026-12-19) hold for every item:
handhelds first (D1), any core by path (D2; the bundled core is planned
as joey64-core since open question 4, which amends D2's stock core),
Compose composited over the game (D3), `strings.xml` canonical (D4), Linux
parity exceptions (D6), identical data-folder layout with per-platform
folder references (D7), nothing sent upstream until Kristopher says so
(D8, with one exception below), tarball first (D9), mappings carried over and pad bindings per
platform (D10), host stays in `app/src/main/cpp` (D11), no hardware floor
(D12). For D10, Kristopher decided on 2026-12-21 that controller bindings
(which pad each player uses, and what is kept about pads for that) are
platform-local system settings: not on the SD card or in the data folder,
not shared between Linux and Android, and covered by separate controller
binding work on its own branch, outside this design (item 5 §5). Mappings
still carry over. For D8, Kristopher decided on 2026-12-21 (item 12's open
question 1, "Same as Android") that Linux builds use Joey64's servers as
Android does: reports, whole logs, state uploads and public room listings
go to the same workers, with item 12's device block. D8 still means that the
design sends no code or pull requests upstream. Publishing Linux tarballs on
the fork's own GitHub releases, from the first release on (item 14's open
question 1), is not upstream contact. Three facts from PR 1 shape the items:

- Key and axis codes are Android's numbers on every platform
  (`shared/src/commonMain/.../platform/PadKeys.kt`: "each shell translates
  its own events into these codes"). Saved controls JSON and hotkeys are
  therefore the same file on both platforms; only pad identity differs, and
  the bindings that use it are platform-local (D10 above).
- Resource ids are typed and platform-neutral (`Str`, `Plurals`,
  `Drawables`, `FontRes`), with JVM resources generated from `res/values*`.
- The JVM target compiles but has stub actuals (`PlatformUiJvm.kt`,
  `resPainter` draws nothing). Items 4 and 6 replace each stub.

## The thimsy-os facts the items design for

The first Linux devices are thimsy-os's RG ARC-D and ARC-S (RK3566,
Mali-G52):

- Vulkan is off on RK3566 in today's image (`docs/linux/DECISIONS.md` D11;
  `linux/configs/fragments/gpu-panfrost.fragment`: "GLES, no Vulkan on
  Bifrost"). Kristopher decided on 2026-12-21 that the design plans for
  Vulkan there (open question 2): the target on the ARC is parallel-RDP on
  Mesa's PanVK, as Android runs parallel-RDP on the same chip. That depends
  on thimsy-os turning Vulkan on for RK3566, which is thimsy-os's work,
  outside Joey64 (item 15 designs it as T3). Until then, and on any image
  without a usable Vulkan driver, Auto falls back to GLideN64 on Panfrost
  GLES (item 11).
- The ARC-S has 1 GB of RAM and is a low-memory device (one app at a time
  at 1.3 GB or less). This is where item 1's measurements matter most.
- On Android, Joey64 is installed only in the Medium and Heavy profiles
  (thimsy-os `OWNER_DECISIONS_45.md` joey64def-1); Light has no N64
  emulator. Linux images build the light profile now. Kristopher decided on
  2026-12-21 that the Linux light profile includes Joey64 (open question 3,
  item 15).

## Not in scope

- Implementation. Each PR holds its design doc only, as Kristopher asked on
  2026-12-21. Code is a later decision, item by item.
- PR 1's own open items (upstream's 9 newer commits and two conflicts,
  `verify.sh`, the two skipped tests, the coroutines pin, the description's
  string count). They are PR 1's to fix; this stack rebases when PR 1's head
  moves.
- Sending code or pull requests upstream (D8) and a desktop Linux target (D1).

## Dependencies

- PR #1 (`refactor/shared-architecture`): every item is based on it.
- joey64-core's public repository (JoeysRetroHandhelds/joey64-core, GPLv2
  or later) at the commit Android records, and a first Linux build of it
  (item 14). The design contacts no one (D8).
- thimsy-os: D11 (no Vulkan on RK3566 today; item 15's T3 changes it so
  the ARC can run parallel-RDP), the low-memory rule, the light profile, and the SeedlessDS items #138 and #142 for the integration shape.

## Risks

- **Stack depth.** Sixteen stacked branches rebase together whenever PR 1
  moves. Each branch holds one new file, so a rebase cannot conflict.
- **Android churn.** Items 6 to 10 move screens and game logic into
  `:shared`; PR 1 held them back because they "cannot be verified without a
  device". Kristopher decided that CI is enough to merge them (question 5),
  so a regression CI cannot see (focus, drawing, timing on hardware) can
  land; each item still lists Android device checks to run when a device
  is at hand, and its host tests are written to catch what they can.
- **The JVM on 1 GB.** If item 1 shows the shell cannot scale to the ARC-S,
  Kristopher's 2026-12-21 choice (question 1) comes back to him
  with the numbers, and items 6 to 10 may change shape.
- **joey64-core does not build for Linux.** No Linux build of joey64-core
  has been tried yet. Its README documents only Android's ndk-build, though
  the upstream Makefile it keeps still has the Linux and aarch64 targets, and
  some ARM fast paths may be switched on only under Android (inferred). If
  the build cannot be made to work, Linux ships the stock core's fallback
  build: `CoreFeatures` hides the rows it lacks (netplay rooms,
  texture packs, warm-up), games run slower on the ARC (no RSP JIT, smart
  sync or repeat frames), parallel-RDP holds more GPU memory (64 MB blocks)
  and the per-game fixes are missing.

## Testing

This PR is a document. Its check is that every §3.2 row and every screen in
the inventory has exactly one owning item (the parity map above), and that
each later doc carries host tests, device checks and acceptance criteria.

## Acceptance criteria

- [ ] The 16 items exist as draft PRs on this fork, stacked in the order
      above, each holding only its design doc.
- [ ] Every row of the port design's §3.2 matrix maps to an item.
- [ ] Every open question below is answered or deferred by Kristopher
      before the item that depends on it is implemented.

## Success criteria

- A reviewer can take any one item and implement it from its doc without
  reading the others, apart from the dependencies it names.
- When item 14 walks the parity checklist, every row is "same", "Linux way"
  with its reason, or a decided exception. None is silently missing.

## Open questions

Each later doc repeats the question that is its own, with options.

1. **The UI runtime on 1 GB.** Decided by Kristopher on 2026-12-21: (a),
   the shared Compose UI on the JVM shell, as the port design already says
   (D3, D12), on every Linux device including the 1 GB ARC-S. Item 1 measures
   it on the ARC-S before anything is built on it; only if those
   measurements fail the port design's §4.1 criterion does the question come
   back to him, with the numbers. The option not taken was (b), a native
   shell like thimsy-os's SeedlessDS frontend, which would have given Linux a
   UI of its own to maintain.
2. **Vulkan on RK3566.** Decided by Kristopher on 2026-12-21: (b), plan for
   Vulkan. thimsy-os keeps Vulkan off there today (D11), while Android on the
   same chip runs parallel-RDP (`GpuRules.littleCoresOnly` gives it
   parallel-RDP since 2026-11-22). The design targets parallel-RDP on PanVK
   on the ARC (item 11), and item 15's T3 designs the thimsy-os change that
   turns Vulkan on for RK3566. That change is thimsy-os's work and D11 is
   thimsy-os's decision, outside Joey64. GLideN64 stays Auto's fallback
   wherever there is no usable Vulkan driver, so the ARC runs before T3
   lands. The option not taken was (a), GLideN64 only on the ARC.
3. **Which thimsy-os profile gets Joey64.** Decided by Kristopher on
   2026-12-21: (b), the light profile includes Joey64 as its N64 default.
   Android installs it only in Medium and Heavy (joey64def-1); Linux images
   build light, and joey64def-7 left the Linux N64 choice open. Item 15
   records it. The option not taken was (a), matching Android by leaving
   Joey64 out of light.
4. **The core.** Decided by Kristopher on 2026-12-21: (b), joey64-core.
   The Linux build is planned on joey64-core, the same core Android bundles,
   built for aarch64 glibc with `GLES3=1` and parallel-RDP from the commit
   Android's `core-version.txt` records (item 14). Linux therefore gets
   netplay rooms, the RSP JIT, smart sync, repeat frames, the scanout timing,
   8 MB GPU memory blocks, texture-pack building, pipeline warm-up and the
   per-game fixes, and Android's `GpuRules` and gamedb carry over unchanged.
   This amends the port design's D2 for the bundled core; D2's "any core by
   path" stays. joey64-core's source is public on GitHub
   (JoeysRetroHandhelds/joey64-core, whose `main` is the commit Android
   ships), and its GPLv2-or-later licence lets the fork build and ship it on
   Linux as long as the tarball offers its source, so no agreement is needed
   and the design contacts no one (D8). Joey64's own notes still call the
   repository private; if it goes private, the fork keeps the source it
   ships. The stock mupen64plus-libretro-nx core is a fallback build only,
   for a joey64-core commit that does not build on Linux, and `CoreFeatures` (item 11, section 10) keeps the
   fallback safe by hiding the rows the core lacks. The option not taken was
   (a), the stock core as the shipped core with those rows hidden.
5. **Android device checks.** Decided by Kristopher on 2026-12-21: (b), CI is
   enough. Items 6 to 10 change the Android build; each PR can leave draft
   once CI (the fork's workflow, which builds `:app` and `:linuxApp` and runs the `:shared`, `:app` and `:linuxApp` unit tests) passes, without waiting for an Android device. The
   Android check lists stay in those docs as checks to run when a device is
   at hand, not as a merge gate. The fork has no build or test workflow
   today (only `.github/workflows/release-discord.yml`), so item 1 adds it.
   The option not taken was (a), keeping each PR in draft until its Android
   check list passes on named hardware.
6. **Opening the thimsy-os PRs.** Decided by Kristopher on 2026-12-21: open
   item 15's design in thimsy-os now, as one draft design PR against
   `linux-next` holding only the doc ([KristopherTadlock/thimsy-os#143](https://github.com/KristopherTadlock/thimsy-os/pull/143)). thimsy-os's main branch is
   frozen, and the Joey64 and SeedlessDS changes go into `linux-next`, so
   T1, T2 and T3's code PRs target `linux-next` too, once the Joey64 build
   they package exists. The option not taken was keeping the design in this
   fork only.

## Questions inside the items

Each item's doc ends with its own open questions (47 across items 1 to 15,
each with a default that matches Android and a recommendation). These
change an earlier decision or reach outside the fork, so they are named
here:

- Item 5, question 1: decided by Kristopher on 2026-12-21: pad events are
  read from the kernel with Android's key layout tables, not through SDL2's
  GameController as the port design says (§7.4). This amends the port
  design for input, and keeps the Auto map tables and face-button profiles
  shared with Android unchanged. Item 5's two questions about bindings (an
  Android pad setting read on Linux, and telling two identical pads apart
  for a saved choice) were dropped: Kristopher decided on 2026-12-21 that
  controller bindings are platform-local, not on the SD card, and covered
  by separate controller binding work, outside this design.
- Item 12, question 1: decided by Kristopher on 2026-12-21 ("Same as
  Android"): (a), Linux builds send reports, whole logs, state uploads and
  public room listings to Joey64's servers exactly as Android does, with
  item 12's device block, so the Send reports and state-request rows and
  public rooms are on Linux as on Android. This is the exception to D8
  above; D8 still means no code or pull requests go upstream. The option
  not taken was (b), sending nothing to those servers until he said so.
- Item 12, question 3: decided by Kristopher on 2026-12-21 ("Keep update
  check"): (a), no marker file and no launch flag; Joey64 keeps its own
  update check on Linux, inside the thimsy-os image too (item 15). The
  option not taken was (b), a marker that a firmware package installs to
  turn the check off. Question 2 follows from this and from item 14's
  question 1: the feed is a build-info value, and Linux tarball builds
  point it at the fork's releases (KristopherTadlock/joey64), which carry
  the Linux tarballs; the option not taken was (a), Android's feed, which
  has no Linux asset.
- Item 14, question 1: decided by Kristopher on 2026-12-21 ("From the
  start"): (b), the fork's GitHub releases carry a not-official Linux
  tarball for each tagged version from the first release on, without
  waiting for the device checks. Item 12's Linux update check reads them,
  and item 15's T1 pins one by SHA-256. The option not taken was (a),
  source only.

The other 34 questions inside the items were decided by Kristopher on
2026-12-21 ("Go with recommend"): each takes its doc's own recommendation,
and each doc marks it decided, with its reason and the option not taken.
Where a recommendation differed from the default, the doc's body now
follows the decision:

- Item 1, question 2: the measurement range is the ARC-S, the ARC-D and the
  ARC-D under cgroup limits, with a roomier device added when Kristopher
  names one; until then the cgroup-limited runs are the third point of
  section 11's rule.
- Item 2, question 1: the Linux host's build and test jobs join item 1's
  `.github/workflows/ci.yml`, guarded to this fork, since CI is the merge
  bar (question 5 above).
- Item 5, question 2: Android runs the shared key repeat and stick
  navigation stages too, with its timing from `ViewConfiguration`.
- Items 7 and 8, the PR splits: 7a to 7c and 8a and 8b, for easier review and
  for placing a regression, not for Android device passes (CI is the merge
  bar).
- Item 8, question 3: search is gated by the same capabilities as the tabs on
  Android too, so Android TV's search no longer finds the two rows its Video
  tab hides.
- Item 10, question 1: Android draws the stats panel, net chip and touch
  controls with the shared Compose code.
- Item 13, question 1: the firmware owns volume, brightness and power keys,
  and Joey64's `SystemControls` takes volume and brightness only when a
  firmware sets `JOEY64_SYSTEM_KEYS=joey64`.
- Item 14, question 3: a second `joey64` while one runs exits 4; item 3 no
  longer hands the ROM to the running instance.
- Item 3, question 1 (default and recommendation alike): SIGTERM writes the
  recovery state and save RAM with no quit save, and items 14 and 15 now say
  so for the launch script and thimsy-os's close step.

One question is still open: item 2, question 2 (where `NativeBridge`'s
declarations live). The design follows its default, which is also its
recommendation: (a), `NativeBridge.kt` moved unchanged to `:shared`
`jvmCommonMain` in item 2.
