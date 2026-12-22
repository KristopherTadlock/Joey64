#!/usr/bin/env python3
"""Generate linuxApp's KeyLayouts.kt from AOSP's key layout files.

Inputs: devtools/keylayouts/*.kl (vendored from AOSP frameworks/base
data/keyboards, Apache-2.0, see NOTICE there). The name-to-code tables
below are AOSP's KeyEvent.KEYCODE_* and MotionEvent.AXIS_* values.
Output: linuxApp/src/main/kotlin/com/joeysretro/joey64/linux/input/KeyLayouts.kt

Lookup order in the generated code follows Android's: vendor+product+
version, vendor+product, the _fallback file, then Generic.kl. HID-usage
key lines (`key usage ...`) are skipped: evdev reports scan codes.
Axis split/invert/flat modifiers are kept.
"""
import glob
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
KL_DIR = os.path.join(ROOT, "devtools", "keylayouts")
OUT = os.path.join(ROOT, "linuxApp", "src", "main", "kotlin", "com",
                   "joeysretro", "joey64", "linux", "input", "KeyLayouts.kt")

KEYCODES = {
    "UNKNOWN": 0,
    "SOFT_LEFT": 1,
    "SOFT_RIGHT": 2,
    "HOME": 3,
    "BACK": 4,
    "CALL": 5,
    "ENDCALL": 6,
    "0": 7,
    "1": 8,
    "2": 9,
    "3": 10,
    "4": 11,
    "5": 12,
    "6": 13,
    "7": 14,
    "8": 15,
    "9": 16,
    "STAR": 17,
    "POUND": 18,
    "DPAD_UP": 19,
    "DPAD_DOWN": 20,
    "DPAD_LEFT": 21,
    "DPAD_RIGHT": 22,
    "DPAD_CENTER": 23,
    "VOLUME_UP": 24,
    "VOLUME_DOWN": 25,
    "POWER": 26,
    "CAMERA": 27,
    "CLEAR": 28,
    "A": 29,
    "B": 30,
    "C": 31,
    "D": 32,
    "E": 33,
    "F": 34,
    "G": 35,
    "H": 36,
    "I": 37,
    "J": 38,
    "K": 39,
    "L": 40,
    "M": 41,
    "N": 42,
    "O": 43,
    "P": 44,
    "Q": 45,
    "R": 46,
    "S": 47,
    "T": 48,
    "U": 49,
    "V": 50,
    "W": 51,
    "X": 52,
    "Y": 53,
    "Z": 54,
    "COMMA": 55,
    "PERIOD": 56,
    "ALT_LEFT": 57,
    "ALT_RIGHT": 58,
    "SHIFT_LEFT": 59,
    "SHIFT_RIGHT": 60,
    "TAB": 61,
    "SPACE": 62,
    "SYM": 63,
    "EXPLORER": 64,
    "ENVELOPE": 65,
    "ENTER": 66,
    "DEL": 67,
    "GRAVE": 68,
    "MINUS": 69,
    "EQUALS": 70,
    "LEFT_BRACKET": 71,
    "RIGHT_BRACKET": 72,
    "BACKSLASH": 73,
    "SEMICOLON": 74,
    "APOSTROPHE": 75,
    "SLASH": 76,
    "AT": 77,
    "NUM": 78,
    "HEADSETHOOK": 79,
    "FOCUS": 80,
    "PLUS": 81,
    "MENU": 82,
    "NOTIFICATION": 83,
    "SEARCH": 84,
    "MEDIA_PLAY_PAUSE": 85,
    "MEDIA_STOP": 86,
    "MEDIA_NEXT": 87,
    "MEDIA_PREVIOUS": 88,
    "MEDIA_REWIND": 89,
    "MEDIA_FAST_FORWARD": 90,
    "MUTE": 91,
    "PAGE_UP": 92,
    "PAGE_DOWN": 93,
    "PICTSYMBOLS": 94,
    "SWITCH_CHARSET": 95,
    "BUTTON_A": 96,
    "BUTTON_B": 97,
    "BUTTON_C": 98,
    "BUTTON_X": 99,
    "BUTTON_Y": 100,
    "BUTTON_Z": 101,
    "BUTTON_L1": 102,
    "BUTTON_R1": 103,
    "BUTTON_L2": 104,
    "BUTTON_R2": 105,
    "BUTTON_THUMBL": 106,
    "BUTTON_THUMBR": 107,
    "BUTTON_START": 108,
    "BUTTON_SELECT": 109,
    "BUTTON_MODE": 110,
    "ESCAPE": 111,
    "FORWARD_DEL": 112,
    "CTRL_LEFT": 113,
    "CTRL_RIGHT": 114,
    "CAPS_LOCK": 115,
    "SCROLL_LOCK": 116,
    "META_LEFT": 117,
    "META_RIGHT": 118,
    "FUNCTION": 119,
    "SYSRQ": 120,
    "BREAK": 121,
    "MOVE_HOME": 122,
    "MOVE_END": 123,
    "INSERT": 124,
    "FORWARD": 125,
    "MEDIA_PLAY": 126,
    "MEDIA_PAUSE": 127,
    "MEDIA_CLOSE": 128,
    "MEDIA_EJECT": 129,
    "MEDIA_RECORD": 130,
    "F1": 131,
    "F2": 132,
    "F3": 133,
    "F4": 134,
    "F5": 135,
    "F6": 136,
    "F7": 137,
    "F8": 138,
    "F9": 139,
    "F10": 140,
    "F11": 141,
    "F12": 142,
    "NUM_LOCK": 143,
    "NUMPAD_0": 144,
    "NUMPAD_1": 145,
    "NUMPAD_2": 146,
    "NUMPAD_3": 147,
    "NUMPAD_4": 148,
    "NUMPAD_5": 149,
    "NUMPAD_6": 150,
    "NUMPAD_7": 151,
    "NUMPAD_8": 152,
    "NUMPAD_9": 153,
    "NUMPAD_DIVIDE": 154,
    "NUMPAD_MULTIPLY": 155,
    "NUMPAD_SUBTRACT": 156,
    "NUMPAD_ADD": 157,
    "NUMPAD_DOT": 158,
    "NUMPAD_COMMA": 159,
    "NUMPAD_ENTER": 160,
    "NUMPAD_EQUALS": 161,
    "NUMPAD_LEFT_PAREN": 162,
    "NUMPAD_RIGHT_PAREN": 163,
    "VOLUME_MUTE": 164,
    "INFO": 165,
    "CHANNEL_UP": 166,
    "CHANNEL_DOWN": 167,
    "ZOOM_IN": 168,
    "ZOOM_OUT": 169,
    "TV": 170,
    "WINDOW": 171,
    "GUIDE": 172,
    "DVR": 173,
    "BOOKMARK": 174,
    "CAPTIONS": 175,
    "SETTINGS": 176,
    "TV_POWER": 177,
    "TV_INPUT": 178,
    "STB_POWER": 179,
    "STB_INPUT": 180,
    "AVR_POWER": 181,
    "AVR_INPUT": 182,
    "PROG_RED": 183,
    "PROG_GREEN": 184,
    "PROG_YELLOW": 185,
    "PROG_BLUE": 186,
    "APP_SWITCH": 187,
    "BUTTON_1": 188,
    "BUTTON_2": 189,
    "BUTTON_3": 190,
    "BUTTON_4": 191,
    "BUTTON_5": 192,
    "BUTTON_6": 193,
    "BUTTON_7": 194,
    "BUTTON_8": 195,
    "BUTTON_9": 196,
    "BUTTON_10": 197,
    "BUTTON_11": 198,
    "BUTTON_12": 199,
    "BUTTON_13": 200,
    "BUTTON_14": 201,
    "BUTTON_15": 202,
    "BUTTON_16": 203,
    "LANGUAGE_SWITCH": 204,
    "MANNER_MODE": 205,
    "3D_MODE": 206,
    "CONTACTS": 207,
    "CALENDAR": 208,
    "MUSIC": 209,
    "CALCULATOR": 210,
    "ZENKAKU_HANKAKU": 211,
    "EISU": 212,
    "MUHENKAN": 213,
    "HENKAN": 214,
    "KATAKANA_HIRAGANA": 215,
    "YEN": 216,
    "RO": 217,
    "KANA": 218,
    "ASSIST": 219,
    "BRIGHTNESS_DOWN": 220,
    "BRIGHTNESS_UP": 221,
    "MEDIA_AUDIO_TRACK": 222,
    "SLEEP": 223,
    "WAKEUP": 224,
    "PAIRING": 225,
    "MEDIA_TOP_MENU": 226,
    "11": 227,
    "12": 228,
    "LAST_CHANNEL": 229,
    "TV_DATA_SERVICE": 230,
    "VOICE_ASSIST": 231,
    "TV_RADIO_SERVICE": 232,
    "TV_TELETEXT": 233,
    "TV_NUMBER_ENTRY": 234,
    "TV_TERRESTRIAL_ANALOG": 235,
    "TV_TERRESTRIAL_DIGITAL": 236,
    "TV_SATELLITE": 237,
    "TV_SATELLITE_BS": 238,
    "TV_SATELLITE_CS": 239,
    "TV_SATELLITE_SERVICE": 240,
    "TV_NETWORK": 241,
    "TV_ANTENNA_CABLE": 242,
    "TV_INPUT_HDMI_1": 243,
    "TV_INPUT_HDMI_2": 244,
    "TV_INPUT_HDMI_3": 245,
    "TV_INPUT_HDMI_4": 246,
    "TV_INPUT_COMPOSITE_1": 247,
    "TV_INPUT_COMPOSITE_2": 248,
    "TV_INPUT_COMPONENT_1": 249,
    "TV_INPUT_COMPONENT_2": 250,
    "TV_INPUT_VGA_1": 251,
    "TV_AUDIO_DESCRIPTION": 252,
    "TV_AUDIO_DESCRIPTION_MIX_UP": 253,
    "TV_AUDIO_DESCRIPTION_MIX_DOWN": 254,
    "TV_ZOOM_MODE": 255,
    "TV_CONTENTS_MENU": 256,
    "TV_MEDIA_CONTEXT_MENU": 257,
    "TV_TIMER_PROGRAMMING": 258,
    "HELP": 259,
    "NAVIGATE_PREVIOUS": 260,
    "NAVIGATE_NEXT": 261,
    "NAVIGATE_IN": 262,
    "NAVIGATE_OUT": 263,
    "STEM_PRIMARY": 264,
    "STEM_1": 265,
    "STEM_2": 266,
    "STEM_3": 267,
    "DPAD_UP_LEFT": 268,
    "DPAD_DOWN_LEFT": 269,
    "DPAD_UP_RIGHT": 270,
    "DPAD_DOWN_RIGHT": 271,
    "MEDIA_SKIP_FORWARD": 272,
    "MEDIA_SKIP_BACKWARD": 273,
    "MEDIA_STEP_FORWARD": 274,
    "MEDIA_STEP_BACKWARD": 275,
    "SOFT_SLEEP": 276,
    "CUT": 277,
    "COPY": 278,
    "PASTE": 279,
    "SYSTEM_NAVIGATION_UP": 280,
    "SYSTEM_NAVIGATION_DOWN": 281,
    "SYSTEM_NAVIGATION_LEFT": 282,
    "SYSTEM_NAVIGATION_RIGHT": 283,
    "ALL_APPS": 284,
    "REFRESH": 285,
    "THUMBS_UP": 286,
    "THUMBS_DOWN": 287,
    "PROFILE_SWITCH": 288,
    "VIDEO_APP_1": 289,
    "VIDEO_APP_2": 290,
    "VIDEO_APP_3": 291,
    "VIDEO_APP_4": 292,
    "VIDEO_APP_5": 293,
    "VIDEO_APP_6": 294,
    "VIDEO_APP_7": 295,
    "VIDEO_APP_8": 296,
    "FEATURED_APP_1": 297,
    "FEATURED_APP_2": 298,
    "FEATURED_APP_3": 299,
    "FEATURED_APP_4": 300,
    "DEMO_APP_1": 301,
    "DEMO_APP_2": 302,
    "DEMO_APP_3": 303,
    "DEMO_APP_4": 304,
    "KEYBOARD_BACKLIGHT_DOWN": 305,
    "KEYBOARD_BACKLIGHT_UP": 306,
    "KEYBOARD_BACKLIGHT_TOGGLE": 307,
    "STYLUS_BUTTON_PRIMARY": 308,
    "STYLUS_BUTTON_SECONDARY": 309,
    "STYLUS_BUTTON_TERTIARY": 310,
    "STYLUS_BUTTON_TAIL": 311,
    "RECENT_APPS": 312,
    "MACRO_1": 313,
    "MACRO_2": 314,
    "MACRO_3": 315,
    "MACRO_4": 316,
    "EMOJI_PICKER": 317,
    "SCREENSHOT": 318,
    "DICTATE": 319,
    "NEW": 320,
    "CLOSE": 321,
    "DO_NOT_DISTURB": 322,
    "PRINT": 323,
    "LOCK": 324,
    "FULLSCREEN": 325,
    "F13": 326,
    "F14": 327,
    "F15": 328,
    "F16": 329,
    "F17": 330,
    "F18": 331,
    "F19": 332,
    "F20": 333,
    "F21": 334,
    "F22": 335,
    "F23": 336,
    "F24": 337,
}

