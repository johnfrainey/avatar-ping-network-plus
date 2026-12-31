#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "${BASH_SOURCE[0]}")/.."
helper=scripts/prepare-release-keystore.sh
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT

# Disposable test key only. Never use it to sign a production APK.
export STORE_PASSWORD=test-store-pass KEY_PASSWORD=test-key-pass KEY_ALIAS=upload
keytool -genkeypair -storetype JKS -keystore "$tmp/test.jks" \
  -alias upload -keyalg RSA -keysize 2048 -validity 1 -dname CN=Test \
  -storepass:env STORE_PASSWORD -keypass:env KEY_PASSWORD >/dev/null 2>&1

fixture="$tmp/test.jks"
raw=$(base64 -w0 "$fixture")
expect_success() {
  rm -f "$tmp/result.jks"
  bash "$helper" "$tmp/result.jks"
  cmp "$fixture" "$tmp/result.jks"
  [[ $(stat -c %a "$tmp/result.jks") == 600 ]]
}
expect_failure() {
  rm -f "$tmp/result.jks"
  if bash "$helper" "$tmp/result.jks" >"$tmp/error.log" 2>&1; then
    echo "Unexpected signing preflight success" >&2
    exit 1
  fi
  [[ ! -e "$tmp/result.jks" ]]
  [[ -z $(find "$tmp" -maxdepth 1 -name 'result.jks.*' -print -quit) ]]
  grep -Fq 'Release signing:' "$tmp/error.log"
}

export KEYSTORE_BASE64="$raw"
expect_success
export KEYSTORE_BASE64="$(base64 "$tmp/test.jks" | sed 's/$/\r/')"
expect_success
export KEYSTORE_BASE64=" $raw"$'\t\n'
expect_success
export KEY_ALIAS=''
expect_success
export KEY_ALIAS=upload
export KEYSTORE_BASE64=''
expect_failure
export KEYSTORE_BASE64='!'
expect_failure
export KEYSTORE_BASE64="$raw!"
expect_failure
export KEYSTORE_BASE64=$' \r\n\t'
expect_failure
export KEYSTORE_BASE64="$(printf 'not a keystore' | base64 -w0)"
expect_failure
export KEYSTORE_BASE64="$raw"
export KEY_ALIAS=missing
expect_failure
export KEY_ALIAS=upload STORE_PASSWORD=incorrect
expect_failure
export STORE_PASSWORD=test-store-pass KEY_PASSWORD=incorrect
expect_failure
export KEY_PASSWORD=''
expect_failure
export KEY_PASSWORD=test-key-pass STORE_PASSWORD=''
expect_failure

# keytool -certreq silently ignores a wrong PKCS12 key password. Check the
# real Java KeyStore.getKey path with both correct and incorrect passwords.
export STORE_PASSWORD=test-p12-pass KEY_PASSWORD=test-p12-pass
fixture="$tmp/test.p12"
keytool -genkeypair -storetype PKCS12 -keystore "$fixture" \
  -alias upload -keyalg RSA -keysize 2048 -validity 1 -dname CN=Test \
  -storepass:env STORE_PASSWORD -keypass:env KEY_PASSWORD >/dev/null 2>&1
export KEYSTORE_BASE64="$(base64 -w0 "$fixture")"
expect_success
export KEY_PASSWORD=incorrect
expect_failure

echo "All release keystore tests passed (16 cases)."
