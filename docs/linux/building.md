# Building Joey64 for Linux

Joey64 for Linux, built from the KristopherTadlock fork; not an official
Joey64 release. This is the aarch64 tarball (`:linuxApp:linuxTarball`):
`bin/joey64` (the supervisor), a jlink-trimmed `jre/`, `lib/app` jars,
`lib/native`, `lib/core`, and `share/joey64` (assets, licences,
`REQUIREMENTS`, `SOURCE.txt`, `VERSION`, `core-version-linux.txt`).
Install by unpacking anywhere (`/opt/joey64`, `/usr/lib/joey64`) and
symlinking `bin/joey64` onto the path; the install may be read-only.
Data, config and cache live in the XDG folders (or `$JOEY64_HOME`);
`linux.json` (the tier override) sits in the config folder.

The version is `<versionName>-linux<n>` (`joey64.versionName` and
`joey64.linuxRevision` in `gradle.properties`), so it is never taken for
upstream's: in the file names, `VERSION`, `--version`, About, and the
tag `v<version>`.

`.github/workflows/linux-tarball.yml` does everything below on GitHub's
runners at each push to `linux/**`, then unpacks the result on an
aarch64 runner and starts it (`devtools/linux/verify_tarball.py`: both
archives, `--version`, `--probe`, every library, the library screen
offscreen). Then it installs the `.tar.gz` as a Thimsy image has it
(`linuxApp/src/test/e2e/thimsy/image.sh`: read-only in `/usr/lib/joey64`,
`/usr/bin/joey64`, a user of its own, a FAT games drive) and plays the
homebrew game with it: `thimsy_test.py` as Nano starts it, on the
runner's own KMS display and inside a memory limit, and all of
`play_test.py`. Its run page has the tarball as an artifact, its sizes
and the measurements.

## Prerequisites

- JDK 17 to run Gradle (the gate JDK); JDK 21's `jlink` for the tarball
  task, so run `:linuxApp:linuxTarball` with `JAVA_HOME` at a JDK 21.
  Bytecode stays 17; the shipped runtime is the trimmed JDK 21 image.
- The pinned aarch64 JDK whose jmods jlink trims: Eclipse Temurin
  21.0.13.1+2, linux/aarch64, from api.adoptium.net, tarball sha256
  `8c72816a6b308842d5ed1f13e5826b69c567da4784f7238d7e800efa71fe54b1`
  (recorded in `gradle/libs.versions.toml`).
  `devtools/linux/fetch-target-jdk.sh` unpacks it to
  `build/linux-aarch64/jdk`; point `JOEY64_TARGET_JDK` there (only its
  `jmods/` is read).
- clang + lld + llvm (`llvm-strip`, `llvm-ar`), cmake, python3, zstd, gzip, tar.
- The aarch64 sysroot (glibc 2.31 baseline): `devtools/linux/make-sysroot.sh`
  unpacks it to `build/sysroot-aarch64` (`JOEY64_SYSROOT` overrides).
  Debian's SDL there is 2.0.14; the script lays the headers of SDL
  2.26.5 (the oldest SDL joey64 supports, pinned by sha256) over it, so
  the DRM fd (present clock, panel rotation, connector name) is compiled
  in. The toolchain file stops the build if the headers lack it.

## The pieces

Each is built/fetched separately and named in the failure if absent, so
an incomplete tarball cannot be built:

```
# host libraries: libjoey64host.so, libjoey64sevenz.so
JAVA_HOME=<jdk17> devtools/linux/build-host.sh aarch64

# shell: bin/joey64 supervisor + libjoey64shell.so + stubs
JAVA_HOME=<jdk17> devtools/linux/build-shell.sh aarch64

# librashader (v0.12.1 checkout, tag librashader-v0.12.1; Rust with the
# aarch64-unknown-linux-gnu target). Records its sha256 beside the .so;
# the release check verifies the staged copy against it.
TARGET=linux-aarch64 sh devtools/build-librashader.sh <librashader checkout>

# vosk (records/checks its md5), CJK font (sha256-checked)
TARGET=linux-aarch64 devtools/fetch-vosk.sh
devtools/linux/fetch-cjk-font.sh

# the core (below)
CORE=<joey64-core checkout> devtools/linux/build-core.sh
```

## The core

