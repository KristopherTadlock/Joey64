# Native host on Linux

> Design only. Item 2 of 15 in the Linux port stack (docs/linux/design/00-plan.md). No code in this PR.

## Problem

The C++ host (`libjoey64host.so`, the libretro frontend) and the 7z reader (`libjoey64sevenz.so`) are built only by the NDK for `arm64-v8a`: `app/build.gradle.kts:101` (`ndkVersion = "27.3.13750724"`), `:110` (`abiFilters += "arm64-v8a"`), `:113` (`-std=c++17`, `ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES`), `:180` (`externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }`). The CMake file has no platform branch: one host list of 22 sources (`app/src/main/cpp/CMakeLists.txt:4-26`), `add_subdirectory(third_party/libadrenotools)` (`:28`), and one link line, `android log EGL GLESv3 aaudio dl adrenotools rcheevos miniupnpc natpmp z` (`:60`); the 7z library links `log` (`:75`). `third_party/libadrenotools/CMakeLists.txt:3-5` stops with `FATAL_ERROR` on anything but `CMAKE_ANDROID_ARCH_ABI` arm64-v8a.

What ties the host to Android, file by file (on `refactor/shared-architecture` at 73097018):

| File | Android dependency | Evidence |
|---|---|---|
| `joeylog.h`, `joeylog.cpp` | `#include <android/log.h>`; `__android_log_write` for logcat; `ANDROID_LOG_*` priorities used by every `LOGI`/`LOGE` macro in 20 files | `joeylog.h:6`, `joeylog.cpp:83, 98`; e.g. `audio_out.cpp:11`, `vru.cpp:34` |
| 14 more `.cpp` files | a direct `#include <android/log.h>` beside `joeylog.h` | e.g. `audio_out.cpp:5`, `egl_context.cpp:7`, `hitch_monitor.cpp:8`, `libretro_host.cpp:19` |
| `libretro_host.cpp` | JNI layer `#define JNI(name) Java_com_joeysretro_joey64_NativeBridge_##name` with 97 `JNICALL JNI(...)` entry points; `ANativeWindow_fromSurface`/`_release` for the game surface; `__system_property_get("ro.product.model")` for the netplay name; includes `android/native_window_jni.h`, `sys/system_properties.h`, `adrenotools/driver.h` | `:3112`, `:3341-3362`, `:81`, `:21`, `:55`, `:5` |
| `libretro_host.cpp` | the emulation thread is attached to the JVM for its whole life (`AttachCurrentThread` under its own name) | `:3961-3976` |
| `libretro_host.cpp` | fatal-signal crash flush installs `SIGSEGV`, `SIGBUS`, `SIGILL`, `SIGFPE`, `SIGABRT`, `SIGTRAP` handlers at `loadCore` and chains to the previous one; on Android, ART's signal chain keeps its own faults away from it | `:1600`, `:1659-1670`, `:3335` |
| `achievements.cpp` | `RAJNI(name)` = `Java_com_joeysretro_joey64_achievements_RaBridge_##name`, 17 entry points; `JavaVM` kept at `nativeInit`, `Env` attaches other threads for `serverCall`/`onEvent` | `:440`, `:444-452`, `:75-84` |
| `texpack_build.cpp`, `sevenz_jni.c` | JNI shells: `TexBuild` (4 entries) and `NativeSevenZ` (6 exported, read through a file descriptor the caller keeps open) | `texpack_build.cpp:25, 49, 74, 98`; `sevenz_jni.c:7, 86-87` |
| `egl_context.h/.cpp` | `ANativeWindow*` in `attachWindow`; `eglGetDisplay(EGL_DEFAULT_DISPLAY)`; `ANativeWindow_getWidth` | `egl_context.h:4, 16`; `egl_context.cpp:16, 57-66` |
| `vk_context.h/.cpp` | `VK_USE_PLATFORM_ANDROID_KHR`; `ANativeWindow* window_`; `VK_KHR_android_surface` at instance creation; `vkCreateAndroidSurfaceKHR`; `dlopen("libvulkan.so")`; custom drivers through `adrenotools_open_libvulkan` | `vk_context.h:2, 6, 43, 183`; `vk_context.cpp:29, 44, 100, 287, 461-464, 519` |
| `audio_out.h/.cpp` | AAudio output: builder, data and error callbacks, timestamps, xrun count, buffer growth | `audio_out.h:2, 68, 73`; `audio_out.cpp:41-46, 100-227, 350-369, 553-644` |
| `vru.cpp` | AAudio input at 16 kHz mono with input presets; `dlopen("libvosk.so")` | `vru.cpp:16, 93-118, 141-189, 204` |
| `perf_hint.cpp`, `thermal.cpp` | `dlopen("libandroid.so")` for ADPF and AThermal | `perf_hint.cpp:35`, `thermal.cpp:39` |
| `gpu_clock_pin.cpp`, `gpu_counters.cpp` | KGSL ioctls on `/dev/kgsl-3d0` (Adreno only, dev switches) | `gpu_clock_pin.cpp:13, 27`; `gpu_counters.cpp:13, 35` |
| `libra.cpp` | `dlopen("liblibrashader_capi.so")`; Settings previews make their own EGL pbuffer context on `EGL_DEFAULT_DISPLAY` | `libra.cpp:39, 462-470` |
| `hitch_monitor.cpp` | portable apart from the log include (`SIGPROF`, `ucontext` on aarch64 under `#if defined(__aarch64__)`, `dladdr`) | `hitch_monitor.cpp:8, 290-294, 575-581` |

The Kotlin side declares the natives in four objects, all in `:app` today: `NativeBridge` (`app/src/main/java/com/joeysretro/joey64/NativeBridge.kt`, 97 `external fun`, `System.loadLibrary("joey64host")` at `:7`, `setSurface(surface: Surface?)` at `:159`), `RaBridge` (17 externals, `achievements/RaBridge.kt:611-641`, no `loadLibrary` of its own), `TexBuild` (4, `video/TexBuild.kt:12-34`) and `NativeSevenZ` (5 declared, `launcher/library/NativeSevenZ.kt:26, 104-108`; `sevenz_jni.c:133` also exports `size`, which nothing declares). `:shared` already has the 7z seam the Linux shell needs (`shared/src/jvmCommonMain/.../launcher/library/NativeSevenZReader.kt`: "The shell installs its reader at startup").

Third-party pieces: rcheevos, miniupnpc, libnatpmp and the LZMA SDK are vendored sources (`CMakeLists.txt:30-57, 65-74`); librashader and libvosk are prebuilt Android `.so` files checked by md5 (`app/build.gradle.kts:89-92`), built or fetched by `devtools/build-librashader.sh` (Windows host, NDK, `aarch64-linux-android`, librashader v0.12.1, `:1-5`) and `devtools/fetch-vosk.sh` (vosk-android 0.3.75). The native tests (`devtools/pace_lead_test.cpp`, `save_writer_test.cpp`, `utf16_test.cpp`, `save_host_test.py`) are run by hand; `rewind_test.cpp` is an in-host experiment (`N64_REWIND_TEST`, `libretro_host.cpp:2069-2076`), not a test program. There is no CI for builds or tests (port design §2.6).

