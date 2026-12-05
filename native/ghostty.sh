#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# Official release archives for vt-1.0.2 (573c4a21e02311ae87844af26b6a7a179f82858e).
set -eu
build=$1
prefix=$2
zig=${ZIG:-zig}
[ "$("$zig" version)" = 0.17.1 ] || { echo "libghostty-vt requires Zig 0.17.1" >&2; exit 2; }
version=1.0.2
base="https://release.files.ghostty.org/libghostty-vt/$version"
downloads=${GHOSTTY_DOWNLOADS:-"$build/downloads"}
mkdir -p "$downloads"
fetch() {
    file="$downloads/$1"
    if [ ! -f "$file" ]; then
        curl --fail --location --retry 3 "$base/$1" -o "$file.tmp"
        mv "$file.tmp" "$file"
    fi
    if command -v sha256sum >/dev/null 2>&1; then
        printf '%s  %s\n' "$2" "$file" | sha256sum -c -
    else
        printf '%s  %s\n' "$2" "$file" | shasum -a 256 -c -
    fi
}
source=libghostty-vt-$version.tar.gz
deps=libghostty-vt-$version-deps.tar.gz
fetch "$source" 1dcafa8a3357f3a6bbf4f2696e61de611400c5469518716793dfffd35f008b3e
fetch "$deps" c56156dbea82fdf71f13bf0d704cdf4393b6a04208d7f9691e0d7f60c7f9ca4d
mkdir -p "$build/ghostty-source" "$build/ghostty-deps" "$build/zig-cache"
tar -xzf "$downloads/$source" --strip-components=1 -C "$build/ghostty-source"
tar -xzf "$downloads/$deps" --strip-components=1 -C "$build/ghostty-deps"
cd "$build/ghostty-source"
ZIG_GLOBAL_CACHE_DIR="$build/zig-cache" "$zig" build --system "$build/ghostty-deps" \
    -Demit-lib-vt -Dtarget=aarch64-linux-android -Dcpu=baseline -Doptimize=ReleaseFast \
    --prefix "$prefix"
