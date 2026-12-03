#!/usr/bin/env python3
"""Make browser/branding/neox in a Gecko source tree.

It starts from Mozilla's "unofficial" branding (the only one meant for other builds), puts NEOX's
own text files over it, and redraws every picture from neox.svg at the size of the picture it
replaces, so no Mozilla artwork is left. Needs rsvg-convert and ImageMagick (magick or convert);
ICO and ICNS files are written here.

    make_branding.py <gecko source dir>
"""
from __future__ import annotations

import shutil
import struct
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
LOGO = HERE / "neox.svg"
WORDMARK = HERE / "wordmark.svg"
FILES = HERE / "files"
BG = "#0B1220"            # NEOX's Midnight Glass background


def run(*args: str) -> None:
    subprocess.run(args, check=True)


def magick() -> str:
    for name in ("magick", "convert"):
        if shutil.which(name):
            return name
    sys.exit("ImageMagick (magick or convert) is needed")


def size_of(path: Path) -> tuple[int, int]:
    out = subprocess.run([magick(), "identify", "-format", "%w %h", str(path) + "[0]"]
                         if magick() == "magick" else ["identify", "-format", "%w %h", str(path) + "[0]"],
                         check=True, capture_output=True, text=True).stdout.split()
    return int(out[0]), int(out[1])


def logo_png(size: int, out: Path) -> None:
    run("rsvg-convert", "-w", str(size), "-h", str(size), "-o", str(out), str(LOGO))


def picture(w: int, h: int, out: Path, background: str | None) -> None:
    """The logo centred on a w x h canvas (transparent, or on NEOX's background)."""
    side = max(1, int(min(w, h) * (0.62 if background else 1.0)))
    with tempfile.TemporaryDirectory() as tmp:
        src = Path(tmp) / "logo.png"
        logo_png(side, src)
        fmt = {".bmp": "BMP3:", ".jpg": "JPG:"}.get(out.suffix.lower(), "PNG32:")
        run(magick(), "-size", f"{w}x{h}", f"xc:{background or 'none'}", str(src),
            "-gravity", "center", "-composite", f"{fmt}{out}")


def png_bytes(size: int) -> bytes:
    with tempfile.TemporaryDirectory() as tmp:
        p = Path(tmp) / "i.png"
        logo_png(size, p)
        return p.read_bytes()


def write_ico(out: Path, sizes=(16, 24, 32, 48, 64, 128, 256)) -> None:
    """A Windows .ico whose images are PNGs (allowed since Windows Vista)."""
    images = [png_bytes(s) for s in sizes]
    head = struct.pack("<HHH", 0, 1, len(images))
    offset = 6 + 16 * len(images)
    entries, data = b"", b""
    for s, img in zip(sizes, images):
        dim = 0 if s >= 256 else s
        entries += struct.pack("<BBBBHHII", dim, dim, 0, 0, 1, 32, len(img), offset + len(data))
        data += img
    out.write_bytes(head + entries + data)


def write_icns(out: Path) -> None:
    """A macOS .icns made of PNG images (ic07..ic14 types)."""
    types = [("icp4", 16), ("icp5", 32), ("ic07", 128), ("ic08", 256), ("ic09", 512),
             ("ic10", 1024), ("ic11", 32), ("ic12", 64), ("ic13", 256), ("ic14", 512)]
    body = b""
    for t, s in types:
        img = png_bytes(s)
        body += t.encode() + struct.pack(">I", len(img) + 8) + img
    out.write_bytes(b"icns" + struct.pack(">I", len(body) + 8) + body)


def main() -> None:
    src = Path(sys.argv[1]).resolve()
    unofficial = src / "browser/branding/unofficial"
    dst = src / "browser/branding/neox"
    if not unofficial.is_dir():
        sys.exit(f"no {unofficial}")
    if dst.exists():
        shutil.rmtree(dst)
    shutil.copytree(unofficial, dst)

    # NEOX's own text files over Mozilla's
    for f in FILES.rglob("*"):
        if f.is_file():
            target = dst / f.relative_to(FILES)
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(f, target)

    # every picture redrawn from NEOX's logo at its original size
    for p in sorted(dst.rglob("*")):
        ext = p.suffix.lower()
        if ext in (".png", ".bmp", ".jpg"):
            w, h = size_of(p)
            banner = ext in (".bmp", ".jpg") or p.name.startswith(("background", "Wide", "about.png"))
            picture(w, h, p, BG if banner else None)
        elif ext == ".ico":
            write_ico(p)
        elif ext == ".icns":
            write_icns(p)
        elif ext == ".svg":
            shutil.copy2(WORDMARK if "wordmark" in p.name else LOGO, p)

    # macOS asset catalog: Mozilla's holds its own icon and can only be rebuilt with Xcode's actool.
    # Without it, macOS uses the .icns above (patches/ drops CFBundleIconName and the copy).
    (dst / "Assets.car").unlink(missing_ok=True)
    print(f"branding written to {dst}")


if __name__ == "__main__":
    main()
