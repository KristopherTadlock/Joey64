#include "joeylog.h"
#include "egl_context.h"
#if !defined(__ANDROID__)
#include <EGL/eglext.h>
#include <GLES3/gl31.h>
#endif
#include "display_opts.h"
#include "egl_config.h"
#include "panel_rotation.h"
#include "ui_layer.h"
#include "post_consts.h"
#include "shaders/post_gl.h"
#include "shaders/look_gl.h"
#include <initializer_list>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#define LOGE(...) joeyLog(ANDROID_LOG_ERROR, "joey64host", __VA_ARGS__)
#define LOGI(...) joeyLog(ANDROID_LOG_INFO, "joey64host", __VA_ARGS__)

bool EglContext::init(HostWindow* win) {
#if !defined(__ANDROID__)
    // SDL's KMSDRM window owns the EGL display, GBM surface and page flips (design 03
    // section 3): creating our own would mean doing SDL's flipping too. The context is
    // made current here and on the emulation thread from then on; the shell thread
    // never touches GL in game mode.
    if (win && hostWindowOps(win) && hostWindowOps(win)->eglInit) {
        win_ = win;
        rotation_ = PanelRotation::normalize(hostWindowRotation(win));
        sdlContext_ = true;
        if (!hostWindowOps(win)->eglInit(hostWindowUser(win))) {
            LOGE("egl: SDL context creation failed");
            sdlContext_ = false;
            win_ = nullptr;
            return false;
        }
        auto glStr = [](GLenum e) { const char* s = (const char*)glGetString(e); return std::string(s ? s : ""); };
        const std::string renderer = glStr(GL_RENDERER), version = glStr(GL_VERSION);
        LOGI("egl: GL renderer %s, version %s (SDL window, rotation %d)",
             renderer.c_str(), version.c_str(), rotation_);
        std::lock_guard<std::mutex> lock(glInfoLock());
        glInfoText() = renderer + "|" + version;
        return true;
    }
#endif
    display_ = hostEglDisplay();
    if (!eglInitialize(display_, nullptr, nullptr)) { LOGE("eglInitialize failed"); return false; }

    // Window+pbuffer where the platform offers it (Android, GBM); pbuffer-only as the fallback
    // (Mesa's surfaceless platform, the headless test's, has no window configs at all).
    EGLint n = 0;
    for (EGLint surf : {EGL_WINDOW_BIT | EGL_PBUFFER_BIT, EGL_PBUFFER_BIT}) {
        const EGLint attrs[] = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL_SURFACE_TYPE, surf,
            EGL_RED_SIZE, EglConfig::kRedBits, EGL_GREEN_SIZE, EglConfig::kGreenBits,
            EGL_BLUE_SIZE, EglConfig::kBlueBits,
            EGL_DEPTH_SIZE, EglConfig::kDepthBits, EGL_STENCIL_SIZE, EglConfig::kStencilBits,
            EGL_NONE };
        if (eglChooseConfig(display_, attrs, &config_, 1, &n) && n > 0) break;
        n = 0;
    }
    if (n == 0) { LOGE("no EGL config"); return false; }

    // Ask for the newest ES 3.x: drivers may hide extensions (framebuffer fetch, dual source
    // blending) from a plain "3" context, and GLideN64 needs them for N64 coverage emulation.
    for (EGLint minor : EglConfig::kEsMinors) {
        const EGLint ctxAttrs[] = { EGL_CONTEXT_MAJOR_VERSION, EglConfig::kEsMajor,
                                    EGL_CONTEXT_MINOR_VERSION, minor, EGL_NONE };
        context_ = eglCreateContext(display_, config_, EGL_NO_CONTEXT, ctxAttrs);
        if (context_ != EGL_NO_CONTEXT) break;
    }
    if (context_ == EGL_NO_CONTEXT) { LOGE("eglCreateContext failed"); return false; }

    // Small pbuffer so the context can be current before a window exists.
    const EGLint pb[] = { EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE };
    pbuffer_ = eglCreatePbufferSurface(display_, config_, pb);
    if (!makeCurrent()) return false;
    // The GL chip's name, for the reports of devices without a Vulkan GPU (no SoC name before Android 12).
    auto glStr = [](GLenum e) { const char* s = (const char*)glGetString(e); return std::string(s ? s : ""); };
    const std::string renderer = glStr(GL_RENDERER), version = glStr(GL_VERSION);
    LOGI("egl: GL renderer %s, version %s", renderer.c_str(), version.c_str());
    std::lock_guard<std::mutex> lock(glInfoLock());
    glInfoText() = renderer + "|" + version;
    return true;
}

std::mutex& EglContext::glInfoLock() { static std::mutex m; return m; }
std::string& EglContext::glInfoText() { static std::string s; return s; }

std::string EglContext::glInfo() {
    std::lock_guard<std::mutex> lock(glInfoLock());
    return glInfoText();
}

std::string EglContext::probeGl() {
#if defined(__ANDROID__)
    return ""; // item 11 section 2: probeGl exists on Linux only; Android never calls it
#else
    // A throwaway surfaceless context (Mesa's surfaceless platform): no window,
    // no surface. ES 3.2, then 3.1, then 3.0, as init() asks. The caller's
    // current context (if any) is put back afterwards.
    EGLDisplay prevD = eglGetCurrentDisplay();
    EGLContext prevC = eglGetCurrentContext();
    EGLSurface prevDraw = eglGetCurrentSurface(EGL_DRAW);
    EGLSurface prevRead = eglGetCurrentSurface(EGL_READ);
    auto getPlatform = reinterpret_cast<PFNEGLGETPLATFORMDISPLAYEXTPROC>(
        eglGetProcAddress("eglGetPlatformDisplayEXT"));
    EGLDisplay d = getPlatform ? getPlatform(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr)
                               : EGL_NO_DISPLAY;
    if (d == EGL_NO_DISPLAY) d = hostEglDisplay();
    std::string out;
    if (d != EGL_NO_DISPLAY && eglInitialize(d, nullptr, nullptr)) {
        eglBindAPI(EGL_OPENGL_ES_API);
        EGLConfig cfg = nullptr; EGLint n = 0;
        const EGLint cfgAttr[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                                  EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
                                  EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
                                  EGL_NONE};
        // Surfaceless configs may carry no surface type at all.
        const EGLint cfgAttr2[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                                   EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
                                   EGL_NONE};
        if (!eglChooseConfig(d, cfgAttr, &cfg, 1, &n) || n < 1) {
            n = 0;
            eglChooseConfig(d, cfgAttr2, &cfg, 1, &n);
        }
        EGLContext c = EGL_NO_CONTEXT;
        if (n >= 1) for (EGLint minor : EglConfig::kEsMinors) {
            const EGLint ctxAttr[] = {EGL_CONTEXT_MAJOR_VERSION, EglConfig::kEsMajor,
                                      EGL_CONTEXT_MINOR_VERSION, minor, EGL_NONE};
            c = eglCreateContext(d, cfg, EGL_NO_CONTEXT, ctxAttr);
            if (c != EGL_NO_CONTEXT) break;
        }
        if (c != EGL_NO_CONTEXT) {
            EGLSurface pb = EGL_NO_SURFACE;
            bool current = eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, c);
            if (!current) { // no EGL_KHR_surfaceless_context: a 1x1 pbuffer, as previews do
                const EGLint pbAttr[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
                pb = eglCreatePbufferSurface(d, cfg, pbAttr);
                current = pb != EGL_NO_SURFACE && eglMakeCurrent(d, pb, pb, c);
            }
            if (current) {
                auto glStr = [](GLenum e) { const char* t = (const char*)glGetString(e); return std::string(t ? t : ""); };
                std::string exts;
                GLint count = 0;
                glGetIntegerv(GL_NUM_EXTENSIONS, &count);
                for (GLint i = 0; i < count; ++i) {
                    const char* e = (const char*)glGetStringi(GL_EXTENSIONS, (GLuint)i);
                    if (e && *e) { if (!exts.empty()) exts += ' '; exts += e; }
                }
                if (exts.empty()) exts = glStr(GL_EXTENSIONS);
                out = glStr(GL_RENDERER) + "|" + glStr(GL_VERSION) + "|" + exts;
                LOGI("egl: probeGl %s", out.substr(0, out.find('|', out.find('|') + 1)).c_str());
            }
            eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            if (pb != EGL_NO_SURFACE) eglDestroySurface(d, pb);
            eglDestroyContext(d, c);
        }
        // The display isn't terminated: the game's own context may share it.
    }
    if (prevD != EGL_NO_DISPLAY && prevC != EGL_NO_CONTEXT)
        eglMakeCurrent(prevD, prevDraw, prevRead, prevC);
    return out;
#endif
}

