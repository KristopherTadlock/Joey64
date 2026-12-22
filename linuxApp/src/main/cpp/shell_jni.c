/* libjoey64shell.so: the narrow SDL2/EGL/DRM shim for Sdl.kt
 * (docs/linux/design/01-shell-proof.md section 2). Called only from the
 * shell thread, except wake(). */
#define _GNU_SOURCE
#include <jni.h>
#include <SDL.h>
#include <SDL_syswm.h>
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include <time.h>

/* GLES entry points are resolved through SDL_GL_GetProcAddress so this
 * file needs no GLES headers and links no GL library: on the handheld
 * image there is EGL/GLES only, no libGL. */
typedef unsigned int GLenum;
typedef unsigned int GLuint;
typedef int GLint;
typedef int GLsizei;
typedef float GLfloat;
typedef unsigned char GLboolean;
typedef char GLchar;

#define GL_TEXTURE_2D 0x0DE1
#define GL_RGBA 0x1908
#define GL_UNSIGNED_BYTE 0x1401
#define GL_FRAMEBUFFER 0x8D40
#define GL_COLOR_ATTACHMENT0 0x8CE0
#define GL_DEPTH_STENCIL_ATTACHMENT 0x821A
#define GL_DEPTH24_STENCIL8 0x88F0
#define GL_RENDERBUFFER 0x8D41
#define GL_TEXTURE_MIN_FILTER 0x2801
#define GL_TEXTURE_MAG_FILTER 0x2800
#define GL_TEXTURE_WRAP_S 0x2802
#define GL_TEXTURE_WRAP_T 0x2803
#define GL_LINEAR 0x2601
#define GL_CLAMP_TO_EDGE 0x812F
#define GL_TRIANGLE_STRIP 0x0005
#define GL_ARRAY_BUFFER 0x8892
#define GL_STATIC_DRAW 0x88E4
#define GL_FLOAT 0x1406
#define GL_FALSE 0
#define GL_TRUE 1
#define GL_COLOR_BUFFER_BIT 0x00004000
#define GL_BLEND 0x0BE2
#define GL_DEPTH_TEST 0x0B71
#define GL_STENCIL_TEST 0x0B90
#define GL_SCISSOR_TEST 0x0C11
#define GL_VIEWPORT 0x0BA2

static void *gl_proc(const char *name) { return SDL_GL_GetProcAddress(name); }
#define GLFN(ret, name, args) typedef ret (*name##_fn) args; static name##_fn p_##name
GLFN(void, glGenTextures, (GLsizei, GLuint *));
GLFN(void, glBindTexture, (GLenum, GLuint));
GLFN(void, glTexParameteri, (GLenum, GLenum, GLint));
GLFN(void, glTexImage2D, (GLenum, GLint, GLint, GLsizei, GLsizei, GLint, GLenum, GLenum, const void *));
GLFN(void, glTexSubImage2D, (GLenum, GLint, GLint, GLint, GLsizei, GLsizei, GLenum, GLenum, const void *));
GLFN(void, glDeleteTextures, (GLsizei, const GLuint *));
GLFN(void, glGenFramebuffers, (GLsizei, GLuint *));
GLFN(void, glBindFramebuffer, (GLenum, GLuint));
GLFN(void, glFramebufferTexture2D, (GLenum, GLenum, GLenum, GLuint, GLint));
GLFN(void, glDeleteFramebuffers, (GLsizei, const GLuint *));
GLFN(void, glGenRenderbuffers, (GLsizei, GLuint *));
GLFN(void, glBindRenderbuffer, (GLenum, GLuint));
GLFN(void, glRenderbufferStorage, (GLenum, GLenum, GLsizei, GLsizei));
GLFN(void, glFramebufferRenderbuffer, (GLenum, GLenum, GLenum, GLuint));
GLFN(void, glDeleteRenderbuffers, (GLsizei, const GLuint *));
GLFN(GLuint, glCreateShader, (GLenum));
GLFN(void, glShaderSource, (GLuint, GLsizei, const GLchar *const *, const GLint *));
GLFN(void, glCompileShader, (GLuint));
GLFN(GLuint, glCreateProgram, (void));
GLFN(void, glAttachShader, (GLuint, GLuint));
GLFN(void, glLinkProgram, (GLuint));
GLFN(void, glUseProgram, (GLuint));
GLFN(GLint, glGetAttribLocation, (GLuint, const GLchar *));
GLFN(GLint, glGetUniformLocation, (GLuint, const GLchar *));
GLFN(void, glUniform1i, (GLint, GLint));
GLFN(void, glUniformMatrix4fv, (GLint, GLsizei, GLboolean, const GLfloat *));
GLFN(void, glEnableVertexAttribArray, (GLuint));
GLFN(void, glDisableVertexAttribArray, (GLuint));
GLFN(void, glVertexAttribPointer, (GLuint, GLint, GLenum, GLboolean, GLsizei, const void *));
GLFN(void, glDrawArrays, (GLenum, GLint, GLsizei));
GLFN(void, glViewport, (GLint, GLint, GLsizei, GLsizei));
GLFN(void, glClearColor, (GLfloat, GLfloat, GLfloat, GLfloat));
GLFN(void, glClear, (unsigned int));
GLFN(void, glDisable, (GLenum));
GLFN(void, glGetIntegerv, (GLenum, GLint *));
GLFN(const unsigned char *, glGetString, (GLenum));
GLFN(void, glReadPixels, (GLint, GLint, GLsizei, GLsizei, GLenum, GLenum, void *));
#undef GLFN

