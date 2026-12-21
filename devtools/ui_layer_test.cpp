// UI layer host test (design 03 Testing/Host): slot exclusion, dirty-mask
// accumulation, visibility gen, and a producer/consumer pair for 100,000
// frames with no torn frame (each frame's tiles carry its frame number).
// Also the pure present-clock and panel-rotation helpers.
#include "ui_layer.h"
#include "panel_rotation.h"
#include "present_clock.h"
#include <atomic>
#include <cassert>
#include <cstdio>
#include <cstring>
#include <thread>
#include <vector>

static int failures = 0;
#define CHECK(cond) do { if (!(cond)) { \
    std::printf("FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond); failures++; } } while (0)

int main() {
    using namespace Display;
    UiLayer layer;
    CHECK(!layer.configured());
    CHECK(layer.acquire() == -1);
    int slot = -1;
    std::vector<uint64_t> dirty;
    CHECK(!layer.take(slot, dirty));

    // 130x70: tiles 3x2 (edges clipped), 1 dirty word.
    CHECK(layer.configure(130, 70));
    CHECK(layer.tilesX() == 3 && layer.tilesY() == 2 && layer.dirtyWords() == 1);
    CHECK(!layer.configure(0, 70));
    CHECK(layer.configure(130, 70)); // reconfigure resets

    // Nothing published: take refuses even when visible.
    layer.setVisible(true);
    CHECK(!layer.take(slot, dirty));

    // Acquire never returns newest or reading.
    int a = layer.acquire();
    CHECK(a >= 0);
    std::memset(layer.buffer(a), 0x11, 130 * 70 * 4);
    uint64_t maskA = 0b000101; // tiles 0 and 2
    layer.publish(a, &maskA, 1);
    CHECK(layer.take(slot, dirty));
    CHECK(slot == a);
    CHECK(dirty.size() == 1 && dirty[0] == 0b111111); // configure's all-dirty OR'd in
    // While a is being read and is newest, acquire gives another slot.
    int b = layer.acquire();
    CHECK(b >= 0 && b != a);
    uint64_t maskB = 0b010000;
    layer.publish(b, &maskB, 1);
    // Now newest=b, reading=a: acquire must give the third slot.
    int c = layer.acquire();
    CHECK(c >= 0 && c != a && c != b);
    layer.release(a);
    // Dirty masks accumulate across skipped frames and clear on take.
    uint64_t maskC = 0b100000;
    layer.publish(c, &maskC, 1);
    CHECK(layer.take(slot, dirty));
    CHECK(slot == c);
    CHECK(dirty[0] == (maskB | maskC)); // b's tiles were never taken, so they persist
    layer.release(c);
    // Repeat take: same slot, empty mask.
    CHECK(layer.take(slot, dirty));
    CHECK(slot == c && dirty[0] == 0);
    layer.release(c);

    // setVisible(false) bumps gen and take refuses (cleared at once);
    // setVisible(true) marks every tile dirty again.
    uint32_t gen = layer.gen();
    layer.setVisible(false);
    CHECK(layer.gen() > gen);
    CHECK(!layer.take(slot, dirty));
    gen = layer.gen();
    layer.setVisible(false); // no change, no bump
    CHECK(layer.gen() == gen);
    layer.setVisible(true);
    CHECK(layer.take(slot, dirty));
    CHECK(dirty[0] == 0b111111);
    layer.release(slot);

    // Wake callback fires on publish and visibility change.
    std::atomic<int> wakes{0};
    layer.setWakeCallback([&] { wakes++; });
    int d = layer.acquire();
    layer.publish(d, &maskA, 1);
    CHECK(wakes == 1);
    layer.setVisible(false);
    CHECK(wakes == 2);
    layer.setWakeCallback(nullptr);

    // Producer/consumer: 100,000 frames, each tile stamped with the frame
    // number in its first pixel; the consumer must never see a torn frame
    // (tiles from two frames) and frame numbers never go backwards.
    UiLayer threaded;
    CHECK(threaded.configure(192, 128)); // 3x2 tiles
    threaded.setVisible(true);
    std::atomic<bool> stop{false};
    std::atomic<int> torn{0};
    std::thread consumer([&] {
        uint32_t last = 0;
        while (!stop.load()) {
            int s = -1;
            std::vector<uint64_t> dmask;
            if (!threaded.take(s, dmask)) { std::this_thread::yield(); continue; }
            const uint8_t* px = threaded.buffer(s);
            uint32_t frame = 0;
            bool first = true;
            for (int ty = 0; ty < 2; ty++) {
                for (int tx = 0; tx < 3; tx++) {
                    uint32_t v;
                    std::memcpy(&v, px + ((size_t)(ty * 64) * 192 + tx * 64) * 4, 4);
                    if (first) { frame = v; first = false; }
                    else if (v != frame) torn++;
                }
            }
            if (frame < last) torn++;
            last = frame;
            threaded.release(s);
        }
    });
    for (uint32_t frame = 1; frame <= 100000; frame++) {
        int s = threaded.acquire();
        CHECK(s >= 0);
        uint8_t* px = threaded.buffer(s);
        for (int ty = 0; ty < 2; ty++)
            for (int tx = 0; tx < 3; tx++)
                std::memcpy(px + ((size_t)(ty * 64) * 192 + tx * 64) * 4, &frame, 4);
        uint64_t all = 0b111111;
        threaded.publish(s, &all, 1);
    }
    stop = true;
    consumer.join();
    CHECK(torn == 0);

    // Present clock: 60 Hz mode (148.5 MHz, 2200x1125) and degenerate modes.
    uint64_t ns = refreshNsFromMode(148500, 2200, 1125);
    CHECK(ns > 16600000 && ns < 16700000);
    CHECK(refreshNsFromMode(0, 2200, 1125) == 0);
    CHECK(refreshNsFromMode(148500, 0, 1125) == 0);

    // Panel rotation helpers.
    CHECK(PanelRotation::normalize(-90) == 270);
    CHECK(PanelRotation::normalize(45) == 0);
    CHECK(PanelRotation::logicalWidth(480, 640, 90) == 640);
    CHECK(PanelRotation::logicalHeight(480, 640, 90) == 480);
    CHECK(PanelRotation::logicalWidth(640, 480, 180) == 640);
    CHECK(PanelRotation::vkPreTransform(0) == 0x1);
    CHECK(PanelRotation::vkPreTransform(90) == 0x8);
    CHECK(PanelRotation::vkPreTransform(180) == 0x4);
    CHECK(PanelRotation::vkPreTransform(270) == 0x2);

    if (failures) { std::printf("ui_layer_test: %d failures\n", failures); return 1; }
    std::printf("ui_layer_test: all passed\n");
    return 0;
}
