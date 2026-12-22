# Linux: game mode (process model, KMS surfaces, the UI layer, pacing, suspend)
> Design only. Item 3 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

## Problem

Kotlin paths below without a module prefix are under `app/src/main/java/com/joeysretro/joey64/`, and C++ and shader paths under `app/src/main/cpp/`.

Android runs a game in `MainActivity` on an Android `Surface`, with the in-game UI in separate windows the system compositor puts over it, and a fresh process for every game after the first. Each part has no Linux equivalent yet.

**One game per process.** The core cannot load a second game in a process (`app/src/main/java/com/joeysretro/joey64/RestartActivity.kt:9-13`). Every change of game or of start-time settings therefore goes through `RestartActivity`, which runs in its own `:restart` process (`app/src/main/AndroidManifest.xml:114-118`), kills the game's process and starts the next game (`RestartActivity.kt:23-29`):

- `switchGame` (`MainActivity.kt:4586-4649`): a ROM arriving while a game is loaded; it stops the old game, waits for quit saves (`GameStates.awaitWrites`, `:4604`), stops commits (`:4645`) and restarts.
- `restartForSettings` (`:1953-1997`), `restartInHardcore` (`:1915-1947`), `restartForTrial` (`:1256-1266`), the renderer fallback when a picked driver does not load (`:843-857`) and `swapWatch` when no swapchain can be made (`:1386-1397`): each ends the session as planned (`plannedRestart`, `:3386-3391`) and restarts with a new start Intent.
- `endStuckProcess` (`:4570-4584`): a core stuck in a frame ends the process once writes are in.
- Quit (`quitToLibrary`, `:4447-4479`): the quit save is taken, written later in the background (`GameStates.writeLater`, `:4471`), and the screen finishes; `QuitTo.Exit` closes every Joey64 screen instead (`:4477`; `shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/controls/ControlsModel.kt:383-387`). A quit save the process could not finish is staged and committed by the next process (`MainActivity.kt:172-173`, `launcher/LauncherActivity.kt:251`).

**The surface.** The host receives an `ANativeWindow` (`app/src/main/cpp/libretro_host.cpp:3341-3362`) and the renderers attach to it: `EglContext::attachWindow(ANativeWindow*)` with `eglCreateWindowSurface` on `EGL_DEFAULT_DISPLAY` (`app/src/main/cpp/egl_context.h:16`, `egl_context.cpp:15-34`, `:57-71`), and `VkContext::attachWindow(ANativeWindow*)` with `vkCreateAndroidSurfaceKHR` (`vk_context.h:43`, `vk_context.cpp:450-468`) on an instance created with `VK_KHR_android_surface` (`vk_context.cpp:287-292`). Surface changes are applied on the emulation thread between frames (`libretro_host.cpp:1187-1209`), and a lost Vulkan surface is retried every 250 ms (`:1211-1222`). Linux has no `ANativeWindow`; on a KMS handheld the display is SDL2's KMSDRM window.

**The in-game UI.** Android draws the pause menu, pop-ups and badges in three `ComposeView` windows (`GameOverlay.kt:112`, `:135`, `:153`) that SurfaceFlinger composites over the game; the stats overlay, touch layer and held picture are more views. The host itself composites only two static RGBA images: `Display::sidesImage()` and `Display::overlayImage()` (`app/src/main/cpp/display_opts.h:154-168`), set from Kotlin through `setLookImage` (`libretro_host.cpp:3536-3544`), uploaded whole when their generation changes (`vk_look.cpp:133-178`, called at `:203-204`; `egl_context.cpp:422-449`) and blended inside the look pass only when the RetroArch overlay is on (`shaders/look.glsl:206-213`). That is the bezel overlay picture, not a UI layer: there is no per-frame layer, no partial upload, and no compositing after librashader. With no compositor on KMS, the whole in-game UI must reach the screen through the renderers (port design D3, §4.5).

**Frame pacing.** On Vulkan the host paces presents with `VK_GOOGLE_display_timing` (`vk_context.cpp:375-381`, `:1489-1505`) and can take Android's compositor deadline as the floor of its lead (`setPaceDeadline`, `libretro_host.cpp:3483-3484`; used at `vk_context.cpp:910-945`), which `video/PaceDeadline.kt` measures from Choreographer frame timelines (`PaceDeadline.kt:13-23`). The audio engine takes the panel refresh from the Vulkan path only (`libretro_host.cpp:2504`). GLES presents with `eglSwapInterval` (`egl_context.cpp:69`, `:73-76`). KMS has no compositor and no Choreographer.

**Lifecycle.** Android spreads the game's suspend and resume over `onPause` (`MainActivity.kt:5573-5598`: pause, session marks, audio focus, held keys released, rumble off), `onStop` (`:5605-5616`: recovery state and save RAM pushed, because Android may kill the process), `onResume` (`:5617-5633`) and the surface callbacks `surfaceCreated` (`:2456-2466`, which redraws the held frame when paused), `surfaceChanged` (`:4481`) and `surfaceDestroyed` (`:4528`). Linux has suspend, DRM master loss, SIGTERM and audio device loss instead, with no lifecycle callbacks at all.

**Rotation.** Android rotates the window for the app (`video/ScreenTurn.kt`); the Vulkan swapchain asks for the identity transform where it can (`vk_context.cpp:564-565`). A portrait-native handheld panel on KMS is not rotated by anyone unless the renderers do it.

## Goal

On a Linux handheld, the same binary that runs the launcher runs one game per process in game mode, with the same restart, quit and recovery behaviour as Android; the game renders through parallel-RDP on Vulkan where a driver exists (the ARC once thimsy-os enables PanVK, item 15's T3) or GLideN64 on EGL/GLES (the fallback, and today's ARC image); the in-game UI is composited by both renderers after every picture effect; pacing, audio and suspend/resume behave as Android's do; and the round trip stays within port design §9's targets, measured.

## Shared core and platform layers