On Linux none of this builds, and nothing loads it into a JVM.

## Goal

`app/src/main/cpp` builds for aarch64 Linux, unchanged in place (D11), beside an Android build whose CMake lists, flags and exported symbols do not change. The Linux libraries load into `:linuxApp`'s JVM under the same JNI names, log to the same session file, play sound through SDL2 with the same ring, resampler, rate control, audio sync and stall watchdog as on Android, and are checked by host tests that run on a development machine.

## Shared core and platform layers

The native host is already one portable core (D11): this item keeps every line of `app/src/main/cpp` that is not an operating-system call in one copy built for both platforms, and moves only the OS calls (log output, window handle, audio and microphone devices, the device model) behind small seams whose platform halves are chosen by CMake or `#if defined(__ANDROID__)`. On the Kotlin side the JNI declarations move into the shared core too: `NativeBridge` and the decoding part of `NativeSevenZ` go to `shared/src/jvmCommonMain` under the same class names, so both platforms bind to the same `Java_*` symbols from one declaration list, and each platform keeps only how it hands over a surface or opens a file.

| Piece | Shared core | Android layer | Linux layer | Why platform-specific |
|---|---|---|---|---|
| Host sources (libretro frontend, renderers' post passes, rewind, states, netplay server, achievements, hitch monitor) | the 22 sources of `CMakeLists.txt:4-26`, one tree | the `if(ANDROID)` CMake branch, unchanged | `linux.cmake` (same sources plus four Linux files) | only the build system and link line differ |
| Logging | `joeylog.h`/`joeylog.cpp`: session file, `threadtime` layout, masking, priorities | `platformLogWrite` = `__android_log_write` | `platformLogWrite` = one `write(2, ...)` to stderr | logcat is an Android API |
| Surface handle | `host_window.h` API used by `egl_context.cpp`, `vk_context.cpp`, `libretro_host.cpp`, `libra.cpp` | `HostWindow` = `ANativeWindow`, inline wrappers | `HostWindowOps`, `HostPlatformHooks`, `hostWindowOffscreen` (`host_window_linux.cpp`); KMS surfaces are item 3's | `ANativeWindow` vs SDL/GBM surfaces |
| Audio output | `AudioOut` (ring, resampler, rate control, `render`, `waitForRoom`, watchdog, stats) and `audio_backend.h` | AAudio backend, kept in `audio_out.cpp` under `#if defined(__ANDROID__)` | `audio_out_sdl.cpp` | AAudio vs the SDL2 audio device |
| Microphone | `mic_in.h`, `micFrames` (resampling to 16 kHz), vosk loading in `vru.cpp` | AAudio input under `#if defined(__ANDROID__)` | `mic_in_sdl.cpp` | capture device API |
| Device model (netplay name) | the `N64_NETPLAY_NAME` override and the name's use | `__system_property_get("ro.product.model")` | `hostDeviceModel()` in `host_platform_linux.cpp` | system property vs device tree and DMI |
| JVM thread attach, crash flush | `libretro_host.cpp` | `AttachCurrentThread`; ART's signal chain | `AttachCurrentThreadAsDaemon`; flush only with `libjsig` | ART vs HotSpot |
| Vulkan loader and drivers | `vk_context.cpp` (instance, swapchain, retry) | `libvulkan.so`, adrenotools custom drivers | `libvulkan.so.1`, no custom drivers | library names; adrenotools is Android-only (D6) |
| ADPF, thermal, KGSL readers | `perf_hint.cpp`, `thermal.cpp`, `gpu_clock_pin.cpp`, `gpu_counters.cpp`, built unchanged on both | work | inert (their `dlopen`/`open` fails) | nothing platform-specific in the source |
| 7z reader | `sevenz_jni.c` and the LZMA SDK; Kotlin `NativeSevenZ` (library load, permits, gate, entry loop, externals) in `jvmCommonMain` | `NativeSevenZAndroid.kt` in `:app`: opens a `ParcelFileDescriptor` and calls `open(fd)` | `openPath` (C, compiled on Linux only) and `LinuxSevenZ.install()` in `:linuxApp` | SAF descriptors vs plain paths |
| Kotlin JNI declarations | `NativeBridge` in `jvmCommonMain`, same package and names | calls `setSurface(Surface)` | calls `setSurfaceHandle(Long)` | the surface object only |
| `RaBridge`, `TexBuild` | names and signatures kept; their moves are items 12 and 11 | as today | as today | nothing in this item |
| Third-party libraries | vendored rcheevos, miniupnpc, libnatpmp, LZMA SDK, one copy | prebuilt Android librashader and libvosk, libadrenotools | cross-built librashader, vosk's Linux aarch64 release, sysroot SDL2/EGL/zlib | ABI and C library |
| Host tests and fake core | `pace_lead`, `save_writer`, `utf16`, `save_host`, `rewind_test_main`, `joeylog_test`, `audio_out_test`, the fake core: they test the shared native code for both platforms | none | `audio_sdl_test`, `mic_sdl_test`, `check-elf.py`, `HostLoadTest` | SDL devices and ELF checks exist only on Linux |
| Build scripts, toolchain, CI | none | Gradle `externalNativeBuild` | toolchain file, sysroot, `build-host.sh`, fork CI job | toolchain |

Shared-core share: by section 1's file list and the moves in section 8, an estimate of about 450 lines of new or moved shared code (`host_window.h`'s common API, `audio_backend.h`, `render()` and `micFrames` lifted out of their Android callbacks, the 363-line `NativeBridge.kt` moved, the decoding half of `NativeSevenZ.kt` moved) against about 900 lines of platform code (four Linux `.cpp` files, `linux.cmake`, the `#if defined(__ANDROID__)` lines, the two 7z openers), plus the build scripts. The 19,775-line host itself stays one shared tree.

## Scope

- The CMake platform branch, a Linux toolchain file and sysroot, the glibc baseline, and build scripts for a cross build from a dev machine.
- Per-file portability: logging shim, surface-handle type and platform hooks (the type only; KMS surfaces are item 3), `AudioBackend` seam with an SDL2 backend, microphone seam with SDL capture, the small changes in `libretro_host.cpp`, `vk_context.cpp`, `libra.cpp`, `sevenz_jni.c`.
- JNI loading on the JVM: the naming decision, `NativeBridge` and the decoding half of `NativeSevenZ` moved to `shared/src/jvmCommonMain` under their names, the Linux surface entry, the Linux 7z opener, a JNI symbol check.
- Third-party libraries for Linux: vendored sources, librashader cross-built for `aarch64-unknown-linux-gnu`, libvosk from vosk-api's Linux aarch64 release, SDL2, Mesa EGL/GLES and zlib from the sysroot.
- Host tests in CTest, a fake libretro core for headless tests (reused by items 3 and 9), an ELF check, and fork-only jobs in item 1's CI workflow (open question 1, decided).