static int load_gl(void) {
#define LOAD(name) p_##name = (name##_fn)gl_proc(#name); if (!p_##name) return 0
    LOAD(glGenTextures); LOAD(glBindTexture); LOAD(glTexParameteri);
    LOAD(glTexImage2D); LOAD(glTexSubImage2D); LOAD(glDeleteTextures);
    LOAD(glGenFramebuffers); LOAD(glBindFramebuffer);
    LOAD(glFramebufferTexture2D); LOAD(glDeleteFramebuffers);
    LOAD(glGenRenderbuffers); LOAD(glBindRenderbuffer);
    LOAD(glRenderbufferStorage); LOAD(glFramebufferRenderbuffer);
    LOAD(glDeleteRenderbuffers);
    LOAD(glCreateShader); LOAD(glShaderSource); LOAD(glCompileShader);
    LOAD(glCreateProgram); LOAD(glAttachShader); LOAD(glLinkProgram);
    LOAD(glUseProgram); LOAD(glGetAttribLocation);
    LOAD(glGetUniformLocation); LOAD(glUniform1i);
    LOAD(glUniformMatrix4fv); LOAD(glEnableVertexAttribArray);
    LOAD(glDisableVertexAttribArray); LOAD(glVertexAttribPointer);
    LOAD(glDrawArrays); LOAD(glViewport); LOAD(glClearColor);
    LOAD(glClear); LOAD(glDisable); LOAD(glGetIntegerv); LOAD(glGetString);
    LOAD(glReadPixels);
#undef LOAD
    return 1;
}

static SDL_Window *g_window;
static SDL_GLContext g_context;
static Uint32 g_wake_event;
static GLuint g_quad_program;
static GLuint g_raster_texture;
static int g_raster_w, g_raster_h;

static void throw(JNIEnv *env, const char *message) {
    jclass cls = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (cls) (*env)->ThrowNew(env, cls, message);
}

static long long now_us(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec * 1000000LL + ts.tv_nsec / 1000;
}

/* --- the GLX shim (design section 3 fallback) ---
 * Skiko 0.9.4.2 has no assembled-interface entry point; Skia assembles
 * its GL interface through glXGetProcAddress. These exports forward to
 * eglGetProcAddress so the interface is built from the EGL/GLES context
 * SDL created. The supervisor LD_PRELOADs this library so the symbols
 * win over any libGL; on a KMS image there is no libGL to win over. */
typedef void *(*egl_get_proc_fn)(const char *);
static egl_get_proc_fn resolve_egl_get_proc(void) {
    static egl_get_proc_fn fn;
    if (!fn) {
        fn = (egl_get_proc_fn)dlsym(RTLD_DEFAULT, "eglGetProcAddress");
        if (!fn) {
            void *egl = dlopen("libEGL.so.1", RTLD_NOW | RTLD_GLOBAL);
            if (egl) fn = (egl_get_proc_fn)dlsym(egl, "eglGetProcAddress");
        }
    }
    return fn;
}
void *glXGetProcAddress(const unsigned char *name) {
    egl_get_proc_fn fn = resolve_egl_get_proc();
    void *result = fn ? fn((const char *)name) : NULL;
    if (getenv("JOEY64_GL_DEBUG"))
        fprintf(stderr, "joey64: glXGetProcAddress(%s) -> %p\n", name, result);
    return result;
}
void *glXGetProcAddressARB(const unsigned char *name) {
    return glXGetProcAddress(name);
}
/* Skia checks a GLX context is current before assembling its interface;
 * the current context is SDL's EGL one, so answer with a dummy. The
 * other glX entry points Skiko references report failure: no X11
 * context is ever created. */
void *glXGetCurrentContext(void) { return (void *)1; }
void *glXChooseFBConfig(void) { return NULL; }
void *glXChooseVisual(void) { return NULL; }
void *glXCreateContext(void) { return NULL; }
long glXCreatePbuffer(void) { return 0; }
void glXDestroyContext(void) {}
void glXDestroyPbuffer(void) {}
void *glXGetVisualFromFBConfig(void) { return NULL; }
long glXMakeCurrent(void) { return 0; }
void glXSwapBuffers(void) {}

#define JNI_FN(name) Java_com_joeysretro_joey64_linux_shell_Sdl_##name

/* Launcher window (game=0) and game window (game=1, design 03 section 3).
 * The game window carries the OpenGL or Vulkan flag and no shell GL context:
 * the host creates its context on its own thread through the ops seam
 * (sdl_window_linux.cpp). Game mode also inits audio and haptics. GL
 * attributes are the shared egl_config.h table (RGBA8, depth 24 for the
 * game, stencil 8, ES 3.x; the host tries the minor versions). */
static jlong open_window(JNIEnv *env, jint flags, jint width, jint height,
                         int game, int vulkan) {
    Uint32 subsystems = SDL_INIT_VIDEO | SDL_INIT_EVENTS;
    if (game) subsystems |= SDL_INIT_AUDIO | SDL_INIT_HAPTIC;
    if (SDL_Init(subsystems) != 0) {
        char msg[512];
        snprintf(msg, sizeof msg, "SDL_Init failed: %s", SDL_GetError());
        throw(env, msg);
        return -1;
    }
    const char *driver = SDL_GetCurrentVideoDriver();
    /* Fail with a message, not a black screen, when the driver is not
     * kmsdrm and no override is set (design section 2). */
    if ((!driver || strcmp(driver, "kmsdrm") != 0) && !(flags & 1)) {
        char msg[512];
        snprintf(msg, sizeof msg,
                 "SDL video driver is '%s', not kmsdrm; set JOEY64_ALLOW_DESKTOP=1 for host testing",
                 driver ? driver : "(none)");
        throw(env, msg);
        SDL_Quit();
        return -1;
    }
    if (!vulkan) {
        SDL_GL_SetAttribute(SDL_GL_CONTEXT_PROFILE_MASK, SDL_GL_CONTEXT_PROFILE_ES);
        SDL_GL_SetAttribute(SDL_GL_CONTEXT_MAJOR_VERSION, 3);
        SDL_GL_SetAttribute(SDL_GL_CONTEXT_MINOR_VERSION, 0);
        SDL_GL_SetAttribute(SDL_GL_RED_SIZE, 8);
        SDL_GL_SetAttribute(SDL_GL_GREEN_SIZE, 8);
        SDL_GL_SetAttribute(SDL_GL_BLUE_SIZE, 8);
        SDL_GL_SetAttribute(SDL_GL_ALPHA_SIZE, 8);
        SDL_GL_SetAttribute(SDL_GL_STENCIL_SIZE, 8); /* Skia / host need it */
        SDL_GL_SetAttribute(SDL_GL_DEPTH_SIZE, game ? 24 : 0);
        SDL_GL_SetAttribute(SDL_GL_DOUBLEBUFFER, 1);
    }

    Uint32 window_flags = vulkan ? SDL_WINDOW_VULKAN : SDL_WINDOW_OPENGL;
    int w = width, h = height;
    if (w <= 0 || h <= 0) {
        window_flags |= SDL_WINDOW_FULLSCREEN_DESKTOP;
        SDL_DisplayMode mode;
        if (SDL_GetCurrentDisplayMode(0, &mode) == 0) { w = mode.w; h = mode.h; }
        else { w = 640; h = 480; }
    }
    if (flags & 2) window_flags |= SDL_WINDOW_HIDDEN;
    g_window = SDL_CreateWindow("Joey64", SDL_WINDOWPOS_UNDEFINED, SDL_WINDOWPOS_UNDEFINED,
                                w, h, window_flags);
    if (!g_window) {
        char msg[512];
        snprintf(msg, sizeof msg, "SDL_CreateWindow failed: %s", SDL_GetError());
        throw(env, msg);
        SDL_Quit();
        return -1;
    }
    if (!game) {
        g_context = SDL_GL_CreateContext(g_window);
        if (!g_context) {
            char msg[512];
            snprintf(msg, sizeof msg, "SDL_GL_CreateContext failed: %s", SDL_GetError());
            throw(env, msg);
            SDL_DestroyWindow(g_window);
            g_window = NULL;
            SDL_Quit();
            return -1;
        }
        if (!load_gl()) {
            throw(env, "could not resolve GLES entry points through SDL_GL_GetProcAddress");
            return -1;
        }
    }
    /* SDL is video only (item 5): pads/keyboards/touch come from the
     * kernel evdev reader, never SDL's game-controller layer. */
    g_wake_event = SDL_RegisterEvents(1);
    return (jlong)(intptr_t)g_window;
}

