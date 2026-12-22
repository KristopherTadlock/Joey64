#!/usr/bin/env python3
"""What thimsy-os relies on in this fork (docs/linux/thimsy-os/README.md):
paths, exit codes and key codes, and that a first-run seed writes what
Joey64 reads.

Run: python3 devtools/test_thimsy_os_kit.py
"""
import json
import os
import pathlib
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
KIT = ROOT / "docs/linux/thimsy-os"
FAILURES = []


def check(name, cond, detail=""):
    if cond:
        print(f"ok   {name}")
    else:
        FAILURES.append(name)
        print(f"FAIL {name} {detail}")


def read(rel):
    return (ROOT / rel).read_text()


def load(rel):
    return json.loads((KIT / rel).read_text())


# --- what thimsy-os's definitions rely on (items 4, 5 and 14) ---
jvm_dirs = read("shared/src/jvmMain/kotlin/com/joeysretro/joey64/platform/JvmActuals.kt")
check("JvmAppDirs really roots at .local/share/joey64",
      '".local/share/joey64"' in jvm_dirs)
exit_code = read("linuxApp/src/main/kotlin/com/joeysretro/joey64/linux/cli/ExitCode.kt")
check("the exit codes thimsy-os knows exist in ExitCode.kt",
      all(f"= {n}" in exit_code for n in (0, 2, 3, 4, 5, 70)))
pad_keys = read("shared/src/commonMain/kotlin/com/joeysretro/joey64/platform/PadKeys.kt")
check("F1=131 in PadKey, so F2/F4/F6/F8 are 132/134/136/138",
      "const val F1 = 131" in pad_keys)

# --- fixtures against ControlsModel/AutoMap defaults ---
all_fixture = load("fixtures/controls-all-seeded.json")
hot_fixture = load("fixtures/hotkeys-seeded.json")
p1 = all_fixture["players"][0]
check("seeded controls by position (A k96 bottom, B k99 left, Z k104)",
      p1["device"] == {"kind": "builtin"}
      and p1["buttons"]["A"] == "k96" and p1["buttons"]["B"] == "k99"
      and p1["buttons"]["Z"] == "k104"
      and p1["buttons"]["CUp"] == "a14-" and p1["buttons"]["CRight"] == "a11+")
check("players 2-4 device none",
      [p["device"]["kind"] for p in all_fixture["players"]] ==
      ["builtin", "none", "none", "none"])
check("seeded hotkeys F-keys alone, quitTo Exit, Quit off Select+Start",
      hot_fixture["keys"]["Save"] == 132 and hot_fixture["keys"]["Load"] == 134
      and hot_fixture["keys"]["FastForward"] == 136
      and hot_fixture["keys"]["Quit"] == 138
      and set(hot_fixture["alone"]) ==
      {"Save", "Load", "PauseMenu", "FastForward", "Quit"}
      and hot_fixture["quitTo"] == "Exit" and hot_fixture["version"] == 5)
model = read("shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/controls/ControlsModel.kt")
check("hotkey version 5 in ControlsModel", "const val VERSION = 5" in model)
own = load("fixtures/controls-game-own.json")
check("per-game fixture carries own rows for the Button Map reader",
      own["own"] == [["A"], [], [], []])

# --- seed.sh embeds the fixtures byte for byte (compact form) ---
seed = (KIT / "first-run/seed.sh").read_text()
for name, fixture in [("all.json", all_fixture), ("hotkeys.json", hot_fixture)]:
    compact = json.dumps(fixture, separators=(",", ":"))
    check(f"seed.sh {name} equals the fixture", compact in seed)

# --- run the seed: fresh / used / link / no games / second run ---
def run_seed(home, games):
    env = dict(os.environ, JOEY64_SEED_HOME=str(home),
               JOEY64_SEED_GAMES=str(games) if games else "",
               JOEY64_SEED_LIB=str(KIT / "first-run"))
    return subprocess.run(["sh", str(KIT / "first-run/first-run.sh")],
                          env=env, capture_output=True, text=True)