## Not in scope

- Creating KMS/SDL surfaces, `VK_KHR_display`, the GBM EGL display, presentation timing, and the game-mode process and its `exec` line: item 3. Item 2 gives item 3 the `HostWindow` type and the hooks to fill.
- The UI overlay texture composited over the game: item 3.
- VRU feature completion (model paths, settings rows, microphone choice) and thermal, battery and performance readings from sysfs: item 13.
- RetroAchievements' HTTP transport on the JVM and the Linux `RaBridge`: item 12. Netplay rooms and LAN discovery: item 12 (this item only builds `netplay_server.cpp` and `upnp.cpp`).
- The texture-pack helper process and its `TexBuild` declaration: item 11. librashader's presets and previews working on Panfrost GLES, renderer Auto, the GPU driver rows hidden on Linux (D6): item 11.
- Library scanning behaviour around the native 7z reader: item 7.
- The tarball layout, `java.library.path`, the launch script's environment, licences for librashader and libvosk, building and recording the bundled core (joey64-core, plan open question 4, which amends D2; the stock core as the fallback build): item 14. thimsy-os's package: item 15.

## Proposed design

### 1. CMake platform branch

`app/src/main/cpp/CMakeLists.txt` keeps every current line. The Android-only lines move inside `if(ANDROID)` blocks, in place and without a character changed: the host list (`:4-26`), `add_subdirectory(third_party/libadrenotools)` (`:28`), the link line (`:60`) and `target_link_libraries(joey64sevenz log)` (`:75`). The vendored third-party blocks (`:30-57`, `:65-74`), `target_include_directories` (`:59`) and `-O2` (`:63`) stay outside the branch, as they are. Gradle's `externalNativeBuild` (`app/build.gradle.kts:101-113, 180`) is not touched.

The `else()` branch includes `linux.cmake` (new, beside `CMakeLists.txt`), which:

- adds `joey64host` with the same 22 sources plus four Linux files: `host_window_linux.cpp`, `audio_out_sdl.cpp`, `mic_in_sdl.cpp`, `host_platform_linux.cpp`. `perf_hint.cpp`, `thermal.cpp`, `gpu_clock_pin.cpp` and `gpu_counters.cpp` are built unchanged: their `dlopen("libandroid.so")` or `open("/dev/kgsl-3d0")` fails on Linux and each already does nothing in that case (`perf_hint.h`: "Does nothing where the API is missing"; `thermal.h`: `text()` is "" "when the API is missing"; `gpu_clock_pin.h`, `gpu_counters.h`: "Does nothing on non-Adreno devices"). `kgsl.h` needs only `linux/types.h` and `linux/ioctl.h`. No `#ifdef` is added to them.
- links `Threads::Threads ${CMAKE_DL_LIBS} SDL2::SDL2 EGL GLESv2 ZLIB::ZLIB rcheevos miniupnpc natpmp` (Mesa ships the GLES 3 entry points in `libGLESv2`); Vulkan is headers only (`VK_NO_PROTOTYPES`, `vk_context.h:3`), no loader link.
- sets `-O2`, `-fPIC`, C++17, `-Wl,--no-undefined`, `-Wl,-rpath,'$ORIGIN'` with `--enable-new-dtags` (so `dlopen` of librashader and libvosk finds them beside the host), `-static-libstdc++ -static-libgcc` (the only C/C++ runtime assumed from the system is glibc, as port design §7.7 assumes).
- builds `joey64sevenz` from the same list, linking nothing.
- takes the JNI headers from the build JDK (`JOEY64_JNI_INCLUDE`, default `$JAVA_HOME/include` and `include/linux`); only headers, no `libjvm` link.
- options: `JOEY64_HOST_TESTS` (adds `devtools/hosttest` to CTest), `JOEY64_HOST_TEST_HOOKS` (the test-only JNI entry in section 10; OFF in release builds).

The rule that keeps Android byte-identical in its build inputs: no new file goes into the Android list, no flag changes; Android code that has to differ stays in its current file under `#if defined(__ANDROID__)`, and Linux code lives in the four new files or under `#else`.

### 2. Toolchain, sysroot and glibc baseline

- **Compiler.** The code builds warning-clean (host files; third party keeps `-w`) with GCC 12 or newer and clang 15 or newer. The reference cross build uses GCC (`aarch64-linux-gnu-g++`), the compiler thimsy-os builds packages with (GCC 14, thimsy-os `linux/configs/fragments/common.fragment:23-32`); the native test build uses clang, the compiler family the NDK uses, so both see the code.
- **Toolchain file.** `devtools/linux/aarch64-linux-gnu.cmake`: `CMAKE_SYSTEM_NAME Linux`, `CMAKE_SYSTEM_PROCESSOR aarch64`, `CMAKE_SYSROOT $ENV{JOEY64_SYSROOT}`, find-root modes set to the sysroot.
- **Sysroot.** `devtools/linux/make-sysroot.sh` unpacks pinned arm64 packages from a dated Debian snapshot (glibc, `libsdl2-dev`, `libegl-dev`, `libgles-dev`, `zlib1g-dev`, Khronos Vulkan headers) into `build/sysroot-aarch64/`, each with its sha256. The sysroot's glibc is the baseline: the binaries run on that glibc or newer.
- **Baseline.** Pinned to the oldest glibc among the images item 14 names as targets (open question 3). The host needs at least 2.30 (`gettid`, used in `joeylog.cpp:107`, `libretro_host.cpp:1373` and elsewhere). Until item 14 names the range, the working baseline is glibc 2.31 (open question 3, decided).
- **Scripts.** `devtools/linux/build-host.sh native|aarch64` configures and builds into `build/linux-<arch>/host/` (`libjoey64host.so`, `libjoey64sevenz.so`); `native` adds `JOEY64_HOST_TESTS=ON` and runs CTest.

### 3. Logging shim

`joeylog.h` becomes the shim: on Android it includes `<android/log.h>` as today; elsewhere it defines the same priorities with Android's values (`ANDROID_LOG_UNKNOWN` 0 to `ANDROID_LOG_SILENT` 8), so the `LOGI`/`LOGE` macros and `joeyLog(ANDROID_LOG_INFO, ...)` calls compile unchanged. The 14 direct `#include <android/log.h>` lines are deleted; each of those files includes `joeylog.h` first (checked: `audio_out.cpp:1`, `hitch_monitor.cpp:7`, `libretro_host.cpp:3`, ...), so Android's preprocessed text is the same.

In `joeylog.cpp` the two `__android_log_write` calls (`:83`, `:98`) go through a file-local `platformLogWrite(prio, tag, msg)`: Android, `__android_log_write`; Linux, one `write(2, ...)` of `"<P>/<tag>: <msg>\n"` to stderr (one syscall, so `joeyLogRaw` stays async-signal-safe), which the launcher's log keeps. The session file format (`joeylog.cpp:106`, logcat `threadtime` layout), the address masking and `N64_LOG_ERR` are unchanged. `JOEY64_LOG_STDERR=0` silences the stderr copy.