JNIEXPORT jlong JNICALL JNI_FN(open)(JNIEnv *env, jobject thiz, jint flags, jint width, jint height) {
    (void)thiz;
    return open_window(env, flags, width, height, 0, 0);
}

/* Game-mode window: returns the SDL_Window pointer for GameWindow.create. */
JNIEXPORT jlong JNICALL JNI_FN(openGame)(JNIEnv *env, jobject thiz, jint flags, jint width,
                                         jint height, jboolean vulkan) {
    (void)thiz;
    return open_window(env, flags, width, height, 1, vulkan == JNI_TRUE);
}

JNIEXPORT jlong JNICALL JNI_FN(windowPtr)(JNIEnv *env, jobject thiz) {
    (void)env; (void)thiz;
    return (jlong)(intptr_t)g_window;
}

JNIEXPORT jstring JNICALL JNI_FN(driverName)(JNIEnv *env, jobject thiz) {
    (void)thiz;
    const char *driver = SDL_GetCurrentVideoDriver();
    return (*env)->NewStringUTF(env, driver ? driver : "");
}

JNIEXPORT jstring JNICALL JNI_FN(glVersion)(JNIEnv *env, jobject thiz) {
    (void)thiz;
    const unsigned char *v = p_glGetString ? p_glGetString(0x1F02) : NULL; /* GL_VERSION */
    return (*env)->NewStringUTF(env, v ? (const char *)v : "");
}

JNIEXPORT jstring JNICALL JNI_FN(glRenderer)(JNIEnv *env, jobject thiz) {
    (void)thiz;
    const unsigned char *v = p_glGetString ? p_glGetString(0x1F01) : NULL; /* GL_RENDERER */
    return (*env)->NewStringUTF(env, v ? (const char *)v : "");
}

JNIEXPORT jlong JNICALL JNI_FN(glProcAddress)(JNIEnv *env, jobject thiz) {
    (void)env; (void)thiz;
    return (jlong)(intptr_t)resolve_egl_get_proc();
}

JNIEXPORT jintArray JNICALL JNI_FN(drawableSize)(JNIEnv *env, jobject thiz) {
    (void)thiz;
    int w = 0, h = 0;
    if (g_window) {
        SDL_GL_GetDrawableSize(g_window, &w, &h);
        if (w <= 0 || h <= 0) SDL_GetWindowSize(g_window, &w, &h); /* Vulkan window */
    }
    jintArray out = (*env)->NewIntArray(env, 2);
    jint values[2] = {w, h};
    (*env)->SetIntArrayRegion(env, out, 0, 2, values);
    return out;
}

/* Item 9 section 5 / item 11: the env sink's writes (glibc setenv before
 * the host starts; GameEnv refuses later writes). */
JNIEXPORT void JNICALL JNI_FN(setEnv)(JNIEnv *env, jobject thiz, jstring key, jstring value) {
    (void)thiz;
    const char *k = (*env)->GetStringUTFChars(env, key, NULL);
    const char *v = value ? (*env)->GetStringUTFChars(env, value, NULL) : NULL;
    if (k) { if (v) setenv(k, v, 1); else unsetenv(k); }
    if (v) (*env)->ReleaseStringUTFChars(env, value, v);
    if (k) (*env)->ReleaseStringUTFChars(env, key, k);
}

/* Item 14 section 6: capability-probe facts that need no window: the SDL
 * video drivers compiled in, whether the Vulkan loader dlopens, and the
 * SDL version. Format: drivers=a,b;vulkanLoader=0|1;sdl=x.y.z */
