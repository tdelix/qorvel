#!/usr/bin/env bash
# ./gradlew, for a script written for a builder on another machine: what `--back <path>` asks to bring back is already here.
set -eu
args=()
while [ $# -gt 0 ]; do
  if [ "$1" = --back ]; then shift 2; else args+=("$1"); shift; fi
done
exec ./gradlew "${args[@]}"
