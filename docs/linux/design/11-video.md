# Video on Linux: renderer, picture settings, shaders, texture packs

> Design only. Item 11 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

## Problem

Settings › Video on Android is driven by four things the Linux build does not have yet: a GPU probe and the rules that turn it into a renderer, the Android display APIs (modes, orientation, frame-rate votes), two background processes (`:texconv`, `:warm`/`:warm2`), and Android-only file access around the shader, overlay and texture-pack folders. Evidence on `refactor/shared-architecture` at 7309701:

- **Renderer and driver.** `MainActivity.setupGpu` (`app/src/main/java/com/joeysretro/joey64/MainActivity.kt:733`) probes Vulkan (`NativeBridge.probeVulkan`, `cpp/vk_context.cpp:138`), builds the driver chain (`GpuRules.chain`, `shared/.../GpuRules.kt:168`), runs the driver trial and the speed check, then asks `GpuRules.autoRenderer` (`GpuRules.kt:275`) for parallel-RDP or GLideN64 and `GpuRules.gameRenderer` (`:381`) for a per-game override. A Settings pick of parallel-RDP is honoured only where the probe says it can run (`MainActivity.kt:968`). What Auto picked is written to the `device` prefs for Settings' "Auto · ..." label (`MainActivity.kt:952`, `:265`), because the launcher does not open Vulkan. The GPU switches come from `GpuRules.settings` (`GpuRules.kt:476`), called with the Android board name (`ro.board.platform`) and the screen's rate (`MainActivity.kt:270`). The Vulkan probe's parser lives inside `MainActivity` (`VkGpu`, `canParallel` at `:719`) and again in `PipelineWarmup.kt` (`Probe`).
- **Drivers.** Bundled and user-added drivers, the trial, the speed check (`GpuSpeed`, `GpuOrder`), `UserDrivers.kt` and `DriverMirror.kt` load `.so` files through libadrenotools. D6 removes all of it on Linux. The stored value is `VideoKey.Driver` (`video/VideoSettings.kt:66`) in `files/video/all.json` and `games/<save name>.json`; `VideoChoices.REMOVED_DRIVERS` (`:173`) shows the values already in the wild.
- **GLES path.** `EglContext::init` asks for an ES3 config and the newest ES 3.x context, "GLideN64 needs them for N64 coverage emulation" (`cpp/egl_context.cpp:20`, `:27-33`), and records `GL_RENDERER` for reports (`:40-45`). The host tells the core it prefers `RETRO_HW_CONTEXT_OPENGLES3` (`cpp/libretro_host.cpp:870`). The Android core is built with `GLES3=1` (`CLAUDE.md:24`). The host's GLES passes are `#version 310 es` (`cpp/shaders/post_gl.frag:1`, `look_gl.frag:1`), so they need ES 3.1.
- **RK3566.** On Android the RG353P class gets parallel-RDP: "Little-core Malis (RK3566 ...) ... measured level (RG353P capped 1x, 10 games, geomean 0.996 ...)" (`GpuRules.kt:285-290`), on Arm's own Vulkan driver, the first of the Mali chain (`CLAUDE.md:34`). Today's thimsy-os image ships Panfrost without Vulkan on these chips (thimsy-os D11, `docs/linux/DECISIONS.md:78-83`: "Vulkan stays off on RK3566 and H700"; `linux/configs/fragments/gpu-panfrost.fragment:1`, "GLES, no Vulkan on Bifrost", and `:10`, `# BR2_PACKAGE_MESA3D_VULKAN_DRIVER_PANFROST is not set`), and its SDL2 is built without Vulkan (`linux/package/thimsy-sdl2/thimsy-sdl2.mk:64-79`). Kristopher decided on 2026-12-21 to plan for Vulkan there (open question 1): the target on the ARC is parallel-RDP through Mesa's PanVK, as on Android's RG353P, once thimsy-os turns Vulkan on for RK3566 (item 15 designs that change, its T3). Linux has no Arm driver on Panfrost's kernel driver, so PanVK is the only Vulkan driver the ARC can have. Until then, and on any image or driver the probe finds unusable, the ARC runs GLideN64.
- **librashader.** The host dlopens `liblibrashader_capi.so` (`cpp/libra.cpp:39`), uses its Vulkan runtime on parallel-RDP and its GL runtime on GLideN64 with "GLSL ES 300/310/320 on GLES 3.x" (`libra.cpp:346`). The library is built for `aarch64-linux-android` with `--features runtime-vulkan,runtime-opengl` (`devtools/build-librashader.sh:33`). Android already runs presets on GLideN64 at 60 fps (`CLAUDE.md:84`, Thor 2026-11-08), which narrows the port design's worry ("its GL runtime wants desktop OpenGL 3.3+", `docs/linux-port-design.md` §3.2) to Panfrost specifically. Settings previews draw presets on an offscreen pbuffer from `eglGetDisplay(EGL_DEFAULT_DISPLAY)` (`libra.cpp:462-471`).
- **Previews.** `LookPreview` is plain Kotlin (`video/LookPreview.kt:10-15`, no Android import); the stock preview pictures are added to the debug and release builds only (`app/build.gradle.kts:176-179`, `app/src/previews/assets/previews/*.png`).
- **Texture packs.** `TexConvertService` is a foreground service in its own process "so ... a crash in it never takes a game down" (`video/TexConvertService.kt:76-83`; manifest `android:process=":texconv"`, `AndroidManifest.xml:133-134`). It writes `status.json` for the screens (`TexturePacks.kt:662`), waits while a game is played by reading the game's `playing` file and `/proc/<pid>` (`TexConvertService.kt:556-591`), holds a wake lock (`:593`) and posts result notifications (`:214-217`). The core does the build through `TexBuild` (`video/TexBuild.kt:9-12`; `cpp/texpack_build.cpp:32`, `:102`), which needs joey64-core's `joey64_texpack_build`. Packs play only on parallel-RDP: `if (parallel) setUpTexPack(...)` (`MainActivity.kt:3108`), through the core's `N64_RDP_TEXPACK` (`:1605`).
- **Pipeline warm-up.** `PipelineWarmupService` runs in `:warm` and `:warm2` (`AndroidManifest.xml:139-146`), probes Vulkan, skips GLideN64 (`PipelineWarmup.kt:463`, `:468`), and calls `NativeBridge.warmPipelines` (`:535`), which needs joey64-core's `joey64_rdp_warmup` (`libretro_host.cpp:3391`).
- **Screen.** `ScreenRefresh.update` reads `Display.supportedModes` into `VideoKey.highRefresh`, `refreshHz`, `refreshRate` and `bfiModes` (`video/ScreenRefresh.kt:14-29`); `MainActivity.topRefreshMode` asks for the fastest whole-multiple-of-60 Hz mode (`MainActivity.kt:1729-1743`, applied at `:1779-1781`) and votes the game's rate with `Surface.setFrameRate` (`:4497-4507`). `ScreenTurn` maps Which way to `ActivityInfo` constants (`video/ScreenTurn.kt:16-20`). Black frame insertion needs a 120 Hz class mode (`VideoSettings.kt:112`).
- **Files.** `Slang.kt`, `RaOverlay.kt`, `TexturePacks.kt`, `TexArchives.kt` and `StoreFiles.kt` in `app/.../video/` take folders through SAF (`DocumentsContract`, `Uri`); `PictureImages.kt` uses `android.graphics`.