Game mode is where Android's window system and Linux's bare KMS differ most, so this item has a real Linux layer: the supervisor and re-exec contract, SDL's surfaces, the Kotlin producer of the UI layer, the DRM clock and the suspend triggers. Everything a renderer does with a frame stays in the shared native core and is compiled for Android too (the UI layer and its GL and Vulkan passes, the rotation pass, the presentation-clock interface), inert on Android where Android's compositor does the job. On the Kotlin side the game logic this item touches (launch record, quit saves, what suspend and resume do, hotkeys and players) is shared code from items 7 and 9; the Linux files here hold only triggers, ordering and transport.

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| Launch record and result | item 9's `GameLaunch` codec is the start file's `extras` (Android key strings); `result.json`'s `need`/`why` are `GameStartFailed`'s names (shared from item 7) | Intents and `RestartActivity` in the `:restart` process | `next.json`/`result.json` envelope (`StartRequest`, `RunContract`) and `joey64_run.c` | Android has activities and process restarts; Linux re-execs one binary |
| Quit saves across the exit | `GameStates.awaitWrites`, `stopCommits`, `commitAllLater` | `switchGame` and the launcher call them | game mode calls them before exit | nothing platform-specific |
| Start and teardown order | item 9's session start and end | `MainActivity` lifecycle and surface callbacks | the game-mode sequencer in `:linuxApp` (SDL init, window, teardown steps) | SDL and DRM master handling |
| GLES context and surface | everything in `egl_context.cpp` except context creation and swap; one EGL attribute and ES-version table (`egl_config.h`) read by both | `EglContext::init`/`attachWindow` on `EGL_DEFAULT_DISPLAY` | `egl_context_sdl.cpp` | SDL's KMSDRM driver owns the EGL display, GBM surface and page flips |
| Vulkan surface | swapchain creation, the 250 ms retry, `swapWatch` in `vk_context.cpp` | `vkCreateAndroidSurfaceKHR`, adrenotools | `vk_surface_sdl.cpp` (`VK_KHR_display` through SDL) | surface extension and loader |
| UI layer | `ui_layer.{h,cpp}`, the GLES `drawUi()` pass, `vk_ui.{h,cpp}`, `shaders/ui.*`, compiled on both | never configured: SurfaceFlinger composites the overlay windows | `ui_layer_jni.cpp`, `UiLayerBridge`, `UiLayerProducer.kt` (CPU raster, tile diff) | KMS has no compositor; Android's windows need none |
| In-game UI content | item 10's shared Compose screens | drawn in `ComposeView` windows | drawn by the game-mode scene into the layer | window system only |
| Input routing | the stages are shared: item 9's `HotkeyInput` and `PlayerRouter`, item 10's capture flag | `MainActivity.dispatchKeyEvent` (`:5328`) and window focus order | `GameInputRouter.kt` (the order only) | Android's window manager orders overlay and game windows; Linux has one window |
| Panel rotation | the rotation pass in both renderers | identity (Android rotates the window) | the value from item 1's `ShellDisplay` | DRM `panel orientation` |
| Presentation timing | `present_clock.h`, the display-timing implementation, the pacing code | `PaceDeadline.kt` (Choreographer, `DisplayManager`) | `present_clock_drm.cpp`, `PaceDeadlineKms.kt` | Choreographer vs DRM vblank queries |
| Audio in game mode | item 2's `AudioOut` | AAudio backend, audio focus | SDL backend, device-removed reopen | device API; audio focus exists only on Android |
| Suspend and resume | what is done: item 9's `GameSession.hidden()` and `shown()` | `onPause`/`onStop`/`onResume` and surface callbacks call them | `GameLifecycle.kt`: the state machine, SIGTERM, DRM master loss, resume detector | Android delivers lifecycle callbacks; Linux has signals and DRM state |
| Measurements | none | none | G1 to G7 in the report | Linux only |

Shared-core share: by the design's file list, an estimate of 7 shared native files (`ui_layer.{h,cpp}`, `vk_ui.{h,cpp}`, `shaders/ui.vert`/`ui.frag`, `present_clock.h`, `egl_config.h`) plus the UI and rotation passes added to `egl_context.cpp` and `vk_context.cpp`, roughly 1,000 to 1,300 lines, against about 10 platform files (`egl_context_sdl.cpp`, `vk_surface_sdl.cpp`, `present_clock_drm.cpp`, `ui_layer_jni.cpp`, the rest of `joey64_run.c`, and the `:linuxApp` `game/` Kotlin files), roughly 1,500 to 2,000 lines.

## Scope

- The run contract: modes, the start and result files, exit codes, the supervisor's restart and crash-loop guard, and the single-instance lock.
- The SDL/DRM startup and teardown order in game mode.
- The game surface on KMS for both renderers: SDL's EGL (GBM) window for GLideN64, `SDL_Vulkan_CreateSurface` (`VK_KHR_display`) for parallel-RDP.
- The UI layer: a host-owned, per-frame RGBA layer with dirty-tile upload, composited after look and librashader and before present in both renderers; the producer side in `:linuxApp`.
- The input routing seam between the UI layer and the game.
- The Linux presentation-timing seam feeding the pacing code and `setPaceDeadline`.
- The audio device's lifecycle in game mode.
- The game-mode suspend/resume state machine, including SIGTERM and DRM master loss.
- Panel rotation in the renderers' last pass.
- Game-mode measurements against port design §9.

## Not in scope

- Building the host for Linux, the CMake split, the surface-handle type, the SDL2 audio backend (`audio_out_sdl.cpp`), loading the host library from the JVM, the fake test core: item 2.
- The shell thread, the Compose scene host, `Dispatchers.Main`, JVM flags and the launcher side of the contract skeleton: item 1 (this item builds on them).
- What the game session does at start, restart, quit and recovery (which extras mean what, what is saved, Continue on Play, hotkey dispatch): item 9. This item gives it the transport and the hooks.
- The in-game UI content (pause menu, pop-ups, badges, stats, net chip, held picture, touch controls) drawn into the layer: item 10. Detailed input rules: items 5 and 10.
- Renderer Auto, the `GpuRules` Linux profile, the screen orientation setting, refresh changes and the Vulkan path on RK3566 (plan question 2, decided 2026-12-21: plan for Vulkan): item 11; the image's PanVK and SDL2 Vulkan: item 15's T3.
- Where the suspend, power-button and lid signals come from, and launcher-mode power behaviour: item 13.
- The `joey64 <rom>` command line and the exit codes it returns to a frontend: item 14.
- thimsy-os definitions and hooks: item 15.

