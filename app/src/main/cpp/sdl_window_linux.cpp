// The SDL game window as a HostWindow (design 03 sections 3, 5, 6, 7), Linux only.
//
// The shell owns the SDL_Window (shell_jni.c opens it with the OpenGL or Vulkan
// flag); this wraps it in the ops seam item 2 built, so the shared renderers
// need no SDL knowledge:
//  - GLES: SDL2's kmsdrm driver owns the EGL display, GBM surface and page
//    flips, so the context is SDL's: created here on the host's thread (the
//    shell thread never makes it current), made current and swapped through
//    SDL_GL_*. Attributes are set by the shell before the window; the ES minor
//    versions from egl_config.h are tried here, as the Android path tries them.
//  - Vulkan: SDL_Vulkan_GetInstanceExtensions feeds the platform hook, and
//    SDL_Vulkan_CreateSurface makes the VkSurface (VK_KHR_display on KMS).
//    SDL_Vulkan_LoadLibrary(nullptr) runs before the instance exists.
// The DRM fd comes from SDL_GetWindowWMInfo (kmsdrm; unavailable on Vulkan
// windows, where the present clock then has no fd and refresh stays unknown)
// and feeds the present clock + master polling.
#include <SDL2/SDL.h>
#include <SDL2/SDL_syswm.h>
#include <SDL2/SDL_vulkan.h>
#include <jni.h>
#include <cstring>
#include <string>
#include <vector>
#include "egl_config.h"
#include "host_window.h"
#include "joeylog.h"
#include "panel_rotation.h"
#include "present_clock.h"

#define LOGI(...) joeyLog(ANDROID_LOG_INFO, "joey64host", __VA_ARGS__)
#define LOGE(...) joeyLog(ANDROID_LOG_ERROR, "joey64host", __VA_ARGS__)

namespace {
struct SdlWindow {
    SDL_Window* win = nullptr;
    SDL_GLContext ctx = nullptr;
    int rotation = 0;
    bool vulkan = false;
};

int winWidth(void* user) {
    auto* w = (SdlWindow*)user;
    int width = 0, height = 0;
    if (w->vulkan) SDL_Vulkan_GetDrawableSize(w->win, &width, &height);
    else SDL_GL_GetDrawableSize(w->win, &width, &height);
    return width;
}
int winHeight(void* user) {
    auto* w = (SdlWindow*)user;
    int width = 0, height = 0;
    if (w->vulkan) SDL_Vulkan_GetDrawableSize(w->win, &width, &height);
    else SDL_GL_GetDrawableSize(w->win, &width, &height);
    return height;
}
int winRotation(void* user) { return ((SdlWindow*)user)->rotation; }

bool eglInit(void* user) {
    auto* w = (SdlWindow*)user;
    if (!w->ctx) {
        for (int minor : EglConfig::kEsMinors) {
            SDL_GL_SetAttribute(SDL_GL_CONTEXT_MINOR_VERSION, minor);
            w->ctx = SDL_GL_CreateContext(w->win);
            if (w->ctx) {
                LOGI("game window: SDL GL context ES %d.%d", EglConfig::kEsMajor, minor);
                break;
            }
        }
        if (!w->ctx) {
            LOGE("game window: SDL_GL_CreateContext failed: %s", SDL_GetError());
            return false;
        }
    }
    return SDL_GL_MakeCurrent(w->win, w->ctx) == 0;
}
bool eglMakeCurrent(void* user) {
    auto* w = (SdlWindow*)user;
    return w->ctx && SDL_GL_MakeCurrent(w->win, w->ctx) == 0;
}
bool eglSwap(void* user) {
    auto* w = (SdlWindow*)user;
    SDL_GL_SwapWindow(w->win); // void in SDL2; master loss is polled separately
    return true;
}
void eglSetSwapInterval(void* /*user*/, int interval) {
    SDL_GL_SetSwapInterval(interval);
}
void eglDetach(void* user) {
    auto* w = (SdlWindow*)user;
    SDL_GL_MakeCurrent(w->win, nullptr); // context kept for reattach
}

VkResult vkSurface(void* user, VkInstance instance, PFN_vkGetInstanceProcAddr /*gipa*/,
                   VkSurfaceKHR* out) {
    auto* w = (SdlWindow*)user;
    if (!SDL_Vulkan_CreateSurface(w->win, instance, out)) {
        LOGE("game window: SDL_Vulkan_CreateSurface failed: %s", SDL_GetError());
        return VK_ERROR_SURFACE_LOST_KHR;
    }
    return VK_SUCCESS;
}

void winRelease(void* user) {
    auto* w = (SdlWindow*)user;
    if (w->ctx) {
        SDL_GL_MakeCurrent(w->win, nullptr);
        SDL_GL_DeleteContext(w->ctx);
    }
    presentClockSetDrmFd(-1);
    delete w; // the SDL_Window itself is the shell's to destroy
}

const HostWindowOps kSdlOps = {
    .width = winWidth,
    .height = winHeight,
    .eglSurface = nullptr, // SDL owns the surface; the EGL path never asks
    .vkSurface = vkSurface,
    .release = winRelease,
    .rotation = winRotation,
    .eglInit = eglInit,
    .eglMakeCurrent = eglMakeCurrent,
    .eglSwap = eglSwap,
    .eglSetSwapInterval = eglSetSwapInterval,
    .eglDetach = eglDetach,
};

// The window the Vulkan hooks answer for; one game window per process.
SDL_Window* g_vkWindow = nullptr;
std::vector<std::string> g_vkExtensions;

std::vector<const char*> g_vkExtensionPtrs;
const char* const* vkInstanceExtensions(uint32_t* n) {
    if (g_vkExtensions.empty() && g_vkWindow) {
        unsigned count = 0;
        if (!SDL_Vulkan_GetInstanceExtensions(g_vkWindow, &count, nullptr)) {
            LOGE("game window: SDL_Vulkan_GetInstanceExtensions failed: %s", SDL_GetError());
        } else {
            std::vector<const char*> names(count);
            if (SDL_Vulkan_GetInstanceExtensions(g_vkWindow, &count, names.data()))
                for (const char* name : names) g_vkExtensions.emplace_back(name);
        }
        g_vkExtensionPtrs.clear();
        for (const std::string& e : g_vkExtensions) g_vkExtensionPtrs.push_back(e.c_str());
    }
    *n = (uint32_t)g_vkExtensionPtrs.size();
    return g_vkExtensionPtrs.data();
}

int drmFdOf(SDL_Window* win) {
    // SDL_VIDEO_DRIVER_KMSDRM comes from SDL_config.h, when that SDL was built with KMSDRM.
    // The handheld build refuses headers without it (JOEY64_REQUIRE_KMSDRM,
    // aarch64-linux-gnu.cmake); shell_jni.c guards the same way.
#if defined(SDL_VIDEO_DRIVER_KMSDRM) && SDL_VERSION_ATLEAST(2, 26, 0)
    SDL_SysWMinfo info;
    SDL_VERSION(&info.version);
    if (!SDL_GetWindowWMInfo(win, &info)) return -1;
    if (info.subsystem != SDL_SYSWM_KMSDRM) return -1;
    return info.info.kmsdrm.drm_fd;
#elif defined(JOEY64_REQUIRE_KMSDRM)
#error "SDL2 headers without KMSDRM or older than 2.26: the DRM present clock would be compiled out"
#else
    (void)win;
    return -1;
#endif
}
} // namespace

