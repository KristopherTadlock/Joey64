# :linuxApp — the Linux handheld shell

Item 1 of the Linux port stack (`docs/linux/design/01-shell-proof.md`):
an SDL2/KMS shell hosting the shared Compose UI, drawn by Skia on GLES,
with pad navigation, the re-exec round trip to a stand-in game mode, and
the measurement harness. Items 2–10 build on this shell; the proof
screen and grid prototype are deleted by items 4 and 7.

## Build

```
./gradlew :linuxApp:proofDist     # build/proof: bin/joey64, lib/, runtime/
./gradlew :linuxApp:test          # host unit tests
./gradlew :linuxApp:proofSmoke    # SDL offscreen run, GL and raster
```

Native parts (`libjoey64shell.so`, `bin/joey64`, stub libraries) build
with CMake from `src/main/cpp`. Host builds need SDL2 development files
(`libsdl2-dev` on Debian/Ubuntu, or `SDL2_PREFIX=<prefix>` pointing at
an SDL2 dev prefix) and a JDK 17+ (`JAVA_HOME`) for `jni.h`.

### Cross-build for aarch64 handhelds

```
JOEY64_CMAKE_TOOLCHAIN=<aarch64 toolchain file> \
SDL2_PREFIX=<sysroot with SDL2/libdrm/EGL> \
JOEY64_TARGET_JDK=<linux-aarch64 JDK 21> \
./gradlew :linuxApp:proofDist -Pjoey64.targetArch=arm64
```

The sysroot is the thimsy-os image's: SDL2 built with KMSDRM and GLES
only, Mesa Panfrost with GBM/EGL. `JOEY64_TARGET_JDK` supplies the
aarch64 `jmods` for the trimmed `jlink` runtime; without it, pass
`-Pjoey64.skipRuntime=true` to assemble everything else. The Skiko
native library in the dist is the aarch64 one either way.

## Run

`bin/joey64` is the supervisor: it takes the lock, picks the JVM tier
from `MemTotal`, starts the JVM in launcher mode, and acts on its exit
code (0 leave, 10 game mode, 11 launcher mode). On a handheld it opens
the SDL2 KMSDRM window fullscreen; anywhere else it refuses unless
`JOEY64_ALLOW_DESKTOP=1` (host testing, e.g. `SDL_VIDEODRIVER=offscreen`
with `JOEY64_WINDOW=640x480`).

Useful environment:

| Variable | Meaning |
|---|---|
| `JOEY64_RENDER=raster` | diagnostic CPU raster mode instead of Skia GL |
| `JOEY64_ROTATION=0\|90\|180\|270` | panel rotation override |
| `JOEY64_DENSITY=<float>` | logical UI density override |
| `JOEY64_PROOF_LIBRARY=<dir>` | fixture from `tools/make-proof-library.py` |
| `JOEY64_PROOF_SCRIPT=<file>` | scripted pad presses (`wait`/`press`/`hold`/`quit`) |
| `JOEY64_PROOF_FRAMES=<n>` | exit after n presented frames |
| `JOEY64_PROOF_SCROLL=1` | scripted Down scroll (smoke/measurement) |
| `JOEY64_FRAMELOG=1` / `=<ms>` | menus: a log line a second (picture times, how long keys waited, collections) and one for each picture over 33 ms / `<ms>` |
| `JOEY64_REPORT=<file>` | append the measurement report lines |
| `JOEY64_TIER=constrained\|standard\|roomy` | force the JVM tier |
| `JOEY64_FORCE_STUBS=1` / `=gl` | force stub libraries (all, or just GL) |
| `JOEY64_GL_DEBUG=1` | log every `glXGetProcAddress` lookup |

## Findings recorded by the proof

- **Skia GL interface.** The pinned Skiko (0.9.4.2, Compose
  Multiplatform 1.8.2) exposes no assembled-interface entry point:
  `DirectContext.makeGL()` takes no get-proc pointer. Skia assembles
  its interface through `glXGetProcAddress`, so `libjoey64shell.so`
  exports `glXGetProcAddress`/`glXGetProcAddressARB` forwarding to
  `eglGetProcAddress` (the design's fallback), and the supervisor
  `LD_PRELOAD`s the shim so those symbols win over any `libGL`.
- **Skiko's DT_NEEDED.** `libskiko-linux-arm64.so` (and x64) hard-depends
  on `libGL.so.1`, `libX11.so.6` and `libfontconfig.so.1`, which a
  GLES-only KMS image does not provide: Skiko would not load at all.
  `lib/native/stubs/{gl,x11,fontconfig}/` carries stub libraries with
  those SONAMEs (the GL stub forwards to GLES through
  `eglGetProcAddress`; X11/fontconfig report "none"). The supervisor
  puts each stub on the library path only when its system library is
  missing, so a desktop's real libraries are never shadowed for other
  consumers (forcing the X11 stub on a desktop breaks libXrender,
  which needs private X11 symbols).
- **KeyEvent.** Compose Multiplatform 1.8.2 builds a `KeyEvent` from a
  `Key` and type with no AWT event. `java.desktop` still enters the
  trimmed runtime through Skiko/Compose desktop classes; it is in
  `runtime-modules.txt` with that reason, and its cost is part of the
  measurements.
- **Fonts.** `resFontFamily` is a stub until item 4, so the proof loads
  Rubik from `lib/fonts` for its own text. Shared components that read
  `JoeyTheme.type` (the rail) still get `FontFamily.Default`; on an
  image with no system fonts those labels may not draw. Item 4's real
  `resFontFamily` fixes this; the device check looks for it.
