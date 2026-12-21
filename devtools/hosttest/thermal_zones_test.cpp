// Item 13 section 6: the thermal-zone reader against a fixture tree.
#include "thermal_zones.h"

#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <sys/stat.h>

static int failures = 0;
#define CHECK(cond)                                                                            \
    do {                                                                                       \
        if (!(cond)) {                                                                         \
            printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #cond);                              \
            ++failures;                                                                        \
        }                                                                                      \
    } while (0)

static void writeFile(const std::string& path, const std::string& text) {
    FILE* f = fopen(path.c_str(), "w");
    if (!f) { printf("cannot write %s\n", path.c_str()); ++failures; return; }
    fputs(text.c_str(), f);
    fclose(f);
}

int main() {
    char tmpl[] = "/tmp/joey64-thermal-XXXXXX";
    std::string root = mkdtemp(tmpl);
    CHECK(!root.empty());

    // No zones: unknown, not zero.
    auto none = ThermalZones::read(root);
    CHECK(!none.any && none.status == -1 && std::isnan(none.hottestC));
    CHECK(ThermalZones::read(root + "/missing").status == -1);

    // Two zones; the hotter one decides, with its own trip points.
    mkdir((root + "/thermal_zone0").c_str(), 0755);
    mkdir((root + "/thermal_zone1").c_str(), 0755);
    writeFile(root + "/thermal_zone0/temp", "45000\n");
    writeFile(root + "/thermal_zone1/temp", "62000\n");
    writeFile(root + "/thermal_zone1/trip_point_0_temp", "70000\n");
    writeFile(root + "/thermal_zone1/trip_point_0_type", "passive\n");
    writeFile(root + "/thermal_zone1/trip_point_1_temp", "85000\n");
    writeFile(root + "/thermal_zone1/trip_point_1_type", "hot\n");
    writeFile(root + "/thermal_zone1/trip_point_2_temp", "100000\n");
    writeFile(root + "/thermal_zone1/trip_point_2_type", "critical\n");
    // An active trip on the cooler zone must not count.
    writeFile(root + "/thermal_zone0/trip_point_0_temp", "40000\n");
    writeFile(root + "/thermal_zone0/trip_point_0_type", "active\n");

    auto cool = ThermalZones::read(root);
    CHECK(cool.any && cool.hottestC == 62.0 && cool.status == 0);

    writeFile(root + "/thermal_zone1/temp", "71000\n");
    CHECK(ThermalZones::read(root).status == 2);
    writeFile(root + "/thermal_zone1/temp", "90000\n");
    CHECK(ThermalZones::read(root).status == 3);
    writeFile(root + "/thermal_zone1/temp", "101000\n");
    auto crit = ThermalZones::read(root);
    CHECK(crit.status == 4 && crit.hottestC == 101.0);

    // An unreadable temp is skipped, not read as 0.
    writeFile(root + "/thermal_zone1/temp", "junk\n");
    auto fallback = ThermalZones::read(root);
    CHECK(fallback.any && fallback.hottestC == 45.0 && fallback.status == 0);

    if (failures) printf("%d failures\n", failures);
    return failures ? 1 : 0;
}
