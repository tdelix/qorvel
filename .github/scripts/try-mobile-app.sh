#!/usr/bin/env bash
# Uses the phone app, R8 reduced, as a viewer would on the emulator that is already up, from the repository root: it starts, takes the
# address of a list, imports it, plays the blue channel (HLS), changes to the red one (TS) and back, leaves with the back key and starts
# again, changes the size of the window as a rotation does, switches the screen off, then puts the app behind. Every wait has a limit.
#
# It stands in for try-reduced-app.sh when the file .try-mobile is at the root: the builder of `gradle-ser5 --try-reduced` builds the TV
# app and serves :test-streams:serveStreams on PORT, and this script builds the phone app itself.
#
# The rules of the streams are measured, not assumed: a sampler counts the connections that the emulator holds to the server of the
# streams, ten times a second. It must never see two at once, and must see none, and no new one, while the screen is off, the app is behind
# or the app is closed (the app gives its connection back a moment after it leaves).
#
# What is left, in app-tv/build/reduced (the folder the builder brings back): logcat.txt, one picture of the screen per step
# (NN-name.png), connections.txt (the samples) and summary.txt (the count per step).
set -u

PORT=${PORT:-8765}
SCREEN_LIMIT=${SCREEN_LIMIT:-120}
# Seconds the app is given to give its connection back, then the quiet that must follow.
GIVE_BACK=${GIVE_BACK:-6}
QUIET=${QUIET:-12}
PACKAGE=io.github.zimbrel.qorvel.mobile
ACTIVITY=$PACKAGE/.MainActivity

out=app-tv/build/reduced
rm -rf "$out"
mkdir -p "$out"
phone_apk=

device() { timeout 30 adb "$@" < /dev/null; }

fail() {
  echo "::error::$1"
  device exec-out screencap -p > "$out/failed.png" 2> /dev/null
  device exec-out 'rm -f /sdcard/screen.xml; uiautomator dump /sdcard/screen.xml > /dev/null 2>&1; cat /sdcard/screen.xml' > "$out/failed.xml" 2> /dev/null
  summary
  exit 1
}

follow_log() {
  while true; do
    adb logcat -v threadtime '*:I' >> "$out/logcat.txt" 2> /dev/null < /dev/null
    sleep 1
  done
}
follow_log &
follower=$!

# The sampler: a line "time held N big M" when it changes, and "time opened peer" for each connection seen for the first time. A
# connection is "big" once it carried more than BIG bytes: a stream, not the download of the list, which stays idle in the pool of the
# client for a moment. The rule of the streams is about the big ones; what is held at all must be none when the app is left.
BIG=${BIG:-4000}
python3 -I -c '
import re, subprocess, sys, time
port, path, big = int(sys.argv[1]), sys.argv[2], int(sys.argv[3])
def held():
    out = subprocess.run(["ss", "-tinH", "state", "established", f"( sport = :{port} )"], capture_output=True, text=True).stdout.splitlines()
    found = {}
    for i in range(0, len(out) - 1, 2):
        peer = out[i].split()[-1]
        sent = re.search(r"bytes_sent:(\d+)", out[i + 1])
        found[peer] = int(sent.group(1)) if sent else 0
    return found
seen = set(); last = None
with open(path, "a", buffering=1) as log:
    while True:
        now = held(); at = f"{time.time():.2f}"
        for peer in set(now) - seen:
            log.write(f"{at} opened {peer}\n")
        seen |= set(now)
        state = (len(now), sum(1 for n in now.values() if n > big))
        if state != last:
            log.write(f"{at} held {state[0]} big {state[1]}\n"); last = state
        time.sleep(0.1)
' "$PORT" "$out/connections.txt" "$BIG" &
sampler=$!
trap 'kill "$follower" $(pgrep -P "$follower") "$sampler" 2> /dev/null' EXIT

mark() { echo "$(date +%s.%N | cut -c1-14) mark $1" >> "$out/connections.txt"; }

# Counts per step, from the marks: the connections opened, the most held at once, the most of them that were streams, what was held at the end.
summary() {
  python3 -I -c '
import sys
steps = []; held = big = 0
for line in open(sys.argv[1]):
    parts = line.split()
    if len(parts) < 3: continue
    if parts[1] == "mark":
        steps.append([parts[2], 0, held, big, held]); continue
    if not steps: steps.append(["start", 0, 0, 0, 0])
    if parts[1] == "opened": steps[-1][1] += 1
    if parts[1] == "held":
        held, big = int(parts[2]), int(parts[4])
        steps[-1][2] = max(steps[-1][2], held); steps[-1][3] = max(steps[-1][3], big); steps[-1][4] = held
print("step | connections opened | most held at once | most streams at once | held at the end")
worst = 0
for name, opened, most, streams, end in steps:
    worst = max(worst, streams); print(f"{name} | {opened} | {most} | {streams} | {end}")
print("most streams held at once in the whole run:", worst)
' "$out/connections.txt" | tee "$out/summary.txt"
}

