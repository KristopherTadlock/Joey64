// See play_effect.h. The decoders are compiled in this one TU.
#include "play_effect.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <thread>

#define DR_WAV_IMPLEMENTATION
#include "third_party/dr_libs/dr_wav.h"
#define DR_MP3_IMPLEMENTATION
#include "third_party/dr_libs/dr_mp3.h"
#define DR_FLAC_IMPLEMENTATION
#include "third_party/dr_libs/dr_flac.h"
// stb_vorbis.c is C; compile it as C++ here (it is written to allow it).
#include "third_party/stb/stb_vorbis.c"

#ifndef __ANDROID__
#include <SDL.h>
#endif

namespace {

constexpr int kMaxSeconds = 30;

std::mutex g_mutex;
// The playing effect: stereo float at g_rate, gain applied at mix time.
std::vector<float> g_samples;
int g_rate = 48000;
float g_gain = 1.0f;
// Cursor in source frames (fractional: resampled linearly to dstRate).
std::atomic<double> g_pos{-1.0};  // <0: nothing playing
std::atomic<int64_t> g_lastFrames{0};
std::atomic<bool> g_gameOpen{false};
#ifndef __ANDROID__
std::atomic<bool> g_previewOpen{false};
#endif

bool toStereo(const float* in, uint64_t frames, unsigned channels, int rate,
              std::vector<float>& stereo, int& rateOut) {
    if (!in || frames == 0 || channels == 0 || rate <= 0) return false;
    uint64_t take = std::min<uint64_t>(frames, (uint64_t)rate * kMaxSeconds);
    stereo.resize((size_t)take * 2);
    for (uint64_t i = 0; i < take; ++i) {
        float l = in[i * channels];
        float r = channels > 1 ? in[i * channels + 1] : l;
        stereo[i * 2] = l;
        stereo[i * 2 + 1] = r;
    }
    rateOut = rate;
    g_lastFrames = (int64_t)take;
    return true;
}

}  // namespace

