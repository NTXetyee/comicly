#!/usr/bin/env python3
"""Print the UDID of an available simulator on the newest iOS runtime.

Reads `xcrun simctl list devices available -j` from stdin. With no argument picks an iPhone
(iPhone 17 Pro, then any Pro, then any iPhone); with `iPad` picks an iPad (Air 11-inch first).
"""
import json
import re
import sys

data = json.load(sys.stdin)["devices"]


def version(runtime: str):
    m = re.search(r"iOS-(\d+)-(\d+)", runtime)
    return (int(m.group(1)), int(m.group(2))) if m else (0, 0)


kind = sys.argv[1] if len(sys.argv) > 1 else "iPhone"
prefs = ("iPad Air 11", "iPad Air", "iPad Pro 11", "iPad") if kind == "iPad" else ("iPhone 17 Pro", "Pro", "iPhone")
runtimes = sorted((r for r in data if "iOS" in r and data[r]), key=version, reverse=True)
for runtime in runtimes:
    phones = [d for d in data[runtime] if d.get("isAvailable", True) and d["name"].startswith(kind)]
    if not phones:
        continue
    for pref in prefs:
        match = [d for d in phones if pref in d["name"]]
        if match:
            d = match[0]
            print(f"{d['udid']}", end="")
            sys.stderr.write(f"Simulator: {d['name']} ({runtime})\n")
            sys.exit(0)
sys.exit(f"No {kind} simulator available")