## Proposed design

### 1. The run contract

Item 1's supervisor (`bin/joey64`, `linuxApp/src/main/cpp/joey64_run.c`) is completed here. It holds the lock, starts one JVM at a time with `--mode=launcher` or `--mode=game`, and acts on the exit code. Only one JVM is resident at any time (port design §4.5).

**Exit codes (JVM to supervisor):**

| Code | Meaning | Supervisor does | Android equivalent |
|---|---|---|---|
| 0 | leave Joey64 | exit 0 | `QuitTo.Exit` (`finishAffinity`); a frontend-started game's quit (`finish()` returns to the frontend) |
| 10 | start game mode with `next.json` | start `--mode=game` | `LauncherActivity` starting `MainActivity` |
| 11 | back to the library | start `--mode=launcher` | `quitToLibrary` with `QuitTo.Library`; `endStuckProcess` with the library up |
| 12 | restart game mode with `next.json` | start `--mode=game` | `RestartActivity.restart` from `switchGame`, `restartForSettings`, `restartInHardcore`, `restartForTrial`, renderer fallback, `swapWatch` |
| 3 | out of memory (`-XX:+ExitOnOutOfMemoryError`, item 1) | treat as crash | process killed |
| other, or a signal | crash | crash path below | process died |

**Start file** `<cache>/run/next.json` (item 1's location and atomic write): `{"v":1, "mode":"game", "kind":"start|switch|settings|hardcore|trial|fallback", "returnTo":"library|frontend", "extras":{...}, "t0":<ns>}`. `extras` holds the start Intent's extras under their Android key strings (for example `com.joeysretro.joey64.ROM_PATH`, `SAVE_NAME`, `LOAD_STATE`, `KNOWN_MD5`, `OUTSIDE_START`; `MainActivity.kt:5963-6021`), values as JSON strings, numbers or booleans, so item 9's shared session code reads the same names on both platforms. A Linux `StartRequest` type in `:linuxApp` holds only the envelope (`v`, `mode`, `kind`, `returnTo`, `t0`); its `extras` object is written and read by item 9's shared `GameLaunch` codec, the same record Android's intents are built from, so Linux keeps no launch type of its own. Until item 9 lands, `extras` is a string-keyed map under the same Android names, which item 9 replaces with `GameLaunch` without changing the file. Item 9 decides the values.

**Result file** `<cache>/run/result.json`, written by game mode before exit 11 or by the supervisor after a crash: `{"v":1, "ended":"quit|stuck|crash|startFailed", "md5":..., "framesDrawn":n, "need":..., "why":...}`. `need` and `why` are `GameStartFailed.Need` and `GameStartFailed.Why` names (`launcher/GameStartFailed.kt:15-36`), so the library shows the same "won't start" pop-up it shows on Android when a start fails in the shared process. Item 7 reads it; item 9 fills it.

**Quit saves across the exit.** Android finishes a quit save's write after the library is back (`MainActivity.kt:4466-4472`) and stages what a dying process could not commit (`QuitStage`, `states/QuitStage.kt:21-29`). Linux does the same as `switchGame`: before exiting, game mode waits for the staged writes in the app's own folder (`GameStates.awaitWrites`), calls `GameStates.stopCommits()`, and the launcher's `commitAllLater` moves them into the data folder. So the transition never waits for the SD card's data-folder write.

**Lock and a second launch.** The lock file holds the supervisor's PID. A second `joey64` while one runs is refused: it exits 4 with "Joey64 is already running (pid N)" and the running instance is not touched (item 14 section 3; its open question 3, decided by Kristopher on 2026-12-21). Android instead hands the ROM to the running game (`switchGame`, `MainActivity.kt:4586-4649`); on bare KMS a frontend is not on screen while Joey64 runs, so the second start can only come from a shell. A hand-off (the request written to the runtime folder and the supervisor signalled, then `switchGame` as exit 12) can follow if a firmware needs it.

**Crash path and crash-loop guard.** A game-mode crash (exit not in the table, or a signal) makes the supervisor write `result.json` with `"ended":"crash"` and the last `framesDrawn` the game mode reported (`<cache>/run/progress`, rewritten each second), then start launcher mode, which shows the problem pop-up and, through the existing recovery state, the recovery offer: the same outcome as Android restoring the library after the game's process dies. A frontend-started game's crash exits with item 14's crash code instead. If launcher mode itself crashes 3 times within 60 s, the supervisor stops, writes `<cache>/run/last-crash.txt` with the exit codes and the last 50 log lines, and exits with the crash code: there is no screen left to show the error on, so the frontend regains the display.

### 2. Startup and teardown order in game mode

**Startup:** read `next.json` → item 9 resolves the ROM and the renderer (item 11's Auto) → `SDL_Init(VIDEO, GAMECONTROLLER, AUDIO, EVENTS, HAPTIC)` → window with `SDL_WINDOW_OPENGL` or `SDL_WINDOW_VULKAN` (SDL2 cannot switch a window between the two, so the renderer is known first) → host init and core load on the emulation thread (item 2) → UI layer configured (section 4) → audio opened → first frame. The game-mode Compose scene never touches GL: it renders to CPU memory (section 4), so the window's GL or Vulkan context belongs to the emulation thread alone.

**Teardown, every exit path** (quit, restart, SIGTERM), in this order: (1) item 9's session end (stop the core, quit save staged on quit and restart but not on SIGTERM, `plannedRestart` equivalent); (2) the shell stops producing UI frames and releases its Skia surfaces over the layer's buffers; (3) the host detaches the surface (the `setSurface(null)` path: Vulkan swapchain and surface destroyed, GL presents stop) and destroys the renderer (`VkContext::destroy`, `vk_context.cpp:1865`; `EglContext::destroy`, `egl_context.cpp:578`), then frees the UI layer; (4) audio device closed; (5) game controllers and haptics closed; (6) `SDL_GL_DeleteContext` if GL, `SDL_DestroyWindow` (SDL restores the CRTC and drops DRM master); (7) `SDL_Quit`; (8) `next.json`/`result.json` written; (9) `exitProcess(code)`. On a crash the kernel closes the DRM file and drops master; the next process sets its own mode, so nothing is restored by hand.

### 3. The game surface on KMS

Item 2 defines the host's surface-handle type and the platform split; on Linux the handle is the `SDL_Window*` plus the renderer kind. This item fills the Linux side and leaves the Android code paths (`egl_context.cpp:57-71`, `vk_context.cpp:450-468`) as they are.

**GLES (GLideN64), the fallback path and today's ARC image's only one.** SDL2's KMSDRM driver makes its EGL display on a GBM device and its window surface on a GBM surface, and does its own page flips inside `SDL_GL_SwapWindow`. If the host created its own EGL display and surface, it would also have to do SDL's page flipping; so on Linux the host uses SDL's EGL:

- `egl_context_sdl.cpp` (Linux only) implements `init`, `attachWindow`, `makeCurrent`, `setSwapInterval` and the swap: `SDL_GL_SetAttribute` for an ES context, trying 3.2, 3.1, 3.0 as `egl_context.cpp:29-33` does, with RGBA8, depth 24 and stencil 8 as `:19-23`. Those values are lifted into one table, `egl_config.h` (colour bits, depth, stencil, the ES minor versions in order), which `egl_context.cpp` and `egl_context_sdl.cpp` both read, so the two context paths cannot drift; Android's attribute list and order are unchanged. It then uses `SDL_GL_CreateContext`, `SDL_GL_MakeCurrent`, `SDL_GL_SetSwapInterval`, and `SDL_GL_SwapWindow` in place of `eglSwapBuffers` (`egl_context.cpp:142`, `:187`). The window exists before the host starts, so Android's 1x1 pbuffer phase (`:36-38`) is not needed.
- Everything else in `egl_context.cpp` (FBOs, crop, post, look, librashader, capture) is GLES code and is shared unchanged.
- `GL_RENDERER`/`GL_VERSION` are logged as today (`:41-47`), so reports name Panfrost or libmali.

**Vulkan (parallel-RDP), where a driver with `VK_KHR_display` exists.** `vk_surface_sdl.cpp` (Linux only): the loader is the system `libvulkan.so.1`; instance extensions come from `SDL_Vulkan_GetInstanceExtensions` (`VK_KHR_surface`, `VK_KHR_display`) in place of the Android pair (`vk_context.cpp:287`); the surface comes from `SDL_Vulkan_CreateSurface`; when `currentExtent` is undefined the size is `SDL_Vulkan_GetDrawableSize` in place of `ANativeWindow_getWidth/Height` (`vk_context.cpp:517-521`). Swapchain creation, the 250 ms retry and `swapWatch` are shared: a device whose display surface never yields a swapchain gets the same `swapWatch` restart into GLideN64 Android has (`MainActivity.kt:1386-1397`; exit 12 with kind `fallback`). Custom drivers stay Android-only (port design D6).

**When Vulkan is unavailable.** SDL built without Vulkan (thimsy-os's SDL2 is today, `linux/package/thimsy-sdl2/thimsy-sdl2.mk:79`), no ICD, or no `VK_KHR_display`: item 11's Auto picks GLideN64 and hides parallel-RDP. On the ARC devices this is the case on today's image (thimsy-os D11, `docs/linux/DECISIONS.md:80`). Kristopher decided on 2026-12-21 to plan for Vulkan there (plan question 2): once thimsy-os enables PanVK and builds its SDL2 with Vulkan (item 15's T3), the ARC takes the Vulkan path above, and this paragraph still covers an image without it.

### 4. The UI layer

A new, per-frame layer beside the existing static images, which stay what they are (the bezel overlay and the sides).

**Host side (`app/src/main/cpp/ui_layer.{h,cpp}`, compiled on both platforms, inert unless configured):**

```cpp
namespace Display {
struct UiLayer {
    bool configure(int w, int h);          // logical (unrotated) size in px; allocates 3 RGBA8 premultiplied buffers
    uint8_t* buffer(int slot);             // for the producer: Skia draws straight into it
    int acquire();                         // a slot that is neither the newest published nor being read
    void publish(int slot, const uint64_t* dirtyTiles, int words);  // ORs into the pending mask, newest = slot
    void setVisible(bool on);              // false: nothing drawn, nothing composited
    // renderer side, emulation thread:
    bool take(int& slot, std::vector<uint64_t>& dirty);  // newest slot and the pending mask, cleared; marks slot as read
    void release(int slot);
    uint32_t gen() const;                  // changes on publish and setVisible
    static constexpr int kTile = 64;
};
UiLayer& uiLayer();
}
```

Triple buffering means the producer never waits for the renderer and the renderer never sees a half-drawn frame. The host owns the pixel memory, which the producer reads and writes through direct `ByteBuffer`s, so there is no copy between Kotlin and C++. (The port design had "host owns the texture; Kotlin owns the bitmap", §4.5; here the host also owns the bitmap's memory, so it can be used without a copy, and Kotlin owns the Skia objects drawing into it.)

**Producer (`:linuxApp`, `linux/game/UiLayerProducer.kt`, shell thread):** item 1's scene host renders the game-mode scene with a Skia raster `Surface` made over `buffer(slot)` (`ColorType.RGBA_8888`, premultiplied), CPU raster because Skia cannot draw into the core's Vulkan swapchain and the GL context belongs to the emulation thread (port design §4.5). After rendering, it compares the slot with the last published slot in 64x64 tiles (`memcmp` per tile row) and publishes the tiles that differ. JNI entry points live in a Linux-only file, `app/src/main/cpp/linux/ui_layer_jni.cpp`, bound to `com.joeysretro.joey64.linux.game.UiLayerBridge` (`configure`, `buffer`, `acquire`, `publish`, `setVisible`), so `NativeBridge`'s Android shape does not change.

**Rate.** While the game runs, the scene renders at most 30 times a second and only when invalidated (port design §9: "bounded 30 Hz pop-up updates"). While the game is paused (menu open), it renders on every invalidation, up to panel refresh, so focus moves in the menu are immediate. With no in-game UI showing, item 10 calls `setVisible(false)`: no rendering, no upload, no compositing, and the cost while playing is one atomic load per present. A layer turned invisible is cleared at once, never left on screen (Android hit exactly that: "at 0 px high it kept its last frame on screen", `GameOverlay.kt:103-108`).

**Paused redraw.** A paused game presents nothing new, and Vulkan skips repeat frames (`vk_context.cpp:1211-1216`). When the layer's `gen()` changes while paused, the host does what `showAgain` does (`libretro_host.cpp:4013-4017`, `vk_context.cpp:1163-1170`): wakes the paused loop and presents the held frame again with the new layer. While running, a `gen()` change sets the Vulkan path's repaint flag so a repeated frame is presented with the new layer.

**GLES compositing (`egl_context.cpp`).** A persistent `GL_RGBA8` texture of the layer's size (`glTexStorage2D`). At present, after the game picture, post, look or librashader have drawn the window and before the swap (both swap points, `egl_context.cpp:142` and `:187`), `drawUi()` takes the layer, uploads each dirty tile run as one `glTexSubImage2D` per horizontal band using `GL_UNPACK_ROW_LENGTH` (GLES 3.0), and draws one quad over the window with `glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)` (premultiplied). The layer's size equals the window's logical size, so the quad is 1:1 and sampled with `GL_NEAREST`; an item 1 tier may render the layer at half size, in which case it is sampled `GL_LINEAR`.

**Vulkan compositing (`vk_ui.{h,cpp}`, new).** A persistent `R8G8B8A8_UNORM` sampled image; one persistently mapped staging buffer per sync frame (`kSyncFrames`, `vk_context.h:194`), so a copy never overwrites a buffer an earlier frame is still reading; one `vkCmdCopyBufferToImage` with one region per dirty band. Every present path ends with a blit into the swapchain image in `TRANSFER_DST` layout (`vk_context.cpp:1384-1448`), followed by the barrier to `PRESENT_SRC` (`:1455-1456`). The UI pass goes between the two: barrier to `COLOR_ATTACHMENT_OPTIMAL`, a render pass with `LOAD_OP_LOAD` over the swapchain image (colour-attachment use is always supported by swapchains), one full-screen triangle sampling the layer with premultiplied blending (`ONE`, `ONE_MINUS_SRC_ALPHA`), then the barrier to `PRESENT_SRC`. Its shaders are `shaders/ui.vert` and `shaders/ui.frag`, built into `shaders/ui_spv.h` by `devtools/build-shaders.sh` as the post shaders are (`shaders/post_spv.h:1`). Image views and framebuffers for the swapchain images are made with the swapchain.

**Order of passes, both renderers:** game picture → crop → post (colour, sharpening) or librashader → look (shader, sides, bezel overlay, colour-blind) → **UI layer** → rotation (section 6) → present. The UI is never filtered by game shaders, as on Android where it is a separate window.

**Android.** `uiLayer()` is never configured on Android, `drawUi()` and the Vulkan UI pass return at once, and the swapchain gets no new usage flag unless the layer is configured, so Android's output is unchanged (Android device checks below).

### 5. Input routing between the layer and the game

`linux/game/GameInputRouter.kt` receives item 5's translated events and routes each one: (1) item 9's hotkey dispatcher sees every pad event first, as on Android; (2) if the in-game UI holds input (`captures`, set by item 10 while the pause menu or a card with buttons is up), the event goes to the game-mode Compose scene; (3) otherwise to the game (item 9's `PlayerInput` path to the host). Pointer events go to the scene's hit test first and reach the game's touch controls only when no UI element takes them, as Android's game window asks the overlay before treating a tap as the game's (`GameOverlay.kt:171-172`). The rules for each case are items 5 and 10. The router holds only this order, which Android gets from its window focus; each stage it calls is shared code (item 9's hotkey dispatcher and player path, item 10's capture flag), so no input rule is written twice.

### 6. Panel rotation in the last pass

The renderers always draw in logical (landscape or square) geometry; the window is panel-native. The rotation comes from item 1's `ShellDisplay` (the DRM `panel orientation` property or `JOEY64_ROTATION`) and is passed to the host with the surface.

- **Vulkan:** if the display surface's `supportedTransforms` includes the rotation, the swapchain's `preTransform` does it (zero cost; today's code asks for identity, `vk_context.cpp:564-565`). Otherwise the final blit goes to a logical-size image, the UI pass draws on it, and a turn pass (the UI pipeline without blending, rotated texture coordinates) draws it to the swapchain image.
- **GLES:** the passes that draw to framebuffer 0 draw to a logical-size `turnFbo_` instead, the UI quad goes on it, and one rotated quad draws it to framebuffer 0 before the swap. `winW`/`winH` in `present()` (`egl_context.cpp:107-109`) become the logical size.
- No rotation (every first device has a landscape 640x480 panel unless device check 9 shows otherwise): no extra pass.

The user's screen orientation setting (`ScreenTurn`) is item 11's and works on top of this.

### 7. Presentation timing

`app/src/main/cpp/present_clock.h`, a small interface the pacing code reads: `refreshNs()`, `lastVblank(uint64_t& seq, int64_t& ns)`, and `pastPresents(...)` in the shape `vkGetPastPresentationTimingGOOGLE` returns.

- **Vulkan with `VK_GOOGLE_display_timing`** (probed as today, `vk_context.cpp:308`): the existing timed pacing runs unchanged.
- **Vulkan without it, and GLES:** `present_clock_drm.cpp` reads the refresh from the current mode (`clock * 1000 / (htotal * vtotal)`) and the last vblank with `drmCrtcGetSequence` (or `drmWaitVBlank` with `DRM_VBLANK_RELATIVE`, 0) on SDL's DRM file descriptor. These are queries; they do not consume the page-flip events SDL waits for. The Vulkan path then gets `refreshNs_` from it, so the audio engine receives the same panel refresh it gets on Android's Vulkan path (`libretro_host.cpp:2504`); GLES keeps Android's 0 there.
- **The deadline.** KMS has no compositor, so there is no compositor work duration to measure. The Linux counterpart of `PaceDeadline` (`linux/game/PaceDeadlineKms.kt`) logs the same header line (refresh, "no compositor") and publishes nothing, which is the host's defined "no deadline known" case (`vk_context.cpp:935-943`, "today's lead"). Device check 7 measures the KMS commit-to-vblank latch time; if a later change wants it as a floor, it is published through the same `setPaceDeadline`.
- **GLES pacing** stays as Android's: swap interval 1 (`SDL_GL_SetSwapInterval`), 0 for unthrottled fast-forward. Whether KMSDRM drops or tears at interval 0 on Panfrost is device check 6.
- Stats fields that need past presentation times (frames shown, late presents) are filled where this seam provides them and omitted where it does not (port design §7.7); the fields are item 10's.

### 8. Audio in game mode

The SDL2 audio backend is item 2's. In game mode: opened after the core reports its rate (`AudioOut::open`, `audio_out.h:16`) and before the first frame; paused with the game (`setPaused`, `:30`) in every state that pauses it (section 9); closed at step 4 of teardown. A removed device (`SDL_AUDIODEVICEREMOVED`, a headphone unplug on some firmwares) is reopened on the default device by the same path Android takes for a lost AAudio stream (`waitForRoom`/`keepAlive` reopen, `:33-39`). Android's audio focus (`requestAudioFocus`/`abandonAudioFocus` in `onResume`/`onPause`) has no Linux equivalent and is left out: the firmware owns routing.

### 9. Suspend and resume

`linux/game/GameLifecycle.kt` is one state machine for game mode, fed by item 13's power seam (`prepareSuspend(deadlineMs)`, `resumed()`), by DRM master loss and return, by SIGTERM/SIGINT (forwarded by the supervisor), and by a resume detector (a jump of more than 2 s between `CLOCK_BOOTTIME` and `CLOCK_MONOTONIC` seen by the shell loop, for systems that freeze the process without telling it).

The state machine holds only the Linux triggers and the order of the states; what each state does is not written in `:linuxApp`. It calls a `GameLifecycleHooks` interface (`hidden(): Future<*>`, `shown()`, `detachSurface()`, `attachSurface()`), which item 9's shared `GameSession` implements with the same `hidden()` and `shown()` that Android's `onPause`/`onStop`/`onResume` call (`09-game-session.md` §8, "Lifecycle edges"), so pausing, the recovery write, save RAM pushes and resuming are one copy for both platforms. Until item 9 lands, item 3's tests drive the state machine with a fake implementation of the hooks. The "Does" column below names the Android source the shared hook mirrors.

| State | Entered on | Does (Android source it mirrors) |
|---|---|---|
| Running | start, or Resuming done | normal play |
| Pausing | suspend notice, SIGTERM, master lost | what `onPause` does (`MainActivity.kt:5573-5598`): `NativeBridge.pause(true)`, session marks, RA progress kept, stats stopped, touch inactive, fast-forward/slow motion/rewind/volume keys released, rumble off, stick calibration saved; audio paused |
| Backgrounded | after Pausing, for suspend and SIGTERM | what `onStop` does (`:5605-5616`): the recovery state written under Settings › Saves' rules, save RAM pushed to a picked data folder; then the writes awaited and `fsync`ed, because a handheld that suspends may lose power |
| Detached | master lost, or before suspend on Vulkan | what `surfaceDestroyed` does (`:4528`): the host's surface detached and its 500 ms wait for the emulation thread (`libretro_host.cpp:3356-3361`) |
| Suspended | the system sleeps or freezes the process | nothing |
| Resuming | resume notice, the resume detector, or master back | what `surfaceCreated` and `onResume` do (`:2456-2466`, `:5617-5633`): surface reattached (Vulkan swapchain made again; the 250 ms retry covers a slow display), the held frame shown again under the menu (`showAgain`), pads re-enumerated (item 5's hotplug), audio reopened if its device is gone, then unpaused unless the menu is open or the game was paused by hotkey, stats and rumble restored |

- **SIGTERM** runs Pausing and Backgrounded, then the teardown order with exit 0, within the supervisor's 12 s grace (killed after it, the supervisor exits 137), with no quit save (open question 1, decided: as Android's background-then-kill).
- **DRM master loss** shows as presents failing (`SDL_GL_SwapWindow` false, `VK_ERROR_SURFACE_LOST_KHR` or `OUT_OF_DATE`) and is confirmed with `drmIsMaster` on SDL's DRM file; master is polled at 4 Hz while Detached.
- Launcher mode needs only Resuming's redraw and pad re-enumeration; item 13 wires it.

### 10. Threads in game mode

```
 shell thread ("main", item 1): SDL events → GameInputRouter → Compose (game-mode scene)
        └─ renders CPU raster into UiLayer slot → publish(dirty tiles)     [never touches GL/Vulkan]
 emulation thread (host, item 2): core frame → picture passes → UiLayer.take → upload + composite
        → rotation → SDL_GL_SwapWindow / vkQueuePresentKHR
 SDL audio thread: AudioOut callback (item 2)
 host state/IO threads: as on Android (states, rewind, achievements, netplay)
 Dispatchers.IO / Default: item 9's session work (quit saves, recovery, SrmSync)
```

The only data shared between the shell and emulation threads is the UI layer (its own mutex, held only to swap slot indices) and the existing `NativeBridge` calls.

### 11. Game-mode measurements

Added to item 1's report (`docs/linux/measurements/`) on the same devices, with a public-domain homebrew ROM, so runs are repeatable and need no commercial game:

| # | Metric | Target (port design §4.5, §9) |
|---|---|---|
| G1 | Game-mode JVM RSS, steady, pause menu opened once | ≤ 250 MB |
| G2 | Game-mode total resident (JVM, host, core, rewind ring) and MemAvailable left | ≤ 900 MB; MemAvailable reported for the ARC-S |
| G3 | Library A press → first game frame (real core) | ≤ 2 s |
| G4 | Quit → interactive library | ≤ 2 s |
| G5 | UI upload and composite time per frame with a pop-up updating at 30 Hz | ≤ 1 frame |
| G6 | Game frame time with the layer invisible vs configured-but-invisible vs absent | no measurable difference |
| G7 | Suspend/resume: 20 cycles mid-game | 20 clean resumes, picture and sound back, no lost save |

## Dependencies

- Item 1: the shell thread, scene host, JVM configuration, `ShellDisplay`, and the contract skeleton (supervisor, start file, lock) this item completes. Item 1's gate must have passed.
- Item 2: the host built for Linux, its surface-handle type and platform split, the SDL2 audio backend, JNI loading, the fake core used in host tests.
- Consumers: item 9 (session logic over this contract; its shared `GameLaunch` fills `extras` and its `GameSession` implements `GameLifecycleHooks`), item 10 (UI drawn into the layer), item 11 (renderer Auto, Vulkan on RK3566, orientation), item 13 (power signals), item 14 (external exit codes).
- PR 1 (73097018): `QuitTo`, `PadKey`, the shared session pieces that exist (`StateFormat`, `SlotDates`).
- thimsy-os: Vulkan off on RK3566 on today's image (`docs/linux/DECISIONS.md:80`, D11), and SDL2 with KMSDRM, GLES and no Vulkan (`thimsy-sdl2.mk:64-79`). Item 15's T3 turns on PanVK and SDL2's Vulkan for Joey64 (Kristopher, 2026-12-21): the ARC devices then exercise the Vulkan surface path, and the GLES path as the fallback; both are tested.

## Risks

- **SDL's GL calls from the emulation thread.** SDL2 expects GL calls on the thread that made the context current; the design keeps every GL call (context creation included) on the emulation thread, and the shell thread never touches GL in game mode. A KMSDRM swap racing SDL's event pump is checked under load (device check 6).
- **CPU raster cost.** A full-screen menu at 1920x1080 is about 8 MB per redraw. Mitigations: dirty tiles, 30 Hz while running, the half-size tier option; G5 measures it on the ARC-S.
- **`VK_KHR_display` behaviour** varies by Mesa driver (swapchain sizes, transforms, present modes), and PanVK's on the ARC's Bifrost GPU has not been run (check 15). `swapWatch`'s fallback to GLideN64 covers the no-swapchain case.
- **Two processes' worth of startup per game.** JVM start sits on the transition path twice per play; class-data sharing (item 1) is the mitigation, G3/G4 measure it.
- **Suspend without notice.** Some firmwares freeze or suspend without a signal; the resume detector catches resume, but nothing can write the recovery state before an unannounced suspend. The timed recovery state (item 9) remains the safety net, as it is for an Android process killed without `onStop`.
- **Shared renderer code.** The UI and rotation passes touch `vk_context.cpp` and `egl_context.cpp`, which Android ships; inert paths and the Android checks below guard it.

## Testing

### Host

- `devtools/ui_layer_test.cpp` (built like `devtools/pace_lead_test.cpp`): acquire never returns the slot being read or the newest one; dirty masks accumulate across skipped frames and clear on take; `setVisible(false)` bumps `gen()`; a producer and a consumer thread under ThreadSanitizer for 100,000 frames see no torn frame (each frame's tiles carry its frame number).
- `linuxApp/src/test/kotlin/com/joeysretro/joey64/linux/game/TileDiffTest.kt`: dirty tiles for one changed pixel, a moved card, an unchanged frame, sizes not a multiple of 64.
- `.../game/OverlayPacerTest.kt` (fake clock): at most 30 renders per second while running, render on every invalidation while paused, none while invisible.
- `.../game/RunContractGameTest.kt`: `next.json` for each kind, the `extras` names round-trip as the Android key strings (after item 9, through the shared `GameLaunch` codec), `result.json` for quit, stuck, crash and start failure; exit-code table.
- `.../game/GameLifecycleTest.kt` (fake host, fake `GameLifecycleHooks` and power seam): every transition in section 9's table; SIGTERM ends in exit 0 after Backgrounded; resume with the menu open stays paused; master loss without suspend goes Detached and back.
- `.../game/GameInputRouterTest.kt`: hotkeys first, capture on and off, pointer hit and miss.
- `linuxApp/src/test/cpp/joey64_run_test.sh`: exit 12 restarts game mode; a crash writes `result.json` and starts the launcher; three launcher crashes in 60 s stop with `last-crash.txt`; a second instance exits 4 and leaves the first running.
- `linuxApp/src/test/cpp/ui_composite_gl_test.cpp` (SDL offscreen driver, Mesa llvmpipe, item 2's fake core): a known game frame plus a known layer reads back as the premultiplied blend, with each look option on and off, with rotation 0, 90, 180, 270.
- `linuxApp/src/test/cpp/ui_composite_vk_test.cpp` (lavapipe, offscreen image in place of a display surface): the same for the Vulkan UI and turn passes.
- Host tests prove protocol and pixels on desktop Mesa only; KMS, Panfrost and `VK_KHR_display` behaviour are device checks (port design §9).

### Device (RG ARC-D and ARC-S; checks 1 to 14 on the GLES path, today's image or Renderer GLideN64; check 15 on the Vulkan path, an ARC image with item 15's T3)

1. From the library, A starts the test ROM in game mode with GLideN64; the log names the GL renderer and the game runs at full speed.
2. Open the pause menu: it draws over the game, moves with the D-pad without lag, and Resume continues; the game was paused underneath.
3. With a shader, sides, the bezel overlay and librashader each on in turn, the menu is drawn on top and unfiltered.
4. A save-state pop-up while running appears, updates and disappears; nothing stays on screen after it.
5. Quit to library returns to the same tile; Quit with Quit to set to exit leaves Joey64; a game started by `joey64 <rom>` returns to the caller.
6. Fast-forward (swap interval 0) and back: no hang; tearing or dropped frames recorded.
7. Presentation timing: refresh and vblank times logged; the commit-to-vblank latch time measured and recorded.
8. Restart now from game settings restarts the game with its state, as on Android.
9. Panel orientation logged; with `JOEY64_ROTATION=90`, game and menu are upright and fill the panel.
10. Kill the game JVM with `SIGKILL` mid-game: the library comes back with the problem pop-up and the recovery offer.
11. Send `SIGTERM` mid-game: Joey64 exits within 5 s; the next start offers the recovery state.
12. Suspend and resume 20 times mid-game and 5 times with the menu open: picture, sound and pad return; the menu stays paused.
13. Unplug and replug headphones (ARC-D/ARC-S where the jack exists): sound continues.
14. G1 to G7 recorded.
15. Vulkan path (ARC with T3, or another Vulkan device): parallel-RDP starts on `VK_KHR_display`, checks 2 to 9 and 12 pass; with a swapchain forced to fail (`N64_SWAP_FAIL_TEST=1`, `vk_context.cpp:493-495`) the game restarts in GLideN64; on an image without T3 the same build plays GLideN64 with item 11's log line.

**Android** (this item changes `vk_context.cpp` and `egl_context.cpp`; on one Vulkan and one GLES-only Android handheld):

1. A parallel-RDP game and a GLideN64 game render as before on one Vulkan device and one GLES-only device from the README's table.
2. Shaders, sides, bezel overlay, colour, sharpening, crop and a librashader preset look as before (screenshots compared with the build before this item).
3. Pause menu, pop-ups and badges unchanged.
4. The pacing log lines (`pacing: ...`, display timing on/unavailable) and the frame-time statistics over a 5-minute play are within run-to-run noise of the previous build.
5. Restart now, Quit to library and a game switch from a frontend work as before.

## Acceptance criteria

- [ ] `joey64_run.c` implements section 1's table, the crash path, the crash-loop guard and the second-instance refusal (exit 4), with its tests passing.
- [ ] Game mode starts and tears down in section 2's order on every exit path, confirmed by log lines.
- [ ] GLideN64 runs on SDL's EGL window and parallel-RDP on `SDL_Vulkan_CreateSurface`; Android's surface code is unchanged.
- [ ] `ui_layer.{h,cpp}`, the GL and Vulkan UI passes and the Linux JNI file exist; the layer composites after look and librashader and before present in both renderers, including the paused redraw and repeat-frame repaint.
- [ ] `present_clock.h` with its DRM implementation feeds the pacing code; GLES pacing matches Android's.
- [ ] `GameLifecycle` implements section 9's table, SIGTERM and master loss, and does each state's work only through `GameLifecycleHooks` (no pause, save or resume logic of its own in `:linuxApp`).
- [ ] `StartRequest` holds only the envelope; the `extras` names are Android's and, once item 9 lands, are read and written only by `GameLaunch`.
- [ ] `egl_context.cpp` and `egl_context_sdl.cpp` take their EGL attributes and ES versions from `egl_config.h`; Android's chosen config and context version are unchanged (Android check 1's log lines).
- [ ] Host tests pass; Linux device checks 1 to 14 pass on both ARC models on the GLES path, and 15 on both models once item 15's T3 image exists; CI passes; Android checks 1 to 5 are recorded when run (plan open question 5: CI is the merge bar).
- [ ] G1 to G7 are in the measurements report, with any missed target stated with its number and tuning.

## Success criteria

- Playing, pausing, restarting and quitting a game on an ARC behaves as it does on an Android handheld, and a crash or a kill loses no more progress than on Android.
- The in-game UI is drawn by the renderers at no cost while hidden, so item 10 only has to draw its screens.
- Suspend and resume mid-game work 20 times in a row.

## Open questions

1. **What SIGTERM does mid-game.** A frontend or firmware closing Joey64 sends SIGTERM. Decided by Kristopher on 2026-12-21: (a), as Android's background-then-kill (`MainActivity.kt:5599-5616`): recovery state and save RAM written (`onPause`/`onStop`), no quit save, and the next start offers to carry on, because the recovery state already covers the play and a closing frontend should not wait for a full quit save on a slow card. The option not taken was (b), as Quit game: the quit save under Settings › Saves' "Save on quit", then exit.

## As built (Linux game session)

- **`linux/game/GameMode.kt`** is the mode: the main thread is the session thread, waits on a lock (not in SDL, whose KMSDRM wait polls every millisecond) and pumps SDL twice a second. The window opens where Android has its surface, before the core loads.
- **Suspend** only pauses and writes (no surface detach); a resume, the lid opening or a power key with no sleep within 3 s goes on. Nothing watches for the DRM master being lost yet.
- **SIGTERM** and SIGINT are taken on their own thread and posted to the session: recovery state, save RAM, core stopped, exit 0. Exit 70 when a save could not be written, so the supervisor can say so. Before the game runs there is nothing to save and the exit is at once.
- **CI** plays: `linuxApp/src/test/e2e/play_test.py` runs `bin/joey64` with the real core, software GL and controllers made with uinput, on a game `make_rom.py` writes, and reads that game's own save to see what reached it.
