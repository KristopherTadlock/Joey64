#pragma once
// The game surface handle (docs/linux/design/02-host-linux-build.md section 4). On Android it is
// ANativeWindow and nothing else changes. On Linux it is a refcounted wrapper around platform ops:
// item 3 fills the ops with SDL's KMSDRM window (sdl_window_linux.cpp); item 2 provides only the
// offscreen EGL pbuffer window.
#include <EGL/egl.h>
#include <cstdint>
#if defined(__ANDROID__)
#include <android/native_window.h>
using HostWindow = ANativeWindow;
inline void hostWindowAcquire(HostWindow* w) { if (w) ANativeWindow_acquire(w); }
inline void hostWindowRelease(HostWindow* w) { if (w) ANativeWindow_release(w); }
inline int hostWindowWidth(HostWindow* w) { return w ? ANativeWindow_getWidth(w) : 0; }
inline int hostWindowHeight(HostWindow* w) { return w ? ANativeWindow_getHeight(w) : 0; }
inline EGLDisplay hostEglDisplay() { return eglGetDisplay(EGL_DEFAULT_DISPLAY); }
inline int hostWindowRotation(HostWindow*) { return 0; } // Android rotates the window
#else
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>
struct HostWindowOps {
    int (*width)(void* user);               // panel pixels
    int (*height)(void* user);
    EGLSurface (*eglSurface)(void* user, EGLDisplay, EGLConfig);       // EGL_NO_SURFACE on failure
    VkResult (*vkSurface)(void* user, VkInstance, PFN_vkGetInstanceProcAddr, VkSurfaceKHR*);
    void (*release)(void* user);             // the last reference went
    // Item 3: panel rotation (0/90/180/270, panel_rotation.h); null reads as 0.
    int (*rotation)(void* user);
    // Item 3, SDL's EGL window: SDL owns the EGL display, GBM surface and page flips
    // (design 03 section 3), so when eglInit is set the host creates no EGL display,
    // context or surface of its own; these do SDL_GL_CreateContext/MakeCurrent/
    // SetSwapInterval/SwapWindow on the calling (emulation) thread instead.
    bool (*eglInit)(void* user);             // create the context if needed + make current
    bool (*eglMakeCurrent)(void* user);
    bool (*eglSwap)(void* user);             // SDL_GL_SwapWindow; false when the flip failed
    void (*eglSetSwapInterval)(void* user, int interval);
    void (*eglDetach)(void* user);           // make no context current; the context stays for reattach
};
struct HostWindow;                            // refcounted {ops, user}
HostWindow* hostWindowCreate(const HostWindowOps* ops, void* user);    // item 3 calls this; one reference
HostWindow* hostWindowOffscreen(int w, int h);                      // EGL pbuffer, tests and headless use
struct HostPlatformHooks {                    // process-wide, set once before loadCore (item 3)
    EGLDisplay (*eglDisplay)();               // default: eglGetDisplay(EGL_DEFAULT_DISPLAY)
    const char* const* (*vkInstanceExtensions)(uint32_t* n);   // default: VK_KHR_surface only
};
void hostSetPlatformHooks(const HostPlatformHooks& hooks);
const HostWindowOps* hostWindowOps(HostWindow* w);
void* hostWindowUser(HostWindow* w);
void hostWindowAcquire(HostWindow* w);
void hostWindowRelease(HostWindow* w);
int hostWindowWidth(HostWindow* w);
int hostWindowHeight(HostWindow* w);
int hostWindowRotation(HostWindow* w);       // 0 when the ops have none (offscreen, desktop)
EGLDisplay hostEglDisplay();
// The Vulkan instance extensions to ask for (the hooks', else VK_KHR_surface only).
const char* const* hostVkInstanceExtensions(uint32_t* n);
#endif
