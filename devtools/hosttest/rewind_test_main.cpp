// Rewind round trip + RewindTest smoke (design 02 s10).
#include "rewind.h"
#include "rewind_test.h"
#include <cstdio>
#include <cstring>
#include <thread>
#include <chrono>
#include <vector>
static int fails = 0;
static void check(bool ok, const char* name) { printf("%s %s\n", ok ? "ok  " : "FAIL", name); if (!ok) fails++; }
int main() {
    const size_t N = 4096;
    std::vector<uint8_t> state(N);
    auto fill = [&](int moment) {
        for (size_t i = 0; i < N; i++) state[i] = (uint8_t)((i * 31 + moment * 17) & 0xff);
        memcpy(state.data(), &moment, sizeof moment);
    };
    Rewind rw;
    rw.configure(true, 1, 300);
    for (int m = 0; m < 200; m++) {
        fill(m);
        rw.record([&] { return N; },
                  [&](uint8_t* d, size_t n) { memcpy(d, state.data(), n); return true; },
                  [](std::vector<uint8_t>& p) { p.clear(); });
        std::this_thread::sleep_for(std::chrono::milliseconds(2));   // let the worker pack each moment
    }
    bool exact = true;
    int stepped = 0;
    std::vector<uint8_t> got;
    while (rw.stepBack([&](const uint8_t* d, size_t n, const uint8_t*, size_t) { got.assign(d, d + n); })) {
        int moment = -1; memcpy(&moment, got.data(), sizeof moment);
        fill(moment);
        if (got != state) exact = false;
        stepped++;
        if (stepped > 400) break;
    }
    printf("stepped back %d moments\n", stepped);
    check(stepped >= 100, "stepped back through the recorded moments");
    check(exact, "every moment byte-exact");
    rw.clear();
    check(rw.moments() == 0, "clear empties");
    // Moment cap: maxMoments bounds what is kept.
    Rewind capped;
    capped.configure(true, 1, 10);
    for (int m = 0; m < 60; m++) {
        fill(m);
        capped.record([&] { return N; },
                      [&](uint8_t* d, size_t n) { memcpy(d, state.data(), n); return true; },
                      [](std::vector<uint8_t>& p) { p.clear(); });
        std::this_thread::sleep_for(std::chrono::milliseconds(2));
    }
    capped.stepBack([](const uint8_t*, size_t, const uint8_t*, size_t) {});   // drains the worker
    printf("capped moments %d\n", capped.moments());
    check(capped.moments() <= 10, "moment cap drops the oldest");
    // RewindTest over a synthetic 4 MB state, 600 frames.
    RewindTest rt;
    std::vector<uint8_t> big(4u << 20);
    for (int frame = 0; frame < 600; frame++) {
        big[frame % big.size()] = (uint8_t)frame;
        rt.frame(10, [&] { return big.size(); },
                 [&](uint8_t* d, size_t n) { memcpy(d, big.data(), n); return true; });
    }
    check(true, "RewindTest 600 frames no crash");
    printf("%s\n", fails ? "FAILED" : "all passed");
    return fails ? 1 : 0;
}
