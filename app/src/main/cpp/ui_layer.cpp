#include "ui_layer.h"
#include <cstring>

namespace Display {

UiLayer& uiLayer() {
    static UiLayer layer;
    return layer;
}

bool UiLayer::configure(int w, int h) {
    if (w <= 0 || h <= 0 || w > 16384 || h > 16384) return false;
    std::lock_guard<std::mutex> lock(m_);
    w_ = w; h_ = h;
    for (auto& b : buffers_) b.assign((size_t)w * h * 4, 0);
    pending_.assign(dirtyWords(), 0);
    newest_ = reading_ = lastAcquired_ = -1;
    visible_ = false;
    markAllDirtyLocked();
    gen_.fetch_add(1, std::memory_order_relaxed);
    return true;
}

void UiLayer::clear() {
    {
        std::lock_guard<std::mutex> lock(m_);
        w_ = h_ = 0;
        for (auto& b : buffers_) { b.clear(); b.shrink_to_fit(); }
        pending_.clear();
        newest_ = reading_ = lastAcquired_ = -1;
        visible_ = false;
        gen_.fetch_add(1, std::memory_order_relaxed);
    }
    wake();
}

uint8_t* UiLayer::buffer(int slot) {
    std::lock_guard<std::mutex> lock(m_);
    if (slot < 0 || slot >= kSlots || buffers_[slot].empty()) return nullptr;
    return buffers_[slot].data();
}

int UiLayer::acquire() {
    std::lock_guard<std::mutex> lock(m_);
    if (!configured()) return -1;
    for (int i = 1; i <= kSlots; i++) {
        int slot = (lastAcquired_ + i) % kSlots;
        if (slot != newest_ && slot != reading_) {
            lastAcquired_ = slot;
            return slot;
        }
    }
    return -1; // unreachable with 3 slots, 2 exclusions
}

void UiLayer::publish(int slot, const uint64_t* dirtyTiles, int words) {
    {
        std::lock_guard<std::mutex> lock(m_);
        if (!configured() || slot < 0 || slot >= kSlots) return;
        if (dirtyTiles) {
            int n = words < (int)pending_.size() ? words : (int)pending_.size();
            for (int i = 0; i < n; i++) pending_[i] |= dirtyTiles[i];
        }
        newest_ = slot;
        gen_.fetch_add(1, std::memory_order_relaxed);
    }
    wake();
}

void UiLayer::setVisible(bool on) {
    bool changed = false;
    {
        std::lock_guard<std::mutex> lock(m_);
        if (visible_.load(std::memory_order_relaxed) != on) {
            visible_ = on;
            changed = true;
            // Turning visible again: the renderer's texture may hold a stale frame (or
            // none), so every tile uploads. Turning invisible clears at once: take()
            // refuses, so nothing stale is composited (design section 4).
            if (on && configured()) markAllDirtyLocked();
            gen_.fetch_add(1, std::memory_order_relaxed);
        }
    }
    if (changed) wake();
}

bool UiLayer::take(int& slot, std::vector<uint64_t>& dirty) {
    std::lock_guard<std::mutex> lock(m_);
    if (!configured() || !visible_.load(std::memory_order_relaxed) || newest_ < 0) return false;
    slot = newest_;
    dirty = pending_;
    std::fill(pending_.begin(), pending_.end(), 0);
    reading_ = slot;
    return true;
}

void UiLayer::release(int slot) {
    std::lock_guard<std::mutex> lock(m_);
    if (reading_ == slot) reading_ = -1;
}

void UiLayer::setWakeCallback(std::function<void()> fn) {
    std::lock_guard<std::mutex> lock(m_);
    wake_ = std::move(fn);
}

void UiLayer::markAllDirtyLocked() {
    std::fill(pending_.begin(), pending_.end(), ~0ull);
    int tiles = tilesX() * tilesY();
    if (!pending_.empty() && tiles % 64) pending_.back() = (1ull << (tiles % 64)) - 1;
}

void UiLayer::wake() {
    std::function<void()> fn;
    { std::lock_guard<std::mutex> lock(m_); fn = wake_; }
    if (fn) fn();
}

} // namespace Display
