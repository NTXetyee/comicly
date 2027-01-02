"""Collects the texts the Swift compiler found (SWIFT_EMIT_LOC_STRINGS) into one list, and says which have no Turkish.

Usage: app-texts.py <folder with .stringsdata files> <output .json>
"""

import json
import pathlib
import sys

texts = set()
for file in pathlib.Path(sys.argv[1]).rglob("*.stringsdata"):
    if "Comicly.build" not in str(file) or "Tests" in str(file):
        continue
    for table in json.loads(file.read_text(encoding="utf-8")).get("tables", {}).values():
        texts.update(entry["key"] for entry in table)
pathlib.Path(sys.argv[2]).write_text(json.dumps(sorted(texts), ensure_ascii=False, indent=1), encoding="utf-8")
print(f"{len(texts)} texts")
