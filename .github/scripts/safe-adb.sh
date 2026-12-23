#!/usr/bin/env bash
# To be sourced: use_safe_adb makes the Android Gradle plugin run safe-adb-wrapper.sh as its adb, for every module (app-tv,
# :benchmark) and whoever runs the script (GitHub, the SER5). The plugin takes adb from <sdk>/platform-tools/adb of ANDROID_HOME: a
# directory of links to the real SDK is made, whose adb is the wrapper, and ANDROID_HOME points to it. Nothing else changes: the
# `adb` of PATH, which the scripts use, is the real one.
# A sdk.dir in local.properties would come before ANDROID_HOME: safe_adb_report says when no install went through the wrapper.
use_safe_adb() {
  local sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}} entry name here dir
  here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
  if [ ! -x "$sdk/platform-tools/adb" ]; then
    echo "::warning::safe adb: no SDK in ANDROID_HOME, the installs go the usual way"
    return 0
  fi
  # Outside the build directories, which a CI copy keeps: this is a tree of links.
  dir=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/safe-sdk.XXXXXX")
  mkdir -p "$dir/platform-tools"
  for entry in "$sdk"/*; do
    name=$(basename "$entry")
    [ "$name" = platform-tools ] || ln -s "$entry" "$dir/$name"
  done
  for entry in "$sdk"/platform-tools/*; do
    name=$(basename "$entry")
    [ "$name" = adb ] || ln -s "$entry" "$dir/platform-tools/$name"
  done
  install -m 0755 "$here/safe-adb-wrapper.sh" "$dir/platform-tools/adb"
  export SAFE_ADB_REAL="$sdk/platform-tools/adb" SAFE_ADB_LOG="$dir/installs.log"
  : > "$SAFE_ADB_LOG"
  export ANDROID_HOME="$dir" ANDROID_SDK_ROOT="$dir"
  echo "safe adb: installs of the plugin go through $dir/platform-tools/adb (real: $SAFE_ADB_REAL)"
}

# What the wrapper did, for the end of a run: every install, and a warning for a way tried again or for no install seen at all.
safe_adb_report() {
  [ -n "${SAFE_ADB_LOG:-}" ] || return 0
  if [ ! -s "$SAFE_ADB_LOG" ]; then
    echo "::warning::safe adb: no install went through the wrapper (sdk.dir in local.properties?): the installs were not bounded"
    return 0
  fi
  echo "--- installs of this run"
  cat "$SAFE_ADB_LOG"
  if grep -q "tried again\|given up" "$SAFE_ADB_LOG"; then
    echo "::warning::An install of the APK hung and was tried again by the other way in this run (see the lines above)."
  fi
}