def parse_preferences(data):
    """Minimal androidx Preferences protobuf reader (map<string,Value>)."""
    def varint(buf, i):
        shift = result = 0
        while True:
            b = buf[i]; i += 1
            result |= (b & 0x7F) << shift
            if not b & 0x80:
                return result, i
            shift += 7
    def fields(buf):
        i = 0
        while i < len(buf):
            tag, i = varint(buf, i)
            num, wire = tag >> 3, tag & 7
            if wire == 0:
                val, i = varint(buf, i)
            elif wire == 2:
                ln, i = varint(buf, i)
                val, i = buf[i:i + ln], i + ln
            else:
                raise ValueError(f"wire {wire}")
            yield num, val
    out = {}
    for num, entry in fields(data):
        assert num == 1
        parts = dict(fields(entry))
        key = parts[1].decode()
        vnum, vval = next(iter(fields(parts[2])))
        if vnum == 1:
            out[key] = bool(vval)
        elif vnum == 5:
            out[key] = vval.decode()
        elif vnum == 6:  # 8 is bytes: Joey64 dies reading a set written there
            out[key] = {s.decode() for _, s in fields(vval)}
        else:
            raise ValueError(f"value field {vnum}")
    return out


with tempfile.TemporaryDirectory() as td:
    td = pathlib.Path(td)
    home, games = td / "storage", td / "games"
    r = run_seed(home, games)
    root = home / ".local/share/joey64"
    ds = root / "files/datastore/launcher_settings.preferences_pb"
    check("fresh seed exits 0", r.returncode == 0, r.stderr)
    check("fresh: controls + hotkeys + toggleface written",
          json.loads((root / "files/controls/all.json").read_text()) == all_fixture
          and json.loads((root / "files/controls/hotkeys.json").read_text()) == hot_fixture
          and (root / "files/controls/toggleface.done").read_text() == "1")
    prefs = parse_preferences(ds.read_bytes())
    check("fresh: DataStore folders + asked flags, setup_done unset",
          prefs == {"rom_folders": {str(games / "ROMs/n64")},
                    "data_folder": str(games / "emulator_config/joey64"),
                    "data_asked": True, "import_asked": True},
          repr(prefs))
    check("fresh: ROMs/n64 and data folder bios/ made",
          (games / "ROMs/n64").is_dir()
          and (games / "emulator_config/joey64/bios").is_dir())
    xml = (root / "shared_prefs/data_folder.xml").read_text()
    check("fresh: shared_prefs/data_folder.xml tree copy",
          f'<string name="tree">{games}/emulator_config/joey64</string>' in xml)
    # second run / used profile: change a file, seed must not touch it
    (root / "files/controls/hotkeys.json").write_text("{}")
    before = ds.read_bytes()
    r = run_seed(home, games)
    check("used profile: nothing rewritten",
          r.returncode == 0
          and (root / "files/controls/hotkeys.json").read_text() == "{}"
          and ds.read_bytes() == before)

with tempfile.TemporaryDirectory() as td:
    td = pathlib.Path(td)
    home = td / "storage"
    r = run_seed(home, None)
    root = home / ".local/share/joey64"
    check("no games drive: controls only, no DataStore",
          r.returncode == 0
          and (root / "files/controls/all.json").exists()
          and not (root / "files/datastore").exists())
    (root / "files/controls/all.json").write_text("{}")
    run_seed(home, None)
    check("no games drive, second boot: user edit kept",
          (root / "files/controls/all.json").read_text() == "{}")

with tempfile.TemporaryDirectory() as td:
    td = pathlib.Path(td)
    home, games = td / "storage", td / "games"
    (home / ".local/share/joey64/files").mkdir(parents=True)
    (home / ".local/share/joey64/files/controls").symlink_to(td / "elsewhere")
    r = run_seed(home, games)
    check("symlink in a written path: seed writes nothing",
          r.returncode == 0 and not (td / "elsewhere").exists()
          and not (home / ".local/share/joey64/files/datastore").exists())

with tempfile.TemporaryDirectory() as td:
    td = pathlib.Path(td)
    deep = td / ("d" * 60) / ("e" * 60)
    home, games = deep / "storage", deep / "games"
    r = run_seed(home, games)
    ds = home / ".local/share/joey64/files/datastore/launcher_settings.preferences_pb"
    prefs = parse_preferences(ds.read_bytes()) if ds.exists() else {}
    check("long paths: multi-byte varint lengths still parse",
          r.returncode == 0
          and prefs.get("data_folder") == str(games / "emulator_config/joey64"),
          r.stderr + repr(prefs))

print()
if FAILURES:
    print(f"{len(FAILURES)} failure(s): {FAILURES}")
    sys.exit(1)
print("all thimsy-os kit checks pass")
