#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

fail() {
    printf 'error: %s\n' "$*" >&2
    exit 1
}

for tool in cargo rustup cargo-ndk uniffi-bindgen; do
    command -v "$tool" >/dev/null 2>&1 || fail "required tool not found: $tool"
done

find_ndk() {
    if [[ -n "${ANDROID_NDK_HOME:-}" ]]; then
        printf '%s\n' "$ANDROID_NDK_HOME"
        return
    fi
    if [[ -n "${ANDROID_NDK_ROOT:-}" ]]; then
        printf '%s\n' "$ANDROID_NDK_ROOT"
        return
    fi
    local sdk_root="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    [[ -n "$sdk_root" && -d "$sdk_root/ndk" ]] || return 1
    local candidate
    candidate="$(for directory in "$sdk_root"/ndk/*; do
        [[ -d "$directory" ]] || continue
        printf '%s\n' "${directory##*/}"
    done | sort -V | tail -n 1)"
    [[ -n "$candidate" ]] || return 1
    printf '%s/%s\n' "$sdk_root/ndk" "$candidate"
}

NDK_PATH="$(find_ndk)" || fail "set ANDROID_NDK_HOME to an Android NDK r28 or newer"
[[ -f "$NDK_PATH/source.properties" ]] || fail "NDK source.properties not found"
NDK_REVISION="$(sed -n 's/^Pkg.Revision[[:space:]]*=[[:space:]]*//p' "$NDK_PATH/source.properties" \
    | tr -d '\r' \
    | head -n 1)"
NDK_MAJOR="${NDK_REVISION%%.*}"
[[ "$NDK_MAJOR" =~ ^[0-9]+$ ]] || fail "could not read the NDK revision"
(( NDK_MAJOR >= 28 )) || fail "Android NDK r28 or newer is required"
export ANDROID_NDK_HOME="$NDK_PATH"
export ANDROID_NDK_ROOT="$NDK_PATH"

BINDGEN_VERSION="$(uniffi-bindgen --version)"
[[ "$BINDGEN_VERSION" == *"0.32.2"* ]] || fail "uniffi-bindgen 0.32.2 is required"

rustup target add aarch64-linux-android armv7-linux-androideabi

PROFILE="android-release"
HOST_LIBRARY="$ROOT/target/$PROFILE/libapu_ffi.so"
case "$(uname -s)" in
    Darwin) HOST_LIBRARY="$ROOT/target/$PROFILE/libapu_ffi.dylib" ;;
    MINGW*|MSYS*|CYGWIN*) HOST_LIBRARY="$ROOT/target/$PROFILE/apu_ffi.dll" ;;
esac

# bindgen reads UniFFI metadata from host library symbols; strip removes them on Linux/macOS.
CARGO_PROFILE_ANDROID_RELEASE_STRIP=false cargo build --locked --profile "$PROFILE" -p apu-ffi
[[ -f "$HOST_LIBRARY" ]] || fail "host cdylib was not produced"

KOTLIN_SOURCE_ROOT="${APU_KOTLIN_SOURCE_ROOT:-$ROOT/android/app/src/main/java}"
KOTLIN_STAGING="$ROOT/target/uniffi-kotlin"
rm -rf "$KOTLIN_STAGING"
uniffi-bindgen generate \
    --config "$ROOT/crates/apu-ffi/uniffi.toml" \
    --library "$HOST_LIBRARY" \
    --language kotlin \
    --out-dir "$KOTLIN_STAGING"

GENERATED_PACKAGE="$KOTLIN_STAGING/com/bdhackers/aputui/engine"
[[ -d "$GENERATED_PACKAGE" ]] || fail "generated Kotlin package was not found"
PACKAGE_DESTINATION="$KOTLIN_SOURCE_ROOT/com/bdhackers/aputui/engine"
rm -rf "$PACKAGE_DESTINATION"
mkdir -p "$(dirname "$PACKAGE_DESTINATION")"
cp -R "$GENERATED_PACKAGE" "$PACKAGE_DESTINATION"

JNI_LIBS="$ROOT/android/app/src/main/jniLibs"
mkdir -p "$JNI_LIBS"
cargo ndk \
    -t arm64-v8a \
    -t armeabi-v7a \
    -o "$JNI_LIBS" \
    build \
    --locked \
    --profile "$PROFILE" \
    -p apu-ffi

for abi in arm64-v8a armeabi-v7a; do
    [[ -f "$JNI_LIBS/$abi/libapu_ffi.so" ]] || fail "missing Android library for $abi"
done

printf 'Android UniFFI build complete.\n'
