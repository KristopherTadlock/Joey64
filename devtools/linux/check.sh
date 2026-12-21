#!/bin/sh
# The CI host steps, locally (design 02 section 11): native build + CTest, then the aarch64
# cross build when its sysroot and compiler are present.
set -e
HERE=$(cd "$(dirname "$0")/../.." && pwd)
"$HERE/devtools/linux/build-host.sh" native
if command -v clang++ >/dev/null && command -v aarch64-linux-gnu-ld >/dev/null && [ -d "${JOEY64_SYSROOT:-$HERE/build/sysroot-aarch64}" ]; then
  "$HERE/devtools/linux/build-host.sh" aarch64
else
  echo "cross build skipped: no clang++/aarch64-linux-gnu-ld or sysroot (make-sysroot.sh)"
fi