bool EglContext::attachWindow(HostWindow* win) {
#if !defined(__ANDROID__)
    if (sdlContext_) {
        // SDL owns the surface: attach is make-current on this (emulation) thread,
        // detach is make-none. The context itself lives until the shell closes the
        // window, after the host has detached (teardown order, design section 2).
        if (win_ && hostWindowOps(win_) && hostWindowOps(win_)->eglDetach)
            hostWindowOps(win_)->eglDetach(hostWindowUser(win_));
        win_ = win;
        window_ = EGL_NO_SURFACE;
        if (!win) return true;
        rotation_ = PanelRotation::normalize(hostWindowRotation(win));
        const HostWindowOps* ops = hostWindowOps(win);
        if (!ops || !ops->eglMakeCurrent || !ops->eglMakeCurrent(hostWindowUser(win))) {
            LOGE("egl: SDL makeCurrent failed");
            return false;
        }
        window_ = (EGLSurface)(uintptr_t)1; // sentinel: hasWindow(), never passed to EGL
        if (ops->eglSetSwapInterval) ops->eglSetSwapInterval(hostWindowUser(win), swapInterval_);
        LOGE("egl: SDL window surface %dx%d rotation %d", hostWindowWidth(win),
             hostWindowHeight(win), rotation_);
        return true;
    }
#endif
    if (window_ != EGL_NO_SURFACE) {
        eglMakeCurrent(display_, pbuffer_, pbuffer_, context_);
        eglDestroySurface(display_, window_);
        window_ = EGL_NO_SURFACE;
    }
    win_ = win;
    rotation_ = PanelRotation::normalize(hostWindowRotation(win));
    if (win) {
#if defined(__ANDROID__)
        window_ = eglCreateWindowSurface(display_, config_, win, nullptr);
#else
        const HostWindowOps* ops = hostWindowOps(win);
        window_ = ops && ops->eglSurface ? ops->eglSurface(hostWindowUser(win), display_, config_) : EGL_NO_SURFACE;
#endif
        if (window_ == EGL_NO_SURFACE) { LOGE("window surface failed: 0x%x", eglGetError()); return false; }
        LOGE("egl: window surface %dx%d", hostWindowWidth(win), hostWindowHeight(win));
    }
    if (!makeCurrent()) { LOGE("egl: makeCurrent failed: 0x%x", eglGetError()); return false; }
    if (win) eglSwapInterval(display_, swapInterval_); // vsync; M4 replaces with Swappy
    return true;
}

void EglContext::setSwapInterval(int interval) {
    swapInterval_ = interval;
    if (window_ == EGL_NO_SURFACE) return;
#if !defined(__ANDROID__)
    if (sdlContext_) {
        const HostWindowOps* ops = win_ ? hostWindowOps(win_) : nullptr;
        if (ops && ops->eglSetSwapInterval) ops->eglSetSwapInterval(hostWindowUser(win_), interval);
        return;
    }
#endif
    eglSwapInterval(display_, interval);
}

bool EglContext::swap() {
#if !defined(__ANDROID__)
    if (sdlContext_) {
        const HostWindowOps* ops = win_ ? hostWindowOps(win_) : nullptr;
        return ops && ops->eglSwap && ops->eglSwap(hostWindowUser(win_));
    }
#endif
    return eglSwapBuffers(display_, window_) == EGL_TRUE;
}

bool EglContext::makeCurrent() {
#if !defined(__ANDROID__)
    if (sdlContext_) {
        const HostWindowOps* ops = win_ ? hostWindowOps(win_) : nullptr;
        return ops && ops->eglMakeCurrent && ops->eglMakeCurrent(hostWindowUser(win_));
    }
#endif
    EGLSurface s = window_ != EGL_NO_SURFACE ? window_ : pbuffer_;
    return eglMakeCurrent(display_, s, s, context_) == EGL_TRUE;
}

void EglContext::ensureFbo(int w, int h) {
    if (fbo_ && w == fboW_ && h == fboH_) return;
    if (fbo_) { glDeleteFramebuffers(1, &fbo_); glDeleteTextures(1, &color_); glDeleteRenderbuffers(1, &depth_); }
    glGenTextures(1, &color_);
    glBindTexture(GL_TEXTURE_2D, color_);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, w, h);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE); // else an edge blends with the opposite one
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

    glGenRenderbuffers(1, &depth_);
    glBindRenderbuffer(GL_RENDERBUFFER, depth_);
    glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, w, h);

    glGenFramebuffers(1, &fbo_);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo_);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, color_, 0);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, depth_);
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) LOGE("FBO incomplete");
    fboW_ = w; fboH_ = h;
}

