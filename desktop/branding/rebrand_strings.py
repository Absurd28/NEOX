#!/usr/bin/env python3
"""Gecko's en-US interface text, where it names this browser: NEOX instead of Firefox.

Gecko takes the browser's own name from the branding (brand.ftl), but a few strings spell
"Firefox" out, and toolkit/branding/brandings.ftl names built-in features "Firefox View",
"Firefox Home" and so on. This rewrites exactly those. Every rule must match, so a change in a new
Gecko is noticed at build time instead of shipping a stray "Firefox".

Left as they are, because they are true: Mozilla as the organisation that keeps the certificate
store and the add-on policies, Mozilla's own products and services (Relay, Monitor, Mozilla VPN,
Firefox for Android, the Firefox Profiler website), and "import from Firefox". Two sentences said
the browser is "backed by" Mozilla; NEOX is not, so they say what is true instead.

    rebrand_strings.py <gecko source dir>
"""
from __future__ import annotations

import sys
from pathlib import Path

B = "browser/locales/en-US/"
T = "toolkit/locales/en-US/"
D = "devtools/client/locales/en-US/"

# (file, text to find, replacement, how many times it must appear; 0 = at least once)
RULES = [
    # error pages and dialogs about this browser
    (B + "chrome/overrides/appstrings.properties", "Firefox", "NEOX", 0),
    # NEOX's built-in features keep Gecko's feature names under NEOX's name
    (T + "toolkit/branding/brandings.ftl", "= Firefox Screenshots", "= NEOX Screenshots", 1),
    (T + "toolkit/branding/brandings.ftl", "= Firefox Translations", "= NEOX Translations", 1),
    (T + "toolkit/branding/brandings.ftl", "= Firefox Suggest", "= NEOX Suggest", 1),
    (T + "toolkit/branding/brandings.ftl", "= Firefox Home", "= NEOX Home", 1),
    (T + "toolkit/branding/brandings.ftl", "= Firefox View", "= NEOX View", 1),
    (T + "toolkit/branding/brandings.ftl", "= Firefox Labs", "= NEOX Labs", 1),
    (B + "browser/appExtensionFields.ftl", "=Firefox Alpenglow", "=Alpenglow", 1),
    (B + "browser/policies/policies-descriptions.ftl", "the Firefox Screenshots feature", "the Screenshots feature", 1),
    (B + "browser/preferences/preferences.ftl", "Extensions and themes for Firefox desktop",
     "Extensions and themes for { -brand-short-name }", 1),
    # recommended add-ons are Mozilla's programme (Shields, uBlock Origin, carries the badge)
    (T + "toolkit/about/aboutAddons.ftl", "Firefox only recommends extensions", "Mozilla only recommends extensions", 1),
    # true for NEOX: it uses Mozilla's certificate store; it is not backed by Mozilla
    (T + "toolkit/neterror/certError.ftl", "{ -brand-short-name } is backed by the non-profit Mozilla, which administers",
     "{ -brand-short-name } uses the certificate store of the non-profit Mozilla, which administers", 1),
    (B + "browser/newtab/onboarding.ftl", "Thank you for using { -brand-short-name }, backed by the Mozilla Foundation.",
     "Thank you for using { -brand-short-name }.", 2),
    # developer tools
    (D + "application.ftl", "= Firefox DevTools error", "= NEOX DevTools error", 1),
    (D + "memory.properties", "=Firefox Snapshots", "=NEOX Snapshots", 1),
    (D + "responsive.properties", "multi-process Firefox.", "multi-process NEOX.", 1),
    (D + "aboutdebugging.ftl", "This version of Firefox cannot debug", "This version of { -brand-shorter-name } cannot debug", 1),
]


def main() -> int:
    src = Path(sys.argv[1])
    changed = 0
    for rel, old, new, times in RULES:
        p = src / rel
        text = p.read_text(encoding="utf-8")
        n = text.count(old)
        if n == 0 or (times and n != times):
            print(f"rebrand: {rel}: expected {times or 'at least 1'} of {old!r}, found {n}", file=sys.stderr)
            return 1
        p.write_text(text.replace(old, new), encoding="utf-8", newline="\n")
        changed += n
    print(f"rebrand: {changed} strings in {len({r[0] for r in RULES})} files now say NEOX")
    return 0


if __name__ == "__main__":
    sys.exit(main())
