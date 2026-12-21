// Item 11 section 7: Linux's preview context — Mesa's surfaceless platform,
// made current with no surface (EGL_KHR_surfaceless_context), because the
// GBM platform has no pbuffer configs. The draw itself is libra.cpp's,
// shared with Android. Host-checked on Mesa llvmpipe; device check 7.
#include "libra_egl.h"
#include "host_window.h"
#include <EGL/eglext.h>

namespace LibraEgl {
void destroyEgl(Preview& p) {
    if (p.d != EGL_NO_DISPLAY) {
        eglMakeCurrent(p.d, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (p.s != EGL_NO_SURFACE) eglDestroySurface(p.d, p.s);
        if (p.c != EGL_NO_CONTEXT) eglDestroyContext(p.d, p.c);
    }
    // The display isn't terminated: the game's own GLES context may share it.
    p.d = EGL_NO_DISPLAY; p.c = EGL_NO_CONTEXT; p.s = EGL_NO_SURFACE;
}

bool makeCurrent(Preview& p, std::string& err) {
    for (int attempt = 0; attempt < 2; ++attempt) {
        if (p.c == EGL_NO_CONTEXT) {
            auto getPlatform = reinterpret_cast<PFNEGLGETPLATFORMDISPLAYEXTPROC>(
                eglGetProcAddress("eglGetPlatformDisplayEXT"));
            p.d = getPlatform ? getPlatform(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr)
                              : EGL_NO_DISPLAY;
            if (p.d == EGL_NO_DISPLAY) p.d = hostEglDisplay();
            if (p.d == EGL_NO_DISPLAY || !eglInitialize(p.d, nullptr, nullptr)) { err = "no EGL display"; return false; }
            eglBindAPI(EGL_OPENGL_ES_API);
            const EGLint cfgAttr[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
                                      EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
            const EGLint cfgAttr2[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                                       EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
            EGLConfig cfg; EGLint n = 0;
            if (!eglChooseConfig(p.d, cfgAttr, &cfg, 1, &n) || n < 1) {
                n = 0;
                eglChooseConfig(p.d, cfgAttr2, &cfg, 1, &n);
            }
            if (n < 1) { err = "no EGL config"; return false; }
            // Newest ES 3.x first, as the game context asks.
            for (EGLint minor : {2, 1, 0}) {
                const EGLint ctxAttr[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, minor, EGL_NONE};
                p.c = eglCreateContext(p.d, cfg, EGL_NO_CONTEXT, ctxAttr);
                if (p.c != EGL_NO_CONTEXT) break;
            }
            if (p.c == EGL_NO_CONTEXT) { err = "no EGL context"; destroyEgl(p); return false; }
            p.s = EGL_NO_SURFACE;
        }
        if (eglMakeCurrent(p.d, EGL_NO_SURFACE, EGL_NO_SURFACE, p.c)) return true;
        // No surfaceless-context support on this display: a 1x1 pbuffer instead.
        if (p.s == EGL_NO_SURFACE) {
            EGLConfig cfg; EGLint n = 0;
            const EGLint cfgAttr[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
                                      EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
            if (eglChooseConfig(p.d, cfgAttr, &cfg, 1, &n) && n >= 1) {
                const EGLint pbAttr[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
                p.s = eglCreatePbufferSurface(p.d, cfg, pbAttr);
            }
            if (p.s != EGL_NO_SURFACE && eglMakeCurrent(p.d, p.s, p.s, p.c)) return true;
        } else if (eglMakeCurrent(p.d, p.s, p.s, p.c)) return true;
        destroyEgl(p);
    }
    err = "can't use the EGL context";
    return false;
}
} // namespace LibraEgl
