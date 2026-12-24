#!/usr/bin/env bash
# Two devices of one household on two emulators, and the real storage server between them, from the repository root:
#
#   ./gradlew :app-tv:assembleGithubDebug :app-tv:assembleGithubDebugAndroidTest :server:serverJars
#   .github/scripts/run-two-emulators.sh <serial of one emulator> <serial of the other>
#
# Both are up already, and are not touched but for the two APKs. TwoDevicesInstrumentedTest starts on both at once, one as the first device and one
# as the second; they find each other through meeting.py. The storage and the meeting listen on free ports of this machine, which each emulator
# reaches as its own 127.0.0.1 (adb reverse): the app takes no storage in clear at any other address. Whatever this started ends with it.
#
# What comes of it is in app-tv/build/outputs/two-emulators:
#   outcome       passed, failed, or not-run (an emulator that does not answer or take the APKs, a server that does not start, a test that was
#                 skipped or never said its end: nothing is known of the code)
#   count         how many tests passed on each device
#   measures.log  what the tests measured, both devices together
#   first.txt, second.txt, *-logcat.txt, storage.log
# Exit 0: passed; 1: anything else.
set -u

[ $# = 2 ] && [ "$1" != "$2" ] || { sed -n '2,/^set -u/p' "$0" | sed '$d; s/^# \{0,1\}//' >&2; exit 2; }
serials=("$1" "$2")
roles=(first second)
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

INSTALL_LIMIT=${INSTALL_LIMIT:-60} # seconds, for each step of an install
TESTS_LIMIT=${TESTS_LIMIT:-1500}
FREEZE_MISSES=${FREEZE_MISSES:-3}
CLASS=io.github.zimbrel.qorvel.tv.sync.TwoDevicesInstrumentedTest
RUNNER=io.github.zimbrel.qorvel.test/io.github.zimbrel.qorvel.tv.QorvelTestRunner
SERVER_JARS=${SERVER_JARS:-server/build/outputs/server}

out=app-tv/build/outputs/two-emulators
mkdir -p "$out"
rm -f "$out"/*
work=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/two-emulators.XXXXXX")
started=()
storage_port= meeting_port=

on() { # on <0|1> <arguments of adb>: bounded, and never reading our input
  local serial=${serials[$1]}
  shift
  timeout 30 adb -s "$serial" "$@" < /dev/null
}

clean_up() {
  local pid i
  for pid in "${started[@]}"; do kill "$pid" 2> /dev/null; done
  for pid in "${started[@]}"; do wait "$pid" 2> /dev/null; done
  for i in 0 1; do
    [ -z "$storage_port" ] || on "$i" reverse --remove "tcp:$storage_port" > /dev/null 2>&1
    [ -z "$meeting_port" ] || on "$i" reverse --remove "tcp:$meeting_port" > /dev/null 2>&1
  done
  rm -rf "$work"
}
trap clean_up EXIT
trap 'exit 130' INT TERM HUP

finish() {
  sleep 1 # The last lines of logcat are on their way.
  echo "$1" > "$out/outcome"
  grep -ahE " I QorvelBench *: two devices: " "$out"/*-logcat.txt 2> /dev/null | sed 's/.*two devices: //' | tr -d '\r' > "$out/measures.log"
  [ ! -s "$out/measures.log" ] || { echo "--- measures"; cat "$out/measures.log"; }
  echo "Two emulators: $1$([ ! -s "$out/count" ] || echo " ($(cat "$out/count") tests on each device)")"
  [ "$1" = passed ]
  exit
}
not_run() { echo "::error::$*"; finish not-run; }

app=$(find app-tv/build/outputs/apk/github/debug -name '*.apk' 2> /dev/null)
tests=$(find app-tv/build/outputs/apk/androidTest/github/debug -name '*.apk' 2> /dev/null)
for apk in "$app" "$tests"; do
  [ -f "$apk" ] || not_run "one debug APK of the app and one of its tests are expected in app-tv/build/outputs/apk: build them first"
done
compgen -G "$SERVER_JARS/*.jar" > /dev/null || not_run "no storage server in $SERVER_JARS: ./gradlew :server:serverJars"

# --- The storage and the meeting

wait_for() { # wait_for <seconds> <command>: until it succeeds
  local end=$((SECONDS + $1))
  shift
  until "$@" > /dev/null 2>&1; do
    [ "$SECONDS" -lt "$end" ] || return 1
    sleep 0.5
  done
}

python3 -I "$here/meeting.py" "$work/meeting-port" &
started+=($!)
wait_for 20 test -s "$work/meeting-port" || not_run "the meeting did not start"
meeting_port=$(cat "$work/meeting-port")

# Drawn for this run, and of no use after it.
code=$(python3 -I -c 'import secrets; print(secrets.token_hex(12))')
port=$(python3 -I -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')
mkdir "$work/storage"
# The rate is that of a household at rest; two devices that change something every other second for minutes are not one.
QORVEL_MODULES=sync QORVEL_PORT=$port QORVEL_DATA=$work/storage QORVEL_CREATION_CODE=$code QORVEL_RATE_PER_MINUTE=6000 QORVEL_MIN_FREE_MIB=64 \
  java -cp "$SERVER_JARS/*" io.github.zimbrel.qorvel.server.MainKt > "$out/storage.log" 2>&1 &
started+=($!)
wait_for 60 curl -fsS --max-time 5 "http://127.0.0.1:$port/api/v1/health" || { tail -20 "$out/storage.log"; not_run "the storage did not start"; }
storage_port=$port

# --- The emulators

# The install that ends, whatever the first way does (safe-adb-wrapper.sh): it takes its logs one directory up.
mkdir "$work/bin"
install -m 0755 "$here/safe-adb-wrapper.sh" "$work/bin/adb"
SAFE_ADB_REAL=$(command -v adb) || not_run "no adb"
export SAFE_ADB_REAL SAFE_ADB_LIMIT=$INSTALL_LIMIT SAFE_ADB_LOG=$out/installs.log

for i in 0 1; do
  on "$i" shell true || not_run "${serials[$i]} does not answer"
  for apk in "$app" "$tests"; do
    "$work/bin/adb" -s "${serials[$i]}" install -r -t "$apk" || not_run "$(basename "$apk") is not on ${serials[$i]}"
  done
  on "$i" reverse "tcp:$storage_port" "tcp:$storage_port" > /dev/null || not_run "${serials[$i]} does not reach the storage"
  on "$i" reverse "tcp:$meeting_port" "tcp:$meeting_port" > /dev/null || not_run "${serials[$i]} does not reach the meeting"
  on "$i" logcat -c
  adb -s "${serials[$i]}" logcat '*:I' < /dev/null > "$out/${roles[$i]}-logcat.txt" 2> /dev/null &
  started+=($!)
done

# --- The tests, on both at once

running=()
for i in 0 1; do
  timeout "$TESTS_LIMIT" adb -s "${serials[$i]}" shell am instrument -w -r -e class "$CLASS" -e timeout_msec 600000 \
    -e qorvelRole "${roles[$i]}" -e qorvelStoragePort "$storage_port" -e qorvelMeetingPort "$meeting_port" -e qorvelCode "$code" \
    "$RUNNER" < /dev/null > "$out/${roles[$i]}.txt" 2>&1 &
  running+=($!)
  started+=($!)
done

# An emulator that froze would hold the other one for its whole limit: asked now and then something small, given up after a few refusals in a row.
misses=(0 0)
frozen=
while kill -0 "${running[0]}" 2> /dev/null || kill -0 "${running[1]}" 2> /dev/null; do
  sleep "${WATCH_EVERY:-5}"
  for i in 0 1; do
    if on "$i" shell true > /dev/null 2>&1; then misses[i]=0; else misses[i]=$((misses[i] + 1)); fi
    [ "${misses[$i]}" -lt "$FREEZE_MISSES" ] || frozen=${serials[$i]}
  done
  [ -z "$frozen" ] || not_run "$frozen froze: adb has not answered $FREEZE_MISSES times in a row"
done
codes=()
for i in 0 1; do
  wait "${running[$i]}"
  codes+=($?)
done

# --- What they say

result=passed
counts=()
for i in 0 1; do
  said=$out/${roles[$i]}.txt
  expected=$(tr -d '\r' < "$said" | sed -n 's/^INSTRUMENTATION_STATUS: numtests=//p' | tail -1)
  passed=$(tr -d '\r' < "$said" | grep -c '^INSTRUMENTATION_STATUS_CODE: 0$')
  failed=$(tr -d '\r' < "$said" | grep -cE '^INSTRUMENTATION_STATUS_CODE: -[12]$')
  counts+=("$passed")
  echo "The ${roles[$i]} device (${serials[$i]}): $passed of ${expected:-?} passed, $failed failed"
  if [ "$failed" -gt 0 ]; then
    result=failed
    # The first lines of each failure; the whole of it is in the file.
    tr -d '\r' < "$said" | grep -A3 '^INSTRUMENTATION_STATUS: stack=' | sed 's/^/  /'
  elif [ "${codes[$i]}" = 124 ]; then
    result=failed
    echo "::error::The tests of the ${roles[$i]} device exceeded $TESTS_LIMIT s"
  elif ! tr -d '\r' < "$said" | grep -q '^INSTRUMENTATION_CODE: -1$'; then
    # The app died under the tests: a fault of the code as much as another.
    result=failed
    echo "::error::The tests of the ${roles[$i]} device never came to their end:"
    tail -5 "$said"
  elif [ -z "$expected" ] || [ "$passed" = 0 ] || [ "$passed" != "$expected" ]; then
    # Skipped, or none there: a green would say what nobody saw.
    [ "$result" = failed ] || result=not-run
    echo "::error::Not every test of the ${roles[$i]} device ran"
  fi
done
[ "${counts[0]}" != "${counts[1]}" ] || echo "${counts[0]}" > "$out/count"
finish "$result"
