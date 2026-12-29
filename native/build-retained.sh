#!/usr/bin/env bash
# Build in a fresh directory. Never modify the source baseline or the packaged libraries.
set -euo pipefail
if [[ $# != 2 || ( $1 != host && $1 != android ) ]]; then
  echo 'usage: native/build-retained.sh host|android NEW_WORK_DIR' >&2
  exit 2
fi
mode=$1
project=$(cd "$(dirname "$0")/.." && pwd)
blood --version | grep -F 'blood 0.0.25 '
mkdir "$2"
cd "$2"
cp -R "$project/native/engine" render
cp -R "$project/native/reader_session" render/pkg/
mkdir "$mode"
dest="$PWD/$mode"
cd render
export BLOOD_JOBS="${BLOOD_JOBS:-4}"
blood pkg fetch
flags=(--emit cdylib --opt 1 --lto off --emit-header session.h)
if [[ $mode == host ]]; then
  : "${JNI_INCLUDE:?absolute directory containing jni.h}"
  blood build reader_session "${flags[@]}" -o libsession.so
  cp libsession.so "$dest/libbloodsession.so"
  "${CC:-gcc}" -O2 -Wall -Wextra -Werror -fPIC -shared -I. -I"$JNI_INCLUDE" -I"${JNI_PLATFORM:-$JNI_INCLUDE}" \
    "$project/native/session_bridge.c" -L"$dest" -lbloodsession -Wl,-z,defs,-rpath,'$ORIGIN' -o "$dest/libbloodreader_jni.so"
else
  : "${ANDROID_CLANG:?absolute path to aarch64-linux-android28-clang or equivalent wrapper}"
  BLOOD_CC="$ANDROID_CLANG" blood build reader_session "${flags[@]}" --target android-arm64 -o libbloodsession.so
  cp libbloodsession.so "$dest/"
  "$ANDROID_CLANG" -O2 -Wall -Wextra -Werror -Wno-fuse-ld-path -fPIC -shared -Wl,-z,max-page-size=16384 \
    -Wl,-z,defs -Wl,-soname,libbloodreader_jni.so -I. "$project/native/session_bridge.c" \
    -L. -lbloodsession -o "$dest/libbloodreader_jni.so"
  for so in "$dest"/*.so; do
    readelf -h "$so" | grep -F AArch64
    readelf -lW "$so" | awk '$1=="LOAD"{n++; if($NF!="0x4000") bad++} END{exit(n==0 || bad>0)}'
    readelf -dW "$so" | grep -E 'SONAME|NEEDED'
  done
fi
cp session.h "$dest/"
cd "$dest"
sha256sum libbloodreader_jni.so libbloodsession.so | tee SHA256SUMS
