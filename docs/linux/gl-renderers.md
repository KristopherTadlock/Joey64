# GLideN64 and Glide64 on small Linux handhelds

Where the time goes with the two OpenGL ES renderers, what was done about it, and how to measure it again.
Device: RG ARC-D (RK3566: four Cortex-A55 at up to 1.8 GHz, Mali-G52 with one core), 640x480 screen, Mesa 26.3 (Panfrost).

## Results, 29 December 2026

Speed with the limit off, in % of the game's full speed (100 % = 60 frames a second), 600 frames from a save state,
drawn off-screen. 1x draws 320x240, 2x draws 640x480. The number after the slash is the slowest 1 % of the frames.

| Game | GLideN64 1x | GLideN64 2x | Glide64 1x | Glide64 2x |
|---|---|---|---|---|
| GoldenEye 007 | 149 / 39 | 142 / 38 | 181 / 44 | 180 / 43 |
| Cruis'n USA | 175 / 87 | 172 / 86 | 238 / 121 | 235 / 119 |
| Yoshi's Story | 274 / 121 | 196 / 58 | 230 / 117 | 219 / 114 |
| Super Mario 64 | 357 / 172 | 336 / 154 | 403 / 177 | 368 / 77 |
| Ocarina of Time (title) | 260 / 85 | 241 / 96 | 291 / 65 | 293 / 93 |
| Banjo-Kazooie | 183 / 81 | 177 / 71 | 220 / 94 | 214 / 93 |
| Mario Kart 64 | 272 / 130 | 264 / 133 | 314 / 153 | 297 / 144 |
| Star Fox 64 | 246 / 121 | 239 / 110 | 328 / 176 | 313 / 157 |
| F-Zero X | 220 / 128 | 202 / 127 | 253 / 147 | 229 / 130 |
| Conker's Bad Fur Day | 148 / 92 | 142 / 91 | 166 / 115 | 165 / 115 |
| Perfect Dark | 216 / 43 | 142 / 34 | 286 / 48 | 269 / 44 |
| 1080 Snowboarding | 180 / 91 | 172 / 90 | 204 / 96 | 195 / 91 |

In Joey64 on the screen, GLideN64 at 1x, before and after, frames a second and gaps in the sound per 5 seconds:

| Game | Before | After |
|---|---|---|
| GoldenEye 007 | 32, 260 gaps | 60, 0 |
| Cruis'n USA | no reading | 60, 0 |
| Yoshi's Story | 55, 65 gaps | 59-60, 0-4 |
| Super Mario 64 | 58, 20 gaps | 60, 0 |
| Ocarina of Time (title) | 38-42 | 55-60 the first time, then 60 |
| Banjo-Kazooie | 50-60 | 60, 0 |
| Mario Kart 64 | 40, 240 gaps | 60, 0 |
| Star Fox 64 | 40, 185 gaps | 60, 0 |
| F-Zero X | 57, 35 gaps | 60, 0 |
| Conker's Bad Fur Day | 52-54, 73 gaps | 60, 0 |
| Perfect Dark | 37-39, 185 gaps | 60, 0 |
| 1080 Snowboarding | 51-53, 114 gaps | 60, 0 |

Glide64 in Joey64 at 1x: 60 in all twelve (Yoshi's Story 59 in one 5 s window).

**What this does and doesn't show.** Each number is one place in a game, about ten seconds. Ocarina of Time is its title
sequence. Busier places are slower: the slowest 1 % says more about them than the average. Off-screen leaves out the
screen, the sound output and the app, so the second table is the one to trust for play.

## What was done

- The emulator and the drawing run on two CPU cores (`N64_GL_THREAD=0`: one).
- GLideN64 has a shader of its own for each mode a game draws with, in place of one that asks at every pixel
  (`G64N_FIXED=0`), compiled in the background (`N64_GL_PROGRAMS=0`) and kept between plays.
- The picture's copy in the N64's memory is on for every game, and made when the game first touches it
  (`N64_FB_ONDEMAND=0`: every time).
- A shader's source is worked out before it is compiled: constants put in, what they rule out left out, unused functions
  dropped. Through Mesa's Mali-G52 compiler on a PC the one shader for every mode takes 67 ms, the one for the modes in
  use 20 ms, and 15 ms worked out. Until one is ready its draws are left out (`G64N_ASYNC=0`: wait for it).
- Pictures are read back by a compute shader (`N64_GL_READER=0`: `glReadPixels`, which Panfrost does pixel by pixel on
  the CPU, 52 ms for 640x480). This is what a recovery state's picture and Pokémon Snap wait for.
- Frame skip (Settings › Emulation › Advanced) works with both; off unless the player turns it on.
- The emulator goes on with the next frame while this one waits for the screen (`N64_GL_AHEAD=0`: never, `1`: always).
- A picture that is already shown isn't drawn again (`G64N_SAME_PICTURE=0`).
- `PAN_MESA_DEBUG=noafbc` on Panfrost, set by `joey64-run`.

What it costs: in heavy games the buttons are read up to one refresh earlier, so the answer to a press can come that much
later. When a game reads only the rows at the edge of its picture, those can be up to three pictures old.

Glide64 is faster and less exact. Known: Star Fox 64's fog on Venom is darker, Conker has no shadow, and borders can be
a little different.

The last three points before "The emulator goes on" are newer than the tables and not yet measured on the handheld.

## Measuring

`devtools/linux/n64bench` runs the core without a window or the app:

    n64bench core.so game.n64 state=play.raw frames=600 rdp-plugin=gliden64 EnableNativeResFactor=1

`state` is the core's own state (`N64_STATE_SAVE` writes one, CLAUDE.md, Benchmarking), and any core option can be given
by its name without `mupen64plus-`. `shot=<file.ppm>@<frame>` writes that frame's picture: with the same state two builds
must give the same bytes. Build it with `clang -rdynamic -O2 n64bench.c -I../../../app/src/main/cpp -lEGL -lGLESv2 -ldl -lm -lpthread`.
Runs differ by about 3 %, so repeat a comparison and take turns. `BENCH_DIR` is where the core keeps its files.