namespace PlayEffect {

bool decode(const std::string& path, std::vector<float>& stereo, int& rate) {
    // Sniff by content, not name: the own sound is stored extensionless.
    FILE* f = std::fopen(path.c_str(), "rb");
    if (!f) return false;
    unsigned char head[16] = {};
    size_t got = std::fread(head, 1, sizeof(head), f);
    std::fclose(f);
    if (got < 4) return false;
    auto starts = [&](const char* magic, size_t n) {
        return got >= n && std::memcmp(head, magic, n) == 0;
    };
    if (starts("RIFF", 4) || starts("RIFX", 4) || starts("RF64", 4)) {
        unsigned channels = 0, sampleRate = 0;
        drwav_uint64 frames = 0;
        float* pcm = drwav_open_file_and_read_pcm_frames_f32(path.c_str(), &channels, &sampleRate, &frames, nullptr);
        bool ok = toStereo(pcm, frames, channels, (int)sampleRate, stereo, rate);
        drwav_free(pcm, nullptr);
        return ok;
    }
    if (starts("fLaC", 4)) {
        unsigned channels = 0, sampleRate = 0;
        drflac_uint64 frames = 0;
        float* pcm = drflac_open_file_and_read_pcm_frames_f32(path.c_str(), &channels, &sampleRate, &frames, nullptr);
        bool ok = toStereo(pcm, frames, channels, (int)sampleRate, stereo, rate);
        drflac_free(pcm, nullptr);
        return ok;
    }
    if (starts("OggS", 4)) {
        int channels = 0, sampleRate = 0;
        short* pcm = nullptr;
        int frames = stb_vorbis_decode_filename(path.c_str(), &channels, &sampleRate, &pcm);
        if (frames <= 0 || !pcm) { std::free(pcm); return false; }
        std::vector<float> f32((size_t)frames * channels);
        for (size_t i = 0; i < f32.size(); ++i) f32[i] = pcm[i] / 32768.0f;
        std::free(pcm);
        return toStereo(f32.data(), (uint64_t)frames, (unsigned)channels, sampleRate, stereo, rate);
    }
    // MP3: an ID3 tag or a frame sync.
    if (starts("ID3", 3) || (head[0] == 0xFF && (head[1] & 0xE0) == 0xE0)) {
        drmp3_config config{};
        drmp3_uint64 frames = 0;
        float* pcm = drmp3_open_file_and_read_pcm_frames_f32(path.c_str(), &config, &frames, nullptr);
        bool ok = toStereo(pcm, frames, config.channels, (int)config.sampleRate, stereo, rate);
        drmp3_free(pcm, nullptr);
        return ok;
    }
    return false;
}

bool canDecode(const std::string& path) {
    std::vector<float> stereo;
    int rate = 0;
    return decode(path, stereo, rate) && !stereo.empty();
}

bool active() {
    double pos = g_pos.load(std::memory_order_relaxed);
    if (pos < 0) return false;
    std::lock_guard<std::mutex> lock(g_mutex);
    return pos < (double)(g_samples.size() / 2);
}

int64_t lastDecodedFrames() { return g_lastFrames.load(std::memory_order_relaxed); }

void stop() { g_pos.store(-1.0, std::memory_order_relaxed); }

void setGameStreamOpen(bool open) { g_gameOpen.store(open, std::memory_order_relaxed); }

void mixInto(float* out, int frames, int dstRate) {
    double pos = g_pos.load(std::memory_order_relaxed);
    if (pos < 0 || dstRate <= 0) return;
    // The samples vector is only replaced under g_mutex by play(), which
    // first stores pos=-1; a callback that saw pos>=0 may still race the
    // replacement, so take the lock with try_lock: skipping one buffer
    // of a 1 s chime beats blocking the audio thread.
    std::unique_lock<std::mutex> lock(g_mutex, std::try_to_lock);
    if (!lock.owns_lock()) return;
    pos = g_pos.load(std::memory_order_relaxed);
    if (pos < 0) return;
    const double step = (double)g_rate / (double)dstRate;
    const double total = (double)(g_samples.size() / 2);
    for (int i = 0; i < frames; ++i) {
        if (pos >= total) { pos = -1; break; }
        size_t at = (size_t)pos;
        double frac = pos - (double)at;
        size_t next = std::min(at + 1, g_samples.size() / 2 - 1);
        float l = (float)(g_samples[at * 2] * (1 - frac) + g_samples[next * 2] * frac) * g_gain;
        float r = (float)(g_samples[at * 2 + 1] * (1 - frac) + g_samples[next * 2 + 1] * frac) * g_gain;
        out[i * 2] = std::clamp(out[i * 2] + l, -1.0f, 1.0f);
        out[i * 2 + 1] = std::clamp(out[i * 2 + 1] + r, -1.0f, 1.0f);
        pos += step;
    }
    g_pos.store(pos >= total ? -1.0 : pos, std::memory_order_relaxed);
}

#ifndef __ANDROID__
// The launcher preview: no game stream is open, so open a short-lived
// SDL device whose callback is mixInto over silence, and close it when
// the effect ends (a detached thread waits; stop()/a new play ends it).
void previewThread() {
    if (SDL_InitSubSystem(SDL_INIT_AUDIO) != 0) return;
    SDL_AudioSpec want{}, have{};
    want.freq = 48000;
    want.format = AUDIO_F32SYS;
    want.channels = 2;
    want.samples = 1024;
    want.callback = [](void*, Uint8* stream, int len) {
        float* out = reinterpret_cast<float*>(stream);
        int frames = len / (int)(sizeof(float) * 2);
        std::memset(out, 0, (size_t)len);
        mixInto(out, frames, 48000);
    };
    SDL_AudioDeviceID dev = SDL_OpenAudioDevice(nullptr, 0, &want, &have, 0);
    if (!dev) { SDL_QuitSubSystem(SDL_INIT_AUDIO); return; }
    SDL_PauseAudioDevice(dev, 0);
    while (active()) SDL_Delay(20);
    SDL_CloseAudioDevice(dev);
    SDL_QuitSubSystem(SDL_INIT_AUDIO);
    g_previewOpen = false;
}
#endif

bool play(const std::string& path, float gain) {
    std::vector<float> stereo;
    int rate = 0;
    if (!decode(path, stereo, rate)) return false;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        g_pos.store(-1.0, std::memory_order_relaxed);
        g_samples = std::move(stereo);
        g_rate = rate;
        g_gain = std::clamp(gain, 0.0f, 1.0f);
        g_pos.store(0.0, std::memory_order_relaxed);
    }
#ifndef __ANDROID__
    // The game stream's callback mixes while it is open; otherwise this
    // is a launcher preview and a short-lived device plays it.
    if (!g_gameOpen.load(std::memory_order_relaxed) && !g_previewOpen.exchange(true)) {
        std::thread(previewThread).detach();
    }
#endif
    return true;
}

}  // namespace PlayEffect
