# Sourced by the Android builds, after ANDROID_NDK_HOME is set: run cargo ndk through `env "${NDK_BINDGEN[@]}"`.
# The JavaScript engine's bindings are generated with libclang, which has to know the Android version: recent NDKs refuse
# "aarch64-linux-android" without one, and cargo-ndk 4.1.2 doesn't say it (its next release does; then this can go).
# bindgen looks for the name with dashes first, which only `env` can set.
NDK_API=26
NDK_SYSROOT="$(echo "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/sysroot)"
NDK_BINDGEN=()
for t in aarch64-linux-android:aarch64-linux-android armv7-linux-androideabi:armv7a-linux-androideabi x86_64-linux-android:x86_64-linux-android; do
  NDK_BINDGEN+=("BINDGEN_EXTRA_CLANG_ARGS_${t%%:*}=--target=${t##*:}$NDK_API --sysroot=$NDK_SYSROOT")
done
