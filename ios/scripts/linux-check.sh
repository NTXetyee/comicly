#!/usr/bin/env bash
# Compiles the app's logic (every file that imports none of Apple's UI, graphics or system frameworks)
# against the real core and runs the unit tests, on Linux, in the official Swift image. Then checks the
# syntax of all other files. Screens, Core ML and Metal still need the macOS job in ios.yml.
#
#   ios/scripts/linux-check.sh              everything
#   ios/scripts/linux-check.sh build        compile only
#   ios/scripts/linux-check.sh test NAME    only the tests whose name matches
#
# Needs a Rust toolchain, and docker or Swift itself (in the PATH). Rebuilds the core only when core/ changed.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
IMAGE="${SWIFT_IMAGE:-swift:6.3.1-noble}"
WORK="${COMICLY_LINUX_WORK:-$ROOT/ios/build/linux}"
APPLE='^(@preconcurrency )?import (SwiftUI|UIKit|WebKit|AuthenticationServices|BackgroundTasks|UserNotifications|UniformTypeIdentifiers|ImageIO|CoreGraphics|CoreImage|CoreML|Metal|MetalKit|Accelerate|Security|Network|Photos|PhotosUI|CryptoKit|os|OSLog|QuartzCore|XCTest|ActivityKit)\b'
mode="${1:-all}"
TARGET="${CARGO_TARGET_DIR:-$ROOT/core/target}"
IOS=/ios; command -v swift > /dev/null && IOS="$ROOT/ios"

mkdir -p "$WORK/Sources/ComiclyCoreFFI" "$WORK/Sources/ComiclyCore" "$WORK/Sources/Comicly" "$WORK/Tests/ComiclyTests"
stamp="$(cd "$ROOT/core" && find . -path ./target -prune -o -type f \( -name '*.rs' -o -name '*.toml' -o -name Cargo.lock \) -print0 | sort -z | xargs -0 sha256sum | sha256sum)"
if [ "$(cat "$WORK/core.stamp" 2>/dev/null)" != "$stamp" ]; then
  (cd "$ROOT/core" && cargo build -q -p comicly-core --release)
  gen="$(mktemp -d)"
  (cd "$ROOT/core" && cargo run -q -p uniffi-bindgen -- generate --library "$TARGET/release/libcomicly_core.so" --language swift --out-dir "$gen" 2>/dev/null)
  cp "$gen/ComiclyCore.swift" "$WORK/Sources/ComiclyCore/"
  cp "$gen/ComiclyCoreFFI.h" "$WORK/Sources/ComiclyCoreFFI/"
  printf 'module ComiclyCoreFFI {\n    header "ComiclyCoreFFI.h"\n    link "comicly_core"\n    export *\n}\n' > "$WORK/Sources/ComiclyCoreFFI/module.modulemap"
  mkdir -p "$WORK/lib" && cp "$TARGET/release/libcomicly_core.so" "$WORK/lib/"
  rm -rf "$gen"
  echo "$stamp" > "$WORK/core.stamp"
fi

cp "$ROOT/ios/scripts/linux/Package.swift" "$WORK/"
# Copies keep their dates, so only what changed is compiled again.
sync() { # sync <from> <to>: files without Apple frameworks, flat
  local to="$2" keep="$WORK/keep.txt" f name
  : > "$keep"
  while IFS= read -r f; do
    name="$(basename "$f")"
    # The bindings are in the same package here, where @retroactive isn't allowed.
    sed 's/: @retroactive /: /' "$f" > "$WORK/one.swift"
    cmp -s "$WORK/one.swift" "$to/$name" || cp "$WORK/one.swift" "$to/$name"
    echo "$name" >> "$keep"
  done < <(grep -rLE "$APPLE" "$1" --include='*.swift')
  if [ -n "${3:-}" ]; then cmp -s "$3" "$to/$(basename "$3")" || cp "$3" "$to/"; basename "$3" >> "$keep"; fi
  find "$to" -name '*.swift' -printf '%f\n' | grep -vxFf "$keep" | while read -r name; do rm "$to/$name"; done || true
}
sync "$ROOT/ios/Comicly" "$WORK/Sources/Comicly" "$ROOT/ios/scripts/linux/Shims.swift"
sync "$ROOT/ios/ComiclyTests" "$WORK/Tests/ComiclyTests"

run() {
  if [ "$IOS" != /ios ]; then (cd "$WORK" && LD_LIBRARY_PATH="$WORK/lib" "$@"); return; fi
  docker run --rm -v "$WORK:/work" -v "$ROOT/ios:/ios:ro" -w /work -e LD_LIBRARY_PATH=/work/lib "$IMAGE" "$@"
}
flags=(-Xlinker "-L$([ "$IOS" = /ios ] && echo /work || echo "$WORK")/lib")
if [ "$mode" != test ]; then
  (cd "$ROOT/ios" && grep -rlE "$APPLE" Comicly ComiclyTests ComiclyUITests --include='*.swift' | sed "s|^|$IOS/|") > "$WORK/apple.txt"
  run bash -c 'xargs -a apple.txt swiftc -frontend -parse' && echo "syntax ok: $(wc -l < "$WORK/apple.txt") files with Apple frameworks"
fi
case "$mode" in
  build) run swift build "${flags[@]}" ;;
  test) run swift test "${flags[@]}" ${2:+--filter "$2"} ;;
  *) run swift test "${flags[@]}" ;;
esac
