/* bin/joey64: the supervisor (docs/linux/design/01-shell-proof.md
 * section 9, completed by 03-game-mode.md section 1). Takes the lock,
 * picks the JVM tier from MemTotal, starts one JVM at a time in
 * launcher or game mode, waits, and acts on the exit code: 0 leave,
 * 10 start game mode, 11 back to the library, 12 restart game mode.
 * Anything else (or a signal) is a crash: a game-mode crash writes
 * result.json and starts the launcher (a frontend-started game exits
 * instead); three launcher crashes within 60 s stop the supervisor
 * with last-crash.txt, since no screen is left to show the error on.
 * Item 14 (packaging) defines the public command line and what joey64
 * returns to a frontend: `joey64` the library, `joey64 <rom>` a frontend
 * start that returns to the caller, --probe/--version/--help; exit codes
 * 0 normal, 2 bad arguments/unreadable file, 3 the game did not start,
 * 4 already running, 5 no usable display, 70 crash, 128+n signal. The
 * JVM's internal codes 13/14 carry 3/5 so they never collide with the
 * JVM's own exit 3 on out-of-memory.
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
/* How long a mode may take to save and leave after a close signal, then
 * SIGKILL (design 03 section 9). A save on a slow card takes seconds;
 * thimsy-os kills the supervisor itself after 15 s, so stay below that. */
#define CLOSE_GRACE_S 12
/* The library has only its settings to write, and Main.kt ends it 1.5 s after
 * the signal by itself: going home never waits for more than this (RG ARC-D,
 * 2026-12-28: 10.7 s). */
#define LIBRARY_GRACE_S 4
/* When the close signal came: monotonic seconds + 1, 0 = none yet. Never
 * reset: after it no other mode starts. */
static volatile sig_atomic_t g_term_at = 0;

static sig_atomic_t term_clock(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts); /* async-signal-safe */
    return (sig_atomic_t)(ts.tv_sec + 1);
}

static void forward_signal(int sig) {
    if (!g_term_at) g_term_at = term_clock(); /* a repeat does not extend the grace */
    /* The JVM saves on SIGTERM and SIGINT; its SIGHUP would leave without saving. */
    if (g_child > 0) kill(g_child, sig == SIGHUP ? SIGTERM : sig);
}

/* The supervisor's exit code once a close signal came: 0 when the mode left
 * by itself or by that signal (the JVM without a handler exits 128 + n),
 * else what cut it short, so a lost save never looks like a clean end. */
