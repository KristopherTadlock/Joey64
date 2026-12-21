# Linux: the shell proof (SDL2/KMS shell, shared Compose UI on Skia GLES, measured)
> Design only. Item 1 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

> **Gate.** Items 3 to 10 are not implemented until this item's measurements are reported. Kristopher chose the shared Compose UI on 2026-12-21 (open question 1); the measurements bring that question back to him only under section 11's rule (plan, "Order reasoning"; port design §8 PR 2 step 1: "Shell proof first ... before feature work").

## Problem

Kotlin paths below without a module prefix are under `app/src/main/java/com/joeysretro/joey64/`; `shared/.../` stands for `shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/`.

On Android the shared Compose UI is hosted by the platform: `LauncherActivity` puts one `ComposeView` in a `FocusSafeFrame` and calls `setContent { LauncherApp(...) }` (`app/src/main/java/com/joeysretro/joey64/launcher/LauncherActivity.kt:326-328`); Android supplies the window, the GL surface, the frame clock (Choreographer), `Dispatchers.Main`, key events and density. On Linux none of that exists, and nothing in the tree hosts a Compose scene:

- `settings.gradle.kts:8` includes only `:shared` and `:app`; the port design's `:linuxApp` (§4.2, "(PR 2) handheld entry point: SDL2/KMS shell, Compose scene host, main(), packaging inputs") is not there.
- The JVM target of `:shared` compiles but its platform actuals are stubs: `rememberKeySender`, `rememberLeaveTouchMode` and `PlatformBackHandler` do nothing (`shared/src/jvmMain/kotlin/com/joeysretro/joey64/launcher/components/PlatformUiJvm.kt:22-31`); `resPainter` draws nothing and `resFontFamily` returns `FontFamily.Default` (`shared/src/jvmMain/kotlin/com/joeysretro/joey64/launcher/text/ResTextJvm.kt:47-57`). On a handheld image with no system fonts, `FontFamily.Default` may render no text at all (inferred; a device check below).
- `LocalWindowToken` falls back to one shared token "until the shell (PR 2)" provides it (`PlatformUiJvm.kt:7-17`).
- Skiko's JVM runtime is built for desktop GL. Skia's native GL interface on Linux resolves through GLX, while SDL2's KMSDRM driver gives an EGL/GLES context only; the port design requires the interface to be assembled from `eglGetProcAddress` and the GL path to be proven on a GLES-only image (§4.5).
- The JVM's own costs on a handheld are unmeasured: resident memory, cold start, scroll smoothness, and the cost of the launcher/game re-exec that replaces Android's one-process model (§4.5, §9). The first devices include the 1 GB RG ARC-S (plan, "The thimsy-os facts"), where thimsy-os's own SeedlessDS work chose a native ImGui frontend instead (plan open question 1).
- The library screen, the one the port design says to measure (§9: "500-game library with covers"), still lives in `:app`: `GamesGrid` and `GameTile` (`app/src/main/java/com/joeysretro/joey64/launcher/screens/LibraryScreen.kt:293`, `:659`) read Android key codes (`:594`) and the Android `LibraryModel`. It moves to `:shared` in item 7, after this gate.

What is already shared and can be drawn now: `JoeyTheme` (`shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/launcher/theme/Theme.kt:84`), `ProvideScreenLayout` and the column rule (`shared/.../launcher/layout/ScreenLayout.kt:143`, `:75-82`), `RailLayout` and `LauncherRail` (`shared/.../launcher/components/Rail.kt:55`, `:79`), `SetupPage` (`SetupPage.kt:32`), and the focus helpers including `pressable` (`Focus.kt:166`).

## Goal

A `:linuxApp` module that opens one SDL2 KMSDRM window on an aarch64 handheld, renders shared Compose UI into it with Skia on GLES, moves focus with the built-in pad, presents only when something changed, and runs the launcher-to-game-mode-and-back round trip, with every port design §9 target measured on the RG ARC-S and the RG ARC-D, on the ARC-D again under cgroup memory limits, and on a roomier aarch64 handheld once Kristopher names one (open question 2). The result is a report that answers whether the JVM shell scales (port design §4.1) and confirms Kristopher's 2026-12-21 choice of the shared Compose UI with numbers, or brings it back to him under section 11's rule.

## Shared core and platform layers

