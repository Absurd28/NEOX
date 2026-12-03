#!/usr/bin/env python3
"""Check that NEOX carries no trace of Chromium or DuckDuckGo, and never calls itself Firefox.

Two checks:

    no_traces.py                 NEOX's own files in this repository
    no_traces.py --built <dir>   an unpacked desktop build (the folder holding application.ini)

What this does not cover: Gecko itself, which NEOX uses unchanged apart from desktop/patches.
Gecko contains a few components that came from the Chromium project (its IPC base, sandbox and
the WebRTC library), and its user-agent string says "Firefox" so websites work. Those are part
of the engine, not NEOX's interface, and the README says so.
"""
from __future__ import annotations

import argparse
import configparser
import re
import subprocess
import sys
import struct
import zlib
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent

# words that must not appear anywhere in NEOX's own files
FORBIDDEN = re.compile(r"chromium|duck\s*duck\s*go|\bddg\b|google\s+chrome|\bchrome\.(runtime|tabs|storage|"
                       r"windows|proxy|action|browserAction|webRequest|extension|i18n|scripting)\b", re.I)
# names Gecko and the WebExtension format require; they are API names, not branding
ALLOWED_NAMES = re.compile(r"ChromeUtils|chrome_url_overrides|chrome_settings_overrides|chrome://", re.I)
# honest statements that mention Chromium to say NEOX is not built on it (file, text)
ALLOWED_LINES = [
    ("README.md", "not Chromium-based"),
    # the checks themselves name what they look for
    ("tests/no_traces.py", ""),
    ("tests/unit/addon.test.js", ""),
    ("tests/lint.sh", "no trace of Chromium or DuckDuckGo"),
    (".github/workflows/ci.yml", "Chromium or DuckDuckGo"),
]

# files whose text people see: they must say NEOX, never Firefox or Mozilla (comments aside)
VISIBLE = [
    "desktop/branding/files/locales/en-US/brand.ftl",
    "desktop/branding/files/locales/en-US/brand.properties",
    "desktop/branding/files/branding.nsi",
    "desktop/branding/files/configure.sh",
]
VISIBLE_GLOBS = ["shared/addon/**/*.html", "shared/addon/**/*.js", "shared/addon/manifest.json",
                 "shared/search.json", "android/app/src/main/res/**/*.xml"]
BRAND = re.compile(r"firefox|mozilla", re.I)


def tracked() -> list[Path]:
    out = subprocess.run(["git", "ls-files", "-z"], cwd=REPO, capture_output=True, text=True, check=True).stdout
    return [REPO / p for p in out.split("\0") if p]


def is_text(p: Path) -> bool:
    try:
        p.read_text(encoding="utf-8")
        return True
    except (UnicodeDecodeError, OSError):
        return False


def allowed(rel: str, line: str) -> bool:
    for f, text in ALLOWED_LINES:
        if rel == f and (not text or text in line):
            return True
    return False


def comment(line: str) -> bool:
    s = line.strip()
    return s.startswith(("#", "//", "/*", "*", "<!--", ";"))


def check_source() -> list[str]:
    bad = []
    for p in tracked():
        rel = p.relative_to(REPO).as_posix()
        if not p.is_file() or not is_text(p):
            continue
        for n, line in enumerate(p.read_text(encoding="utf-8").splitlines(), 1):
            hit = FORBIDDEN.search(ALLOWED_NAMES.sub("", line))
            if hit and not allowed(rel, line):
                bad.append(f"{rel}:{n}: {hit.group(0)!r}: {line.strip()[:100]}")
    visible = {REPO / v for v in VISIBLE}
    for g in VISIBLE_GLOBS:
        visible.update(REPO.glob(g))
    for p in sorted(visible):
        if not p.is_file():
            continue
        rel = p.relative_to(REPO).as_posix()
        for n, line in enumerate(p.read_text(encoding="utf-8").splitlines(), 1):
            if BRAND.search(line) and not comment(line):
                bad.append(f"{rel}:{n}: brand word in visible text: {line.strip()[:100]}")
    return bad


