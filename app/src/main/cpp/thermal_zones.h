#pragma once
#include <string>

// Item 13 section 6: the Linux thermal-zone reader, in one portable file
// (file reads only) so the host tests build it on the dev machine and the
// Kotlin ThermalInfo actual reads through JNI — one reader, not two.
// Zones are <root>/thermal_zone*/temp (millidegrees, the kernel ABI);
// status maps the hottest zone onto AThermal's scale from that zone's trip
// points: below the first passive trip 0, at/above it 2, at hot 3, at
// critical 4. No readable zone: status -1, hottest NaN.
namespace ThermalZones {
struct Reading {
    int status = -1;
    double hottestC = 0.0 / 0.0; // NaN
    bool any = false;
};
Reading read(const std::string& root);
} // namespace ThermalZones
