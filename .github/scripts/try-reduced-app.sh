#!/usr/bin/env bash
# Uses the app R8 reduced as a viewer would, on the emulator that is already up, from the repository root: it starts, takes
# the address of a list, imports it, then plays a channel over HLS and one over TS. What R8 took away by mistake only shows
# when the app runs. Every wait has a limit, and the exit code is 0 only if all of it was seen.
#
# The APK (:app-tv:assembleGithubBenchmark) is built beforehand, and :test-streams:serveStreams already answers on PORT.
# Each key is sent once the focus is where it must be, and the focus is told after each. A key that leads elsewhere fails
# at once: the remote would not get there either.
#
# What is left for whoever looks for the cause, in app-tv/build/reduced: logcat.txt, the screen after each step as text
# (1.xml and so on), the last one as text (screen.xml) and as an image (screen.png), and in summary.txt which app was tried and
# whether it passed.
set -u

# The interface of a phone is tried by its own script when .try-mobile is at the root (the same emulator, the same streams),
# and the profiles by a part of it when .try-profiles is.
[ ! -f .try-mobile ] && [ ! -f .try-profiles ] || exec .github/scripts/try-mobile-app.sh

APK=${APK:-app-tv/build/outputs/apk/github/benchmark/app-tv-github-benchmark.apk}
PORT=${PORT:-8765}
# In seconds. The first start measures the device before it shows anything.
INSTALL_LIMIT=${INSTALL_LIMIT:-180}
SCREEN_LIMIT=${SCREEN_LIMIT:-120}
# A key is sent again after that long without any effect, twice at most.
KEY_LIMIT=${KEY_LIMIT:-20}
PACKAGE=io.github.zimbrel.qorvel

out=app-tv/build/reduced
rm -rf "$out"
mkdir -p "$out"

# Said first and last, passed or not: the interface of a phone may be tried here instead.
TRIED="Tried: the app on the interface of the TV ($PACKAGE)"
result=FAILED
echo "$TRIED" | tee "$out/summary.txt"

device() { timeout 30 adb "$@" < /dev/null; }

fail() {
  echo "::error::$1"
  read_screen
  echo "Focus: ${focus:-none}"
  echo "Texts: $texts"
  device exec-out screencap -p > "$out/screen.png" 2> /dev/null
  exit 1
}

# The log of the emulator is a small ring: it is followed from the start, and again when logcat gives up.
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
focus= texts=
trap 'kill "$follower" $(pgrep -P "$follower") 2> /dev/null; echo "$TRIED, $result" | tee -a "$out/summary.txt"' EXIT

# Fails as soon as the app broke, on any of the lines that say so. Compose and others look for classes of later Androids,
# which this one misses: those of the system are not ours.
MISSING='(ClassNotFoundException|NoClassDefFoundError|NoSuch(Method|Field)(Error|Exception)|AbstractMethodError|SerializationException)'
SYSTEM="(ClassNotFoundException|Error|NoSuch(Method|Field)Exception): (Failed resolution of: L|Didn't find class \"|No .* in class L)?(android|java|dalvik|libcore|sun|com[./]android)[./]"
first_pid=
check_log() {
  if grep -aqE "AndroidRuntime: Process: $PACKAGE," "$out/logcat.txt"; then
    grep -aE ' E AndroidRuntime: ' "$out/logcat.txt" | head -40
    fail "The app crashed: $1"
  fi
  local pid missing
  pid=$(device shell pidof "$PACKAGE" | tr -d '\r')
  # Asked twice: adb itself may fail once.
  [ -n "$pid" ] || { sleep 2; pid=$(device shell pidof "$PACKAGE" | tr -d '\r'); }
  [ -n "$pid" ] || fail "The app is not running: $1"
  [ "$pid" = "${first_pid:=$pid}" ] || fail "The app died and started again: $1"
  missing=$(grep -aE "^[0-9-]+ +[0-9:.]+ +$pid " "$out/logcat.txt" \
    | grep -E "$MISSING" | grep -vE "$SYSTEM")
  [ -z "$missing" ] || { head -20 <<< "$missing"; fail "Something is missing from the reduced app: $1"; }
}

