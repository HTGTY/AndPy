#!/usr/bin/env bash
# Build the tiny Python launcher used by AndPy.
#
# Requirements:
#   ANDROID_NDK_HOME pointing at NDK r27 (or compatible, with API 26 platform libs)
#   $1 = Python-for-Android prefix directory (contains include/python3.14 and lib/libpython3.14.so)
#   $2 = output path (default: ../../app/src/main/jniLibs/arm64-v8a/libandpy_python.so)
#
# The output is an ELF executable named lib*.so so that Android packages it into
# the APK's native library directory, where an app is allowed to exec it.
set -euo pipefail

NDK="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
PY_PREFIX="${1:?usage: build_launcher.sh <python-prefix> [output]}"
OUT="${2:-$(cd "$(dirname "$0")" && pwd)/../../app/src/main/jniLibs/arm64-v8a/libandpy_python.so}"
HERE="$(cd "$(dirname "$0")" && pwd)"

"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" \
    --target=aarch64-linux-android26 \
    --sysroot="$NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot" \
    -fuse-ld=lld -rtlib=compiler-rt -O2 \
    -I"$PY_PREFIX/include/python3.14" \
    "$HERE/andpy_python.c" \
    -L"$PY_PREFIX/lib" -lpython3.14 \
    -o "$OUT"

echo "built $OUT"
