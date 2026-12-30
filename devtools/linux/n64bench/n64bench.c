// n64bench: runs joey64-core without a window from a raw save state, as fast as it goes, and says where the time went.
// n64bench <core.so> <rom> [state=<raw>] [frames=1200] [skip=60] [boot=30] [shot=<file.ppm>[@frame]] [save=<raw>@<frame>]
//          [reset=<frame>] [newgl=<frame>: the GL context is lost and made again] [cap=1] [play=<frame><key>[:held][*times/every],...] [film=<prefix>:<every>] [tag=<text>] [<core option>=<value> ...]
#define _GNU_SOURCE
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl31.h>
#include <dirent.h>
#include <dlfcn.h>
#include <pthread.h>
#include <signal.h>
#include <sys/syscall.h>
#include <sys/time.h>
#include <ucontext.h>
#include <stdarg.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>
#include "libretro.h"
#include "glcount.h"

static struct { char k[80], v[80]; int set; } opt[400];
static int nopt;
static struct retro_hw_render_callback hw;
static int have_hw, verbose;
static GLuint fbo, col, dep;
static uint64_t audio_frames; static unsigned long shown, dups; static unsigned vw, vh;
static char dir[512];
static unsigned frame_no; static struct { unsigned at, len; int id; } press[1024]; static int npress;