The fork's joey64-core (github.com/KristopherTadlock/joey64-core), since
0.2.18-linux4: the core Android ships (`core-version.txt`) with the fork's
work on the OpenGL ES renderers and Glide64 on top. `core-version-linux.txt`
names its repo, branch and commit; for another core, write those three there
first. It is built aarch64 glibc with GLES3 and parallel-RDP/RSP built in. `devtools/linux/build-core.sh` refuses a checkout at another
commit (unless `JOEY64_CORE_ANY_COMMIT=1`), builds with
`platform=unix ARCH=aarch64 WITH_DYNAREC=aarch64 FORCE_GLES3=1
HAVE_PARALLEL_RDP=1 HAVE_PARALLEL_RSP=1`, clang against the sysroot,
`-D_GNU_SOURCE` (glibc hides `pthread_setname_np` without it; bionic
hid that on Android), `-fuse-ld=<lld>` and
`-static-libstdc++ -static-libgcc`, strips, checks ELF dependencies,
and bundles via `TARGET=linux-aarch64 devtools/bundle-core.sh`, which
writes `core-version-linux.txt` (same fields as Android's record plus
`flags:`) and puts the `.so` in `build/linux-aarch64/core/`. The `.so`
is not committed; rebuilding it changes its md5, so commit the updated
`core-version-linux.txt` with any core rebuild. The release check
requires the core to
carry the `N64_NETPLAY` / `N64_NETPLAY_KEY` names.

