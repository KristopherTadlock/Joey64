# GLideN64 and Glide64 on small Linux handhelds

Where the time goes with the two OpenGL ES renderers, what was done about it, and how to measure it again.
Device: RG ARC-D (RK3566: four Cortex-A55 at up to 1.8 GHz, Mali-G52 with one core), 640x480 screen, Mesa 26.3 (Panfrost).

## Results, 29 December 2026

Before the work on stutters below.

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

## Stutters, 30 December 2026

The averages above hid them: playing by hand at 2x showed long pauses in most games. GLideN64 at 2x on the handheld,
before the shader, read-back and small-picture work below, and after.

From a place in the game, speed with the limit off, and the longest frame of a first play with nothing stored:

| Place | Speed before | After | Longest frame before | After |
|---|---|---|---|---|
| Pokemon Snap, the beach | 30 % | 128 % | 1606 ms | 355 ms |
| F-Zero Climax, machine selection | 51 % | 124 % | 1189 ms | 228 ms |
| F-Zero Climax, menu | 238 % | 263 % | 663 ms | 155 ms |
| Super Smash Bros. | 284 % | 300 % | 596 ms | 120 ms |
| Pokemon Puzzle League | 328 % | 387 % | 543 ms | 157 ms |

First play from power-on, 1000 frames, how many took longer than 50 / 100 ms:

| Game | Before | After |
|---|---|---|
| Yoshi's Story | 6 / 4 | 2 / 0 |
| F-Zero X | 11 / 6 | 6 / 3 |
| Super Mario 64 | 15 / 9 | 8 / 3 |
| Cruis'n USA | 7 / 5 | 4 / 1 |

What is left there is mostly the recompiler, which the app runs on a thread of its own (`N64_DRC_THREAD=1`): with it
F-Zero X's longest frame is 144 ms, Mario 64's 109 and Yoshi's Story's 59.

In Joey64 on the screen at 2x: Pokemon Snap holds 60 (it ran at 21-38), and Yoshi's Story 59-60 (44-54) after its first
five seconds. Yoshi's slowdown wasn't its drawing but the way onto the panel (`N64_GL_DIRECT`, below).

Frame skip "When behind", tried on Yoshi's Story with the old way onto the panel put back: 53.7 -> 58.8 frames a second,
about 95 -> 8 gaps in the sound per 5 seconds, 49 of 59 pictures shown.

### GoldenEye's menus

The mission folder ran at 44-47 fps at 2x, all of it the GPU. From a state saved in that menu, in Joey64 on the screen:

| | Frames a second | A frame's work | GPU, drawing |
|---|---|---|---|
| As it was | 44 | 22.6 ms | 85 % |
| Without the overscan pass | 46 | 21.8 ms | 85 % |
| And drawn at the window's size | 60 | 16.6 ms | 64 % |

- The menu is 440x330, so 2x drew it at 880x660 for a 640x480 window. A picture wider than 320 and taller than 288 lines
  is now drawn as big as a 320 wide one at the same setting, never smaller than the game's own (`G64N_WIDE=1`: as before).
- GLideN64's overscan pass copied every picture once more, in every game, also with nothing to cut off. It is left out
  then (`G64N_OVERSCAN_PASS=1`: as before).

The same work found a crash that has nothing to do with drawing. GoldenEye runs code from cartridge pages mapped at
0x7F000000, and the recompiler write-protected them as if they were RDRAM: by where the ROM lay in memory it wrote outside
its tables. A quit save still waiting to be written moves the ROM: started again before that was done, GoldenEye crashed
before its first picture, every time, since the crash also cut the write off (11 starts of 11). With the fix, the same
start ran 2 times of 2. The recompiler is the one every device uses, but only the RG ARC-D has been tested.

### GoldenEye froze on entering a level

The picture's copy on demand did this, with both plugins. GoldenEye loads a level where its menu's picture was. The copy's
first and last rows share a memory page with other data, so they can't be watched, and were written late: over the level's
list of objects. The game's main thread died on a bad address while the emulator ran on, so the screen stayed black. Those
rows are now compared with how they were when the picture was taken, and left alone once the game has changed them.

From power on into the Dam, on a PC: froze before, plays now, with both plugins. Where the menu was, memory is the same as
with `N64_FB_ONDEMAND=0`, but for leftovers of old pictures. Ten other games draw the same pictures as before in their
first 400 frames. A frozen game's recovery state is frozen too, and Joey64 goes on from it at the next start.

On the RG ARC-D, from power on: the core before the fix froze with both plugins, the fixed one played 5000 frames into the
Dam with both, at 2x. In Joey64 on the screen, with the buttons, the level opened two times of two (GLideN64, 2x). In the
Dam at 1x with the limit off, before and after: 125 and 125 % on GLideN64, 150 and 150 % on Glide64.

