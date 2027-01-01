#!/usr/bin/env bash
# Builds the core for Android ABIs with cargo-ndk and generates Kotlin bindings.
# Needs ANDROID_NDK_HOME (or ANDROID_NDK_ROOT), `cargo install cargo-ndk` and libclang.
# Runs on Linux, macOS and Windows (Git Bash, with ANDROID_NDK_HOME written as C:/…).
# Output: android/core/src/main/jniLibs/<abi>/libcomicly_core.so and android/core/src/main/kotlin/uniffi/...
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CORE="$ROOT/core"
MOD="$ROOT/android/core/src/main"
PROFILE="${PROFILE:-release}"
FLAG=$([ "$PROFILE" = release ] && echo --release || echo "")
ABIS="${ABIS:-arm64-v8a armeabi-v7a x86_64}"
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android >/dev/null
cd "$CORE"
args=(); for a in $ABIS; do args+=(-t "$a"); done
ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_NDK_ROOT}"
export ANDROID_NDK_HOME
. "$CORE/scripts/ndk-bindgen.sh"
env "${NDK_BINDGEN[@]}" cargo ndk "${args[@]}" --platform "$NDK_API" -o "$MOD/jniLibs" build -p comicly-core $FLAG
cargo build -p comicly-core $FLAG   # host build, used only to read the interface metadata
case "$(uname)" in Darwin) LIB="target/$PROFILE/libcomicly_core.dylib" ;; MINGW*|MSYS*) LIB="target/$PROFILE/comicly_core.dll" ;; *) LIB="target/$PROFILE/libcomicly_core.so" ;; esac
cargo run -q -p uniffi-bindgen -- generate --library "$LIB" --language kotlin --out-dir "$MOD/kotlin"
echo "Done: $MOD"