JNIEXPORT jstring JNICALL JNI_FN(probeFacts)(JNIEnv *env, jobject thiz) {
    (void)thiz;
    char buf[1024];
    int n = snprintf(buf, sizeof buf, "drivers=");
    int count = SDL_GetNumVideoDrivers();
    for (int i = 0; i < count && n < (int)sizeof buf - 64; i++) {
        const char *driver = SDL_GetVideoDriver(i);
        if (driver) n += snprintf(buf + n, sizeof buf - n, "%s%s", i ? "," : "", driver);
    }
    void *vulkan = dlopen("libvulkan.so.1", RTLD_LAZY | RTLD_LOCAL);
    if (vulkan) dlclose(vulkan);
    SDL_version version;
    SDL_GetVersion(&version);
    snprintf(buf + n, sizeof buf - n, ";vulkanLoader=%d;sdl=%d.%d.%d",
             vulkan ? 1 : 0, version.major, version.minor, version.patch);
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT jint JNICALL JNI_FN(refreshHz)(JNIEnv *env, jobject thiz) {
    (void)env; (void)thiz;
    SDL_DisplayMode mode;
    if (SDL_GetCurrentDisplayMode(0, &mode) == 0 && mode.refresh_rate > 0)
        return mode.refresh_rate;
    return 0;
}

/* Item 11 section 11: the panel's modes at its size, flattened
 * [w, h, hz, ...] (SDL_GetDisplayMode list on KMSDRM; desktop drivers
 * list theirs too). ScreenModes reads them; a one-mode panel lists one. */
JNIEXPORT jintArray JNICALL JNI_FN(displayModes)(JNIEnv *env, jobject thiz) {
    (void)thiz;
    int count = SDL_GetNumDisplayModes(0);
    if (count < 0) count = 0;
    jintArray out = (*env)->NewIntArray(env, count * 3);
    for (int i = 0; i < count; i++) {
        SDL_DisplayMode mode;
        jint values[3] = {0, 0, 0};
        if (SDL_GetDisplayMode(0, i, &mode) == 0) {
            values[0] = mode.w; values[1] = mode.h; values[2] = mode.refresh_rate;
        }
        (*env)->SetIntArrayRegion(env, out, i * 3, 3, values);
    }
    return out;
}

/* Ask SDL for this exact mode (game mode's topMode, item 11 section 11).
 * False when SDL/the driver refuses; the current mode then stays. */
JNIEXPORT jboolean JNICALL JNI_FN(setDisplayMode)(JNIEnv *env, jobject thiz,
                                                  jint w, jint h, jint hz) {
    (void)env; (void)thiz;
    if (!g_window) return JNI_FALSE;
    SDL_DisplayMode want;
    memset(&want, 0, sizeof want);
    want.w = w; want.h = h; want.refresh_rate = hz;
    SDL_DisplayMode got;
    if (!SDL_GetClosestDisplayMode(0, &want, &got)) return JNI_FALSE;
    if (got.w != w || got.h != h || got.refresh_rate != hz) return JNI_FALSE;
    return SDL_SetWindowDisplayMode(g_window, &got) == 0 ? JNI_TRUE : JNI_FALSE;
}

/* Item 11 section 1: can a Vulkan swapchain be shown on this display?
 * SDL2's KMSDRM needs an ICD with VK_KHR_display; desktop drivers need
 * VK_KHR_surface plus their platform extension. Read from the loader's
 * instance extensions (dlopen, no link dependency): true when the loader
 * lists VK_KHR_display, or VK_KHR_surface with a platform surface. */
JNIEXPORT jboolean JNICALL JNI_FN(vulkanSurface)(JNIEnv *env, jobject thiz) {
    (void)env; (void)thiz;
    void *vk = dlopen("libvulkan.so.1", RTLD_NOW);
    if (!vk) vk = dlopen("libvulkan.so", RTLD_NOW);
    if (!vk) return JNI_FALSE;
    typedef struct { char extensionName[256]; uint32_t specVersion; } ext_t;
    typedef int (*enum_fn)(const char *, uint32_t *, ext_t *);
    enum_fn enumerate = (enum_fn)dlsym(vk, "vkEnumerateInstanceExtensionProperties");
    jboolean ok = JNI_FALSE;
    if (enumerate) {
        uint32_t n = 0;
        if (enumerate(NULL, &n, NULL) == 0 && n) {
            ext_t *exts = calloc(n, sizeof(ext_t));
            if (exts && enumerate(NULL, &n, exts) == 0) {
                int surface = 0, platform = 0;
                for (uint32_t i = 0; i < n; i++) {
                    const char *name = exts[i].extensionName;
                    if (strcmp(name, "VK_KHR_display") == 0) ok = JNI_TRUE;
                    else if (strcmp(name, "VK_KHR_surface") == 0) surface = 1;
                    else if (strcmp(name, "VK_KHR_wayland_surface") == 0 ||
                             strcmp(name, "VK_KHR_xcb_surface") == 0 ||
                             strcmp(name, "VK_KHR_xlib_surface") == 0) platform = 1;
                }
                if (surface && platform) ok = JNI_TRUE;
            }
            free(exts);
        }
    }
    dlclose(vk);
    return ok;
}

/* Panel orientation from the DRM connector property (design section 5).
 * SDL's KMSDRM window info carries the DRM fd; libdrm is dlopen'd so the
 * shim still loads on images where it is named differently. Returns
 * 0/90/180/270, or -1 when unknown (desktop drivers, no property). */
JNIEXPORT jint JNICALL JNI_FN(panelRotation)(JNIEnv *env, jobject thiz) {
    (void)env; (void)thiz;
#if defined(SDL_VIDEO_DRIVER_KMSDRM) && SDL_VERSION_ATLEAST(2, 26, 0)
    if (!g_window) return -1;
    SDL_SysWMinfo info;
    SDL_VERSION(&info.version);
    if (!SDL_GetWindowWMInfo(g_window, &info)) return -1;
    if (info.subsystem != SDL_SYSWM_KMSDRM) return -1;
    int fd = info.info.kmsdrm.drm_fd;
    if (fd < 0) return -1;

    void *drm = dlopen("libdrm.so.2", RTLD_NOW);
    if (!drm) return -1;
    typedef struct { uint32_t count_connectors; uint32_t *connectors; } res_t;
    typedef struct { uint32_t count_props; uint32_t *props; uint64_t *prop_values; } props_t;
    typedef struct { char name[32]; } prop_t;
    res_t *(*get_resources)(int) = dlsym(drm, "drmModeGetResources");
    props_t *(*get_props)(int, uint32_t, uint32_t) = dlsym(drm, "drmModeObjectGetProperties");
    prop_t *(*get_prop)(int, uint32_t) = dlsym(drm, "drmModeGetProperty");
    void (*free_resources)(res_t *) = dlsym(drm, "drmModeFreeResources");
    void (*free_props)(props_t *) = dlsym(drm, "drmModeFreeObjectProperties");
    void (*free_prop)(prop_t *) = dlsym(drm, "drmModeFreeProperty");
    if (!get_resources || !get_props || !get_prop) { dlclose(drm); return -1; }

    jint rotation = -1;
    res_t *res = get_resources(fd);
    if (res) {
        for (uint32_t c = 0; c < res->count_connectors && rotation < 0; c++) {
            props_t *props = get_props(fd, res->connectors[c], 0xc0c0c0c0 /* DRM_MODE_OBJECT_CONNECTOR */);
            if (!props) continue;
            for (uint32_t i = 0; i < props->count_props; i++) {
                prop_t *prop = get_prop(fd, props->props[i]);
                if (prop && strcmp(prop->name, "panel orientation") == 0) {
                    /* Enum values: Normal, Upside Down, Left Side Up, Right Side Up. */
                    switch (props->prop_values[i]) {
                        case 0: rotation = 0; break;
                        case 1: rotation = 180; break;
                        case 2: rotation = 90; break;
                        case 3: rotation = 270; break;
                        default: break;
                    }
                }
                if (prop && free_prop) free_prop(prop);
                if (rotation >= 0) break;
            }
            if (free_props) free_props(props);
        }
        if (free_resources) free_resources(res);
    }
    dlclose(drm);
    return rotation;
#else
    (void)env; (void)thiz;
    return -1;
#endif
}

/* Event kinds; must match EventKind in Sdl.kt. */
enum { EV_QUIT = 4, EV_WAKE = 5,
       EV_AUDIO_REMOVED = 8, EV_AUDIO_ADDED = 9, EV_FOCUS_LOST = 10 };

JNIEXPORT jint JNICALL JNI_FN(waitEvents)(JNIEnv *env, jobject thiz, jint timeout_ms, jobject out) {
    (void)thiz;
    int32_t *records = (int32_t *)(*env)->GetDirectBufferAddress(env, out);
    jlong capacity = (*env)->GetDirectBufferCapacity(env, out);
    if (!records || capacity < 16) return 0;
    int max_records = (int)(capacity / 16);
    int count = 0;

    SDL_Event event;
    int have = (timeout_ms < 0) ? SDL_WaitEvent(&event)
                                : SDL_WaitEventTimeout(&event, timeout_ms);
    while (have) {
        int32_t kind = 0, code = 0, value = 0, pad = 0;
        switch (event.type) {
            case SDL_QUIT: kind = EV_QUIT; break;
            case SDL_WINDOWEVENT:
                if (event.window.event == SDL_WINDOWEVENT_FOCUS_LOST ||
                    event.window.event == SDL_WINDOWEVENT_MINIMIZED ||
                    event.window.event == SDL_WINDOWEVENT_HIDDEN)
                    kind = EV_FOCUS_LOST;
                break;
            case SDL_APP_WILLENTERBACKGROUND:
                kind = EV_FOCUS_LOST; break;
            /* SDL controller/keyboard/mouse/touch events fall through and
             * are drained/ignored: evdev is the input source (item 5). */
            case SDL_AUDIODEVICEREMOVED:
                kind = EV_AUDIO_REMOVED; code = (int)event.adevice.which;
                value = event.adevice.iscapture; break;
            case SDL_AUDIODEVICEADDED:
                kind = EV_AUDIO_ADDED; code = (int)event.adevice.which;
                value = event.adevice.iscapture; break;
            default:
                if (event.type == g_wake_event) kind = EV_WAKE;
                break;
        }
        if (kind != 0 && count < max_records) {
            records[count * 4 + 0] = kind;
            records[count * 4 + 1] = code;
            records[count * 4 + 2] = value;
            records[count * 4 + 3] = pad;
            count++;
        }
        if (count >= max_records) break;
        have = SDL_PollEvent(&event);
    }
    return count;
}

JNIEXPORT void JNICALL JNI_FN(wake)(JNIEnv *env, jobject thiz) {
    (void)env; (void)thiz;
    SDL_Event event;
    SDL_memset(&event, 0, sizeof event);
    event.type = g_wake_event;
    SDL_PushEvent(&event);
}

JNIEXPORT jlong JNICALL JNI_FN(swap)(JNIEnv *env, jobject thiz) {
    (void)env; (void)thiz;
    long long start = now_us();
    if (g_window) SDL_GL_SwapWindow(g_window);
    return (jlong)(now_us() - start);
}

JNIEXPORT void JNICALL JNI_FN(setSwapInterval)(JNIEnv *env, jobject thiz, jint n) {
    (void)env; (void)thiz;
    SDL_GL_SetSwapInterval(n);
}

/* One textured quad, for the raster upload and the rotation pass. The
 * matrix rotates the logical image into the panel: rotation is how far
 * the panel is turned from landscape, so the image turns the other way. */
static int ensure_quad_program(void) {
    if (g_quad_program) return 1;
    const char *vs_src =
        "attribute vec2 pos; attribute vec2 uv; varying vec2 v_uv;"
        "uniform mat4 m;"
        "void main() { v_uv = uv; gl_Position = m * vec4(pos, 0.0, 1.0); }";
    const char *fs_src =
        "precision mediump float; varying vec2 v_uv; uniform sampler2D tex;"
        "void main() { gl_FragColor = texture2D(tex, v_uv); }";
    GLuint vs = p_glCreateShader(0x8B31); /* GL_VERTEX_SHADER */
    GLuint fs = p_glCreateShader(0x8B30); /* GL_FRAGMENT_SHADER */
    p_glShaderSource(vs, 1, &vs_src, NULL);
    p_glCompileShader(vs);
    p_glShaderSource(fs, 1, &fs_src, NULL);
    p_glCompileShader(fs);
    g_quad_program = p_glCreateProgram();
    p_glAttachShader(g_quad_program, vs);
    p_glAttachShader(g_quad_program, fs);
    p_glLinkProgram(g_quad_program);
    return g_quad_program != 0;
}

static void draw_quad(GLuint texture, int rotation, int flip_y) {
    if (!ensure_quad_program()) return;
    int w = 0, h = 0;
    SDL_GL_GetDrawableSize(g_window, &w, &h);
    p_glBindFramebuffer(GL_FRAMEBUFFER, 0);
    p_glViewport(0, 0, w, h);
    p_glDisable(GL_BLEND);
    p_glDisable(GL_DEPTH_TEST);
    p_glDisable(GL_STENCIL_TEST);
    p_glDisable(GL_SCISSOR_TEST);
    p_glClearColor(0.f, 0.f, 0.f, 1.f);
    p_glClear(GL_COLOR_BUFFER_BIT);
    p_glUseProgram(g_quad_program);
    p_glBindTexture(GL_TEXTURE_2D, texture);
    p_glUniform1i(p_glGetUniformLocation(g_quad_program, "tex"), 0);

    /* Column-major rotation about z. */
    GLfloat m[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    switch (rotation) {
        case 90:  m[0] = 0; m[1] = 1; m[4] = -1; m[5] = 0; break;
        case 180: m[0] = -1; m[5] = -1; break;
        case 270: m[0] = 0; m[1] = -1; m[4] = 1; m[5] = 0; break;
        default: break;
    }
    p_glUniformMatrix4fv(p_glGetUniformLocation(g_quad_program, "m"), 1, GL_FALSE, m);

    float v0 = flip_y ? 1.f : 0.f, v1 = flip_y ? 0.f : 1.f;
    /* pos.xy, uv.xy per vertex, triangle strip. */
    GLfloat verts[] = {
        -1.f, -1.f, 0.f, v0,
         1.f, -1.f, 1.f, v0,
        -1.f,  1.f, 0.f, v1,
         1.f,  1.f, 1.f, v1,
    };
    GLint pos = p_glGetAttribLocation(g_quad_program, "pos");
    GLint uv = p_glGetAttribLocation(g_quad_program, "uv");
    p_glEnableVertexAttribArray((GLuint)pos);
    p_glEnableVertexAttribArray((GLuint)uv);
    p_glVertexAttribPointer((GLuint)pos, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), verts);
    p_glVertexAttribPointer((GLuint)uv, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), verts + 2);
    p_glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    p_glDisableVertexAttribArray((GLuint)pos);
    p_glDisableVertexAttribArray((GLuint)uv);
}

