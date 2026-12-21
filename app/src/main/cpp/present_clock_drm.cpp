// DRM presentation clock (design 03 section 7): refresh from the current mode
// (clock * 1000 / (htotal * vtotal)) and the last vblank from drmCrtcGetSequence
// (drmWaitVBlank relative-0 fallback) on SDL's DRM fd. libdrm is dlopen'd, as in
// shell_jni.c's panelRotation, so the host still loads on images without it and
// nothing new is linked. The mode/CRTC lookup is cached for a second: the pacing
// code asks every 128 presents, and a mode change (docked display, item 13) is
// picked up then.
#include "present_clock.h"
#include "joeylog.h"
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <dlfcn.h>
#include <mutex>

#define LOGI(...) joeyLog(ANDROID_LOG_INFO, "joey64host", __VA_ARGS__)

namespace {

// libdrm's mode structs, only the fields read here (drmMode.h layout).
struct DrmModeInfo {
    uint32_t clock, hdisplay, hsync_start, hsync_end, htotal, hskew;
    uint32_t vdisplay, vsync_start, vsync_end, vtotal, vscan, vrefresh;
    uint32_t flags, type;
    char name[32];
};
struct DrmResources {
    int count_fbs; uint32_t* fbs;
    int count_crtcs; uint32_t* crtcs;
    int count_connectors; uint32_t* connectors;
    int count_encoders; uint32_t* encoders;
    uint32_t min_width, max_width, min_height, max_height;
};
struct DrmConnector {
    uint32_t connector_id, encoder_id, connector_type, connector_type_id;
    uint32_t connection; // 1 = connected
    uint32_t mmWidth, mmHeight;
    uint32_t subpixel;
    int count_modes; DrmModeInfo* modes;
    int count_props; uint32_t* props; uint64_t* prop_values;
    int count_encoders; uint32_t* encoders;
};
struct DrmEncoder {
    uint32_t encoder_id, encoder_type, crtc_id, possible_crtcs, possible_clones;
};
struct DrmCrtc {
    uint32_t crtc_id, buffer_id, x, y, width, height;
    int mode_valid;
    DrmModeInfo mode;
    int gamma_size;
};
struct DrmWaitVblank {
    struct { uint32_t type; uint32_t sequence; unsigned long signal; } request;
    struct { uint32_t type; uint32_t sequence; long tval_sec; long tval_usec; } reply;
};

struct Drm {
    void* lib = nullptr;
    DrmResources* (*getResources)(int) = nullptr;
    void (*freeResources)(DrmResources*) = nullptr;
    DrmConnector* (*getConnector)(int, uint32_t) = nullptr;
    void (*freeConnector)(DrmConnector*) = nullptr;
    DrmEncoder* (*getEncoder)(int, uint32_t) = nullptr;
    void (*freeEncoder)(DrmEncoder*) = nullptr;
    DrmCrtc* (*getCrtc)(int, uint32_t) = nullptr;
    void (*freeCrtc)(DrmCrtc*) = nullptr;
    int (*crtcGetSequence)(int, uint32_t, uint64_t*, uint64_t*) = nullptr;
    int (*waitVblank)(int, DrmWaitVblank*) = nullptr;
    int (*isMaster)(int) = nullptr;
    bool tried = false;
    bool load() {
        if (tried) return lib != nullptr;
        tried = true;
        lib = dlopen("libdrm.so.2", RTLD_NOW);
        if (!lib) return false;
        auto sym = [this](const char* name) { return dlsym(lib, name); };
        getResources = (decltype(getResources))sym("drmModeGetResources");
        freeResources = (decltype(freeResources))sym("drmModeFreeResources");
        getConnector = (decltype(getConnector))sym("drmModeGetConnector");
        freeConnector = (decltype(freeConnector))sym("drmModeFreeConnector");
        getEncoder = (decltype(getEncoder))sym("drmModeGetEncoder");
        freeEncoder = (decltype(freeEncoder))sym("drmModeFreeEncoder");
        getCrtc = (decltype(getCrtc))sym("drmModeGetCrtc");
        freeCrtc = (decltype(freeCrtc))sym("drmModeFreeCrtc");
        crtcGetSequence = (decltype(crtcGetSequence))sym("drmCrtcGetSequence");
        waitVblank = (decltype(waitVblank))sym("drmWaitVBlank");
        isMaster = (decltype(isMaster))sym("drmIsMaster");
        return getResources && getConnector && getEncoder && getCrtc;
    }
};

std::mutex g_mutex;
Drm g_drm;
std::atomic<int> g_fd{-1};
uint32_t g_crtc = 0;
uint64_t g_refreshNs = 0;
std::chrono::steady_clock::time_point g_lookedUp{};

// Under g_mutex. Finds the first connected connector's CRTC and its mode.
void lookupLocked() {
    g_crtc = 0;
    g_refreshNs = 0;
    int fd = g_fd.load(std::memory_order_relaxed);
    if (fd < 0 || !g_drm.load()) return;
    DrmResources* res = g_drm.getResources(fd);
    if (!res) return;
    for (int i = 0; i < res->count_connectors && !g_crtc; i++) {
        DrmConnector* conn = g_drm.getConnector(fd, res->connectors[i]);
        if (!conn) continue;
        if (conn->connection == 1 && conn->encoder_id) {
            if (DrmEncoder* enc = g_drm.getEncoder(fd, conn->encoder_id)) {
                if (enc->crtc_id) {
                    if (DrmCrtc* crtc = g_drm.getCrtc(fd, enc->crtc_id)) {
                        if (crtc->mode_valid) {
                            g_crtc = enc->crtc_id;
                            g_refreshNs = refreshNsFromMode(crtc->mode.clock, crtc->mode.htotal,
                                                            crtc->mode.vtotal);
                        }
                        if (g_drm.freeCrtc) g_drm.freeCrtc(crtc);
                    }
                }
                if (g_drm.freeEncoder) g_drm.freeEncoder(enc);
            }
        }
        if (g_drm.freeConnector) g_drm.freeConnector(conn);
    }
    if (g_drm.freeResources) g_drm.freeResources(res);
    if (g_refreshNs)
        LOGI("present clock: DRM refresh %.3f Hz (crtc %u)", 1e9 / (double)g_refreshNs, g_crtc);
}

void ensureFreshLocked() {
    auto now = std::chrono::steady_clock::now();
    if (now - g_lookedUp < std::chrono::seconds(1)) return;
    g_lookedUp = now;
    lookupLocked();
}

} // namespace