static int closed_exit(int code, int signalled) {
    if (signalled) return signalled == SIGTERM || signalled == SIGINT ? 0 : 128 + signalled;
    switch (code) {
        case 0: case 10: case 11: case 12:
        case 128 + SIGTERM: case 128 + SIGINT: return 0;
        case 2: return 2;
        case 13: return 3;
        case 14: return 5;
        default: return 70;
    }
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
 * JvmAppDirs.resolve (JOEY64_HOME, which --home sets, else XDG_DATA_HOME,
 * else ~/.local/share/joey64). */
static void files_logs_dir(char *out, size_t size) {
    const char *explicit_home = getenv("JOEY64_HOME");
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
static void append_exit(const char *run, pid_t pid,
                        int code, int signalled) {
    char dir[PATH_MAX], path[PATH_MAX], session_path[PATH_MAX], session[128] = "";
    files_logs_dir(dir, sizeof dir);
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

/* The JVM's cache too (JvmAppDirs.resolve): run/ is how the two talk. */
static void cache_dir(char *out, size_t size) {
    const char *explicit_home = getenv("JOEY64_HOME");
    if (explicit_home && *explicit_home) {
        snprintf(out, size, "%s/cache", explicit_home);
        return;
    }
    const char *xdg = getenv("XDG_CACHE_HOME");
    if (xdg && *xdg) snprintf(out, size, "%s/joey64", xdg);
    else {
        const char *home = getenv("HOME");
        snprintf(out, size, "%s/.cache/joey64", home ? home : "/tmp");
    }
}

static int valid_tier(const char *tier) {
    return tier && (strcmp(tier, "constrained") == 0 ||
                    strcmp(tier, "standard") == 0 ||
                    strcmp(tier, "roomy") == 0);
}

/* The linux.json tier override (item 14 section 7): $JOEY64_HOME/linux.json,
 * else $XDG_CONFIG_HOME/joey64/linux.json, else ~/.config/joey64/linux.json.
 * Android never reads or writes it. Returns a static string or NULL. */
static const char *linux_json_tier(void) {
    static char tier[16];
    char path[PATH_MAX];
    const char *home = getenv("JOEY64_HOME");
    const char *xdg = getenv("XDG_CONFIG_HOME");
    const char *user_home = getenv("HOME");
    if (home && *home) snprintf(path, sizeof path, "%s/linux.json", home);
    else if (xdg && *xdg) snprintf(path, sizeof path, "%s/joey64/linux.json", xdg);
    else snprintf(path, sizeof path, "%s/.config/joey64/linux.json",
                  user_home ? user_home : "/tmp");
    char buf[1024];
    if (!read_small(path, buf, sizeof buf)) return NULL;
    const char *p = strstr(buf, "\"tier\"");
    if (!p) return NULL;
    p = strchr(p, ':');
    if (!p) return NULL;
    p++;
    while (*p == ' ' || *p == '\t') p++;
    if (*p != '"') return NULL; /* null or junk: no override */
    p++;
    size_t n = 0;
    while (p[n] && p[n] != '"' && n < sizeof tier - 1) { tier[n] = p[n]; n++; }
    tier[n] = '\0';
    return valid_tier(tier) ? tier : NULL;
}

/* Heap tier (item 14 section 7): the override (JOEY64_TIER, else
 * linux.json), else MemTotal: constrained under 1.5 GiB, roomy from
 * 4 GiB, standard between. The JVM's full probe may lower other
 * defaults further but never changes a running JVM's heap.
 * JOEY64_MEMINFO overrides the file (the supervisor test feeds a fake).
 * *source says where the choice came from: env, file or auto. */
static const char *pick_tier(const char **source) {
    const char *override = getenv("JOEY64_TIER");
    if (valid_tier(override)) { *source = "env"; return override; }
    if (override && *override)
        fprintf(stderr, "joey64: JOEY64_TIER=%s is not constrained, standard or roomy; ignoring\n",
                override);
    const char *file_tier = linux_json_tier();
    if (file_tier) { *source = "file"; return file_tier; }
    *source = "auto";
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
    if (mem_kb < 1536LL * 1024) return "constrained";
    if (mem_kb >= 4096LL * 1024) return "roomy";
    return "standard";
}

/* Read joey64.jvmopts: sections [common], [constrained], [standard],
 * [roomy], one flag per line, '#' comments. ${CACHE} and ${APP} expand.
 * Returns the number of flags appended to argv. */
static int read_jvmopts(const char *path, const char *tier, const char *app,
                        const char *cache, const char *mode, const char *version,
                        char **argv, int max) {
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
            else if (strncmp(p, "${MODE}", 7) == 0) { strncat(expanded, mode, sizeof expanded - strlen(expanded) - 1); p += 7; }
            else if (strncmp(p, "${VERSION}", 10) == 0) { strncat(expanded, version, sizeof expanded - strlen(expanded) - 1); p += 10; }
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

/* Java: JOEY64_JAVA (tests), else the bundled jlink runtime (jre/ in the
 * tarball, runtime/ in the proof dist), else JAVA_HOME, else PATH. */
static void find_java(const char *app, char *out, size_t size) {
    const char *java_env = getenv("JOEY64_JAVA");
    if (java_env && *java_env) { snprintf(out, size, "%s", java_env); return; }
    snprintf(out, size, "%s/jre/bin/java", app);
    if (access(out, X_OK) == 0) return;
    snprintf(out, size, "%s/runtime/bin/java", app);
    if (access(out, X_OK) == 0) return;
    const char *java_home = getenv("JAVA_HOME");
    if (java_home && *java_home) snprintf(out, size, "%s/bin/java", java_home);
    else snprintf(out, size, "java");
}

static int is_jar(const struct dirent *entry) {
    size_t len = strlen(entry->d_name);
    return len > 4 && strcmp(entry->d_name + len - 4, ".jar") == 0;
}

/* Jars: lib/app in the tarball, lib in the proof dist. Named one by one in
 * the order of their names: java's own "*" takes the folder's order, which is
 * another one on another file system, and a class archive only fits the order
 * it was made with. */
static char *classpath_of(const char *app) {
    char dir[PATH_MAX];
    snprintf(dir, sizeof dir, "%s/lib/app", app);
    struct stat st;
    if (stat(dir, &st) != 0 || !S_ISDIR(st.st_mode)) snprintf(dir, sizeof dir, "%s/lib", app);
    struct dirent **jars = NULL;
    int count = scandir(dir, &jars, is_jar, alphasort);
    size_t size = strlen(dir) + 8;
    for (int i = 0; i < count; i++) size += strlen(dir) + strlen(jars[i]->d_name) + 2;
    char *out = malloc(size);
    if (!out) { fprintf(stderr, "joey64: out of memory\n"); exit(70); }
    size_t at = 0;
    out[0] = '\0';
    for (int i = 0; i < count; i++) {
        at += snprintf(out + at, size - at, "%s%s/%s", i ? ":" : "", dir, jars[i]->d_name);
        free(jars[i]);
    }
    free(jars);
    if (!at) snprintf(out, size, "%s/*", dir);
    return out;
}

/* Whether lib/cds is for the folder this install is in: the JVM takes an
 * archive only with the jars' paths it was made with. */
static int shipped_archives_fit(const char *app) {
    char path[PATH_MAX], place[PATH_MAX] = "", here[PATH_MAX];
    snprintf(path, sizeof path, "%s/lib/cds/place", app);
    FILE *f = fopen(path, "r");
    if (!f) return 0;
    if (!fgets(place, sizeof place, f)) place[0] = '\0';
    fclose(f);
    place[strcspn(place, "\r\n")] = '\0';
    return realpath(app, here) && strcmp(here, place) == 0;
}

/* Where a mode's class archive comes from, as JVM options in args (two at
 * most); returns their number. Without one the library's and the game's
 * classes are read and checked at every start.
 * - The release has one for each mode in lib/cds (devtools/linux/add-cds.sh),
 *   for thimsy-os's folder, which lib/cds/place names.
 * - JOEY64_MAKE_ARCHIVES=<folder> is how the release's are made: this run
 *   writes its own there as it ends.
 * - Without a shipped one for this folder, the first run that ends with
 *   nobody waiting for it writes one into the cache (ProcessEnd.kt).
 * JOEY64_ARCHIVE tells the mode which end writes one: "make", "first" or "". */
static int archive_options(const char *app, const char *mode, const char *own, int had_own,
                           char args[2][PATH_MAX + 64]) {
    char shipped[PATH_MAX];
    const char *make = getenv("JOEY64_MAKE_ARCHIVES");
    snprintf(shipped, sizeof shipped, "%s/lib/cds/joey64-%s.jsa", app, mode);
    if (make && *make) {
        setenv("JOEY64_ARCHIVE", "make", 1);
        snprintf(args[0], sizeof args[0], "-XX:ArchiveClassesAtExit=%s/joey64-%s.jsa", make, mode);
        return 1;
    }
    if (shipped_archives_fit(app) && access(shipped, R_OK) == 0) {
        setenv("JOEY64_ARCHIVE", "", 1);
        snprintf(args[0], sizeof args[0], "-XX:SharedArchiveFile=%s", shipped);
        return 1;
    }
    setenv("JOEY64_ARCHIVE", had_own ? "" : "first", 1);
    snprintf(args[0], sizeof args[0], "-XX:+AutoCreateSharedArchive");
    snprintf(args[1], sizeof args[1], "-XX:SharedArchiveFile=%s", own);
    return 2;
}

/* A frontend may mount the install fresh for each launch, so the JVM then pages its files in one fault at a
 * time from a cold cache: 1.0 s of the 8 s to the library's first picture on an RK3566. Asks the kernel to
 * read them now, without waiting for it. JOEY64_READAHEAD=0 leaves it out. */
static void read_one_ahead(const char *path) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return;
    posix_fadvise(fd, 0, 0, POSIX_FADV_WILLNEED);
    close(fd);
}

static void read_ahead(const char *app, const char *mode) {
    const char *off = getenv("JOEY64_READAHEAD");
    if (off && strcmp(off, "0") == 0) return;
    static const char *const files[] = {"jre/lib/server/libjvm.so", "jre/lib/server/classes.jsa",
                                        "jre/lib/modules"};
    static const char *const dirs[] = {"lib/app", "lib/native"};
    char path[PATH_MAX];
    for (size_t i = 0; i < sizeof files / sizeof files[0]; i++) {
        snprintf(path, sizeof path, "%s/%s", app, files[i]);
        read_one_ahead(path);
    }
    snprintf(path, sizeof path, "%s/lib/cds/joey64-%s.jsa", app, mode);
    read_one_ahead(path);
    for (size_t i = 0; i < sizeof dirs / sizeof dirs[0]; i++) {
        char dir[PATH_MAX];
        snprintf(dir, sizeof dir, "%s/%s", app, dirs[i]);
        DIR *d = opendir(dir);
        if (!d) continue;
        struct dirent *entry;
        while ((entry = readdir(d)) != NULL) {
            if (entry->d_name[0] == '.') continue;
            if (snprintf(path, sizeof path, "%s/%s", dir, entry->d_name) < (int) sizeof path) read_one_ahead(path);
        }
        closedir(d);
    }
}

/* The version string for CDS archive names: share/joey64/VERSION's
 * "version:" line, sanitised; "dev" when there is no VERSION file. */
static void version_of(const char *app, char *out, size_t size) {
    char path[PATH_MAX], buf[2048];
    snprintf(path, sizeof path, "%s/share/joey64/VERSION", app);
    snprintf(out, size, "dev");
    if (!read_small(path, buf, sizeof buf)) return;
    const char *p = strstr(buf, "version:");
    if (!p) return;
    p += strlen("version:");
    while (*p == ' ') p++;
    size_t n = 0;
    while (p[n] && p[n] != '\n' && p[n] != ' ' && n < size - 1) {
        char c = p[n];
        out[n] = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
                 (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '_'
                     ? c : '-';
        n++;
    }
    if (n) out[n] = '\0';
}

static const char *HELP_TEXT =
    "Joey64 for Linux, built from the KristopherTadlock fork; not an official Joey64 release.\n"
    "\n"
    "Usage:\n"
    "  joey64                       the library\n"
    "  joey64 [--] <game file>      play this game, then return to the caller\n"
    "  joey64 --probe               print the capability report as JSON, exit 0\n"
    "  joey64 --version             print version, fork commit and core commit, exit 0\n"
    "  joey64 --help                this text\n"
    "\n"
    "Game files: .z64, .n64, .v64, plain or in a .zip or .7z (the first N64 ROM\n"
    "inside is played); 64DD .ndd and .d64 disks (a disk boots alone with the IPL).\n"
    "No option passes game data: saves, states and per-game settings follow the\n"
    "file name, and Settings > Saves > Continue on Play applies.\n"
    "\n"
    "Exit codes: 0 normal end, 2 bad arguments or unreadable file, 3 the game\n"
    "did not start, 4 another Joey64 is running, 5 no usable display, input or\n"
    "GL path, 70 crash, 128+n killed by signal n.\n";

/* A frontend game file's extension (item 14 section 1). */
static int accepted_game(const char *path) {
    const char *dot = strrchr(path, '.');
    if (!dot || dot == path) return 0;
    static const char *exts[] = {"z64", "n64", "v64", "zip", "7z", "ndd", "d64"};
    for (size_t i = 0; i < sizeof exts / sizeof *exts; i++)
        if (strcasecmp(dot + 1, exts[i]) == 0) return 1;
    return 0;
}

int main(int argc, char **argv) {
    /* --home is JOEY64_HOME for this run: one answer for the folders used
     * here and for every JVM started. */
    for (int i = 1; i < argc && strcmp(argv[i], "--") != 0; i++) {
        if (strcmp(argv[i], "--home") == 0 && i + 1 < argc) setenv("JOEY64_HOME", argv[++i], 1);
        else if (strncmp(argv[i], "--home=", 7) == 0) setenv("JOEY64_HOME", argv[i] + 7, 1);
    }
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
                     strcmp(argv[1], "--warm2") == 0 ||
                     (strcmp(argv[1], "--probe") == 0 && argc == 2))) {
        char java_path[PATH_MAX], native_prop[PATH_MAX + 32];
        char tmp_prop[PATH_MAX + 32], install_prop[PATH_MAX + 32];
        find_java(app, java_path, sizeof java_path);
        char *classpath = classpath_of(app);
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

    /* The public command line (item 14 section 1), before the lock:
     * --help and --version answer without starting anything; a game file
     * is validated here (exit 2) and handed to the game JVM as
     * --frontend=<abs path>. --home/--dev are internal (item 12) and ride
     * along; every other option is refused, so no frontend can name a
     * state, a cartridge or a room. */
    const char *game_arg = NULL;
    int seen_dashdash = 0;
    for (int i = 1; i < argc; i++) {
        const char *a = argv[i];
        if (!seen_dashdash && strcmp(a, "--") == 0) { seen_dashdash = 1; continue; }
        if (!seen_dashdash && (strcmp(a, "--help") == 0 || strcmp(a, "-h") == 0)) {
            if (argc != 2) {
                fprintf(stderr, "joey64: --help takes no other arguments\n");
                return 2;
            }
            fputs(HELP_TEXT, stdout);
            return 0;
        }
        if (!seen_dashdash && strcmp(a, "--version") == 0) {
            if (argc != 2) {
                fprintf(stderr, "joey64: --version takes no other arguments\n");
                return 2;
            }
            char version_path[PATH_MAX], version_text[4096];
            snprintf(version_path, sizeof version_path, "%s/share/joey64/VERSION", app);
            if (read_small(version_path, version_text, sizeof version_text)) {
                fputs(version_text, stdout);
                if (!strchr(version_text, '\n') ||
                    version_text[strlen(version_text) - 1] != '\n') putchar('\n');
            } else {
                printf("Joey64 for Linux (dev build), built from the KristopherTadlock "
                       "fork; not an official Joey64 release\n");
            }
            return 0;
        }
        if (!seen_dashdash && (strcmp(a, "--home") == 0 || strcmp(a, "--dev") == 0)) {
            if (i + 1 >= argc) {
                fprintf(stderr, "joey64: %s needs a value\n", a);
                return 2;
            }
            i++;
            continue;
        }
        if (!seen_dashdash && (strncmp(a, "--home=", 7) == 0 ||
                               strncmp(a, "--dev=", 6) == 0)) continue;
        if (!seen_dashdash && a[0] == '-' && a[1] != '\0') {
            fprintf(stderr, "joey64: unknown option %s (try --help)\n", a);
            return 2;
        }
        if (game_arg) {
            fprintf(stderr, "joey64: one game file at a time\n");
            return 2;
        }
        game_arg = a;
    }
    char frontend_path[PATH_MAX] = "";
    if (game_arg) {
        struct stat st;
        if (stat(game_arg, &st) != 0) {
            fprintf(stderr, "joey64: no such game file: %s\n", game_arg);
            return 2;
        }
        if (S_ISDIR(st.st_mode)) {
            fprintf(stderr, "joey64: %s is a folder, not a game file\n", game_arg);
            return 2;
        }
        if (access(game_arg, R_OK) != 0) {
            fprintf(stderr, "joey64: cannot read %s\n", game_arg);
            return 2;
        }
        if (!accepted_game(game_arg)) {
            fprintf(stderr, "joey64: %s is not a game file Joey64 starts "
                            "(.z64, .n64, .v64, .zip, .7z, .ndd, .d64)\n", game_arg);
            return 2;
        }
        if (!realpath(game_arg, frontend_path))
            snprintf(frontend_path, sizeof frontend_path, "%s", game_arg);
    }

    /* The lock, held for the supervisor's lifetime. A second joey64
     * exits with a message (exit 4, item 14's decided code); no ROM is
     * handed to the running instance. */
    char lock_path[PATH_MAX];
    const char *runtime_dir = getenv("XDG_RUNTIME_DIR");
    if (runtime_dir && *runtime_dir) {
        char lock_dir[PATH_MAX];
        snprintf(lock_dir, sizeof lock_dir, "%s/joey64", runtime_dir);
        mkdirs(lock_dir);
        snprintf(lock_path, sizeof lock_path, "%s/joey64.lock", lock_dir);
    } else {
        snprintf(lock_path, sizeof lock_path, "%s/joey64.lock", run);
    }
    /* O_CLOEXEC: the JVM child must not inherit the lock, or a killed
     * supervisor would leave it held by the game process. */
    int lock_fd = open(lock_path, O_CREAT | O_RDWR | O_CLOEXEC, 0644);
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
        return 5;
    }

    /* CDS archives are per mode and version (item 14 section 5):
     * joey64-<version>-<mode>.jsa in the cache. Other versions' archives
     * are deleted; a stale one (older than the jars) is deleted too,
     * because AutoCreateSharedArchive warns and runs without a stale
     * archive forever instead of regenerating it. */
    char version[64];
    version_of(app, version, sizeof version);
    {
        char keep_launcher[128], keep_game[128];
        snprintf(keep_launcher, sizeof keep_launcher, "joey64-%s-launcher.jsa", version);
        snprintf(keep_game, sizeof keep_game, "joey64-%s-game.jsa", version);
        DIR *dir = opendir(cache);
        if (dir) {
            struct dirent *entry;
            while ((entry = readdir(dir)) != NULL) {
                const char *name = entry->d_name;
                size_t len = strlen(name);
                if (strncmp(name, "joey64-", 7) != 0 || len < 4 ||
                    strcmp(name + len - 4, ".jsa") != 0) continue;
                if (strcmp(name, keep_launcher) == 0 || strcmp(name, keep_game) == 0) {
                    /* Stale against the jars? Delete to recreate. */
                    char jsa[PATH_MAX];
                    snprintf(jsa, sizeof jsa, "%s/%s", cache, name);
                    struct stat jsa_st;
                    if (stat(jsa, &jsa_st) != 0) continue;
                    const char *jar_dirs[2];
                    char lib_app[PATH_MAX], lib[PATH_MAX];
                    snprintf(lib_app, sizeof lib_app, "%s/lib/app", app);
                    snprintf(lib, sizeof lib, "%s/lib", app);
                    jar_dirs[0] = lib_app;
                    jar_dirs[1] = lib;
                    int stale = 0;
                    for (int d = 0; d < 2 && !stale; d++) {
                        DIR *jdir = opendir(jar_dirs[d]);
                        if (!jdir) continue;
                        struct dirent *jentry;
                        while ((jentry = readdir(jdir)) != NULL) {
                            size_t jlen = strlen(jentry->d_name);
                            if (jlen < 4 || strcmp(jentry->d_name + jlen - 4, ".jar") != 0)
                                continue;
                            char jar[PATH_MAX];
                            snprintf(jar, sizeof jar, "%s/%s", jar_dirs[d], jentry->d_name);
                            struct stat jar_st;
                            if (stat(jar, &jar_st) == 0 && jar_st.st_mtime > jsa_st.st_mtime) {
                                stale = 1;
                                break;
                            }
                        }
                        closedir(jdir);
                    }
                    if (stale) unlink(jsa);
                    continue;
                }
                char other[PATH_MAX];
                snprintf(other, sizeof other, "%s/%s", cache, name);
                unlink(other);
            }
            closedir(dir);
        }
    }

    const char *tier_source = "auto";
    const char *tier = pick_tier(&tier_source);
    setenv("JOEY64_TIER", tier, 1);
    setenv("JOEY64_TIER_SOURCE", tier_source, 1);
    /* Mesa's Panfrost (Mali, GLES) without compressed textures and framebuffers: each new texture is made compressed,
     * then converted when it is first written, 0.4 ms for even a small one. Mali-G52, GLideN64: Perfect Dark 124 ->
     * 201 % of full speed, 71 -> 137 at 2x, GoldenEye's worst frames 105 -> 68 ms, no game slower. Only Panfrost reads
     * it, once, when the display opens. */
    setenv("PAN_MESA_DEBUG", "noafbc", 0);

    char java_path[PATH_MAX];
    find_java(app, java_path, sizeof java_path);

    char *classpath = classpath_of(app);
    char jvmopts_path[PATH_MAX];
    snprintf(jvmopts_path, sizeof jvmopts_path, "%s/joey64.jvmopts", app);

    /* The GLX shim must win over libGL (design section 3): preload the
     * shell library, which exports glXGetProcAddress forwarding to
     * eglGetProcAddress. Before it the JVM's own signal chaining, so that
     * a crash in the core reaches the host's handler, which writes the
     * save (design 02 section 7). */
    {
        char jsig[PATH_MAX + 32] = "", combined[PATH_MAX * 4];
        char *slash = strrchr(java_path, '/');
        if (slash)
            snprintf(jsig, sizeof jsig, "%.*s/../lib/libjsig.so", (int)(slash - java_path), java_path);
        int has_jsig = *jsig && access(jsig, R_OK) == 0;
        const char *existing = getenv("LD_PRELOAD");
        int more = existing && *existing;
        snprintf(combined, sizeof combined, "%s%s%s/libjoey64shell.so%s%s",
                 has_jsig ? jsig : "", has_jsig ? ":" : "", native_dir,
                 more ? ":" : "", more ? existing : "");
        setenv("LD_PRELOAD", combined, 1);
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

    /* Item 12: --dev rides to every JVM mode (the dev switches must
     * survive the re-exec into game mode; release builds ignore them in
     * the JVM). JOEY64_DEV and --home already ride the environment. */
    const char *dev_arg = NULL;
    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "--dev") == 0 && i + 1 < argc) dev_arg = argv[++i];
        else if (strncmp(argv[i], "--dev=", 6) == 0) dev_arg = argv[i] + 6;
    }
    char dev_child[256] = "";
    if (dev_arg) snprintf(dev_child, sizeof dev_child, "--dev=%s", dev_arg);

    /* A frontend start goes straight to game mode and never opens the
     * library; anything else starts in the library (item 14 section 1). */
    const char *mode = *frontend_path ? "game" : "launcher";
    int return_to_frontend = *frontend_path != '\0';
    int frontend_pending = *frontend_path != '\0'; /* pass --frontend once */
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
            if (!frontend_pending)
                return_to_frontend = next_return_to_frontend(run);
            char progress[PATH_MAX];
            snprintf(progress, sizeof progress, "%s/progress", run);
            unlink(progress);
        }

        char *child_argv[128];
        int n = 0;
        child_argv[n++] = java_path;
        char archive[PATH_MAX], archive_args[2][PATH_MAX + 64];
        snprintf(archive, sizeof archive, "%s/joey64-%s-%s.jsa", cache, version, mode);
        struct stat archive_before;
        int had_archive = stat(archive, &archive_before) == 0;
        int archive_n = archive_options(app, mode, archive, had_archive, archive_args);
        for (int i = 0; i < archive_n; i++) child_argv[n++] = archive_args[i];
        n += read_jvmopts(jvmopts_path, tier, app, cache, mode, version,
                          child_argv + n, 100 - n);
        char native_prop[PATH_MAX + 32], skiko_prop[PATH_MAX + 32];
        char fonts_prop[PATH_MAX + 32], tmp_prop[PATH_MAX + 32];
        char library_prop[PATH_MAX + 32], install_prop[PATH_MAX + 32];
        snprintf(native_prop, sizeof native_prop, "-Djoey64.nativeDir=%s", native_dir);
        snprintf(library_prop, sizeof library_prop, "-Djava.library.path=%s", native_dir);
        snprintf(install_prop, sizeof install_prop, "-Djoey64.install=%s", app);
        snprintf(skiko_prop, sizeof skiko_prop, "-Dskiko.library.path=%s", native_dir);
        snprintf(fonts_prop, sizeof fonts_prop, "-Djoey64.fontsDir=%s/lib/fonts", app);
        snprintf(tmp_prop, sizeof tmp_prop, "-Djava.io.tmpdir=%s", tmpdir);
        child_argv[n++] = native_prop;
        child_argv[n++] = library_prop;
        child_argv[n++] = install_prop;
        child_argv[n++] = skiko_prop;
        child_argv[n++] = fonts_prop;
        child_argv[n++] = tmp_prop;
        child_argv[n++] = "-cp";
        child_argv[n++] = classpath;
        child_argv[n++] = "com.joeysretro.joey64.linux.MainKt";
        char mode_arg[64];
        snprintf(mode_arg, sizeof mode_arg, "--mode=%s", mode);
        child_argv[n++] = mode_arg;
        char frontend_child[PATH_MAX + 16] = "";
        if (frontend_pending && strcmp(mode, "game") == 0) {
            snprintf(frontend_child, sizeof frontend_child, "--frontend=%s", frontend_path);
            child_argv[n++] = frontend_child;
            frontend_pending = 0;
        }
        if (*dev_child) child_argv[n++] = dev_child;
        child_argv[n] = NULL;

        fprintf(stderr, "joey64: starting %s mode (tier %s, %s)\n", mode, tier, tier_source);
        /* The child's stderr is teed through a pipe: forwarded to ours
         * unchanged, last 50 lines kept for last-crash.txt. */
        int err_pipe[2];
        if (pipe(err_pipe) != 0) { err_pipe[0] = err_pipe[1] = -1; }
        /* A close signal from here to g_child being set waits, so it is
         * neither lost between two modes nor left unforwarded. */
        sigset_t closing, before;
        sigemptyset(&closing);
        sigaddset(&closing, SIGTERM);
        sigaddset(&closing, SIGINT);
        sigaddset(&closing, SIGHUP);
        sigprocmask(SIG_BLOCK, &closing, &before);
        if (g_term_at) return 0; /* closed between two modes: start no other */
        read_ahead(app, mode);
        pid_t pid = fork();
        if (pid < 0) {
            fprintf(stderr, "joey64: fork failed: %s\n", strerror(errno));
            return 70;
        }
        if (pid == 0) {
            signal(SIGTERM, SIG_DFL);
            signal(SIGINT, SIG_DFL);
            signal(SIGHUP, SIG_DFL);
            sigprocmask(SIG_SETMASK, &before, NULL);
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
        sigprocmask(SIG_SETMASK, &before, NULL);
        if (err_pipe[1] >= 0) close(err_pipe[1]);
        int status = 0, reaped = 0, killed = 0;
        int grace = strcmp(mode, "launcher") == 0 ? LIBRARY_GRACE_S : CLOSE_GRACE_S;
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
            if (g_term_at && !killed && term_clock() - g_term_at >= grace) {
                fprintf(stderr, "joey64: %s mode did not exit within %d s of the signal; "
                                "killing it%s\n", mode, grace,
                        grace == CLOSE_GRACE_S ? " (its last save may be lost)" : "");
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
        append_exit(run, pid, code, signalled);
        t0 = monotonic_ns();
        /* The JVM writes the class archive once, at the end of the first run,
         * and adds nothing to it later. A run that crashed or was closed on its
         * way up may have loaded few of the classes (RG ARC-D, 2026-12-28: a
         * library that ended before its first frame, a game closed after
         * 2.6 s), and every later start would do with those. The next run
         * writes one of its own. A crash or a close the program sees itself
         * ends without writing one (ProcessEnd.kt); this is for the others. */
        struct stat archive_after;
        int ended = !signalled && (code == 0 || (code >= 10 && code <= 12));
        if ((g_term_at || !ended) && stat(archive, &archive_after) == 0 &&
            (!had_archive || archive_after.st_ino != archive_before.st_ino ||
             archive_after.st_mtime != archive_before.st_mtime))
            unlink(archive);
        /* After a close signal the end is a shutdown, not a crash to relaunch from. */
        if (g_term_at) return closed_exit(code, signalled);
        if (!signalled) {
            if (code == 0) return 0;
            if (code == 2) return 2;
            /* Internal 13/14: the game did not start / no usable display. */
            if (code == 13) return 3;
            if (code == 14) return 5;
            if (code == 10 || code == 12) { mode = "game"; continue; }
            if (code == 11) {
                /* Quit-to-library after a frontend start returns to the
                 * caller; the library never opens for it. */
                if (return_to_frontend) return 0;
                mode = "launcher";
                continue;
            }
        }
        /* Crash: any other code (3 is ExitOnOutOfMemoryError), or a signal. */
        if (signalled)
            fprintf(stderr, "joey64: %s mode killed by signal %d\n", mode, signalled);
        else
            fprintf(stderr, "joey64: %s mode exited %d (crash)\n", mode, code);
        if (strcmp(mode, "game") == 0) {
            write_crash_result(run);
            if (return_to_frontend) return signalled ? 128 + signalled : 70;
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
                return signalled ? 128 + signalled : 70;
            }
            mode = "launcher";
            continue;
        }
    }
}
