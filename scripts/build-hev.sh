#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME}"
BUILD="$(mktemp -d)"
trap 'rm -rf "$BUILD"' EXIT
git clone --depth 1 --branch 2.7.5 --recursive https://github.com/heiher/hev-socks5-tunnel.git "$BUILD/hev"
cat > "$BUILD/Android.mk" <<'END'
include $(call all-subdir-makefiles)
END
cat > "$BUILD/Application.mk" <<'END'
APP_ABI := arm64-v8a armeabi-v7a x86_64
APP_PLATFORM := android-24
APP_OPTIM := release
APP_CFLAGS := -DPKGNAME=hev/htproxy -DCLSNAME=TProxyService
APP_LDFLAGS := -Wl,-z,max-page-size=16384
END
"$ANDROID_NDK_HOME/ndk-build" NDK_PROJECT_PATH="$BUILD" APP_BUILD_SCRIPT="$BUILD/Android.mk" \
  NDK_APPLICATION_MK="$BUILD/Application.mk" NDK_LIBS_OUT="$ROOT/app/src/main/jniLibs" -j4
