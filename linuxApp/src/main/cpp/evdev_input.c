/* Kernel input reader (item 5 design section 1): pads, keyboards and
 * touchscreens from /dev/input/event*, epoll over every open node plus an
 * inotify watch on /dev/input for hotplug. Capabilities from EVIOCGBIT /
 * EVIOCGABS / EVIOCGID / EVIOCGNAME / EVIOCGUNIQ / EVIOCGPROP; rumble from
 * EVIOCSFF (FF_RUMBLE). Never grabs a device (EVIOCGRAB): an Android app
 * cannot, and the firmware's own hotkeys must keep working.
 *
 * The Kotlin reader thread calls poll(); records are 32 bytes:
 * kind, fd, type, code, value, timeMs lo, timeMs hi, reserved.
 * Kinds: 1 event, 2 node added, 3 node removed. A node that is not
 * readable yet (the device manager setting permissions) is retried for
 * up to a second. A read error ENODEV closes the node at once.
 */
#define _GNU_SOURCE
#include <jni.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <linux/input.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/epoll.h>
#include <sys/eventfd.h>
#include <sys/inotify.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#define JNI_FN(name) Java_com_joeysretro_joey64_linux_input_EvdevNative_##name
#define MAX_NODES 64
#define INPUT_DIR "/dev/input"

struct node {
    int fd;
    char path[PATH_MAX];
    char name[256];
    char uniq[256];
    char parent[PATH_MAX];
    int ff_effect; /* uploaded FF_RUMBLE effect id, or -1 */
    int dead;
    int last_fd; /* fd before close, so nodePath still answers for a removal record */
};

static struct node g_nodes[MAX_NODES];
static int g_epoll = -1;
static int g_inotify = -1;
static int g_wake = -1; /* eventfd: interrupt() ends a waiting poll */

struct retry {
    char path[PATH_MAX];
    long long deadline_ms;
};
static struct retry g_retries[MAX_NODES];
static int g_retry_count = 0;
/* Fds named by removal records in the current poll batch: a node opened in
 * the same batch must not reuse one, or Kotlin's nodePath(fd) for the
 * removal would answer with the new node's path. */
static int g_removed_fds[MAX_NODES];
static int g_removed_count = 0;

static long long now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static struct node *node_by_fd(int fd) {
    for (int i = 0; i < MAX_NODES; i++)
        if (g_nodes[i].fd == fd && fd >= 0) return &g_nodes[i];
    return NULL;
}

static struct node *node_by_path(const char *path) {
    for (int i = 0; i < MAX_NODES; i++)
        if (g_nodes[i].fd >= 0 && strcmp(g_nodes[i].path, path) == 0) return &g_nodes[i];
    return NULL;
}

static void read_parent(struct node *n, const char *event_name) {
    /* /sys/class/input/eventN/device/device, resolved: nodes of one
     * physical device share it (a keyboard node plus a gamepad node). */
    char link[PATH_MAX];
    snprintf(link, sizeof link, "/sys/class/input/%s/device/device", event_name);
    char resolved[PATH_MAX];
    if (realpath(link, resolved)) {
        snprintf(n->parent, sizeof n->parent, "%s", resolved);
    } else {
        n->parent[0] = '\0';
    }
}

/* Open one node; returns the fd, or -1 (retry later when [retry] set). */
static int open_node(const char *path, int *retry) {
    *retry = 0;
    if (node_by_path(path)) return -1;
    int fd = open(path, O_RDWR | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) fd = open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) {
        if (errno == EACCES || errno == EPERM) *retry = 1;
        return -1;
    }
    for (int i = 0; i < g_removed_count; i++) {
        if (fd == g_removed_fds[i]) {
            int moved = fcntl(fd, F_DUPFD_CLOEXEC, 64);
            if (moved >= 0) { close(fd); fd = moved; }
            break;
        }
    }
    struct node *slot = NULL;
    /* Prefer a slot that is not holding a just-removed node's path for
     * the current poll batch's removal record. */
    for (int i = 0; i < MAX_NODES && !slot; i++)
        if (g_nodes[i].fd < 0 && g_nodes[i].dead != 1) slot = &g_nodes[i];
    for (int i = 0; i < MAX_NODES && !slot; i++)
        if (g_nodes[i].fd < 0) slot = &g_nodes[i];
    if (!slot) { close(fd); return -1; }
    memset(slot, 0, sizeof *slot);
    slot->fd = fd;
    slot->ff_effect = -1;
    snprintf(slot->path, sizeof slot->path, "%s", path);
    if (ioctl(fd, EVIOCGNAME(sizeof slot->name), slot->name) < 0) slot->name[0] = '\0';
    if (ioctl(fd, EVIOCGUNIQ(sizeof slot->uniq), slot->uniq) < 0) slot->uniq[0] = '\0';
    const char *base = strrchr(path, '/');
    read_parent(slot, base ? base + 1 : path);
    struct epoll_event ev = { .events = EPOLLIN, .data.fd = fd };
    epoll_ctl(g_epoll, EPOLL_CTL_ADD, fd, &ev);
    return fd;
}