extern "C" {

// GameWindow.create(windowPtr, rotation, vulkan) -> HostWindow handle for
// NativeBridge.setSurfaceHandle (which takes the reference).
JNIEXPORT jlong JNICALL Java_com_joeysretro_joey64_linux_game_GameWindow_create(
    JNIEnv* /*env*/, jobject /*self*/, jlong windowPtr, jint rotation, jboolean vulkan) {
    auto* win = (SDL_Window*)(intptr_t)windowPtr;
    if (!win) return 0;
    auto* w = new SdlWindow{win, nullptr, PanelRotation::normalize(rotation), vulkan == JNI_TRUE};
    if (w->vulkan) {
        if (SDL_Vulkan_LoadLibrary(nullptr) != 0)
            LOGE("game window: SDL_Vulkan_LoadLibrary failed: %s", SDL_GetError());
        g_vkWindow = win;
        g_vkExtensions.clear();
        g_vkExtensionPtrs.clear();
        HostPlatformHooks hooks;
        hooks.vkInstanceExtensions = vkInstanceExtensions;
        hostSetPlatformHooks(hooks);
    }
    const int fd = drmFdOf(win);
    presentClockSetDrmFd(fd);
    LOGI("game window: %s %dx%d panel, rotation %d, drm fd %d, driver %s",
         w->vulkan ? "vulkan" : "gles", winWidth(w), winHeight(w), w->rotation, fd,
         SDL_GetCurrentVideoDriver());
    return (jlong)(intptr_t)hostWindowCreate(&kSdlOps, w);
}

// A handle never handed to the host (start failed before setSurfaceHandle).
JNIEXPORT void JNICALL Java_com_joeysretro_joey64_linux_game_GameWindow_releaseHandle(
    JNIEnv* /*env*/, jobject /*self*/, jlong handle) {
    hostWindowRelease((HostWindow*)(intptr_t)handle);
}

// Whether SDL can make a Vulkan surface on this window at all (built with
// Vulkan, loader present). Item 11's Auto reads this through GpuRules.
JNIEXPORT jboolean JNICALL Java_com_joeysretro_joey64_linux_game_GameWindow_vulkanAvailable(
    JNIEnv* /*env*/, jobject /*self*/, jlong windowPtr) {
    auto* win = (SDL_Window*)(intptr_t)windowPtr;
    if (!win || SDL_Vulkan_LoadLibrary(nullptr) != 0) return JNI_FALSE;
    unsigned count = 0;
    if (!SDL_Vulkan_GetInstanceExtensions(win, &count, nullptr) || count == 0) return JNI_FALSE;
    return JNI_TRUE;
}

} // extern "C"
