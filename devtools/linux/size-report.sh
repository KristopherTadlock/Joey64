#!/bin/sh
# What the staged tarball tree weighs, as Markdown: the archives, the folders, the biggest files.
#   size-report.sh <linuxApp/build/dist>
set -e
cd "$1"
tree=$(find . -mindepth 1 -maxdepth 1 -type d -name 'joey64-*' | head -1)
echo "### Tarball size"
echo '```'
ls -l "$tree".tar.* | awk '{printf "%7.1f MiB  %s\n", $5 / 1048576, $9}'
echo "$(du -sb "$tree" | awk '{printf "%7.1f MiB", $1 / 1048576}')  unpacked"
echo
du -b --max-depth=3 "$tree" | sort -rn | awk '$1 > 524288 {printf "%7.1f MiB  %s\n", $1 / 1048576, $2}'
echo
echo "Biggest files:"
find "$tree" -type f -printf '%s %P\n' | sort -rn | head -45 | awk '{n = $1; $1 = ""; printf "%7.1f MiB %s\n", n / 1048576, $0}'
echo '```'
