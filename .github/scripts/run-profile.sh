#!/usr/bin/env bash
# Generates the baseline profile of the app on the emulator that is already up, from the repository root. Android 13 (API 33) at
# least, x86_64, fresh: the app must start from a first launch. Arguments go to Gradle, which installs the build of app-tv R8 left
# alone and the generator (BaselineProfileGenerator in :benchmark).
#
# What it leaves, in benchmark/build/outputs/profile: baseline-prof.txt, to be copied to app-tv/src/main/baseline-prof.txt, and logcat.txt.
# Exit 0 only if the profile was written, with the app's own code in it.
set -u

BENCH_LIMIT=${BENCH_LIMIT:-2400}
GENERATOR=io.github.zimbrel.qorvel.benchmark.BaselineProfileGenerator

out=benchmark/build/outputs/profile
brought=benchmark/build/outputs/connected_android_test_additional_output
rm -rf "$out" "$brought"
mkdir -p "$out"

adb logcat -v threadtime '*:I' > "$out/logcat.txt" 2> /dev/null < /dev/null &
follower=$!
trap 'kill "$follower" 2> /dev/null' EXIT

# Android's own explanation of the full screen would come over the app and take the keys.
adb shell settings put secure immersive_mode_confirmations confirmed < /dev/null

# shellcheck source=force-interface.sh
. "$(dirname "${BASH_SOURCE[0]}")/force-interface.sh"
force_interface tv || exit 1

# shellcheck source=safe-adb.sh
. "$(dirname "${BASH_SOURCE[0]}")/safe-adb.sh"
use_safe_adb

timeout "$BENCH_LIMIT" ./gradlew :benchmark:connectedNonMinifiedBenchmarkAndroidTest --console=plain \
  "-Pandroid.testInstrumentationRunnerArguments.class=$GENERATOR" "$@"
ran=$?
safe_adb_report
[ "$ran" = 124 ] && echo "::error::The generation did not end within $BENCH_LIMIT s"
[ "$ran" = 0 ] || { echo "::error::The generation failed (benchmark/build/reports/androidTests)"; exit 1; }

# Written twice, under a fixed name and a dated one: the fixed one.
profile=$(find "$brought" -name '*_generate-baseline-prof.txt' 2> /dev/null | head -1)
if [ -z "$profile" ] || ! grep -q 'Lio/github/zimbrel/qorvel/' "$profile"; then
  echo "::error::No profile, or one without the app's own code ($out/logcat.txt)"
  exit 1
fi
# Written without an end of line.
{ cat "$profile"; echo; } > "$out/baseline-prof.txt"
echo "Baseline profile: $(wc -l < "$out/baseline-prof.txt") rules, $(grep -c 'Lio/github/zimbrel/qorvel/' "$out/baseline-prof.txt") of the app itself"
