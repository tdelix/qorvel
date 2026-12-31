#!/usr/bin/env bash
# Tries force-interface.sh without an emulator: a stand-in for adb answers what each case says. An interface that could not be asked for, or
# another one than the one asked for, must stop a try at once and say so.
set -u
cd "$(dirname "$0")" || exit 1
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cat > "$work/adb" <<'FAKE'
#!/usr/bin/env bash
case "$*" in
  *"settings get"*) printf '%s\r\n' "$TOLD" ;;
  *"dumpsys activity"*) [ -z "$FRONT" ] || printf '    mResumedActivity: ActivityRecord{1 u0 %s t5}\r\n' "$FRONT" ;;
esac
FAKE
chmod +x "$work/adb"
export PATH="$work:$PATH" FRONT_LIMIT=2 TOLD= FRONT=
# shellcheck source=force-interface.sh
. ./force-interface.sh

failed=0
# The case $1: the exit code $2 is wanted, and the text $3 in what is said by the rest.
try() {
  local name=$1 code=$2 text=$3 said got
  shift 3
  said=$("$@" 2>&1); got=$?
  if [ "$got" = "$code" ] && [[ $said == *"$text"* ]]; then echo "ok: $name"; else echo "FAILED: $name (exit $got): $said"; failed=1; fi
}
app=io.github.zimbrel.qorvel
TOLD=touch try "the interface is asked for" 0 "touch" force_interface touch
TOLD=null try "nothing was written down" 1 "::error::" force_interface touch
TOLD=tv try "another one is written down" 1 "interface touch: tv" force_interface touch
TOLD='' try "the emulator does not answer" 1 "no answer" force_interface tv
FRONT=$app/.tv.MainActivity try "the TV opens" 0 "tv" await_interface tv
FRONT=$app/.mobile.MainActivity try "the phone opens" 0 "touch" await_interface touch
FRONT=$app/.mobile.MainActivity try "the phone opens instead of the TV" 1 "opened touch, not the interface asked for: tv" await_interface tv
FRONT=$app/$app.tv.MainActivity try "the TV opens instead of the phone" 1 "opened tv, not the interface asked for: touch" await_interface touch
FRONT=com.android.launcher3/.Launcher try "the app does not open" 1 "opened no screen of its own" await_interface tv
exit "$failed"
