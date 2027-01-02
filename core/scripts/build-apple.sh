#!/usr/bin/env bash
# Builds the core for iOS device + simulator, generates Swift bindings and an XCFramework.
# macOS only. Output: ios/Core/ComiclyCoreFFI.xcframework and ios/Core/Sources/ComiclyCore/comicly_core.swift
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CORE="$ROOT/core"
OUT="$ROOT/ios/Core"
PROFILE="${PROFILE:-release}"
# SOURCES=no: the App Store version, without source lists, packages and what runs them.
FEATURES=$([ "${SOURCES:-yes}" = no ] && echo --no-default-features || echo "")
FLAG=$([ "$PROFILE" = release ] && echo --release || echo "")
TARGETS=(aarch64-apple-ios aarch64-apple-ios-sim x86_64-apple-ios)
rustup target add "${TARGETS[@]}" >/dev/null
cd "$CORE"
for t in "${TARGETS[@]}"; do IPHONEOS_DEPLOYMENT_TARGET=17.0 cargo build -p comicly-core $FLAG $FEATURES --target "$t"; done
GEN="$CORE/target/uniffi-swift"
rm -rf "$GEN" && mkdir -p "$GEN"
cargo run -q -p uniffi-bindgen -- generate --library "target/aarch64-apple-ios/$PROFILE/libcomicly_core.a" --language swift --out-dir "$GEN"
mkdir -p "$GEN/headers"
cp "$GEN"/*FFI.h "$GEN/headers/"
cat "$GEN"/*FFI.modulemap > "$GEN/headers/module.modulemap"
SIM="$CORE/target/ios-sim-universal/$PROFILE"
mkdir -p "$SIM"
lipo -create "target/aarch64-apple-ios-sim/$PROFILE/libcomicly_core.a" "target/x86_64-apple-ios/$PROFILE/libcomicly_core.a" -output "$SIM/libcomicly_core.a"
rm -rf "$OUT/ComiclyCoreFFI.xcframework"
mkdir -p "$OUT/Sources/ComiclyCore"
xcodebuild -create-xcframework \
  -library "target/aarch64-apple-ios/$PROFILE/libcomicly_core.a" -headers "$GEN/headers" \
  -library "$SIM/libcomicly_core.a" -headers "$GEN/headers" \
  -output "$OUT/ComiclyCoreFFI.xcframework"
cp "$GEN"/*.swift "$OUT/Sources/ComiclyCore/"
echo "Done: $OUT"
