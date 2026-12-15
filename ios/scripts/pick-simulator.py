#!/usr/bin/env python3
"""Print the UDID of an available iPhone simulator on the newest iOS runtime.

Reads `xcrun simctl list devices available -j` from stdin. Prefers iPhone 17 Pro, then any
"Pro" iPhone, then any iPhone.
"""
import json
import re
import sys

data = json.load(sys.stdin)["devices"]


def version(runtime: str):
    m = re.search(r"iOS-(\d+)-(\d+)", runtime)
    return (int(m.group(1)), int(m.group(2))) if m else (0, 0)


runtimes = sorted((r for r in data if "iOS" in r and data[r]), key=version, reverse=True)
for runtime in runtimes:
    phones = [d for d in data[runtime] if d.get("isAvailable", True) and d["name"].startswith("iPhone")]
    if not phones:
        continue
    for pref in ("iPhone 17 Pro", "Pro", "iPhone"):
        match = [d for d in phones if pref in d["name"]]
        if match:
            d = match[0]
            print(f"{d['udid']}", end="")
            sys.stderr.write(f"Simulator: {d['name']} ({runtime})\n")
            sys.exit(0)
sys.exit("No iPhone simulator available")
