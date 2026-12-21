// AudioOut over a fake backend the test pumps (design 02 s10): resampling, waitForRoom, push
// give-up/recovery, the stall watchdog, underrun counting, the resume drop.
#include "audio_out.h"
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <thread>
#include <vector>
static int fails = 0;
static void check(bool ok, const char* name) { printf("%s %s\n", ok ? "ok  " : "FAIL", name); if (!ok) fails++; }
static void sleepMs(int ms) { std::this_thread::sleep_for(std::chrono::milliseconds(ms)); }

struct FakeBackend : AudioBackend {
    static int opens;
    bool open(bool, Opened& o) override { opens++; o.rate = 48000; o.burstFrames = 512; o.describe = "fake"; return true; }
    void start() override {}
    void pause(bool) override {}
    void close(bool) override {}
    int xruns() override { return -1; }
    bool growBuffer() override { return false; }
    double latencyMs() override { return -1; }
    bool lostNow() override { return false; }
    int stateCode() override { return 0; }
};
int FakeBackend::opens = 0;
std::unique_ptr<AudioBackend> makeAudioBackend(AudioOut&) { return std::make_unique<FakeBackend>(); }

static long pump(AudioOut& a, int frames) {   // render [frames], return non-silent frames
    std::vector<float> buf(frames * 2);
    a.render(buf.data(), frames);
    long n = 0;
    for (int i = 0; i < frames; i++) if (buf[i * 2] != 0.0f) n++;
    return n;
}
int main() {
    setenv("N64_AUDIO_STALL_MS", "200", 1);
    setenv("N64_AUDIO_FIRST_MS", "200", 1);
    AudioOut a;
    check(a.open(44100), "open over fake backend");
    // Underruns count only after the first write.
    pump(a, 512);
    check(a.underrunsNow() == 0, "no underrun before first write");
    // 1 s of 44100 Hz in, pumped out in chunks: 48000 +- a burst of output.
    std::vector<int16_t> in(4410 * 2, 10000);
    long outFrames = 0;
    for (int chunk = 0; chunk < 10; chunk++) {
        a.write(in.data(), 4410);
        outFrames += pump(a, 4800);
    }
    outFrames += pump(a, 4800);
    printf("resampled out %ld frames\n", outFrames);
    check(std::labs(outFrames - 48000) <= 1024, "1 s 44100 -> ~48000 output frames");
    // waitForRoom returns at once at/below target+frame, waits while above (bounded 100 ms).
    auto t0 = std::chrono::steady_clock::now();
    a.waitForRoom();
    long ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count();
    check(ms < 50, "waitForRoom at target returns at once");
    // Steady state first (waitForRoom each frame, as the host does), then keep writing with no
    // render: the fill climbs past the ceiling and waitForRoom waits (bounded by its deadline).
    for (int i = 0; i < 30; i++) { a.write(in.data(), 735); pump(a, 800); a.waitForRoom(); }
    ms = 0;
    for (int i = 0; i < 12 && ms < 50; i++) {
        a.write(in.data(), 735);
        t0 = std::chrono::steady_clock::now();
        a.waitForRoom();
        ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count();
    }
    printf("waitForRoom above target waited %ld ms\n", ms);
    check(ms >= 50 && ms <= 250, "waitForRoom above target waits, bounded");
    pump(a, 16384);
    // Push on a full ring gives up after ~0.5 s and recovers when render runs again.
    for (int i = 0; i < 8; i++) a.write(in.data(), 4410);
    t0 = std::chrono::steady_clock::now();
    a.write(in.data(), 4410);
    ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count();
    printf("full-ring write gave up after %ld ms\n", ms);
    check(ms < 1500, "push gives up on a full ring");
    pump(a, 8192);
    a.write(in.data(), 441);
    check(pump(a, 512) > 0, "recovers when render runs again");
    // Resume drop keeps about the target.
    for (int i = 0; i < 4; i++) a.write(in.data(), 4410);
    a.setPaused(true);
    a.setPaused(false);
    pump(a, 512);
    printf("fill after resume drop %.1f ms\n", a.fillMs());
    check(a.fillMs() < 80, "resume drop keeps the target");
    // Stall watchdog: render, then silence past the stall window reopens.
    pump(a, 512);
    int opensBefore = FakeBackend::opens;
    sleepMs(350);
    a.keepAlive();
    check(FakeBackend::opens == opensBefore + 1, "no render for the stall window reopens");
    // Three silent reopens turn the watchdog off.
    for (int i = 0; i < 4; i++) { sleepMs(350); a.keepAlive(); }
    opensBefore = FakeBackend::opens;
    sleepMs(350);
    a.keepAlive();
    check(FakeBackend::opens == opensBefore, "watchdog off after silent reopens");
    a.close();
    printf("%s\n", fails ? "FAILED" : "all passed");
    return fails ? 1 : 0;
}
