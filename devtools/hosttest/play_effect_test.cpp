// Item 12 section 2: the unlock-sound decoders (WAV/Ogg Vorbis/MP3/FLAC)
// and the mix into the game samples. Fixtures are a 0.25 s 880 Hz sine
// at 44.1 kHz (ffmpeg, devtools/hosttest/fixtures); the bundled chime is
// the real unlock sound. Usage: play_effect_test <fixtures dir> <chime.wav>
#include "play_effect.h"
#include <cmath>
#include <cstdio>
#include <string>
#include <vector>
static int fails = 0;
static void check(bool ok, const char* name) { printf("%s %s\n", ok ? "ok  " : "FAIL", name); if (!ok) fails++; }

int main(int argc, char** argv) {
    if (argc < 3) { printf("usage: play_effect_test <fixtures> <chime.wav>\n"); return 2; }
    std::string dir = argv[1];
    struct Case { const char* file; long minFrames; long maxFrames; };
    // 0.25 s at 44100 = 11025 frames; MP3/Ogg pad a little.
    for (auto c : {Case{"tone.wav", 11025, 11025}, Case{"tone.flac", 11025, 11025},
                   Case{"tone.ogg", 10000, 13000}, Case{"tone.mp3", 10000, 14000}}) {
        std::vector<float> stereo; int rate = 0;
        bool ok = PlayEffect::decode(dir + "/" + c.file, stereo, rate);
        long frames = (long)stereo.size() / 2;
        printf("%s: ok=%d rate=%d frames=%ld\n", c.file, ok, rate, frames);
        check(ok && rate == 44100 && frames >= c.minFrames && frames <= c.maxFrames, c.file);
        check(PlayEffect::canDecode(dir + "/" + c.file), "canDecode");
    }
    // The bundled chime: 55125 mono frames at 44100.
    {
        std::vector<float> stereo; int rate = 0;
        bool ok = PlayEffect::decode(argv[2], stereo, rate);
        check(ok && rate == 44100 && stereo.size() / 2 == 55125, "bundled chime");
    }
    check(!PlayEffect::canDecode(dir + "/nope.wav"), "missing file refused");
    check(!PlayEffect::play(dir + "/nope.wav", 1.0f), "missing file not played");
    // Mix: play the tone, mix over silence at 48 kHz, hear it, then it ends.
    PlayEffect::setGameStreamOpen(true);  // no preview device in the test
    check(PlayEffect::play(dir + "/tone.wav", 0.5f), "play tone");
    check(PlayEffect::active(), "active after play");
    std::vector<float> out(48000 * 2, 0.0f);
    PlayEffect::mixInto(out.data(), 48000, 48000);
    double peak = 0;
    for (float s : out) peak = std::max(peak, (double)std::fabs(s));
    printf("mix peak %.3f\n", peak);
    check(peak > 0.04 && peak <= 0.51, "mixed at gain");  // fixture sine peaks at 0.125, gain 0.5
    check(!PlayEffect::active(), "ended after its length");
    // Stop mid-play.
    check(PlayEffect::play(dir + "/tone.wav", 1.0f), "play again");
    PlayEffect::stop();
    std::vector<float> silent(1024 * 2, 0.0f);
    PlayEffect::mixInto(silent.data(), 1024, 48000);
    bool any = false;
    for (float s : silent) any |= s != 0.0f;
    check(!any, "stop silences");
    printf(fails ? "%d FAILURES\n" : "all ok\n", fails);
    return fails ? 1 : 0;
}