AXES = {
    "X": 0,
    "Y": 1,
    "PRESSURE": 2,
    "SIZE": 3,
    "TOUCH_MAJOR": 4,
    "TOUCH_MINOR": 5,
    "TOOL_MAJOR": 6,
    "TOOL_MINOR": 7,
    "ORIENTATION": 8,
    "VSCROLL": 9,
    "HSCROLL": 10,
    "Z": 11,
    "RX": 12,
    "RY": 13,
    "RZ": 14,
    "HAT_X": 15,
    "HAT_Y": 16,
    "LTRIGGER": 17,
    "RTRIGGER": 18,
    "THROTTLE": 19,
    "RUDDER": 20,
    "WHEEL": 21,
    "GAS": 22,
    "BRAKE": 23,
    "DISTANCE": 24,
    "TILT": 25,
    "SCROLL": 26,
    "RELATIVE_X": 27,
    "RELATIVE_Y": 28,
    "GENERIC_1": 32,
    "GENERIC_2": 33,
    "GENERIC_3": 34,
    "GENERIC_4": 35,
    "GENERIC_5": 36,
    "GENERIC_6": 37,
    "GENERIC_7": 38,
    "GENERIC_8": 39,
    "GENERIC_9": 40,
    "GENERIC_10": 41,
    "GENERIC_11": 42,
    "GENERIC_12": 43,
    "GENERIC_13": 44,
    "GENERIC_14": 45,
    "GENERIC_15": 46,
    "GENERIC_16": 47,
    "GESTURE_X_OFFSET": 48,
    "GESTURE_Y_OFFSET": 49,
    "GESTURE_SCROLL_X_DISTANCE": 50,
    "GESTURE_SCROLL_Y_DISTANCE": 51,
    "GESTURE_PINCH_SCALE_FACTOR": 52,
    "GESTURE_SWIPE_FINGER_COUNT": 53,
}


