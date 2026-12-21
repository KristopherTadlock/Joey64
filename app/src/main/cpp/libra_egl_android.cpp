// Item 11 section 7: Android's preview context — the default display and a
// 1x1 pbuffer to make it current, exactly as libra.cpp did before the split.
#include "libra_egl.h"
#include "host_window.h"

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
            p.d = hostEglDisplay();
            if (p.d == EGL_NO_DISPLAY || !eglInitialize(p.d, nullptr, nullptr)) { err = "no EGL display"; return false; }
            const EGLint cfgAttr[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
                                      EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
            EGLConfig cfg; EGLint n = 0;
            if (!eglChooseConfig(p.d, cfgAttr, &cfg, 1, &n) || n < 1) { err = "no EGL config"; return false; }
            const EGLint ctxAttr[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
            p.c = eglCreateContext(p.d, cfg, EGL_NO_CONTEXT, ctxAttr);
            const EGLint pbAttr[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
            p.s = eglCreatePbufferSurface(p.d, cfg, pbAttr);
            if (p.c == EGL_NO_CONTEXT || p.s == EGL_NO_SURFACE) { err = "no EGL context"; destroyEgl(p); return false; }
        }
        if (eglMakeCurrent(p.d, p.s, p.s, p.c)) return true;
        // The display was terminated under it (a GLES game ended): start again.
        destroyEgl(p);
    }
    err = "can't use the EGL context";
    return false;
}
} // namespace LibraEgl
