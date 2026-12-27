#!/usr/bin/env bash
# Runs the bench of :benchmark on the emulator that is already up, from the repository root, then checks the medians
# against benchmark/budgets.tsv. Arguments go to Gradle: -Pandroid.testInstrumentationRunnerArguments.class=<class> runs
# one class. Gradle installs the reduced app (app-tv's benchmark build) and the bench, and brings back the traces; the
# JSON of the results, written once at the end of the run, it brings back only from Android 10 on: on API 24 the bench is
# left installed for it to be pulled from the device. Run on a fresh emulator: the app must start from a first launch.
#
# What it leaves, in benchmark/build/outputs/bench: the JSON of Macrobenchmark, summary.txt (each median, then each budget
# held or not), startup-lines.txt (the starts the system logged: Displayed, Fully drawn) and logcat.txt. The trace of each
# iteration and the summary of Macrobenchmark stay where Gradle brings them, under
# benchmark/build/outputs/connected_android_test_additional_output.
# Exit 0 only if every benchmark ran and every budget holds.
set -u

BENCH_LIMIT=${BENCH_LIMIT:-2400}
BENCH_PACKAGE=io.github.zimbrel.qorvel.benchmark

out=benchmark/build/outputs/bench
rm -rf "$out" benchmark/build/outputs/connected_android_test_additional_output
mkdir -p "$out"

# The log of the emulator is a small ring: followed from the start, and again when logcat gives up.
follow_log() {
  while true; do
    adb logcat -v threadtime '*:I' >> "$out/logcat.txt" 2> /dev/null < /dev/null
    sleep 1
  done
}
follow_log &
follower=$!
# Both: logcat would outlive the loop.
# shellcheck disable=SC2046
trap 'kill "$follower" $(pgrep -P "$follower") 2> /dev/null' EXIT

# A cold start before Android 10 drops the page cache, which takes root: the images without Google's services allow it.
timeout 30 adb root < /dev/null
timeout 60 adb wait-for-device < /dev/null
timeout 300 adb shell 'until pm path android > /dev/null 2>&1; do sleep 2; done' < /dev/null

# shellcheck source=force-interface.sh
. "$(dirname "${BASH_SOURCE[0]}")/force-interface.sh"
force_interface tv || exit 1

# shellcheck source=safe-adb.sh
. "$(dirname "${BASH_SOURCE[0]}")/safe-adb.sh"
use_safe_adb

timeout "$BENCH_LIMIT" ./gradlew :benchmark:connectedBenchmarkAndroidTest --console=plain \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true "$@"
ran=$?
safe_adb_report
[ "$ran" = 124 ] && echo "::error::The bench did not end within $BENCH_LIMIT s"

# Where Macrobenchmark writes it when no additional test output is given.
timeout 60 adb pull "/sdcard/Android/data/$BENCH_PACKAGE/cache/$BENCH_PACKAGE-benchmarkData.json" "$out/" < /dev/null > /dev/null 2>&1
find benchmark/build/outputs/connected_android_test_additional_output -name '*benchmarkData.json' -exec cp {} "$out/" \; 2> /dev/null
grep -aE 'ActivityManager: (Displayed|Fully drawn) io\.github\.zimbrel\.qorvel/' "$out/logcat.txt" > "$out/startup-lines.txt"

results=("$out"/*benchmarkData.json)
if [ ! -e "${results[0]}" ]; then
  echo "::error::The bench left no results (benchmark/build/outputs/bench/logcat.txt)"
  exit 1
fi
# The figures of this pass are kept in figures.tsv, to be given as BENCH_PREVIOUS the next time (the pass of the previous rc): the summary
# then says how each moved. A figure that moved for the worse is a word to read; only a budget fails.
previous=()
[ -n "${BENCH_PREVIOUS:-}" ] && [ -r "$BENCH_PREVIOUS" ] && previous=(--previous "$BENCH_PREVIOUS")
python3 -I benchmark/check-budgets.py --save "$out/figures.tsv" "${previous[@]}" benchmark/budgets.tsv "${results[@]}" | tee "$out/summary.txt"
held=${PIPESTATUS[0]}
[ "$ran" = 0 ] || { echo "::error::A benchmark failed (benchmark/build/reports/androidTests)"; exit 1; }
if [ "$held" != 0 ]; then
  # The publication of a rc stops here, and says which budget: one line each.
  grep -E '^(OVER BUDGET|MISSING) ' "$out/summary.txt" | while read -r line; do echo "::error::$line"; done
  echo "::error::A budget is exceeded or a measure is missing (summary.txt)"
  exit 1
fi
echo "Bench: every budget holds"
