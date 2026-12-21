#include "host_platform.h"
#include <cstdio>
#include <cstring>
#include <unistd.h>

namespace {
std::string readTrimmed(const char* path) {
    FILE* f = fopen(path, "rb");
    if (!f) return {};
    char buf[256] = {};
    size_t n = fread(buf, 1, sizeof buf - 1, f);
    fclose(f);
    while (n && (buf[n - 1] == '\0' || buf[n - 1] == '\n' || buf[n - 1] == '\r' || buf[n - 1] == ' ')) buf[--n] = 0;
    return buf;
}
} // namespace

std::string hostDeviceModel() {
    std::string m = readTrimmed("/sys/firmware/devicetree/base/model");
    if (!m.empty()) return m;
    m = readTrimmed("/sys/class/dmi/id/product_name");
    if (!m.empty()) return m;
    char host[128] = {};
    if (gethostname(host, sizeof host - 1) == 0 && host[0]) return host;
    return {};
}
