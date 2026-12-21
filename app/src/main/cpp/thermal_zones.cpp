#include "thermal_zones.h"

#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <dirent.h>
#include <limits>
#include <string>

namespace {
bool readLong(const std::string& path, long& out) {
    FILE* f = fopen(path.c_str(), "r");
    if (!f) return false;
    char buf[64];
    bool ok = fgets(buf, sizeof buf, f) != nullptr;
    fclose(f);
    if (!ok) return false;
    char* end = nullptr;
    long v = strtol(buf, &end, 10);
    if (end == buf) return false;
    out = v;
    return true;
}

std::string readText(const std::string& path) {
    FILE* f = fopen(path.c_str(), "r");
    if (!f) return "";
    char buf[128];
    std::string out;
    if (fgets(buf, sizeof buf, f)) out = buf;
    fclose(f);
    while (!out.empty() && (out.back() == '\n' || out.back() == '\r' || out.back() == ' ' ||
                            out.back() == '\t'))
        out.pop_back();
    return out;
}

// The trip status for [tempMilli] in one zone directory.
int tripStatus(const std::string& zone, long tempMilli) {
    int status = 0;
    for (int i = 0; i < 32; ++i) {
        std::string base = zone + "/trip_point_" + std::to_string(i);
        long trip = 0;
        if (!readLong(base + "_temp", trip)) continue;
        std::string type = readText(base + "_type");
        int level = -1;
        if (type == "passive") level = 2;
        else if (type == "hot") level = 3;
        else if (type == "critical") level = 4;
        if (level > status && tempMilli >= trip) status = level;
    }
    return status;
}
} // namespace

namespace ThermalZones {
Reading read(const std::string& root) {
    Reading r;
    r.hottestC = std::numeric_limits<double>::quiet_NaN();
    DIR* d = opendir(root.c_str());
    if (!d) return r;
    long hottest = 0;
    std::string hottestZone;
    while (dirent* e = readdir(d)) {
        std::string name = e->d_name;
        if (name.rfind("thermal_zone", 0) != 0) continue;
        long milli = 0;
        if (!readLong(root + "/" + name + "/temp", milli)) continue;
        if (!r.any || milli > hottest) {
            hottest = milli;
            hottestZone = root + "/" + name;
        }
        r.any = true;
    }
    closedir(d);
    if (!r.any) return r;
    r.hottestC = hottest / 1000.0;
    r.status = tripStatus(hottestZone, hottest);
    return r;
}
} // namespace ThermalZones