### 4. Surface handle and platform hooks

New header `host_window.h`:

```cpp
#if defined(__ANDROID__)
#include <android/native_window.h>
using HostWindow = ANativeWindow;            // Android: today's type, nothing else changes
#else
struct HostWindowOps {
    int (*width)(void* user);
    int (*height)(void* user);
    EGLSurface (*eglSurface)(void* user, EGLDisplay, EGLConfig);       // EGL_NO_SURFACE on failure
    VkResult (*vkSurface)(void* user, VkInstance, PFN_vkGetInstanceProcAddr, VkSurfaceKHR*);
    void (*release)(void* user);             // the last reference went
};
struct HostWindow;                            // refcounted {ops, user}
HostWindow* hostWindowCreate(const HostWindowOps*, void* user);    // item 3 calls this
HostWindow* hostWindowOffscreen(int w, int h);                      // EGL pbuffer, tests and headless use
struct HostPlatformHooks {                    // process-wide, set once before loadCore (item 3)
    EGLDisplay (*eglDisplay)();               // default: eglGetDisplay(EGL_DEFAULT_DISPLAY)
    const char* const* (*vkInstanceExtensions)(uint32_t* n);   // default: VK_KHR_surface only
};
void hostSetPlatformHooks(const HostPlatformHooks&);
#endif
void hostWindowAcquire(HostWindow*); void hostWindowRelease(HostWindow*);
int hostWindowWidth(HostWindow*); int hostWindowHeight(HostWindow*);
EGLDisplay hostEglDisplay();
```

The display and instance extensions are process-wide because `EglContext::init` and the Vulkan instance are made before any window exists (`egl_context.cpp:16-38`, `vk_context.cpp:287`). On Android the functions are inline wrappers of `ANativeWindow_acquire/_release/_getWidth/_getHeight` and `eglGetDisplay(EGL_DEFAULT_DISPLAY)`.

Users: `ANativeWindow*` becomes `HostWindow*` in `egl_context.h:16`, `vk_context.h:43, 183`, `libretro_host.cpp:316`; `ANativeWindow_release` at `libretro_host.cpp:3346` and `ANativeWindow_getWidth/Height` at `egl_context.cpp:66` and `vk_context.cpp:519-520` become the `hostWindow*` calls; `eglGetDisplay(EGL_DEFAULT_DISPLAY)` at `egl_context.cpp:16` and `libra.cpp:462` becomes `hostEglDisplay()`. Under `#else`: `EglContext::attachWindow` asks `ops->eglSurface` instead of `eglCreateWindowSurface` (`egl_context.cpp:64`); `VkContext::attachWindow` asks `ops->vkSurface` instead of `vkCreateAndroidSurfaceKHR` (`vk_context.cpp:461-464`); instance creation takes the hook's extension list instead of `VK_KHR_android_surface` (`:287-291`). `VK_USE_PLATFORM_ANDROID_KHR` (`vk_context.h:2`) and `X(vkCreateAndroidSurfaceKHR)` in `VK_FUNCS` (`vk_context.cpp:29`) are defined only on Android.

`hostWindowOffscreen` is item 2's only Linux window: an EGL pbuffer of the given size, no Vulkan surface (`vkSurface` answers `VK_ERROR_EXTENSION_NOT_PRESENT`). `present` on it swaps a pbuffer, which is a no-op, and `captureFrame` reads the FBO as on Android.

### 5. Audio: the AudioBackend seam and the SDL2 backend

New header `audio_backend.h`; the device-facing calls in `AudioOut` move behind it, and everything else stays in `audio_out.cpp` for both platforms:

```cpp
class AudioBackend {
public:
    struct Opened { int rate; int burstFrames; std::string describe; };
    virtual ~AudioBackend() = default;
    virtual bool open(bool plain, Opened& out) = 0;   // stereo float at the device's rate; callbacks call render()
    virtual void start() = 0;
    virtual void pause(bool p) = 0;
    virtual void close(bool broken) = 0;              // endStream's pause-then-stop logic stays in the AAudio one
    virtual int xruns() = 0;                          // -1: the backend has no count
    virtual bool growBuffer() = 0;                    // AAudio: +1 burst (audio_out.cpp:363-369); SDL: false
    virtual double latencyMs() = 0;                   // -1: unknown
    virtual bool lostNow() = 0;                       // polled by keepAlive
    virtual int stateCode() = 0;                      // for the stall log line (audio_out.cpp:266-267)
};
std::unique_ptr<AudioBackend> makeAudioBackend(AudioOut&);
```

The callback body of `AudioOut::cb` (`audio_out.cpp:553-644`: underrun counting, fade, resume drop and crossfade, gain, mono, capture) becomes `int AudioOut::render(float* out, int frames)`, called by both backends; it returns "stop" only for the `N64_AUDIO_STALL_TEST` switch (`:565`). `openStream`'s policy (`:124-227`: start target by latency mode, run-ahead, timed pacing, bursts; ring size; dev switches) stays common and reads `Opened.rate` and `Opened.burstFrames` instead of the AAudio getters. The AAudio backend (builder, `onError`, timeouts to plain mode, exclusive sharing, `setBufferSizeInFrames`) stays in `audio_out.cpp` under `#if defined(__ANDROID__)`.

The SDL backend (`audio_out_sdl.cpp`):

- `SDL_InitSubSystem(SDL_INIT_AUDIO)` on first open; `SDL_OpenAudioDevice(nullptr, 0, want, have, SDL_AUDIO_ALLOW_FREQUENCY_CHANGE)` with `AUDIO_F32SYS`, 2 channels, 48000 Hz asked, the device's answer used as `rate` (Android also takes the device's rate, `audio_out.cpp:104, 124`). `want.samples`: 256 for Latency Low, 512 for Auto and Safe; `burstFrames = have.samples`. These are starting values, measured on the ARC in device check 4.
- The SDL callback calls `render()`. `xruns()` is -1, so `takeStats` skips the buffer growth and keeps the ring target growth (underruns are counted in `render`, `audio_out.cpp:593-596`), as on a stream with no xrun count. `latencyMs()` is -1 (SDL2 has no presentation timestamp), as Android returns when AAudio has none (`:353`). The plain-mode fallback does not exist (it answers AAudio timeouts only).
- Loss: SDL2 has no error callback. `keepAlive` (`:254`) asks `lostNow()`, which reads `SDL_GetAudioDeviceStatus(dev) == SDL_AUDIO_STOPPED` while not paused; it then sets `lost_`, and the existing `reopenIfLost` (`:73-99`) closes and opens the default device again, one try a second. The stall watchdog (`kStallNs` 500 ms, `audio_out.h:98`) works unchanged: `render` stamps `cbNs_`.

Who blocks whom (the sync design port design §7.3 asks for):