static double now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1e3 + t.tv_nsec / 1e6; }
static void setopt(const char* k, const char* v, int force) {
    if (!k || !v) return;
    for (int i = 0; i < nopt; i++) if (!strcmp(opt[i].k, k)) { if (force || !opt[i].set) { snprintf(opt[i].v, 80, "%s", v); opt[i].set |= force; } return; }
    if (nopt < 400) { snprintf(opt[nopt].k, 80, "%s", k); snprintf(opt[nopt].v, 80, "%s", v); opt[nopt++].set = force; }
}
static void logcb(enum retro_log_level l, const char* f, ...) {
    if (l < RETRO_LOG_WARN && !verbose) return;
    va_list a; va_start(a, f); vfprintf(stderr, f, a); va_end(a);
}
static void window(unsigned mw, unsigned mh) {
    glGenTextures(1, &col); glBindTexture(GL_TEXTURE_2D, col); glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, mw, mh);
    glGenRenderbuffers(1, &dep); glBindRenderbuffer(GL_RENDERBUFFER, dep); glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, mw, mh);
    glGenFramebuffers(1, &fbo); glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, col, 0);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, dep);
}
static uintptr_t cur_fbo(void) { return fbo; }
static retro_proc_address_t getproc(const char* n) { void* p = counted(n); return p ? (retro_proc_address_t)p : (retro_proc_address_t)eglGetProcAddress(n); }
static bool env(unsigned c, void* d) {
    switch (c & ~RETRO_ENVIRONMENT_EXPERIMENTAL) {
    case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: ((struct retro_log_callback*)d)->log = logcb; return true;
    case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
    case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: *(const char**)d = dir; return true;
    case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: return true;
    case RETRO_ENVIRONMENT_GET_CAN_DUPE: *(bool*)d = true; return true;
    case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION: *(unsigned*)d = 2; return true;
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2: {
        const struct retro_core_options_v2* o = d;
        for (const struct retro_core_option_v2_definition* x = o->definitions; x->key; x++) setopt(x->key, x->default_value, 0);
        return true; }
    case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL: {
        const struct retro_core_options_v2_intl* o = d;
        for (const struct retro_core_option_v2_definition* x = o->us->definitions; x->key; x++) setopt(x->key, x->default_value, 0);
        return true; }
    case RETRO_ENVIRONMENT_GET_VARIABLE: {
        struct retro_variable* v = d; v->value = NULL;
        for (int i = 0; i < nopt; i++) if (!strcmp(opt[i].k, v->key)) { v->value = opt[i].v; return true; }
        return false; }
    case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: *(bool*)d = false; return true;
    case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER: *(unsigned*)d = RETRO_HW_CONTEXT_OPENGLES3; return true;
    case RETRO_ENVIRONMENT_SET_HW_RENDER: {
        struct retro_hw_render_callback* h = d;
        if (h->context_type != RETRO_HW_CONTEXT_OPENGLES3 && h->context_type != RETRO_HW_CONTEXT_OPENGLES_VERSION && h->context_type != RETRO_HW_CONTEXT_OPENGLES2) return false;
        h->get_current_framebuffer = cur_fbo; h->get_proc_address = getproc;
        hw = *h; have_hw = 1; return true; }
    case RETRO_ENVIRONMENT_SHUTDOWN: fprintf(stderr, "the core shut down\n"); exit(3);
    }
    return false;
}
/* vsync=<Hz>: as the app's window: a picture waits for the one before to be on the screen, and goes there at a refresh */
static int resetat = -1, newglat = -1; static double vsync_ms, flip_at, vsync_from; static int ahead_ok;
static double now(void);
static void screen(void) { double t = now(); glFlush(); if (t < flip_at) { usleep((flip_at - t) * 1000); t = now(); } if (!vsync_from) vsync_from = t; flip_at = vsync_from + (floor((t + 4 - vsync_from) / vsync_ms) + 1) * vsync_ms; }
static bool hook(void) { return ahead_ok; }
static void video(const void* d, unsigned w, unsigned h, size_t p) { (void)p; if (vsync_ms) screen(); if (d) { shown++; vw = w; vh = h; } else dups++; }
static void audio1(int16_t l, int16_t r) { (void)l; (void)r; audio_frames++; }
static size_t audion(const int16_t* d, size_t n) { (void)d; audio_frames += n; return n; }
static void poll_(void) {}
// play=<frame><key>[:<frames held>][*<times>/<every>],...  keys: A B Z S(tart) L R, stick ^ v < >
static int16_t input(unsigned port, unsigned dev, unsigned idx, unsigned id) {
    if (port) return 0; int m = 0, x = 0, y = 0;
    for (int i = 0; i < npress; i++) if (frame_no >= press[i].at && frame_no < press[i].at + press[i].len)
        switch (press[i].id) { case '<': x = -26000; break; case '>': x = 26000; break; case '^': y = -26000; break; case 'v': y = 26000; break; default: m |= 1 << press[i].id; }
    if ((dev & 0xff) == RETRO_DEVICE_ANALOG) return idx != RETRO_DEVICE_INDEX_ANALOG_LEFT ? 0 : id == RETRO_DEVICE_ID_ANALOG_X ? x : y;
    if ((dev & 0xff) != RETRO_DEVICE_JOYPAD) return 0;
    return id == RETRO_DEVICE_ID_JOYPAD_MASK ? m : (m >> id) & 1;
}
static void playkeys(const char* s) {
    while (*s) {
        char* e; unsigned at = strtoul(s, &e, 10), len = 6, n = 1, every = 0; char k = *e++; if (!k) break;
        int id = k == 'A' ? 0 : k == 'B' ? 1 : k == 'S' ? 3 : k == 'L' ? 10 : k == 'R' ? 11 : k == 'Z' ? 12 : k;
        if (*e == ':') len = strtoul(e + 1, &e, 10);
        if (*e == '*') { n = strtoul(e + 1, &e, 10); if (*e == '/') every = strtoul(e + 1, &e, 10); }
        for (; n && npress < 1024; n--, at += every) { press[npress].at = at; press[npress].len = len; press[npress++].id = id; }
        s = *e == ',' ? e + 1 : e + strlen(e);
    }
}
static void* readfile(const char* p, size_t* n) {
    FILE* f = fopen(p, "rb"); if (!f) { perror(p); exit(2); }
    fseek(f, 0, SEEK_END); *n = ftell(f); rewind(f); char* b = malloc(*n + 1); if (fread(b, 1, *n, f) != *n) exit(2); fclose(f); return b;
}
static long rd(const char* p) { FILE* f = fopen(p, "r"); long v = -1; if (f) { if (fscanf(f, "%ld", &v) != 1) v = -1; fclose(f); } return v; }

