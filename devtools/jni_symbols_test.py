#!/usr/bin/env python3
"""JNI declaration/symbol check (design 02 section 10).

Every external fun in the four JNI objects (NativeBridge, RaBridge, TexBuild, NativeSevenZ)
must have an exported Java_* symbol in the given libraries, and vice versa, with the platform
exceptions: NativeBridge.setSurface + NativeSevenZ.open are Android-only in effect (open is
exported on both), NativeBridge.setSurfaceHandle + NativeSevenZ.openPath are Linux-only,
NativeSevenZ.size is exported but undeclared, HostTestHooks.offscreenSurface is test-builds only.
Parameter counts and JNI types are compared against the C/C++ definitions in app/src/main/cpp.

Usage:
  jni_symbols_test.py --linux-host libjoey64host.so --linux-sevenz libjoey64sevenz.so [--test-hooks]
  jni_symbols_test.py --android-host libjoey64host.so --android-sevenz libjoey64sevenz.so
"""
import argparse, re, subprocess, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
# (kotlin file, JNI class prefix, library key)
OBJECTS = [
    ("shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/NativeBridge.kt",
     "Java_com_joeysretro_joey64_NativeBridge_", "host"),
    ("shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/achievements/RaBridge.kt",
     "Java_com_joeysretro_joey64_achievements_RaBridge_", "host"),
    ("shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/video/TexBuild.kt",
     "Java_com_joeysretro_joey64_video_TexBuild_", "host"),
    ("shared/src/jvmCommonMain/kotlin/com/joeysretro/joey64/launcher/library/NativeSevenZ.kt",
     "Java_com_joeysretro_joey64_launcher_library_NativeSevenZ_", "sevenz"),
    # Linux game mode (design 03): in the host library, Linux only.
    ("linuxApp/src/main/kotlin/com/joeysretro/joey64/linux/game/UiLayerBridge.kt",
     "Java_com_joeysretro_joey64_linux_game_UiLayerBridge_", "host"),
    ("linuxApp/src/main/kotlin/com/joeysretro/joey64/linux/game/GameWindow.kt",
     "Java_com_joeysretro_joey64_linux_game_GameWindow_", "host"),
]
LINUX_ONLY = {"Java_com_joeysretro_joey64_NativeBridge_setSurfaceHandle",
              "Java_com_joeysretro_joey64_launcher_library_NativeSevenZ_openPath",
              "Java_com_joeysretro_joey64_linux_game_UiLayerBridge_configure",
              "Java_com_joeysretro_joey64_linux_game_UiLayerBridge_buffer",
              "Java_com_joeysretro_joey64_linux_game_UiLayerBridge_acquire",
              "Java_com_joeysretro_joey64_linux_game_UiLayerBridge_publish",
              "Java_com_joeysretro_joey64_linux_game_UiLayerBridge_setVisible",
              "Java_com_joeysretro_joey64_linux_game_UiLayerBridge_clear",
              "Java_com_joeysretro_joey64_linux_game_UiLayerBridge_gen",
              "Java_com_joeysretro_joey64_linux_game_GameWindow_create",
              "Java_com_joeysretro_joey64_linux_game_GameWindow_releaseHandle",
              "Java_com_joeysretro_joey64_linux_game_GameWindow_vulkanAvailable"}
ANDROID_ONLY = {"Java_com_joeysretro_joey64_NativeBridge_setSurface"}
UNDECLARED_OK = {"Java_com_joeysretro_joey64_launcher_library_NativeSevenZ_size"}
TEST_HOOK = "Java_com_joeysretro_joey64_linux_HostTestHooks_offscreenSurface"

KT_TO_JNI = {"Int": "jint", "Long": "jlong", "Boolean": "jboolean", "Float": "jfloat",
             "Double": "jdouble", "String": "jstring", "ByteArray": "jbyteArray",
             "IntArray": "jintArray", "FloatArray": "jfloatArray", "DoubleArray": "jdoubleArray", "LongArray": "jlongArray",
             "Any": "jobject", "ByteBuffer": "jobject"}

def kotlin_decls():
    decls = {}   # symbol -> (lib, [jni types])
    for rel, prefix, lib in OBJECTS:
        text = (ROOT / rel).read_text()
        text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
        for m in re.finditer(r"external fun (\w+)\((.*?)\)", text, flags=re.S):
            name, params = m.group(1), m.group(2).strip()
            types = []
            if params:
                for p in split_params(params):
                    kt = p.split(":", 1)[1].strip().rstrip("?")
                    if kt.startswith("Array<"):
                        inner = kt[6:-1].rstrip("?")
                        types.append("jobjectArray" if inner == "String" else "jobjectArray")
                    elif kt in KT_TO_JNI:
                        types.append(KT_TO_JNI[kt])
                    else:
                        types.append("jobject")   # Listener and friends
            decls[prefix + name] = (lib, types)
    return decls

