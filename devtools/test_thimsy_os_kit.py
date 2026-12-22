#!/usr/bin/env python3
"""Item 15 (thimsy-os integration, Joey64 side): the kit in
docs/linux/thimsy-os/ stays in step with the code it describes, and
the first-run seed writes what Joey64 reads.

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


# --- definitions against the implemented CLI/paths (items 4 and 14) ---
joey = load("emulator-defs/joey64.json")
app = load("emulator-defs/joey64-app.json")
launch = joey["launch"]["linux"][0]
check("argv is /usr/bin/joey64 {file.path}",
      launch["argv"] == ["/usr/bin/joey64", "{file.path}"])
check("app argv is /usr/bin/joey64",
      app["launch"]["linux"][0]["argv"] == ["/usr/bin/joey64"])
check("no devices block (every device, ARC-S included)",
      "devices" not in joey and "devices" not in app)
check("n64 and n64dd defaults",
      {d["system"] for d in joey["defaults"]} == {"n64", "n64dd"})
check("systems n64+n64dd", joey["systems"] == ["n64", "n64dd"])
launch_args = read("linuxApp/src/main/kotlin/com/joeysretro/joey64/linux/cli/LaunchArgs.kt")
exts = {e.lstrip(".") for e in joey["extensions"]}
check("extensions match the CLI's accepted files",
      exts == {"z64", "n64", "v64", "ndd", "d64", "zip", "7z"}
      and all(f'"{e}"' in launch_args or e in ("ndd", "d64") for e in exts))
check("config.home is the implemented app root under HOME=/storage",
      joey["config"]["home"] == "/storage/.local/share/joey64"
      and launch["env"] == {"HOME": "/storage"})
jvm_dirs = read("shared/src/jvmMain/kotlin/com/joeysretro/joey64/platform/JvmActuals.kt")
check("JvmAppDirs really roots at .local/share/joey64",
      '".local/share/joey64"' in jvm_dirs)
check("bios slot joey64, card dir, no-card dir under files/bios",
      joey["bios"] == [{"slot": "joey64",
                        "dir": "{card}/emulator_config/joey64/bios",
                        "no_card_dir": "/storage/.local/share/joey64/files/bios"}])
check("first frame 60s, SIGTERM close 15s, linked hook, kms, sdl",
      launch["first_frame_timeout_s"] == 60
      and launch["close"] == {"step": "sigterm", "grace_ms": 15000}
      and launch["hook"] == "linked" and launch["display"] == "kms"
      and launch["sdl"] is True and launch["exit_key"] == "hotkey+start")
exit_code = read("linuxApp/src/main/kotlin/com/joeysretro/joey64/linux/cli/ExitCode.kt")
check("exit codes named in the definition exist in ExitCode.kt",
      all(f"= {n}" in exit_code for n in (0, 2, 3, 4, 5, 70)))

# --- hotkey profile: F2/F4/F6/F8, Linux quit timeout only ---
shared_hot = load("hotkeys/joey64.json")
linux_hot = load("hotkeys/linux/joey64.json")
check("shared profile F2/F4/F6/F8",
      [shared_hot["actions"][a]["key"] for a in
       ("save", "load", "fast_forward", "quit")] == ["F2", "F4", "F6", "F8"])
check("linux profile serves both definitions, quit 10s only",
      linux_hot["definitions"] == ["joey64", "joey64-app"]
      and linux_hot["actions"] == {"quit": {"driver": "key", "key": "F8",
                                            "then": "exit", "timeout_ms": 10000}})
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

# --- pin script: fills the template, hashes the tarball, refuses junk ---
with tempfile.TemporaryDirectory() as td:
    td = pathlib.Path(td)
    tarball = td / "joey64-0.2.18-linux-aarch64.tar.zst"
    tarball.write_bytes(b"fake tarball for the pin test")
    out = td / "pkg"
    r = subprocess.run(
        [sys.executable, str(ROOT / "devtools/linux/pin-thimsy-os.py"),
         "--tarball", str(tarball), "--version", "0.2.18",
         "--site", "https://example.invalid/releases/v0.2.18",
         "--actual-source-tarball", "Joey64-abc123.tar.gz",
         "--actual-source-site", "https://example.invalid/archive",
         "--out", str(out)], capture_output=True, text=True)
    import hashlib
    digest = hashlib.sha256(tarball.read_bytes()).hexdigest()
    check("pin script writes mk + hash, no placeholder left",
          r.returncode == 0 and digest in (out / "joey64.hash").read_text()
          and "@VERSION@" not in (out / "joey64.mk").read_text()
          and "JOEY64_VERSION = 0.2.18" in (out / "joey64.mk").read_text(),
          r.stderr)
    bad = td / "joey64-9.9.9-linux-aarch64.tar.zst"
    bad.write_bytes(b"x")
    r = subprocess.run(
        [sys.executable, str(ROOT / "devtools/linux/pin-thimsy-os.py"),
         "--tarball", str(bad), "--version", "0.2.18",
         "--site", "https://example.invalid", "--actual-source-tarball", "a.tgz",
         "--actual-source-site", "https://example.invalid",
         "--out", str(td / "pkg2")], capture_output=True, text=True)
    check("pin script refuses a tarball/version mismatch", r.returncode != 0)

# --- buildroot templates carry the decided shape ---
mk = (KIT / "buildroot/joey64.mk.in").read_text()
config = (KIT / "buildroot/Config.in").read_text()
fragment = (KIT / "buildroot/joey64.fragment").read_text()
check("package: generic-package, /usr/lib/joey64, /usr/bin link, seed installed",
      "generic-package" in mk and "/usr/lib/joey64" in mk
      and "ln -sf /usr/lib/joey64/bin/joey64" in mk
      and "first-run.sh" in mk and "seed.sh" in mk)
check("package: no update-check marker or flag",
      "JOEY64_NO_UPDATE" not in mk and "no-update" not in mk)
check("Config.in deps: aarch64, glibc, EGL/GLES, thimsy SDL2, ALSA",
      all(s in config for s in ("BR2_aarch64", "BR2_TOOLCHAIN_USES_GLIBC",
                                 "BR2_PACKAGE_HAS_LIBEGL", "BR2_PACKAGE_HAS_LIBGLES",
                                 "BR2_PACKAGE_THIMSY_SDL2", "BR2_PACKAGE_ALSA_LIB")))
check("fragment selects the package in every tier",
      "BR2_PACKAGE_JOEY64=y" in fragment)

print()
if FAILURES:
    print(f"{len(FAILURES)} failure(s): {FAILURES}")
    sys.exit(1)
print("all thimsy-os kit checks pass")