// each thread's CPU time (ns)
struct th { int id; char n[32]; uint64_t ns; };
static int threads(struct th* t, int max) {
    DIR* d = opendir("/proc/self/task"); struct dirent* e; int n = 0;
    while (d && (e = readdir(d)) && n < max) {
        if (e->d_name[0] == '.') continue;
        char p[300]; t[n].id = atoi(e->d_name); t[n].ns = 0; strcpy(t[n].n, "?");
        snprintf(p, sizeof p, "/proc/self/task/%s/comm", e->d_name); FILE* f = fopen(p, "r");
        if (f) { if (fgets(t[n].n, 32, f)) t[n].n[strcspn(t[n].n, "\n")] = 0; fclose(f); }
        snprintf(p, sizeof p, "/proc/self/task/%s/schedstat", e->d_name); f = fopen(p, "r");
        if (f) { unsigned long long x; if (fscanf(f, "%llu", &x) == 1) t[n].ns = x; fclose(f); }
        n++;
    }
    if (d) closedir(d);
    return n;
}
// clocks, GPU load and heat, twice a second
static volatile int sampling; static double s_cpu, s_gpu, s_load, s_temp; static int s_n; static char gpu_dir[256];
static void* sampler(void* a) {
    (void)a; pthread_setname_np(pthread_self(), "bench-sample"); char p[400];
    while (sampling) {
        s_cpu += rd("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq") / 1e3;
        snprintf(p, sizeof p, "%s/cur_freq", gpu_dir); s_gpu += rd(p) / 1e6;
        snprintf(p, sizeof p, "%s/load", gpu_dir); s_load += rd(p);
        s_temp += rd("/sys/class/thermal/thermal_zone0/temp") / 1e3; s_n++;
        usleep(500000);
    }
    return NULL;
}
static int cmp(const void* a, const void* b) { double x = *(double*)a, y = *(double*)b; return (x > y) - (x < y); }
static int step = 1;
static void shoot(const char* path) {
    unsigned w = vw ? vw : 640, h = vh ? vh : 480; unsigned char* b = malloc(w * h * 4);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo); glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, b);
    FILE* f = fopen(path, "wb"); if (!f) { perror(path); return; }
    fprintf(f, "P6\n%u %u\n255\n", w / step, h / step);
    for (int y = h - 1; y >= 0; y -= step) for (unsigned x = 0; x + step <= w; x += step) fwrite(b + (y * w + x) * 4, 1, 3, f);
    fclose(f); free(b);
}
// prof=<file>: where each thread's CPU time goes: "tid pc lr" a sample every CPU millisecond, then the memory map
#define NPROF (1 << 18)
static struct { uint64_t pc, lr; int tid; } *pr; static volatile unsigned npr; static const char* proff; static unsigned pfrom, pto = ~0u; /* pfrom= pto=: only those of the run */ static double slow; 
static void onprof(int s, siginfo_t* i, void* u) {
    (void)s; (void)i; if (frame_no < pfrom || frame_no >= pto) return; ucontext_t* c = u; unsigned k = __atomic_fetch_add(&npr, 1, __ATOMIC_RELAXED); if (k >= NPROF) return;
#ifdef __aarch64__
    pr[k].pc = c->uc_mcontext.pc; pr[k].lr = c->uc_mcontext.regs[30];
#else
    pr[k].pc = c->uc_mcontext.gregs[REG_RIP]; pr[k].lr = 0;
#endif
    pr[k].tid = (int)syscall(SYS_gettid);
}
static void profout(void) {
    struct itimerval z = { { 0, 0 }, { 0, 0 } }; setitimer(ITIMER_PROF, &z, NULL);
    FILE* f = fopen(proff, "w"); if (!f) return; unsigned n = npr < NPROF ? npr : NPROF; char b[4096]; size_t m;
    for (unsigned i = 0; i < n; i++) fprintf(f, "S %d %llx %llx\n", pr[i].tid, (unsigned long long)pr[i].pc, (unsigned long long)pr[i].lr);
    FILE* q = fopen("/proc/self/maps", "r"); while (q && fgets(b, sizeof b, q)) if (strstr(b, "x")) fprintf(f, "M %s", b); if (q) fclose(q); (void)m; fclose(f);
}
static void onhang(int s) { (void)s; fprintf(stderr, "hung at frame %u\n", frame_no); if (proff) profout(); _exit(9); }
static void profon(void) {
    if (!proff) return; pr = calloc(NPROF, sizeof *pr); npr = 0;
    struct sigaction a = { 0 }; a.sa_sigaction = onprof; a.sa_flags = SA_SIGINFO | SA_RESTART | SA_ONSTACK; sigaction(SIGPROF, &a, NULL);
    struct itimerval v = { { 0, 1000 }, { 0, 1000 } }; setitimer(ITIMER_PROF, &v, NULL);
}
#define SYM(n) __typeof__(n)* p_##n = (void*)dlsym(core, #n)
int main(int c, char** v) {
    if (c < 3) { fprintf(stderr, "n64bench <core.so> <rom> [name=value ...]\n"); return 2; }
    const char *state = NULL, *tag = "", *shot = NULL, *save = NULL, *film = NULL, *srm = NULL; int frames = 1200, skip = 60, boot = 30, cap = 0, hang = 0, stats = 0;
    verbose = getenv("V") != NULL;
    setopt("mupen64plus-rdp-plugin", "gliden64", 1); setopt("mupen64plus-rsp-plugin", "hle", 1);
    setopt("mupen64plus-cpucore", "dynamic_recompiler", 1); setopt("mupen64plus-EnableLegacyBlending", "False", 1);
    for (int i = 3; i < c; i++) {
        char* e = strchr(v[i], '='); if (!e) continue; *e = 0; const char *k = v[i], *x = e + 1;
        if (!strcmp(k, "state")) state = x; else if (!strcmp(k, "frames")) frames = atoi(x); else if (!strcmp(k, "skip")) skip = atoi(x);
        else if (!strcmp(k, "boot")) boot = atoi(x); else if (!strcmp(k, "tag")) tag = x; else if (!strcmp(k, "shot")) shot = x;
        else if (!strcmp(k, "save")) save = x; else if (!strcmp(k, "cap")) cap = atoi(x); else if (!strcmp(k, "ahead")) ahead_ok = atoi(x); else if (!strcmp(k, "vsync")) vsync_ms = 1000 / atof(x); else if (!strcmp(k, "prof")) proff = x; else if (!strcmp(k, "hang")) hang = atoi(x); else if (!strcmp(k, "slow")) slow = atof(x); else if (!strcmp(k, "reset")) resetat = atoi(x); else if (!strcmp(k, "newgl")) newglat = atoi(x); else if (!strcmp(k, "pfrom")) pfrom = atoi(x); else if (!strcmp(k, "pto")) pto = atoi(x);
        else if (!strcmp(k, "play")) playkeys(x); else if (!strcmp(k, "film")) film = x; else if (!strcmp(k, "srm")) srm = x; else if (!strcmp(k, "stats")) stats = atoi(x);
        else { char full[96]; snprintf(full, sizeof full, "%s%s", strchr(k, '-') && !strncmp(k, "mupen", 5) ? "" : "mupen64plus-", k); setopt(full, x, 1); }
    }
    const char* d = getenv("BENCH_DIR"); snprintf(dir, sizeof dir, "%s", d ? d : "/tmp/n64bench"); mkdir(dir, 0755);
    char sub[600]; snprintf(sub, sizeof sub, "%s/Mupen64plus", dir); mkdir(sub, 0755); strcat(sub, "/shaders"); mkdir(sub, 0755);
    void* core = dlopen(v[1], RTLD_NOW | RTLD_LOCAL); if (!core) { fprintf(stderr, "%s\n", dlerror()); return 2; }
    SYM(retro_set_environment); SYM(retro_set_video_refresh); SYM(retro_set_audio_sample); SYM(retro_set_audio_sample_batch); SYM(retro_set_input_poll);
    SYM(retro_set_input_state); SYM(retro_init); SYM(retro_load_game); SYM(retro_get_system_av_info); SYM(retro_run); SYM(retro_serialize_size);
    SYM(retro_serialize); SYM(retro_unserialize); SYM(retro_unload_game); SYM(retro_deinit); SYM(retro_get_memory_data); SYM(retro_get_memory_size); SYM(retro_get_system_info);
    // the window's stand-in
    PFNEGLGETPLATFORMDISPLAYEXTPROC gpd = (void*)eglGetProcAddress("eglGetPlatformDisplayEXT");
    EGLDisplay dpy = gpd ? gpd(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, NULL) : eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (!eglInitialize(dpy, NULL, NULL)) { fprintf(stderr, "no EGL: %x\n", eglGetError()); return 2; }
    eglBindAPI(EGL_OPENGL_ES_API);
    const EGLint ca[] = { EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, 0, EGL_NONE }; EGLConfig cfg = NULL; EGLint n = 0;
    eglChooseConfig(dpy, ca, &cfg, 1, &n);
    EGLContext ctx = EGL_NO_CONTEXT;
    for (int mn = 2; mn >= 0 && !ctx; mn--) { const EGLint xa[] = { EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, mn, EGL_NONE }; ctx = eglCreateContext(dpy, n ? cfg : NULL, EGL_NO_CONTEXT, xa); }
    if (!ctx || !eglMakeCurrent(dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, ctx)) { fprintf(stderr, "no GLES 3 context: %x\n", eglGetError()); return 2; }

    p_retro_set_environment(env); p_retro_set_video_refresh(video); p_retro_set_audio_sample(audio1); p_retro_set_audio_sample_batch(audion);
    p_retro_set_input_poll(poll_); p_retro_set_input_state(input); p_retro_init();
    struct retro_game_info gi = { v[2], NULL, 0, NULL }; size_t sz; gi.data = readfile(v[2], &sz); gi.size = sz;
    if (!p_retro_load_game(&gi)) { fprintf(stderr, "load failed\n"); return 3; }
    if (srm) { size_t m, z = p_retro_get_memory_size(RETRO_MEMORY_SAVE_RAM); void* s = readfile(srm, &m); memcpy(p_retro_get_memory_data(RETRO_MEMORY_SAVE_RAM), s, m < z ? m : z); free(s); }
    struct retro_system_av_info av; p_retro_get_system_av_info(&av);
    unsigned mw = av.geometry.max_width < 640 ? 640 : av.geometry.max_width, mh = av.geometry.max_height < 480 ? 480 : av.geometry.max_height;
    window(mw, mh);
    fprintf(stderr, "GL: %s, %s; frame %ux%u at %.3f\n", glGetString(GL_RENDERER), glGetString(GL_VERSION), av.geometry.base_width, av.geometry.base_height, av.timing.fps);
    if (have_hw && hw.context_reset) hw.context_reset();

    DIR* df = opendir("/sys/class/devfreq"); struct dirent* e;
    while (df && (e = readdir(df))) if (strstr(e->d_name, "gpu")) snprintf(gpu_dir, sizeof gpu_dir, "/sys/class/devfreq/%s", e->d_name);
    { void (*h)(bool (*)(void)); *(void**)&h = dlsym(core, "joey64_frame_hook"); if (h) h(hook); else if (ahead_ok) printf("no hook\n"); }
    for (int i = 0; i < boot; i++, frame_no++) p_retro_run();
    if (hang) { signal(SIGALRM, onhang); alarm(hang); if (hang < 10) profon(); }
    if (state) {
        size_t m; void* s = readfile(state, &m); bool ok = p_retro_unserialize(s, m); free(s);
        if (!ok) { fprintf(stderr, "the state didn't load: %s\n", state); return 4; }
    }
    for (int i = 0; i < skip; i++, frame_no++) p_retro_run();
    char shotp[400] = ""; int shotat = -1, saveat = -1; char savep[400] = "";
    if (shot) { snprintf(shotp, 400, "%s", shot); char* a = strrchr(shotp, '@'); if (a) { *a = 0; shotat = atoi(a + 1); } else shotat = frames - 1; }
    if (save) { snprintf(savep, 400, "%s", save); char* a = strrchr(savep, '@'); if (a) { *a = 0; saveat = atoi(a + 1); } }

    static struct th t0[128], t1[128]; double* ft = malloc(sizeof(double) * frames); double wait = 0; GLsync fence[2] = { 0, 0 };
    glFinish(); uint64_t a0 = audio_frames; shown = dups = 0; int n0 = threads(t0, 128); sampling = 1; pthread_t sm; pthread_create(&sm, NULL, sampler, NULL);
    if (!hang || hang >= 10) profon();
    counting = stats;
    double st = now(), last = st, lost = 0;
    for (int i = 0; i < frames; i++, frame_no++) {
        if (i == resetat) { void (*f)(void); *(void**)&f = dlsym(core, "retro_reset"); f(); }
        if (i == newglat) { // the GL context is lost, and there is another one
            if (hw.context_destroy) hw.context_destroy();
            const EGLint xa[] = { EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 1, EGL_NONE };
            eglMakeCurrent(dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT); eglDestroyContext(dpy, ctx); fence[0] = fence[1] = 0;
            ctx = eglCreateContext(dpy, n ? cfg : NULL, EGL_NO_CONTEXT, xa); eglMakeCurrent(dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, ctx);
            window(mw, mh); if (hw.context_reset) hw.context_reset();
        }
        p_retro_run();
        fence[i & 1] ? (void)0 : (void)0;
        GLsync f = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0); glFlush();
        double w = now();
        if (fence[i & 1]) { glClientWaitSync(fence[i & 1], GL_SYNC_FLUSH_COMMANDS_BIT, 1000000000ull); glDeleteSync(fence[i & 1]); } // two frames in flight
        wait += now() - w; fence[i & 1] = f;
        if (i == shotat || i == saveat) { // not on the clock
            double q = now();
            if (i == shotat) shoot(shotp);
            if (i == saveat) { // and once more into a used buffer: the same bytes, and the time without new memory
                size_t m = p_retro_serialize_size(); unsigned char *s = malloc(m), *s2 = malloc(m); memset(s2, 0xaa, m);
                double x0 = now(); bool ok = p_retro_serialize(s, m); double x1 = now(); bool ok2 = p_retro_serialize(s2, m); double x2 = now();
                FILE* o = fopen(savep, "wb"); if (ok && o) fwrite(s, 1, m, o); if (o) fclose(o);
                fprintf(stderr, "state %s: %s, %.1f ms; again %s, %.1f ms\n", savep, ok ? "written" : "FAILED", x1 - x0, !ok2 ? "FAILED" : memcmp(s, s2, m) ? "DIFFERENT" : "the same", x2 - x1);
                free(s); free(s2); }
            lost += now() - q; last += now() - q;
        }
        if (film) { char fp[400], fn[400]; snprintf(fp, 400, "%s", film); char* a = strrchr(fp, ':'); int ev = a ? atoi(a + 1) : 300; if (a) *a = 0; // film=<prefix>:<every>
            if (i % ev == ev - 1) { double q = now(); snprintf(fn, 400, "%s%05d.ppm", fp, i + 1); step = 4; shoot(fn); step = 1; lost += now() - q; last += now() - q; } }
        if (cap) { double due = st + (i + 1) * 1000.0 / av.timing.fps, x = now(); if (x < due) usleep((due - x) * 1000); }
        double x = now(); ft[i] = x - last; last = x; { static double c0, m0; struct timespec c, m; clock_gettime(CLOCK_PROCESS_CPUTIME_ID, &c); clock_gettime(CLOCK_THREAD_CPUTIME_ID, &m); double cc = c.tv_sec * 1e3 + c.tv_nsec / 1e6, mm = m.tv_sec * 1e3 + m.tv_nsec / 1e6;
            if (slow && ft[i] > slow) fprintf(stderr, "SLOWFRAME %d %.1f ms, cpu: this thread %.1f, the others %.1f\n", i, ft[i], mm - m0, cc - c0 - (mm - m0)); c0 = cc; m0 = mm; }
    }
    counting = 0; if (proff) profout();
    glFinish(); double ms = now() - st - lost; int n1 = threads(t1, 128); sampling = 0;
    double sum = 0; qsort(ft, frames, sizeof(double), cmp); int worst = frames / 100 ? frames / 100 : 1; for (int i = 0; i < worst; i++) sum += ft[frames - 1 - i];
    double fps = frames * 1000.0 / ms, want = av.timing.fps;
    printf("%-22s %6.1f%% low1%% %5.1f%%  %6.2f ms/frame  gpuwait %5.2f  p50 %5.2f p99 %6.2f max %6.1f  shown %.1f/s  audio %.0f/s |", tag, fps / want * 100, 100000.0 * worst / sum / want,
        ms / frames, wait / frames, ft[frames / 2], ft[frames - 1 - frames / 100], ft[frames - 1], shown * 1000.0 / ms, (audio_frames - a0) * want / frames);
    for (int i = 0; i < n1; i++) { uint64_t b = 0; for (int j = 0; j < n0; j++) if (t0[j].id == t1[i].id) b = t0[j].ns; double p = (t1[i].ns - b) / 1e4 / ms; if (p >= 1) printf(" %s %.0f%%", t1[i].n, p); }
    pthread_join(sm, NULL);
    printf(" | cpu %.0f gpu %.0f MHz load %.0f temp %.0f\n", s_cpu / s_n, s_gpu / s_n, s_load / s_n, s_temp / s_n); if (stats) { cntout(frames); mmout(frames); } fflush(stdout);
    if (getenv("BENCH_CLOSE")) { void (*f)(void); fprintf(stderr, "closing\n"); if (hw.context_destroy) hw.context_destroy(); *(void**)&f = dlsym(core, "retro_unload_game"); f(); *(void**)&f = dlsym(core, "retro_deinit"); f(); fprintf(stderr, "closed\n"); }
    _exit(0); // the core's own shutdown isn't what is measured
}