Nothing in `:linuxApp` probes a GPU, picks a renderer, lists display modes or runs a helper process.

## Goal

On a Linux handheld, Settings › Video shows every row that does something on that device and no row that does not; Auto picks a renderer from the GPU's features with no driver chain (D6), which on the ARC is parallel-RDP on PanVK once thimsy-os ships it and GLideN64 before then; every picture setting (resolution, look, colour, sharpening, Picture pass, sides, overlays, crop, trim, zoom, integer scaling, rotation, black frames, pacing) gives the same picture as on Android; RetroArch presets, texture packs and pipeline warm-up work wherever the renderer and core can do them; and `files/video/` and the data folder's `textures/` stay byte-compatible with Android (D7).

## Shared core and platform layers

Video is mostly shared already: `GpuRules`, `VideoSettings`, `Picture`, `Slang` and `RaOverlay` are in `:shared` from PR 1, and the host's picture code (`display_opts.h`, `vk_post.cpp`, `vk_look.cpp`, the GLES passes, `libra.cpp`) is portable C++. This item keeps it that way: every rule (renderer choice, GPU switches, which rows show, refresh choice, rotation, the texture-pack and warm-up runners, the stores) is written once in `shared/src/jvmCommonMain` or the portable host, and each platform supplies only the probes, the display API, the helper process's lifetime and the notifications it cannot share.

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| Renderer rules | `jvmCommonMain` `GpuRules` with its nested `Linux` object; `gameRenderer`, `family`, `settings` shared | driver chain, trial, speed check (`GpuOrder`, `GpuSpeed`, `GpuTrial`) | none | D6: drivers and the trial exist only on Android |
| Vulkan probe | `jvmCommonMain` `video/VkProbe.kt` (one parser); native `VkContext::probe` | calls `VkProbe` from `MainActivity` and `PipelineWarmup` | `LinuxGpu` calls `VkProbe` | nothing platform-specific: both use the same parser and the same native probe |
| GL probe | native `probeGl` in the portable host | not called | `LinuxGpu` calls it when there is no Vulkan device | only Linux devices can lack Vulkan 1.1 in a way that needs the GL renderer string; the surfaceless display is Mesa's |
| Row flags | `jvmCommonMain` `video/VideoCaps.kt`, including `VideoCaps.of(...)` that computes every flag from probe strings, `slang_gl` and `CoreFeatures` | sets the Android constants | `LinuxVideoCaps` gathers the probe strings and calls `VideoCaps.of` | gathering the inputs (probes in game mode or the launcher) is per process model |
| `VideoKey.Driver` preservation | `jvmCommonMain` `VideoKey.PLATFORM_OWNED`, `VideoStore` | writes `driver` | never writes `driver` | D7: per-platform value |
| Picture settings Kotlin | `jvmCommonMain` `GameCrop`, `GameTrim`, `LookPreview`, `ResNote`, `PictureImages` (item 4's image codec) | none | none | nothing platform-specific |
| librashader | portable `libra.cpp` (chains, presets, preview draw into an FBO) | `prevMakeCurrent`'s pbuffer display; library by bare name | surfaceless display; library by full path; `devtools/build-librashader-linux.sh` | EGL display kinds and library locations differ per OS |
| Texture packs | `jvmCommonMain` stores (`TexturePacks`, `TexArchives`, `KeptPack`, `PackMetadata`, `TexFail`, `StoreFiles`) and `video/TexConvertRunner.kt` | `TexConvertService` as a `TexConvHost` (foreground service, notifications, wake lock) | `TexConvMain` as a `TexConvHost` (`--texconv`, lock and stop files, results file) | Android services and notifications vs a Linux helper process |
| Pipeline warm-up | `jvmCommonMain` pure parts of `PipelineWarmup` and `video/WarmRunner.kt` | `PipelineWarmupService` in `:warm`/`:warm2` | `WarmMain` (`--warm`) | process model and OS build stamp |
| Core extensions | `jvmCommonMain` `CoreFeatures.kt` (ELF reader, cache) | `TexBuild.supported` may read the cache | reads it | nothing platform-specific |
| Screen modes and refresh | `jvmCommonMain` `video/ScreenModes.kt` | `Display.supportedModes`, `Surface.setFrameRate` | item 3's display seam | display APIs are OS-specific |
| Which way | `jvmCommonMain` `ScreenTurn` returning `Turn` | maps to `ActivityInfo` | maps to item 3's rotation | orientation is applied by the OS on Android, by the post pass on Linux |

Shared-core share: an estimate from section 14's file list. Shared: 6 new files (`VkProbe`, `VideoCaps`, `ScreenModes`, `TexConvertRunner`, `WarmRunner`, `CoreFeatures`) and 14 moved ones, plus the `GpuRules`, `ScreenTurn` and `ScreenRefresh` changes and the host changes, roughly 3,000 lines; Android layer: `TexConvertService` and `PipelineWarmupService` slimmed to hosts, a few hundred lines; Linux layer: `LinuxGpu`, `TexConvMain`, `WarmMain`, `LinuxVideoCaps` and the librashader build script, roughly 500 lines. Roughly 80% shared.

## Scope

- `GpuRules`' Linux profile and the shared Vulkan probe parser.
- The GL probe and the GPU family on a device without Vulkan.
- The ARC on parallel-RDP through PanVK (resolution caps, memory, warm-up, presets and packs there), with GLideN64 as Auto's fallback wherever the probe finds no usable Vulkan.
- Which Video rows a Linux device shows (the capability flags item 8's table reads).
- Per-platform `VideoKey.Driver` preservation.
- Display modes, refresh choice, frame-rate vote, BFI availability, pacing Auto, Which way.
- librashader for aarch64 Linux, the GL runtime on Panfrost, offscreen previews, stock preview pictures.
- Texture packs: stores in shared code, the conversion helper process, its progress and results in the launcher.
- Pipeline warm-up helper on Vulkan devices.
- Reading which joey64-core extensions the bundled core has.
- The Android side of the moves above, with its device check list.

## Not in scope

- SDL2 Vulkan and EGL surfaces on KMS, the post-pass rotation itself, the overlay texture, presentation timing (`PaceDeadline`'s Linux counterpart), suspend: item 3.
- Building the host and its JNI loading on Linux, the platform macro, `vulkan`/`EGL` library names: item 2.
- The Video tab, Picture, Slang, overlay and texture-pack popups as composables, and the table of hidden rows: item 8 (this item supplies the flags and the stores they call).
- Folder picking (item 6's browser), the picked-folder seam, app dirs, image codec, bundled assets, build info: item 4.
- In-game Picture panel and texture-pack panel drawing: item 10. Game-start wiring of the settings to native: item 9.
- Stats overlay fields (GPU name, driver): item 10. Thermal and GPU clock: item 13.
- Bundling the core (joey64-core, plan open question 4; the stock core only as the fallback build) and librashader in the tarball, the capability probe and tiers: item 14. Turning on PanVK, the Vulkan loader and SDL2's Vulkan support in thimsy-os's image, and the D11 amendment: item 15 (its T3).
- `GpuSwitches`' fetch of `drivers/switches.json`: item 12 (this item applies the kept copy).

## Proposed design

### 1. GpuRules' Linux profile

`GpuRules` stays one object in `jvmCommonMain`. Android's functions are untouched. A nested object holds what Linux calls:

```kotlin
object GpuRules {
    object Linux {
        /** Auto's renderer on Linux: features only, no driver chain, no trial (D6). */
        fun renderer(vk: VkProbe?, vkSurface: Boolean, f: Family): Pick<String> = when {
            vk == null -> Pick("gliden64", "no Vulkan driver: GLideN64")
            !vkSurface -> Pick("gliden64", "Vulkan can't show on this display: GLideN64")
            !vk.vulkan11 -> Pick("gliden64", "no Vulkan 1.1: GLideN64")
            !vk.canParallel -> Pick("gliden64", "no Vulkan 1.1 features: GLideN64")
            else -> Pick("parallel", "system Vulkan driver ${vk.name}: parallel-RDP")
        }
        /** The switches table with no Android board name (its leads were measured against SurfaceFlinger). */
        fun settings(f: Family, cpuinfo: String?, refreshHz: Float, upscale: Int): List<Setting> =
            GpuRules.settings(f, littleCoresOnly(cpuinfo), platform = null, refreshHz = refreshHz,
                              upscale = upscale, equalCores = equalCores(cpuinfo))
    }
}
```

- `vkSurface` is item 3's answer to "can a Vulkan swapchain be shown on this display" (SDL2 KMSDRM needs an ICD with `VK_KHR_display`, port design §7.7).
- Then, as on Android, `gameRenderer(md5)` (`GpuRules.kt:381`) turns a parallel-RDP pick into GLideN64 for the games in its list, and a Settings pick wins: `gliden64` always; `parallel` only when `renderer` would have been able to start it (the same test as `MainActivity.kt:968`), else GLideN64 with the same log line. A synced card whose settings say parallel-RDP therefore plays GLideN64 on an ARC image without Vulkan, as an Android device without Vulkan 1.1 does.
- **The ARC.** On an image with item 15's T3, PanVK reports the Mali-G52 and Auto picks parallel-RDP when it has Vulkan 1.1, `canParallel` and `vkSurface`, as Android's `autoRenderer` gives every stock Mali parallel-RDP (`GpuRules.kt:290-291`). On today's image, or where PanVK does not load on Bifrost (thimsy-os found that it refuses there, `docs/linux/overlay.md:269`; that Mesa wants an opt-in for chips it calls non-conformant is inferred) or fails `canParallel`, the first rows above give GLideN64. So nothing breaks before thimsy-os lands T3, and no Linux code names the ARC.
- **Measured rules in place of the trial.** Linux has no trial to step down from a driver that draws badly (D6), so device checks 11 and 12 decide per game and per device: a game PanVK draws wrong or too slowly against GLideN64 goes into `gameRenderer` with its gamedb entry, as Android lists games today (`GpuRules.kt:381`); if PanVK on Bifrost turns out wrong for most games, one row in `Linux.renderer`, keyed on the probe's family and driver fields, sends Mali Bifrost on Mesa to GLideN64 until a Mesa release fixes it. Either change lands with its numbers, as Android's rules do.
- Not called on Linux: `chain`, `autoDriver`, `carryOver`, `speedSkip`, `tested`, `gameDriver`, `failedPicks`, `beforeDriver`, `GpuOrder`, `GpuSpeed`, the trial (`GpuTrial`).
- The renderer, Auto's pick and the rule go to the same `device` prefs keys (`renderer`, `auto_renderer`), so Settings' "Auto · GLideN64" and About read as on Android. `driver`, `driver_first`, `speed_note`, `driver_failed` are never written on Linux.
- `platform = null` drops the `PACE_LEAD_US` and `FAST_PACE_OFF` rows (`GpuRules.kt:450-459`); every other switch applies by family as on Android. Item 3 owns pacing on KMS and may add Linux rows to the table from its own measurements.
- `GpuSwitches.apply(..., cached, family)` runs on the result as on Android (`MainActivity.kt:270-272`), so joey64-data's per-family switches reach Linux too.

### 2. Probes and the GPU family

- **Vulkan.** `VkProbe` (new, `shared/src/jvmCommonMain/.../video/VkProbe.kt`) is `MainActivity.VkGpu` plus `parseGpu` and `PipelineWarmup.Probe` plus `parse`, moved and merged: `vendor|major.minor|storage|rangeMB|name|driver` in, `vulkan11`, `canParallel`, `adreno`, `mali` out. Android's two copies call it; behaviour is unchanged (host test pins every string format the probe has written).
- On Linux the host's `VkContext::probe` (`cpp/vk_context.cpp:138`, item 2 builds it) opens the system loader. It skips physical devices of type `VK_PHYSICAL_DEVICE_TYPE_CPU` (lavapipe) on both platforms, with no platform macro: a CPU Vulkan cannot run parallel-RDP at speed anywhere, and Android handhelds have none (inferred; the Android emulator's SwiftShader is one, and there too it now reads as "no Vulkan"). This changes the design from a Linux-guarded skip to one shared probe. A CPU-only Vulkan reads as "no Vulkan". The string format is unchanged.
- **GL.** New JNI `NativeBridge.probeGl(): String` returns `renderer|version|extensions` from a throwaway surfaceless context (`eglGetPlatformDisplay(EGL_PLATFORM_SURFACELESS_MESA, ...)`, ES 3.2 then 3.1 then 3.0 as `egl_context.cpp:29-33` asks). Called in game mode before the core loads, and only when there is no Vulkan device. On Android it is not called.
- **Family.** `GpuRules.family(vendorId, name, kgsl)` already matches by name (`GpuRules.kt:45-62`): `family(0, "Mali-G52 (Panfrost)", null)` is `MALI 52`. Linux passes the Vulkan name when there is a device, else `GL_RENDERER`. So the Mali rows of `settings` (early acquire, single-threaded commands, compile thread, jump cache off), on a little-core CPU Preparing graphics (`N64_RDP_PREPARE`, `GpuRules.kt:486`), and the joey64-data switch key `mali-g52` apply on an ARC as on an RG353P. With PanVK the parallel-RDP rows take effect; on GLideN64 they are read and do nothing, as on Android.
- `ResNote.remember` gets the family key the same way.

### 3. GLideN64 on Panfrost (the fallback path)

GLideN64 is the ARC's renderer on an image without Vulkan and wherever section 1's rules send a game or the device there. It stays fully supported and tested (device checks 1 to 10).

- The core must be a GLES3 build: item 14 bundles joey64-core (plan open question 4) built with `GLES3=1` (the flag the Android build and thimsy-os's RetroArch core both use: `CLAUDE.md:24`; thimsy-os `linux/package/libretro-mupen64plus-next/libretro-mupen64plus-next.mk:20`), with parallel-RDP compiled in for Vulkan devices. The GLideN64 Linux runs is therefore joey64-core's, as on Android; the stock-core fallback build uses the same flags.
- The host's context code is unchanged; item 3 gives it a GBM window surface. Panfrost on Bifrost exposes ES 3.1 (inferred from Mesa's feature list; device check 1 reads it), which is what the host's `310 es` passes need. On a driver that only reaches ES 3.0, the context is made, GLideN64 runs, and the colour, sharpening and Picture passes fail to compile: Linux then logs it once and the capability flag `glPasses` (section 4) hides Colour, Sharpening, Shader, Sides and Overlay rather than show rows that do nothing.
- GLideN64's coverage path wants framebuffer fetch or dual-source blending (`egl_context.cpp:27-28`). Whether Panfrost lists `GL_EXT_shader_framebuffer_fetch` is read from `probeGl`'s extensions and logged; nothing changes if it is missing (GLideN64 has its own fallback), but the line tells a report why edges differ.

### 4. Which rows a Linux device shows

New `VideoCaps` (`shared/.../video/VideoCaps.kt`), set once per process by the shell and read by item 8's row table and by the game session:

| Flag | Android | Linux | Rows it controls (item 8 hides when false) |
|---|---|---|---|
| `driverRows` | true (Play builds already hide Add a driver, `UserDrivers.allowed`) | false (D6) | GPU driver, Add a driver, the driver confirm and user-driver cards; trial cards, speed-check pop-ups, GpuNote (item 10) |
| `vulkanRenderer` | true | `VkProbe` says Vulkan 1.1 + `canParallel` and item 3 says `vkSurface` | Renderer; the parallel-RDP-only rows: Supersampling, Native texture LOD, Native tex rect, the N64 video filters popup (VI AA, VI bilinear, dither, divot, gamma dither), Deinterlace |
| `glPasses` | true | `probeGl` version ≥ 3.1 or Vulkan | Colour, Sharpening, Shader, Sides, Overlay |
| `slangPresets` | librashader loads | librashader loads, and (GLideN64-only device) its GL runtime passed the check of section 7 | Shader › Your own RetroArch preset |
| `texturePacks` | true | `vulkanRenderer` and `CoreFeatures.texpacks` | Texture packs (Settings and in game) |
| `bfiScreen` | `VideoKey.bfiModes` | the same, from KMS modes | Black frame insertion stays shown and greyed "Needs a 120 Hz screen" as on Android |

The flag rules live in shared `VideoCaps.of(vk, vkSurface, gl, slangGl, core)`, so `LinuxVideoCaps` only gathers those inputs and no rule is written in `:linuxApp`. The Linux shell computes the GPU flags in game mode and writes them to the `device` prefs (`caps_vulkan`, `caps_gl31`), as Android already does for `auto_renderer`, so the launcher (which opens no GPU API besides Skia's) reads them. Before the first game, the launcher runs `probeGl`/`probeVulkan` once in its own process (both are throwaway contexts) and writes the same keys.

### 5. Per-platform values in `files/video/`

- `VideoKey.Driver` is a per-platform value (D7). A new `VideoKey.PLATFORM_OWNED = setOf(Driver)` is used by item 8's Reset and Copy to game on Linux: those keep a `driver` entry they did not set. Linux never writes `driver`; `VideoStore.saveAll`/`saveGame` already write back what they read (`VideoSettings.toJson`, `:317`), so Android's value (including `user:<key>` and the legacy ids `canonical` maps) survives a Linux edit of the same file.
- The data folder's `drivers/` (DriverMirror's copies) is left alone on Linux.

### 6. Picture settings

All host code (`display_opts.h`, `vk_post.cpp`, `vk_look.cpp`, `post_gl.frag`, `look_gl.frag`, crop and zoom in both renderers) is portable C++ and is built by item 2; item 3 gives it surfaces. The Kotlin side moves to `jvmCommonMain` so both platforms use one copy: `GameCrop`, `GameTrim` (Context only for paths), `LookPreview` (pure), `ResNote`, `PictureImages` (through item 4's image codec seam instead of `android.graphics`). `VideoApply.of` (`VideoSettings.kt:339`) already gives the core options and pacing env for both renderers. Settings previews draw with `LookPreview` on the CPU on both platforms.

### 7. librashader

- **Build.** New `devtools/build-librashader-linux.sh`: the same v0.12.1 checkout and `--locked -p librashader-capi --no-default-features --features runtime-vulkan,runtime-opengl`, target `aarch64-unknown-linux-gnu`, with the same `--remap-path-prefix` set. Output `liblibrashader_capi.so` (glibc, no `libc++_shared.so`); `devtools/librashader-notice.py` regenerates the licence file for that build. Item 14 puts it in the tarball's library folder.
- **Loading.** `libra.cpp:39` dlopens by bare name. The shared loader takes the name to open from item 2's init: Android passes today's bare name, Linux the full path in the library folder, so `LD_LIBRARY_PATH` is not needed and the loading code is one copy.
- **GL runtime on Panfrost.** The runtime is created with `glsl_version = 0` (from the context). On first use per device the host compiles a two-pass stock preset into a 64x64 target and records `ok` or librashader's error in the `device` prefs (`slang_gl`); `VideoCaps.slangPresets` reads it. If it fails on a device that cannot run parallel-RDP, the Your own RetroArch preset choice is hidden; on a device with Vulkan it stays and its line says "Needs parallel-RDP here" (new string, English until translated). See Open question 2.
- **Previews.** `Libra::preview` makes its offscreen context with `eglGetPlatformDisplay(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, ...)` on Linux (Mesa's GBM platform has no pbuffer configs; inferred, checked by host test on Mesa llvmpipe and device check 7). The preview already draws into its own FBO on Android (`outFbo`, `libra.cpp:526`), with a 1x1 pbuffer only to make the context current (`:471`), so the whole draw stays shared and only `prevMakeCurrent` (`:458-480`) differs: Android keeps the default display and pbuffer, Linux makes the context current with no surface (`EGL_KHR_surfaceless_context`). That one function goes to a small per-platform file chosen by CMake (`libra_egl_android.cpp`, `libra_egl_linux.cpp`). This changes the design from a separate Linux render path to a shared draw with a per-platform context.
- **Stock pictures.** `:linuxApp` adds `app/src/previews/assets/previews` to its bundled assets (item 4's seam), as the GitHub builds do; build info's `play` is false on Linux.

### 8. Texture packs and the conversion helper

- **Shared stores.** `TexPackStore` (`TexturePacks.kt`), `TexArchives`, `KeptPack`, `PackMetadata`, `TexFail`, `StoreFiles` move to `jvmCommonMain`. Folder and file references in `files/video/texpacks/folders.json` go through item 4's picked-folder seam (a tree URI on Android, a path on Linux; per platform, D7). Archives open as `FileChannel` on Linux instead of the document's descriptor. `/proc/self/fd` links are not needed on Linux: the pack path is given to the core as is.
- **Runner.** The loop in `TexConvertService.runAll` and its steps (`convert`, `make`, `convertHtc`, `takeOut`, `copyIn`, `repack`, `hold`, `publish`) become `TexConvertRunner` (`shared/.../video/TexConvertRunner.kt`) over:

```kotlin
interface TexConvHost {
    fun corePath(): String
    fun running(status: TexConvStatus)            // Android: the ongoing notification
    fun results(ready: List<TexJob>, room: Map<String, Pair<Long, Long>>)  // Android: result notifications
    fun keepAwake(on: Boolean)                    // Android: partial wake lock; Linux: item 13's seam
    fun gameRunning(): String?                    // the playing file and its pid, as TexConvertService.playing()
    fun stopAsked(): Boolean                      // Linux: the stop file; Android: false
    fun build(dir: String, rom: String, l: TexBuild.Listener): Int   // and htc(), repack()
}
```

  `TexConvertService` becomes a thin Android host; its notification text, time-out and wake lock are unchanged. `status.json` (`TexConvStatus.toJson`) keeps its format.
- **Linux process.** `joey64 --texconv` (item 14's launcher script, mode flag handled in `:linuxApp/.../video/TexConvMain.kt`): a JVM with a small heap (`-Xmx96m`, no Compose or Skia classes), one instance by `flock` on `files/video/texpacks/texconv.lock`. The launcher starts it where Android calls `TexConvert.kick` (Joey64 opens, a folder is added, the Video tab opens). It loads the host library only to call `TexBuild`.
- **Never beside a game.** Before item 3 re-execs into game mode, the launcher writes `files/video/texpacks/stop` and waits up to 2 s for the lock to free, then `SIGKILL`s the helper (a `.hts` cut short is made again next run, as after Android's time-out; the PNG copy resumes where it stopped). The helper also checks `stop` and the playing file each second inside `hold`; the core's build calls the listener per texture, so a build stops within one texture. Android's helper waits beside the game; Linux's exits instead, on every tier, because game mode is a fresh process and the launcher starts the helper again when it comes back. So on the low-memory devices (the ARC-S) no helper memory is held during play, and one rule covers every Linux device: the helper exists only while the launcher does.
- **Progress and results.** The Video tab and the texture-pack lines already read `status.json` (`TexConvStatus.read`). Linux has no notification shade, so `results()` writes `files/video/texpacks/results.json` (`[{id, kind: ready|room, need, free}]`), and the launcher shows each once as an in-app pop-up through item 6's popup host, with the notification's strings (`texpack_model_note_ready`, `_room`, ...), then deletes the entry.
- **Which core.** `CoreFeatures` (section 10) gates it: without `joey64_texpack_build` the helper never starts and `VideoCaps.texturePacks` is false. joey64-core (plan open question 4) exports it (`cpp/texpack_build.cpp:23` names the call), so on a Vulkan device Linux builds packs as Android does. On the stock-core fallback build and on GLideN64-only devices, texture packs are unavailable; see Open question 3.

### 9. Pipeline warm-up

`PipelineWarmup`'s pure parts (`key`, `doneLine`, `readFamily`, `writeWhole`, progress parsing) move to `jvmCommonMain`; `PipelineWarmupService.warm` becomes `WarmRunner` with a host for the install id, the OS build stamp (Linux: kernel release plus the Mesa version from `probeVulkan`'s driver field, replacing `Build.FINGERPRINT`), and `setenv`. Linux runs it as `joey64 --warm` and `--warm2` under the same rules: only when `VideoCaps.vulkanRenderer` and `CoreFeatures.warmup`, never with GLideN64 picked, never beside a game (the same stop file and kill as section 8), one at a time. No driver is loaded (Linux has only the system driver), so `--warm2`'s second-driver case never applies and `--warm2` exits at once ("no rule game needs another driver"). On an ARC `--warm` runs only on an image with PanVK (item 15's T3) and a core that has `joey64_rdp_warmup`; on the ARC-S it is a second JVM beside the launcher under the same rule as section 8's helper (one at a time, never beside a game, item 1's constrained tier decides whether it may run at all).

### 10. Which joey64-core extensions the core has

`CoreFeatures` (`shared/.../CoreFeatures.kt`) reads the bundled core's ELF `.dynsym` names without loading it (a small JVM ELF64 reader, little-endian aarch64 only) and keeps the answer for the process, by the file's size and time (an md5 of the core on every page change cost the menus 0.5 s each on an RK3566). Flags: `texpacks` (`joey64_texpack_build`), `warmup` (`joey64_rdp_warmup`), `netplay` (`joey64_netplay_abort` and `joey64_netplay_rb_window`, used by item 12). Android keeps `TexBuild.supported` but may read the same cache. If item 8 or item 9 lands a core-capability reader first, this item uses it instead: one reader only. The bundled core is joey64-core (plan open question 4), whose build has all three, so on Linux every flag is expected true as on Android; the reader is what keeps the stock-core fallback build (item 14) safe, since there each missing symbol hides its rows instead of offering a feature the core ignores.

### 11. Display modes, refresh, BFI, pacing Auto

- Shared `ScreenModes` (`shared/.../video/ScreenModes.kt`): `data class Mode(val w: Int, val h: Int, val hz: Float)`; `gameRate` (from `ScreenRefresh.kt:33-34`), `topMode(modes, current, devHz)` (from `MainActivity.topRefreshMode`, `:1729-1743`: same size, whole multiple of 60 Hz, fastest; `N64_REFRESH` dev env picks the nearest), and `update(modes, current)` setting `VideoKey.highRefresh`, `refreshHz`, `refreshRate`, `bfiModes`. Android's `ScreenRefresh` and `topRefreshMode` call them.
- Linux reads modes from item 3's display seam (SDL2 KMSDRM `SDL_GetDisplayMode` list at the panel's size) at launcher start and game start, then in game mode asks item 3 to set `topMode` when it differs from the current mode. A panel with one mode (the ARC's 640x480) gets no change. No mode is chosen by the game's own rate: a 50 Hz PAL game on a 60 Hz panel paces as it does on Android (host pacing, `N64_PACE60_NEAR`).
- `Surface.setFrameRate` has no equivalent: on KMS the game owns the display and nothing lowers its rate, so Linux casts no vote.
- With `refreshHz` and `highRefresh` set from KMS, Frame pacing Auto and its "on this N Hz screen" line, and the BFI row's greyed state, behave as on Android. BFI itself is the Vulkan path's (`vk_context.cpp:423`, `:626`; `egl_context.cpp` has none), so on GLideN64 it does nothing on Android and on Linux alike.

### 12. Which way

`ScreenTurn` splits: shared `ScreenTurn` returns `Turn { LANDSCAPE, PORTRAIT, FREE, UNSPECIFIED }` with today's rules (`ScreenTurn.kt:26-34`); Android maps it to `ActivityInfo` as now. Linux maps it to a rotation of the logical screen against the panel's landscape orientation: `LANDSCAPE`, `FREE` and `UNSPECIFIED` are 0 (no orientation sensor is read; `FREE` follows the device on Android, here it stays as held), `PORTRAIT` is a quarter turn in the direction Android's `SENSOR_PORTRAIT` gives with the device lying flat on a landscape-native Android handheld, read on one Android device before implementing and pinned as a constant with that device named beside it (open question 4, decided). The library's rotation is item 1/3's shell rotation in launcher mode; the game's is item 3's post-pass rotation, with the safe area and the touch transform following. The rows stay, with no Linux-only wording.

### 13. The ARC on parallel-RDP

What becomes reachable on the ARC when the image has PanVK, and the rule for each. Nothing here is ARC-specific code: each is the shared rule, read on a new device.

- **Resolution caps.** `GpuRules.effectiveUpscale` halves the top until the upscaled RDRAM (8 MB times the factor squared) fits the probe's storage-buffer range (`GpuRules.kt:696-700`). PanVK's `maxStorageBufferRange` on the G52 is read by `VkProbe` (the 4th field) and logged; device check 13 records it and the top it gives. No Linux row is added.
- **Memory.** Panfrost's GPU memory is system RAM, so parallel-RDP's buffers (about 83 MB, which the core's 8 MB blocks keep from holding 320-390 MB, `CLAUDE.md:125`) count against the ARC-S's 1 GB and the thimsy-os low-memory rule (00-plan `:198`). Both ARC models are under ResNote's 2.2 GB line, so Settings shows the RAM note on 4x and 8x as on Android's 2 GB devices, which ran out of memory there (`ResNote.kt:42-46`). Resolution's default stays Android's (1x). Device check 14 records RSS and free memory at 1x and 2x on the ARC-S.
- **Pipeline warm-up.** Preparing graphics (`N64_RDP_PREPARE`) applies through `settings` on a little-core CPU, as on the RG353P; the `--warm` helper is section 9's. Both are joey64-core's: the host finds `joey64_rdp_prepare` and `joey64_rdp_prepare_skip` by `dlsym` (`cpp/libretro_host.cpp:3320-3321`) and `joey64_rdp_warmup` the same way (`:3391`), so with joey64-core they run on Linux as on Android, and on the stock-core fallback build the window never shows and `CoreFeatures.warmup` is false.
- **Texture packs.** `VideoCaps.texturePacks` becomes true on the ARC with PanVK and a core that has `joey64_texpack_build`. The replacement room is `TexPacks.bufferMb` (256 MB under 7 GB, `TexturePacks.kt:319-323`), a quarter of the ARC-S's memory; device check 15 measures it there. If it does not fit, the shared `bufferMb` gains a lower rung by total memory, which then applies to Android's 1 GB devices too.
- **librashader.** On PanVK presets use librashader's Vulkan runtime, as on Android's parallel-RDP (the Vulkan chain, `libra.cpp:214`; the GL chain, `:340-349`, serves GLideN64), so section 7's GL check matters only for the fallback path.
- **BFI.** The ARC's 640x480 panels have one 60 Hz mode, so Black frame insertion stays greyed "Needs a 120 Hz screen" on either renderer.

### 14. Files

New: `shared/.../video/{VkProbe,VideoCaps,ScreenModes,TexConvertRunner,WarmRunner}.kt`, `shared/.../CoreFeatures.kt`, `linuxApp/.../video/{LinuxGpu,TexConvMain,WarmMain,LinuxVideoCaps}.kt`, `devtools/build-librashader-linux.sh`, host `libra_egl_android.cpp` and `libra_egl_linux.cpp` (`prevMakeCurrent` split out of `libra.cpp`). Moved to `jvmCommonMain`: `LookPreview`, `GameCrop`, `GameTrim`, `ResNote`, `PictureImages`, `TexturePacks` (store), `TexArchives`, `KeptPack`, `PackMetadata`, `TexFail`, `StoreFiles`, `SlangStore`, `RaOverlayStore`, `PipelineWarmup` (pure part). Changed: `GpuRules.kt` (Linux object), `ScreenTurn.kt`, `ScreenRefresh.kt`, `MainActivity.kt` (uses `VkProbe`, `ScreenModes`), `TexConvertService.kt`, `PipelineWarmup.kt`, host `vk_context.cpp`, `libra.cpp`, `libretro_host.cpp` (`probeGl`).

## Dependencies

- PR 1 (`refactor/shared-architecture`): `GpuRules`, `VideoSettings`, `Picture`, `Slang`, `RaOverlay` already shared.
- Item 2: the host on Linux, the platform macro, JNI loading, the library folder.
- Item 3: surfaces, `vkSurface`, the display seam (modes, mode set), post-pass rotation, the overlay texture, game-mode re-exec.
- Item 4: picked-folder seam, app dirs, image codec, bundled assets, build info.
- Item 6: folder and file browser (pack folders, preset and overlay folders), popup host (texture-pack results).
- Item 8: the Video tab and its row table, which reads `VideoCaps`.
- Item 13: keep-awake seam for the helper. Item 14: core build flags, librashader in the tarball, tiers, `--texconv`/`--warm` in the launch script.
- Item 15 (its T3): thimsy-os turns on PanVK, the Vulkan loader and SDL2's Vulkan support for RK3566, amending D11. The Vulkan path's device checks (11 to 16) wait for it; everything else in this item does not.
- thimsy-os: D11 as it stands today (Vulkan off on RK3566, Panfrost GLES), which is the fallback path's case; the 1 GB ARC-S and its low-memory rule.

## Risks

- **No trial on Linux (D6).** A Mesa Vulkan driver that reports the features and still draws nothing gives a black parallel-RDP game, with no automatic step-down. Mitigation: the rule line in the log and reports names the driver; Settings › Video › Renderer GLideN64 fixes it; `gameRenderer` can list games.
- **PanVK on Bifrost.** thimsy-os found PanVK refusing to run on Bifrost (`docs/linux/overlay.md:269`), and Mesa marks it non-conformant there (inferred). It may need Mesa's opt-in to load, may lack a Vulkan 1.1 feature `canParallel` needs, or may draw some games wrong. Mitigation: the probe falls back to GLideN64 on the first two; the third has no trial on Linux, so device checks 11 and 12 list such games in `gameRenderer` before release, and Settings › Video › Renderer GLideN64 fixes any found later. If PanVK fails `canParallel` on the G52, the ARC stays on GLideN64 and this item's Vulkan checks move to the next Vulkan device.
- **GPU memory on 1 GB.** parallel-RDP's buffers, a texture-pack room and the JVM share the ARC-S's 1 GB with no separate video memory. Mitigation: 1x by default, ResNote's RAM note, section 13's measured texture-pack room, and item 1's constrained tier; device check 14 watches for the OOM killer.
- **Panfrost GLES.** GLideN64 on Panfrost has not run under Joey64. Edge or blending differences are possible; the GLideN64 compared is joey64-core's when it ships (plan open question 4), the same one the Android RG353P runs; on the stock-core fallback build it is upstream's, which lacks joey64-core's fixes (Pokémon Snap's depth-buffer copies among them, `CLAUDE.md:140`). Device checks 2 and 3 compare pictures with an Android RG353P on GLideN64.
- **librashader GL on Panfrost** may fail on presets that need ES 3.2 features (open question 2, decided: as Android, with section 7's first-use check hiding the choice where it fails).
- **Second JVM in launcher mode.** The helper is a second JVM beside the launcher on 1 GB. Mitigation: a 96 MB heap cap, no UI classes, only while the launcher shows; item 1's measurements decide whether the constrained tier allows it at all (if not, packs convert only on request from the Video tab while the launcher waits).
- **Moves change Android.** `VkProbe`, `ScreenModes`, `ScreenTurn`, the runners and the stores move; the Android check list below covers each.

## Testing

### Host

- `shared/src/jvmTest/.../GpuRulesLinuxTest.kt`: `Linux.renderer` for no Vulkan, no surface, Vulkan 1.0, no storage, a Mali-G52 PanVK string (parallel-RDP) and the same string without `canParallel` (GLideN64), a Mali-G610 PanVK string, a Turnip string; `gameRenderer` still overrides; `Linux.settings` has no `N64_PACE_BASE_US` and keeps the Mali rows for `family(0, "Mali-G52 (Panfrost)", null)`.
- `VkProbeTest.kt`: every probe string `MainActivity.parseGpu` and `PipelineWarmup.parse` accept today parses to the same fields.
- `ScreenModesTest.kt`: `topMode` and `gameRate` cases from `ScreenRefresh`/`topRefreshMode` (60/120, 60/144, 61 Hz, one mode, `N64_REFRESH`), `bfiModes`.
- `ScreenTurnTest.kt` (moved): the `Turn` for every Which way / Use it for pair.
- `VideoCapsTest.kt`: flags from probe strings, `slang_gl` and `CoreFeatures`.
- `VideoStorePlatformTest.kt`: a Linux edit and a Linux Reset keep `driver: "user:abc"` and `"armsx2"` as written.
- `CoreFeaturesTest.kt`: a small ELF64 fixture built in the test with and without each symbol; a truncated file reads as no features.
- `TexConvertRunnerTest.kt`: a fake host and fake `TexBuild`: a PNG pack copied, built, `status.json` written; `stopAsked` mid-build ends with the pack not marked converted; `results` gets ready and room entries.
- `linuxApp/src/test/.../TexConvMainTest.kt`: the lock admits one helper; the stop file ends it within 2 s.
- Host C++ (item 2's test runner): `libra_preview_test` draws a stock preset on Mesa llvmpipe's surfaceless platform and compares a checksum; `probe_gl_test` returns a renderer string.
- `devtools/build-librashader-linux.sh` in the fork's Linux job, then `nm -D` lists `libra_gl_filter_chain_create` and `libra_vk_filter_chain_create`.

### Device

Linux, RG ARC-D and ARC-S with today's thimsy-os image (Panfrost, no Vulkan): the fallback path. Checks 1 to 10 run again on an image with PanVK with Settings › Video › Renderer set to GLideN64, except check 1's first line.

1. First game start logs "no Vulkan driver: GLideN64", `GL_RENDERER` "Mali-G52 ...", GL ES 3.1, and the framebuffer-fetch line; Settings › Video shows "Auto · GLideN64" and no Renderer, GPU driver or parallel-RDP-only rows.
2. Ten games from Android's RG353P list (OoT, Paper Mario, Conker, GoldenEye, Perfect Dark, SM64, Banjo-Kazooie, Mario Tennis, Pokemon Snap, DK64) start and draw; screenshots compared side by side with an Android RG353P forced to GLideN64.
3. Resolution 1x and 2x, Look presets, Colour, Sharpening CAS and FSR, each stock shader, Sides (blurred, frame, own image), Overlay, a RetroArch overlay pack, Crop, Trim, Zoom 70 and 150, Integer scaling: each changes the picture as on the Android device.
4. A `.slangp` preset (zfast-crt, crt-geom) loads and draws at full speed, or its failure is recorded and the row reads as section 7 says.
5. Frame pacing Auto reads "Lowest lag on this 60 Hz screen"; BFI greyed "Needs a 120 Hz screen".
6. Which way Portrait turns the game and, with Games and the library, the library: the side matches the one read on the Android device (open question 4); touch (ARC-D) lands where drawn.
7. Settings previews (Look, Shader, Sides, Overlay, a preset's preview) show the stock pictures and the newest screenshot.
8. Texture packs row absent on the stock-core fallback build and on the GLideN64 fallback path; with joey64-core on a Vulkan device (checks 15 and 17), a PNG pack converts in the helper with the launcher's percent line, the helper is gone (`pgrep`) while a game runs, and "is ready" pops up on return.
9. ARC-S: free memory while the helper runs and after a game start, recorded for item 1's tier table.
10. A card from an Android device with `driver: "joey64"` and a texture-pack pick: Linux plays, edits Video, resets a game; the files still hold Android's values.

Linux, RG ARC-D and ARC-S with an image carrying item 15's T3 (PanVK): the Vulkan path, Kristopher's target.

11. First game start logs the probe line (vendor, Vulkan version, storage, range, "Mali-G52 ...", the Mesa version), "system Vulkan driver ...: parallel-RDP", and the family `MALI 52`; Settings › Video shows "Auto · parallel-RDP", the Renderer row and the parallel-RDP-only rows. An image whose PanVK does not load or fails `canParallel` logs which and plays GLideN64, and the Vulkan checks stop there.
12. Per game, confirming Auto's choice: the ten games of check 2 at capped 1x, each on parallel-RDP and on GLideN64 (Renderer picked), recording fps geomean, frames over 33 ms per minute, first-frame time cold and warm, resident memory, and pictures against Android's RG353P on parallel-RDP (`GpuRules.kt:285-289`), then the short compat list on parallel-RDP. A game slower or wrong on parallel-RDP goes into `gameRenderer` (section 1); a device-wide failure goes into the `Linux.renderer` row instead.
13. Resolution 1x and 2x draw right; the logged storage range and the top `effectiveUpscale` gives are recorded; 4x and 8x show the RAM note.
14. ARC-S memory: RSS, free memory and the kernel log over 30 minutes of play at 1x and at 2x, with the launcher gone (one JVM), recorded for item 1's tier table; no OOM kill at 1x.
15. Pipeline warm-up (with joey64-core): `--warm` runs once after import and not beside a game (`pgrep`); Preparing graphics shows on a cold cache and the next start waits 0 ms. Texture packs (with joey64-core): a PNG pack converts, plays, and the replacement room's memory on the ARC-S is recorded.
16. librashader's Vulkan runtime: zfast-crt and crt-geom draw at full speed on parallel-RDP with Colour and blurred Sides; the Picture pass, crop, zoom, integer scaling and sharpening match check 3's pictures.

Linux device with another Vulkan driver (a Turnip image, when available): 17. Auto picks parallel-RDP; resolution 4x; BFI on a 120 Hz panel if present; pipeline warm-up runs once after import and not again; Renderer GLideN64 pick works.

Android (Odin 2 Portal or Thor, and RG353P):

1. Settings › Video "Auto · ..." labels, renderer and driver picks, the trial on a GPU outside `tested`, unchanged.
2. A PNG pack converts with its notification and result notification; a game started mid-conversion pauses it.
3. Pipeline warm-up runs at import (log "pipeline warm-up: rc 0").
4. 120 Hz mode request, Frame pacing Auto, BFI on the Odin; Which way rows on a phone-shaped device.
5. A RetroArch preset and its preview on both renderers.

## Acceptance criteria

- [ ] `GpuRules.Linux.renderer` and `settings` exist, and no Linux code path calls the driver chain, trial or speed check.
- [ ] `VkProbe` replaces both Android parsers with no behaviour change; `probeGl` exists on Linux only.
- [ ] `VideoCaps` drives every Linux-hidden Video row named in section 4, and item 8's table cites it.
- [ ] A Linux edit, reset or copy never removes or changes `driver` in `files/video/`.
- [ ] librashader builds for aarch64 Linux in the fork's Linux job and is loaded by full path.
- [ ] Previews draw on Linux on a surfaceless context; stock pictures are in the Linux build.
- [ ] `--texconv` and `--warm` modes exist; neither process runs while a game runs (checked by `pgrep` in device check 8).
- [ ] `CoreFeatures` gates texture packs and warm-up; with joey64-core both are offered as on Android, and on the stock-core fallback build both are absent from the UI.
- [ ] `ScreenModes` and the shared `ScreenTurn` drive Android and Linux.
- [ ] Auto picks parallel-RDP on an ARC whose image has PanVK with Vulkan 1.1 and `canParallel`, and GLideN64 on one without; both are logged with the rule.
- [ ] Host tests pass; Linux device checks 1 to 10 pass on both ARC models on today's image; checks 11 to 16 pass on both models once item 15's T3 image exists, with their numbers and any `gameRenderer` entries committed; CI passes; Android checks 1 to 5 are recorded when run (plan open question 5: CI is the merge bar).

## Success criteria

- On an ARC image with PanVK, an N64 game runs on parallel-RDP by default and looks the same as on an Android RG353P with the same Video settings, at the same speed or better, or is listed with its reason where GLideN64 does better.
- On an ARC image without Vulkan, an N64 game looks the same as on an Android RG353P running GLideN64 with the same Video settings, at the same speed or better.
- Every Video row on the ARC changes something on screen on the renderer in use; none from the GPU driver family appears.
- A card moved between an Android device and a Linux device keeps every Video setting, including the Android driver pick.

## Open questions

1. **Vulkan on RK3566 (plan open question 2).** Decided by Kristopher on 2026-12-21: (b), plan for Vulkan ("Plan for Vulkan"). The ARC's target is parallel-RDP through Mesa's PanVK, as the RG353P runs parallel-RDP on Android, once thimsy-os enables Vulkan there (item 15's T3, which amends thimsy-os D11). The option not taken was (a), GLideN64 on the ARC and parallel-RDP only where some other Vulkan driver exists. GLideN64 remains Auto's fallback wherever the probe finds no usable Vulkan, and device checks 11 to 16 confirm Auto's choice per game and device (section 1's measured rules) rather than decide whether to use Vulkan.
2. **librashader's GL runtime on Panfrost.** Decided by Kristopher on 2026-12-21: (a), as Android: presets run on GLideN64 through the GL runtime, verified on device, and if GLES fails, presets need parallel-RDP and the row says so, since Android already runs the GL runtime on GLES 3.x and section 7's first-use check hides the choice only where it fails. The option not taken was (b), presets only with parallel-RDP on Linux.
3. **Texture packs where the session cannot use them** (the stock-core fallback build, and GLideN64-only devices with any core, joey64-core included; after open question 1 the ARC is expected to be such a device only on an image without Vulkan or a game sent to GLideN64). Decided by Kristopher on 2026-12-21: (a), the row is hidden there, as packs play on parallel-RDP with joey64-core only (`MainActivity.kt:3108`), for parity. The option not taken was (b), handing `.hts` packs to GLideN64's own hi-res loader through the core's `txHires` options on GLideN64, a Linux behaviour Android does not have; it would be a feature for both platforms and would start on Android.
4. **Portrait's direction with no orientation sensor.** Android's `SENSOR_PORTRAIT` picks the side by the sensor. Decided by Kristopher on 2026-12-21: the default, the side Android gives with the device lying flat on a landscape-native Android handheld, read on one device before implementing (section 12), so a user who turns Portrait on in both builds holds the device the same way. The options not taken were (a) and (b), a quarter turn clockwise or counter-clockwise fixed without that reading, and (c), a Linux-only setting.
