#pragma once
// The microphone seam (design section 6): vru.cpp keeps the recording and resampling to 16 kHz
// (micFrames); a backend only opens the capture device. AAudio on Android (vru.cpp), SDL2 on Linux
// (mic_in_sdl.cpp). [preset] is Android's input preset index; SDL logs that presets do not apply.
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

__attribute__((visibility("hidden"))) bool micOpen(int wantRate, int preset, void (*frames)(const int16_t*, int), int& gotRate);
__attribute__((visibility("hidden"))) void micClose();
// vru.cpp: resample [frames] at the opened rate into the 16 kHz recording.
__attribute__((visibility("hidden"))) void micFrames(const int16_t* frames, int count);

// Linear resampling to 16 kHz, shared by micFrames and its host test. [pos] is the next output
// sample's place in the input (-1..0 between callbacks); [last] the previous callback's last frame.
struct __attribute__((visibility("hidden"))) MicResampler {
    int rate = 16000;
    double pos = 0;
    float last = 0;
    void reset(int r) { rate = r > 0 ? r : 16000; pos = 0; last = 0; }
    void feed(const int16_t* s, int frames, std::vector<int16_t>& out, size_t cap) {
        if (frames <= 0) return;
        if (rate == 16000) {
            size_t n = std::min<size_t>((size_t)frames, cap > out.size() ? cap - out.size() : 0);
            out.insert(out.end(), s, s + n);
            last = s[frames - 1];
            return;
        }
        const double step = (double)rate / 16000;
        while (out.size() < cap) {
            const int i0 = (int)std::floor(pos);
            if (i0 + 1 >= frames) break;
            const float a = i0 < 0 ? last : s[i0], b = s[i0 + 1];
            out.push_back((int16_t)std::lrint(a + (b - a) * (float)(pos - i0)));
            pos += step;
        }
        pos = std::max(pos - frames, -1.0);
        last = s[frames - 1];
    }
};