This item is the Linux platform layer's foundation and adds no shared code: its job is to host and measure the shared Compose UI that already exists (theme, layout, rail, focus helpers) on Linux before items 3 to 10 move more of Joey64 into the shared core. Everything it builds is a counterpart of something the Android framework supplies to `:app` (a window, a GL surface, a frame clock, a main dispatcher, key events, density), so it cannot be shared. The one piece that duplicates Android UI code, the library grid prototype, is a deliberate throwaway: the real `GamesGrid` moves to the shared core in item 7, after this gate, and the prototype is deleted then.

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| Screens drawn in the proof | `JoeyTheme`, `ScreenLayout`, `RailLayout`/`LauncherRail`, `SetupPage`, focus helpers (`shared/src/jvmCommonMain`), used unchanged | `LauncherActivity`'s `ComposeView` hosts them | `SceneHost.kt` (`CanvasLayersComposeScene`) hosts them | the scene host is the window system's: Android's View tree vs no window system on KMS |
| Window, GL context, events | none | Android framework (`Activity`, `Surface`) | `shell_jni.c`, `Sdl.kt` | SDL2, EGL and DRM calls |
| Skia render target | none | Compose renders through Android's own renderer | `SkiaTarget.kt` | Linux must build Skia's GL interface from `eglGetProcAddress`; Android never sees Skia |
| Main dispatcher, frame clock, presentation | shared code only uses `Dispatchers.Main` and the Compose frame clock through their common APIs | Looper-backed `Dispatchers.Main`, Choreographer | `ShellMainDispatcher.kt`, `Shell.kt` (invalidation-driven loop) | each OS's event loop |
| Pad keys | `PadKey` codes (`shared/src/commonMain/.../platform/PadKeys.kt`) | Android `KeyEvent` codes are the codes | proof-only SDL mapping in `Sdl.kt`, replaced by item 5's shared translator | SDL game-controller events |
| Display size, rotation, density | `ScreenLayout`'s column rule | Android display metrics and window rotation | `ShellDisplay.kt` | DRM `panel orientation` property; Linux has no firmware density |
| Library grid | the real `GamesGrid`/`GameTile`, shared from item 7 | `LibraryScreen.kt` in `:app` until item 7 | `ProofLibrary.kt` prototype, deleted at item 7 | not platform-specific: a temporary copy because the gate comes before item 7 (moving the grid needs items 4 to 6) |
| Fonts and cover decoding in the proof | item 4's real `resFontFamily` and image codec | Android resources, `BitmapFactory` | proof-only loader, thrown away at item 4 | the JVM actuals are stubs until item 4 |
| Run contract skeleton | the `extras` key strings are Android's (`MainActivity.kt:5963`); item 9's shared `GameLaunch` owns them later | one process plus `RestartActivity` | `RunContract.kt`, `joey64_run.c` | Android has no re-exec; the supervisor replaces Android's process and activity model |
| JVM configuration, measurements | none | none (ART) | `joey64.jvmopts`, `jlink` image, `FrameStats.kt` | HotSpot, `jlink` and `/proc` sampling exist only on the Linux side |

Shared-core share: by section 1's file list, an estimate of 0 shared lines and about 15 platform files (roughly 1,500 to 2,000 lines, of which `ProofApp`, `ProofLibrary` and `ProofScript`, about 400, are deleted by items 4 and 7). What the proof draws is existing shared code, reused unchanged.

## Scope

- `:linuxApp` skeleton: Gradle module, `main()`, a small JNI shim over SDL2 (`libjoey64shell.so`), and a small C supervisor (`bin/joey64`).
- One SDL2 KMSDRM window and one GLES context; the Compose scene host; Skia GL through an assembled interface; a software-raster diagnostic mode.
- A custom `Dispatchers.Main` and frame clock on the shell thread; invalidation-driven presentation.
- Minimal pad navigation: SDL game controller D-pad, A, B into Compose key events. Enough to move focus in the proof screen.
- The proof screen: shared components plus a library grid prototype (section 6).
- Display policy: panel size, panel rotation (launcher mode), and the logical UI size (density).
- JVM configuration: runtime version, trimmed `jlink` module list, heap and GC flags per tier, class-data sharing, where native libraries load from, dispatcher pool sizes.
- The threading diagram.
- The re-exec contract skeleton, only as far as the round trip needs: modes, the start file, exit codes, the lock.
- The measurement protocol, the report, and the §4.1 decision rule.
- `.github/workflows/ci.yml`: the fork's first build and test workflow (plan open question 5, decided: CI is the merge bar for every later item). On each push and pull request it runs `./gradlew :app:assembleDebug :linuxApp:proofDist` and the unit tests of `:shared`, `:app` and `:linuxApp` on an Ubuntu runner with JDK 17 and the NDK version `CLAUDE.md` names; later items add their tasks to it.

## Not in scope

- The C++ host and core on Linux: item 2. The proof's "game mode" is a stand-in (section 9).
- Real game mode (surfaces, overlay compositing, pacing, suspend), the full re-exec contract and crash-loop guard: item 3.
- JVM platform actuals (storage, app dirs, `KeyValueStore`, SQLite, image codec, bundled assets and the real `resFontFamily`/`resPainter`, log sink): item 4. The proof loads one font file and decodes covers itself (section 6) and throws that code away when item 4 lands.
- The full input translator, pad identity, hotplug, evdev fallback, built-in pad tables, keyboard, touch: item 5. The proof maps the four D-pad directions, A and B only.
- The popup host, back and lifecycle seams, on-screen keyboard: item 6.
- Moving `LibraryScreen` and its model to `:shared`: item 7. Item 7 repeats this item's scroll and RSS measurements on the real screen.
- Capability probe and tiers as a product feature (diagnostics screen, override setting), the tarball, the `joey64 <rom>` CLI and its exit codes: item 14. This item defines only the tier thresholds the measurements need.
- Anything thimsy-os-specific: item 15.

## Proposed design

### 1. Module and files