JNIEXPORT void JNICALL JNI_FN(blitRgba)(JNIEnv *env, jobject thiz, jobject buffer,
                                        jint width, jint height, jint rotation) {
    (void)thiz;
    void *pixels = (*env)->GetDirectBufferAddress(env, buffer);
    if (!pixels) return;
    if (!g_raster_texture) {
        p_glGenTextures(1, &g_raster_texture);
        p_glBindTexture(GL_TEXTURE_2D, g_raster_texture);
        p_glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        p_glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        p_glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        p_glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        g_raster_w = 0; g_raster_h = 0;
    }
    p_glBindTexture(GL_TEXTURE_2D, g_raster_texture);
    if (g_raster_w != width || g_raster_h != height) {
        p_glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0,
                       GL_RGBA, GL_UNSIGNED_BYTE, pixels);
        g_raster_w = width; g_raster_h = height;
    } else {
        p_glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height,
                          GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    }
    /* CPU rows are top-down; GL uv origin is bottom-left. */
    draw_quad(g_raster_texture, rotation, 1);
}

JNIEXPORT jintArray JNICALL JNI_FN(createFbo)(JNIEnv *env, jobject thiz, jint width, jint height) {
    (void)thiz;
    GLuint texture = 0, fbo = 0, depth_stencil = 0;
    p_glGenTextures(1, &texture);
    p_glBindTexture(GL_TEXTURE_2D, texture);
    p_glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    p_glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    p_glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    p_glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    p_glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0,
                   GL_RGBA, GL_UNSIGNED_BYTE, NULL);
    p_glGenFramebuffers(1, &fbo);
    p_glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    p_glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
    /* Skia needs stencil 8 on its render target. */
    p_glGenRenderbuffers(1, &depth_stencil);
    p_glBindRenderbuffer(GL_RENDERBUFFER, depth_stencil);
    p_glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, width, height);
    p_glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT,
                                GL_RENDERBUFFER, depth_stencil);
    p_glBindFramebuffer(GL_FRAMEBUFFER, 0);
    jintArray out = (*env)->NewIntArray(env, 3);
    jint values[3] = {(jint)texture, (jint)fbo, (jint)depth_stencil};
    (*env)->SetIntArrayRegion(env, out, 0, 3, values);
    return out;
}

