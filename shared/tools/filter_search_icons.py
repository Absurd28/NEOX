#!/usr/bin/env python3
"""Keep only the search-engine icons of NEOX's own engines in Gecko's bundled dump.

Gecko ships icons for Mozilla's engines (search-config-icons.json plus one attachment file per
icon, listed in services/settings/dumps/main/moz.build). NEOX keeps the records and files of the
engines in shared/search.json and drops the rest, so no other engine's icon ships.

    filter_search_icons.py <search.json> <gecko source dir>
"""
from __future__ import annotations

import fnmatch
import json
import re
import sys
from pathlib import Path


def main() -> None:
    ours = {e["id"] for e in json.load(open(sys.argv[1], encoding="utf-8"))["engines"]}
    main_dir = Path(sys.argv[2]) / "services/settings/dumps/main"
    icons = main_dir / "search-config-icons.json"
    dump = json.loads(icons.read_text(encoding="utf-8"))

    def wanted(rec):
        return any(fnmatch.fnmatch(ident, pat) for pat in rec.get("engineIdentifiers", []) for ident in ours)

    kept = [r for r in dump["data"] if wanted(r)]
    dropped = {r["id"] for r in dump["data"]} - {r["id"] for r in kept}
    dump["data"] = kept
    icons.write_text(json.dumps(dump, indent=2) + "\n", encoding="utf-8")

    build = main_dir / "moz.build"
    lines = build.read_text(encoding="utf-8").splitlines(True)
    pat = re.compile(r'"search-config-icons/([0-9a-f-]+)(\.meta\.json)?"')
    out = []
    for line in lines:
        m = pat.search(line)
        if m and m.group(1) in dropped:
            continue
        out.append(line)
    build.write_text("".join(out), encoding="utf-8")
    for i in dropped:
        for f in (main_dir / "search-config-icons" / i, main_dir / "search-config-icons" / (i + ".meta.json")):
            f.unlink(missing_ok=True)
    print(f"search icons: kept {len(kept)} for {sorted(ours)}, dropped {len(dropped)}")


if __name__ == "__main__":
    main()