def split_params(params):
    parts, depth, cur = [], 0, ""
    for ch in params:
        if ch in "<([":
            depth += 1
        elif ch in ">) ]".replace(" ", ""):
            depth -= 1
        if ch == "," and depth == 0:
            parts.append(cur); cur = ""
        else:
            cur += ch
    if cur.strip():
        parts.append(cur)
    return parts

def cpp_defs():
    """symbol -> [jni param types after env/self] from the C/C++ definitions."""
    defs = {}
    macros = {"JNI": "Java_com_joeysretro_joey64_NativeBridge_",
              "RAJNI": "Java_com_joeysretro_joey64_achievements_RaBridge_"}
    for src in (ROOT / "app/src/main/cpp").glob("*.cpp"):
        text = src.read_text()
        for macro, prefix in macros.items():
            for m in re.finditer(rf"JNICALL {macro}\((\w+)\)\((.*?)\)\s*\{{", text, flags=re.S):
                defs[prefix + m.group(1)] = param_types(m.group(2))
        for m in re.finditer(r"JNICALL\s+(Java_\w+)\((.*?)\)\s*\{", text, flags=re.S):
            defs[m.group(1)] = param_types(m.group(2))
    for src in (ROOT / "app/src/main/cpp").glob("*.c"):
        text = src.read_text()
        for m in re.finditer(r"(Java_\w+)\((.*?)\)\s*\{", text, flags=re.S):
            if "JNIEnv" in m.group(2):
                defs[m.group(1)] = param_types(m.group(2))
    return defs

def param_types(params):
    parts = [p.strip() for p in split_params(params)]
    types = []
    for p in parts[2:]:   # env, self/cls
        tok = re.findall(r"[A-Za-z_][A-Za-z0-9_]*", p)
        types.append(tok[0] if tok else "?")
    return types

def exported(lib):
    out = subprocess.run(["nm", "-D", "--defined-only", str(lib)],
                         capture_output=True, text=True, check=True).stdout
    syms = set()
    for line in out.splitlines():
        parts = line.split()
        if len(parts) >= 3 and parts[-1].startswith("Java_"):
            syms.add(parts[-1].split("@")[0])
    return syms

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--linux-host"); ap.add_argument("--linux-sevenz")
    ap.add_argument("--android-host"); ap.add_argument("--android-sevenz")
    ap.add_argument("--test-hooks", action="store_true")
    args = ap.parse_args()
    decls, defs, fails = kotlin_decls(), cpp_defs(), []
    print(f"{len(decls)} Kotlin external declarations, {len(defs)} C/C++ definitions")
    # Declaration vs definition: counts and types (platform-only ones included).
    for sym, (lib, types) in sorted(decls.items()):
        if sym not in defs:
            fails.append(f"{sym}: declared in Kotlin, no C/C++ definition")
        elif defs[sym] != types:
            fails.append(f"{sym}: Kotlin params {types} != C/C++ {defs[sym]}")
    for platform, host, sevenz in (("linux", args.linux_host, args.linux_sevenz),
                                   ("android", args.android_host, args.android_sevenz)):
        if not host and not sevenz:
            continue
        libs = {"host": exported(host) if host else set(),
                "sevenz": exported(sevenz) if sevenz else set()}
        skip = ANDROID_ONLY if platform == "linux" else LINUX_ONLY
        for sym, (lib, types) in sorted(decls.items()):
            if sym in skip:
                if sym in libs[lib]:
                    fails.append(f"{platform}: {sym} exported but is the other platform's")
                continue
            if sym not in libs[lib]:
                fails.append(f"{platform}: {sym} declared but not exported by {lib}")
        declared = set(decls)
        for lib, syms in libs.items():
            for sym in sorted(syms):
                if sym in declared or sym in UNDECLARED_OK:
                    continue
                if sym == TEST_HOOK and platform == "linux" and args.test_hooks:
                    continue
                fails.append(f"{platform}: {sym} exported by {lib} but not declared")
        if platform == "linux" and args.test_hooks and TEST_HOOK not in libs["host"]:
            fails.append("linux: test-hooks build lacks HostTestHooks.offscreenSurface")
    for f in fails:
        print("FAIL", f)
    print("FAILED" if fails else "all passed")
    return 1 if fails else 0

if __name__ == "__main__":
    sys.exit(main())
