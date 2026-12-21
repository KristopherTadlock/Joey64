#pragma once
// The in-game UI layer (docs/linux/design/03-game-mode.md section 4): a host-owned, per-frame
// RGBA8 premultiplied layer the Linux shell draws into (CPU raster, direct ByteBuffers, no copy)
// and both renderers composite after look/librashader and before present. Compiled on both
// platforms, inert unless configured: Android never configures it (SurfaceFlinger composites
// the overlay windows), so Android's output is unchanged.
//
// Triple buffering: the producer never waits for the renderer and the renderer never sees a
// half-drawn frame. Dirty tiles are 64x64; the producer publishes the tiles that changed and
// the renderer uploads only those bands. The mutex is held only to swap slot indices.
#include <atomic>
#include <cstdint>
#include <functional>
#include <mutex>
#include <vector>

namespace Display {

struct UiLayer {
    static constexpr int kTile = 64;
    static constexpr int kSlots = 3;

    // Logical (unrotated) size in px; allocates 3 zeroed buffers. False on a bad size.
    // Reconfiguring frees the old buffers: the producer must have stopped (teardown order).
    bool configure(int w, int h);
    void clear();                       // frees buffers, unconfigures, bumps gen()
    bool configured() const { return w_ > 0; }
    int width() const { return w_; }
    int height() const { return h_; }
    int tilesX() const { return (w_ + kTile - 1) / kTile; }
    int tilesY() const { return (h_ + kTile - 1) / kTile; }
    int dirtyWords() const { return (tilesX() * tilesY() + 63) / 64; }

    uint8_t* buffer(int slot);          // producer: Skia draws straight into it
    int acquire();                      // a slot neither newest published nor being read; -1 unconfigured
    // ORs dirtyTiles (dirtyWords() words, row-major tiles) into the pending mask; newest = slot.
    void publish(int slot, const uint64_t* dirtyTiles, int words);
    void setVisible(bool on);           // false: nothing drawn, nothing composited, cleared at once
    bool visible() const { return visible_.load(std::memory_order_relaxed); }

    // Renderer side, emulation thread: newest slot and the pending mask (cleared); marks the
    // slot as read until release(). False when unconfigured, invisible or nothing published.
    // A repeat take with no publish since returns the same slot with an empty mask (the
    // texture already holds it; compositing still happens every present).
    bool take(int& slot, std::vector<uint64_t>& dirty);
    void release(int slot);

    uint32_t gen() const { return gen_.load(std::memory_order_relaxed); } // publish/setVisible/clear
    // Called (outside the mutex) on publish and setVisible: the host wakes its paused loop so
    // a paused game presents the held frame again with the new layer (design section 4).
    void setWakeCallback(std::function<void()> fn);

private:
    void markAllDirtyLocked();
    void wake();

    std::mutex m_;
    int w_ = 0, h_ = 0;
    std::vector<uint8_t> buffers_[kSlots];
    std::vector<uint64_t> pending_;
    int newest_ = -1, reading_ = -1, lastAcquired_ = -1;
    std::atomic<bool> visible_{false};
    std::atomic<uint32_t> gen_{0};
    std::function<void()> wake_;
};

UiLayer& uiLayer();

} // namespace Display