void EglContext::present(int srcW, int srcH, bool bottomLeftOrigin) {
    static int noWindow = 0, swapFails = 0;
    if (window_ == EGL_NO_SURFACE) { if (noWindow++ % 600 == 0) LOGE("egl: present with no window (%d)", noWindow); return; }
    EGLint panelW = 0, panelH = 0;
    if (sdlContext_) {
        panelW = hostWindowWidth(win_);
        panelH = hostWindowHeight(win_);
    } else {
        eglQuerySurface(display_, window_, EGL_WIDTH, &panelW);
        eglQuerySurface(display_, window_, EGL_HEIGHT, &panelH);
    }
    if (panelW <= 0 || panelH <= 0) return;
    // Logical geometry for every pass below; a rotated panel gets the turn FBO as the
    // final target and one rotated quad at the end (design section 6). No rotation:
    // finalTarget_ is framebuffer 0 and nothing extra runs.
    const int winW = PanelRotation::logicalWidth(panelW, panelH, rotation_);
    const int winH = PanelRotation::logicalHeight(panelW, panelH, rotation_);
    // Only Sharp pixels, or nothing at all on a turned panel: straight to the window (drawDirect).
    const Display::Opts& o = Display::opts();
    const bool sharp = o.has(1);
    const bool direct = (sharp || rotation_ != 0) && !o.postOn() && !o.lookOn(true) && !libra_.ready() && ensureDirect(sharp);
    finalTarget_ = 0;
    if (!direct && rotation_ != 0 && ensureTurn(winW, winH)) finalTarget_ = turnFbo_;

    // Crop edges (Settings › Video): the kept part becomes the picture for everything below, the core's own
    // framebuffer swapped back in when this returns. Paused, showAgain draws it again with a new amount at once.
    // The game's own border goes the same way (Display::cutOf).
    Display::Cut c;
    int keptW = 0, keptH = 0;
    bool crop = fbo_ && srcW <= fboW_ && srcH <= fboH_ && Display::cutOf(srcW, srcH, c, nullptr, winW, winH) &&
                ensureCrop(keptW = srcW - c.l - c.r, keptH = srcH - c.t - c.b);
    double shape = crop ? Display::cutShape(srcW, srcH, c) : 1.0;
    if (crop) {
        // GL rows go up: a picture whose first row is at the top has its top at the high end.
        int y0 = bottomLeftOrigin ? c.b : c.t;
        glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo_);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, cropFbo_);
        glBlitFramebuffer(c.l, y0, c.l + keptW, y0 + keptH, 0, 0, keptW, keptH, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        srcW = keptW; srcH = keptH;
        swapCrop();
    }
    struct Back { EglContext* e; bool on; ~Back() { if (on) e->swapCrop(); } } back{this, crop};

    // Settings › Video: the shape and integer scaling (display_opts.h), as the Vulkan path.
    int x, y, dstW, dstH;
    Display::fit(winW, winH, srcW, srcH, x, y, dstW, dstH, shape);

    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, finalTarget_);
    glViewport(0, 0, winW, winH);
    glClearColor(0, 0, 0, 1);
    glClear(GL_COLOR_BUFFER_BIT);
    if (direct) {
        if (dstW > 0 && dstH > 0) drawDirect(sharp, srcW, srcH, bottomLeftOrigin, winW, winH, x, y, dstW, dstH);
        drawUi(panelW, panelH, rotation_);
        // Nobody reads the window's depth again: the GPU needn't write it out.
        static const GLenum rest[] = {GL_DEPTH, GL_STENCIL};
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
        glInvalidateFramebuffer(GL_DRAW_FRAMEBUFFER, 2, rest);
        if (!swap() && swapFails++ % 600 == 0)
            LOGE("egl: swap failed: 0x%x (%d times)", eglGetError(), swapFails);
        return;
    }
    glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo_);
    // Colour or sharpening changed: draw through the shaders (the core's GL state is its own again
    // at its next frame, glsm rebinds it); else the plain blit.
    if (drawLibra(srcW, srcH, bottomLeftOrigin, winW, winH, x, y, dstW, dstH)) {
        drawUi(winW, winH);
        if (finalTarget_) drawTurn(panelW, panelH);
        if (!swap() && swapFails++ % 600 == 0)
            LOGE("egl: swap failed: 0x%x (%d times)", eglGetError(), swapFails);
        return;
    }
    bool post = o.postOn() && dstW > 0 && dstH > 0 && ensurePost() && (o.sharpen != 2 || ensureMid(dstW, dstH));
    // Shader, sides, overlay or colour-blind help: the Picture pass draws the whole window; colour and
    // sharpening then draw the picture into pic (GL rows, so rows go up) for it.
    // Sharp pixels with colour only: the colour pass keeps the picture's own size, so the Picture pass can
    // still draw sharp pixels from it (CAS and FSR scale it, so they draw at the shown size).
    bool keepSize = o.has(1) && o.sharpen == 0;
    int picW = keepSize ? srcW : dstW, picH = keepSize ? srcH : dstH;
    bool look = o.lookOn() && dstW > 0 && dstH > 0 && ensureLook() && ensureLookTargets(winW, winH) &&
                (!post || ensurePic(picW, picH));
    if (post) {
        GLuint target = look ? picFbo_ : finalTarget_;
        int px = look ? 0 : x, py = look ? 0 : y;
        int pw = look ? picW : dstW, ph = look ? picH : dstH;
        uint32_t c[16] = {};
        float colour[4], extra[4] = {(float)srcW, (float)srcH, 0.0f, 0.0f};
        extra[3] = Post::colour(colour);
        bool flip = !bottomLeftOrigin;
        if (o.sharpen == 2) { // FSR: EASU into mid (the picture's own rows), then RCAS to the window
            Post::easu(c, (float)srcW, (float)srcH, (float)fboW_, (float)fboH_, (float)dstW, (float)dstH);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, midFbo_);
            drawPost(2, color_, 0, 0, dstW, dstH, false, c, colour, extra);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, target);
            memset(c, 0, sizeof(c));
            Post::rcas(c);
            drawPost(3, midTex_, px, py, dstW, dstH, flip, c, colour, extra);
        } else {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, target);
            if (o.sharpen == 1) Post::cas(c, (float)srcW, (float)srcH, (float)dstW, (float)dstH);
            drawPost(o.sharpen == 1 ? 1 : 0, color_, px, py, pw, ph, flip, c, colour, extra);
        }
        if (look) {
            const float uv[4] = {1.0f, 1.0f, 1.0f, 0.0f};
            drawLook(picTex_, uv, picW, picH, srcH, winW, winH, x, y, dstW, dstH);
        }
    } else if (look) {
        const float uv[4] = {(float)srcW / (float)fboW_, (float)srcH / (float)fboH_, bottomLeftOrigin ? 1.0f : 0.0f, 0.0f};
        drawLook(color_, uv, srcW, srcH, srcH, winW, winH, x, y, dstW, dstH);
    } else if (bottomLeftOrigin) {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, finalTarget_);
        glBlitFramebuffer(0, 0, srcW, srcH, x, y, x + dstW, y + dstH, GL_COLOR_BUFFER_BIT, GL_LINEAR);
    } else {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, finalTarget_);
        glBlitFramebuffer(0, srcH, srcW, 0, x, y, x + dstW, y + dstH, GL_COLOR_BUFFER_BIT, GL_LINEAR);
    }
    // The UI layer over everything, unfiltered, then rotation, then present
    // (design sections 4 and 6). Inert on Android: never configured there.
    drawUi(winW, winH);
    if (finalTarget_) drawTurn(panelW, panelH);
    if (!swap() && swapFails++ % 600 == 0)
        LOGE("egl: swap failed: 0x%x (%d times)", eglGetError(), swapFails);
}

// ---- Settings › Video's colour and sharpening ------------------------------

namespace {
GLuint compile(GLenum type, const char* src) {
    GLuint s = glCreateShader(type);
    glShaderSource(s, 1, &src, nullptr);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[1024] = {};
        glGetShaderInfoLog(s, sizeof(log), nullptr, log);
        LOGE("egl: present pass shader failed: %s", log);
        glDeleteShader(s);
        return 0;
    }
    return s;
}
} // namespace

bool EglContext::ensurePost() {
    if (post_[0].prog) return true;
    if (postFailed_) return false;
    postFailed_ = true; // until all four are made
    // A triangle over the viewport, from the vertex index alone.
    static const char* vs = "#version 310 es\n"
        "void main() { vec2 p = vec2(float((gl_VertexID & 1) << 2), float((gl_VertexID & 2) << 1)) - 1.0;"
        " gl_Position = vec4(p, 0.0, 1.0); }\n";
    const char* fs[4] = {k_post_gl0_frag, k_post_gl1_frag, k_post_gl2_frag, k_post_gl3_frag};
    GLuint v = compile(GL_VERTEX_SHADER, vs);
    if (!v) return false;
    for (int i = 0; i < 4; ++i) {
        GLuint f = compile(GL_FRAGMENT_SHADER, fs[i]);
        if (!f) { glDeleteShader(v); destroyPost(); return false; }
        GLuint p = glCreateProgram();
        glAttachShader(p, v); glAttachShader(p, f);
        glLinkProgram(p);
        glDeleteShader(f);
        GLint ok = 0;
        glGetProgramiv(p, GL_LINK_STATUS, &ok);
        if (!ok) {
            char log[1024] = {};
            glGetProgramInfoLog(p, sizeof(log), nullptr, log);
            LOGE("egl: present pass %d link failed: %s", i, log);
            glDeleteProgram(p); glDeleteShader(v); destroyPost();
            return false;
        }
        PostProg& pp = post_[i];
        pp.prog = p;
        for (int k = 0; k < 4; ++k) { char n[3] = {'c', (char)('0' + k), 0}; pp.c[k] = glGetUniformLocation(p, n); }
        pp.colour = glGetUniformLocation(p, "colour");
        pp.extra = glGetUniformLocation(p, "extra");
        pp.place = glGetUniformLocation(p, "place");
        pp.flip = glGetUniformLocation(p, "flipRows");
        pp.src = glGetUniformLocation(p, "imgSrc");
    }
    glDeleteShader(v);
    if (!postVao_) glGenVertexArrays(1, &postVao_); // the Picture pass may have made it
    postFailed_ = false;
    LOGE("egl: colour/sharpening present pass ready");
    return true;
}