JNIEXPORT void JNICALL JNI_FN(deleteFbo)(JNIEnv *env, jobject thiz, jint texture, jint fbo,
                                         jint depth_stencil) {
    (void)env; (void)thiz;
    GLuint t = (GLuint)texture, f = (GLuint)fbo, d = (GLuint)depth_stencil;
    if (f) p_glDeleteFramebuffers(1, &f);
    if (d) p_glDeleteRenderbuffers(1, &d);
    if (t) p_glDeleteTextures(1, &t);
}

JNIEXPORT void JNICALL JNI_FN(drawTexture)(JNIEnv *env, jobject thiz, jint texture, jint rotation) {
    (void)env; (void)thiz;
    /* Skia rendered with a bottom-left origin into the FBO. */
    draw_quad((GLuint)texture, rotation, 0);
}

JNIEXPORT void JNICALL JNI_FN(readPixels)(JNIEnv *env, jobject thiz, jobject buffer,
                                          jint width, jint height, jint fbo) {
    (void)thiz;
    void *pixels = (*env)->GetDirectBufferAddress(env, buffer);
    if (!pixels || !p_glReadPixels) return;
    p_glBindFramebuffer(GL_FRAMEBUFFER, (GLuint)fbo);
    p_glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
}

JNIEXPORT void JNICALL JNI_FN(close)(JNIEnv *env, jobject thiz) {
    (void)env; (void)thiz;
    /* Teardown order (design section 9): context, window (SDL restores
     * the CRTC and drops DRM master), SDL_Quit. Skia is already closed. */
    if (g_raster_texture) { p_glDeleteTextures(1, &g_raster_texture); g_raster_texture = 0; }
    if (g_context) { SDL_GL_DeleteContext(g_context); g_context = NULL; }
    if (g_window) { SDL_DestroyWindow(g_window); g_window = NULL; }
    SDL_Quit();
}

/* ---- Item 13: system services shim calls (all dlopen, graceful absence) ---- */

/* The connector driving the current drawable ("HDMI-A-1", "eDP-1", ...),
 * or null when it cannot be told (desktop driver, no libdrm, several
 * connected connectors and none matches the drawable size). The active
 * connector is the connected one whose encoder's CRTC mode matches the
 * drawable (either orientation: a turned panel's drawable is swapped);
 * a single connected connector is taken as-is. */
