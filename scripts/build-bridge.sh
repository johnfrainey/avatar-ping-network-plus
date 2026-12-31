#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME}"
export PATH="$(go env GOPATH)/bin:$PATH"
MOBILE=v0.0.0-20261210021432-8278c22f72ca
go install "golang.org/x/mobile/cmd/gomobile@$MOBILE"
go install "golang.org/x/mobile/cmd/gobind@$MOBILE"
gomobile init
mkdir -p "$ROOT/app/libs"
cd "$ROOT/native/bridge"
go test -ldflags=-checklinkname=0 -tags 'with_quic,with_utls,with_gvisor,badlinkname,tfogo_checklinkname0,http2legacy' ./...
gomobile bind -v -target=android/arm64,android/arm,android/amd64 -androidapi=24 \
  -tags=with_quic,with_utls,with_gvisor,badlinkname,tfogo_checklinkname0,http2legacy -trimpath -ldflags='-s -w -buildid= -checklinkname=0' \
  -o "$ROOT/app/libs/nativebridge.aar" .
