#!/usr/bin/env python3
"""Assemble NEOX's built-in add-on for one platform.

    build_addon.py <overlay dir> <out dir>

Copies shared/addon and shared/search.json, then the overlay's files (for example the desktop's
privileged API in desktop/addon), and merges the overlay's manifest.overlay.json into
manifest.json (objects merged, lists joined without duplicates).
"""
from __future__ import annotations

import json
import shutil
import sys
from pathlib import Path

SHARED = Path(__file__).resolve().parent.parent


def merge(base, extra):
    if isinstance(base, dict) and isinstance(extra, dict):
        out = dict(base)
        for k, v in extra.items():
            out[k] = merge(base[k], v) if k in base else v
        return out
    if isinstance(base, list) and isinstance(extra, list):
        return base + [x for x in extra if x not in base]
    return extra


def build(overlay: Path, out: Path) -> dict:
    if out.exists():
        shutil.rmtree(out)
    shutil.copytree(SHARED / "addon", out)
    shutil.copy2(SHARED / "search.json", out / "search.json")
    manifest = json.loads((out / "manifest.json").read_text(encoding="utf-8"))
    for f in overlay.rglob("*"):
        if not f.is_file():
            continue
        rel = f.relative_to(overlay)
        if rel.name == "manifest.overlay.json":
            manifest = merge(manifest, json.loads(f.read_text(encoding="utf-8")))
            continue
        (out / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(f, out / rel)
    (out / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8", newline="\n")
    return manifest


if __name__ == "__main__":
    m = build(Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve())
    print(f"NEOX add-on {m['version']} -> {sys.argv[2]}")