JNIEXPORT jstring JNICALL JNI_FN(displayConnector)(JNIEnv *env, jobject thiz,
                                                   jint width, jint height) {
    (void)thiz;
#if defined(SDL_VIDEO_DRIVER_KMSDRM) && SDL_VERSION_ATLEAST(2, 26, 0)
    if (!g_window) return NULL;
    SDL_SysWMinfo info;
    SDL_VERSION(&info.version);
    if (!SDL_GetWindowWMInfo(g_window, &info)) return NULL;
    if (info.subsystem != SDL_SYSWM_KMSDRM) return NULL;
    int fd = info.info.kmsdrm.drm_fd;
    if (fd < 0) return NULL;
    void *drm = dlopen("libdrm.so.2", RTLD_NOW);
    if (!drm) return NULL;
    typedef struct {
        uint32_t connector_id, encoder_id, connector_type, connector_type_id;
        uint32_t connection, mm_width, mm_height, subpixel;
        int count_modes; void *modes;
        int count_props; uint32_t *props; uint64_t *prop_values;
        int count_encoders; uint32_t *encoders;
    } connector_t;
    typedef struct {
        uint32_t encoder_id, encoder_type, crtc_id, possible_crtcs, possible_clones;
    } encoder_t;
    typedef struct {
        uint32_t crtc_id, buffer_id, x, y, width, height;
        int mode_valid; char mode[64];
        int gamma_size;
    } crtc_t;
    typedef struct { uint32_t count_connectors; uint32_t *connectors; } res_t;
    res_t *(*get_resources)(int) = dlsym(drm, "drmModeGetResources");
    connector_t *(*get_connector)(int, uint32_t) = dlsym(drm, "drmModeGetConnector");
    encoder_t *(*get_encoder)(int, uint32_t) = dlsym(drm, "drmModeGetEncoder");
    crtc_t *(*get_crtc)(int, uint32_t) = dlsym(drm, "drmModeGetCrtc");
    void (*free_resources)(res_t *) = dlsym(drm, "drmModeFreeResources");
    void (*free_connector)(connector_t *) = dlsym(drm, "drmModeFreeConnector");
    void (*free_encoder)(encoder_t *) = dlsym(drm, "drmModeFreeEncoder");
    void (*free_crtc)(crtc_t *) = dlsym(drm, "drmModeFreeCrtc");
    static const char *type_names[] = {
        "Unknown", "VGA", "DVI-I", "DVI-D", "DVI-A", "Composite", "SVIDEO",
        "LVDS", "Component", "DIN", "DP", "HDMI-A", "HDMI-B", "TV", "eDP",
        "Virtual", "DSI", "DPI", "Writeback", "SPI", "USB",
    };
    char found[64] = "";
    char only[64] = "";
    int connected = 0;
    res_t *res = get_resources ? get_resources(fd) : NULL;
    if (res && get_connector) {
        for (uint32_t c = 0; c < res->count_connectors && !found[0]; c++) {
            connector_t *conn = get_connector(fd, res->connectors[c]);
            if (!conn) continue;
            if (conn->connection == 1 /* DRM_MODE_CONNECTED */) {
                const char *type = conn->connector_type <
                        sizeof(type_names) / sizeof(type_names[0])
                    ? type_names[conn->connector_type] : "Unknown";
                char name[64];
                snprintf(name, sizeof name, "%s-%u", type, conn->connector_type_id);
                connected++;
                snprintf(only, sizeof only, "%s", name);
                if (conn->encoder_id && get_encoder && get_crtc) {
                    encoder_t *enc = get_encoder(fd, conn->encoder_id);
                    if (enc && enc->crtc_id) {
                        crtc_t *crtc = get_crtc(fd, enc->crtc_id);
                        if (crtc && (((int)crtc->width == width && (int)crtc->height == height) ||
                                     ((int)crtc->width == height && (int)crtc->height == width)))
                            snprintf(found, sizeof found, "%s", name);
                        if (crtc && free_crtc) free_crtc(crtc);
                    }
                    if (enc && free_encoder) free_encoder(enc);
                }
            }
            if (free_connector) free_connector(conn);
        }
    }
    if (res && free_resources) free_resources(res);
    dlclose(drm);
    const char *name = found[0] ? found : connected == 1 ? only : NULL;
    return name ? (*env)->NewStringUTF(env, name) : NULL;
#else
    (void)env; (void)width; (void)height;
    return NULL;
#endif
}

/* Item 13 section 5 (opt-in JOEY64_SYSTEM_KEYS=joey64 only; the Kotlin side
 * never calls this otherwise): step the ALSA Master (or first playback
 * volume element) by delta_percent of its range. Returns the new percent
 * 0..100, or -1 when there is no mixer/element (libasound dlopen'd). */
