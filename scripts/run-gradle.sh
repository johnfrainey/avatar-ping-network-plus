#!/usr/bin/env bash
set -euo pipefail
log="${RUNNER_TEMP:-/tmp}/avatar-gradle.log"
for attempt in 1 2 3; do
  if bash gradlew "$@" --stacktrace 2>&1 | tee "$log"; then exit 0; fi
  if [ "$attempt" = 3 ] || ! grep -Eq '429|Too Many Requests' "$log"; then exit 1; fi
  sleep "$((attempt * 30))"
done
