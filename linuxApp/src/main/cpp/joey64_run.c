/* bin/joey64: the supervisor (docs/linux/design/01-shell-proof.md
 * section 9, completed by 03-game-mode.md section 1). Takes the lock,
 * picks the JVM tier from MemTotal, starts one JVM at a time in
 * launcher or game mode, waits, and acts on the exit code: 0 leave,
 * 10 start game mode, 11 back to the library, 12 restart game mode.
 * Anything else (or a signal) is a crash: a game-mode crash writes
 * result.json and starts the launcher (a frontend-started game exits
 * instead); three launcher crashes within 60 s stop the supervisor
 * with last-crash.txt, since no screen is left to show the error on.
 * Item 14 defines what joey64 returns to a frontend.
 *
 * A C supervisor rather than a shell script because it needs flock,
 * exact timestamps and signal forwarding on images whose shell has no
 * flock. */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/file.h>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <poll.h>
#include <time.h>
#include <unistd.h>
#include <dlfcn.h>
#include <dirent.h>

static pid_t g_child = -1;
/* When SIGTERM/SIGINT was forwarded: the child gets a 5 s grace to run
 * its teardown (design 03 section 9), then SIGKILL. */
static volatile sig_atomic_t g_term_at = 0;

static void forward_signal(int sig) {
    if (sig == SIGTERM || sig == SIGINT) g_term_at = (sig_atomic_t)time(NULL);
    if (g_child > 0) kill(g_child, sig);
}

/* The child's last stderr lines, for last-crash.txt. The supervisor
 * tees the child's stderr to its own and keeps a 50-line ring. */
#define LOG_RING 50
static char g_log_ring[LOG_RING][512];
static int g_log_head = 0; /* next slot to write */
static void log_ring_push(const char *line) {
    snprintf(g_log_ring[g_log_head], sizeof g_log_ring[0], "%s", line);
    g_log_head = (g_log_head + 1) % LOG_RING;
}

static int64_t monotonic_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000000000LL + ts.tv_nsec;
}

static void mkdirs(const char *path) {
    char tmp[PATH_MAX];
    snprintf(tmp, sizeof tmp, "%s", path);
    for (char *p = tmp + 1; *p; p++) {
        if (*p == '/') { *p = '\0'; mkdir(tmp, 0755); *p = '/'; }
    }
    mkdir(tmp, 0755);
}

/* Whole small file into buf (NUL-terminated); 0 when absent/unreadable. */
static int read_small(const char *path, char *buf, size_t size) {
    FILE *f = fopen(path, "r");
    if (!f) return 0;
    size_t n = fread(buf, 1, size - 1, f);
    fclose(f);
    buf[n] = '\0';
    return 1;
}

/* Atomic write (temp in the same directory, fsync, rename), as the
 * Kotlin side writes next.json/result.json. */
static void write_atomic(const char *path, const char *text) {
    char tmp[PATH_MAX];
    snprintf(tmp, sizeof tmp, "%s.tmp", path);
    FILE *f = fopen(tmp, "w");
    if (!f) return;
    fputs(text, f);
    fflush(f);
    fsync(fileno(f));
    fclose(f);
    rename(tmp, path);
}

/* next.json's returnTo, read before the game JVM deletes the file:
 * "frontend" games exit on crash instead of returning to the library. */
static int next_return_to_frontend(const char *run) {
    char path[PATH_MAX], buf[8192];
    snprintf(path, sizeof path, "%s/next.json", run);
    if (!read_small(path, buf, sizeof buf)) return 0;
    const char *p = strstr(buf, "\"returnTo\"");
    if (!p) return 0;
    p = strchr(p, ':');
    return p && strstr(p, "\"frontend\"") && strstr(p, "\"frontend\"") < p + 32;
}

/* Item 12 section 5: where the JVM's files/logs live, mirroring
 * JvmAppDirs.resolve (--home / JOEY64_HOME, else XDG_DATA_HOME, else
 * ~/.local/share/joey64). */
