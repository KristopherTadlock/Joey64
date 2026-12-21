// Mic resampler (48 kHz -> 16 kHz) + SDL capture open attempt (design 02 s10; skipped with a
// message where the SDL build has no capture device, e.g. the disk driver).
#include "mic_in.h"
#include <atomic>
#include <chrono>
#include <cstdio>
#include <thread>
#include <vector>
static int fails = 0;
static void check(bool ok, const char* name) { printf("%s %s\n", ok ? "ok  " : "FAIL", name); if (!ok) fails++; }
static std::atomic<long> g_frames{0};
static void onFrames(const int16_t*, int n) { g_frames += n; }
int main() {
    MicResampler r;
    r.reset(48000);
    std::vector<int16_t> in(48000, 1000), out;
    for (int off = 0; off < 48000; off += 4800) r.feed(in.data() + off, 4800, out, 1 << 20);
    printf("48 kHz 1 s -> %zu frames at 16 kHz\n", out.size());
    check(out.size() > 15000 && out.size() < 17000, "48 kHz input becomes 16 kHz frames");
    int got = 0;
    if (!micOpen(16000, 0, &onFrames, got)) {
        printf("skip: no SDL capture device here\n");
    } else {
        printf("capture opened at %d Hz\n", got);
        check(got > 0, "capture rate reported");
        std::this_thread::sleep_for(std::chrono::milliseconds(300));
        printf("capture frames in 300 ms: %ld (disk driver may give none)\n", g_frames.load());
        micClose();
    }
    printf("%s\n", fails ? "FAILED" : "all passed");
    return fails ? 1 : 0;
}
