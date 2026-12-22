#!/bin/sh
# Joey64 first-run seed: the platform-neutral writers (item 15 section 6).
#
# This is the file thimsy-os keeps as mods/joey64/seed.sh, sourced by both
# Android's joey64-first-run.hook and Linux's first-run.sh, so neither
# repeats the writers. It is POSIX shell with `local`, which Android's
# setup shell and the image's BusyBox shell both run. Sourcing it defines
# functions and does nothing else.
#
# What it writes is Joey64's own format, read by the shared core on both
# builds: controls/all.json and hotkeys.json with Android key codes
# (F2=132, F4=134, F6=136, F8=138), toggleface.done, and the launcher
# DataStore (androidx Preferences protobuf) at
# files/datastore/launcher_settings.preferences_pb.
#
# The JSON below is byte-pinned by devtools/test_thimsy_os_kit.py against
# docs/linux/thimsy-os/fixtures/ and against the defaults in
# ControlsModel.kt / AutoMap.kt: a fork change to a seeded file must
# change this file in the same release (item 15, risks).

# --- protobuf primitives (Preferences: map<string, Value> field 1) ---

# joey64_byte N: one byte, as an octal escape printf understands.
joey64_byte() {
    printf "\\$(printf '%03o' "$1")"
}

# joey64_varint N: a base-128 varint (N >= 0, fits a shell integer).
joey64_varint() {
    local n=$1
    while [ "$n" -ge 128 ]; do
        joey64_byte $(( (n % 128) + 128 ))
        n=$(( n / 128 ))
    done
    joey64_byte "$n"
}

# joey64_pb_string FIELD TEXT: a length-delimited string field.
joey64_pb_string() {
    local field=$1 text=$2
    joey64_varint $(( field * 8 + 2 ))
    # ${#text} counts bytes in a C/POSIX locale; folder paths seeded here
    # are ASCII (the games drive serial and fixed names). A caller with a
    # non-ASCII path must not use this writer until it counts bytes.
    joey64_varint "${#text}"
    printf '%s' "$text"
}

