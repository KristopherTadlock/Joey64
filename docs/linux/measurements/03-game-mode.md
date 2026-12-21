# Item 3 (game mode) measurements

Host-only so far; no ARC device run yet. G1-G7 and the design's device
checks 1-15 / Android checks 1-5 are **not measured** -- this file records
what was verified on the host and what remains, so the numbers are not
invented later.

## Verified on host

- Supervisor test (`joey64_run_test.sh`): tier selection, 10/11/0 round
  trip, exit 12 restart, game crash -> `result.json` with `framesDrawn`
  from progress -> launcher, signal-killed game, frontend game crash
  exits, three launcher crashes -> stop + `last-crash.txt`, second
  instance exit 4 with PID, SIGTERM shutdown exits 0 without relaunch.
- `ui_layer_test` (CTest, also under ThreadSanitizer): slot exclusion,
  dirty accumulation, visibility generations, wake callback, 100k-frame
  producer/consumer with no torn frames, present-clock refresh maths,
  panel-rotation/preTransform values.
- Native host build + full CTest suite (12 tests) pass; JNI symbol check
  covers the new UiLayerBridge/GameWindow declarations.
- Pure Kotlin game seams (TileDiff, OverlayPacer, GameInputRouter,
  GameLifecycle) compile and pass a host harness; the Gradle test task
  itself was blocked by daemon/memory contention on the build VM and is
  owed to CI (the merge bar).

## Not measured / not verified

- G1 game JVM RSS, G2 total resident, G3 library-to-first-frame,
  G4 quit-to-library, G5 UI upload/composite cost, G6 invisible-layer
  cost, G7 20 suspend/resume cycles: all device measurements, pending.
- KMSDRM GLES context/swap, `VK_KHR_display` surface + preTransform vs
  turn pass, DRM refresh/vblank and master polling on a real panel.
- PanVK: ARC/RK3566 Vulkan is off in thimsy-os today (item 15 T3); the
  Vulkan UI/turn pass is host-syntax-checked only, no lavapipe readback
  test yet, and rotation direction is unverified on hardware.
- GL composite readback (llvmpipe) and Android device checks: pending.
  Android inertness rests on the layer never being configured there,
  rotation reading 0, and no new swapchain usage flag.
