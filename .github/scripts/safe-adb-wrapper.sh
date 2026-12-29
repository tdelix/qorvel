#!/usr/bin/env bash
# `adb` as the Android Gradle plugin runs it (see safe-adb.sh). It forwards everything to the real adb, except an `install` of one APK,
# which it makes sure ends: on API 24 the default install, `adb install -t --user 0 <apk>`, sometimes never receives the bytes of the APK
# (no file anywhere on the emulator, adb and the emulator otherwise answering), and neither adb nor the plugin has a limit.
#
# The APK is installed by the way in SAFE_ADB_FIRST ("push", the default: adb push to /data/local/tmp, then pm install on it; or
# "default"), bounded by SAFE_ADB_LIMIT seconds per step. Only a step that exceeds its limit is tried again by the other way, said on
# the error output and in SAFE_ADB_LOG; a refusal of the package manager (a real answer) is handed on as it is, never tried again.
set -u
# Next to this file, safe-adb.sh leaves the real adb and the logs: the plugin may start us in a process that lost the environment.
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
REAL=${SAFE_ADB_REAL:-$(cat "$HERE/real-adb" 2> /dev/null)}
[ -x "$REAL" ] || { echo "safe-adb: no real adb to forward to" >&2; exit 127; }
LIMIT=${SAFE_ADB_LIMIT:-60}
FIRST=${SAFE_ADB_FIRST:-push}
LOG=${SAFE_ADB_LOG:-$HERE/installs.log}
# Every call, to tell afterwards whether the plugin ran this adb at all.
echo "$(date +%H:%M:%S) $(printf '%.150s' "$*")" >> "$HERE/calls.log" 2> /dev/null

args=("$@")
serial=()
at=0
if [ "${args[0]:-}" = -s ] && [ "${#args[@]}" -ge 3 ]; then serial=(-s "${args[1]}"); at=2; fi
if [ "${args[$at]:-}" != install ] || [ "${#args[@]}" -lt $((at + 2)) ]; then exec "$REAL" "$@"; fi
apk=${args[-1]}
opts=("${args[@]:$((at + 1)):$((${#args[@]} - at - 2))}")
# Only the options of both commands: anything else (--no-streaming, --abi, ...) goes the way it asked for.
skip=0
for o in "${opts[@]}"; do
  if [ "$skip" = 1 ]; then skip=0; [[ $o =~ ^[0-9]+$ ]] || exec "$REAL" "$@"; continue; fi
  case "$o" in
    -t | -r | -d | -g) ;;
    --user) skip=1 ;;
    *) exec "$REAL" "$@" ;;
  esac
done

note() { echo "safe-adb: $*" >&2; echo "$(date +%H:%M:%S) $*" >> "$LOG"; }
remote=/data/local/tmp/safe-adb-$$.apk

# Each prints what the install said and returns 0 only for a success, 124 for a step over its limit.
by_push() {
  timeout "$LIMIT" "$REAL" "${serial[@]}" push "$apk" "$remote" < /dev/null > /dev/null 2>&1
  local code=$?
  if [ "$code" != 0 ]; then
    [ "$code" = 124 ] || echo "Failure [push failed: exit $code]"
    return "$code"
  fi
  local said
  said=$(timeout "$LIMIT" "$REAL" "${serial[@]}" shell pm install "${opts[@]}" "$remote" < /dev/null 2>&1)
  code=$?
  timeout 20 "$REAL" "${serial[@]}" shell rm -f "$remote" < /dev/null > /dev/null 2>&1
  echo "$said"
  [ "$code" = 124 ] && return 124
  [[ $said == *Success* ]] && return 0
  return 1
}
by_default() {
  local said code
  said=$(timeout "$LIMIT" "$REAL" "${serial[@]}" install "${opts[@]}" "$apk" < /dev/null 2>&1)
  code=$?
  echo "$said"
  [ "$code" = 124 ] && return 124
  [[ $said == *Success* ]] && return 0
  return 1
}

if [ "$FIRST" = default ]; then order=(by_default by_push); else order=(by_push by_default); fi
started=$SECONDS
out=$("${order[0]}")
code=$?
if [ "$code" = 124 ]; then
  note "install of $(basename "$apk") by ${order[0]#by_} did not end within $LIMIT s: tried again by ${order[1]#by_}"
  out=$("${order[1]}")
  code=$?
  if [ "$code" = 124 ]; then
    note "install of $(basename "$apk") by ${order[1]#by_} did not end within $LIMIT s either: given up"
  fi
  [ "$code" = 0 ] && note "install of $(basename "$apk") done by ${order[1]#by_} in $((SECONDS - started)) s, the first way having hung"
else
  [ "$code" = 0 ] && echo "$(date +%H:%M:%S) install of $(basename "$apk") by ${order[0]#by_} in $((SECONDS - started)) s" >> "$LOG"
fi
echo "$out"
exit "$code"