static void files_logs_dir(char *out, size_t size, const char *home_arg) {
    const char *explicit_home = home_arg;
    if (!explicit_home || !*explicit_home) explicit_home = getenv("JOEY64_HOME");
    if (explicit_home && *explicit_home) {
        snprintf(out, size, "%s/files/logs", explicit_home);
        return;
    }
    const char *xdg = getenv("XDG_DATA_HOME");
    if (xdg && *xdg) snprintf(out, size, "%s/joey64/files/logs", xdg);
    else {
        const char *home = getenv("HOME");
        snprintf(out, size, "%s/.local/share/joey64/files/logs", home ? home : "/tmp");
    }
}

/* Append one exit record to files/logs/exits.json (item 12 section 5):
 * the Linux ExitHistory reads it for crash evidence. A JSON array,
 * capped at the newest 64 records; written atomically. logName comes
 * from run/session, which the JVM writes at start. */
static void append_exit(const char *run, const char *home_arg, pid_t pid,
                        int code, int signalled) {
    char dir[PATH_MAX], path[PATH_MAX], session_path[PATH_MAX], session[128] = "";
    files_logs_dir(dir, sizeof dir, home_arg);
    mkdirs(dir);
    snprintf(path, sizeof path, "%s/exits.json", dir);
    snprintf(session_path, sizeof session_path, "%s/session", run);
    read_small(session_path, session, sizeof session);
    for (char *p = session; *p; p++)
        if (*p == '\n' || *p == '\r' || *p == '"' || *p == '\\' || *p == '/') *p = '\0';
    struct timespec ts;
    clock_gettime(CLOCK_REALTIME, &ts);
    long long at = (long long)ts.tv_sec * 1000LL + ts.tv_nsec / 1000000LL;
    int oom = (code == 3);
    char record[512];
    if (signalled)
        snprintf(record, sizeof record,
                 "{\"pid\":%ld,\"process\":\"joey64\",\"logName\":\"%s\",\"at\":%lld,\"signal\":%d,\"oom\":%s}",
                 (long)pid, session, at, signalled, oom ? "true" : "false");
    else
        snprintf(record, sizeof record,
                 "{\"pid\":%ld,\"process\":\"joey64\",\"logName\":\"%s\",\"at\":%lld,\"exitCode\":%d,\"oom\":%s}",
                 (long)pid, session, at, code, oom ? "true" : "false");
    /* Read the old array, drop oldest records past the cap, append. */
    static char old[65536];
    old[0] = '\0';
    read_small(path, old, sizeof old);
    char *body = old;
    while (*body == ' ' || *body == '\n' || *body == '[') body++;
    char *end = body + strlen(body);
    while (end > body && (end[-1] == ']' || end[-1] == '\n' || end[-1] == ' ')) *--end = '\0';
    int count = 0;
    for (char *p = body; *p; p++) if (strncmp(p, "{\"pid\"", 6) == 0) count++;
    while (count >= 64) {
        char *next = strstr(body, "},{\"pid\"");
        if (!next) { body = end; break; }
        body = next + 2;
        count--;
    }
    static char text[70000];
    if (*body)
        snprintf(text, sizeof text, "[%s,%s]\n", body, record);
    else
        snprintf(text, sizeof text, "[%s]\n", record);
    write_atomic(path, text);
    /* The crash marker (section 5): signal + the last log lines, for
     * the report's summary/frames. Only on a signal. */
    if (signalled && *session) {
        char marker[PATH_MAX];
        snprintf(marker, sizeof marker, "%s/%s-crash.txt", dir, session);
        char tmp[PATH_MAX];
        snprintf(tmp, sizeof tmp, "%s.tmp", marker);
        FILE *f = fopen(tmp, "w");
        if (f) {
            fprintf(f, "signal %d\n", signalled);
            for (int i = 0; i < LOG_RING; i++) {
                const char *line = g_log_ring[(g_log_head + i) % LOG_RING];
                if (*line) fprintf(f, "%s\n", line);
            }
            fflush(f);
            fsync(fileno(f));
            fclose(f);
            rename(tmp, marker);
        }
    }
}

