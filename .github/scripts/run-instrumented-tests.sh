#!/usr/bin/env bash
# Runs the instrumented tests on the emulator that is already up, from the repository root, and writes what
# came of it in app-tv/build/instrumented-outcome:
#   passed     every test passed
#   failed     the build, the installation or a test failed, or the tests exceeded their limit
#   not-run    the APKs were still not installed after INSTALL_LIMIT seconds: no test ran, nothing is known of the code
#   frozen     the emulator stopped answering adb while the tests ran (FREEZE_MISSES questions in a row, about a minute): what
#              it was doing is in logcat.txt and in the lines above, and nothing is known of the code from that test on. Nothing
#              tries again by itself: the run is red and says so, a second attempt is a visible one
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

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=safe-adb.sh
. "$here/safe-adb.sh"

INSTALL_LIMIT=${INSTALL_LIMIT:-300}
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

# How many tests the plugin's report counts: empty when there is no report.
tests_counted() {
  grep -A1 'id="tests"' app-tv/build/reports/androidTests/connected/*/flavors/*/index.html 2> /dev/null | grep -o 'counter">[0-9]*' | head -1 | tr -dc 0-9
}

finish() {
  # Both: logcat would outlive the loop.
  # shellcheck disable=SC2046
  kill "$follower" $(pgrep -P "$follower") 2> /dev/null
  grep -aE " I ($MEASURES) *: " "$out/logcat.txt" > "$out/measures.log"
  echo "$1" > "$out/instrumented-outcome"
  tests_counted > "$out/instrumented-count"
  echo "tests counted by the report: $(cat "$out/instrumented-count")"
  safe_adb_report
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

# The installs of the plugin end, or are tried again by the other way in sight (safe-adb.sh): see the end of the run.
use_safe_adb

timeout "$TESTS_LIMIT" ./gradlew :app-tv:connectedGithubDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=io.github.zimbrel.qorvel.tv.player.LibVlcStopDiagnosisInstrumentedTest --console=plain > >(tee "$out/gradle.log") 2>&1 &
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

# The wrapper is what this run is for: the APKs are there, and the plugin has not run it for an install, so its installs are not
# bounded and nothing more is learned by going on. SAFE_ADB_REQUIRE=0 goes on anyway.
if [ "${SAFE_ADB_REQUIRE:-1}" = 1 ] && [ -n "${SAFE_ADB_DIR:-}" ] && installed && ! safe_adb_saw_install; then
  echo "::error::The APKs are installed and the plugin never ran the adb wrapper for it: given up at once (SAFE_ADB_REQUIRE=0 goes on)"
  kill "$gradle" 2> /dev/null
  finish not-run
fi

# A frozen emulator answers nothing, neither adb nor its log, and the tests would wait for their whole limit: it is asked, now and then,
# something small, and given up after FREEZE_MISSES refusals in a row. A freeze is seen, not hidden: the outcome says it.
FREEZE_MISSES=${FREEZE_MISSES:-3}
frozen_flag="$out/frozen"
rm -f "$frozen_flag"
watch_emulator() {
  local misses=0
  while kill -0 "$gradle" 2> /dev/null; do
    sleep 15
    if timeout 10 adb shell true < /dev/null > /dev/null 2>&1; then misses=0; else misses=$((misses + 1)); fi
    if [ "$misses" -ge "$FREEZE_MISSES" ]; then
      echo "::error::The emulator froze: adb has not answered for $FREEZE_MISSES questions in a row, about a minute. The run is given up, logcat.txt is kept."
      say_where
      : > "$frozen_flag"
      kill "$gradle" 2> /dev/null
      return
    fi
  done
}
watch_emulator &
watcher=$!

wait "$gradle"
code=$?
kill "$watcher" 2> /dev/null
wait "$watcher" 2> /dev/null
[ -e "$frozen_flag" ] && finish frozen
case $code in
  0)
    # Gradle ends in success when the plugin found nothing to run: without a test, or without a number of tests, nothing passed.
    ran=$(tests_counted)
    if [ -z "$ran" ] || [ "$ran" = 0 ]; then
      echo "::error::Gradle succeeded but the report counts ${ran:-no} tests: none ran"
      finish not-run
    fi
    finish passed
    ;;
  124)
    echo "::error::The instrumented tests exceeded $TESTS_LIMIT s, see logcat.txt"
    say_where
    ;;
  *) echo "::error::connectedGithubDebugAndroidTest failed" ;;
esac
finish failed
