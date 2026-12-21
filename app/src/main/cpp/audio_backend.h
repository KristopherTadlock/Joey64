#pragma once
// The audio device seam (design section 5): AudioOut keeps the ring, resampler, rate control,
// waitForRoom, watchdog and stats; a backend only opens the device and calls AudioOut::render()
// from its callback. AAudio on Android (audio_out.cpp), SDL2 on Linux (audio_out_sdl.cpp).
#include <memory>
#include <string>
class AudioOut;
// Hidden: the seam is internal; Android exports must not grow (design section 12).
class __attribute__((visibility("hidden"))) AudioBackend {
public:
    struct Opened { int rate = 0; int burstFrames = 0; std::string describe; };
    virtual ~AudioBackend() = default;
    // Stereo float at the device's rate; callbacks call render(). [plain] is AAudio's plain mode.
    virtual bool open(bool plain, Opened& out) = 0;
    virtual void start() = 0;
    virtual void pause(bool p) = 0;
    virtual void close(bool broken) = 0;   // endStream's pause-then-stop logic stays in the AAudio one
    virtual int xruns() = 0;               // -1: the backend has no count
    virtual bool growBuffer() = 0;         // AAudio: +1 burst; SDL: false
    virtual double latencyMs() = 0;        // -1: unknown
    virtual bool lostNow() = 0;            // polled by keepAlive (SDL: device stopped while not paused)
    virtual int stateCode() = 0;           // for the stall log line
};
__attribute__((visibility("hidden"))) std::unique_ptr<AudioBackend> makeAudioBackend(AudioOut& out);
