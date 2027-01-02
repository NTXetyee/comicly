#!/usr/bin/env python3
"""Print the UDID of a simulator on the newest iOS runtime, making the device when it isn't there.

    pick-simulator.py "iPad mini (6th generation)"
"""
import json
import re
import subprocess
import sys


def simctl(*args):
    return subprocess.run(["xcrun", "simctl", *args], check=True, capture_output=True, text=True).stdout


name = sys.argv[1]
runtimes = [r for r in json.loads(simctl("list", "runtimes", "-j"))["runtimes"] if r["isAvailable"] and r["identifier"].split(".")[-1].startswith("iOS")]
runtime = max(runtimes, key=lambda r: [int(n) for n in re.findall(r"\d+", r["version"])])
for device in json.loads(simctl("list", "devices", "available", "-j"))["devices"].get(runtime["identifier"], []):
    if device["name"] == name:
        udid = device["udid"]
        break
else:
    kinds = {k["name"]: k["identifier"] for k in json.loads(simctl("list", "devicetypes", "-j"))["devicetypes"]}
    if name not in kinds:
        sys.exit(f"No device type {name}. There are: {', '.join(sorted(kinds))}")
    udid = simctl("create", name, kinds[name], runtime["identifier"]).strip()
sys.stderr.write(f"Simulator: {name}, iOS {runtime['version']}\n")
print(udid, end="")