Stock-core fallback: build libretro/mupen64plus-libretro-nx the same
way and bundle with `CORE_REPO=libretro/mupen64plus-libretro-nx
CORE_BRANCH=<branch> TARGET=linux-aarch64 devtools/bundle-core.sh
<core.so>`; the record then carries `netplay: no` and the check drops
the netplay-name requirement. (A record naming Android's own repository
must name Android's branch and commit too.) The fallback is a fallback only — the
shipped core is joey64-core.

## The tarball

```
JOEY64_TARGET_JDK=<temurin aarch64 jdk> JAVA_HOME=<jdk21> \
  ./gradlew -Pjoey64.targetArch=arm64 \
    -Pjoey64.shellNativeDir=build/linux-aarch64/shell \
    -Pjoey64.hostNativeDir=build/linux-aarch64/host \
    :linuxApp:linuxTarball
```

That stages `linuxApp/build/dist/joey64-<version>-linux-aarch64/`,
runs the release check first (`checkLinuxBundledFiles`: core/vosk md5,
librashader sha256, netplay names, core-record match, a licence file
for every bundled component, no Android-only files; and
`checkLinuxDeps`: every ELF's `DT_NEEDED` is in the tarball or in
`REQUIREMENTS`' sonames line), then writes deterministic
`.tar.zst` + `.tar.gz` (sorted names, root ownership, fixed mtime from
`SOURCE_DATE_EPOCH` or the commit time) and `SHA256SUMS` beside them.

Size on 2026-12-22 (0.2.18-linux1; each workflow run prints its own):
112.9 MiB `.tar.gz`, 100.7 MiB `.tar.zst`, 192.8 MiB unpacked. thimsy-os
has a 1 GiB root slot for the whole system, compressed.

| MiB | Part |
|---|---|
| 56.9 | `jre/`: `libjvm.so` 24.6, `modules` 24.9 |
| 45.4 | `lib/native`: Skiko 24.6, librashader 10.4, Vosk 7.1, host 2.0 |
| 35.5 | `lib/app`: `shared-jvm.jar` 9.6, Compose and Kotlin the rest |
| 27.4 | `lib/core` |
| 16.2 | `lib/fonts`: Noto Sans CJK 15.7 |
| 11.3 | `share/joey64`: 78 block lists, licences, tables |

Known deviation: `linuxApp/runtime-modules.txt` includes `java.desktop`
(Compose desktop/Skiko reference `java.awt`), so the runtime is not as
trimmed as a pure headless image would be; the allowlist check in
`runtimeModules` is what keeps it from growing silently. `libawt_xawt`
and `libjsound` are pruned from the image (headless KMSDRM; audio is
SDL's).

## Start time and memory

Measured by the tarball workflow on GitHub's aarch64 runner, 2026-12-22:
4 server cores, software GL, the 1 GB devices' JVM settings. A handheld's
A55 cores are several times slower and its GPU's memory is counted
elsewhere, so these say what changed from one commit to the next, not
what a handheld does; that is device check work.

| What | Measured |
|---|---|
| First start ever, first-run seed included, nothing cached: to the first picture | 3.0 to 4.3 s |
| Start to the first picture of a game: fresh home, then again | 1.7 s, then 1.3 to 1.7 s |
| SIGTERM to exit, everything saved | 0.9 to 1.7 s (12 s allowed) |
| Memory in a game, PSS; of it Joey64's own written pages | 361 to 367 MiB; 263 MiB |
| Memory in the library, PSS: first start, later starts | 390 MiB, 290 to 320 MiB |

The Thimsy run is inside a 600 MiB limit without swap (`MemoryMax`, page
cache included).

## OpenGL ES

GLideN64 is the accurate one of the two GLES renderers. Glide64 is lighter
and less exact, for the games GLideN64 can't play at full speed. Settings >
Video > Renderer picks one for every game, or for one game. Glide64 is only
offered when the core has it (it exports `joey64_glide64`).

`joey64` sets `PAN_MESA_DEBUG=noafbc` unless the environment has a value of
its own. Mesa's Panfrost (Mali) otherwise makes textures in a compressed
format and converts each when it is first written.

## Vulkan

A game plays with parallel-RDP when the probe finds a device that can run
it and the game's setting allows it, else with GLideN64. Mesa's PanVK
shows a Mali-G52 (RK3566) only when `PAN_I_WANT_A_BROKEN_VULKAN_DRIVER=1`
is in the environment. Joey64 never sets that: the launcher of an image
that has tried it does, and without it these devices play with GLideN64.

A driver that says it can't (no window for it, no device or swapchain when
a game starts, which goes on with GLideN64 at once) is left alone until it
changes, by name or version. A start that ended without a picture, by a
crash or a cut of the power, makes the next one GLideN64's; Vulkan then
has a second try, and is left alone if that ends so too. Picking
parallel-RDP in Settings is one more try. The record is `vk_trial` in
`shared_prefs/device.xml` (`VulkanTrial.kt`). CPU drivers (lavapipe) do not count as devices;
`JOEY64_CPU_VULKAN=1` counts them, for the tests.

## Host tests

```
./gradlew :linuxApp:test :shared:jvmTest :app:testDebugUnitTest
python3 devtools/test_check_linux_deps.py
# supervisor: host-compile linuxApp/src/main/cpp/joey64_run.c and run
# linuxApp/src/test/cpp/joey64_run_test.sh <binary> (also a CTest test)
# the whole program with the real core, playing a game made on the spot
# (needs /dev/uinput; ci.yml's "Real game" job sets a dist up for it);
# <program> is an installed one's bin/joey64
python3 linuxApp/src/test/e2e/play_test.py <dist or program>
```

`play_test.py` plays on software GL without a screen, and on an Xvfb
screen where what is seen matters: it reads the pixels. It covers the
save and the states, the file types, Continue on Play's question, a
second controller coming and going, the pause menu over the game with a
state saved from it, all of it the right way up on a turned panel with
GL and with Vulkan, fast-forward and the stats hotkey, the library
starting a game and being there again after it, parallel-RDP on
lavapipe, four ways for Vulkan to fail, a save that cannot be written, a
crash and the exit codes. With `JOEY64_SHOTS=<folder>` it keeps pictures
of the screens; the CI run has them as `play-screens`.

## Releasing

Linux tarballs go on the KristopherTadlock fork's GitHub releases for
every tagged version, from the first release on, without waiting for
device checks. To make one, push the tag `v<version>` on the commit to
release: the workflow builds from that commit, verifies, and leaves a
draft release with the `.tar.zst`, `.tar.gz`, `SHA256SUMS`, and a
joey64-core source archive at the commit `core-version-linux.txt`
records. A person publishes the draft. Title and notes say "Joey64 for
Linux, built from the KristopherTadlock fork; not an official Joey64
release" (the tarball, `--version`, About and README say the same).
Verify by downloading, unpacking, and running `bin/joey64 --version`
and `--probe` on a device when one is at hand; item 15 pins the tarball
by SHA-256. No upstream contact: the fork's releases only.

## Gaps

- The CDS archives are added on an aarch64 runner
  (`devtools/linux/add-cds.sh`, the workflow's `cds` job): cross jlink
  cannot run the target `java`. They are the base one (13 MB) and one for
  the library and one for the game (`lib/cds/`, 58 and 29 MB unpacked, 20 MB
  of the .tar.gz), made by running each mode once. The library's run presses
  its way through the library, Controls and every tab of Settings
  (`devtools/linux/cds-walk.txt`): a page it leaves out loads its classes from
  the jars the first time it is opened, and the job fails when a page the walk
  is there for was not opened. RG ARC-D, the library's first picture with an
  archive made on the sign-in page, as until 0.2.18-linux3, against one made
  by the walk: 3.0 s and 2.3 s, three starts each. Measured on that runner (a
  start of 1.3 s): 1.2 s with the base archive, 1.0 s with the per-mode one
  too. The JVM takes them only in `/usr/lib/joey64`, the image's folder.
  Elsewhere, and in a tarball linked here and not by the workflow, it
  writes its own to the cache as a run ends that nobody asked to end.
- No device checks yet (RG ARC-S / ARC-D): `docs/linux/parity-checklist.md`
  is host evidence only.
- Netplay, RetroAchievements, texture packs, 64DD disks, the VRU and
  cheats run the shared code Android runs, wired to the session here, but
  no test plays them on Linux: the test game has none of them, and
  RetroAchievements and netplay need an account or a second player.
- PanVK on a Mali-G52 has not been tried (see "Vulkan"): not whether it
  offers Vulkan 1.1 there, and not whether parallel-RDP runs on it.
- The probe does not itself open the display; a fatal display result is
  classified from SDL's open failure in `Main.kt`, and the on-panel
  fatal message is not implemented (stderr/log/console instead).
