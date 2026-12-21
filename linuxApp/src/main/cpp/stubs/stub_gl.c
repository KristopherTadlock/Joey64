/* Stub libGL.so.1 for GLES-only handheld images (design section 3).
 *
 * libskiko-linux-*.so has a hard DT_NEEDED on libGL.so.1 and references
 * a handful of gl* entry points directly, plus glX* for context work.
 * On a KMS image there is no libGL: this stub satisfies the loader,
 * forwards the gl* names to the GLES implementation through
 * eglGetProcAddress, and answers glXGetProcAddress the same way (which
 * is how Skia assembles its GL interface -- see shell_jni.c). The other
 * glX* calls report failure: no X11 context is ever created, SDL's EGL
 * context is already current.
 *
 * The supervisor only puts stubs/ on the library path when the system
 * libGL is missing (or JOEY64_FORCE_STUBS=1, for host verification).
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <stddef.h>

typedef void *(*egl_get_proc_fn)(const char *);

static egl_get_proc_fn egl_get_proc(void) {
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
    egl_get_proc_fn fn = egl_get_proc();
    return fn ? fn((const char *)name) : NULL;
}
void *glXGetProcAddressARB(const unsigned char *name) {
    return glXGetProcAddress(name);
}

/* No GLX context exists; Skia only asks whether one is current. */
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

/* Direct gl* references, forwarded to GLES. Signatures are the GLES
 * ones; every name here exists in GLES 3.0. */
#define FWD(ret, name, args, call)                                            \
    ret name args {                                                           \
        static ret (*fn) args;                                                \
        if (!fn) {                                                            \
            egl_get_proc_fn get = egl_get_proc();                             \
            fn = get ? (ret (*) args)get(#name) : NULL;                       \
        }                                                                     \
        return fn ? fn call : (ret)0;                                         \
    }
#define FWDV(name, args, call)                                                \
    void name args {                                                          \
        static void (*fn) args;                                               \
        if (!fn) {                                                            \
            egl_get_proc_fn get = egl_get_proc();                             \
            fn = get ? (void (*) args)get(#name) : NULL;                     \
        }                                                                     \
        if (fn) fn call;                                                      \
    }

typedef unsigned int GLenum;
typedef unsigned int GLuint;
typedef int GLint;
typedef int GLsizei;

FWDV(glBindFramebuffer, (GLenum target, GLuint framebuffer), (target, framebuffer))
FWDV(glBindTexture, (GLenum target, GLuint texture), (target, texture))
FWDV(glDeleteFramebuffers, (GLsizei n, const GLuint *framebuffers), (n, framebuffers))
FWDV(glDeleteTextures, (GLsizei n, const GLuint *textures), (n, textures))
FWDV(glFinish, (void), ())
FWDV(glFramebufferTexture2D,
     (GLenum target, GLenum attachment, GLenum textarget, GLuint texture, GLint level),
     (target, attachment, textarget, texture, level))
FWDV(glGenFramebuffers, (GLsizei n, GLuint *framebuffers), (n, framebuffers))
FWDV(glGenTextures, (GLsizei n, GLuint *textures), (n, textures))
FWDV(glGetIntegerv, (GLenum pname, GLint *data), (pname, data))
FWD(const unsigned char *, glGetString, (GLenum name), (name))
FWDV(glTexImage2D,
     (GLenum target, GLint level, GLint internalformat, GLsizei width, GLsizei height,
      GLint border, GLenum format, GLenum type, const void *pixels),
     (target, level, internalformat, width, height, border, format, type, pixels))