bool EglContext::ensureMid(int w, int h) {
    if (midFbo_ && w == midW_ && h == midH_) return true;
    if (midFbo_) { glDeleteFramebuffers(1, &midFbo_); glDeleteTextures(1, &midTex_); midFbo_ = midTex_ = 0; }
    glGenTextures(1, &midTex_);
    glBindTexture(GL_TEXTURE_2D, midTex_);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, w, h);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glGenFramebuffers(1, &midFbo_);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, midFbo_);
    glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, midTex_, 0);
    bool ok = glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
    if (!ok) { LOGE("egl: present pass FBO incomplete"); return false; }
    midW_ = w; midH_ = h;
    return true;
}

void EglContext::drawPost(int pass, GLuint tex, int x, int y, int w, int h, bool flip, const uint32_t* c,
                          const float* colour, const float* extra) {
    const PostProg& pp = post_[pass];
    glDisable(GL_BLEND); glDisable(GL_DEPTH_TEST); glDisable(GL_STENCIL_TEST); glDisable(GL_SCISSOR_TEST);
    glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glViewport(x, y, w, h);
    glUseProgram(pp.prog);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, tex);
    glBindSampler(0, 0);
    glUniform1i(pp.src, 0);
    for (int k = 0; k < 4; ++k) if (pp.c[k] >= 0) glUniform4uiv(pp.c[k], 1, c + 4 * k);
    glUniform4fv(pp.colour, 1, colour);
    glUniform4fv(pp.extra, 1, extra);
    glUniform4i(pp.place, x, y, w, h);
    glUniform1i(pp.flip, flip ? 1 : 0);
    glBindVertexArray(postVao_);
    glDrawArrays(GL_TRIANGLES, 0, 3);
    glBindVertexArray(0);
    glUseProgram(0);
}

void EglContext::destroyPost() {
    for (auto& pp : post_) { if (pp.prog) glDeleteProgram(pp.prog); pp.prog = 0; }
    if (postVao_) glDeleteVertexArrays(1, &postVao_);
    if (midFbo_) glDeleteFramebuffers(1, &midFbo_);
    if (midTex_) glDeleteTextures(1, &midTex_);
    postVao_ = midFbo_ = midTex_ = 0; midW_ = midH_ = 0;
}

// ---- Settings › Video's Picture rows (shader, sides, overlay) --------------

bool EglContext::ensureLook() {
    if (look_.prog) return true;
    if (lookFailed_) return false;
    lookFailed_ = true;
    static const char* vs = "#version 310 es\n"
        "void main() { vec2 p = vec2(float((gl_VertexID & 1) << 2), float((gl_VertexID & 2) << 1)) - 1.0;"
        " gl_Position = vec4(p, 0.0, 1.0); }\n";
    GLuint v = compile(GL_VERTEX_SHADER, vs);
    if (!v) return false;
    GLuint f = compile(GL_FRAGMENT_SHADER, k_look_gl_frag);
    if (!f) { glDeleteShader(v); return false; }
    GLuint p = glCreateProgram();
    glAttachShader(p, v); glAttachShader(p, f);
    glLinkProgram(p);
    glDeleteShader(v); glDeleteShader(f);
    GLint ok = 0;
    glGetProgramiv(p, GL_LINK_STATUS, &ok);
    if (!ok) {
        char log[1024] = {};
        glGetProgramInfoLog(p, sizeof(log), nullptr, log);
        LOGE("egl: picture pass link failed: %s", log);
        glDeleteProgram(p);
        return false;
    }
    look_.prog = p;
    look_.rect = glGetUniformLocation(p, "rect");
    look_.src = glGetUniformLocation(p, "src");
    look_.misc = glGetUniformLocation(p, "misc");
    look_.ids = glGetUniformLocation(p, "ids");
    look_.pa = glGetUniformLocation(p, "pa");
    look_.pb = glGetUniformLocation(p, "pb");
    look_.mode = glGetUniformLocation(p, "mode");
    look_.picUv = glGetUniformLocation(p, "picUv");
    look_.pic = glGetUniformLocation(p, "imgPicture");
    look_.sides = glGetUniformLocation(p, "imgSides");
    look_.overlay = glGetUniformLocation(p, "imgOverlay");
    look_.prev = glGetUniformLocation(p, "imgPrevious");
    if (!postVao_) glGenVertexArrays(1, &postVao_);
    // A 1x1 clear texture for a missing sides or overlay image.
    const uint8_t none[4] = {0, 0, 0, 0};
    glGenTextures(1, &dummyTex_);
    glBindTexture(GL_TEXTURE_2D, dummyTex_);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, 1, 1);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, none);
    lookFailed_ = false;
    LOGI("egl: picture pass (shader, sides, overlay) ready");
    return true;
}

namespace {
// A w x h RGBA8 texture with an FBO on it, cleared to black; filter for sampling.
bool makeTarget(GLuint& tex, GLuint& fbo, int w, int h, GLint filter) {
    glGenTextures(1, &tex);
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, w, h);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
    bool ok = glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
    if (ok) {
        glDisable(GL_SCISSOR_TEST);
        glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
        glClearColor(0, 0, 0, 1);
        glClear(GL_COLOR_BUFFER_BIT);
    }
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
    return ok;
}
void freeTarget(GLuint& tex, GLuint& fbo) {
    if (fbo) glDeleteFramebuffers(1, &fbo);
    if (tex) glDeleteTextures(1, &tex);
    tex = fbo = 0;
}
} // namespace

bool EglContext::ensureLookTargets(int w, int h) {
    if (lookFbo_[0] && w == lookW_ && h == lookH_) return true;
    for (int i = 0; i < 2; ++i) freeTarget(lookTex_[i], lookFbo_[i]);
    lookW_ = lookH_ = 0;
    if (!makeTarget(lookTex_[0], lookFbo_[0], w, h, GL_NEAREST) || !makeTarget(lookTex_[1], lookFbo_[1], w, h, GL_NEAREST)) {
        LOGE("egl: picture pass FBO %dx%d incomplete", w, h);
        for (int i = 0; i < 2; ++i) freeTarget(lookTex_[i], lookFbo_[i]);
        return false;
    }
    lookW_ = w; lookH_ = h;
    LOGE("egl: picture pass %dx%d", w, h);
    return true;
}

bool EglContext::ensurePic(int w, int h) {
    if (picFbo_ && w == picW_ && h == picH_) return true;
    freeTarget(picTex_, picFbo_);
    picW_ = picH_ = 0;
    if (!makeTarget(picTex_, picFbo_, w, h, GL_LINEAR)) { freeTarget(picTex_, picFbo_); return false; }
    picW_ = w; picH_ = h;
    return true;
}

