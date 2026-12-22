#!/bin/sh
# Joey64 first-run seed, Linux caller (item 15 section 6).
#
# thimsy-os installs this as /usr/share/thimsy/joey64/first-run.sh beside
# seed.sh (mods/joey64/seed.sh, shared with Android's hook) and runs it
# from a deferred rc step (D65joey64, after D60firstboot makes the games
# drive). It returns at once on every later boot: a used profile (the
# launcher DataStore exists) is never touched, and nothing is written
# through a symlink.
#
# Inputs (the rc step passes what it found; defaults are the image's):
#   JOEY64_SEED_HOME   Joey64's HOME (default /storage). With HOME set
#                      this way the implemented app root is
#                      $HOME/.local/share/joey64 (JvmAppDirs, item 4).
#   JOEY64_SEED_GAMES  the games drive, e.g. /storage/<serial>. Empty or
#                      unset: no games drive (an eMMC boot) — only the
#                      controls are seeded and Joey64 asks for its
#                      folders once, as Android without a card.
#   JOEY64_SEED_LIB    folder holding seed.sh (default: this script's).
set -u

home=${JOEY64_SEED_HOME:-/storage}
games=${JOEY64_SEED_GAMES:-}
lib=${JOEY64_SEED_LIB:-$(dirname "$0")}

# shellcheck disable=SC1091
. "$lib/seed.sh" || exit 1

root="$home/.local/share/joey64"
files="$root/files"
datastore="$files/datastore/launcher_settings.preferences_pb"
controls="$files/controls"
prefs="$root/shared_prefs/data_folder.xml"

if [ -n "$games" ]; then
    rom_folder="$games/ROMs/n64"
    data_folder="$games/emulator_config/joey64"
    joey64_seed_guard "$datastore" "$controls/all.json" \
        "$controls/hotkeys.json" "$controls/toggleface.done" "$prefs" \
        "$rom_folder" "$data_folder" || exit 0
    mkdir -p "$rom_folder" "$data_folder/bios" || exit 1
    joey64_controls "$controls" || exit 1
    joey64_data_folder_prefs "$prefs" "$data_folder" || exit 1
    # The DataStore last: it is the used-profile guard, so a seed cut
    # short before it is retried next boot and the idempotent writers
    # above leave what they already wrote.
    joey64_datastore "$datastore" "$rom_folder" "$data_folder" || exit 1
else
    # Controls only. No DataStore is written, so first run still asks
    # for the folders; joey64_controls never overwrites an existing
    # file, so later boots change nothing the user edited.
    joey64_seed_guard "$datastore" "$controls/all.json" \
        "$controls/hotkeys.json" "$controls/toggleface.done" || exit 0
    joey64_controls "$controls" || exit 1
fi
exit 0
