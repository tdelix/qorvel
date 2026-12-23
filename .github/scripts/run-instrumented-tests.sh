#!/usr/bin/env bash
# Runs the instrumented tests on the emulator that is already up, from the repository root, and writes what
# came of it in app-tv/build/instrumented-outcome:
#   passed     every test passed
#   failed     the build, the installation or a test failed, or the tests exceeded their limit
#   not-run    the APKs were still not installed after INSTALL_LIMIT seconds: no test ran, nothing is known of the code
#
# 4 of the first 45 runs or so hung on "Running tests on devices", the first with a single test, that only opened
# SQLite. The logcat kept from the last one shows why: the app's APK stops arriving through adb, Android 7 waits
# for the rest without a limit, and so does the Android Gradle plugin. This emulator is then given up, and the
# caller tries on a fresh one (instrumented.yml).
#
# The log of the emulator goes to app-tv/build/logcat.txt as it comes: at the end it may no longer answer, and its own
# is a small ring, which the tests that play a stream go round. What the tests measure, they log: app-tv/build/measures.log
# keeps the lines of the tags of MEASURES.
set -u

INSTALL_LIMIT=${INSTALL_LIMIT:-180}
TESTS_LIMIT=${TESTS_LIMIT:-900}
# The test APK, installed after the app's.
TEST_PACKAGE=io.github.zimbrel.qorvel.test
MEASURES='QorvelSqlite|QorvelBench'
# The steps a test says it reaches (STEP_TAG in ChildProfileContract).
STEPS=QorvelContract

out=app-tv/build
mkdir -p "$out"
rm -f "$out/measures.log" "$out/logcat.txt" "$out/gradle.log" "$out/not-run-state.txt"

# logcat gives up when the ring overtakes it or adb restarts. Followed again, it repeats what is still there: read the last line.
follow_log() {
  while true; do
    adb logcat '*:I' >> "$out/logcat.txt" 2> /dev/null
    sleep 1
  done
}
follow_log &
follower=$!

# The last line of the log with $1 for a tag, and $2 in it.
last_line() { grep -aE " I ($1) *: .*$2" "$out/logcat.txt" | tail -1 | tr -d '\r'; }

# Where a run that was cut had got to.
say_where() {
  if timeout 20 adb shell true < /dev/null 2> /dev/null; then
    echo "The emulator still answers"
  else
    echo "::warning::The emulator no longer answers"
  fi
  echo "Last test started: $(last_line TestRunner 'started: ')"
  echo "Last test finished: $(last_line TestRunner 'finished: ')"
  echo "Last step reached: $(last_line "$STEPS" '')"
}

finish() {
  # Both: logcat would outlive the loop.
  # shellcheck disable=SC2046
  kill "$follower" $(pgrep -P "$follower") 2> /dev/null
  grep -aE " I ($MEASURES) *: " "$out/logcat.txt" > "$out/measures.log"
  echo "$1" > "$out/instrumented-outcome"
  [ "$1" = passed ]
  exit
}

APP_PACKAGE=io.github.zimbrel.qorvel
installed() { timeout 10 adb shell pm path "$TEST_PACKAGE" 2> /dev/null | grep -q '^package:'; }
app_installed() { timeout 10 adb shell pm path "$APP_PACKAGE" 2> /dev/null | grep -q '^package:'; }

# What a run that never saw its APKs leaves to look at, since the cause of those is not known: where the time went (the
# build's own log carries no times), and the state of the emulator, its package manager and the adb server at that moment.
# Each command is bounded: a wedged emulator must not hold this up. Written to the log and to $out/not-run-state.txt.
note_seconds() { echo "t=${SECONDS}s $*"; }
dump_state() {
  {
    note_seconds "gave up; app APK first seen: ${app_seen:-never}, build output seen: ${build_seen:-never}"
    echo "--- adb devices"; timeout 10 adb devices -l 2>&1
    echo "--- adb processes on the host"; ps -eo pid,etimes,args 2> /dev/null | grep -E '[a]db |[g]radle' | cut -c1-200
    echo "--- packages (third party) and what pm says of ours"
    timeout 20 adb shell pm list packages -3 2>&1
    timeout 10 adb shell pm path "$APP_PACKAGE" 2>&1
    timeout 10 adb shell pm path "$TEST_PACKAGE" 2>&1
    echo "--- /data space and what adb left in /data/local/tmp"
    timeout 10 adb shell df /data 2>&1
    timeout 10 adb shell ls -l /data/local/tmp 2>&1
    echo "--- emulator processes and load"
    timeout 20 adb shell 'ps | grep -E "system_server|installd|dex2oat|pm |adbd"' 2>&1
    timeout 20 adb shell top -n 1 -m 8 2>&1
    echo "--- last 300 lines of every logcat buffer"
    timeout 30 adb logcat -d -b all -t 300 '*:V' 2>&1
  } > "$out/not-run-state.txt" 2>&1
  cat "$out/not-run-state.txt"
}

# Which way of installing the app's APK reaches this emulator, and how long each takes, before Gradle installs it the way it
# does: the APK built by the step before is put on the emulator streamed through adb (what Gradle does), then from a file on it,
# each bounded and taken off again. Nothing here changes the outcome; the lines are for the log of a run that hangs.
probe_install() {
  local apk=app-tv/build/outputs/apk/github/debug/app-tv-github-debug.apk mode started code
  echo "--- install probe: $(adb version 2>&1 | tr '\n' ' ')"
  echo "adb features: $(timeout 10 adb features 2>&1 | tr '\n' ' ')"
  echo "apk: $(stat -c %s "$apk" 2>&1) bytes"
  for mode in streaming --no-streaming; do
    started=$SECONDS
    if [ "$mode" = streaming ]; then timeout 60 adb install -t --user 0 "$apk" < /dev/null; else timeout 60 adb install --no-streaming -t --user 0 "$apk" < /dev/null; fi
    code=$?
    echo "install $mode: exit $code after $((SECONDS - started)) s ($([ "$code" = 124 ] && echo 'no end within 60 s'))"
    timeout 30 adb uninstall "$APP_PACKAGE" < /dev/null 2>&1 | tail -1
  done
  echo "--- end of install probe"
}
probe_install

timeout "$TESTS_LIMIT" ./gradlew :app-tv:connectedGithubDebugAndroidTest --console=plain > >(tee "$out/gradle.log") 2>&1 &
gradle=$!

SECONDS=0
until installed; do
  [ -z "${app_seen:-}" ] && app_installed && app_seen="${SECONDS}s"
  [ -z "${build_seen:-}" ] && grep -qa 'Running tests on devices' "$out/gradle.log" 2> /dev/null && build_seen="${SECONDS}s"
  # Over before the installation was seen: its own exit code tells, below.
  kill -0 "$gradle" 2> /dev/null || break
  if [ "$SECONDS" -ge "$INSTALL_LIMIT" ]; then
    echo "::warning::The APKs were still not installed after $INSTALL_LIMIT s: no test ran on this emulator"
    dump_state
    kill "$gradle" 2> /dev/null
    finish not-run
  fi
  sleep 2
done

wait "$gradle"
code=$?
case $code in
  0) finish passed ;;
  124)
    echo "::error::The instrumented tests exceeded $TESTS_LIMIT s, see logcat.txt"
    say_where
    ;;
  *) echo "::error::connectedGithubDebugAndroidTest failed" ;;
esac
finish failed
