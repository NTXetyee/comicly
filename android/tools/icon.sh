#!/usr/bin/env bash
# Fetches Material Symbols Rounded icons as vector drawables:
#   tools/icon.sh download_done star:fill   ->  ic_download_done.xml, ic_star_fill.xml
set -euo pipefail
out="$(cd "$(dirname "$0")/../app/src/main/res/drawable" && pwd)"
for arg in "$@"; do
  name="${arg%%:*}"; style=default; suffix=""; label="$name"
  if [[ "$arg" == *:fill ]]; then style=fill1; suffix="_fill"; label="$name (filled)"; fi
  file="$out/ic_${name}${suffix}.xml"
  xml="$(curl -fsS --retry 3 "https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/$name/$style/24px.xml")"
  XML="$xml" LABEL="$label" python3 - "$file" <<'P'
import os, re, sys
xml = os.environ["XML"]
paths = re.findall(r'android:pathData="([^"]+)"', xml)
w, h = (re.search(r'android:viewport%s="([^"]+)"' % k, xml).group(1) for k in ("Width", "Height"))
body = "\n".join('    <path\n        android:fillColor="#FF000000"\n        android:pathData="%s" />' % p for p in paths)
open(sys.argv[1], "w").write(f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Material Symbols Rounded "{os.environ["LABEL"]}", Apache-2.0. Tinted by Compose. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="{w}"
    android:viewportHeight="{h}">
{body}
</vector>
''')
P
  echo "ic_${name}${suffix}.xml"
done