```
settings.gradle.kts                include(":shared", ":app", ":linuxApp")
linuxApp/build.gradle.kts          kotlin("jvm"), compose plugin; implementation(project(":shared")),
                                   compose.desktop.linux_arm64 (Skiko runtime), minus kotlinx-coroutines-swing
linuxApp/src/main/kotlin/com/joeysretro/joey64/linux/
  Main.kt                          main(args): parse --mode, set up logging, start Shell
  shell/Sdl.kt                     external funs of libjoey64shell.so (section 2)
  shell/Shell.kt                   the shell thread's loop (section 4)
  shell/ShellDisplay.kt            panel size, rotation, density (section 5)
  shell/SkiaTarget.kt              GL DirectContext + framebuffer surface, or raster surface (section 3)
  shell/SceneHost.kt               CanvasLayersComposeScene, platform context, key/pointer injection
  shell/ShellMainDispatcher.kt     MainCoroutineDispatcher + MainDispatcherFactory (section 4)
  shell/FrameStats.kt              per-frame timings, RSS samples, the report lines (section 10)
  run/RunContract.kt               modes, start file, exit codes (section 9)
  proof/ProofApp.kt                the proof screen (section 6)
  proof/ProofLibrary.kt            the library grid prototype
  proof/ProofScript.kt             scripted input for repeatable runs
linuxApp/src/main/resources/META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory
linuxApp/src/main/cpp/CMakeLists.txt   libjoey64shell.so (links SDL2, EGL, libdrm) and bin/joey64
linuxApp/src/main/cpp/shell_jni.c      SDL2/EGL/DRM calls for Sdl.kt
linuxApp/src/main/cpp/joey64_run.c     the supervisor (section 9)
linuxApp/dist/joey64.jvmopts           JVM options per tier (section 7)
```

Package `com.joeysretro.joey64.linux`. `:linuxApp` depends on `:shared`; `:shared` never depends on `:linuxApp` (port design §4.4: handheld actuals are injected from `:linuxApp`). Gradle task `:linuxApp:proofDist` produces `build/proof/` with `bin/joey64`, `lib/*.jar`, `lib/native/` (`libjoey64shell.so`, `libskiko-linux-arm64.so`), `runtime/` (the `jlink` image) and `joey64.jvmopts`. The native parts cross-compile with an aarch64 toolchain and the SDL2/libdrm/EGL headers of a sysroot named in `linuxApp/README.md`.

### 2. The SDL2 shim

There is no standard Java SDL binding (port design §4.4), so `libjoey64shell.so` exposes a narrow C API through JNI. It is called only from the shell thread.

