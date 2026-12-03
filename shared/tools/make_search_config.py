#!/usr/bin/env python3
"""Turn shared/search.json into Gecko's search-config-v2.json (remote-settings dump format).

NEOX replaces Mozilla's list with this one (desktop/patches/0002 makes Gecko read only this
file). The engines carry no partner codes: NEOX earns nothing from searches.

    make_search_config.py <search.json> <out search-config-v2.json>
"""
from __future__ import annotations

import json
import sys
import uuid

NS = uuid.UUID("6f0c3b1e-6e1c-4c1e-9a4e-6e656f780001")   # fixed, so ids are stable between builds
STAMP = 1764720000000                                    # fixed last_modified (2025-12-03), stable output


def rid(name: str) -> str:
    return str(uuid.uuid5(NS, name))


def build(spec: dict) -> dict:
    engines = spec["engines"]
    ids = [e["id"] for e in engines]
    if spec["default"] not in ids:
        raise SystemExit(f"default {spec['default']!r} is not one of {ids}")
    if len(set(ids)) != len(ids):
        raise SystemExit("duplicate engine ids")
    data = []
    for e in engines:
        data.append({
            "base": {
                "classification": "general",
                "name": e["name"],
                "urls": {"search": {"base": e["search"], "searchTermParamName": e["param"]}},
            },
            "id": rid("engine:" + e["id"]),
            "identifier": e["id"],
            "last_modified": STAMP,
            "recordType": "engine",
            "schema": STAMP,
            "variants": [{"environment": {"allRegionsAndLocales": True}}],
        })
    data.append({"globalDefault": spec["default"], "id": rid("defaultEngines"), "last_modified": STAMP,
                 "recordType": "defaultEngines", "schema": STAMP, "specificDefaults": []})
    data.append({"id": rid("engineOrders"), "last_modified": STAMP, "recordType": "engineOrders",
                 "schema": STAMP,
                 "orders": [{"environment": {"allRegionsAndLocales": True}, "order": ids}]})
    data.append({"id": rid("availableLocales"), "last_modified": STAMP, "recordType": "availableLocales",
                 "schema": STAMP, "locales": ["en-US"]})
    data.sort(key=lambda r: r["id"])
    return {"data": data, "timestamp": STAMP}


def main() -> None:
    spec = json.load(open(sys.argv[1], encoding="utf-8"))
    out = build(spec)
    with open(sys.argv[2], "w", encoding="utf-8", newline="\n") as f:
        json.dump(out, f, indent=2)
        f.write("\n")
    print(f"{sys.argv[2]}: {len(spec['engines'])} engines, default {spec['default']}")


if __name__ == "__main__":
    main()
