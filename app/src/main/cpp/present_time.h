#pragma once
// What a present asks for as its time on the screen, and how long the emulation thread waits for a
// swapchain image. No Vulkan in here, so the host test (devtools/present_time_test.cpp) reaches both.
#include <cstdint>

namespace present_time {

// Android's NATIVE_WINDOW_TIMESTAMP_AUTO.
constexpr uint64_t kAuto = (uint64_t)INT64_MIN;

// Android's window keeps the last time it was given, so a present without one has to say "auto" (see present()).
// Anywhere else a desired time is only a time, and 0 is VK_GOOGLE_display_timing's "none": Mesa's display swapchain
// (wsi_common_display.c) takes kAuto as a moment centuries away, holds that picture and every later one back for it,
// and the wait for the next free image never ends (RG ARC-D 2026-12-26: GoldenEye black behind its card, not closable).
#ifdef __ANDROID__
constexpr bool kWindowKeepsTime = true;
#else
constexpr bool kWindowKeepsTime = false;
#endif

// The desiredPresentTime for a present that wants [wanted] (0: none). [timedSent]: an earlier one carried a time.
inline uint64_t desired(uint64_t wanted, bool& timedSent, bool windowKeepsTime = kWindowKeepsTime) {
    if (wanted) { timedSent = true; return wanted; }
    return timedSent && windowKeepsTime ? kAuto : 0;
}

// The wait for an image goes in slices, so a display that gives none back can't hold the emulation thread: it is asked
// for a state, or to stop, by a session that waits for the answer. An image that is there comes with the first try.
constexpr uint64_t kSliceNs = 100000000ull;
constexpr int kSlices = 20;

// [tryFor](ns): false when no image came in that time. [wanted](): someone waits for this thread.
// False: given up, no image was taken.
template <class Try, class Wanted>
bool acquireWithin(Try tryFor, Wanted wanted, uint64_t sliceNs = kSliceNs, int slices = kSlices) {
    for (int i = 0; i < slices; ++i) {
        if (tryFor(sliceNs)) return true;
        if (wanted()) return false;
    }
    return false;
}

} // namespace present_time
