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

## Prerequisites

- JDK 17 to run Gradle (the gate JDK); JDK 21's `jlink` for the tarball
  task, so run `:linuxApp:linuxTarball` with `JAVA_HOME` at a JDK 21.
  Bytecode stays 17; the shipped runtime is the trimmed JDK 21 image.
- The pinned aarch64 JDK whose jmods jlink trims: Eclipse Temurin
  21.0.13.1+2, linux/aarch64, from api.adoptium.net, tarball sha256
  `8c72816a6b308842d5ed1f13e5826b69c567da4784f7238d7e800efa71fe54b1`
  (recorded in `gradle/libs.versions.toml`). Point `JOEY64_TARGET_JDK`
  at the unpacked JDK (only its `jmods/` is read; cross jlink cannot
  run the target `java`, so no base CDS archive is generated at build
  time — the supervisor's per-mode dynamic CDS archives are made on
  first runs in the cache, and failing to write one is non-fatal).
- clang + lld, cmake, python3, zstd, gzip, tar.
- The aarch64 sysroot (glibc 2.31 baseline): `devtools/linux/make-sysroot.sh`
  unpacks it to `build/sysroot-aarch64` (`JOEY64_SYSROOT` overrides).
  Its SDL headers are 2.0.14, which predate the KMSDRM `SDL_SysWMinfo`
  member, so the cross build compiles without the DRM fd (present clock
  / panel rotation unknown) until the sysroot SDL is newer; the runtime
  requirement stays SDL 2.26+ with KMSDRM (see `REQUIREMENTS`).

## The pieces

Each is built/fetched separately and named in the failure if absent, so
an incomplete tarball cannot be built:

```
# host libraries: libjoey64host.so, libjoey64sevenz.so
JAVA_HOME=<jdk17> devtools/linux/build-host.sh aarch64

# shell: bin/joey64 supervisor + libjoey64shell.so + stubs
JOEY64_SYSROOT=$PWD/build/sysroot-aarch64 cmake -S linuxApp/src/main/cpp \
  -B build/linux-aarch64/shell-build -DCMAKE_BUILD_TYPE=Release \
  -DJAVA_HOME=<jdk17> -DJOEY64_NATIVE_OUT=$PWD/build/linux-aarch64/shell \
  -DSDL2_PREFIX=$PWD/build/sysroot-aarch64/usr \
  -DCMAKE_TOOLCHAIN_FILE=$PWD/devtools/linux/aarch64-linux-gnu.cmake
cmake --build build/linux-aarch64/shell-build -j4

# librashader (v0.12.1 checkout, tag librashader-v0.12.1; Rust with the
# aarch64-unknown-linux-gnu target). Records its sha256 beside the .so;
# the release check verifies the staged copy against it.
TARGET=linux-aarch64 sh devtools/build-librashader.sh <librashader checkout>

# vosk (records/checks its md5), CJK font (sha256-checked)
TARGET=linux-aarch64 sh devtools/fetch-vosk.sh
devtools/linux/fetch-cjk-font.sh

# the core (below)
CORE=<joey64-core checkout> devtools/linux/build-core.sh
```

## The core

joey64-core, the same branch/commit Android records in
`core-version.txt`, built aarch64 glibc with GLES3 and parallel-RDP/RSP
built in. `devtools/linux/build-core.sh` refuses a checkout at another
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
requires the two records' repo/branch/commit to match and the core to
carry the `N64_NETPLAY` / `N64_NETPLAY_KEY` names.

Stock-core fallback: build libretro/mupen64plus-libretro-nx the same
way and bundle with `CORE_REPO=libretro/mupen64plus-libretro-nx
CORE_BRANCH=<branch> TARGET=linux-aarch64 devtools/bundle-core.sh
<core.so>`; the record then carries `netplay: no` and the check drops
the netplay-name requirement. The fallback is a fallback only — the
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

Known deviation: `linuxApp/runtime-modules.txt` includes `java.desktop`
(Compose desktop/Skiko reference `java.awt`), so the runtime is not as
trimmed as a pure headless image would be; the allowlist check in
`runtimeModules` is what keeps it from growing silently. `libawt_xawt`
and `libjsound` are pruned from the image (headless KMSDRM; audio is
SDL's).

## Host tests

```
./gradlew :linuxApp:test :shared:jvmTest :app:testDebugUnitTest
python3 devtools/test_check_linux_deps.py
# supervisor: host-compile linuxApp/src/main/cpp/joey64_run.c and run
# linuxApp/src/test/cpp/joey64_run_test.sh <binary> (also a CTest test)
```

## Releasing

Linux tarballs go on the KristopherTadlock fork's GitHub releases for
every tagged version, from the first release on, without waiting for
device checks. For a release: build from the tagged commit, let
`:linuxApp:linuxTarball`'s checks pass, then attach the `.tar.zst`,
`.tar.gz`, `SHA256SUMS`, and a joey64-core source archive at the commit
`core-version-linux.txt` records. Title and notes say "Joey64 for
Linux, built from the KristopherTadlock fork; not an official Joey64
release" (the tarball, `--version`, About and README say the same).
Verify by downloading, unpacking, and running `bin/joey64 --version`
and `--probe` on a device when one is at hand; item 15 pins the tarball
by SHA-256. No upstream contact: the fork's releases only.

## Gaps

- No device checks yet (RG ARC-S / ARC-D): `docs/linux/parity-checklist.md`
  is host evidence only.
- Linux game mode is still the proof scene: a frontend start validates
  the core, records recently played and maps exit codes, but real
  Continue-on-Play / play-time / in-game UI wiring through the item 9
  session controller is owed, as is library game start.
- The probe does not itself open the display; a fatal display result is
  classified from SDL's open failure in `Main.kt`, and the on-panel
  fatal message is not implemented (stderr/log/console instead).
