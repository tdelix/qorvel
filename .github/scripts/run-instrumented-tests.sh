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
rm -f "$out/measures.log" "$out/logcat.txt"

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

installed() { timeout 10 adb shell pm path "$TEST_PACKAGE" 2> /dev/null | grep -q '^package:'; }

timeout "$TESTS_LIMIT" ./gradlew :app-tv:connectedGithubDebugAndroidTest --console=plain &
gradle=$!

SECONDS=0
until installed; do
  # Over before the installation was seen: its own exit code tells, below.
  kill -0 "$gradle" 2> /dev/null || break
  if [ "$SECONDS" -ge "$INSTALL_LIMIT" ]; then
    echo "::warning::The APKs were still not installed after $INSTALL_LIMIT s: no test ran on this emulator"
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
