// stats=1: how often a frame each GL call and driver ioctl comes, and what it costs on the calling thread
#include <errno.h>
#include <stdarg.h>
#include <sys/syscall.h>
static int counting; struct cnt { const char* n; double ms; unsigned long c; }; static struct cnt cnts[96]; static int ncnts;
static double now(void);
static void cadd(struct cnt* c, double t) { c->ms += now() - t; c->c++; }
#define W(ret, name, args, call) __attribute__((visibility("default"))) ret name args { static ret (*f) args; static struct cnt* c; \
    if (!f) { f = (void*)eglGetProcAddress(#name); if (!f || (void*)f == (void*)name) f = (void*)dlsym(RTLD_NEXT, #name); c = &cnts[ncnts++]; c->n = #name; } \
    if (!counting) { f call; return; } double t = now(); f call; cadd(c, t); }
W(void, glTexImage2D, (GLenum a, GLint b, GLint c_, GLsizei d, GLsizei e, GLint g, GLenum h, GLenum i, const void* j), (a, b, c_, d, e, g, h, i, j))
W(void, glTexSubImage2D, (GLenum a, GLint b, GLint c_, GLint d, GLsizei e, GLsizei g, GLenum h, GLenum i, const void* j), (a, b, c_, d, e, g, h, i, j))
W(void, glTexStorage2D, (GLenum a, GLsizei b, GLenum c_, GLsizei d, GLsizei e), (a, b, c_, d, e))
W(void, glDrawArrays, (GLenum a, GLint b, GLsizei c_), (a, b, c_))
W(void, glDrawElements, (GLenum a, GLsizei b, GLenum c_, const void* d), (a, b, c_, d))
W(void, glDrawRangeElementsBaseVertex, (GLenum a, GLuint b, GLuint c_, GLsizei d, GLenum e, const void* g, GLint h), (a, b, c_, d, e, g, h))
W(void, glDrawElementsBaseVertex, (GLenum a, GLsizei d, GLenum e, const void* g, GLint h), (a, d, e, g, h))
W(void, glReadPixels, (GLint a, GLint b, GLsizei c_, GLsizei d, GLenum e, GLenum g, void* h), (a, b, c_, d, e, g, h))
W(void, glBufferData, (GLenum a, GLsizeiptr b, const void* c_, GLenum d), (a, b, c_, d))
W(void, glBufferSubData, (GLenum a, GLintptr b, GLsizeiptr c_, const void* d), (a, b, c_, d))
W(void, glUseProgram, (GLuint a), (a))
W(void, glBindTexture, (GLenum a, GLuint b), (a, b))
W(void, glBindFramebuffer, (GLenum a, GLuint b), (a, b))
W(void, glBlitFramebuffer, (GLint a, GLint b, GLint c_, GLint d, GLint e, GLint g, GLint h, GLint i, GLbitfield j, GLenum k), (a, b, c_, d, e, g, h, i, j, k))
W(void, glCopyTexSubImage2D, (GLenum a, GLint b, GLint c_, GLint d, GLint e, GLint g, GLsizei h, GLsizei i), (a, b, c_, d, e, g, h, i))
W(void, glCopyTexImage2D, (GLenum a, GLint b, GLenum c_, GLint d, GLint e, GLsizei g, GLsizei h, GLint i), (a, b, c_, d, e, g, h, i))
W(void, glClear, (GLbitfield a), (a))
W(void, glLinkProgram, (GLuint a), (a))
W(void, glCompileShader, (GLuint a), (a))
W(void, glDeleteTextures, (GLsizei a, const GLuint* b), (a, b))
W(void, glUniform4f, (GLint a, GLfloat b, GLfloat c_, GLfloat d, GLfloat e), (a, b, c_, d, e))
W(void, glUniform4fv, (GLint a, GLsizei b, const GLfloat* c_), (a, b, c_))
W(void, glTexParameteri, (GLenum a, GLenum b, GLint c_), (a, b, c_))
W(void, glVertexAttribPointer, (GLuint a, GLint b, GLenum c_, GLboolean d, GLsizei e, const void* g), (a, b, c_, d, e, g))
W(void, glFinish, (void), ())
W(void, glFlush, (void), ())
static struct cnt io[64];
__attribute__((visibility("default"))) int ioctl(int fd, unsigned long req, ...) {
    va_list a; va_start(a, req); void* p = va_arg(a, void*); va_end(a); double t = counting ? now() : 0;
    int r = syscall(SYS_ioctl, fd, req, p); if (counting) { int e = errno; cadd(&io[(req & 0xff) >= 0x40 ? (req & 0xff) - 0x40 : 63], t); errno = e; } return r;
}
static void* counted(const char* n) { if (strncmp(n, "gl", 2)) return NULL; return dlsym(RTLD_DEFAULT, n); }
static void cntout(int frames) {
    static const char* pn[] = { "SUBMIT", "WAIT_BO", "CREATE_BO", "MMAP_BO", "GET_PARAM", "GET_BO_OFFSET", "PERFCNT", "PERFCNT", "MADVISE" };
    for (int i = 0; i < ncnts; i++) if (cnts[i].c) printf("  %-30s %7.1f a frame %7.3f ms\n", cnts[i].n, (double)cnts[i].c / frames, cnts[i].ms / frames);
    for (int i = 0; i < 64; i++) if (io[i].c) printf("  ioctl %-24s %7.1f a frame %7.3f ms\n", i < 9 ? pn[i] : "other", (double)io[i].c / frames, io[i].ms / frames);
}
#include <sys/mman.h>
static struct cnt mm[2] = { { "mmap" }, { "munmap" } };
__attribute__((visibility("default"))) void* mmap64(void* a, size_t l, int p, int f, int fd, off64_t o) { double t = counting ? now() : 0; void* r = (void*)syscall(SYS_mmap, a, l, p, f, fd, o); if (counting) cadd(&mm[0], t); return r; }
__attribute__((visibility("default"))) void* mmap(void* a, size_t l, int p, int f, int fd, off_t o) { return mmap64(a, l, p, f, fd, o); }
__attribute__((visibility("default"))) int munmap(void* a, size_t l) { double t = counting ? now() : 0; int r = syscall(SYS_munmap, a, l); if (counting) cadd(&mm[1], t); return r; }
static void mmout(int frames) { for (int i = 0; i < 2; i++) if (mm[i].c) printf("  %-30s %7.1f a frame %7.3f ms\n", mm[i].n, (double)mm[i].c / frames, mm[i].ms / frames); }
