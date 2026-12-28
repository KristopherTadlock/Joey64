#!/usr/bin/env python3
"""Generate Compose Multiplatform resources from the Android res/values* files.

res/values stays the one source of truth translators edit (design D4); this
emits the same strings and plurals in Compose-resources form for the shared
module's JVM target, so parity is compile-checked in PR 1 while Android keeps
reading its own resources. Run by the :shared generateComposeResources task.

Transforms, Android -> Compose resources:
  \\' and \\"        -> ' and "   (Android escapes; Compose needs none)
  \\\\               -> \\
  %%                 -> %         (only where a format argument follows the
                                   string; a literal % with no arguments is
                                   left alone by Android and Compose alike)
  %1$s, %2$d, ...    -> unchanged (Compose resources use the same form)
  %1$.1f              -> %1$s (Compose resources has no float precision;
                         the JVM resString actual formats the number)
  values-zh-rCN      -> values-zh-rCN (Compose qualifiers match Android's
                                   language/region spelling here)
Styling markup (<b> etc.) is carried through as text, as Android carries it
when the string is read with getString.

The strings are written a second time, a file for each language that is read
whole at the start (TextTable.kt): Compose opens its own file again for every
string it has not shown yet and unpacks everything before it, on the thread
that draws. files/texts.txt is values/, files/texts-zh-rCN.txt values-zh-rCN/;
a line is the string's id (gen-res.py's hash of its name), a tab and the text,
with \\\\, \\n, \\r and \\t for a backslash, a line end and a tab.
"""
import re
import shutil
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from xml.sax.saxutils import escape

FORMAT_ARG = re.compile(r"%\d+\$[a-zA-Z]")


def convert(text):
    if text is None:
        return ""
    # Android strips surrounding quotes (they only protect edge spaces).
    if len(text) >= 2 and text.startswith('"') and text.endswith('"'):
        text = text[1:-1]
    if FORMAT_ARG.search(text):
        text = text.replace("%%", "%")
    text = re.sub(r"%(\d+)\$\.\d+f", r"%\1$s", text)
    # Single pass, so \\n (a literal backslash then n) stays two characters
    # instead of becoming backslash + newline; unknown escapes pass through.
    escapes = {"n": "\n", "t": "\t", "'": "'", '"': '"', "\\": "\\"}
    return re.sub(r"\\(.)", lambda m: escapes.get(m.group(1), m.group(0)), text)


def inner_text(elem):
    # Text plus any styling markup, as literal text.
    parts = [elem.text or ""]
    for child in elem:
        parts.append(f"<{child.tag}>{inner_text(child)}</{child.tag}>")
        parts.append(child.tail or "")
    return "".join(parts)


def convert_file(src, dst):
    root = ET.parse(src).getroot()
    lines = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
    for elem in root:
        if elem.tag == "string":
            name = elem.get("name")
            lines.append(f'    <string name="{name}">{escape(convert(inner_text(elem)))}</string>')
        elif elem.tag == "plurals":
            name = elem.get("name")
            lines.append(f'    <plurals name="{name}">')
            for item in elem:
                lines.append(
                    f'        <item quantity="{item.get("quantity")}">'
                    f"{escape(convert(inner_text(item)))}</item>"
                )
            lines.append("    </plurals>")
    lines.append("</resources>")
    dst.parent.mkdir(parents=True, exist_ok=True)
    dst.write_text("\n".join(lines) + "\n", encoding="utf-8")


def res_hash(name):
    # gen-res.py's: the ids in Res.kt.
    h = 0x811C9DC5
    for b in name.encode("utf-8"):
        h = ((h ^ b) * 0x01000193) & 0xFFFFFFFF
    return h & 0x7FFFFFFF or 1


def write_texts(src, dst):
    lines = []
    for elem in ET.parse(src).getroot():
        if elem.tag != "string":
            continue
        text = convert(inner_text(elem))
        # What Compose's own converter still does to the text it gets.
        text = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), text)
        for raw, escaped in (("\\", "\\\\"), ("\n", "\\n"), ("\r", "\\r"), ("\t", "\\t")):
            text = text.replace(raw, escaped)
        lines.append(f'{res_hash(elem.get("name"))}\t{text}\n')
    dst.parent.mkdir(parents=True, exist_ok=True)
    dst.write_bytes("".join(lines).encode("utf-8"))


def convert_drawables(res_dir, out_dir):
    # Android vector drawables -> Compose vector XML (item 4): same geometry,
    # android: attribute prefix dropped, dp suffix dropped.
    src_dir = res_dir / "drawable"
    if not src_dir.exists():
        return
    dst_dir = out_dir / "drawable"
    dst_dir.mkdir(parents=True, exist_ok=True)
    for src in sorted(src_dir.glob("*.xml")):
        text = src.read_text(encoding="utf-8")
        if "<vector" not in text:
            continue
        # Compose Multiplatform vector XML is Android vector XML as-is
        # (xmlns:android + android: attributes); stripping the prefix breaks
        # its parser (lookupPrefix NPE, ProofSceneTest).
        text = re.sub(r"<!--.*?-->", "", text, flags=re.S)
        (dst_dir / src.name).write_text(text, encoding="utf-8")


def copy_fonts(res_dir, out_dir):
    src_dir = res_dir / "font"
    if not src_dir.exists():
        return
    dst_dir = out_dir / "font"
    dst_dir.mkdir(parents=True, exist_ok=True)
    for src in sorted(src_dir.iterdir()):
        if src.suffix.lower() in (".ttf", ".otf"):
            shutil.copyfile(src, dst_dir / src.name)


def main():
    res_dir, out_dir = Path(sys.argv[1]), Path(sys.argv[2])
    for values in sorted(res_dir.glob("values*")):
        src = values / "strings.xml"
        if src.exists():
            convert_file(src, out_dir / values.name / "strings.xml")
            write_texts(src, out_dir / "files" / f'texts{values.name[len("values"):]}.txt')
    convert_drawables(res_dir, out_dir)
    copy_fonts(res_dir, out_dir)


if __name__ == "__main__":
    main()