| Thread | Waits for | Bound | Android today |
|---|---|---|---|
| Emulation, `waitForRoom` | the SDL audio thread to drain the ring below target plus one frame | 100 ms (`audio_out.cpp:318`) | same, AAudio's callback thread |
| Emulation, `push` on a full ring | the SDL audio thread | 2000 waits of 250 µs, then drops until it moves (`:435`) | same |
| SDL audio thread, `render` | nothing: no lock, no allocation, no log | none | same (`cb`) |
| UI thread, `setPaused` | `SDL_PauseAudioDevice` takes SDL's device lock, held during one callback | one buffer (5-11 ms) | `AAudioStream_requestPause` does not wait |
| Emulation, reopen or close | `SDL_CloseAudioDevice` joins the audio thread | one callback | `AAudioStream_close` |

Rules: the emulation thread never calls `SDL_LockAudioDevice`; `render` never calls into SDL; open and close happen only on the emulation thread (or `close()` under `streamMutex_` as today). A device rate change on reopen recomputes `baseStep_` as Android's reopen does (`:125-126`). Headphone jacks: on ALSA-only images (thimsy-os builds SDL2 with ALSA and no PulseAudio or PipeWire, thimsy-os `linux/package/thimsy-sdl2/thimsy-sdl2.mk:88-93`) a jack switches the mixer and the PCM stays open, so nothing happens here; where the backend reports the device gone, the reopen above picks the new default.

One SDL in the process: the host links the system `libSDL2-2.0.so.0`, the same one item 1's shell loads. Neither bundles its own.

### 6. Microphone seam

New header `mic_in.h`: `bool micOpen(int wantRate, int preset, void (*frames)(const int16_t*, int), int& gotRate)` and `void micClose()`. The body of `onAudio` (`vru.cpp:98-118`, resampling to 16 kHz into `g_audio` under `g_lock`) becomes `micFrames(const int16_t*, int)`, called by both backends. The AAudio code (`vru.cpp:141-189`, presets `:93-95`) stays under `#if defined(__ANDROID__)`. `mic_in_sdl.cpp` opens the default capture device (`iscapture` 1, `AUDIO_S16SYS`, mono, 16000 asked, frequency change allowed) and logs that input presets do not apply. `dlopen("libvosk.so")` (`vru.cpp:204`) is unchanged; RUNPATH `$ORIGIN` finds it beside the host. Which microphone, the model download and the settings rows are item 13's.

### 7. Smaller per-file changes

| Where | Change on Linux | Android |
|---|---|---|
| `libretro_host.cpp:80-81` netplay name | `hostDeviceModel()` (`host_platform_linux.cpp`): `/sys/firmware/devicetree/base/model`, else `/sys/class/dmi/id/product_name`, else the host name; `N64_NETPLAY_NAME` still wins | unchanged under `#ifdef` |
| `libretro_host.cpp:5, 21, 55` includes | `adrenotools/driver.h` (unused in this file), `native_window_jni.h`, `system_properties.h` under `#ifdef` | same includes |
| `libretro_host.cpp:3341-3362` `setSurface` | body becomes `setPendingWindow(HostWindow*)`; Linux entry `JNI(setSurfaceHandle)(JNIEnv*, jobject, jlong)` takes the pointer from `hostWindowCreate`/`hostWindowOffscreen` and keeps the 500 ms let-go wait | `JNI(setSurface)` converts with `ANativeWindow_fromSurface` and calls the same helper |
| `libretro_host.cpp:3974` JVM attach | `AttachCurrentThreadAsDaemon`, same name: HotSpot's `DestroyJavaVM` waits for attached non-daemon threads, so a shell whose `main` returns would hang on a running game | `AttachCurrentThread` as today |
| `libretro_host.cpp:1659` crash flush | installed only when HotSpot's `libjsig.so` is loaded (`dlsym(RTLD_DEFAULT, "JVM_begin_signal_setting")`), else logged "crash flush off: no libjsig" | as today |
| `vk_context.cpp:43-46` | `dlopen("libvulkan.so.1")` (runtime images have no `libvulkan.so` link); failure is "cannot load libvulkan.so.1" and Vulkan is unavailable | `libvulkan.so` |
| `vk_context.cpp:55-105` custom drivers | `openDirect` and `adrenotools_open_libvulkan` under `#ifdef`; on Linux `customLibrary()` returns null (no driver rows, D6) | as today |
| `libra.cpp:39` | name unchanged; found through RUNPATH | as today |
| `sevenz_jni.c` | new `Java_..._NativeSevenZ_openPath(JNIEnv*, jclass, jstring)`: `open(O_RDONLY | O_CLOEXEC)`, the archive owns the fd and `close` closes it (the JVM has no public way to hand over a raw fd) | `openPath` not compiled |
| `texpack_build.cpp`, `achievements.cpp`, `hitch_monitor.cpp`, `netplay_server.cpp`, `upnp.cpp`, `rewind.cpp`, `state_ring.cpp` | only the log include | none |

