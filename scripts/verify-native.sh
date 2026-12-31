#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
test -s "$ROOT/app/libs/nativebridge.aar"
for abi in arm64-v8a armeabi-v7a x86_64; do
  unzip -l "$ROOT/app/libs/nativebridge.aar" | grep -q "jni/$abi/libgojni.so"
  test -s "$ROOT/app/src/main/jniLibs/$abi/libhev-socks5-tunnel.so"
done
