#!/bin/sh
# Item 13 section 2 folded this into the one devtools/fetch-vosk.sh (TARGET=linux-aarch64);
# this wrapper keeps the item 2 path working.
set -e
TARGET=linux-aarch64 exec bash "$(dirname "$0")/../fetch-vosk.sh"
