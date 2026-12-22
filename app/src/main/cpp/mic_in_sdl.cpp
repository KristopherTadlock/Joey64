// The SDL2 microphone backend (design section 6): default capture device, mono S16, 16 kHz asked
// (frequency change allowed; micFrames resamples whatever rate came). Input presets are Android's.
#include "joeylog.h"
#include "mic_in.h"
#include <SDL2/SDL.h>

#define LOGI(...) joeyLog(ANDROID_LOG_INFO, "joey64vru", __VA_ARGS__)
#define LOGW(...) joeyLog(ANDROID_LOG_WARN, "joey64vru", __VA_ARGS__)

namespace {
SDL_AudioDeviceID g_dev = 0;
void (*g_frames)(const int16_t*, int) = nullptr;
void cb(void*, Uint8* stream, int len) {
    if (g_frames) g_frames(reinterpret_cast<const int16_t*>(stream), len / (int)sizeof(int16_t));
}
} // namespace

bool micOpen(int wantRate, int /*preset*/, void (*frames)(const int16_t*, int), int& gotRate) {
    if (g_dev) return true;
    if (SDL_InitSubSystem(SDL_INIT_AUDIO) != 0) {
        LOGW("VRU: SDL audio init failed: %s", SDL_GetError());
        return false;
    }
    if (SDL_GetNumAudioDevices(1) <= 0) {
        LOGW("VRU: no capture device, so nothing is heard");
        return false;
    }
    SDL_AudioSpec want{}, have{};
    want.freq = wantRate;
    want.format = AUDIO_S16SYS;
    want.channels = 1;
    want.samples = 512;
    want.callback = &cb;
    g_frames = frames;
    g_dev = SDL_OpenAudioDevice(nullptr, 1, &want, &have, SDL_AUDIO_ALLOW_FREQUENCY_CHANGE);
    if (!g_dev) {
        LOGW("VRU: microphone not opened (%s)", SDL_GetError());
        g_frames = nullptr;
        return false;
    }
    gotRate = have.freq > 0 ? have.freq : wantRate;
    SDL_PauseAudioDevice(g_dev, 0);
    LOGI("VRU: microphone open, %d Hz%s, SDL capture (input presets do not apply on Linux)", gotRate,
         gotRate != wantRate ? ", turned into 16000 for the recognizer" : "");
    return true;
}

void micClose() {
    if (!g_dev) return;
    SDL_CloseAudioDevice(g_dev);
    g_dev = 0;
    g_frames = nullptr;
    LOGI("VRU: microphone closed");
}