| Kotlin (`Sdl.kt`) | C | Notes |
|---|---|---|
| `open(flags): Long` | `SDL_Init(VIDEO, GAMECONTROLLER, EVENTS)`, `SDL_CreateWindow(...)` with `SDL_WINDOW_FULLSCREEN_DESKTOP` and `SDL_WINDOW_OPENGL`, `SDL_GL_CreateContext` | GLES 3.0 context (`SDL_GL_CONTEXT_PROFILE_ES`), RGBA8, stencil 8 (Skia needs it), no depth. Fails with a message, not a black screen, when `SDL_GetCurrentVideoDriver()` is not `kmsdrm` and no override is set |
| `glProcAddress(): Long` | `&eglGetProcAddress` (from `SDL_GL_GetProcAddress("eglGetProcAddress")`, else `dlsym`) | for section 3 |
| `drawableSize(): Int[2]`, `refreshHz(): Int` | `SDL_GL_GetDrawableSize`, `SDL_GetCurrentDisplayMode` | |
| `panelRotation(): Int` | libdrm: the connector's `panel orientation` property on SDL's DRM fd (`SDL_GetWindowWMInfo`'s `SDL_SYSWM_KMSDRM` info carries `drm_fd`; present in SDL 2.32, the line thimsy-os builds) | 0, 90, 180, 270; section 5 |
| `waitEvents(timeoutMs, out: ByteBuffer): Int` | `SDL_WaitEventTimeout` then `SDL_PollEvent` until empty, packed as fixed 16-byte records | one JNI call per wake, no per-event objects |
| `wake()` | `SDL_PushEvent(user event)` | from any thread; wakes the loop |
| `swap()` | `SDL_GL_SwapWindow` | returns microseconds spent |
| `setSwapInterval(n)` | `SDL_GL_SetSwapInterval` | 1 in launcher mode |
| `close()` | section 9 teardown order | |

Pad events in the proof: `SDL_CONTROLLERBUTTONDOWN/UP` for D-pad, A, B, and the left stick as D-pad past half travel. Each is turned into the Android key code `PadKey` already names (`shared/src/commonMain/kotlin/com/joeysretro/joey64/platform/PadKeys.kt:3-8`: "each shell translates its own events into these codes"). Item 5 replaces this mapping with the shared translator.

### 3. Skia on GLES, and the raster diagnostic mode

`SkiaTarget` owns Skia's objects for the window:

- **GL (default).** Build a GLES `GrGLInterface` from `eglGetProcAddress` and make the `DirectContext` with it, then wrap framebuffer 0 (`BackendRenderTarget.makeGL(w, h, sampleCnt 0, stencilBits 8, fbId 0, FRAMEBUFFER_FORMAT_RGBA8)`) in a `Surface`. The first implementation step checks which entry point the pinned Skiko exposes for an assembled interface (an `GLAssembledInterface` taking a native get-proc pointer, wrapping Skia's `GrGLMakeAssembledInterface`), and records the answer in `linuxApp/README.md`. If the pinned Skiko has none, the fallback is a shim that exports `glXGetProcAddress`/`glXGetProcAddressARB` forwarding to `eglGetProcAddress`, loaded before Skiko, so Skia's GLX native interface assembles itself from the EGL context (inferred: Skia's assembled interface chooses GLES or desktop GL from the `GL_VERSION` string; the first step confirms it). If neither works, the proof says so and measures the raster mode only.
- **Raster (diagnostic).** `JOEY64_RENDER=raster`: Skia draws into a CPU `Surface` (`ColorType.RGBA_8888`, premultiplied); the shim uploads it with `glTexSubImage2D` and draws one textured quad. This mode exists for diagnosis and for drivers where GL interop fails; it has its own target (≥ 15 fps library scroll, port design §9) and is never chosen silently: the log and the report say which mode ran.
- **Inventory.** The proof records `ldd libskiko-linux-arm64.so` and `ldd libjoey64shell.so` on the device image. Any dependency on `libGL.so.1`, `libX11` or `libfontconfig` is named in the report with what was done about it (a missing `libGL.so.1` that Skiko only `dlopen`s on demand is acceptable; a hard `DT_NEEDED` is a finding).

After each frame the shell calls `DirectContext.flush()`/`submit()` before `swap()`. Skia's GL state cache is reset (`resetGLAll`) only when the shim itself issued GL calls (raster mode, the rotation pass below).

### 4. Threads, `Dispatchers.Main` and the frame clock

One shell thread (the JVM's `main` thread) owns SDL, the GL context, the Compose scene and `Dispatchers.Main`, as the port design requires (§4.4: "one shell thread owns SDL, the Compose scene, a custom `Dispatchers.Main` ... and the frame clock").

```
 launcher mode (one JVM)
 ┌──────────────────────────── shell thread ("main") ─────────────────────────────┐
 │ loop: waitEvents(timeout) → drain ShellMainDispatcher queue → input → Compose  │
 │       (recompose, layout, draw via Skia GL) → flush → SDL_GL_SwapWindow        │
 └───────────▲──────────────────────────▲─────────────────────────────────────────┘
             │ wake() (SDL user event)  │ wake()
 ┌───────────┴───────────┐   ┌──────────┴────────────────┐   ┌──────────────────────┐
 │ Dispatchers.IO pool   │   │ Dispatchers.Default pool  │   │ SDL's own threads    │
 │ ≤ 8 threads (constr.) │   │ = CPU count               │   │ (none on KMSDRM in   │
 │ files, covers decode  │   │ list sorting, diffing     │   │  SDL2 for video)     │
 └───────────────────────┘   └───────────────────────────┘   └──────────────────────┘
 game mode adds (item 3): the host's emulation thread (owns the game's GL/Vulkan context),
 SDL's audio callback thread, and the host's existing state/IO threads; the shell thread then
 renders the in-game UI to a CPU buffer the host composites.
```

- `ShellMainDispatcher` is a `MainCoroutineDispatcher` over a lock-free queue; `dispatch` enqueues and calls `Sdl.wake()` unless already on the shell thread. `ShellMainDispatcherFactory` (`loadPriority = Int.MAX_VALUE`) is registered in `META-INF/services`. `kotlinx-coroutines-swing` is excluded from `:linuxApp`'s runtime classpath so Swing (and `java.desktop`) never loads to provide `Main` (port design §4.4).
- The frame clock is a `BroadcastFrameClock`. The scene is a `CanvasLayersComposeScene` (Compose Multiplatform 1.8.2, pinned in `gradle/libs.versions.toml:23`; `@InternalComposeUiApi`, opted in in `SceneHost.kt` only) whose `coroutineContext` is `ShellMainDispatcher + frameClock` and whose `invalidate` callback sets `frameWanted` and wakes the loop.
- **Invalidation-driven presentation** (port design §4.5). The loop renders a frame only when `frameWanted` is set or the frame clock has awaiters (an animation). Otherwise it blocks in `SDL_WaitEventTimeout` with the timeout of the next delayed task. An idle launcher therefore presents zero frames per second. Each rendered frame: `frameClock.sendFrame(nanoTime)`, `scene.render(canvas, nanoTime)`, flush, swap. Swap interval 1, so animations run at panel refresh.
- `SceneHost` provides a platform context with: window info (focused, container size), input mode `Keyboard` (a pad device has no touch mode until item 5), no-op text input (item 6), an in-app clipboard (item 4), and `LocalWindowToken` set to one token per scene (`PlatformUiJvm.kt:15`).
- Key events reach the scene as Compose `KeyEvent`s with `Key.DirectionUp/Down/Left/Right`, `Key.Enter` (A) and `Key.Back` (B). The first implementation step checks how Compose Multiplatform 1.8.2 builds a `KeyEvent` without an AWT event on the JVM target; if it needs a `java.awt.event.KeyEvent`, `java.desktop` stays in the runtime (section 7) and its cost is measured and reported rather than hidden.

### 5. Display: size, rotation, density

- **Size.** The window is the panel's current mode, `SDL_WINDOW_FULLSCREEN_DESKTOP`; no mode change.
- **Rotation (launcher mode).** The shared UI always sees landscape (or square) logical geometry, as on Android (port design §4.5). The rotation comes from the DRM connector's `panel orientation` property, overridden by `JOEY64_ROTATION=0|90|180|270`. When it is not 0, Skia draws into an offscreen GL texture of the logical size and the shim draws it to the window rotated (one extra textured quad). Game-mode rotation is the renderers' (item 3). Touch coordinates follow in item 5.
- **Density (logical UI size).** `density = max(1.0, shortSidePx / 480)`, overridable with `JOEY64_DENSITY`. A 640x480 panel is 640x480 dp (Standard shape, 4 cover columns by `ScreenLayout`'s rule, `ScreenLayout.kt:80-82`), which is what Android itself gives such panels: `ScreenLayoutTest` records "RG477M / RG476H / RP Nova (1280x960 at 2x) and RG405M (640x480 at 1x)" as 640 dp wide (`shared/src/jvmTest/kotlin/com/joeysretro/joey64/launcher/layout/ScreenLayoutTest.kt:26-33`). 1280x720 and 1920x1080 are about 853x480 dp, close to the 832-wide frame the type sizes were drawn for (`shared/.../launcher/theme/Type.kt:21-22`). Font scale 1.0. Open question 3.

### 6. The proof screen: a real shared screen before item 7

The real library screen is in `:app` until item 7, so the proof draws what is already shared plus a prototype of the grid that is deleted when item 7 lands:

- `ProofApp` = `JoeyTheme` → `ProvideScreenLayout` → `RailLayout` with the shared `LauncherRail` (Library selected) and, in its content box, `ProofLibrary`. The rail and the theme are the real shared code; the rail's icons draw nothing until item 4 (`resPainter`), which costs nothing in the measurement.
- `ProofLibrary` is a `LazyVerticalGrid` with the same parameters as `GamesGrid` (`LibraryScreen.kt:580-586`: `GridCells.Fixed(cols)`, 16 dp gaps, `JoeyTheme.spacing.margin`, 11/14 dp vertical padding) and a tile with `GameTile`'s structure (`LibraryScreen.kt:659-690`: 1.45 aspect cover, 4 dp corners, `coverSelection`, name line under it, `pressable`, `revealWholeOnFocus`). Columns come from `LocalScreenLayout`.
- Its data is a fixture folder, `JOEY64_PROOF_LIBRARY=<dir>` with `games.tsv` (title per line) and `covers/NNNN.png`, built by `linuxApp/tools/make-proof-library.py` from any 500 images (the §9 fixture: 500 games with covers). Covers decode on `Dispatchers.IO` with Skia (`Image.makeFromEncoded`, downscaled to tile size) into an LRU of `ImageBitmap`s capped by tier (section 7), the same work Android's `rememberCover` does.
- Fonts: `ProofApp` loads `app/src/main/res/font/rubik_variable.ttf` and `rubik_black_italic.ttf` (copied into `lib/fonts/` by `proofDist`) through Skiko's font manager and provides them as `JoeyTheme`'s families, because `resFontFamily` is a stub until item 4.
- `ProofScript` (`JOEY64_PROOF_SCRIPT=<file>`) replays timed pad presses (for example: wait 5 s, hold Down 10 s, wait 5 s, hold Up 10 s, press A) for repeatable measurements; A on a tile triggers the stand-in game round trip (section 9).

Item 7's acceptance criteria repeat section 10's launcher RSS and scroll measurements on the real `GamesGrid`, so the prototype's numbers are checked against the real screen before the library ships.

### 7. JVM configuration

- **Runtime.** A `jlink` image of a JDK 21 (LTS) for linux-aarch64, running the Java 17 bytecode the project compiles (`shared/build.gradle.kts` `JvmTarget.JVM_17`). JDK 21 because it has `-XX:+AutoCreateSharedArchive`, which regenerates the class-data archive by itself when the runtime or classpath changes. `jlink --strip-debug --no-header-files --no-man-pages --compress=zip-6`, cross-built from the target JDK's `jmods`.
- **Module list.** Produced by `jdeps --print-module-deps --ignore-missing-deps` over the runtime classpath in task `:linuxApp:runtimeModules`, and checked against an allowlist in `linuxApp/runtime-modules.txt`. Expected: `java.base, java.logging, java.sql, java.xml, jdk.unsupported, jdk.crypto.ec` (`java.sql` and `java.xml` for item 4's SQLite and settings XML, `jdk.crypto.ec` for HTTPS in item 12, so the measured runtime is the one that ships). `java.desktop` fails the check unless section 4's KeyEvent finding needs it, in which case the allowlist names why.
- **Flags** (`linuxApp/dist/joey64.jvmopts`; the supervisor picks the tier from `MemTotal` before starting the JVM):

| Flag | Constrained (≤ 1.5 GB) | Standard (≤ 3 GB) | Roomy |
|---|---|---|---|
| `-Xmx` | 128m | 256m | 384m |
| `-XX:MaxMetaspaceSize` | 96m | 128m | 160m |
| `-XX:ReservedCodeCacheSize` | 32m | 48m | 64m |
| `-XX:MaxDirectMemorySize` | 32m | 64m | 96m |
| cover cache (proof, decoded tiles) | 48 | 120 | 240 |
| `-Dkotlinx.coroutines.io.parallelism` | 8 | 16 | 32 |

  All tiers: `-XX:+UseSerialGC -XX:TieredStopAtLevel=1` (measured against full tiered C2 on each device; the faster-to-interactive one is kept per tier), `-XX:-UsePerfData` (no `hsperfdata` file), `-XX:+ExitOnOutOfMemoryError` (exit code 3, which the supervisor reports), `-Djava.awt.headless=true`, `-Xshare:auto -XX:+AutoCreateSharedArchive -XX:SharedArchiveFile=<cache>/joey64-<version>.jsa`, `-Dskiko.library.path=<app>/lib/native`, `-Djava.io.tmpdir=<cache>/tmp`. The tier values are starting points to be tuned by the measurements; item 14 turns the tier into a product feature.
- **Native libraries.** Nothing is extracted at run time: Skiko loads from `lib/native` by `skiko.library.path`, and the shell shim with `System.load(<absolute path>)`. `<app>` and `<cache>` must be on an exec-capable filesystem; the supervisor checks `statvfs` for `ST_NOEXEC` on `lib/native` and exits with a message if set. The cache is `$XDG_CACHE_HOME/joey64` (else `~/.cache/joey64`), never the SD card's data folder (item 4 defines app dirs fully).

### 8. Memory accounting

`FrameStats` samples `/proc/self/smaps_rollup` (Rss, Pss, Anonymous, file-backed) and the JVM's `Runtime.totalMemory/freeMemory` every second during measured runs, and once at each milestone (first frame, interactive, after scroll, after idle). Native Skia memory (textures, glyph caches) is reported from `DirectContext.resourceCacheUsage`. The report splits RSS into Java heap, metaspace/code, Skia/GL, the driver, and the rest, so tuning targets the right part.

### 9. The re-exec contract skeleton

Android runs the launcher and the first game in one process (`launcher/GameStartFailed.kt:9-14`: "The library, in the same process") and restarts the process for the next game (`RestartActivity.kt:9-13`). The port design replaces that with one binary that alternates modes without two JVMs resident (§4.5). This item builds only what the round-trip measurement needs; item 3 completes it.

- **Supervisor.** `bin/joey64` is `joey64_run.c`: it takes the lock, picks the tier, starts `runtime/bin/java @joey64.jvmopts -cp ... com.joeysretro.joey64.linux.MainKt --mode=<m>`, waits, and acts on the exit code. A C supervisor rather than a shell script because it needs `flock`, exact timestamps and signal forwarding on images whose shell has no `flock`.
- **Modes.** `--mode=launcher` and `--mode=game`. In this item the game mode is a stand-in: it opens SDL, clears to the cover colour, draws one Compose frame (a title over a dark background), waits for B, and exits.
- **Start file.** `<cache>/run/next.json`, written atomically (temp file and rename) by the mode that exits, read and deleted by the next mode: `{"v":1,"mode":"game","extras":{...},"returnTo":"library","t0":<ns>}`. `extras` carries the same keys `MainActivity` takes as Intent extras (for example `com.joeysretro.joey64.ROM_PATH`, `MainActivity.kt:5963`); item 3 defines the full content. It lives in the cache, not the data folder, because Android has no such file and the data folder layout stays identical (D7).
- **Exit codes** (JVM to supervisor): 0 leave Joey64; 10 start game mode with `next.json`; 11 start launcher mode. Any other code, or a signal, is a crash; in this item the supervisor logs it and stops. Item 3 adds the restart code and the crash-loop guard; item 14 defines what `joey64` returns to a frontend.
- **Lock.** `<cache>/run/joey64.lock`, `flock(LOCK_EX|LOCK_NB)` held by the supervisor for its lifetime; a second `joey64` exits with a message. Item 14 gives it exit 4 and keeps the refusal (its open question 3, decided by Kristopher on 2026-12-21); no ROM is handed to the running instance.
- **Teardown order** before every exit, so the next process can take DRM master: release Skia's `DirectContext` and surfaces → `SDL_GL_DeleteContext` → `SDL_DestroyWindow` (SDL restores the CRTC and drops master) → `SDL_Quit` → `exitProcess(code)`.
- **Timestamps.** The supervisor passes `JOEY64_T0` (its `CLOCK_MONOTONIC` at the moment the user's press reached the exiting mode, carried in `next.json`'s `t0`, or its own start for a cold start) so the next mode can log "first frame" and "interactive" relative to it.

### 10. Measurement protocol

**Devices.** RG ARC-S (1 GB) and RG ARC-D (2 GB) on thimsy-os (RK3566, Panfrost GLES, 640x480). On the ARC-D, the same runs again inside a cgroup with `memory.max` of 1 GB, 768 MB and 512 MB, to draw the low end of the curve beyond the devices at hand (the SeedlessDS fork's design does the same: "cgroup/QEMU memory limits", its `docs/linux-port-design.md` §5). The report keeps a slot for a roomier aarch64 handheld (open question 2: Kristopher named none on 2026-12-21); its runs are added to the report, with the same metrics, when he names one, and do not hold up the section 11 decision.

**Conditions.** Panel-native resolution; the 500-game fixture on the device's SD card; warm runs after one unmeasured run; cold runs after a reboot. Nothing else started by the user. Each measurement 10 runs; report median and p95.

| # | Metric | Method | Target (port design §9) |
|---|---|---|---|
| M1 | Launcher RSS, steady state | smaps_rollup after the script's full scroll down and up, then 10 s idle | ≤ 300 MB |
| M2 | Cold start to interactive library | `JOEY64_T0` (supervisor start after reboot) to the first frame in which the grid holds focus and a scripted Down moves it | ≤ 3 s |
| M3 | Library scroll frame time p95 | the script holds Down for 10 s; per-frame wall time from `sendFrame` to swap return, and swap-to-swap interval | ≤ one panel interval, capped at 60 Hz (16.7 ms) |
| M4 | Launcher → stand-in game mode first frame | A press to the game mode's first swap | ≤ 2 s |
| M5 | Stand-in game mode → interactive launcher | B press to the launcher's first focused frame | ≤ 2 s |
| M6 | Idle presentation | frames swapped during 30 s with no input | 0 |
| M7 | Raster mode scroll | M3 with `JOEY64_RENDER=raster` | ≥ 15 fps |
| M8 | Round-trip memory | MemAvailable before, during and after 20 round trips; major faults; any OOM kill | no OOM, no growth trend |

The game-mode resident targets (≤ 250 MB JVM, ≤ 900 MB total with host, core and rewind ring) need the real host and are item 3's measurements; this item reports the stand-in game mode's JVM RSS as its floor.

**Report.** `docs/linux/measurements/01-shell-proof.md`, added by the implementation PR: per device and memory limit, each metric's median and p95, the tier and flags used, the RSS split (section 8), the render mode, the `ldd` inventory, and for every missed target the number, the tuning tried and the resulting experience (port design §9: "degraded and named beats excluded").

### 11. The §4.1 decision rule

The port design revisits the JVM shell only if it "cannot scale across a broad class of in-scope handhelds even after tier tuning" (§4.1, D12); a single small device in a degraded tier is not that trigger. This item makes the rule checkable:

- **The classes.** Until Kristopher names the roomier device, the classes are by memory: 2 GB (the ARC-D), 1 GB (the ARC-S, and the ARC-D held to 1 GB), and below 1 GB (the ARC-D held to 768 MB and 512 MB). The cgroup-limited runs supply the third point that port design §9's range asks for, and the below-1 GB class is the smallest. When the roomier device is named, its runs add a class at the top and the rule is applied again to all of them.
- A device class **fails** when, after constrained-tier tuning, any of these holds: M8 sees an OOM kill or swap thrash (sustained major faults over 100/s) in 2 of 10 round-trip runs; M2 median exceeds 3x its target (9 s); M3 p95 exceeds two panel intervals.
- **The JVM shell stands** if no measured class fails, or only the smallest one does. The report then states the ARC-S's tier and its numbers.
- **The question goes back to Kristopher** if the ARC-S fails or two classes fail: the report lays out the native-shell options the port design names (§5: a fully native shell, or a native game mode with the JVM only in the launcher) with the measured numbers, and items 3 to 10 wait for the answer (open question 1). This item does not decide it.

## Dependencies

- Item 0 (the plan) and PR 1 (`refactor/shared-architecture` at 73097018): the `jvm()` target, `JoeyTheme`, `ScreenLayout`, `Rail`, `PadKey`, and the Compose Multiplatform 1.8.2 pin with coroutines forced to 1.7.3 (`shared/build.gradle.kts:179-190`).
- thimsy-os linux-next (6355ac24) for the device images: SDL2 is built with KMSDRM and GLES only (`linux/package/thimsy-sdl2/thimsy-sdl2.mk:64-79`), Mesa Panfrost with GBM and EGL, no Vulkan on today's image (`linux/configs/fragments/gpu-panfrost.fragment:1-10`; `docs/linux/DECISIONS.md:80`, D11). Vulkan is planned for Joey64's games (Kristopher, 2026-12-21: item 11's renderer, item 15's T3 adds PanVK and SDL2's Vulkan); the launcher UI this proof measures draws with Skia on GLES on either image, so the proof is unchanged. D11 keeps libmali switchable until thimsy-os's A/B, so the proof records which driver ran.
- No dependency on items 2 to 15; items 3 to 10 depend on this item's report.

## Risks

- **Compose scene API.** `CanvasLayersComposeScene` is internal to Compose Multiplatform and may change between versions; the version is pinned with the Android BOM (`gradle/libs.versions.toml:5-9`, `:13`, `:23`), so an upgrade is a deliberate step with this module in its test set.
- **Skia GL interop on Panfrost.** The assembled-interface entry point may be missing from Skiko, or Skia may reject the GLES 3.0 context's extensions. Mitigation: the GLX shim fallback, then raster mode with its own target, named in the report.
- **AWT leaking in.** Compose desktop and Skiko carry AWT-facing classes. Mitigation: the module allowlist check, `java.awt.headless`, and excluding `kotlinx-coroutines-swing`; a `NoClassDefFoundError` in a run without `java.desktop` is a finding with its stack.
- **Fonts.** With no fontconfig fonts on the image, any text not given the bundled family may render as nothing; device check 3 looks for it.
- **Measurement noise.** SD card speed and thermal state change the numbers; runs are repeated, the card model is recorded, and CPU temperature is logged with each run.
- **Prototype vs real screen.** The grid prototype may scroll better or worse than the real `GamesGrid`; item 7 re-measures.

## Testing

### Host

All under `linuxApp/src/test/kotlin/com/joeysretro/joey64/linux/`, run by `./gradlew :linuxApp:test` on a development machine (x86_64 or aarch64 Linux):

- `shell/ShellMainDispatcherTest.kt`: tasks dispatched from other threads run on the shell thread in order; `wake` is called once per batch; `isDispatchNeeded` is false on the shell thread.
- `shell/FrameLoopTest.kt` (fake `Sdl`): no invalidation gives no frame; one invalidation gives one frame; an animation gives frames until it ends; a delayed task sets the wait timeout.
- `shell/ShellDisplayTest.kt`: density for 640x480, 480x640 with rotation 90, 720x720, 1280x720, 1920x1080, and the override; rotated logical size.
- `shell/KeyMappingTest.kt`: each SDL button and stick direction gives the `PadKey` code and Compose `Key` stated in section 2.
- `run/RunContractTest.kt`: `next.json` write/read round trip, atomic replace, unknown version rejected, exit-code mapping.
- `proof/ProofSceneTest.kt`: `ProofApp` composes in an `ImageComposeScene` at 640x480 and 1920x1080; the column count equals `ScreenLayout.of(...)`'s; scripted Down moves focus to the next row.
- `linuxApp/src/test/cpp/joey64_run_test.sh` (ctest): the supervisor picks the tier from a fake `/proc/meminfo`, refuses a second instance, maps exit codes 0, 10, 11 and a signal.
- `:linuxApp:runtimeModules`: fails on a module outside the allowlist.
- `:linuxApp:proofSmoke`: runs `bin/joey64` with `SDL_VIDEODRIVER=offscreen` (EGL on Mesa llvmpipe) in raster and GL mode for 120 scripted frames and checks that both runs exit 0 and drew a non-empty frame. This proves the loop and the GL path on desktop Mesa only; it proves nothing about Panfrost or KMS (port design §9).

### Device (RG ARC-D, RG ARC-S, and the roomier device once named)

1. `bin/joey64` from a terminal-free session (the firmware's launch path) shows the proof screen on the panel at native resolution, landscape, with the rail and the grid.
2. The log names the video driver (`kmsdrm`), the GL renderer and version, the render mode (GL), and the Skia interface path used.
3. All text is drawn in Rubik; no tile name is blank.
4. D-pad moves focus by one tile with the focus ring visible; holding Down scrolls to the last game; A on a tile starts the stand-in game mode and B returns to the library with focus on the same tile.
5. Idle 30 s: the frame counter in the log does not advance (M6).
6. With `JOEY64_ROTATION=90` (or a portrait-native panel), the UI is upright and fills the panel.
7. With `JOEY64_RENDER=raster`, the screen is identical and M7 is recorded.
8. A second `bin/joey64` while one runs exits with the "already running" message.
9. M1 to M8 recorded per section 10; on the ARC-D also under the 1 GB, 768 MB and 512 MB cgroup limits.
10. `ldd` inventory recorded; no `libGL.so.1`/`libX11` `DT_NEEDED` failure.
11. ARC-D/ARC-S only: the column count matches the Android build of Joey64 on the same device under thimsy-os's Android image (4 columns expected at 640x480).

## Acceptance criteria

- [ ] `:linuxApp` exists with the files of section 1 and builds with `./gradlew :linuxApp:proofDist`; `:app` and `:shared` builds are unchanged (no file outside `linuxApp/`, `settings.gradle.kts`, `.github/workflows/ci.yml` and `docs/` changes).
- [ ] The runtime module list passes the allowlist check, and the allowlist states the reason for every module.
- [ ] Host tests and `proofSmoke` pass.
- [ ] `.github/workflows/ci.yml` runs on the PR and passes.
- [ ] Device checks 1 to 11 pass on the ARC-D and ARC-S. Checks 1 to 10 on the roomier device are added when Kristopher names it, and are not needed for this PR to merge.
- [ ] `docs/linux/measurements/01-shell-proof.md` reports M1 to M8 for every device and memory limit, with the RSS split and the tuning tried for each missed target.
- [ ] The report applies section 11's rule to the ARC-S, the ARC-D and the cgroup-limited classes, says which outcome holds, and keeps an empty slot for the roomier device.
- [ ] `linuxApp/README.md` records the Skia interface path, the KeyEvent finding, and the cross-build sysroot.

## Success criteria

- The shared Compose UI runs on an aarch64 KMS handheld with no compositor, smoothly enough to judge, from the same `:shared` code Android ships.
- Kristopher's choice of the shared Compose UI (open question 1) is confirmed, or reopened, by measured numbers on the actual 1 GB and 2 GB devices, not estimates.
- Items 3 to 10 start from a shell whose threading, presentation and JVM configuration are already settled.

## Open questions

1. **JVM shell or native shell on 1 GB** (plan question 1). Decided by Kristopher on 2026-12-21: (a), the JVM shell as decided (D3, D12), running the shared Compose UI on every Linux device including the 1 GB ARC-S. This item's measurements still run first, and section 11's rule is the only thing that brings the question back to him: if the ARC-S fails or two classes fail, the report gives him the numbers and the native options the port design names (§5). The options not taken were (b), a native shell like thimsy-os's SeedlessDS frontend, and (c), a JVM launcher with a native game mode.
2. **The measurement devices** (port design §10.2: "Which handhelds form the §9 measurement range"). Decided by Kristopher on 2026-12-21: (a), the ARC-S and ARC-D plus one roomier aarch64 handheld he names (for example an RK3588 or Snapdragon device), plus cgroup-limited runs on the ARC-D, because without a roomy point the curve has no top. He has not named the third device yet, so the proof runs on the two ARC models and the cgroup limits, the cgroup-limited runs supply section 11's third point, and the roomier device's runs are added to the report when he names it (section 10). The option not taken was (b), the two ARC models and the cgroup runs only, with no roomy point ever.
3. **Logical UI size on Linux panels.** Decided by Kristopher on 2026-12-21: (a), `density = max(1.0, shortSidePx / 480)`, so 640x480 is 640x480 dp and 16:9 panels are about 853x480 dp, the densities Android's own 4:3 handhelds run at (640x480 at 1x, 1280x960 at 2x, `ScreenLayoutTest.kt:31`), because physical sizes are often missing or wrong on handheld panels and device check 11 compares with Android on the same device. The options not taken were (b), density from the panel's physical size (DRM connector millimetres) bucketed as Android does, and (c), always 1.0.
