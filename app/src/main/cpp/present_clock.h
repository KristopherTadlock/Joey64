#pragma once
// The presentation-timing seam (design 03 section 7): what the pacing code reads when
// VK_GOOGLE_display_timing is absent. Android has Choreographer (PaceDeadline.kt) and
// display timing; KMS has neither, so present_clock_drm.cpp answers from the DRM mode
// and vblank sequence on SDL's DRM file descriptor. Queries only: they do not consume
// the page-flip events SDL waits for.
#include <cstdint>

struct PastPresent {
    uint64_t presentId = 0;
    uint64_t desiredNs = 0;
    uint64_t actualNs = 0;
    uint64_t earliestNs = 0;
};

// Refresh period from a DRM mode: clock is in kHz, htotal/vtotal in pixels/lines.
// 0 for a degenerate mode. Pure, host-tested.
inline uint64_t refreshNsFromMode(uint32_t clockKhz, uint32_t htotal, uint32_t vtotal) {
    if (!clockKhz || !htotal || !vtotal) return 0;
    // period = htotal*vtotal / (clockKhz*1000) seconds, in ns.
    return (uint64_t)htotal * vtotal * 1000000ull / clockKhz;
}

#if !defined(__ANDROID__)
// Linux only (present_clock_drm.cpp). The fd is SDL's KMSDRM DRM fd, set by the SDL
// game window; -1 clears it. All queries return 0/false when no fd or no CRTC is known
// (desktop drivers, Vulkan windows where SDL hides the fd): the pacing code's defined
// "no deadline known" case.
void presentClockSetDrmFd(int fd);
uint64_t presentClockRefreshNs();
bool presentClockLastVblank(uint64_t& seq, int64_t& ns);
bool presentClockIsMaster();          // DRM master held (suspend/resume, section 9)
int presentClockPastPresents(PastPresent* out, int max); // DRM has none: always 0
#endif
