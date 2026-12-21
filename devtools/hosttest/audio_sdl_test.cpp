// SDL audio backend over SDL's disk driver (design 02 s10). CTest sets SDL_AUDIODRIVER=disk and
// SDL_DISKAUDIOFILE; without them this skips with a message.
#include "audio_out.h"
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <thread>
#include <vector>
static int fails = 0;
static void check(bool ok, const char* name) { printf("%s %s\n", ok ? "ok  " : "FAIL", name); if (!ok) fails++; }
static long fileSize(const char* p) { FILE* f = fopen(p, "rb"); if (!f) return -1; fseek(f, 0, SEEK_END); long n = ftell(f); fclose(f); return n; }
int main() {
    const char* file = getenv("SDL_DISKAUDIOFILE");
    if (!file || !getenv("SDL_AUDIODRIVER")) { printf("skip: SDL_AUDIODRIVER/SDL_DISKAUDIOFILE not set\n"); return 0; }
    remove(file);
    AudioOut a;
    if (!a.open(44100)) { printf("skip: SDL audio device did not open (disk driver unavailable)\n"); return 0; }
    printf("device rate %d\n", a.dstRate());
    check(a.dstRate() > 0, "opened rate is used");
    std::vector<int16_t> in(441 * 2);
    for (int chunk = 0; chunk < 100; chunk++) {   // ~1 s of sine, fed in real time
        for (int i = 0; i < 441; i++) {
            int16_t s = (int16_t)(sin(2 * 3.14159265 * 440 * (chunk * 441 + i) / 44100.0) * 10000);
            in[i * 2] = in[i * 2 + 1] = s;
        }
        a.write(in.data(), 441);
        a.waitForRoom();
        std::this_thread::sleep_for(std::chrono::milliseconds(10));
    }
    std::this_thread::sleep_for(std::chrono::milliseconds(200));
    long size1 = fileSize(file);
    printf("disk file %ld bytes after ~1 s\n", size1);
    double secs = size1 > 0 ? size1 / (double)(a.dstRate() * 2 * 4) : 0;
    check(secs > 0.5 && secs < 2.0, "about a second of audio written");
    // Not silent.
    bool loud = false;
    if (FILE* f = fopen(file, "rb")) {
        std::vector<float> buf(8192);
        size_t n = fread(buf.data(), sizeof(float), buf.size(), f);
        for (size_t i = 0; i < n; i++) if (buf[i] > 0.01f || buf[i] < -0.01f) loud = true;
        fclose(f);
    }
    check(loud, "not silent");
    // While paused the file stops growing.
    a.setPaused(true);
    std::this_thread::sleep_for(std::chrono::milliseconds(150));
    long p1 = fileSize(file);
    std::this_thread::sleep_for(std::chrono::milliseconds(300));
    long p2 = fileSize(file);
    printf("paused sizes %ld -> %ld\n", p1, p2);
    if (const char* drv = getenv("SDL_AUDIODRIVER"); drv && !strcmp(drv, "disk"))
        printf("skip: SDL's disk driver ignores pause (status still reports paused); ALSA pause is device check 4\n");
    else
        check(p2 - p1 <= a.dstRate() / 10 * 8, "paused: file stops growing");
    a.setPaused(false);
    a.close();
    printf("%s\n", fails ? "FAILED" : "all passed");
    return fails ? 1 : 0;
}