def parse(path):
    keys = {}
    axes = {}
    for raw in open(path):
        t = raw.split("#")[0].split()
        if len(t) < 3:
            continue
        if t[0] == "key":
            if t[1] == "usage":
                continue
            scan = int(t[1], 0)
            keys[scan] = KEYCODES[t[2]]
        elif t[0] == "axis":
            scan = int(t[1], 0)
            rest = t[2:]
            if rest[0] == "invert":
                axes[scan] = ("invert", AXES[rest[1]])
            elif rest[0] == "split":
                axes[scan] = ("split", int(rest[1], 0), AXES[rest[2]], AXES[rest[3]])
            else:
                flat = 0
                if len(rest) >= 3 and rest[1] == "flat":
                    flat = int(rest[2], 0)
                axes[scan] = ("axis", AXES[rest[0]], flat)
    return keys, axes


def kotlin_map(m, indent):
    if not m:
        return "emptyMap()"
    body = ", ".join(f"{k} to {v}" for k, v in sorted(m.items()))
    return "mapOf(" + body + ")"


def kotlin_axes(m):
    if not m:
        return "emptyMap()"
    parts = []
    for scan, spec in sorted(m.items()):
        if spec[0] == "axis":
            parts.append(f"{scan} to AxisMap({spec[1]}, flat = {spec[2]})")
        elif spec[0] == "invert":
            parts.append(f"{scan} to AxisMap({spec[1]}, invert = true)")
        else:
            parts.append(f"{scan} to AxisMap(-1, splitAt = {spec[1]}, splitHigh = {spec[2]}, splitLow = {spec[3]})")
    return "mapOf(" + ", ".join(parts) + ")"