/* framesDrawn from the progress file game mode rewrites each second. */
static long long read_progress(const char *run) {
    char path[PATH_MAX], buf[128];
    snprintf(path, sizeof path, "%s/progress", run);
    if (!read_small(path, buf, sizeof buf)) return 0;
    long long v = strtoll(buf, NULL, 10);
    return v > 0 ? v : 0;
}

static void write_crash_result(const char *run) {
    char path[PATH_MAX], text[256];
    snprintf(path, sizeof path, "%s/result.json", run);
    snprintf(text, sizeof text,
             "{\"v\":1,\"ended\":\"crash\",\"framesDrawn\":%lld}\n",
             read_progress(run));
    write_atomic(path, text);
}

static void write_last_crash(const char *run, const int *codes, int n) {
    char path[PATH_MAX];
    snprintf(path, sizeof path, "%s/last-crash.txt", run);
    char tmp[PATH_MAX];
    snprintf(tmp, sizeof tmp, "%s.tmp", path);
    FILE *f = fopen(tmp, "w");
    if (!f) return;
    fprintf(f, "launcher mode crashed %d times within 60 s; stopping\n", n);
    fprintf(f, "exit codes:");
    for (int i = 0; i < n; i++) fprintf(f, " %d", codes[i]);
    fprintf(f, "\nlast log lines:\n");
    for (int i = 0; i < LOG_RING; i++) {
        const char *line = g_log_ring[(g_log_head + i) % LOG_RING];
        if (*line) fprintf(f, "%s\n", line);
    }
    fflush(f);
    fsync(fileno(f));
    fclose(f);
    rename(tmp, path);
}

/* Directory of this executable (bin/), so lib/ and runtime/ are found
 * relative to the install, wherever it was unpacked. */
static int exe_dir(char *out, size_t size) {
    ssize_t n = readlink("/proc/self/exe", out, size - 1);
    if (n <= 0) return 0;
    out[n] = '\0';
    char *slash = strrchr(out, '/');
    if (!slash) return 0;
    *slash = '\0';
    return 1;
}

static void cache_dir(char *out, size_t size) {
    const char *xdg = getenv("XDG_CACHE_HOME");
    if (xdg && *xdg) snprintf(out, size, "%s/joey64", xdg);
    else {
        const char *home = getenv("HOME");
        snprintf(out, size, "%s/.cache/joey64", home ? home : "/tmp");
    }
}

/* Tier from MemTotal (design section 7): constrained <= 1.5 GB,
 * standard <= 3 GB, roomy above. JOEY64_MEMINFO overrides the file
 * (the supervisor test feeds a fake one). */
static const char *pick_tier(void) {
    const char *override = getenv("JOEY64_TIER");
    if (override && *override) return override;
    const char *path = getenv("JOEY64_MEMINFO");
    if (!path || !*path) path = "/proc/meminfo";
    FILE *f = fopen(path, "r");
    if (!f) return "standard";
    char line[256];
    long long mem_kb = 0;
    while (fgets(line, sizeof line, f)) {
        if (sscanf(line, "MemTotal: %lld kB", &mem_kb) == 1) break;
    }
    fclose(f);
    if (mem_kb <= 0) return "standard";
    if (mem_kb <= 1536LL * 1024) return "constrained";
    if (mem_kb <= 3072LL * 1024) return "standard";
    return "roomy";
}

/* Read joey64.jvmopts: sections [common], [constrained], [standard],
 * [roomy], one flag per line, '#' comments. ${CACHE} and ${APP} expand.
 * Returns the number of flags appended to argv. */