bool EglContext::ensureCrop(int w, int h) {
    if (cropFbo_ && w == cropW_ && h == cropH_) return true;
    freeTarget(cropTex_, cropFbo_);
    cropW_ = cropH_ = 0;
    if (!makeTarget(cropTex_, cropFbo_, w, h, GL_LINEAR)) { freeTarget(cropTex_, cropFbo_); return false; }
    cropW_ = w; cropH_ = h;
    return true;
}

void EglContext::swapCrop() {
    std::swap(fbo_, cropFbo_); std::swap(color_, cropTex_);
    std::swap(fboW_, cropW_); std::swap(fboH_, cropH_);
}

// A new sides or overlay image from the UI thread (display_opts.h), uploaded once.
void EglContext::uploadLookImage(GLuint& tex, uint32_t& seen, bool sides) {
    Display::Image& src = sides ? Display::sidesImage() : Display::overlayImage();
    uint32_t gen = src.gen;
    if (gen == seen) return;
    seen = gen;
    std::vector<uint8_t> px;
    int w, h;
    { std::lock_guard<std::mutex> l(src.m); px = src.rgba; w = src.w; h = src.h; }
    if (tex) { glDeleteTextures(1, &tex); tex = 0; }
    if (px.empty() || w <= 0 || h <= 0) return;
    glGenTextures(1, &tex);
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, w, h);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, px.data());
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    LOGE("egl: picture pass image %dx%d", w, h);
}

void EglContext::drawLook(GLuint picTex, const float* picUv, int imgW, int imgH, int coreH, int winW, int winH,
                          int x, int y, int w, int h) {
    uploadLookImage(sidesTex_, sidesSeen_, true);
    uploadLookImage(overlayTex_, overlaySeen_, false);
    Display::LookPush lp = Display::lookPush(winW, winH, imgW, imgH, coreH, x, y, w, h, 1.0f);
    int cur = lookCur_;
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, lookFbo_[cur]);
    glDisable(GL_BLEND); glDisable(GL_DEPTH_TEST); glDisable(GL_STENCIL_TEST); glDisable(GL_SCISSOR_TEST);
    glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glViewport(0, 0, winW, winH);
    glUseProgram(look_.prog);
    const GLuint tex[4] = {picTex, sidesTex_ ? sidesTex_ : dummyTex_, overlayTex_ ? overlayTex_ : dummyTex_, lookTex_[cur ^ 1]};
    const GLint loc[4] = {look_.pic, look_.sides, look_.overlay, look_.prev};
    for (int i = 0; i < 4; ++i) {
        glActiveTexture(GL_TEXTURE0 + i);
        glBindTexture(GL_TEXTURE_2D, tex[i]);
        glBindSampler(i, 0);
        glUniform1i(loc[i], i);
    }
    glUniform4i(look_.rect, lp.rect[0], lp.rect[1], lp.rect[2], lp.rect[3]);
    glUniform4fv(look_.src, 1, lp.src);
    glUniform4fv(look_.misc, 1, lp.misc);
    glUniform4uiv(look_.ids, 1, lp.ids);
    glUniform4uiv(look_.pa, 1, lp.pa);
    glUniform4uiv(look_.pb, 1, lp.pb);
    glUniform4uiv(look_.mode, 1, lp.mode);
    glUniform4fv(look_.picUv, 1, picUv);
    glBindVertexArray(postVao_);
    glDrawArrays(GL_TRIANGLES, 0, 3);
    glBindVertexArray(0);
    glUseProgram(0);
    for (int i = 3; i >= 0; --i) { glActiveTexture(GL_TEXTURE0 + i); glBindTexture(GL_TEXTURE_2D, 0); }
    glBindFramebuffer(GL_READ_FRAMEBUFFER, lookFbo_[cur]);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, finalTarget_);
    glBlitFramebuffer(0, 0, winW, winH, 0, 0, winW, winH, GL_COLOR_BUFFER_BIT, GL_NEAREST);
    lookCur_ = cur ^ 1;
}

void EglContext::destroyLook() {
    if (look_.prog) glDeleteProgram(look_.prog);
    look_.prog = 0;
    for (int i = 0; i < 2; ++i) freeTarget(lookTex_[i], lookFbo_[i]);
    freeTarget(picTex_, picFbo_);
    for (GLuint* t : {&sidesTex_, &overlayTex_, &dummyTex_}) if (*t) { glDeleteTextures(1, t); *t = 0; }
    if (postVao_) { glDeleteVertexArrays(1, &postVao_); postVao_ = 0; }
    lookW_ = lookH_ = picW_ = picH_ = 0; lookCur_ = 0;
    sidesSeen_ = overlaySeen_ = 0;
}

bool EglContext::drawLibra(int srcW, int srcH, bool bottomLeftOrigin, int winW, int winH, int x, int y, int dstW, int dstH) {
    if (dstW <= 0 || dstH <= 0 || srcW <= 0 || srcH <= 0 || !libra_.ready()) return false;
    if (!libraInFbo_ || srcW != libraInW_ || srcH != libraInH_) {
        freeTarget(libraInTex_, libraInFbo_);
        libraInW_ = libraInH_ = 0;
        if (!makeTarget(libraInTex_, libraInFbo_, srcW, srcH, GL_NEAREST)) { freeTarget(libraInTex_, libraInFbo_); return false; }
        libraInW_ = srcW; libraInH_ = srcH;
    }
    if (!libraOutFbo_ || dstW != libraOutW_ || dstH != libraOutH_) {
        freeTarget(libraOutTex_, libraOutFbo_);
        libraOutW_ = libraOutH_ = 0;
        if (!makeTarget(libraOutTex_, libraOutFbo_, dstW, dstH, GL_NEAREST)) { freeTarget(libraOutTex_, libraOutFbo_); return false; }
        libraOutW_ = dstW; libraOutH_ = dstH;
        LOGI("librashader: gl picture %dx%d -> %dx%d", srcW, srcH, dstW, dstH);
    }
    glDisable(GL_SCISSOR_TEST);
    const Display::Opts& o = Display::opts();
    // GL rows (bottom first), upright: the core's frame flipped when it is top-left origin. Colour (no
    // Sharpening with a preset) draws it there instead of the copy.
    if (o.colourOn() && ensurePost()) {
        uint32_t c[16] = {};
        float colour[4], extra[4] = {(float)srcW, (float)srcH, 0.0f, 0.0f};
        extra[3] = Post::colour(colour);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, libraInFbo_);
        drawPost(0, color_, 0, 0, srcW, srcH, !bottomLeftOrigin, c, colour, extra);
    } else {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo_);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, libraInFbo_);
        if (bottomLeftOrigin)
            glBlitFramebuffer(0, 0, srcW, srcH, 0, 0, srcW, srcH, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        else
            glBlitFramebuffer(0, srcH, srcW, 0, 0, 0, srcW, srcH, GL_COLOR_BUFFER_BIT, GL_NEAREST);
    }
    glDisable(GL_BLEND); glDisable(GL_DEPTH_TEST); glDisable(GL_STENCIL_TEST); glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    libra_.frame(libraInTex_, srcW, srcH, libraOutTex_, dstW, dstH);
    // What librashader leaves bound, cleared before the core's next frame (glsm rebinds its own).
    for (int i = 15; i >= 0; --i) { glActiveTexture(GL_TEXTURE0 + i); glBindTexture(GL_TEXTURE_2D, 0); glBindSampler(i, 0); }
    glBindVertexArray(0);
    glUseProgram(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
    glBindBuffer(GL_UNIFORM_BUFFER, 0);
    glDisable(GL_SCISSOR_TEST);
    if (o.lookOn() && ensureLook() && ensureLookTargets(winW, winH)) {
        // Sides and Overlay around and over the preset's picture (GL rows, upright).
        const float uv[4] = {1.0f, 1.0f, 1.0f, 0.0f};
        drawLook(libraOutTex_, uv, dstW, dstH, srcH, winW, winH, x, y, dstW, dstH);
    } else {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, libraOutFbo_);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, finalTarget_);
        glBlitFramebuffer(0, 0, dstW, dstH, x, y, x + dstW, y + dstH, GL_COLOR_BUFFER_BIT, GL_NEAREST);
    }
    static bool told = false;
    if (GLenum e = glGetError(); e && !told) { told = true; LOGE("librashader: gl error 0x%x after a frame", e); }
    return true;
}

