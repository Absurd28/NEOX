#!/usr/bin/env python3
"""Check that every pref in desktop/neox/prefs.js exists in the pinned Gecko source.

A misspelt pref is silently ignored by Gecko, so a typo would quietly switch a protection off.

    check_prefs.py <gecko source dir>
"""
from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
PREFS = REPO / "desktop/neox/prefs.js"
# prefs NEOX introduces itself
OWN = {"neox.version"}


def names() -> list[str]:
    return re.findall(r'^pref\("([^"]+)"', PREFS.read_text(encoding="utf-8"), re.M)


def main() -> int:
    src = Path(sys.argv[1])
    wanted = [n for n in names() if n not in OWN]
    missing = []
    for n in wanted:
        r = subprocess.run(["grep", "-rIlF", "--include=*.js", "--include=*.yaml", "--include=*.mjs",
                            "--include=*.sys.mjs", "--include=*.cpp", "--include=*.h", "--include=*.toml",
                            "-m", "1", n, str(src / "modules/libpref"), str(src / "browser"), str(src / "toolkit"),
                            str(src / "netwerk"), str(src / "dom"), str(src / "services")],
                           capture_output=True, text=True)
        if not r.stdout.strip():
            missing.append(n)
    print(f"{len(wanted) - len(missing)} of {len(wanted)} prefs found in {src}")
    for n in missing:
        print("  MISSING:", n)
    return 1 if missing else 0


if __name__ == "__main__":
    sys.exit(main())
