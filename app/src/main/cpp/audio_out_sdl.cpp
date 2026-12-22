// The SDL2 audio backend (design section 5). Callback mode: SDL's audio thread calls
// AudioOut::render(), the same ring/pacing code AAudio's callback called. No xrun count and no
// presentation timestamp in SDL2, so xruns()/latencyMs() answer -1 (as Android does without them).
// Loss has no error callback: keepAlive polls lostNow() and the existing reopen picks the new
// default device. Rules: render() never calls into SDL; open/close only on the emulation thread
// (or close() under streamMutex_); the emulation thread never SDL_LockAudioDevice.
#include "joeylog.h"
#include "audio_out.h"
#include <SDL2/SDL.h>
#include <atomic>
#include <cstdio>

#define LOGI(...) joeyLog(ANDROID_LOG_INFO, "joey64host", __VA_ARGS__)
#define LOGE(...) joeyLog(ANDROID_LOG_ERROR, "joey64host", __VA_ARGS__)

namespace {
class SdlBackend : public AudioBackend {
public:
    explicit SdlBackend(AudioOut& out) : out_(out) {}
    ~SdlBackend() override { close(false); }
    bool open(bool /*plain: answers AAudio timeouts only*/, Opened& opened) override {
        if (SDL_InitSubSystem(SDL_INIT_AUDIO) != 0) {
            LOGE("audio: SDL audio init failed: %s", SDL_GetError());
            return false;
        }
        SDL_AudioSpec want{}, have{};
        want.freq = 48000;   // asked; the device's answer is the rate, as AAudio's native rate is
        want.format = AUDIO_F32SYS;
        want.channels = 2;
        // Item 13 section 1 starting values (device check 2 measures
        // underruns per mode on the ARC): Low 256, Auto 512, Safe 1024.
        want.samples = out_.latencyMode() == 1 ? 256 : out_.latencyMode() == 2 ? 1024 : 512;
        want.callback = &SdlBackend::cb;
        want.userdata = this;
        dev_ = SDL_OpenAudioDevice(nullptr, 0, &want, &have, SDL_AUDIO_ALLOW_FREQUENCY_CHANGE);
        if (!dev_) {
            LOGE("audio: SDL_OpenAudioDevice failed: %s", SDL_GetError());
            return false;
        }
        opened.rate = have.freq;
        opened.burstFrames = have.samples;
        char buf[160];
        snprintf(buf, sizeof buf, "SDL2 %s, burst %d", SDL_GetCurrentAudioDriver(), have.samples);
        opened.describe = buf;
        paused_ = true;   // SDL opens paused; start() unpauses
        return true;
    }
    void start() override { pause(false); }
    void pause(bool p) override {
        if (!dev_) return;
        paused_ = p;
        SDL_PauseAudioDevice(dev_, p ? 1 : 0);   // waits at most one callback (SDL's device lock)
    }
    void close(bool /*broken*/) override {
        if (!dev_) return;
        SDL_CloseAudioDevice(dev_);   // joins the audio thread (one callback at most)
        dev_ = 0;
    }
    int xruns() override { return -1; }
    bool growBuffer() override { return false; }
    double latencyMs() override { return -1; }
    bool lostNow() override {
        return dev_ && !paused_ && SDL_GetAudioDeviceStatus(dev_) == SDL_AUDIO_STOPPED;
    }
    int stateCode() override { return dev_ ? (int)SDL_GetAudioDeviceStatus(dev_) : -1; }
private:
    static void cb(void* user, Uint8* stream, int len) {
        auto* self = static_cast<SdlBackend*>(user);
        // False (the stall test) cannot stop an SDL device from its callback; silence instead and
        // let the watchdog reopen, which is what the test is for.
        if (!self->out_.render(reinterpret_cast<float*>(stream), len / (int)(sizeof(float) * 2)))
            SDL_memset(stream, 0, len);
    }
    AudioOut& out_;
    // pause() runs on the UI thread, lostNow()/close() on the emulation thread.
    std::atomic<SDL_AudioDeviceID> dev_{0};
    std::atomic<bool> paused_{true};
};
} // namespace

std::unique_ptr<AudioBackend> makeAudioBackend(AudioOut& out) { return std::make_unique<SdlBackend>(out); }