void presentClockSetDrmFd(int fd) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_fd = fd;
    g_lookedUp = {};
    g_crtc = 0;
    g_refreshNs = 0;
}

uint64_t presentClockRefreshNs() {
    std::lock_guard<std::mutex> lock(g_mutex);
    ensureFreshLocked();
    return g_refreshNs;
}

bool presentClockLastVblank(uint64_t& seq, int64_t& ns) {
    std::lock_guard<std::mutex> lock(g_mutex);
    ensureFreshLocked();
    int fd = g_fd.load(std::memory_order_relaxed);
    if (fd < 0 || !g_drm.load()) return false;
    if (g_crtc && g_drm.crtcGetSequence) {
        uint64_t s = 0, t = 0;
        if (g_drm.crtcGetSequence(fd, g_crtc, &s, &t) == 0) {
            seq = s;
            ns = (int64_t)t;
            return true;
        }
    }
    if (g_drm.waitVblank) {
        // DRM_VBLANK_RELATIVE (1) with sequence 0: the last vblank, no wait.
        DrmWaitVblank v{};
        v.request.type = 1;
        v.request.sequence = 0;
        if (g_drm.waitVblank(fd, &v) == 0) {
            seq = v.reply.sequence;
            ns = (int64_t)v.reply.tval_sec * 1000000000LL + (int64_t)v.reply.tval_usec * 1000;
            return true;
        }
    }
    return false;
}

bool presentClockIsMaster() {
    int fd = g_fd.load(std::memory_order_relaxed);
    if (fd < 0) return false;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_drm.load() || !g_drm.isMaster) return false;
    return g_drm.isMaster(fd) != 0;
}

int presentClockPastPresents(PastPresent*, int) {
    return 0; // DRM reports no past presentation times (design section 7)
}
