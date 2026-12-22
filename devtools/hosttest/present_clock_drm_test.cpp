// The DRM present clock against linuxApp/src/test/cpp/fake_libdrm.c (LD_LIBRARY_PATH set by
// CTest): refresh from the panel's mode, last vblank by both paths, no answer without a fd.
#include "present_clock.h"
#include <cinttypes>
#include <cstdio>
#include <cstdlib>

static int failures = 0;
static void check(const char* what, uint64_t got, uint64_t want) {
    if (got == want) return;
    printf("FAIL %s: %" PRIu64 ", want %" PRIu64 "\n", what, got, want);
    failures++;
}

int main() {
    uint64_t seq = 0;
    int64_t ns = 0;
    presentClockSetDrmFd(-1);
    check("no fd: refresh", presentClockRefreshNs(), 0);
    check("no fd: vblank", presentClockLastVblank(seq, ns), 0);

    presentClockSetDrmFd(42);
    // The connected panel's CRTC (25 MHz, 600 x 700 total), not the first connector's.
    check("refresh", presentClockRefreshNs(), 600ull * 700 * 1000000 / 25000);
    check("sequence path", presentClockLastVblank(seq, ns), 1);
    check("sequence", seq, 1000);
    check("sequence ns", (uint64_t)ns, 5000000123ull);
    check("master", presentClockIsMaster(), 1);

    setenv("FAKE_DRM_NO_SEQUENCE", "1", 1);
    check("vblank path", presentClockLastVblank(seq, ns), 1);
    check("vblank sequence", seq, 77);
    check("vblank ns", (uint64_t)ns, 6000250000ull);

    printf(failures ? "FAILED\n" : "all passed\n");
    return failures ? 1 : 0;
}
