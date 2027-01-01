// The picture straight to the window (EglContext::drawDirect) against the passes it stands for (N64_GL_DIRECT=0): the same
// pixels for Sharp pixels and no shader, on every turn of the panel, smaller, the same size and larger, both row orders,
// with the UI layer over it and without. Mesa's software renderer; skipped (77) where there is no EGL.
#include "display_opts.h"
#include "egl_context.h"
#include "host_window.h"
#include "ui_layer.h"
#include <EGL/eglext.h>
#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <sys/wait.h>
#include <unistd.h>
#include <vector>

struct Panel { int w, h, rotation; };
static EGLDisplay surfaceless() {
    auto get = reinterpret_cast<PFNEGLGETPLATFORMDISPLAYEXTPROC>(eglGetProcAddress("eglGetPlatformDisplayEXT"));
    return get ? get(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, nullptr) : eglGetDisplay(EGL_DEFAULT_DISPLAY);
}

struct Case { int rotation, winW, winH, fboW, fboH, srcW, srcH; bool bottom, sharp, ui; };
static std::vector<Case> cases() {
    std::vector<Case> all;
    const int sizes[][6] = {{640, 480, 640, 480, 640, 480}, {640, 480, 640, 480, 320, 240}, {1280, 960, 1024, 1024, 320, 237},
                            {960, 544, 640, 480, 640, 480}, {320, 240, 640, 480, 640, 480}};
    for (int rotation : {0, 90, 180, 270})
        for (auto& s : sizes)
            for (int k = 0; k < 8; k++) all.push_back({rotation, s[0], s[1], s[2], s[3], s[4], s[5], (k & 1) != 0, (k & 2) != 0, (k & 4) != 0});
    return all;
}

static int draw(const char* path) {
    HostPlatformHooks hooks{};
    hooks.eglDisplay = surfaceless;
    hostSetPlatformHooks(hooks);
    HostWindowOps ops{};
    ops.width = [](void* u) { return static_cast<Panel*>(u)->w; };
    ops.height = [](void* u) { return static_cast<Panel*>(u)->h; };
    ops.rotation = [](void* u) { return static_cast<Panel*>(u)->rotation; };
    ops.eglSurface = [](void* u, EGLDisplay d, EGLConfig c) {
        const EGLint a[] = {EGL_WIDTH, static_cast<Panel*>(u)->w, EGL_HEIGHT, static_cast<Panel*>(u)->h, EGL_NONE};
        return eglCreatePbufferSurface(d, c, a);
    };
    EglContext gl;
    if (!gl.init(nullptr)) return 77;
    FILE* out = fopen(path, "wb");
    if (!out) return 1;
    for (const Case& c : cases()) {
        const bool turned = c.rotation % 180 != 0;
        Panel panel{turned ? c.winH : c.winW, turned ? c.winW : c.winH, c.rotation};
        HostWindow* win = hostWindowCreate(&ops, &panel);
        if (!gl.attachWindow(win)) { printf("no window\n"); return 1; }
        gl.ensureFbo(c.fboW, c.fboH);
        GLint tex = 0;
        glBindFramebuffer(GL_FRAMEBUFFER, gl.fbo());
        glGetFramebufferAttachmentParameteriv(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME, &tex);
        std::vector<uint32_t> px(static_cast<size_t>(c.fboW) * c.fboH);
        uint32_t seed = 12345;
        for (uint32_t& p : px) { seed = seed * 1664525u + 1013904223u; p = seed | 0xff000000u; }
        // Past the picture: its own edge again. A blit blends its last row with what lies there, the new pass doesn't.
        for (int y = 0; y < c.fboH; y++)
            for (int x = 0; x < c.fboW; x++)
                px[y * c.fboW + x] = px[std::min(y, c.srcH - 1) * c.fboW + std::min(x, c.srcW - 1)];
        glBindTexture(GL_TEXTURE_2D, tex);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, c.fboW, c.fboH, GL_RGBA, GL_UNSIGNED_BYTE, px.data());
        Display::opts().ids[0] = c.sharp ? 1 : 0;
        Display::UiLayer& ui = Display::uiLayer();
        if (c.ui) {
            ui.configure(c.winW, c.winH);
            ui.setVisible(true);
            const int slot = ui.acquire();
            uint32_t* u = reinterpret_cast<uint32_t*>(ui.buffer(slot));
            for (int y = 0; y < c.winH; y++)
                for (int x = 0; x < c.winW; x++) u[y * c.winW + x] = x < c.winW / 3 && y < c.winH / 2 ? 0x80000000u | (x & 63) << 8 | (y & 63) : 0;
            std::vector<uint64_t> dirty(ui.dirtyWords(), ~0ull);
            ui.publish(slot, dirty.data(), static_cast<int>(dirty.size()));
        } else ui.setVisible(false);
        gl.present(c.srcW, c.srcH, c.bottom);
        std::vector<uint8_t> got(static_cast<size_t>(panel.w) * panel.h * 4);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
        glReadPixels(0, 0, panel.w, panel.h, GL_RGBA, GL_UNSIGNED_BYTE, got.data());
        fwrite(got.data(), 1, got.size(), out);
        gl.attachWindow(nullptr);
        hostWindowRelease(win);
    }
    fclose(out);
    return 0;
}

int main(int, char** v) {
    setenv("LIBGL_ALWAYS_SOFTWARE", "1", 1);
    const std::string base = std::string(v[0]) + ".";
    pid_t children[2];
    for (int k : {0, 1}) {     // each in its own process: the switch is read once
        const std::string direct = std::to_string(k);
        if ((children[k] = fork()) == 0) {
            setenv("N64_GL_DIRECT", direct.c_str(), 1);
            _exit(draw((base + direct).c_str()));
        }
    }
    for (pid_t child : children) {
        int status = 0;
        waitpid(child, &status, 0);
        if (!WIFEXITED(status) || WEXITSTATUS(status)) {
            const int code = WIFEXITED(status) ? WEXITSTATUS(status) : 1;
            printf("%s\n", code == 77 ? "skipped: no EGL" : "drawing failed");
            return code;
        }
    }
    FILE *a = fopen((base + "0").c_str(), "rb"), *b = fopen((base + "1").c_str(), "rb");
    int fails = 0;
    for (const Case& c : cases()) {
        const size_t n = static_cast<size_t>(c.winW) * c.winH * 4;
        std::vector<uint8_t> x(n), y(n);
        if (fread(x.data(), 1, n, a) != n || fread(y.data(), 1, n, b) != n) { printf("short file\n"); return 1; }
        size_t differ = 0, lit = 0;
        int most = 0;
        for (size_t i = 0; i < n; i++) {
            const int d = abs(x[i] - y[i]);
            differ += d != 0; most = std::max(most, d);
            lit += (i & 3) != 3 && y[i] > 8;
        }
        // Filtered pixels may round the other way; one drawn a pixel off, turned or flipped differs far more.
        const bool ok = most <= 2 && lit > n / 4;
        if (!ok || differ) printf("%s turn %d window %dx%d picture %dx%d of %dx%d %s %s%s: %zu differ, at most %d\n", ok ? "ok  " : "FAIL",
                                  c.rotation, c.winW, c.winH, c.srcW, c.srcH, c.fboW, c.fboH, c.bottom ? "bottom first" : "top first",
                                  c.sharp ? "sharp" : "plain", c.ui ? " ui" : "", differ, most);
        fails += !ok;
    }
    fclose(a); fclose(b);
    unlink((base + "0").c_str()); unlink((base + "1").c_str());
    printf("%zu cases, %d failed\n", cases().size(), fails);
    return fails ? 1 : 0;
}
