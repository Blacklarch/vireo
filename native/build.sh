#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
set -eu
native=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
out=$1
jni=$2/arm64-v8a
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to Android NDK 29.0.14206865}"
case $(uname -s) in
    Darwin) host=darwin-x86_64 ;;
    Linux) host=linux-x86_64 ;;
    *) echo "Unsupported Android NDK host" >&2; exit 2 ;;
esac
clang="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$host/bin/aarch64-linux-android31-clang"
mkdir -p "$out" "$jni"
prefix=${GHOSTTY_PREFIX:-"$out/ghostty"}
if [ -z "${GHOSTTY_PREFIX:-}" ]; then
    sh "$native/ghostty.sh" "$out" "$prefix"
fi
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$clang"
cargo build --locked --release --target aarch64-linux-android \
    --target-dir "$out/rust" --manifest-path "$native/Cargo.toml"
"$clang" -std=c17 -Wall -Wextra -Werror -Wno-sign-compare -O2 -fPIC -fvisibility=hidden \
    -DGHOSTTY_STATIC -I"$prefix/include" -shared -Wl,--no-undefined -Wl,--exclude-libs,ALL \
    -Wl,-z,max-page-size=16384 -o "$jni/libvireo.so" \
    "$native/jni.c" "$native/vt.c" "$out/rust/aarch64-linux-android/release/libvireo_core.a" \
    "$prefix/lib/libghostty-vt.a" -ldl -lm -llog