static void close_node(struct node *n) {
    if (n->fd < 0) return;
    epoll_ctl(g_epoll, EPOLL_CTL_DEL, n->fd, NULL);
    close(n->fd);
    n->last_fd = n->fd;
    n->fd = -1;
    n->dead = 1;
}

static void queue_retry(const char *path) {
    for (int i = 0; i < g_retry_count; i++)
        if (strcmp(g_retries[i].path, path) == 0) return;
    if (g_retry_count >= MAX_NODES) return;
    snprintf(g_retries[g_retry_count].path, PATH_MAX, "%s", path);
    g_retries[g_retry_count].deadline_ms = now_ms() + 1000;
    g_retry_count++;
}

JNIEXPORT jboolean JNICALL JNI_FN(open)(JNIEnv *env, jobject thiz) {
    (void)env; (void)thiz;
    for (int i = 0; i < MAX_NODES; i++) g_nodes[i].fd = -1;
    g_epoll = epoll_create1(EPOLL_CLOEXEC);
    if (g_epoll < 0) return JNI_FALSE;
    g_inotify = inotify_init1(IN_NONBLOCK | IN_CLOEXEC);
    if (g_inotify >= 0) {
        inotify_add_watch(g_inotify, INPUT_DIR,
                          IN_CREATE | IN_ATTRIB | IN_DELETE | IN_MOVED_TO);
        struct epoll_event ev = { .events = EPOLLIN, .data.fd = g_inotify };
        epoll_ctl(g_epoll, EPOLL_CTL_ADD, g_inotify, &ev);
    }
    g_wake = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    if (g_wake >= 0) {
        struct epoll_event ev = { .events = EPOLLIN, .data.fd = g_wake };
        epoll_ctl(g_epoll, EPOLL_CTL_ADD, g_wake, &ev);
    }
    DIR *dir = opendir(INPUT_DIR);
    if (!dir) return JNI_FALSE;
    struct dirent *entry;
    int opened = 0;
    while ((entry = readdir(dir)) != NULL) {
        if (strncmp(entry->d_name, "event", 5) != 0) continue;
        char path[PATH_MAX];
        snprintf(path, sizeof path, INPUT_DIR "/%s", entry->d_name);
        int retry = 0;
        if (open_node(path, &retry) >= 0) opened++;
        else if (retry) queue_retry(path);
    }
    closedir(dir);
    /* The first poll reports every open node as added. */
    for (int i = 0; i < MAX_NODES; i++)
        if (g_nodes[i].fd >= 0) g_nodes[i].dead = 2; /* pending announce */
    return opened > 0 || g_inotify >= 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL JNI_FN(close)(JNIEnv *env, jobject thiz) {
    (void)env; (void)thiz;
    for (int i = 0; i < MAX_NODES; i++) close_node(&g_nodes[i]);
    if (g_inotify >= 0) close(g_inotify);
    if (g_wake >= 0) close(g_wake);
    if (g_epoll >= 0) close(g_epoll);
    g_inotify = g_wake = g_epoll = -1;
    g_retry_count = 0;
}

/* Any thread: a poll that waits returns now. The reader is stopped with it,
 * rather than up to a whole poll timeout into a close. */
JNIEXPORT void JNICALL JNI_FN(interrupt)(JNIEnv *env, jobject thiz) {
    (void)env; (void)thiz;
    uint64_t one = 1;
    if (g_wake >= 0 && write(g_wake, &one, sizeof one) < 0) { /* already set: it wakes all the same */ }
}

static int emit(int32_t *records, int max, int count, int kind, int fd,
                int type, int code, int value, long long time_ms) {
    if (count >= max) return count;
    int32_t *r = records + count * 8;
    r[0] = kind; r[1] = fd; r[2] = type; r[3] = code; r[4] = value;
    r[5] = (int32_t)(time_ms & 0xffffffffLL);
    r[6] = (int32_t)(time_ms >> 32);
    r[7] = 0;
    return count + 1;
}

JNIEXPORT jint JNICALL JNI_FN(poll)(JNIEnv *env, jobject thiz, jint timeout_ms, jobject out) {
    (void)thiz;
    int32_t *records = (*env)->GetDirectBufferAddress(env, out);
    jlong capacity = (*env)->GetDirectBufferCapacity(env, out);
    if (!records || capacity < 32 || g_epoll < 0) return 0;
    int max = (int)(capacity / 32);
    int count = 0;
    g_removed_count = 0;

    /* Announce nodes opened at start (and retries that just opened). */
    for (int i = 0; i < MAX_NODES; i++) {
        if (g_nodes[i].fd >= 0 && g_nodes[i].dead == 2) {
            g_nodes[i].dead = 0;
            count = emit(records, max, count, 2, g_nodes[i].fd, 0, 0, 0, now_ms());
        }
    }
    if (count > 0) return count;

    int wait = timeout_ms;
    if (g_retry_count > 0 && (wait < 0 || wait > 100)) wait = 100;
    struct epoll_event events[32];
    int ready = epoll_wait(g_epoll, events, 32, wait);
    long long now = now_ms();

    /* Permission retries, up to a second after the node appeared. */
    for (int i = 0; i < g_retry_count;) {
        int retry = 0;
        int fd = open_node(g_retries[i].path, &retry);
        if (fd >= 0) {
            count = emit(records, max, count, 2, fd, 0, 0, 0, now);
            g_retries[i] = g_retries[--g_retry_count];
        } else if (!retry || now > g_retries[i].deadline_ms) {
            g_retries[i] = g_retries[--g_retry_count];
        } else {
            i++;
        }
    }

    for (int i = 0; i < ready; i++) {
        int fd = events[i].data.fd;
        if (fd == g_wake) {
            uint64_t n;
            while (read(g_wake, &n, sizeof n) > 0) { }
            continue;
        }
        if (fd == g_inotify) {
            char buf[4096];
            ssize_t n = read(g_inotify, buf, sizeof buf);
            for (char *p = buf; n > 0 && p < buf + n;) {
                struct inotify_event *e = (struct inotify_event *)p;
                p += sizeof(struct inotify_event) + e->len;
                if (e->len == 0 || strncmp(e->name, "event", 5) != 0) continue;
                char path[PATH_MAX];
                snprintf(path, sizeof path, INPUT_DIR "/%s", e->name);
                if (e->mask & (IN_CREATE | IN_ATTRIB | IN_MOVED_TO)) {
                    int retry = 0;
                    int nfd = open_node(path, &retry);
                    if (nfd >= 0) count = emit(records, max, count, 2, nfd, 0, 0, 0, now);
                    else if (retry) queue_retry(path);
                } else if (e->mask & IN_DELETE) {
                    struct node *node = node_by_path(path);
                    if (node) {
                        if (g_removed_count < MAX_NODES) g_removed_fds[g_removed_count++] = node->fd;
                        count = emit(records, max, count, 3, node->fd, 0, 0, 0, now);
                        /* Keep the slot until Kotlin has read the path:
                         * it asks nodePath(fd) for this record first, in
                         * the same poll batch. Mark dead; close now. */
                        close_node(node);
                    }
                }
            }
            continue;
        }
        struct node *node = node_by_fd(fd);
        if (!node) continue;
        struct input_event ev[64];
        ssize_t n;
        int gone = 0;
        while ((n = read(fd, ev, sizeof ev)) > 0) {
            int got = (int)(n / (ssize_t)sizeof(struct input_event));
            for (int j = 0; j < got; j++) {
                long long t = (long long)ev[j].time.tv_sec * 1000 +
                              ev[j].time.tv_usec / 1000;
                count = emit(records, max, count, 1, fd, ev[j].type,
                             ev[j].code, ev[j].value, t);
                if (count >= max) break;
            }
            if (count >= max) break;
        }
        if (n < 0 && (errno == ENODEV || errno == EIO)) gone = 1;
        if (events[i].events & (EPOLLHUP | EPOLLERR)) gone = 1;
        if (gone) {
            if (g_removed_count < MAX_NODES) g_removed_fds[g_removed_count++] = fd;
            count = emit(records, max, count, 3, fd, 0, 0, 0, now);
            close_node(node);
        }
    }
    return count;
}

static jstring string_or_null(JNIEnv *env, const char *s) {
    return s && s[0] ? (*env)->NewStringUTF(env, s) : NULL;
}

JNIEXPORT jstring JNICALL JNI_FN(nodePath)(JNIEnv *env, jobject thiz, jint fd) {
    (void)thiz;
    for (int i = 0; i < MAX_NODES; i++)
        if (g_nodes[i].fd == fd)
            return string_or_null(env, g_nodes[i].path);
    for (int i = 0; i < MAX_NODES; i++)
        if (g_nodes[i].dead == 1 && g_nodes[i].last_fd == fd)
            return string_or_null(env, g_nodes[i].path);
    return NULL;
}

JNIEXPORT jstring JNICALL JNI_FN(nodeName)(JNIEnv *env, jobject thiz, jint fd) {
    (void)thiz;
    struct node *n = node_by_fd(fd);
    return n ? string_or_null(env, n->name) : NULL;
}

JNIEXPORT jstring JNICALL JNI_FN(nodeUniq)(JNIEnv *env, jobject thiz, jint fd) {
    (void)thiz;
    struct node *n = node_by_fd(fd);
    return n ? string_or_null(env, n->uniq) : NULL;
}

JNIEXPORT jstring JNICALL JNI_FN(nodeParent)(JNIEnv *env, jobject thiz, jint fd) {
    (void)thiz;
    struct node *n = node_by_fd(fd);
    return n ? string_or_null(env, n->parent) : NULL;
}

JNIEXPORT jint JNICALL JNI_FN(fdForPath)(JNIEnv *env, jobject thiz, jstring path) {
    (void)thiz;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    struct node *n = p ? node_by_path(p) : NULL;
    if (p) (*env)->ReleaseStringUTFChars(env, path, p);
    return n ? n->fd : -1;
}

/* Layout: bus, vendor, product, version (ints), then key bits (96 bytes),
 * abs bits (8), rel bits (2), prop bits (4), ff bits (16), switch bits
 * (2, item 13: SW_LID), then per abs axis present, in axis order: min,
 * max, fuzz, flat, value, resolution. The switch bits fill what was the
 * alignment pad, so the axis ints stay 4-byte aligned. Never grabs. */
JNIEXPORT jint JNICALL JNI_FN(caps)(JNIEnv *env, jobject thiz, jint fd, jobject out) {
    (void)thiz;
    unsigned char *buf = (*env)->GetDirectBufferAddress(env, out);
    jlong capacity = (*env)->GetDirectBufferCapacity(env, out);
    if (!buf || capacity < 1024) return -1;
    struct input_id id = {0};
    if (ioctl(fd, EVIOCGID, &id) < 0) return -1;
    memset(buf, 0, (size_t)capacity);
    int32_t *ints = (int32_t *)buf;
    ints[0] = id.bustype;
    ints[1] = id.vendor;
    ints[2] = id.product;
    ints[3] = id.version;
    unsigned char *p = buf + 16;
    ioctl(fd, EVIOCGBIT(EV_KEY, 96), p); p += 96;
    unsigned char *abs_bits = p;
    ioctl(fd, EVIOCGBIT(EV_ABS, 8), p); p += 8;
    ioctl(fd, EVIOCGBIT(EV_REL, 2), p); p += 2;
    ioctl(fd, EVIOCGPROP(4), p); p += 4;
    ioctl(fd, EVIOCGBIT(EV_FF, 16), p); p += 16;
    ioctl(fd, EVIOCGBIT(EV_SW, 2), p); p += 2;
    int32_t *axis = (int32_t *)p;
    for (int a = 0; a < 64; a++) {
        if (!(abs_bits[a / 8] & (1 << (a % 8)))) continue;
        struct input_absinfo info = {0};
        ioctl(fd, EVIOCGABS(a), &info);
        axis[0] = info.minimum;
        axis[1] = info.maximum;
        axis[2] = info.fuzz;
        axis[3] = info.flat;
        axis[4] = info.value;
        axis[5] = info.resolution;
        axis += 6;
    }
    return (jint)((unsigned char *)axis - buf);
}

JNIEXPORT jboolean JNICALL JNI_FN(rumble)(JNIEnv *env, jobject thiz, jint fd,
                                          jint strong, jint weak, jint ms) {
    (void)env; (void)thiz;
    struct node *n = node_by_fd(fd);
    if (!n) return JNI_FALSE;
    struct ff_effect effect = {0};
    effect.type = FF_RUMBLE;
    effect.id = n->ff_effect;
    effect.u.rumble.strong_magnitude = (uint16_t)strong;
    effect.u.rumble.weak_magnitude = (uint16_t)weak;
    effect.replay.length = (uint16_t)ms;
    effect.replay.delay = 0;
    if (ioctl(fd, EVIOCSFF, &effect) < 0) return JNI_FALSE;
    n->ff_effect = effect.id;
    struct input_event play = { .type = EV_FF, .code = (uint16_t)effect.id, .value = 1 };
    return write(fd, &play, sizeof play) == (ssize_t)sizeof play ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL JNI_FN(rumbleStop)(JNIEnv *env, jobject thiz, jint fd) {
    (void)env; (void)thiz;
    struct node *n = node_by_fd(fd);
    if (!n || n->ff_effect < 0) return;
    struct input_event stop = { .type = EV_FF, .code = (uint16_t)n->ff_effect, .value = 0 };
    ssize_t ignored = write(fd, &stop, sizeof stop);
    (void)ignored;
    ioctl(fd, EVIOCRMFF, n->ff_effect);
    n->ff_effect = -1;
}