def omni_text(omni: Path, names: list[str]) -> dict[str, str]:
    """Read files out of an omni.ja. Gecko lays these zips out its own way (the central directory
    first), which Python's zipfile refuses, so this walks the local file headers instead."""
    data = omni.read_bytes()
    want, out, pos = set(names), {}, 0
    while want:
        pos = data.find(b"PK", pos)
        if pos < 0:
            break
        (_, _, flags, method, _, _, _, csize, _, nlen, xlen) = struct.unpack_from("<IHHHHHIIIHH", data, pos)
        name = data[pos + 30:pos + 30 + nlen].decode("utf-8", "replace")
        body = pos + 30 + nlen + xlen
        if name in want and not flags & 0x08:
            raw = data[body:body + csize]
            text = zlib.decompress(raw, -15) if method == 8 else raw
            out[name] = text.decode("utf-8", "replace")
            want.discard(name)
        pos = body + (csize if not flags & 0x08 else 0) if nlen else pos + 4
    return out


def check_built(app: Path) -> list[str]:
    bad = []
    ini = configparser.ConfigParser()
    if not (app / "application.ini").is_file():
        return [f"{app}: no application.ini (give the folder of the unpacked build)"]
    ini.read(app / "application.ini", encoding="utf-8")
    for key, want in (("Vendor", "NEOX"), ("Name", "NEOX"), ("RemotingName", "neox")):
        got = ini.get("App", key, fallback=None)
        if got != want:
            bad.append(f"application.ini App.{key} is {got!r}, want {want!r}")

    dump = "defaults/settings/main/search-config-v2.json"
    gre = omni_text(app / "omni.ja", [dump, "localization/en-US/toolkit/branding/brandings.ftl"])
    browser = omni_text(app / "browser/omni.ja", ["localization/en-US/branding/brand.ftl",
                                                   "chrome/en-US/locale/branding/brand.properties",
                                                   "defaults/preferences/firefox-branding.js", dump])
    # the browser's remote-settings dumps are in browser/omni.ja (DIST_SUBDIR browser)
    search = browser.get(dump) or gre.get(dump)
    if search is None:
        bad.append(f"neither omni.ja has {dump}")
    else:
        if FORBIDDEN.search(search) or re.search(r"duckduckgo", search, re.I):
            bad.append("the built search list mentions DuckDuckGo")
        for e in ("startpage", "brave", "mojeek", "qwant", "ecosia"):
            if f'"identifier": "{e}"' not in search and f'"identifier":"{e}"' not in search:
                bad.append(f"the built search list is missing {e}")
    ftl = browser.get("localization/en-US/branding/brand.ftl")
    if ftl is None:
        bad.append("browser/omni.ja has no branding/brand.ftl")
    else:
        for n, line in enumerate(ftl.splitlines(), 1):
            if BRAND.search(line) and not comment(line):
                bad.append(f"built brand.ftl:{n}: {line.strip()}")
    features = gre.get("localization/en-US/toolkit/branding/brandings.ftl", "")
    for term in ("firefoxview", "firefox-home", "screenshots", "translations", "firefox-suggest", "firefoxlabs"):
        m = re.search(rf"^-{term}-brand-name\s*=\s*(.*)$", features, re.M)
        if not m or not m.group(1).startswith("NEOX"):
            bad.append(f"built brandings.ftl: -{term}-brand-name is {m.group(1) if m else 'missing'}")
    prefs = browser.get("defaults/preferences/firefox-branding.js", "")
    if 'pref("neox.version"' not in prefs:
        bad.append("NEOX's prefs are not in the built branding prefs")
    exts = list((app / "distribution/extensions").glob("*.xpi")) if (app / "distribution").is_dir() else []
    if "uBlock0@raymondhill.net.xpi" not in [x.name for x in exts]:
        bad.append("Shields (uBlock Origin) is not in distribution/extensions")
    return bad


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--built", type=Path, help="unpacked desktop build to check instead of the repo")
    a = ap.parse_args()
    bad = check_built(a.built) if a.built else check_source()
    where = a.built or "NEOX's own files"
    if bad:
        print(f"no_traces: {len(bad)} problem(s) in {where}")
        for b in bad:
            print("  " + b)
        return 1
    print(f"no_traces: clean ({where})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