# Reads the screen as a service of accessibility does, into two variables: texts, and focus, what has the focus as
# "class|its texts|bounds|the texts of what is marked in it". The list of channels keeps the focus and marks its line.
# Both are empty when the screen could not be read, as while it moves.
read_screen() {
  local seen
  device exec-out 'rm -f /sdcard/screen.xml; uiautomator dump /sdcard/screen.xml > /dev/null 2>&1; cat /sdcard/screen.xml' \
    > "$out/screen.new" 2> /dev/null
  seen=$(python3 -I -c '
import sys, xml.etree.ElementTree as tree
def texts(node):
    found = (each.get("text") or each.get("content-desc") for each in node.iter("node"))
    return " / ".join(text.replace("|", " ").replace("\n", " ") for text in found if text)
try:
    root = tree.parse(sys.argv[1]).getroot()
except (OSError, tree.ParseError):
    sys.exit(1)
focused = [node for node in root.iter("node") if node.get("focused") == "true"]
print(texts(root))
if focused:
    node = focused[-1]
    marked = " / ".join(texts(each) for each in node.iter("node") if each.get("checked") == "true")
    print(node.get("class", "").split(".")[-1], texts(node), node.get("bounds"), marked, sep="|")
' "$out/screen.new") || { texts= focus=; return; }
  mv "$out/screen.new" "$out/screen.xml"
  texts=${seen%%$'\n'*}
  focus=
  [[ $seen != *$'\n'* ]] || focus=${seen#*$'\n'}
}

steps=0
reached() {
  steps=$((steps + 1))
  cp "$out/screen.xml" "$out/$steps.xml" 2> /dev/null
  echo "$steps. $1"
  [ -z "$focus" ] || echo "   Focus: ${focus:0:200}"
  check_log "$1"
}

key() { device shell input keyevent "$1"; }

# Waits for the focus to be on $1, a pattern of what read_screen says.
await_focus() {
  SECONDS=0
  # shellcheck disable=SC2053
  until read_screen; [[ $focus == $1 ]]; do
    [ "$SECONDS" -lt "$SCREEN_LIMIT" ] || fail "The focus was not on '$1' within $SCREEN_LIMIT s"
    check_log "waiting for the focus on '$1'"
    sleep 1
  done
  reached "The focus is on '$1'"
}

# Sends the key $1, which leads the focus from $2 to $3, through $4 if any.
go() {
  local key=$1 from=$2 to=$3 through=${4:-} sent=1 last=0
  SECONDS=0
  key "$key"
  # shellcheck disable=SC2053
  until read_screen; [[ $focus == $to ]]; do
    [ "$SECONDS" -lt "$SCREEN_LIMIT" ] || fail "$key did not lead to '$to' within $SCREEN_LIMIT s"
    check_log "after $key, waiting for '$to'"
    if [[ $focus == $from ]]; then
      if [ $((SECONDS - last)) -ge "$KEY_LIMIT" ] && [ "$sent" -lt 3 ]; then
        echo "$key had no effect, sent again"
        key "$key"
        sent=$((sent + 1)) last=$SECONDS
      fi
    elif [ -n "$focus" ] && [[ -z $through || $focus != $through ]]; then
      fail "$key led from '$from' to '$focus', not to '$to'"
    fi
    sleep 1
  done
  reached "$key led to '$to'"
}

# Types $1 in the field that has the focus.
type_text() {
  local sent=1 last=0
  SECONDS=0
  device shell input text "$1"
  until read_screen; [[ $focus == "EditText|$1"* ]]; do
    [ "$SECONDS" -lt "$SCREEN_LIMIT" ] || fail "'$1' was not typed within $SCREEN_LIMIT s"
    check_log "waiting for '$1'"
    [[ -z $focus || $focus == 'EditText|'* ]] || fail "The focus left the field while '$1' was typed"
    # Only when none of it arrived: it would be there twice.
    if [[ -n $focus && $focus != *"${1:0:4}"* ]] && [ $((SECONDS - last)) -ge "$KEY_LIMIT" ] && [ "$sent" -lt 3 ]; then
      echo "Nothing was typed, sent again"
      device shell input text "$1"
      sent=$((sent + 1)) last=$SECONDS
    fi
    sleep 1
  done
  reached "Typed: $1"
}

# The colour of the picture left of the middle, "red", "blue" or neither: 12 bytes of width, height and format, then RGBA.
colour() {
  device exec-out screencap | python3 -I -c '
import struct, sys
raw = sys.stdin.buffer.read()
if len(raw) < 12: sys.exit()
width, height = struct.unpack("<II", raw[:8])
at = len(raw) - width * height * 4 + (height // 2 * width + width * 2 // 5) * 4
if at < 12 or at + 3 > len(raw): sys.exit()
r, g, b = raw[at:at + 3]
print("red" if r > 150 and g < 90 and b < 90 else "blue" if b > 150 and r < 90 and g < 90 else f"{r},{g},{b}")'
}

# Waits for the picture of colour $1. With $2 and $3, the key $2 that asked for it is sent again while the focus stays on $3.
await_colour() {
  SECONDS=0
  local seen sent=1 last=0
  until seen=$(colour) && [ "$seen" = "$1" ]; do
    [ "$SECONDS" -lt "$SCREEN_LIMIT" ] || fail "The $1 picture was not shown within $SCREEN_LIMIT s, last: ${seen:-none}"
    check_log "waiting for the $1 picture"
    if [ -n "${3:-}" ] && [ $((SECONDS - last)) -ge "$KEY_LIMIT" ] && [ "$sent" -lt 3 ]; then
      last=$SECONDS
      read_screen
      echo "Focus: ${focus:-none}"
      # shellcheck disable=SC2053
      if [[ $focus == $3 ]]; then
        echo "$2 had no effect, sent again"
        key "$2"
        sent=$((sent + 1))
      fi
    fi
    sleep 1
  done
  focus=
  reached "Shown: the $1 picture"
}

timeout "$INSTALL_LIMIT" adb install -r "$APK" < /dev/null > "$out/install.txt" 2>&1
grep -q '^Success' "$out/install.txt" || { cat "$out/install.txt"; fail "The APK was not installed"; }

# shellcheck source=force-interface.sh
. .github/scripts/force-interface.sh
force_interface tv || fail "The interface of the TV could not be asked for"

# -W: back once its first image is there.
timeout "$SCREEN_LIMIT" adb shell am start -W -n "$PACKAGE/$PACKAGE.tv.MainActivity" < /dev/null
await_interface tv || fail "The interface of the TV was asked for and is not the one that opened"

# As read_screen says them. The line marked in the list is the first channel.
TYPE='*|M3U link*|*'
FIELD='EditText|*'
# Between the address and the button, the name of the list: the host of what was typed.
NAME='EditText|10.0.2.2|*'
LOAD='*|Load|*'
LIST='*|*Blue channel*Red channel*|*|*Blue channel*'

# From the type of the source, already a list, to its address, to its name, then to the button that loads it.
await_focus "$TYPE"
go KEYCODE_DPAD_DOWN "$TYPE" "$FIELD"
type_text "http://10.0.2.2:$PORT/list.m3u"
go KEYCODE_DPAD_DOWN 'EditText|http*' "$NAME" "$FIELD"
go KEYCODE_DPAD_DOWN "$NAME" "$LOAD"
go KEYCODE_DPAD_CENTER "$LOAD" "$LIST" '*|Load*|*'

# Where the picture stands, from the screen as read_screen left it: "window" when the small window is shown right of the list,
# "full" when the list is gone, "list" when only the list is there. Empty when the screen could not be read.
screen_state() {
  state=
  read_screen
  [ -n "$texts" ] || return 0
  state=$(python3 -I -c '
import sys, re, xml.etree.ElementTree as tree
root = tree.parse(sys.argv[1]).getroot()
def left(node):
    found = re.match(r"\[(\d+),", node.get("bounds") or "")
    return int(found.group(1)) if found else 0
texts = [(node.get("text") or node.get("content-desc") or "", left(node)) for node in root.iter("node")]
has_list = any(text == "Red channel" and at < 640 for text, at in texts) or any(text.startswith("OK: watch here") for text, _ in texts)
has_window = any(text == "Blue channel" and at >= 640 for text, at in texts)
print("window" if has_list and has_window else "list" if has_list else "full")' "$out/screen.xml") || state=
}

# Sends $1 until the picture stands in the state $2, the key sent again after KEY_LIMIT seconds while it stands in $3.
reach() {
  local key=$1 want=$2 from=$3 sent=1 last=0
  SECONDS=0
  key "$key"
  until screen_state; [ "$state" = "$want" ]; do
    [ "$SECONDS" -lt "$SCREEN_LIMIT" ] || fail "$key did not lead to the $want picture within $SCREEN_LIMIT s, last: ${state:-unread}"
    check_log "after $key, waiting for the $want picture"
    if [ "$state" = "$from" ] && [ $((SECONDS - last)) -ge "$KEY_LIMIT" ] && [ "$sent" -lt 3 ]; then
      echo "$key had no effect, sent again"
      key "$key"
      sent=$((sent + 1)) last=$SECONDS
    fi
    sleep 1
  done
  focus=
  reached "$key led to the $want picture"
}

# The small window plays the channel: nothing of its picture is drawn outside it. Only warned, until the cause of a blue seen
# there is known (the failure that gave this check was seen once, on the emulator, and not found again).
watch_outside() {
  local until=$((SECONDS + OUTSIDE_SECONDS)) seen
  while [ "$SECONDS" -lt "$until" ]; do
    seen=$(colour) || seen=
    if [ "$seen" = blue ]; then
      echo "::warning::A blue picture was seen outside the small window, at ${SECONDS}s of the check"
      device exec-out screencap -p > "$out/outside-$SECONDS.png" 2> /dev/null
    fi
    sleep 1
  done
}

# The first OK plays the channel in the small window, the second one opens it in full: the colour is read, and the
# channel zapped, only once the list is gone.
OUTSIDE_SECONDS=${OUTSIDE_SECONDS:-10}
reach KEYCODE_DPAD_CENTER window list
watch_outside
reach KEYCODE_DPAD_CENTER full window
await_colour blue
key "${ZAP_KEY:-KEYCODE_CHANNEL_UP}"
await_colour red

check_log "at the end"
echo "The reduced app starts, imports a list and plays HLS and TS"
result=passed
