#!/usr/bin/env python3
"""Adds a release to the AltStore / SideStore source, making the source when there is none yet.

    altstore-source.py <source.json> <tag> <Comicly.ipa> <release notes.md>

The release workflow keeps the file as an asset of the release "altstore", so its address never changes.
"""
import datetime
import json
import os
import plistlib
import re
import sys
import zipfile

REPO = "https://github.com/NTXetyee/comicly"
ICON = "https://raw.githubusercontent.com/NTXetyee/comicly/{sha}/ios/Comicly/Resources/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png"


def plain(markdown):
    """AltStore shows the notes as plain text."""
    text = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", markdown)
    return re.sub(r"[*`]", "", text).strip()


def main():
    path, tag, ipa, notes = sys.argv[1:5]
    with zipfile.ZipFile(ipa) as z:
        info = plistlib.loads(z.read("Payload/Comicly.app/Info.plist"))
    icon = ICON.format(sha=os.environ.get("GITHUB_SHA", "main"))
    version = {
        "version": info["CFBundleShortVersionString"],
        "buildVersion": info["CFBundleVersion"],
        "date": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "localizedDescription": plain(open(notes, encoding="utf-8").read()),
        "downloadURL": f"{REPO}/releases/download/{tag}/Comicly.ipa",
        "size": os.path.getsize(ipa),
        "minOSVersion": info["MinimumOSVersion"],
    }
    old = json.load(open(path, encoding="utf-8"))["apps"][0]["versions"] if os.path.exists(path) else []
    source = {
        "name": "Comicly",
        "identifier": "app.comicly.source",
        "subtitle": "Test versions of Comicly",
        "description": "Test versions of Comicly, a manga, manhwa, manhua and webtoon reader. Free and open source.",
        "iconURL": icon,
        "website": REPO,
        "tintColor": "#9FC131",
        "apps": [{
            "name": "Comicly",
            "bundleIdentifier": info["CFBundleIdentifier"],
            "developerName": "Comicly",
            "subtitle": "Reader for manga and webtoons",
            "localizedDescription": "A reader for manga, manhwa, manhua and webtoons that keeps your tracker up to date.\n\nThe app comes with no sources; you add a source list yourself. No accounts beyond your own tracker sign-ins, and no telemetry.",
            "iconURL": icon,
            "tintColor": "#9FC131",
            "category": "entertainment",
            # Newest first: AltStore offers the first one.
            "versions": [version] + [v for v in old if (v["version"], v.get("buildVersion")) != (version["version"], version["buildVersion"])],
            # AltStore compares these with the app before it installs it.
            "appPermissions": {
                "entitlements": [],
                "privacy": {k: v for k, v in info.items() if k.endswith("UsageDescription")},
            },
        }],
        "news": [],
    }
    with open(path, "w", encoding="utf-8") as f:
        json.dump(source, f, indent=2, ensure_ascii=False)
    print(json.dumps(source, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
