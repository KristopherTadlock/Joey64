#pragma once
#include <cstdint>
#include <string>
#include <vector>

// The unlock sound on Linux (item 12 section 2): decode a WAV/Ogg
// Vorbis/MP3/FLAC file with the vendored single-file decoders
// (third_party/dr_libs, third_party/stb) and mix it into the SDL audio
// after the game samples. Android keeps MediaPlayer; the JNI entry
// points exist there too (the symbol check) but nothing calls them.
//
// One effect at a time, as MediaPlayer had it: a new play stops the one
// before. The decoded samples are held behind a mutex; the audio
// callback only reads through an atomic cursor, so mixing never locks
// or allocates. When no game stream is open (the launcher preview),
// play() opens a short-lived SDL device of its own (Linux only).

namespace PlayEffect {

// Decode [path] to interleaved stereo float. False when no decoder
// takes it (the caller logs once and plays nothing). Caps: 30 s, so a
// whole song picked by mistake can't sit in memory.
bool decode(const std::string& path, std::vector<float>& stereo, int& rate);

// Whether [path] decodes at all (the own-sound import's check): the
// first frame is enough, so this is decode() with a tiny cap.
bool canDecode(const std::string& path);

// Play [path] at [gain] 0..1, stopping any effect already playing.
// False when it doesn't decode.
bool play(const std::string& path, float gain);

void stop();

// The game stream opened/closed (AudioOut): while open, its callback
// mixes; while closed, play() opens the preview device.
void setGameStreamOpen(bool open);

// Mix the playing effect into [out] (stereo float, [frames] frames at
// [dstRate]), after the game samples, clamped. Audio callback: no
// lock, no allocation. [gameOpen] false means the preview device owns
// playback and the game callback must not also mix.
void mixInto(float* out, int frames, int dstRate);

// Whether an effect is still sounding (tests, the preview thread).
bool active();

// Frames decoded by the last successful decode (the host test's count).
int64_t lastDecodedFrames();

}  // namespace PlayEffect