What is left when a level opens, on the same handheld:

- The screen is black for 10.0 s, at full speed: the N64's own time. Overclock 2x makes it 4.6 s, and takes the Dam at 2x
  from 162 to 111 % with the limit off.
- Hitches as the level appears, the worst 252 ms in the first play and 659 ms in the second, so stored shaders don't cure
  them. In the longer ones the drawing thread is mostly in Mesa, much of it getting memory from the kernel; in others the
  emulator thread waits. Not fixed.

## What was done

- The emulator and the drawing run on two CPU cores (`N64_GL_THREAD=0`: one).
- GLideN64 has a shader of its own for each mode a game draws with, in place of one that asks at every pixel
  (`G64N_FIXED=0`), compiled in the background (`N64_GL_PROGRAMS=0`) and kept between plays.
- The picture's copy in the N64's memory is on for every game, and made when the game first touches it
  (`N64_FB_ONDEMAND=0`: every time).
- A shader's source is worked out before it is compiled: constants put in, what they rule out left out, unused functions
  dropped. Through Mesa's Mali-G52 compiler on a PC the one shader for every mode takes 67 ms, the one for the modes in
  use 20 ms, and 15 ms worked out. Until one is ready its draws are left out (`G64N_ASYNC=0`: wait for it). Settings › Video › Background shader compiling sets this (on by default, per game too).
- Pictures are read back by a compute shader (`N64_GL_READER=0`: `glReadPixels`, which Panfrost does pixel by pixel on
  the CPU, 52 ms for 640x480). This is what a recovery state's picture and Pokémon Snap wait for.
- A frame's small pictures (Pokemon Snap reads six or seven of 8x8 to see which Pokemon are hidden) are read together
  when the game first looks, not one by one with a wait for the GPU each.
- With no shader on a turned panel, or Sharp pixels alone, the picture goes to the panel in one draw, scaled and turned
  (`N64_GL_DIRECT=0`: through the picture pass, a copy and a turn, as before). Yoshi's Story at 2x: the GPU 86 -> 60 % busy.
- Frame skip (Settings › Emulation › Advanced) works with both; off unless the player turns it on.
- The emulator goes on with the next frame while this one waits for the screen (`N64_GL_AHEAD=0`: never, `1`: always).
- A picture that is already shown isn't drawn again (`G64N_SAME_PICTURE=0`).
- `PAN_MESA_DEBUG=noafbc` on Panfrost, set by `joey64-run`.

What it costs: in heavy games the buttons are read up to one refresh earlier, so the answer to a press can come that much
later. When a game reads only the rows at the edge of its picture, those can be up to three pictures old.

Glide64 is faster and less exact. Known: Star Fox 64's fog on Venom is darker, Conker has no shadow, and borders can be
a little different.

## parallel-RDP beside them

parallel-RDP draws the N64's picture exactly, by computing it on the GPU. On this GPU that is the limit, and nothing else:
the GPU is full and the CPU waits. At 1x in Joey64 with the limit off, on Mesa's Vulkan driver (PanVK 26.3.3, which calls
itself unfinished for this GPU), in % of full speed:

| Game | parallel-RDP | GLideN64 | Share |
|---|---|---|---|
| Super Mario 64 | 85 | 357 | 24 % |
| Ocarina of Time (title) | 59-66 | 260 | 24 % |
| GoldenEye 007 | 45 | 149 | 30 % |
| Perfect Dark | 40 | 216 | 19 % |
| Yoshi's Story | 28-32 | 274 | 11 % |

At 2x Super Mario 64 falls to 25 %. The GLideN64 numbers are the off-screen ones above. The first start of a game also
waits up to a minute while its shaders are made.

The core's switches change little: 32-bit in place of 8- and 16-bit arithmetic -2 %, no subgroup operations +1 %; the one
shader for every mode didn't show a picture in time. The driver has no GPU timers, so which pass costs most isn't known.
For comparison, the RG353P (the same chip, Arm's own driver, Android) runs another place in Perfect Dark at about twice this speed
(`GpuRules`), which is still well under half of GLideN64.

## Measuring

`devtools/linux/n64bench` runs the core without a window or the app:

    n64bench core.so game.n64 state=play.raw frames=600 rdp-plugin=gliden64 EnableNativeResFactor=1

`state` is the core's own state (`N64_STATE_SAVE` writes one, CLAUDE.md, Benchmarking), and any core option can be given
by its name without `mupen64plus-`. `shot=<file.ppm>@<frame>` writes that frame's picture: with the same state two builds
must give the same bytes. Build it with `clang -rdynamic -O2 n64bench.c -I../../../app/src/main/cpp -lEGL -lGLESv2 -ldl -lm -lpthread`.
Runs differ by about 3 %, so repeat a comparison and take turns. `BENCH_DIR` is where the core keeps its files.
