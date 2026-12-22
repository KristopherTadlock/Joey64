# thimsy-os integration kit (item 15, Joey64 side)

Design: `docs/linux/design/15-thimsy-os.md`. This folder is everything
Joey64's side can prepare for thimsy-os's three PRs (T1 package and
launch, T2 Nano's seams, T3 Vulkan on RK3566) without touching
thimsy-os: the artifacts thimsy-os copies in, pinned against the code
they describe by `devtools/test_thimsy_os_kit.py` and
`linuxApp`'s `ThimsyOsKitTest`. thimsy-os carries no Joey64 source;
every line of Joey64 stays in this fork.

**Status:** prepared, not landed. No thimsy-os branch work has been
started from this item (Kristopher stopped thimsy-os/linux-next work;
the design PR KristopherTadlock/thimsy-os#143 is the only thimsy-os
artifact). T1/T2/T3 below are the runbook for when that work resumes,
in the design's order and shapes. Nothing here merges or goes
upstream.

## What is here

| Path | thimsy-os home | Design |
|---|---|---|
| `buildroot/Config.in`, `buildroot/joey64.mk.in`, `buildroot/joey64.fragment` | `linux/package/joey64/`, `features/joey64.fragment` | §2, §4 |
| `emulator-defs/joey64.json`, `emulator-defs/joey64-app.json` | `mods/emulators/` | §3, §4 |
| `hotkeys/joey64.json`, `hotkeys/linux/joey64.json` | `mods/hotkeys/`, `mods/hotkeys/linux/` | §5 |
| `first-run/seed.sh` | `mods/joey64/seed.sh` (shared with Android's hook) | §6 |
| `first-run/first-run.sh` | `linux/package/joey64/first-run.sh`, installed to `/usr/share/thimsy/joey64/` | §6 |
| `fixtures/` | T2's reader fixtures (seeded `all.json`, seeded `hotkeys.json`, a game's `own` rows) | §9 |

`devtools/linux/pin-thimsy-os.py` turns a fork release tarball into
the filled `joey64.mk` + `joey64.hash` T1 commits: the SHA-256 is
computed from the tarball, never typed, and a tarball/version
mismatch or a leftover placeholder is refused.

## Corrections to the design from the implemented items

The design was written before items 4 and 14 landed; where they
differ, the artifacts follow the code and the design's intent:

- **App root.** The design assumed `config.home=/storage/.config/joey64`.
  Item 4's `JvmAppDirs` roots at `$XDG_DATA_HOME/joey64`, else
  `~/.local/share/joey64`, with `files/`, `shared_prefs/`,
  `databases/` under it; only `linux.json` lives in
  `~/.config/joey64`. With `HOME=/storage` the definitions therefore
  say `config.home=/storage/.local/share/joey64`, the Button Map
  reader's Linux path is `<config.home>/files`, and the BIOS
  no-card dir is `<config.home>/files/bios` (the internal data
  folder is `files/` itself, `DataFolder.internal`).
- **Folder references are plain paths on Linux**, in the plain
  DataStore keys `rom_folders` / `data_folder` (no `_linux` suffix in
  the implemented `SettingsStore`; `DataFolder` documents "a tree URI
  on Android, a path on Linux"). The seed also writes
  `shared_prefs/data_folder.xml` (`tree` key), the copy
  `DataFolders.treeUri` reads without waiting.
- **Tarball name.** Item 14 ships `joey64-<versionName>-linux-aarch64.tar.zst`
  (no `-linux.<n>` suffix); the package recipe and pin script use it.
- **Controls-only seed is idempotent.** With no games drive the seed
  writes no DataStore (first run still asks for folders), and
  `joey64_controls` never overwrites an existing file, so later boots
  cannot clobber the user's edits. With a games drive the DataStore
  is written last: it is the used-profile guard, so an interrupted
  seed retries cleanly.

## T1: package and launch (runbook)

1. Make a fork release with the Linux tarball (item 14,
   `docs/linux/building.md` Releasing) — T1 pins one by SHA-256 and
   cannot land before the first exists.
2. `devtools/linux/pin-thimsy-os.py --tarball … --version … --site …
   --actual-source-tarball … --actual-source-site … --out
   linux/package/joey64`, copy `Config.in`, `first-run.sh`,
   `seed.sh` beside it, add `features/joey64.fragment`, and wire the
   recipe's `check-deps.sh` post-install hook to thimsy-os's ELF
   checker (every `DT_NEEDED` in the tree or the target, else the
   image build fails).
3. Copy the two definitions and the Linux hotkey profile; remove
   `retroarch.json`'s n64 default line (`mupen64plus_next` stays a
   pick). No `devices` block: Joey64 everywhere, ARC-S included
   (open question 1, decided (b)).
4. Split Android's hook onto `mods/joey64/seed.sh` (design §6: the
   hook keeps only the grants, card finder, URIs, ownership, labels;
   `49-joey64-first-run.sh` concatenates `seed.sh` + hook), pack
   `mods/joey64` for the Linux recipe, and add the deferred rc step
   `D65joey64` after `D60firstboot`, passing the games drive as
   `JOEY64_SEED_GAMES`.
