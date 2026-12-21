#!/usr/bin/env python3
"""Build the proof library fixture (design section 6): games.tsv plus
covers/NNNN.png, from any 500 images.

Usage: make-proof-library.py <image-dir> <out-dir> [count]

Titles come from image file names. With fewer images than count, images
repeat with a suffix so the fixture still holds count games (the section
9 fixture is 500 games with covers). PNG/JPEG input is copied as-is when
it is already PNG; other formats need Pillow if available.
"""
import shutil
import sys
from pathlib import Path


def main() -> int:
    if len(sys.argv) < 3:
        print(__doc__)
        return 2
    image_dir = Path(sys.argv[1])
    out_dir = Path(sys.argv[2])
    count = int(sys.argv[3]) if len(sys.argv) > 3 else 500
    images = sorted(
        p for p in image_dir.rglob("*")
        if p.suffix.lower() in {".png", ".jpg", ".jpeg", ".webp"}
    )
    if not images:
        print(f"no images under {image_dir}", file=sys.stderr)
        return 1
    covers = out_dir / "covers"
    covers.mkdir(parents=True, exist_ok=True)
    titles = []
    for i in range(count):
        src = images[i % len(images)]
        title = src.stem.replace("_", " ").replace("-", " ").title()
        if i >= len(images):
            title = f"{title} ({i // len(images) + 1})"
        titles.append(title)
        dest = covers / f"{i:04d}.png"
        if src.suffix.lower() == ".png":
            shutil.copyfile(src, dest)
        else:
            try:
                from PIL import Image
            except ImportError:
                print("converting non-PNG covers needs Pillow (pip install pillow)",
                      file=sys.stderr)
                return 1
            Image.open(src).convert("RGB").save(dest)
    (out_dir / "games.tsv").write_text("\n".join(titles) + "\n")
    print(f"wrote {count} games to {out_dir}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