void EglContext::destroyLibra() {
    libra_.destroy();
    freeTarget(libraInTex_, libraInFbo_);
    freeTarget(libraOutTex_, libraOutFbo_);
    libraInW_ = libraInH_ = libraOutW_ = libraOutH_ = 0;
}

// The frame's first w x h pixels, as glReadPixels gives them. Mesa's Panfrost sorts a tiled picture into rows on the
// CPU, pixel by pixel (52 ms for 640x480 on an RK3566, a dropped frame or three at every state picture); here a
// compute shader writes the rows and they are only copied. False: not to be had, use glReadPixels.
// N64_GL_READER=0 turns it off.
bool EglContext::readRows(int w, int h, uint8_t* to) {
#if defined(__ANDROID__)
    (void)w; (void)h; (void)to;
    return false; // Not measured there.
#else
    if (readFailed_) return false;
    if (!readProg_) {
        readFailed_ = true; // until it is made
        const char* env = getenv("N64_GL_READER");
        GLint major = 0, minor = 0;
        glGetIntegerv(GL_MAJOR_VERSION, &major);
        glGetIntegerv(GL_MINOR_VERSION, &minor);
        if ((env && *env == '0') || major < 3 || (major == 3 && minor < 1)) return false;
        GLuint c = compile(GL_COMPUTE_SHADER, "#version 310 es\n"
            "layout(local_size_x = 16, local_size_y = 4) in;\n"
            "precision highp float;\n"
            "uniform highp sampler2D picture;\n"
            "layout(location = 1) uniform highp ivec2 size;\n"
            "layout(std430, binding = 0) writeonly buffer Out { highp uint pixels[]; };\n"
            "void main() {\n"
            "  ivec2 p = ivec2(gl_GlobalInvocationID.xy);\n"
            "  if (p.x < size.x && p.y < size.y) pixels[p.y * size.x + p.x] = packUnorm4x8(texelFetch(picture, p, 0));\n"
            "}\n");
        if (!c) return false;
        GLuint p = glCreateProgram();
        glAttachShader(p, c);
        glLinkProgram(p);
        glDeleteShader(c);
        GLint ok = 0;
        glGetProgramiv(p, GL_LINK_STATUS, &ok);
        if (!ok) { LOGE("egl: capture: the reader didn't link"); glDeleteProgram(p); return false; }
        readProg_ = p;
        glGenBuffers(1, &readBuf_);
        glGenSamplers(1, &readSampler_);
        glSamplerParameteri(readSampler_, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glSamplerParameteri(readSampler_, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        readFailed_ = false;
    }
    // The core's GL state stays as it is.
    GLint prog, unit, tex, sampler, storage, storage0;
    glGetIntegerv(GL_CURRENT_PROGRAM, &prog);
    glGetIntegerv(GL_ACTIVE_TEXTURE, &unit);
    glActiveTexture(GL_TEXTURE0);
    glGetIntegerv(GL_TEXTURE_BINDING_2D, &tex);
    glGetIntegerv(GL_SAMPLER_BINDING, &sampler);
    glGetIntegerv(GL_SHADER_STORAGE_BUFFER_BINDING, &storage);
    glGetIntegeri_v(GL_SHADER_STORAGE_BUFFER_BINDING, 0, &storage0);
    const GLsizeiptr bytes = (GLsizeiptr)w * h * 4;
    glBindBuffer(GL_SHADER_STORAGE_BUFFER, readBuf_);
    glBufferData(GL_SHADER_STORAGE_BUFFER, bytes, nullptr, GL_STREAM_READ);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, readBuf_);
    glBindTexture(GL_TEXTURE_2D, color_);
    glBindSampler(0, readSampler_);
    glUseProgram(readProg_);
    glUniform2i(1, w, h);
    glDispatchCompute((GLuint)(w + 15) / 16, (GLuint)(h + 3) / 4, 1);
    glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT);
    const void* from = glMapBufferRange(GL_SHADER_STORAGE_BUFFER, 0, bytes, GL_MAP_READ_BIT);
    if (from) {
        memcpy(to, from, (size_t)bytes);
        glUnmapBuffer(GL_SHADER_STORAGE_BUFFER);
    }
    glUseProgram((GLuint)prog);
    glBindSampler(0, (GLuint)sampler);
    glBindTexture(GL_TEXTURE_2D, (GLuint)tex);
    glActiveTexture((GLenum)unit);
    glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, (GLuint)storage0);
    glBindBuffer(GL_SHADER_STORAGE_BUFFER, (GLuint)storage);
    return from != nullptr;
#endif
}

void EglContext::destroyReader() {
    if (readProg_) glDeleteProgram(readProg_);
    if (readBuf_) glDeleteBuffers(1, &readBuf_);
    if (readSampler_) glDeleteSamplers(1, &readSampler_);
    readProg_ = readBuf_ = readSampler_ = 0;
    readFailed_ = false;
}

bool EglContext::capture(int srcW, int srcH, bool bottomLeftOrigin, std::vector<uint8_t>& rgba) {
    if (!fbo_ || srcW <= 0 || srcH <= 0 || srcW > fboW_ || srcH > fboH_) return false;
    std::vector<uint8_t> raw((size_t)srcW * srcH * 4);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo_);
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    // An error the core's own drawing left behind is not this read's (GLideN64 on Mesa leaves 0x500).
    for (int i = 0; i < 8 && glGetError() != GL_NO_ERROR; ++i) {}
    if (!readRows(srcW, srcH, raw.data()) || glGetError() != GL_NO_ERROR) {
        glReadPixels(0, 0, srcW, srcH, GL_RGBA, GL_UNSIGNED_BYTE, raw.data());
        if (GLenum e = glGetError()) { LOGE("egl: capture: glReadPixels 0x%x", e); return false; }
    }
    // glReadPixels starts at the bottom row; a bottom-left-origin frame is then upright when flipped.
    rgba.resize(raw.size());
    size_t row = (size_t)srcW * 4;
    for (int y = 0; y < srcH; ++y) {
        int from = bottomLeftOrigin ? srcH - 1 - y : y;
        memcpy(&rgba[y * row], &raw[from * row], row);
    }
    for (size_t i = 3; i < rgba.size(); i += 4) rgba[i] = 255;
    return true;
}

