#include "joeylog.h"
#include "thermal.h"
#ifndef __ANDROID__
#include "thermal_zones.h"
#endif

#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <dlfcn.h>

#define LOGI(...) joeyLog(ANDROID_LOG_INFO, "joey64host", __VA_ARGS__)

namespace {
struct AThermalManager;
using AcquireFn = AThermalManager* (*)();
using StatusFn = int (*)(AThermalManager*);
using HeadroomFn = float (*)(AThermalManager*, int);

constexpr int kMaxSpeed = 4;

struct State {
    bool tried = false;
    AThermalManager* mgr = nullptr;
    StatusFn status = nullptr;
    HeadroomFn headroom = nullptr;
    int lastStatus = -1;
    float lastHeadroom = NAN;
    double lastHottestC = NAN;
    bool zonesAny = false;
    std::chrono::steady_clock::time_point lastRead{};
    bool governor = false;
    std::atomic<int> speed{kMaxSpeed};
    int drops = 0;
};
State s;

void init() {
    s.tried = true;
    s.governor = getenv("N64_THERMAL_GOV") && *getenv("N64_THERMAL_GOV") == '1';
#ifndef __ANDROID__
    // Item 13 section 6: Linux reads the kernel thermal zones (one reader,
    // thermal_zones.cpp). The governor row is hidden on Linux and the shell
    // does not pass N64_THERMAL_GOV, so nothing turns it on there.
    LOGI("thermal: zones, governor %s", s.governor ? "on" : "off");
    return;
#endif
    void* lib = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
    if (!lib) return;
    auto acquire = reinterpret_cast<AcquireFn>(dlsym(lib, "AThermal_acquireManager"));
    s.status = reinterpret_cast<StatusFn>(dlsym(lib, "AThermal_getCurrentThermalStatus"));
    s.headroom = reinterpret_cast<HeadroomFn>(dlsym(lib, "AThermal_getThermalHeadroom"));
    if (acquire) s.mgr = acquire();
    if (!s.mgr) s.status = nullptr, s.headroom = nullptr;
    LOGI("thermal: status %s, headroom %s, governor %s", s.status ? "yes" : "no", s.headroom ? "yes" : "no",
         s.governor ? "on" : "off");
}

int targetSpeed(int status, float headroom) {
    if (status >= 2 || (!std::isnan(headroom) && headroom >= 0.9f)) return 2;
    if (!std::isnan(headroom) && headroom >= 0.8f) return 3;
    return kMaxSpeed;
}
} // namespace

namespace Thermal {
void update() {
    if (!s.tried) init();
#ifndef __ANDROID__
    {
        auto now = std::chrono::steady_clock::now();
        if (now - s.lastRead < std::chrono::seconds(1)) return;
        s.lastRead = now;
        const char* root = getenv("N64_THERMAL_ROOT");
        auto r = ThermalZones::read(root && *root ? root : "/sys/class/thermal");
        s.zonesAny = r.any;
        s.lastStatus = r.status;
        s.lastHottestC = r.hottestC;
        s.lastHeadroom = NAN;
    }
#else
    if (!s.status) return;
    auto now = std::chrono::steady_clock::now();
    if (now - s.lastRead < std::chrono::seconds(1)) return;
    s.lastRead = now;
    s.lastStatus = s.status(s.mgr);
    s.lastHeadroom = s.headroom ? s.headroom(s.mgr, 10) : NAN;
#endif
    if (!s.governor) return;
    int cur = s.speed.load(), want = targetSpeed(s.lastStatus, s.lastHeadroom);
    int next = cur;
    if (want < cur) next = want; // heating: drop straight to the level asked for
    else if (want > cur && s.lastStatus < 2 && !std::isnan(s.lastHeadroom) && s.lastHeadroom < 0.7f)
        next = cur + 1;          // cooled well below the thresholds: one step back up
    if (next != cur) {
        s.speed = next;
        if (next < cur) ++s.drops;
        LOGI("thermal governor: fast-forward %dx -> %dx (status %d, headroom %.2f)", cur, next, s.lastStatus,
             s.lastHeadroom);
    }
}

std::string text() {
#ifndef __ANDROID__
    if (!s.zonesAny) return "";
    char buf[80];
    snprintf(buf, sizeof buf, ", thermal %d, %.0f C", s.lastStatus, s.lastHottestC);
    return buf;
#else
    if (!s.status) return "";
    char buf[80];
    int n = snprintf(buf, sizeof buf, ", thermal %d", s.lastStatus);
    if (s.headroom) n += snprintf(buf + n, sizeof buf - n, ", headroom %.2f", s.lastHeadroom);
    if (s.governor) snprintf(buf + n, sizeof buf - n, ", ff %dx", s.speed.load());
    return buf;
#endif
}

int fastForwardSpeed() { return s.speed.load(); }
int status() {
#ifndef __ANDROID__
    return s.zonesAny ? s.lastStatus : -1;
#else
    return s.status ? s.lastStatus : -1;
#endif
}
float headroom() { return s.headroom ? s.lastHeadroom : NAN; }
double hottestC() {
    // A read on demand for the Kotlin actual (game sessions, host loaded);
    // update()'s once-a-second cache is the throttle.
    update();
    return s.lastHottestC;
}
int governorDrops() { return s.drops; }
} // namespace Thermal