JNIEXPORT jint JNICALL JNI_FN(alsaStepVolume)(JNIEnv *env, jobject thiz, jint delta_percent) {
    (void)env; (void)thiz;
    void *asound = dlopen("libasound.so.2", RTLD_NOW);
    if (!asound) return -1;
    typedef struct snd_mixer snd_mixer_t;
    typedef struct snd_mixer_elem snd_mixer_elem_t;
    int (*mixer_open)(snd_mixer_t **, int) = dlsym(asound, "snd_mixer_open");
    int (*mixer_attach)(snd_mixer_t *, const char *) = dlsym(asound, "snd_mixer_attach");
    int (*selem_register)(snd_mixer_t *, void *, void *) = dlsym(asound, "snd_mixer_selem_register");
    int (*mixer_load)(snd_mixer_t *) = dlsym(asound, "snd_mixer_load");
    snd_mixer_elem_t *(*first_elem)(snd_mixer_t *) = dlsym(asound, "snd_mixer_first_elem");
    snd_mixer_elem_t *(*elem_next)(snd_mixer_elem_t *) = dlsym(asound, "snd_mixer_elem_next");
    int (*is_active)(snd_mixer_elem_t *) = dlsym(asound, "snd_mixer_selem_is_active");
    const char *(*get_name)(snd_mixer_elem_t *) = dlsym(asound, "snd_mixer_selem_get_name");
    int (*has_volume)(snd_mixer_elem_t *) = dlsym(asound, "snd_mixer_selem_has_playback_volume");
    int (*get_range)(snd_mixer_elem_t *, long *, long *) =
        dlsym(asound, "snd_mixer_selem_get_playback_volume_range");
    int (*get_volume)(snd_mixer_elem_t *, int, long *) =
        dlsym(asound, "snd_mixer_selem_get_playback_volume");
    int (*set_volume_all)(snd_mixer_elem_t *, long) =
        dlsym(asound, "snd_mixer_selem_set_playback_volume_all");
    int (*mixer_close)(snd_mixer_t *) = dlsym(asound, "snd_mixer_close");
    jint result = -1;
    snd_mixer_t *mixer = NULL;
    if (mixer_open && mixer_attach && selem_register && mixer_load && first_elem &&
        elem_next && has_volume && get_range && get_volume && set_volume_all &&
        mixer_open(&mixer, 0) == 0 && mixer_attach(mixer, "default") == 0 &&
        selem_register(mixer, NULL, NULL) == 0 && mixer_load(mixer) == 0) {
        snd_mixer_elem_t *chosen = NULL;
        for (snd_mixer_elem_t *e = first_elem(mixer); e; e = elem_next(e)) {
            if (!has_volume(e)) continue;
            if (is_active && !is_active(e)) continue;
            if (!chosen) chosen = e;
            if (get_name && strcmp(get_name(e), "Master") == 0) { chosen = e; break; }
        }
        if (chosen) {
            long min = 0, max = 0, value = 0;
            if (get_range(chosen, &min, &max) == 0 && max > min &&
                get_volume(chosen, 0 /* SND_MIXER_SCHN_FRONT_LEFT */, &value) == 0) {
                long step = (max - min) * delta_percent / 100;
                if (step == 0) step = delta_percent > 0 ? 1 : -1;
                long next = value + step;
                if (next < min) next = min;
                if (next > max) next = max;
                if (set_volume_all(chosen, next) == 0)
                    result = (jint)((next - min) * 100 / (max - min));
            }
        }
    }
    if (mixer && mixer_close) mixer_close(mixer);
    dlclose(asound);
    return result;
}

/* Item 13 section 4: logind's PrepareForSleep over sd-bus (dlopen
 * libsystemd.so.0), where logind exists. A thread waits on the bus and
 * records 1 (about to sleep) / 2 (resumed); Kotlin polls. No logind or
 * no libsystemd: start returns false and poll returns -1. thimsy-os has
 * no logind, so there resume is the uptime-gap check alone. */
#include <pthread.h>
#include <stdatomic.h>
static atomic_int g_sleep_event = 0; /* 0 none, 1 sleep, 2 wake */
static atomic_int g_sleep_state = 0; /* 0 not started, 1 running, -1 unavailable */

typedef struct sd_bus sd_bus_t;
typedef struct sd_bus_message sd_bus_message_t;
typedef struct sd_bus_error sd_bus_error_t;
static int (*p_sd_bus_message_read)(sd_bus_message_t *, const char *, ...);

static int prepare_for_sleep_cb(sd_bus_message_t *msg, void *userdata, sd_bus_error_t *error) {
    (void)userdata; (void)error;
    int sleeping = 0;
    if (p_sd_bus_message_read && p_sd_bus_message_read(msg, "b", &sleeping) >= 0)
        atomic_store(&g_sleep_event, sleeping ? 1 : 2);
    return 0;
}

static void *prepare_for_sleep_thread(void *arg) {
    (void)arg;
    void *systemd = dlopen("libsystemd.so.0", RTLD_NOW);
    if (!systemd) { atomic_store(&g_sleep_state, -1); return NULL; }
    int (*default_system)(sd_bus_t **) = dlsym(systemd, "sd_bus_default_system");
    int (*add_match)(sd_bus_t *, void *, const char *,
                     int (*)(sd_bus_message_t *, void *, sd_bus_error_t *), void *) =
        dlsym(systemd, "sd_bus_add_match");
    int (*process)(sd_bus_t *, sd_bus_message_t **) = dlsym(systemd, "sd_bus_process");
    int (*wait)(sd_bus_t *, uint64_t) = dlsym(systemd, "sd_bus_wait");
    p_sd_bus_message_read = dlsym(systemd, "sd_bus_message_read");
    sd_bus_t *bus = NULL;
    if (!default_system || !add_match || !process || !wait || !p_sd_bus_message_read ||
        default_system(&bus) < 0 || !bus ||
        add_match(bus, NULL,
                  "type='signal',interface='org.freedesktop.login1.Manager',"
                  "member='PrepareForSleep',path='/org/freedesktop/login1'",
                  prepare_for_sleep_cb, NULL) < 0) {
        atomic_store(&g_sleep_state, -1);
        return NULL;
    }
    atomic_store(&g_sleep_state, 1);
    for (;;) {
        int r = process(bus, NULL);
        if (r < 0) break;
        if (r == 0 && wait(bus, 1000000) < 0) break;
    }
    atomic_store(&g_sleep_state, -1);
    return NULL;
}

JNIEXPORT jboolean JNICALL JNI_FN(prepareForSleepStart)(JNIEnv *env, jobject thiz) {
    (void)env; (void)thiz;
    int expected = 0;
    if (!atomic_compare_exchange_strong(&g_sleep_state, &expected, 2)) {
        return atomic_load(&g_sleep_state) >= 0 ? JNI_TRUE : JNI_FALSE;
    }
    pthread_t thread;
    if (pthread_create(&thread, NULL, prepare_for_sleep_thread, NULL) != 0) {
        atomic_store(&g_sleep_state, -1);
        return JNI_FALSE;
    }
    pthread_detach(thread);
    return JNI_TRUE;
}

/* -1 unavailable, 0 no event, 1 about to sleep, 2 resumed. */
JNIEXPORT jint JNICALL JNI_FN(prepareForSleepPoll)(JNIEnv *env, jobject thiz) {
    (void)env; (void)thiz;
    if (atomic_load(&g_sleep_state) < 0) return -1;
    return atomic_exchange(&g_sleep_event, 0);
}