void EglContext::destroy() {
#if !defined(__ANDROID__)
    if (sdlContext_) {
        // SDL owns the display/context/surface: free our GL objects while current,
        // then make none current. The shell deletes the context and window after
        // this (teardown order, design section 2).
        if (win_) makeCurrent();
        destroyPost();
        destroyReader();
        destroyLook();
        destroyLibra();
        destroyUi();
        freeTarget(cropTex_, cropFbo_);
        cropW_ = cropH_ = 0;
        postFailed_ = false;
        lookFailed_ = false;
        if (win_ && hostWindowOps(win_) && hostWindowOps(win_)->eglDetach)
            hostWindowOps(win_)->eglDetach(hostWindowUser(win_));
        win_ = nullptr;
        window_ = EGL_NO_SURFACE;
        sdlContext_ = false;
        return;
    }
#endif
    if (display_ == EGL_NO_DISPLAY) return;
    destroyPost(); // the context is still current here
    destroyReader();
    destroyLook();
    destroyLibra();
    destroyUi();
    freeTarget(cropTex_, cropFbo_);
    cropW_ = cropH_ = 0;
    postFailed_ = false;
    lookFailed_ = false;
    eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    if (window_) eglDestroySurface(display_, window_);
    if (pbuffer_) eglDestroySurface(display_, pbuffer_);
    if (context_) eglDestroyContext(display_, context_);
    eglTerminate(display_);
    display_ = EGL_NO_DISPLAY; context_ = EGL_NO_CONTEXT;
    window_ = pbuffer_ = EGL_NO_SURFACE;
}

// ---- The UI layer and panel rotation (design 03 sections 4 and 6) ----------

// ---- The picture straight to the window -------------------------------------

// The Picture pass can do everything and costs like it: its whole shader over the window, a copy into the turn target
// and one more onto a turned panel took 9 ms of a Mali-G52's time a frame at 640x480, more than most games' own drawing
// (RG ARC-D, 2026-12-30). Sharp pixels alone, or no shader, is one small draw: the same sums as look.glsl's
// samplePicture, and the panel's turn in the texture coordinates. N64_GL_DIRECT=0: the old way.
bool EglContext::ensureDirect(bool sharp) {
    static const char* off = getenv("N64_GL_DIRECT");
    if (off && *off == '0') return false;
    Direct& d = direct_[sharp ? 1 : 0];
    if (d.prog) return true;
    if (d.failed) return false;
    d.failed = true; // until made
    static const char* vs = "#version 310 es\n"
        "uniform int uTurn;\n"
        "uniform highp vec4 uPart;\n" // the picture's part of the texture (scale), and its rows (scale, offset)
        "out highp vec2 vAt;\n"
        "void main() { vec2 p = vec2(float((gl_VertexID & 1) << 2), float((gl_VertexID & 2) << 1)) - 1.0;\n"
        " vec2 q = p;\n"
        " if (uTurn == 90) q = vec2(p.y, -p.x);\n"
        " else if (uTurn == 180) q = -p;\n"
        " else if (uTurn == 270) q = vec2(-p.y, p.x);\n"
        " q = q * 0.5 + 0.5;\n"
        " vAt = vec2(q.x, q.y * uPart.z + uPart.w);\n"
        " gl_Position = vec4(p, 0.0, 1.0); }\n";
    static const char* fsPlain = "#version 310 es\n"
        "precision mediump float;\n"
        "uniform sampler2D uSrc;\n"
        "uniform highp vec4 uPart;\n"
        "uniform highp vec4 uSize;\n"
        "in highp vec2 vAt;\n"
        "out vec4 oColor;\n" // the picture's edge, not what lies past it in the texture, as a blit does
        "void main() { highp vec2 e = 0.5 / uSize.xy;\n"
        " oColor = vec4(texture(uSrc, clamp(vAt, e, 1.0 - e) * uPart.xy).rgb, 1.0); }\n";
    static const char* fsSharp = "#version 310 es\n"
        "precision mediump float;\n"
        "uniform sampler2D uSrc;\n"
        "uniform highp vec4 uPart;\n"
        "uniform highp vec4 uSize;\n"  // the picture's size, the whole-number step
        "in highp vec2 vAt;\n"
        "out vec4 oColor;\n"
        "void main() { highp vec2 t = vAt * uSize.xy, fl = floor(t), d = fract(t) - 0.5;\n"
        " highp float r = 0.5 - 0.5 / uSize.z;\n"
        " highp vec2 uv = clamp((fl + (d - clamp(d, -r, r)) * uSize.z + 0.5) / uSize.xy, 0.0, 1.0);\n"
        " oColor = vec4(texture(uSrc, uv * uPart.xy).rgb, 1.0); }\n";
    GLuint v = compile(GL_VERTEX_SHADER, vs);
    if (!v) return false;
    GLuint f = compile(GL_FRAGMENT_SHADER, sharp ? fsSharp : fsPlain);
    if (!f) { glDeleteShader(v); return false; }
    GLuint prog = glCreateProgram();
    glAttachShader(prog, v); glAttachShader(prog, f);
    glLinkProgram(prog);
    glDeleteShader(v); glDeleteShader(f);
    GLint ok = 0;
    glGetProgramiv(prog, GL_LINK_STATUS, &ok);
    if (!ok) { LOGE("egl: direct pass link failed"); glDeleteProgram(prog); return false; }
    d.prog = prog;
    d.src = glGetUniformLocation(prog, "uSrc");
    d.turn = glGetUniformLocation(prog, "uTurn");
    d.part = glGetUniformLocation(prog, "uPart");
    d.size = glGetUniformLocation(prog, "uSize");
    if (!directVao_) glGenVertexArrays(1, &directVao_);
    d.failed = false;
    LOGI("egl: the picture goes straight to the window (%s, turned %d)", sharp ? "sharp pixels" : "plain", rotation_);
    return true;
}

void EglContext::drawDirect(bool sharp, int srcW, int srcH, bool bottomLeftOrigin, int winW, int winH, int x, int y,
                            int w, int h) {
    const Direct& d = direct_[sharp ? 1 : 0];
    // GL rows go up. The Picture pass places from the top, the plain blit from the bottom.
    const int up = sharp ? winH - y - h : y;
    int px = x, py = up, pw = w, ph = h;
    if (rotation_ == 90) { px = winH - up - h; py = x; pw = h; ph = w; }
    else if (rotation_ == 180) { px = winW - x - w; py = winH - up - h; }
    else if (rotation_ == 270) { px = up; py = winW - x - w; pw = h; ph = w; }
    glDisable(GL_BLEND); glDisable(GL_DEPTH_TEST); glDisable(GL_STENCIL_TEST); glDisable(GL_SCISSOR_TEST);
    glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glViewport(px, py, pw, ph);
    glUseProgram(d.prog);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, color_);
    glBindSampler(0, 0);
    glUniform1i(d.src, 0);
    glUniform1i(d.turn, rotation_);
    glUniform4f(d.part, (float)srcW / (float)fboW_, (float)srcH / (float)fboH_, bottomLeftOrigin ? 1.0f : -1.0f,
                bottomLeftOrigin ? 0.0f : 1.0f);
    glUniform4f(d.size, (float)srcW, (float)srcH, (float)std::max(1, (h + srcH - 1) / srcH), 0.0f);
    glBindVertexArray(directVao_);
    glDrawArrays(GL_TRIANGLES, 0, 3);
    glBindVertexArray(0);
    glUseProgram(0);
    glBindTexture(GL_TEXTURE_2D, 0);
}

