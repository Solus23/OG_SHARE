#!/usr/bin/env bash
# Runs Gradle and writes gradle.log. Retries only when a repository refused or dropped a download, never for build or test errors.
set -o pipefail
for attempt in 1 2 3 4; do
  ./gradlew "$@" 2>&1 | tee gradle.log && exit 0
  grep -qE "Received status code (429|5[0-9][0-9])|Could not (GET|HEAD) .*(timed out|reset)|Read timed out" gradle.log || exit 1
  [ "$attempt" = 4 ] && exit 1
  echo "A dependency download failed; trying again in $((attempt * 45)) s"
  sleep $((attempt * 45))
done
