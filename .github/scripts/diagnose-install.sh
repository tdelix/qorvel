#!/usr/bin/env bash
# Measures how the app's APK reaches a fresh API 24 emulator, to tell whether the install that sometimes never ends is the default
# one (`adb install -t --user 0`, which is what the Android Gradle plugin runs) or any. Run by run-instrumented-tests.sh, on the
# emulator that is up, when .github/scripts/diagnose-install.enabled exists; it leaves the result in app-tv/build/outputs/androidTest-results/
# install-diagnostic/, which the CI copy keeps, and says it in the log.
#
# Each emulator runs four installs, each bounded by LIMIT seconds, the APK taken off between two:
#   default  adb install -t --user 0 <apk>
#   push     adb push <apk> /data/local/tmp/, then adb shell pm install -t -r --user 0 on it
# The first of the four alternates from one emulator to the next (a counter that lasts the whole job), so that "first after boot" and
# the method are not mixed up: default, push, default, push on the odd ones; push, default, push, default on the even ones.
# What a hang leaves is kept: host adb processes, devices, the emulator's package manager and installer, its logcat.
set -u

LIMIT=${LIMIT:-90}
APK=app-tv/build/outputs/apk/github/debug/app-tv-github-debug.apk
PACKAGE=${APP_PACKAGE:-io.github.zimbrel.qorvel}
dir=app-tv/build/outputs/androidTest-results/install-diagnostic
mkdir -p "$dir"
counter=app-tv/build/install-diagnostic-count
n=$(( $(cat "$counter" 2> /dev/null || echo 0) + 1 ))
echo "$n" > "$counter"
table="$dir/results.tsv"
[ -s "$table" ] || printf 'emulator\tstep\tmethod\texit\tseconds\tverdict\n' > "$table"

echo "--- install diagnostic, emulator $n of this job"
echo "adb: $(adb version 2>&1 | tr '\n' ' ')"
echo "features: $(timeout 10 adb features 2>&1 | tr '\n' ' ')"
echo "apk: $(stat -c %s "$APK") bytes; free in /data: $(timeout 10 adb shell df /data 2>&1 | tail -1)"

dump_state() {
  local file="$dir/hang-$n-$1.txt"
  {
    echo "--- host adb processes"; ps -eo pid,etimes,args 2> /dev/null | grep -E '[a]db ' | cut -c1-200
    echo "--- adb devices"; timeout 10 adb devices -l 2>&1
    echo "--- shell answers: $(timeout 10 adb shell echo yes 2>&1)"
    echo "--- /data/local/tmp"; timeout 10 adb shell ls -l /data/local/tmp 2>&1
    echo "--- installer and package manager"
    timeout 20 adb shell 'ps | grep -E "installd|system_server|dex2oat|pm |cmd "' 2>&1
    timeout 20 adb shell top -n 1 -m 8 2>&1
    echo "--- package install sessions"; timeout 20 adb shell ls -l /data/app 2>&1 | head -20
    echo "--- last 300 lines of the logcat"; timeout 30 adb logcat -d -b all -t 300 '*:V' 2>&1
  } > "$file" 2>&1
  echo "kept: $file"
}

# $1 step, $2 method.
run_one() {
  local step=$1 method=$2 started=$SECONDS code=0 verdict=ok
  timeout 30 adb uninstall "$PACKAGE" < /dev/null > /dev/null 2>&1
  case "$method" in
    default)
      timeout "$LIMIT" adb install -t --user 0 "$APK" < /dev/null > "$dir/out-$n-$step.txt" 2>&1
      code=$?
      ;;
    push)
      timeout "$LIMIT" adb push "$APK" /data/local/tmp/diagnostic.apk < /dev/null > "$dir/out-$n-$step.txt" 2>&1
      code=$?
      if [ "$code" = 0 ]; then
        timeout "$LIMIT" adb shell pm install -t -r --user 0 /data/local/tmp/diagnostic.apk < /dev/null >> "$dir/out-$n-$step.txt" 2>&1
        code=$?
        [ "$code" = 124 ] && verdict=hang-pm || true
      else
        [ "$code" = 124 ] && verdict=hang-push || true
      fi
      timeout 20 adb shell rm -f /data/local/tmp/diagnostic.apk < /dev/null > /dev/null 2>&1
      ;;
  esac
  [ "$code" = 124 ] && [ "$verdict" = ok ] && verdict=hang
  if [ "$code" != 0 ] && [ "$code" != 124 ]; then verdict="failed"; fi
  if [ "$code" = 0 ] && ! timeout 15 adb shell pm path "$PACKAGE" < /dev/null 2> /dev/null | grep -q '^package:'; then verdict="not-installed"; fi
  local seconds=$((SECONDS - started))
  printf '%s\t%s\t%s\t%s\t%s\t%s\n' "$n" "$step" "$method" "$code" "$seconds" "$verdict" >> "$table"
  echo "emulator $n step $step $method: exit $code after $seconds s: $verdict"
  case "$verdict" in hang*) dump_state "$step"; pkill -f "adb.* install " 2> /dev/null || true ;; esac
}

if [ $((n % 2)) = 1 ]; then order=(default push default push); else order=(push default push default); fi
step=0
for method in "${order[@]}"; do
  step=$((step + 1))
  run_one "$step" "$method"
done
timeout 30 adb uninstall "$PACKAGE" < /dev/null > /dev/null 2>&1
echo "--- end of install diagnostic, emulator $n"