bool EglContext::ensureUi() {
    if (uiProg_) return true;
    if (uiFailed_) return false;
    uiFailed_ = true; // until made
    // One full-screen triangle from the vertex index, as the post/look passes.
    // uTurn rotates the sampled image (panel rotation's turn pass, no blending);
    // uFlipY for the UI texture, whose first row is the top of the UI.
    static const char* vs = "#version 310 es\n"
        "uniform int uTurn;\n"
        "out vec2 vUv;\n"
        "void main() { vec2 p = vec2(float((gl_VertexID & 1) << 2), float((gl_VertexID & 2) << 1)) - 1.0;\n"
        " vec2 q = p;\n"
        " if (uTurn == 90) q = vec2(p.y, -p.x);\n"
        " else if (uTurn == 180) q = -p;\n"
        " else if (uTurn == 270) q = vec2(-p.y, p.x);\n"
        " vUv = q * 0.5 + 0.5;\n"
        " gl_Position = vec4(p, 0.0, 1.0); }\n";
    static const char* fs = "#version 310 es\n"
        "precision mediump float;\n"
        "uniform sampler2D uSrc;\n"
        "uniform int uFlipY;\n"
        "uniform int uBlend;\n"
        "in vec2 vUv;\n"
        "out vec4 oColor;\n"
        "void main() { vec2 uv = vUv; if (uFlipY != 0) uv.y = 1.0 - uv.y;\n"
        " vec4 c = texture(uSrc, uv);\n"
        " oColor = uBlend != 0 ? c : vec4(c.rgb, 1.0); }\n";
    GLuint v = compile(GL_VERTEX_SHADER, vs);
    if (!v) return false;
    GLuint f = compile(GL_FRAGMENT_SHADER, fs);
    if (!f) { glDeleteShader(v); return false; }
    GLuint prog = glCreateProgram();
    glAttachShader(prog, v); glAttachShader(prog, f);
    glLinkProgram(prog);
    glDeleteShader(v); glDeleteShader(f);
    GLint ok = 0;
    glGetProgramiv(prog, GL_LINK_STATUS, &ok);
    if (!ok) {
        char log[1024] = {};
        glGetProgramInfoLog(prog, sizeof(log), nullptr, log);
        LOGE("egl: ui pass link failed: %s", log);
        glDeleteProgram(prog);
        return false;
    }
    uiProg_ = prog;
    uiSrc_ = glGetUniformLocation(prog, "uSrc");
    uiTurn_ = glGetUniformLocation(prog, "uTurn");
    uiFlipY_ = glGetUniformLocation(prog, "uFlipY");
    uiBlend_ = glGetUniformLocation(prog, "uBlend");
    if (!uiVao_) glGenVertexArrays(1, &uiVao_);
    uiFailed_ = false;
    LOGI("egl: ui layer pass ready");
    return true;
}

void EglContext::drawUi(int winW, int winH, int turn) {
    Display::UiLayer& layer = Display::uiLayer();
    if (!layer.configured() || !layer.visible()) return; // one atomic load while playing
    if (!ensureUi()) return; // before take(): a failure must not eat the dirty mask
    int slot = -1;
    std::vector<uint64_t> dirty;
    if (!layer.take(slot, dirty)) return;
    struct Release { Display::UiLayer& l; int slot; ~Release() { l.release(slot); } } rel{layer, slot};
    const int lw = layer.width(), lh = layer.height();
    bool fullUpload = false;
    if (!uiTex_ || uiTexW_ != lw || uiTexH_ != lh) {
        if (uiTex_) glDeleteTextures(1, &uiTex_);
        glGenTextures(1, &uiTex_);
        glBindTexture(GL_TEXTURE_2D, uiTex_);
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, lw, lh);
        // 1:1 at the window's logical size is NEAREST; a half-size tier layer is LINEAR.
        const GLint filter = ((lw == winW && lh == winH) || (turn % 180 != 0 && lw == winH && lh == winW)) ? GL_NEAREST : GL_LINEAR;
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        uiTexW_ = lw; uiTexH_ = lh;
        fullUpload = true;
    }
    // Upload each dirty tile run as one glTexSubImage2D per horizontal band.
    const uint8_t* pixels = layer.buffer(slot);
    if (pixels) {
        glBindTexture(GL_TEXTURE_2D, uiTex_);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, lw);
        const int tilesX = layer.tilesX(), tilesY = layer.tilesY();
        for (int ty = 0; ty < tilesY; ty++) {
            int tx = 0;
            while (tx < tilesX) {
                auto isDirty = [&](int x) {
                    if (fullUpload) return true;
                    int t = ty * tilesX + x;
                    return t / 64 < (int)dirty.size() && (dirty[t / 64] >> (t % 64)) & 1ull;
                };
                if (!isDirty(tx)) { tx++; continue; }
                int runEnd = tx;
                while (runEnd + 1 < tilesX && isDirty(runEnd + 1)) runEnd++;
                const int x0 = tx * Display::UiLayer::kTile;
                const int y0 = ty * Display::UiLayer::kTile;
                const int w = std::min(lw, (runEnd + 1) * Display::UiLayer::kTile) - x0;
                const int h = std::min(lh, (ty + 1) * Display::UiLayer::kTile) - y0;
                glTexSubImage2D(GL_TEXTURE_2D, 0, x0, y0, w, h, GL_RGBA, GL_UNSIGNED_BYTE,
                                pixels + ((size_t)y0 * lw + x0) * 4);
                tx = runEnd + 1;
            }
        }
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
    }
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, finalTarget_);
    glDisable(GL_DEPTH_TEST); glDisable(GL_STENCIL_TEST); glDisable(GL_SCISSOR_TEST);
    glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA); // premultiplied
    glViewport(0, 0, winW, winH);
    glUseProgram(uiProg_);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, uiTex_);
    glBindSampler(0, 0);
    glUniform1i(uiSrc_, 0);
    glUniform1i(uiTurn_, turn);
    glUniform1i(uiFlipY_, 1);
    glUniform1i(uiBlend_, 1);
    glBindVertexArray(uiVao_);
    glDrawArrays(GL_TRIANGLES, 0, 3);
    glBindVertexArray(0);
    glUseProgram(0);
    glDisable(GL_BLEND);
    glBindTexture(GL_TEXTURE_2D, 0);
}

bool EglContext::ensureTurn(int w, int h) {
    if (turnFbo_ && w == turnW_ && h == turnH_) return true;
    freeTarget(turnTex_, turnFbo_);
    turnW_ = turnH_ = 0;
    if (!makeTarget(turnTex_, turnFbo_, w, h, GL_NEAREST)) { freeTarget(turnTex_, turnFbo_); return false; }
    turnW_ = w; turnH_ = h;
    LOGI("egl: panel rotation %d, turn target %dx%d", rotation_, w, h);
    return true;
}

void EglContext::drawTurn(int panelW, int panelH) {
    if (!turnTex_ || !ensureUi()) return;
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
    glDisable(GL_BLEND); glDisable(GL_DEPTH_TEST); glDisable(GL_STENCIL_TEST);
    glDisable(GL_SCISSOR_TEST); glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glViewport(0, 0, panelW, panelH);
    glUseProgram(uiProg_);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, turnTex_);
    glBindSampler(0, 0);
    glUniform1i(uiSrc_, 0);
    glUniform1i(uiTurn_, rotation_);
    glUniform1i(uiFlipY_, 0);
    glUniform1i(uiBlend_, 0);
    glBindVertexArray(uiVao_);
    glDrawArrays(GL_TRIANGLES, 0, 3);
    glBindVertexArray(0);
    glUseProgram(0);
    glBindTexture(GL_TEXTURE_2D, 0);
}

void EglContext::destroyUi() {
    if (uiProg_) glDeleteProgram(uiProg_);
    if (uiTex_) glDeleteTextures(1, &uiTex_);
    if (uiVao_) glDeleteVertexArrays(1, &uiVao_);
    uiProg_ = uiTex_ = uiVao_ = 0;
    uiTexW_ = uiTexH_ = 0;
    uiFailed_ = false;
    freeTarget(turnTex_, turnFbo_);
    turnW_ = turnH_ = 0;
    finalTarget_ = 0;
    for (Direct& d : direct_) { if (d.prog) glDeleteProgram(d.prog); d = Direct(); }
    if (directVao_) glDeleteVertexArrays(1, &directVao_);
    directVao_ = 0;
}
