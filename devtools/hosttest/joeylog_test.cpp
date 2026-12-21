// joeylog: threadtime layout, address masking, joeyLogRaw, one stderr line per call (design 02 s10).
#include "joeylog.h"
#include <cstdio>
#include <cstring>
#include <string>
#include <unistd.h>
#include <fcntl.h>
static int fails = 0;
static void check(bool ok, const char* name) { printf("%s %s\n", ok ? "ok  " : "FAIL", name); if (!ok) fails++; }
int main() {
    char path[] = "/tmp/joeylog_test_XXXXXX";
    int fd = mkstemp(path); if (fd >= 0) close(fd);
    // Capture stderr around one log call.
    int pipefd[2]; if (pipe(pipefd) != 0) return 1;
    int saved = dup(2); dup2(pipefd[1], 2); close(pipefd[1]);
    joeyLogOpen(path);
    joeyLog(ANDROID_LOG_INFO, "test", "public 8.8.8.8 private 192.168.1.5 version E031.41.03.44");
    joeyLogRaw("crash flush: raw line\n");
    joeyLogOpen(nullptr);
    dup2(saved, 2); close(saved);
    char err[4096] = {}; ssize_t en = read(pipefd[0], err, sizeof err - 1); close(pipefd[0]);
    if (en > 0) err[en] = 0;
    FILE* f = fopen(path, "rb"); char buf[8192] = {}; size_t n = f ? fread(buf, 1, sizeof buf - 1, f) : 0;
    if (f) fclose(f);
    buf[n] = 0;
    printf("file:\n%sstderr:\n%s", buf, err);
    check(strstr(buf, "<public address>") && !strstr(buf, "8.8.8.8"), "public address masked");
    check(strstr(buf, "192.168.1.5") != nullptr, "private address kept");
    check(strstr(buf, "E031.41.03.44") != nullptr, "version string kept");
    check(strstr(buf, "crash flush: raw line") != nullptr, "joeyLogRaw reaches the file");
    // threadtime: MM-DD HH:MM:SS.mmm pid tid I test: ...
    check(n > 20 && buf[2] == '-' && buf[5] == ' ' && buf[8] == ':' && strstr(buf, " I test: ") != nullptr,
          "threadtime layout");
    const char* e1 = strstr(err, "I/test:");
    check(e1 && !strstr(e1 + 1, "I/test:"), "stderr line written once per log call");
    unlink(path);
    printf("%s\n", fails ? "FAILED" : "all passed");
    return fails ? 1 : 0;
}