# The numbers of a step since its mark: "opened most-streams end-held".
since() {
  python3 -I -c '
import sys
name = sys.argv[2]; on = False; opened = 0; most = 0; end = 0; held = big = 0
for line in open(sys.argv[1]):
    parts = line.split()
    if len(parts) < 3: continue
    if parts[1] == "mark":
        on = parts[2] == name
        if on: opened = 0; most = big; end = held
        continue
    if parts[1] == "held": held, big = int(parts[2]), int(parts[4])
    if on:
        if parts[1] == "opened": opened += 1
        if parts[1] == "held": most = max(most, big); end = held
print(opened, most, end)
' "$out/connections.txt" "$1"
}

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
  [ -n "$pid" ] || { sleep 2; pid=$(device shell pidof "$PACKAGE" | tr -d '\r'); }
  [ -n "$pid" ] || fail "The app is not running: $1"
  first_pid=${first_pid:-$pid}
  missing=$(grep -aE "^[0-9-]+ +[0-9:.]+ +$pid " "$out/logcat.txt" | grep -E "$MISSING" | grep -vE "$SYSTEM")
  [ -z "$missing" ] || { head -20 <<< "$missing"; fail "Something is missing from the reduced app: $1"; }
}

steps=0
shot() {
  steps=$((steps + 1))
  local n
  n=$(printf '%02d' "$steps")
  device exec-out screencap -p > "$out/$n-$1.png" 2> /dev/null
  echo "$n. $2"
}