Why `libjsig`: ART's signal chain passes an app's handler only the faults ART does not claim. HotSpot uses `SIGSEGV` for its own null checks and safepoint polls and gives the same chaining only when `libjsig.so` is preloaded (HotSpot's documented signal-chaining facility). Without it the flush would run, and use up its once-per-process flag, on the JVM's first harmless fault. Item 3's `exec` line and item 14's launch script set `LD_PRELOAD=<jre>/lib/libjsig.so`; parallel-RDP's own `SIGSEGV` handler (`libretro_host.cpp:1593`) chains through it the same way.

### 8. JNI loading from the JVM

Decision: **the same `Java_*` names, linked by the JVM's default lookup; no `RegisterNatives`.** JNI is not Android-specific; only `ANativeWindow_fromSurface` is. Keeping the names needs no table of 120-odd method signatures in C++, no `JNI_OnLoad`, and no change to Android's linking. `RegisterNatives` would only help if Linux needed other class names, and nothing does. The port design's worry, a silent link failure (§4.6), is closed by `devtools/jni_symbols_test.py` (section 10) instead.

What this requires on the Kotlin side:

- `com.joeysretro.joey64.NativeBridge` with the same 97 declarations, moved in this item from `app/src/main/java/com/joeysretro/joey64/NativeBridge.kt` to `shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/NativeBridge.kt`, same package, same object name, same `init { System.loadLibrary("joey64host") }`, so both platforms bind the same `Java_com_joeysretro_joey64_NativeBridge_*` symbols from one list (this replaces the Linux copy the earlier draft defaulted to; open question 2). JNI short names carry no parameter types, so `setSurface` is declared `external fun setSurface(surface: Any?)` and still binds to the Android entry; Android's two callers (`MainActivity.kt:2458`, `:4528`) pass a `Surface` or null and compile unchanged. Linux adds `external fun setSurfaceHandle(handle: Long)`; each platform calls only its own (the other is not exported there and would throw `UnsatisfiedLinkError`). Order with item 9: item 2 moves the object unchanged; item 9 then builds on it, adding the shared `GameHost` interface that `NativeBridge` implements and the `HostLibrary` seam that replaces the `init` block's `System.loadLibrary` (`09-game-session.md` §2), with no second move.
- `com.joeysretro.joey64.launcher.library.NativeSevenZ` moves to `shared/src/jvmCommonMain/.../launcher/library/NativeSevenZ.kt` under the same name, holding everything in today's file that is not Android (`app/.../launcher/library/NativeSevenZ.kt:19-108` less the two `ParcelFileDescriptor` readers at `:52-57`): `System.loadLibrary("joey64sevenz")`, the permit rule from `/proc/meminfo` (`:31-41`), the gate, the entry loop of `decode` (`:59-84`) taking an opener `() -> Opened` (a native handle plus what to close after it), `ByteBufferInput`, and the externals `open`, `openPath`, `count`, `name`, `extract`, `close`. The platform layers keep only the opener: Android's `NativeSevenZAndroid.kt` in `:app` (same package) supplies `read(resolver, uri, take)` and `read(file, take)` as today, opening a `ParcelFileDescriptor` and calling `open(it.fd)`, so `LibraryScanner.kt:320` and `JLog.kt:30` compile unchanged; Linux's `LinuxSevenZ.kt` in `:linuxApp` calls `openPath(file.path)` and has `install()`, which sets `NativeSevenZReader.reader`; the shell calls it at startup. One copy of the permit rule and the entry loop replaces the Linux copy the earlier draft had.
- `RaBridge` (item 12) and `TexBuild` (item 11) keep their exact package and class names and external signatures on Linux. `RaBridge` relies on `NativeBridge` having loaded the library, on Linux as on Android.
- `System.loadLibrary` finds the libraries on `java.library.path` (item 14's launch script; `-Djava.library.path=build/linux-<arch>/host` for development).

### 9. Third-party dependencies for Linux

| Library | Linux source | Notes |
|---|---|---|
| rcheevos, miniupnpc, libnatpmp, LZMA SDK | vendored, built as on Android (`CMakeLists.txt:30-57, 65-74`) | miniupnpc's `_BSD_SOURCE _DEFAULT_SOURCE _XOPEN_SOURCE=600` are glibc-correct already |
| librashader | `devtools/linux/build-librashader.sh`: same version as Android (v0.12.1), `cargo build -p librashader-capi --target aarch64-unknown-linux-gnu --no-default-features --features runtime-vulkan,runtime-opengl`, linker `aarch64-linux-gnu-gcc --sysroot`, `-static-libstdc++`, the same `--remap-path-prefix` set as `devtools/build-librashader.sh:22-31`; output `build/linux-aarch64/lib/liblibrashader_capi.so` with its sha256 recorded | not committed, like Android's |
| libvosk | `devtools/linux/fetch-vosk.sh`: the newest `vosk-linux-aarch64-<ver>.zip` from vosk-api's releases, version and sha256 pinned in the script, `libvosk.so` checked by md5 as `fetch-vosk.sh` does | its glibc floor is checked by `check-elf.py` against the baseline |
| SDL2, EGL, GLESv2, zlib | the sysroot (system libraries on the device) | minimum versions recorded for item 14's probe; thimsy-os ships SDL2 2.32.10 |
| Vulkan headers | Khronos Vulkan-Headers in the sysroot | no loader link; `libvulkan.so.1` is `dlopen`ed |
| libadrenotools | not built on Linux | Android-only (D6) |

### 10. Host tests and the fake core

All under `devtools/hosttest/` (CTest, added when `JOEY64_HOST_TESTS=ON`), run by `build-host.sh native`:

- Existing, wired in unchanged: `pace_lead_test` (`devtools/pace_lead_test.cpp`), `save_writer_test` (`devtools/save_writer_test.cpp`, a temporary directory as argument), `utf16_test` (`devtools/utf16_test.cpp`), `save_host_test` (`python3 devtools/save_host_test.py`, which builds its own C++ with the host compiler).
- `rewind_test_main.cpp`: drives `RewindTest::frame` (`rewind_test.cpp`) over a synthetic 4 MB state for 600 frames (no crash, packed sizes logged), and `Rewind` (`rewind.cpp`): record 200 moments of a changing state, step back through all of them and compare each byte, the memory cap drops the oldest, `clear` empties.
- New: `joeylog_test.cpp`, `audio_out_test.cpp`, `audio_sdl_test.cpp`, `mic_sdl_test.cpp`, `host_jvm_test` (Kotlin), `jni_symbols_test.py`, `devtools/linux/check-elf.py` (named with what they check under Testing).

The fake core (`devtools/hosttest/fakecore/fake_core.c`, built as `libjoey64_fakecore.so`, reused by items 3 and 9): the libretro API at the version the host uses; asks `RETRO_ENVIRONMENT_SET_HW_RENDER` for `RETRO_HW_CONTEXT_OPENGLES3` (or Vulkan with `FAKECORE_HW=vulkan`); each `retro_run` clears the host's framebuffer to a colour from the frame number and calls the video callback with `RETRO_HW_FRAME_BUFFER_VALID` at 320x240; sends a 440 Hz sine at 44100 Hz through `audio_sample_batch`; polls input and exposes the last state in its save RAM; serializes a 64 KB state with a frame counter; 2 KB save RAM; `FAKECORE_STALL_MS` holds a frame (stuck-core paths), `FAKECORE_THREAD=1` starts a worker thread from `retro_run` (thread-name checks). It accepts any file as its game. `N64_CRASH_TEST` already crashes from the host side (`libretro_host.cpp:2071-2075`).

`JOEY64_HOST_TEST_HOOKS` adds one Linux-only entry, `Java_com_joeysretro_joey64_linux_HostTestHooks_offscreenSurface(JNIEnv*, jclass, jint, jint)`, returning `hostWindowOffscreen` as a `jlong`, so a JVM test can attach a window without item 3.

### 11. Fork-only CI jobs

Two jobs added to the fork's `.github/workflows/ci.yml`, the workflow item 1 adds and the merge bar for every PR in this stack (plan open question 5, decided: CI is enough), so the Linux host build runs on the same pushes and pull requests as the `:app` and `:linuxApp` builds (open question 1, decided: a fork-only workflow). Both jobs carry `if: github.repository == 'KristopherTadlock/joey64'`:

- `test` on `ubuntu-24.04`: clang, CMake, Ninja, SDL2, Mesa (llvmpipe), JDK as item 1 pins; `build-host.sh native`; CTest with `SDL_AUDIODRIVER=disk` and `EGL_PLATFORM=surfaceless`; `:linuxApp` host test.
- `cross`: `gcc-aarch64-linux-gnu`, the sysroot from `make-sysroot.sh` (cached by its pin), `build-host.sh aarch64`, then `jni_symbols_test.py` and `check-elf.py` on the aarch64 libraries. librashader's Rust build runs only when its pin changes (cached artifact).

The jobs are not part of what goes upstream: the upstream variant of this stack drops them (port design §9: "These PRs should not smuggle in a CI system"). `devtools/linux/check.sh` runs the same steps locally.

### 12. Keeping Android unchanged

- `devtools/linux/compare-android-so.sh <before.apk> <after.apk>`: `nm -D --defined-only` and `readelf -d` (NEEDED, SONAME) of `libjoey64host.so` and `libjoey64sevenz.so` must be identical.
- The CMake diff for Android is only the `if(ANDROID)`/`else()`/`endif()` lines; the Gradle files are untouched.
- Android-compiled source changes are type renames that resolve to the same types (`HostWindow` is `ANativeWindow`), deleted redundant includes, the `#ifdef` lines, and two moves of code into helpers (`render`, `setPendingWindow`, `micFrames`); they are covered by the Android device checks.
- Android's Kotlin changes are two moves into `shared/src/jvmCommonMain` under unchanged names (`NativeBridge`, the decoding half of `NativeSevenZ`) and the new `NativeSevenZAndroid.kt` holding the two `ParcelFileDescriptor` readers; `:app` compiles against them without call-site edits.

## Dependencies

- PR 1 (`refactor/shared-architecture`): `:shared` and its `jvmCommonMain` source set (where `NativeBridge` and `NativeSevenZ` move), `NativeSevenZReader`, `JLog`.
- Item 1: `:linuxApp` exists, the JDK version, the shell's SDL2 (the same system library, one copy in the process), the development `java.library.path`.
- Item 3 builds on this item's `HostWindow`, `HostPlatformHooks` and fake core; item 9 on the fake core and on the shared `NativeBridge` (its `GameHost` interface and `HostLibrary` seam); item 11 on the librashader build; item 13 on the mic seam and vosk; item 14 packages the outputs and sets `LD_PRELOAD` for `libjsig`.
- thimsy-os facts: GCC 14 with a Buildroot glibc toolchain (`common.fragment:23-32`); SDL2 2.32.10 with KMSDRM, ALSA, no Vulkan, no PulseAudio or PipeWire (`thimsy-sdl2.mk:25, 64-93`); Mesa Panfrost with EGL, GLES and GBM and no Vulkan driver (`gpu-panfrost.fragment:1-11`, thimsy-os D11). Vulkan is off on today's image and planned: Kristopher decided on 2026-12-21 to plan for Vulkan on RK3566, and item 15's T3 adds PanVK, the Vulkan loader and SDL2's Vulkan for Joey64 (item 11 owns the renderer choice). Nothing in this item depends on which image it runs on.

## Risks

- **Signal chaining.** Without `libjsig` preloaded the crash flush is off on Linux (logged). If a launch path forgets it, saves still go through the normal writer; only the crash-time copy is lost. Device check 8.
- **Audio latency.** SDL2 over ALSA has no exclusive low-latency path; device latency is at least two periods. Settings copy must not promise Android's numbers (port design §7.3). Low (256 frames) may underrun on the ARC-S; check 4 measures it.
- **Thread names and priority.** `coreWorkerThreads` finds the core's threads by the process name (`libretro_host.cpp:1937-1956`); under HotSpot the main thread is named `java` and other threads carry JVM names, so the found set may differ (inferred). The fake core's `FAKECORE_THREAD` check shows what it finds; affinity and priority features degrade, they do not fail. `setpriority(-19)` (`:1963-1969`) needs privilege on Linux and logs its failure; item 14's probe reports it.
- **Prebuilt binaries and the baseline.** libvosk's release and librashader's Rust build may need a newer glibc than the baseline; `check-elf.py` fails the build if so.
- **GCC on clang-only code.** The host has only been built by the NDK's clang; GCC may warn or differ on undefined behaviour. The CI builds both.
- **Android churn.** Small edits in Android-compiled files; mitigated by the symbol comparison and the Android device checks.
- **Declaration drift.** With `NativeBridge` and `NativeSevenZ` in `jvmCommonMain` there is one declaration list for both platforms, so the lists cannot drift; `jni_symbols_test.py` still compares that list with the Linux library and the Android `.so`.
- **Kotlin moves on Android.** Moving `NativeBridge.kt` and the decoding half of `NativeSevenZ.kt` changes which module compiles them, not their names, so the JNI symbols and Android's callers are unchanged; Android checks 2 and 8 cover the game path and the 7z read.

## Testing

### Host

All run on a development machine (`devtools/linux/build-host.sh native`, then CTest; the JVM test by Gradle):

- `pace_lead_test`, `save_writer_test`, `utf16_test`, `save_host_test`: their existing checks, now in CTest, exit code 0.
- `rewind_test_main.cpp`: `Rewind` round trip byte-exact over 200 moments, memory cap, `clear`; `RewindTest` runs 600 frames.
- `joeylog_test.cpp`: a line in the session file has the `threadtime` layout of `joeylog.cpp:106`; `8.8.8.8` becomes `<public address>`, `192.168.1.5` and `E031.41.03.44` stay; `joeyLogRaw` reaches the file; the stderr line is written once per log call.
- `audio_out_test.cpp` (a fake `AudioBackend`, the test pumps `render`): 1 s of 44100 Hz input gives 48000 ± 1 output frames; `waitForRoom` returns at once at or below target plus one frame and waits while above, at most 100 ms; with `render` stopped, `push` gives up after about 0.5 s and recovers when it runs again; no `render` for 500 ms reopens the backend, three silent reopens turn the watchdog off; underruns count only after the first write; the resume drop keeps the target.
- `audio_sdl_test.cpp` (`SDL_AUDIODRIVER=disk`, `SDL_DISKAUDIOFILE`): the opened rate is used; 2 s of sine through `AudioOut` gives a file of 2 s ± 5 % at that rate, not silent; while paused the file stops growing; a forced loss reopens.
- `mic_sdl_test.cpp` (disk capture input where the SDL build has it, else skipped with a message): a 48 kHz input becomes 16 kHz frames in `micFrames`.
- `host_jvm_test` (`linuxApp/src/test/kotlin/.../HostLoadTest.kt`): `NativeBridge` loads `libjoey64host.so`; `openLog` and `log` write the file; `loadCore(fake)` is true; `setSurfaceHandle(offscreenSurface(320, 240))`; `loadGame` on a synthetic file; `start`; `framesRun()` passes 120; `captureFrame` has the fake core's colour; `stop`; and, in a child JVM with `libjsig` preloaded and `N64_CRASH_TEST=60`, the `.srm` is written and the child ends by `SIGSEGV`; without `libjsig` the log says the flush is off and the child keeps running.
- `jni_symbols_test.py`: every `external fun` in the four objects has an exported `Java_*` symbol in the Linux library, except `NativeBridge.setSurface` (Android only); every exported `Java_*` symbol has a declaration, except `NativeSevenZ.size` (unused today) and `HostTestHooks.offscreenSurface` (test builds); parameter counts and JNI types match the C/C++ definitions. The same check runs on the Android `libjoey64host.so` and `libjoey64sevenz.so` from the APK against the same shared declarations, with `NativeBridge.setSurfaceHandle` and `NativeSevenZ.openPath` as the Linux-only exceptions.
- `check-elf.py`: NEEDED only from the allowed list (`libSDL2-2.0.so.0`, `libEGL.so.1`, `libGLESv2.so.2`, `libz.so.1`, glibc's libraries, `ld-linux-aarch64.so.1`); no `libstdc++`; RUNPATH `$ORIGIN`; highest `GLIBC_` version at or below the baseline; no undefined `__android_log*`, `AAudio*`, `ANativeWindow*` or `adrenotools*` symbols. Run on the host libraries, librashader and libvosk.
- Android: `./gradlew :app:assembleDebug`, then `compare-android-so.sh` against a build of 73097018: identical.

### Device

Linux, on RG ARC-D and ARC-S with thimsy-os (libraries copied to the device with the item 1 shell):

1. `check-elf.py` on the device and `ldd`: every library resolves to the image's SDL2, Mesa, zlib and glibc.
2. The item 1 shell loads both libraries; a `.7z` ROM is read by the native reader (its log line), not Commons Compress.
3. `HostLoadTest` on the device (offscreen EGL on Panfrost): 600 frames, the capture colour right; host plus fake core resident memory reported on the ARC-S.
4. The fake core's sine for 5 minutes at each Latency setting: underruns per 5 s window after the first 10 s at Auto and Safe are 0; Low's count is reported (it decides the 256-frame value); pause and resume 20 times without a stall line.
5. Headphones in and out during playback (on a model with a jack): sound continues within 1 s, or the log shows the reopen.
6. The fake core with `FAKECORE_HW=vulkan`, on both images: on today's image (no Vulkan on RK3566, thimsy-os D11) the log says "cannot load libvulkan.so.1" (or no Vulkan device), nothing crashes and the game does not start; on an image with item 15's T3 (PanVK) `libvulkan.so.1` loads, the log names the Mali-G52 Vulkan device and the fake core starts on Vulkan without a crash (item 2's offscreen window has no Vulkan surface, so presenting on the panel is item 3's device check 15).
7. `liblibrashader_capi.so` loads ("librashader: loaded"); `libvosk.so` loads with a model. Whether presets and recognition work is items 11 and 13.
8. `N64_CRASH_TEST=300` with `libjsig` preloaded: the `.srm` is written, the process ends by `SIGSEGV`, the JVM's `hs_err` file exists.

Android (code in Android-compiled files changes), on one Adreno and one Mali device from the README's table:

1. `compare-android-so.sh`: exported symbols and NEEDED identical.
2. A GLideN64 game and a parallel-RDP game: start, sound, pause, resume, quit.
3. A headset or Bluetooth output connected and removed mid-game: the log shows the reopen and sound continues.
4. A custom Turnip driver loads through adrenotools; `N64_VK_DIRECT=1` path still taken where it was.
5. Hey You, Pikachu!: the microphone opens on Z, closes on release, a word is recognised.
6. Session log and logcat lines have the same layout as before; `N64_LOG_ERR=1` still raises info lines.
7. `N64_CRASH_TEST=300`: the crash flush line and a tombstone.
8. Library scan reads a `.7z` with the native reader; a shader preset and its Settings preview draw; a texture pack builds.

## Acceptance criteria

- [ ] `CMakeLists.txt`'s Android lines are unchanged apart from the `if(ANDROID)` wrapper; no new source or flag in the Android branch; Gradle files untouched.
- [ ] `build-host.sh aarch64` builds `libjoey64host.so` and `libjoey64sevenz.so` from a clean checkout with the pinned sysroot; `build-host.sh native` builds and passes every CTest test listed above.
- [ ] `check-elf.py` and `jni_symbols_test.py` pass on the aarch64 libraries, librashader and libvosk.
- [ ] No file under `app/src/main/cpp` includes `android/*`, `aaudio/*` or `sys/system_properties.h` outside `#if defined(__ANDROID__)`.
- [ ] `AudioOut`'s ring, resampler, rate control, `waitForRoom`, watchdog and stats code is one copy used by both backends.
- [ ] `NativeBridge` and `NativeSevenZ` (all but the two `ParcelFileDescriptor` readers) are in `shared/src/jvmCommonMain` under their current package and names; there is no Linux copy of either declaration list, and `:app` builds with no call-site change.
- [ ] `compare-android-so.sh` shows identical exports and NEEDED; the Android device checks 1 to 8 are recorded when run (plan open question 5: CI is the merge bar).
- [ ] Linux device checks 1 to 8 pass on both ARC models, with check 4's numbers recorded in the PR.
- [ ] `test` and `cross` run in `.github/workflows/ci.yml` on the PR and pass, run only on this fork, and are absent from the upstream variant.

## Success criteria

- The same host source tree builds for Android and Linux, and a change to shared host code is compiled, linked and tested for Linux by one script on a development machine.
- Items 3, 9, 11 and 13 can attach surfaces, run games, load librashader and vosk, and test headlessly without touching the build or the JNI layer again.
- An Android build made after this item is indistinguishable in its native exports and behaviour from one made before.

## Open questions

1. **CI for the Linux build.** Upstream has no build CI and the port design says these PRs should not add one (§9). Decided by Kristopher on 2026-12-21: (a), a fork-only workflow guarded to this repository and dropped from the upstream variant of the stack, because a cross build that nobody runs breaks silently. Since Kristopher also decided that CI is the merge bar (plan open question 5), the Linux host jobs join item 1's `.github/workflows/ci.yml` rather than a separate `linux-host.yml` (section 11). The options not taken were (b), no workflow with `devtools/linux/check.sh` run by hand, and (c), proposing a workflow to upstream.
2. **Where `NativeBridge`'s declarations live.** Options: (a) move `NativeBridge.kt` unchanged in name and package to `:shared` `jvmCommonMain` now, with `setSurface(surface: Any?)` and `setSurfaceHandle`, and item 9 builds `GameHost` and `HostLibrary` on it; (b) a Linux copy in `:linuxApp`, checked against Android's by `jni_symbols_test.py`, and the move left to item 9. The design now takes (a) (section 8), together with the same move for `NativeSevenZ`'s decoding half, because item 9 moves `NativeBridge` to `jvmCommonMain` under the same JNI names anyway (`09-game-session.md` §2), so (b) would only add a copy that lives until item 9. Default: (a). Recommendation: (a), since the JNI names do not change, there is one list instead of two from the start, and Android's callers compile unchanged (Kristopher's rule of 2026-12-21: keep reusable code in a shared core). This question is still open; until Kristopher answers it, the design follows its default, which is also its recommendation, (a).
3. **The glibc baseline.** The binaries run on the sysroot's glibc and newer. Decided by Kristopher on 2026-12-21: (a), the oldest glibc among the images item 14 names as targets, 2.31 until that list exists, because D9 and D12 ask for one package across the handheld range and the host needs nothing newer than 2.30. The option not taken was (b), thimsy-os's Buildroot glibc only.
