#!/usr/bin/env bash
# Decode and validate the existing release key without logging credentials.
set -euo pipefail
set +x
umask 077

fail() {
  printf 'Release signing: %s\n' "$1" >&2
  exit 1
}

[[ $# == 1 ]] || fail "usage: prepare-release-keystore.sh OUTPUT_PATH"
out=$1
[[ -n ${KEYSTORE_BASE64:-} ]] || fail "ANDROID_KEYSTORE_BASE64 is missing"
[[ -n ${STORE_PASSWORD:-} ]] || fail "ANDROID_KEYSTORE_PASSWORD is missing"
[[ -n ${KEY_PASSWORD:-} ]] || fail "ANDROID_KEY_PASSWORD is missing"
export KEY_ALIAS="${KEY_ALIAS:-upload}"
export STORE_PASSWORD KEY_PASSWORD
script_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

tmp=$(mktemp "${out}.XXXXXX")
trap 'rm -f -- "$tmp"' EXIT
# Permit wrapped Base64 and CRLF copied from Windows, never ignore other characters.
if ! printf '%s' "$KEYSTORE_BASE64" | LC_ALL=C tr -d ' \t\r\n' | base64 --decode > "$tmp" 2>/dev/null; then
  fail "ANDROID_KEYSTORE_BASE64 is invalid; encode the original keystore file again"
fi
[[ -s "$tmp" ]] || fail "ANDROID_KEYSTORE_BASE64 decoded to an empty file"

# Read the actual private key, rather than only checking the public certificate.
# Suppress Java exception details to avoid logging credentials or alias.
if ! java "$script_dir/CheckSigningKey.java" "$tmp" >/dev/null 2>&1; then
  fail "Cannot access the signing key; verify the original keystore, store password, key password and alias"
fi

chmod 600 "$tmp"
mv -f -- "$tmp" "$out"
printf 'Release signing credentials validated.\n'