def main():
    generic_keys, generic_axes = parse(os.path.join(KL_DIR, "Generic.kl"))
    vendor = {}
    for path in sorted(glob.glob(os.path.join(KL_DIR, "Vendor_*.kl"))):
        name = os.path.basename(path)
        m = re.match(r"Vendor_([0-9a-fA-F]+)_Product_([0-9a-fA-F]+)"
                     r"(?:_Version_([0-9a-fA-F]+))?(_fallback)?\.kl$", name)
        if not m:
            print(f"skipping unparsed {name}", file=sys.stderr)
            continue
        v, p, ver, fallback = m.groups()
        key = f"{int(v, 16)}:{int(p, 16)}"
        if ver:
            key += f":{int(ver, 16)}"
        if fallback:
            key += ":fallback"
        vendor[key] = parse(path)

    names = {v: "KEYCODE_" + k for k, v in KEYCODES.items()}
    out = []
    out.append("package com.joeysretro.joey64.linux.input")
    out.append("")
    out.append("// GENERATED by devtools/gen-keylayouts.py from AOSP's key layout files")
    out.append("// (devtools/keylayouts/, Apache-2.0). Do not edit; regenerate instead.")
    out.append("")
    out.append("/** How one kernel axis maps to an Android axis (a .kl axis line). */")
    out.append("class AxisMap(")
    out.append("    val axis: Int,")
    out.append("    val invert: Boolean = false,")
    out.append("    val flat: Int = 0,")
    out.append("    /** Split axis: above [splitAt] (raw) is [splitHigh], below is [splitLow]; -1 when not split. */")
    out.append("    val splitAt: Int = -1,")
    out.append("    val splitHigh: Int = -1,")
    out.append("    val splitLow: Int = -1,")
    out.append(")")
    out.append("")
    out.append("/** One .kl file: kernel scan code to Android key code, kernel axis to [AxisMap]. */")
    out.append("class KeyLayout(val keys: Map<Int, Int>, val axes: Map<Int, AxisMap>)")
    out.append("")
    out.append("object KeyLayouts {")
    out.append(f"    val generic = KeyLayout({kotlin_map(generic_keys, 4)}, {kotlin_axes(generic_axes)})")
    out.append("")
    out.append('    /** Vendor layouts by vendor:product[:version|:fallback] (decimal). */')
    vendor_keys = sorted(vendor)
    chunks = [vendor_keys[i:i + 12] for i in range(0, len(vendor_keys), 12)]
    out.append("    val vendor: Map<String, KeyLayout> = buildMap {")
    for i in range(len(chunks)):
        out.append(f"        putAll(vendorChunk{i}())")
    out.append("    }")
    out.append("")
    out.append("    // Chunked so no generated method exceeds the JVM's 64 KB limit.")
    for i, chunk in enumerate(chunks):
        out.append(f"    private fun vendorChunk{i}(): Map<String, KeyLayout> = mapOf(")
        for key in chunk:
            keys, axes = vendor[key]
            out.append(f'        "{key}" to KeyLayout({kotlin_map(keys, 8)}, {kotlin_axes(axes)}),')
        out.append("    )")
    out.append("")
    out.append("    /** Android's lookup order: vendor+product+version, vendor+product, fallback, Generic. */")
    out.append("    fun forDevice(vendorId: Int, productId: Int, version: Int): KeyLayout =")
    out.append('        vendor["$vendorId:$productId:$version"]')
    out.append('            ?: vendor["$vendorId:$productId"]')
    out.append('            ?: vendor["$vendorId:$productId:fallback"]')
    out.append("            ?: generic")
    out.append("")
    out.append("    fun hasVendorLayout(vendorId: Int, productId: Int, version: Int): Boolean =")
    out.append('        vendor.containsKey("$vendorId:$productId:$version") ||')
    out.append('            vendor.containsKey("$vendorId:$productId") ||')
    out.append('            vendor.containsKey("$vendorId:$productId:fallback")')
    out.append("")
    out.append("    /** AOSP's KEYCODE_* name for a code, as KeyEvent.keyCodeToString gives it. */")
    out.append("    fun keyName(code: Int): String = NAMES[code] ?: \"KEYCODE_$code\"")
    out.append("")
    name_items = sorted(names.items())
    name_chunks = [name_items[i:i + 80] for i in range(0, len(name_items), 80)]
    out.append("    private val NAMES: Map<Int, String> = buildMap {")
    for i in range(len(name_chunks)):
        out.append(f"        putAll(namesChunk{i}())")
    out.append("    }")
    for i, chunk in enumerate(name_chunks):
        body = ", ".join(f'{code} to "{name}"' for code, name in chunk)
        out.append(f"    private fun namesChunk{i}(): Map<Int, String> = mapOf({body})")
    out.append("}")
    out.append("")
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w") as f:
        f.write("\n".join(out))
    print(f"wrote {OUT}: generic {len(generic_keys)} keys, {len(vendor)} vendor layouts")


if __name__ == "__main__":
    main()
