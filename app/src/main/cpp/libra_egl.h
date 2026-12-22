#pragma once
// Item 11 section 7: the preview context's one per-platform function.
// Settings' previews draw into their own FBO (libra.cpp); only making the
// offscreen context current differs: Android keeps the default display and
// a 1x1 pbuffer (libra_egl_android.cpp), Linux makes a surfaceless Mesa
// context current with no surface (libra_egl_linux.cpp, because Mesa's GBM
// platform has no pbuffer configs). CMake picks the file.
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <cstdint>
#include <string>
#include <utility>
#include <vector>

#define LIBRA_RUNTIME_VULKAN
#define LIBRA_RUNTIME_OPENGL
#include "third_party/librashader/include/librashader.h"

namespace LibraEgl {
struct Preview {
    EGLDisplay d = EGL_NO_DISPLAY;
    EGLContext c = EGL_NO_CONTEXT;
    EGLSurface s = EGL_NO_SURFACE; // Android's pbuffer; EGL_NO_SURFACE on Linux
    libra_gl_filter_chain_t chain = nullptr;
    std::string path;
    std::vector<std::pair<std::string, float>> applied;
    GLuint inTex = 0, outTex = 0, outFbo = 0;
    int inW = 0, inH = 0, outW = 0, outH = 0;
    size_t frames = 0;
};

/** Make [p]'s context current, creating it first if needed. False with [err] set. */
bool makeCurrent(Preview& p, std::string& err);
/**
 * Release the EGL objects (not the GL ones: libra.cpp frees those while the
 * context is current, or forgets them when it can't be made current).
 * The display isn't terminated: the game's own GLES context may share it.
 */
void destroyEgl(Preview& p);
} // namespace LibraEgl
