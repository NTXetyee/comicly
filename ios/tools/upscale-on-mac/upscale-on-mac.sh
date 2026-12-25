#!/usr/bin/env bash
# Checks the Core ML models and the engine that runs them on this Mac's own processor and chips.
set -euo pipefail
cd "$(dirname "$0")/../.."
work=$(mktemp -d)
mkdir "$work/models.bundle"
for scale in 2 3 4; do xcrun coremlcompiler compile "Comicly/Resources/Models/animevideov3_x$scale.mlpackage" "$work/models.bundle" > /dev/null; done
upscale=Comicly/Features/Upscale
xcrun swiftc -O -swift-version 6 -parse-as-library -import-objc-header Comicly/Comicly-Bridging-Header.h -lz -o "$work/check" \
  $upscale/{AnimeVideoEngine,PagePixels,Tiling,UpscaleStatus}.swift tools/upscale-on-mac/Check.swift
"$work/check" "$work/models.bundle" ../android/app/src/androidTest/assets/upscale