static int read_jvmopts(const char *path, const char *tier, const char *app,
                        const char *cache, char **argv, int max) {
    FILE *f = fopen(path, "r");
    if (!f) return 0;
    int count = 0;
    int in_section = 0;
    char line[1024];
    while (fgets(line, sizeof line, f) && count < max) {
        char *s = line;
        while (*s == ' ' || *s == '\t') s++;
        char *end = s + strlen(s);
        while (end > s && (end[-1] == '\n' || end[-1] == '\r' || end[-1] == ' ')) *--end = '\0';
        if (!*s || *s == '#') continue;
        if (*s == '[') {
            in_section = (strstr(s, "common") != NULL) || (strstr(s, tier) != NULL);
            continue;
        }
        if (!in_section) continue;
        char expanded[2048];
        expanded[0] = '\0';
        const char *p = s;
        while (*p) {
            if (strncmp(p, "${CACHE}", 8) == 0) { strncat(expanded, cache, sizeof expanded - strlen(expanded) - 1); p += 8; }
            else if (strncmp(p, "${APP}", 6) == 0) { strncat(expanded, app, sizeof expanded - strlen(expanded) - 1); p += 6; }
            else {
                size_t len = strlen(expanded);
                if (len + 1 < sizeof expanded) { expanded[len] = *p; expanded[len + 1] = '\0'; }
                p++;
            }
        }
        argv[count++] = strdup(expanded);
    }
    fclose(f);
    return count;
}