# joey64_pb_entry KEY VALUE_BYTES...: one map entry. The value is built by
# the caller into a temp file because shell variables cannot hold NULs.
#   joey64_pb_entry KEY VALUE_FILE >> datastore.part
joey64_pb_entry() {
    local key=$1 value_file=$2 entry_len
    # entry = field1 key + field2 value; compute its length from parts.
    local key_field_len=$(( 2 + ${#key} ))  # tag + length + key
    # varint length of the key length itself (keys here are short).
    if [ "${#key}" -ge 128 ]; then key_field_len=$(( key_field_len + 1 )); fi
    local value_len
    value_len=$(wc -c < "$value_file")
    value_len=$(printf '%s' "$value_len" | tr -d ' ')
    local value_field_len=$(( 2 + value_len ))  # tag + length + value
    if [ "$value_len" -ge 128 ]; then value_field_len=$(( value_field_len + 1 )); fi
    if [ "$value_len" -ge 16384 ]; then value_field_len=$(( value_field_len + 1 )); fi
    entry_len=$(( key_field_len + value_field_len ))
    joey64_varint 10            # field 1, wire type 2
    joey64_varint "$entry_len"
    joey64_pb_string 1 "$key"
    joey64_varint 18            # field 2, wire type 2
    joey64_varint "$value_len"
    cat "$value_file"
}

# Value builders (androidx.datastore.preferences.core.Value oneof:
# boolean=1, string=5, string_set=6; StringSet.strings=1).
joey64_value_bool() {           # joey64_value_bool 0|1 > file
    joey64_varint 8             # field 1, wire type 0
    joey64_varint "$1"
}
joey64_value_string() {         # joey64_value_string TEXT > file
    joey64_pb_string 5 "$1"
}
joey64_value_string_set() {     # joey64_value_string_set TEXT... > file
    local tmp len
    tmp=$(mktemp "${TMPDIR:-/tmp}/joey64-seed-set.XXXXXX") || return 1
    local s
    for s in "$@"; do joey64_pb_string 1 "$s" >> "$tmp"; done
    len=$(wc -c < "$tmp"); len=$(printf '%s' "$len" | tr -d ' ')
    joey64_varint 50            # field 6, wire type 2 (8 is a byte array)
    joey64_varint "$len"
    cat "$tmp"
    rm -f "$tmp"
}

# --- guards (item 15 section 6, as Android's hook) ---

# joey64_seed_guard DATASTORE PATH...: returns 0 when seeding may proceed,
# 1 for a used profile (the DataStore exists) or when any path it would
# write, or any existing component of one, is a symlink.
joey64_seed_guard() {
    local datastore=$1; shift
    [ -e "$datastore" ] && return 1
    local p part
    for p in "$datastore" "$@"; do
        part=$p
        while [ -n "$part" ] && [ "$part" != "/" ]; do
            [ -L "$part" ] && return 1
            part=$(dirname "$part")
        done
    done
    return 0
}

# --- the seeded files ---

# joey64_controls DIR: all.json (by position: N64 A on the bottom button
# k96, B on the left k99, Z on L2 k104, C buttons on the right stick),
# hotkeys.json (F2/F4/F6/F8 alone, quitTo Exit, Quit off Select+Start)
# and toggleface.done, under DIR (Joey64's files/controls). A file that
# already exists is left alone, so a controls-only seed (no games drive,
# no DataStore yet) never overwrites the user's own edits on a later boot.
joey64_controls() {
    local dir=$1
    mkdir -p "$dir" || return 1
    if [ ! -e "$dir/all.json" ]; then
        cat > "$dir/all.json.part" <<'JOEY64_ALL_JSON'
{"version":1,"players":[{"device":{"kind":"builtin"},"buttons":{"A":"k96","B":"k99","Z":"k104","Start":"k108","L":"k102","R":"k103","DUp":"k19","DDown":"k20","DLeft":"k21","DRight":"k22","CUp":"a14-","CDown":"a14+","CLeft":"a11-","CRight":"a11+"},"stick":"LeftStick","deadZone":10,"pak":"Auto","feel":{"range":100,"curve":"Linear","gate":false,"invert":"Off","swap":false,"antiDeadZone":0,"triggerThreshold":50},"latch":[],"macros":[],"turbo":[],"turboSpeed":400,"rumbleOn":"Controller","rumbleStrength":100,"cHold":""},{"device":{"kind":"none"},"buttons":{"A":"k96","B":"k99","Z":"k104","Start":"k108","L":"k102","R":"k103","DUp":"k19","DDown":"k20","DLeft":"k21","DRight":"k22","CUp":"a14-","CDown":"a14+","CLeft":"a11-","CRight":"a11+"},"stick":"LeftStick","deadZone":10,"pak":"Auto","feel":{"range":100,"curve":"Linear","gate":false,"invert":"Off","swap":false,"antiDeadZone":0,"triggerThreshold":50},"latch":[],"macros":[],"turbo":[],"turboSpeed":400,"rumbleOn":"Controller","rumbleStrength":100,"cHold":""},{"device":{"kind":"none"},"buttons":{"A":"k96","B":"k99","Z":"k104","Start":"k108","L":"k102","R":"k103","DUp":"k19","DDown":"k20","DLeft":"k21","DRight":"k22","CUp":"a14-","CDown":"a14+","CLeft":"a11-","CRight":"a11+"},"stick":"LeftStick","deadZone":10,"pak":"Auto","feel":{"range":100,"curve":"Linear","gate":false,"invert":"Off","swap":false,"antiDeadZone":0,"triggerThreshold":50},"latch":[],"macros":[],"turbo":[],"turboSpeed":400,"rumbleOn":"Controller","rumbleStrength":100,"cHold":""},{"device":{"kind":"none"},"buttons":{"A":"k96","B":"k99","Z":"k104","Start":"k108","L":"k102","R":"k103","DUp":"k19","DDown":"k20","DLeft":"k21","DRight":"k22","CUp":"a14-","CDown":"a14+","CLeft":"a11-","CRight":"a11+"},"stick":"LeftStick","deadZone":10,"pak":"Auto","feel":{"range":100,"curve":"Linear","gate":false,"invert":"Off","swap":false,"antiDeadZone":0,"triggerThreshold":50},"latch":[],"macros":[],"turbo":[],"turboSpeed":400,"rumbleOn":"Controller","rumbleStrength":100,"cHold":""}]}
JOEY64_ALL_JSON
        mv "$dir/all.json.part" "$dir/all.json" || return 1
    fi
    if [ ! -e "$dir/hotkeys.json" ]; then
        cat > "$dir/hotkeys.json.part" <<'JOEY64_HOTKEYS_JSON'
{"version":5,"button":109,"ffMode":"Toggle","ffSpeed":400,"quitTo":"Exit","slowMode":"Toggle","slowSpeed":50,"rewindOn":false,"rewindSeconds":60,"rewindEvery":2,"keys":{"Save":132,"Load":134,"NextSlot":22,"PrevSlot":21,"VolumeUp":19,"VolumeDown":20,"Mute":-1,"UpscaleUp":-1,"UpscaleDown":-1,"NextShader":-1,"ShaderToggle":-1,"PauseMenu":4,"Pause":-1,"FrameAdvance":-1,"FastForward":136,"SlowMotion":-1,"Rewind":104,"Screenshot":-1,"Stats":99,"Achievements":-1,"UndoLoad":-1,"UndoSave":-1,"Turbo":-1,"DPadSwap":-1,"GameShark":-1,"Reset":-1,"Quit":138},"alone":["Save","Load","PauseMenu","FastForward","Quit"]}
JOEY64_HOTKEYS_JSON
        mv "$dir/hotkeys.json.part" "$dir/hotkeys.json" || return 1
    fi
    if [ ! -e "$dir/toggleface.done" ]; then
        printf '1' > "$dir/toggleface.done.part" &&
            mv "$dir/toggleface.done.part" "$dir/toggleface.done" || return 1
    fi
    return 0
}

# joey64_datastore FILE ROM_FOLDER DATA_FOLDER: the launcher DataStore
# answering first run's folder questions. Folder references are plain
# paths on Linux (DataFolder: "a tree URI on Android, a path on Linux";
# Android's hook passes its content:// URIs through the same writer).
# import_asked and data_asked are set; setup_done stays unset, so Joey64
# still offers the RetroAchievements sign-in, as Android leaves it.
joey64_datastore() {
    local file=$1 rom_folder=$2 data_folder=$3
    local tmp
    tmp=$(mktemp "${TMPDIR:-/tmp}/joey64-seed-value.XXXXXX") || return 1
    mkdir -p "$(dirname "$file")" || return 1
    : > "$file.part" || return 1
    joey64_value_string_set "$rom_folder" > "$tmp" &&
        joey64_pb_entry rom_folders "$tmp" >> "$file.part" &&
    joey64_value_string "$data_folder" > "$tmp" &&
        joey64_pb_entry data_folder "$tmp" >> "$file.part" &&
    joey64_value_bool 1 > "$tmp" &&
        joey64_pb_entry data_asked "$tmp" >> "$file.part" &&
    joey64_value_bool 1 > "$tmp" &&
        joey64_pb_entry import_asked "$tmp" >> "$file.part" || {
            rm -f "$tmp" "$file.part"; return 1; }
    rm -f "$tmp"
    mv "$file.part" "$file"
}

# joey64_data_folder_prefs FILE DATA_FOLDER: shared_prefs/data_folder.xml,
# the copy DataFolders.treeUri reads without waiting (key "tree"). On
# Android the hook writes the same file with its content:// URI.
joey64_data_folder_prefs() {
    local file=$1 data_folder=$2 esc
    esc=$(printf '%s' "$data_folder" | sed 's/&/\&amp;/g; s/</\&lt;/g; s/>/\&gt;/g')
    mkdir -p "$(dirname "$file")" || return 1
    {
        printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n"
        printf '    <string name="tree">%s</string>\n' "$esc"
        printf '</map>\n'
    } > "$file.part" && mv "$file.part" "$file"
}