# The centre of what shows the text $1 (the lowest one, if several), "x y", or nothing. $2 "edit": the first field instead.
find_text() {
  device exec-out 'rm -f /sdcard/screen.xml; uiautomator dump /sdcard/screen.xml > /dev/null 2>&1; cat /sdcard/screen.xml' > "$out/screen.new" 2> /dev/null
  python3 -I -c '
import re, sys, xml.etree.ElementTree as tree
try:
    root = tree.parse(sys.argv[1]).getroot()
except (OSError, tree.ParseError):
    sys.exit(1)
want, edit = sys.argv[2], sys.argv[3] == "edit"
best = None
for node in root.iter("node"):
    if edit:
        if not node.get("class", "").endswith("EditText"): continue
    else:
        if want not in ((node.get("text") or ""), (node.get("content-desc") or "")) and want not in (node.get("text") or "") and want not in (node.get("content-desc") or ""): continue
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    if x2 <= x1 or y2 <= y1: continue
    centre = ((x1 + x2) // 2, (y1 + y2) // 2)
    if best is None or (edit is False and centre[1] > best[1]): best = centre
    if edit: break
if best is None: sys.exit(1)
print(*best)' "$out/screen.new" "$1" "${2:-text}"
}

# Waits for the text $1 to show, then touches it.
tap() {
  local at=$1 where
  SECONDS=0
  until where=$(find_text "$at" "${2:-text}"); do
    [ "$SECONDS" -lt "$SCREEN_LIMIT" ] || fail "'$at' did not show within $SCREEN_LIMIT s"
    check_log "waiting for '$at'"
    sleep 1
  done
  device shell input tap $where
  echo "   touched '$at' at $where"
}

wait_text() {
  SECONDS=0
  until find_text "$1" > /dev/null; do
    [ "$SECONDS" -lt "$SCREEN_LIMIT" ] || fail "'$1' did not show within $SCREEN_LIMIT s"
    check_log "waiting for '$1'"
    sleep 1
  done
}

# "red", "blue" or "none": which colour fills a good part of the screen, the image of the video being the biggest thing on it.
colour() {
  device exec-out screencap | python3 -I -c '
import struct, sys
raw = sys.stdin.buffer.read()
if len(raw) < 12: sys.exit()
width, height = struct.unpack("<II", raw[:8])
base = len(raw) - width * height * 4
red = blue = total = 0
for y in range(0, height, 16):
    row = base + y * width * 4
    for x in range(0, width, 16):
        r, g, b = raw[row + x * 4:row + x * 4 + 3]
        total += 1
        if r > 150 and g < 90 and b < 90: red += 1
        elif b > 150 and r < 90 and g < 90: blue += 1
print("red" if red > total * 0.05 and blue < total * 0.02 else "blue" if blue > total * 0.05 and red < total * 0.02 else "none")'
}

await_colour() {
  SECONDS=0
  local seen=
  until seen=$(colour) && [ "$seen" = "$1" ]; do
    [ "$SECONDS" -lt "$SCREEN_LIMIT" ] || fail "The $1 picture was not shown within $SCREEN_LIMIT s, last: ${seen:-none}"
    check_log "waiting for the $1 picture"
    sleep 1
  done
}

# The app holds nothing: for $QUIET seconds, after $GIVE_BACK, no connection held and none opened.
await_quiet() {
  mark "quiet-$1"
  sleep "$GIVE_BACK"
  mark "silence-$1"
  sleep "$QUIET"
  read -r opened most end <<< "$(since "silence-$1")"
  echo "   $1: in $QUIET s of silence, $opened opened, $end held"
  [ "$opened" = 0 ] && [ "$end" = 0 ] || fail "$1: the app still used the stream ($opened opened, $end held)"
}

# One at most, at any time of the step.
await_one() {
  read -r opened most end <<< "$(since "$1")"
  echo "   $1: $opened opened, at most $most streams held at once"
  [ "$most" -le 1 ] || fail "$1: $most streams held at once"
}

# The APK of the phone, for the emulator (x86), reduced by R8 as the published one will be.
./gradlew :app-mobile:assembleReduced -Pqorvel.mobileEmulator --console=plain || fail "The phone app was not built"
phone_apk=$(ls app-mobile/build/outputs/apk/reduced/*x86*.apk 2> /dev/null | head -1)
[ -n "$phone_apk" ] || fail "No x86 APK of the phone app"
ls -l "$phone_apk"

# A phone's window on a screen of a television.
device shell wm size 1080x2340
device shell wm density 420
device shell settings put global window_animation_scale 0
device shell settings put global transition_animation_scale 0
device shell settings put global animator_duration_scale 0

timeout 180 adb install -r "$phone_apk" < /dev/null > "$out/install.txt" 2>&1
grep -q '^Success' "$out/install.txt" || { cat "$out/install.txt"; fail "The APK was not installed"; }
device shell dumpsys package "$PACKAGE" | grep -E "versionName|versionCode" | head -3

mark start
timeout "$SCREEN_LIMIT" adb shell am start -W -n "$ACTIVITY" < /dev/null
wait_text "Add a source"
check_log "start"
shot start "The app starts and asks for a source"

tap "Add a source"
wait_text "Load"
tap "M3U link"
tap "" edit
device shell input text "http://10.0.2.2:$PORT/list.m3u"
sleep 1
# The keyboard, if one shows, covers the button.
device shell dumpsys input_method | grep -q 'mInputShown=true' && device shell input keyevent KEYCODE_BACK
shot form "The address is typed"
tap "Load"
wait_text "See the channels"
check_log "list imported"
shot added "The list is imported"

mark channels
tap "See the channels"
sleep 1
tap "TV"
await_colour blue
check_log "first picture"
shot blue "The first channel plays: blue, over HLS"
await_one channels

mark red
tap "Red channel"
await_colour red
shot red "The channel is changed: red, over TS"
await_one red
sleep 6

mark blue-again
tap "Blue channel"
await_colour blue
shot blue-again "Back to the blue channel"
await_one blue-again
sleep 6

# The back key from the live screen leaves the app: it must hold nothing, and start again cleanly.
mark back
device shell input keyevent KEYCODE_BACK
sleep 2
shot back "The back key leaves the live screen"
await_quiet back
mark again
timeout "$SCREEN_LIMIT" adb shell am start -W -n "$ACTIVITY" < /dev/null
await_colour blue
shot again "The app starts again and plays the channel it had"
await_one again
sleep 6

# A rotation is a change of the size of the window; the activity is not recreated (configChanges), the channel is not opened again.
mark rotate
device shell wm size 2340x1080
sleep 4
await_colour blue
shot landscape "The window turned to landscape: the same picture, in the side-by-side layout"
device shell wm size 1080x2340
sleep 4
await_colour blue
shot portrait "And back to portrait"
await_one rotate
sleep 6

mark screen-off
device shell input keyevent KEYCODE_SLEEP
await_quiet screen-off
mark screen-on
device shell input keyevent KEYCODE_WAKEUP
device shell wm dismiss-keyguard
device shell input keyevent KEYCODE_MENU
await_colour blue
shot screen-on "The screen is back on: the picture plays again"
await_one screen-on
sleep 6

mark behind
device shell input keyevent KEYCODE_HOME
await_quiet behind
shot behind "The app is behind: nothing is held"
mark front
timeout "$SCREEN_LIMIT" adb shell am start -W -n "$ACTIVITY" < /dev/null
await_colour blue
shot front "The app is brought back to the front: the picture plays again"
await_one front

check_log "at the end"
summary
echo "The reduced phone app starts, imports a list, plays HLS and TS, and holds nothing when it is left, off or behind"