int main(int argc, char **argv) {
    char bin[PATH_MAX], app[PATH_MAX], cache[PATH_MAX], run[PATH_MAX];
    if (!exe_dir(bin, sizeof bin)) {
        fprintf(stderr, "joey64: cannot find own path\n");
        return 1;
    }
    snprintf(app, sizeof app, "%s/..", bin);
    cache_dir(cache, sizeof cache);
    snprintf(run, sizeof run, "%s/run", cache);
    mkdirs(run);
    char tmpdir[PATH_MAX];
    snprintf(tmpdir, sizeof tmpdir, "%s/tmp", cache);
    mkdirs(tmpdir);

    /* Item 11 sections 8-9: helper modes (joey64 --texconv/--warm/--warm2)
     * run beside the launcher, so they take no supervisor lock: a small-heap
     * JVM straight into MainKt's helper handling. */
    if (argc > 1 && (strcmp(argv[1], "--texconv") == 0 ||
                     strcmp(argv[1], "--warm") == 0 ||
                     strcmp(argv[1], "--warm2") == 0)) {
        char java_path[PATH_MAX], classpath[PATH_MAX], native_prop[PATH_MAX + 32];
        char tmp_prop[PATH_MAX + 32], install_prop[PATH_MAX + 32];
        const char *java_env = getenv("JOEY64_JAVA");
        if (java_env && *java_env) snprintf(java_path, sizeof java_path, "%s", java_env);
        else {
            snprintf(java_path, sizeof java_path, "%s/runtime/bin/java", app);
            if (access(java_path, X_OK) != 0) {
                const char *java_home = getenv("JAVA_HOME");
                if (java_home && *java_home) snprintf(java_path, sizeof java_path, "%s/bin/java", java_home);
                else snprintf(java_path, sizeof java_path, "java");
            }
        }
        snprintf(classpath, sizeof classpath, "%s/lib/*", app);
        snprintf(native_prop, sizeof native_prop, "-Djoey64.nativeDir=%s/lib/native", app);
        snprintf(install_prop, sizeof install_prop, "-Djoey64.install=%s", app);
        snprintf(tmp_prop, sizeof tmp_prop, "-Djava.io.tmpdir=%s", tmpdir);
        char *helper_argv[] = {java_path, "-Xmx96m", native_prop, install_prop, tmp_prop,
                               "-cp", classpath, "com.joeysretro.joey64.linux.MainKt",
                               argv[1], NULL};
        execvp(java_path, helper_argv);
        fprintf(stderr, "joey64: cannot exec %s: %s\n", java_path, strerror(errno));
        return 127;
    }

    /* The lock, held for the supervisor's lifetime. A second joey64
     * exits with a message (exit 4, item 14's decided code); no ROM is
     * handed to the running instance. */
    char lock_path[PATH_MAX];
    snprintf(lock_path, sizeof lock_path, "%s/joey64.lock", run);
    int lock_fd = open(lock_path, O_CREAT | O_RDWR, 0644);
    if (lock_fd < 0 || flock(lock_fd, LOCK_EX | LOCK_NB) != 0) {
        char pid_text[64] = "";
        if (lock_fd >= 0) {
            ssize_t n = pread(lock_fd, pid_text, sizeof pid_text - 1, 0);
            if (n > 0) pid_text[n] = '\0';
        }
        long holder = strtol(pid_text, NULL, 10);
        if (holder > 0)
            fprintf(stderr, "Joey64 is already running (pid %ld)\n", holder);
        else
            fprintf(stderr, "Joey64 is already running (lock %s)\n", lock_path);
        return 4;
    }
    /* The lock file holds the supervisor's PID (design 03 section 1). */
    {
        char pid_text[32];
        int len = snprintf(pid_text, sizeof pid_text, "%ld\n", (long)getpid());
        if (ftruncate(lock_fd, 0) == 0 && pwrite(lock_fd, pid_text, len, 0) < 0) { /* best effort */ }
    }

    /* Native libraries must be on an exec-capable filesystem. */
    char native_dir[PATH_MAX];
    snprintf(native_dir, sizeof native_dir, "%s/lib/native", app);
    struct statvfs vfs;
    if (statvfs(native_dir, &vfs) == 0 && (vfs.f_flag & ST_NOEXEC)) {
        fprintf(stderr, "joey64: %s is on a noexec filesystem; unpack Joey64 somewhere exec-capable\n",
                native_dir);
        return 1;
    }

    /* A stale CDS archive (older than the jars it was built from) is
     * not regenerated by AutoCreateSharedArchive: it warns and runs
     * without it forever. Delete it so the next start recreates it. */
    {
        char jsa[PATH_MAX], lib[PATH_MAX];
        snprintf(jsa, sizeof jsa, "%s/joey64.jsa", cache);
        snprintf(lib, sizeof lib, "%s/lib", app);
        struct stat jsa_st;
        if (stat(jsa, &jsa_st) == 0) {
            DIR *dir = opendir(lib);
            if (dir) {
                struct dirent *entry;
                while ((entry = readdir(dir)) != NULL) {
                    size_t len = strlen(entry->d_name);
                    if (len < 4 || strcmp(entry->d_name + len - 4, ".jar") != 0) continue;
                    char jar[PATH_MAX];
                    snprintf(jar, sizeof jar, "%s/%s", lib, entry->d_name);
                    struct stat jar_st;
                    if (stat(jar, &jar_st) == 0 && jar_st.st_mtime > jsa_st.st_mtime) {
                        unlink(jsa);
                        break;
                    }
                }
                closedir(dir);
            }
        }
    }

    const char *tier = pick_tier();
    setenv("JOEY64_TIER", tier, 1);

    /* Java: JOEY64_JAVA (tests), else the bundled jlink runtime, else
     * JAVA_HOME, else PATH. */
    char java_path[PATH_MAX];
    const char *java_env = getenv("JOEY64_JAVA");
    if (java_env && *java_env) {
        snprintf(java_path, sizeof java_path, "%s", java_env);
    } else {
        snprintf(java_path, sizeof java_path, "%s/runtime/bin/java", app);
        if (access(java_path, X_OK) != 0) {
            const char *java_home = getenv("JAVA_HOME");
            if (java_home && *java_home)
                snprintf(java_path, sizeof java_path, "%s/bin/java", java_home);
            else
                snprintf(java_path, sizeof java_path, "java");
        }
    }

    char classpath[PATH_MAX];
    snprintf(classpath, sizeof classpath, "%s/lib/*", app);
    char jvmopts_path[PATH_MAX];
    snprintf(jvmopts_path, sizeof jvmopts_path, "%s/joey64.jvmopts", app);

    /* The GLX shim must win over libGL (design section 3): preload the
     * shell library, which exports glXGetProcAddress forwarding to
     * eglGetProcAddress. */
    char preload[PATH_MAX];
    snprintf(preload, sizeof preload, "%s/libjoey64shell.so", native_dir);
    const char *existing_preload = getenv("LD_PRELOAD");
    if (existing_preload && *existing_preload) {
        char combined[PATH_MAX * 2];
        snprintf(combined, sizeof combined, "%s:%s", preload, existing_preload);
        setenv("LD_PRELOAD", combined, 1);
    } else {
        setenv("LD_PRELOAD", preload, 1);
    }

    /* Skiko needs libGL/libX11/libfontconfig present to load at all;
     * on a GLES-only image the bundled stubs satisfy the loader
     * (design section 3). Each stub is used only when its system
     * library is actually missing, so real libraries are never
     * shadowed for other consumers. JOEY64_FORCE_STUBS=1 forces all
     * (device simulation), =gl forces just the GL stub (host check). */
    {
        const char *force = getenv("JOEY64_FORCE_STUBS");
        struct { const char *soname; const char *dir; } stubs[] = {
            {"libGL.so.1", "gl"},
            {"libX11.so.6", "x11"},
            {"libfontconfig.so.1", "fontconfig"},
        };
        char path[PATH_MAX * 2] = "";
        for (size_t i = 0; i < sizeof stubs / sizeof *stubs; i++) {
            int forced = force && (strcmp(force, "1") == 0 ||
                                   strcmp(force, stubs[i].dir) == 0);
            int missing = forced;
            if (!missing) {
                void *handle = dlopen(stubs[i].soname, RTLD_LAZY);
                if (handle) dlclose(handle);
                else missing = 1;
            }
            if (missing) {
                char dir[PATH_MAX];
                snprintf(dir, sizeof dir, "%s/stubs/%s", native_dir, stubs[i].dir);
                if (*path) strncat(path, ":", sizeof path - strlen(path) - 1);
                strncat(path, dir, sizeof path - strlen(path) - 1);
            }
        }
        if (*path) {
            const char *existing = getenv("LD_LIBRARY_PATH");
            char combined[PATH_MAX * 3];
            if (existing && *existing)
                snprintf(combined, sizeof combined, "%s:%s", path, existing);
            else
                snprintf(combined, sizeof combined, "%s", path);
            setenv("LD_LIBRARY_PATH", combined, 1);
            fprintf(stderr, "joey64: using stub libraries from %s\n", path);
        }
    }

    signal(SIGTERM, forward_signal);
    signal(SIGINT, forward_signal);
    signal(SIGHUP, forward_signal);

    /* Item 12: --home and --dev ride to every JVM mode (the dev switches
     * must survive the re-exec into game mode; release builds ignore
     * them in the JVM). JOEY64_DEV already rides the environment. */
    const char *home_arg = NULL;
    const char *dev_arg = NULL;
    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "--home") == 0 && i + 1 < argc) home_arg = argv[++i];
        else if (strncmp(argv[i], "--home=", 7) == 0) home_arg = argv[i] + 7;
        else if (strcmp(argv[i], "--dev") == 0 && i + 1 < argc) dev_arg = argv[++i];
        else if (strncmp(argv[i], "--dev=", 6) == 0) dev_arg = argv[i] + 6;
    }
    char home_child[PATH_MAX + 16] = "", dev_child[256] = "";
    if (home_arg) snprintf(home_child, sizeof home_child, "--home=%s", home_arg);
    if (dev_arg) snprintf(dev_child, sizeof dev_child, "--dev=%s", dev_arg);

    const char *mode = "launcher";
    int return_to_frontend = 0; /* the running game's next.json said so */
    /* Launcher crash-loop guard: crash times (monotonic s) + codes. */
    int64_t launcher_crashes[3] = {0, 0, 0};
    int launcher_codes[3] = {0, 0, 0};
    int launcher_crash_n = 0;
    int64_t t0 = monotonic_ns();
    for (;;) {
        char t0_str[32];
        snprintf(t0_str, sizeof t0_str, "%lld", (long long)t0);
        setenv("JOEY64_T0", t0_str, 1);
        if (strcmp(mode, "game") == 0) {
            /* Captured now: the game JVM deletes next.json as it reads it.
             * A stale progress file from the last game must not be read
             * as this game's framesDrawn after a crash. */
            return_to_frontend = next_return_to_frontend(run);
            char progress[PATH_MAX];
            snprintf(progress, sizeof progress, "%s/progress", run);
            unlink(progress);
        }

        char *child_argv[128];
        int n = 0;
        child_argv[n++] = java_path;
        n += read_jvmopts(jvmopts_path, tier, app, cache,
                          child_argv + n, 100 - n);
        char native_prop[PATH_MAX + 32], skiko_prop[PATH_MAX + 32];
        char fonts_prop[PATH_MAX + 32], tmp_prop[PATH_MAX + 32];
        snprintf(native_prop, sizeof native_prop, "-Djoey64.nativeDir=%s", native_dir);
        snprintf(skiko_prop, sizeof skiko_prop, "-Dskiko.library.path=%s", native_dir);
        snprintf(fonts_prop, sizeof fonts_prop, "-Djoey64.fontsDir=%s/lib/fonts", app);
        snprintf(tmp_prop, sizeof tmp_prop, "-Djava.io.tmpdir=%s", tmpdir);
        child_argv[n++] = native_prop;
        child_argv[n++] = skiko_prop;
        child_argv[n++] = fonts_prop;
        child_argv[n++] = tmp_prop;
        child_argv[n++] = "-cp";
        child_argv[n++] = classpath;
        child_argv[n++] = "com.joeysretro.joey64.linux.MainKt";
        char mode_arg[64];
        snprintf(mode_arg, sizeof mode_arg, "--mode=%s", mode);
        child_argv[n++] = mode_arg;
        if (*home_child) child_argv[n++] = home_child;
        if (*dev_child) child_argv[n++] = dev_child;
        child_argv[n] = NULL;

        fprintf(stderr, "joey64: starting %s mode (tier %s)\n", mode, tier);
        /* The child's stderr is teed through a pipe: forwarded to ours
         * unchanged, last 50 lines kept for last-crash.txt. */
        int err_pipe[2];
        if (pipe(err_pipe) != 0) { err_pipe[0] = err_pipe[1] = -1; }
        g_term_at = 0;
        pid_t pid = fork();
        if (pid < 0) {
            fprintf(stderr, "joey64: fork failed: %s\n", strerror(errno));
            return 1;
        }
        if (pid == 0) {
            if (err_pipe[1] >= 0) {
                dup2(err_pipe[1], STDERR_FILENO);
                close(err_pipe[0]);
                close(err_pipe[1]);
            }
            execvp(java_path, child_argv);
            fprintf(stderr, "joey64: cannot exec %s: %s\n", java_path, strerror(errno));
            _exit(127);
        }
        g_child = pid;
        if (err_pipe[1] >= 0) close(err_pipe[1]);
        int status = 0, reaped = 0, killed = 0;
        char line[512];
        size_t line_len = 0;
        while (!reaped) {
            struct pollfd pfd = {err_pipe[0], POLLIN, 0};
            int ready = err_pipe[0] >= 0 ? poll(&pfd, 1, 100) : -1;
            if (ready > 0 && (pfd.revents & (POLLIN | POLLHUP))) {
                char buf[4096];
                ssize_t got = read(err_pipe[0], buf, sizeof buf);
                if (got > 0) {
                    ssize_t off = 0;
                    while (off < got) {
                        ssize_t w = write(STDERR_FILENO, buf + off, got - off);
                        if (w <= 0) break;
                        off += w;
                    }
                    for (ssize_t i = 0; i < got; i++) {
                        if (buf[i] == '\n' || line_len >= sizeof line - 1) {
                            line[line_len] = '\0';
                            if (line_len) log_ring_push(line);
                            line_len = 0;
                            if (buf[i] == '\n') continue;
                        }
                        line[line_len++] = buf[i];
                    }
                } else if (got == 0) {
                    close(err_pipe[0]);
                    err_pipe[0] = -1;
                }
            } else if (ready < 0 && errno != EINTR) {
                if (err_pipe[0] >= 0) { close(err_pipe[0]); err_pipe[0] = -1; }
            }
            if (err_pipe[0] < 0) {
                /* No pipe (or it closed): still honour the grace kill. */
                struct timespec ts = {0, 50 * 1000 * 1000};
                nanosleep(&ts, NULL);
            }
            /* 5 s grace after a forwarded SIGTERM/SIGINT, then SIGKILL. */
            if (g_term_at && !killed && time(NULL) - g_term_at >= 5) {
                fprintf(stderr, "joey64: %s mode did not exit within 5 s of the signal; killing it\n", mode);
                kill(pid, SIGKILL);
                killed = 1;
            }
            pid_t done = waitpid(pid, &status, WNOHANG);
            if (done == pid) reaped = 1;
            else if (done < 0 && errno != EINTR) { status = 0; reaped = 1; }
        }
        if (line_len) { line[line_len] = '\0'; log_ring_push(line); }
        if (err_pipe[0] >= 0) close(err_pipe[0]);
        g_child = -1;

        int signalled = WIFSIGNALED(status) ? WTERMSIG(status) : 0;
        int code = WIFEXITED(status) ? WEXITSTATUS(status) : 1;
        append_exit(run, home_arg, pid, code, signalled);
        t0 = monotonic_ns();
        /* A forwarded SIGTERM/SIGINT that killed the child (or the grace
         * SIGKILL after it) is a shutdown, not a crash to relaunch from. */
        if (g_term_at && signalled) return 0;
        if (!signalled) {
            if (code == 0) return 0;
            if (code == 10 || code == 12) { mode = "game"; continue; }
            if (code == 11) { mode = "launcher"; continue; }
        }
        /* Crash: any other code (3 is ExitOnOutOfMemoryError), or a signal. */
        if (signalled)
            fprintf(stderr, "joey64: %s mode killed by signal %d\n", mode, signalled);
        else
            fprintf(stderr, "joey64: %s mode exited %d (crash)\n", mode, code);
        if (strcmp(mode, "game") == 0) {
            write_crash_result(run);
            if (return_to_frontend) return code == 3 ? 3 : 1;
            mode = "launcher";
            continue;
        }
        /* Launcher crash: 3 within 60 s stops the supervisor. */
        {
            int64_t now_s = monotonic_ns() / 1000000000LL;
            int kept = 0;
            for (int i = 0; i < launcher_crash_n; i++) {
                if (now_s - launcher_crashes[i] < 60) {
                    launcher_crashes[kept] = launcher_crashes[i];
                    launcher_codes[kept] = launcher_codes[i];
                    kept++;
                }
            }
            launcher_crash_n = kept;
            if (launcher_crash_n < 3) {
                launcher_crashes[launcher_crash_n] = now_s;
                launcher_codes[launcher_crash_n] = signalled ? 128 + signalled : code;
                launcher_crash_n++;
            }
            if (launcher_crash_n >= 3) {
                write_last_crash(run, launcher_codes, launcher_crash_n);
                fprintf(stderr, "joey64: launcher crashed 3 times within 60 s; stopping (see %s/last-crash.txt)\n", run);
                return code == 3 ? 3 : 1;
            }
            mode = "launcher";
            continue;
        }
    }
}