5. Docs (design §12): README, HOTKEYS, BIOS, DECISIONS
   (CU-JOEY64-LINUX, superseding joey64def-7, including the
   Restore-Default-Settings card-sync difference of §7),
   `linux_handheld_plan.md`, TODO device checks.

## T2: Nano's seams (contract from this side)

- **Button Map reader `readJoey64`** reads
  `<config.home>/files/controls/all.json` and, for the game,
  `controls/games/<save name>.json`'s `own` rows. Player 1's
  `buttons` are `k<code>` / `a<axis>+|-` with Android codes on both
  builds; `fixtures/` holds the seeded file, the seeded hotkeys, and
  a per-game file whose only own row moves A to `k97`. No file:
  position defaults as `Source::kDefaults`; player 1 device `none`:
  `kNotMapped`. Read limit 1 MiB. The shared reader also closes
  joey64def-4 on Android.
- **BIOS slot `joey64`**: schema enum gains `joey64`; the 64DD IPL
  row gains `SLOT_JOEY64` / `IPL_JPN.n64` (the first name Joey64
  looks for; it also knows `IPL_USA.n64` / `IPL_DEV.n64`). No Android
  folder, so Android's installer skips it. On Linux the worker
  writes the definition's `bios` dir,
  `{card}/emulator_config/joey64/bios`.

## T3: Vulkan for Joey64 on RK3566 (contract from this side)

Its own PR, after the owner amends D11 (design §11): PanVK in the
Panfrost pack, the Vulkan loader, thimsy-sdl2 with `-DSDL_VULKAN=ON`,
and Mesa's non-conformant opt-in — if the image's Mesa needs one — in
`joey64.json`'s and `joey64-app.json`'s `env` only, never the pack's
`DRIVER_ENV`. Joey64's side needs no change: item 11's probe picks
parallel-RDP when a usable Vulkan device appears and GLideN64
otherwise, so removing the opt-in line is the whole rollback. The
A/B stability gate and device checks 15–19 are the design's.

## Owed, named plainly

- The fork's first release tarball (T1's pin), and with it the real
  `JOEY64_SITE` / actual-source names.
- All device checks (design: 1–14, T3's 15–19, Android firmware
  1–2) on ARC-S/ARC-D; none has run. First-frame 60 s and the
  SIGTERM 15 s grace are the design's numbers until item 1's
  cold-start measurement and check 8's timing confirm them.
- thimsy-os's host suites for the copied artifacts (emulator defs,
  hotkey profiles, defconfig size budget, the split-hook byte
  equality, `readJoey64`, the BIOS catalog) — they live in thimsy-os
  and are T1/T2/T3's to add; this side pins the inputs they consume.
- Root-partition size: the tarball in a 1 GiB root slot is
  thimsy-os's budget to record (design, risks).
