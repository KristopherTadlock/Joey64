// Linux HostWindow: refcounted ops wrapper + the offscreen EGL pbuffer window (item 2's only Linux
// window; KMS surfaces are item 3's, through hostWindowCreate + hostSetPlatformHooks).
#include "joeylog.h"
#include "host_window.h"
#include <atomic>
#include <cstdlib>

struct HostWindow {
    const HostWindowOps* ops;
    void* user;
    std::atomic<int> refs{1};
};

namespace {
HostPlatformHooks g_hooks{};
const char* const kDefaultVkExts[] = {VK_KHR_SURFACE_EXTENSION_NAME};

struct Offscreen { int w, h; };
int offWidth(void* u) { return static_cast<Offscreen*>(u)->w; }
int offHeight(void* u) { return static_cast<Offscreen*>(u)->h; }
EGLSurface offEgl(void* u, EGLDisplay d, EGLConfig cfg) {
    auto* o = static_cast<Offscreen*>(u);
    const EGLint attrs[] = {EGL_WIDTH, o->w, EGL_HEIGHT, o->h, EGL_NONE};
    return eglCreatePbufferSurface(d, cfg, attrs);
}
VkResult offVk(void*, VkInstance, PFN_vkGetInstanceProcAddr, VkSurfaceKHR*) {
    return VK_ERROR_EXTENSION_NOT_PRESENT;   // no Vulkan surface offscreen (design section 4)
}
void offRelease(void* u) { delete static_cast<Offscreen*>(u); }
const HostWindowOps kOffscreenOps{offWidth, offHeight, offEgl, offVk, offRelease};
// rotation/egl* hooks null: offscreen has no panel and no SDL context.
} // namespace

HostWindow* hostWindowCreate(const HostWindowOps* ops, void* user) {
    if (!ops) return nullptr;
    return new HostWindow{ops, user};
}
HostWindow* hostWindowOffscreen(int w, int h) {
    if (w <= 0 || h <= 0) return nullptr;
    return hostWindowCreate(&kOffscreenOps, new Offscreen{w, h});
}
void hostSetPlatformHooks(const HostPlatformHooks& hooks) { g_hooks = hooks; }
const HostWindowOps* hostWindowOps(HostWindow* w) { return w ? w->ops : nullptr; }
void* hostWindowUser(HostWindow* w) { return w ? w->user : nullptr; }
void hostWindowAcquire(HostWindow* w) { if (w) w->refs.fetch_add(1, std::memory_order_relaxed); }
void hostWindowRelease(HostWindow* w) {
    if (w && w->refs.fetch_sub(1, std::memory_order_acq_rel) == 1) {
        if (w->ops->release) w->ops->release(w->user);
        delete w;
    }
}
int hostWindowWidth(HostWindow* w) { return w && w->ops->width ? w->ops->width(w->user) : 0; }
int hostWindowHeight(HostWindow* w) { return w && w->ops->height ? w->ops->height(w->user) : 0; }
int hostWindowRotation(HostWindow* w) { return w && w->ops->rotation ? w->ops->rotation(w->user) : 0; }
EGLDisplay hostEglDisplay() {
    return g_hooks.eglDisplay ? g_hooks.eglDisplay() : eglGetDisplay(EGL_DEFAULT_DISPLAY);
}
const char* const* hostVkInstanceExtensions(uint32_t* n) {
    if (g_hooks.vkInstanceExtensions) return g_hooks.vkInstanceExtensions(n);
    *n = 1;
    return kDefaultVkExts;
}
