// Checks app/src/main/cpp/present_time.h (the time a present asks for, and the wait for a swapchain image). Runs on a PC:
//   g++ -std=c++17 -O1 -I app/src/main/cpp devtools/present_time_test.cpp -o present_time_test && ./present_time_test
// Exit code 0 when every check passes.
#include "present_time.h"
#include <cstdio>

static int fails = 0, checks = 0;
static void check(bool ok, const char* name) {
    ++checks;
    if (ok) std::printf("ok   %s\n", name);
    else { ++fails; std::printf("FAIL %s\n", name); }
}

using namespace present_time;

int main() {
    const uint64_t t = 1000000000ull;

    // Android's window keeps the last time, so a present without one says "auto" after a timed one.
    bool sent = false;
    check(desired(0, sent, true) == 0 && !sent, "Android: none before a timed one -> 0");
    check(desired(t, sent, true) == t && sent, "Android: a time goes as it is");
    check(desired(0, sent, true) == kAuto, "Android: none after a timed one -> auto");

    // The display swapchain: 0 is "none", always. kAuto there held back every later picture (RG ARC-D 2026-12-26).
    sent = false;
    check(desired(0, sent, false) == 0, "display: none -> 0");
    check(desired(t, sent, false) == t, "display: a time goes as it is");
    check(desired(0, sent, false) == 0, "display: none after a timed one (a pause, a card, a slow game) -> 0");
    check(desired(t + 1, sent, false) == t + 1, "display: and times go on after it");
#ifndef __ANDROID__
    sent = true;
    check(desired(0, sent) == 0, "this build's window keeps no time");
#endif

    // The wait for an image.
    int tries = 0;
    uint64_t asked = 0;
    auto never = [&](uint64_t ns) { ++tries; asked = ns; return false; };
    auto nobody = [] { return false; };
    check(acquireWithin([&](uint64_t) { ++tries; return true; }, nobody) && tries == 1, "an image that is there: one try");
    tries = 0;
    check(acquireWithin([&](uint64_t) { return ++tries == 5; }, nobody) && tries == 5, "one that comes later is taken");
    tries = 0;
    check(!acquireWithin(never, nobody) && tries == kSlices && asked == kSliceNs, "none at all: given up after every slice");
    check(kSliceNs * kSlices == 2000000000ull, "which is 2 s");
    tries = 0;
    check(!acquireWithin(never, [&] { return tries == 3; }) && tries == 3, "given up as soon as a state, a stop or a new surface waits");
    tries = 0;
    check(acquireWithin([&](uint64_t) { ++tries; return true; }, [] { return true; }) && tries == 1, "an image that is there is taken even then");

    std::printf("%d checks, %d failed\n", checks, fails);
    return fails ? 1 : 0;
}
