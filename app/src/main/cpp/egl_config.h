#pragma once
// One EGL attribute and ES-version table (design 03 section 3), read by egl_context.cpp
// (Android, and the Linux offscreen window) and by the SDL game window
// (sdl_window_linux.cpp), so the two context paths cannot drift. Android's attribute list
// and order are unchanged: RGBA8, depth 24, stencil 8, ES 3.2 then 3.1 then 3.0 (drivers
// may hide extensions GLideN64 needs from a plain "3" context).

namespace EglConfig {
inline constexpr int kRedBits = 8, kGreenBits = 8, kBlueBits = 8, kAlphaBits = 8;
inline constexpr int kDepthBits = 24, kStencilBits = 8;
inline constexpr int kEsMajor = 3;
inline constexpr int kEsMinors[] = {2, 1, 0}; // newest first
} // namespace EglConfig
