#!/usr/bin/env bash
# Uses the app, R8 reduced and on the interface of a phone, as a viewer would on the emulator that is already up, from the repository root: it starts, takes the
# address of a list, imports it, plays the blue channel (HLS), changes to the red one (TS) and back, leaves with the back key and starts
# again, changes the size of the window as a rotation does, switches the screen off, then puts the app behind, and leaves it while it waits
# for a list that is late. Every wait has a limit.
#
# It stands in for try-reduced-app.sh when the file .try-mobile is at the root: the builder of `gradle-ser5 --try-reduced` builds the app,
# which is the same one, and serves :test-streams:serveStreams on PORT. That APK is for x86: this script builds the one of another emulator.
#
# The rules of the streams are measured, not assumed: the app talks to the server of the streams through a relay
# (stream-proxy.py) that tells, at the moment it happens, which connection carries which request: the list, the guide, or a stream.
# At no moment may two connections that carried a stream be open together, and none may be open while the screen is off, the app is
# behind or the app is closed; then, what the download of the list left idle in the pool of the client is closed too. While the app is in
# front, that is measured on its own and shown.
#
# What is left, in app-tv/build/reduced (the folder the builder brings back): logcat.txt, one picture of the screen per step
# (NN-name.png), connections.txt (every event) and summary.txt (which app was tried, the count per step, and
# whether it passed).
set -u

PORT=${PORT:-8765}
# The app talks to this port: the relay, which forwards to the server on PORT.
PROXY=$((PORT + 100))
SCREEN_LIMIT=${SCREEN_LIMIT:-120}
# Seconds the app is given to give its connection back, then the quiet that must follow.
GIVE_BACK=${GIVE_BACK:-6}
QUIET=${QUIET:-12}
PACKAGE=io.github.zimbrel.qorvel
# The icon of the app opens the activity of the TV on every device, which leads to that of the phone.
ACTIVITY=$PACKAGE/$PACKAGE.tv.MainActivity

out=app-tv/build/reduced
rm -rf "$out"
mkdir -p "$out"
phone_apk=app-tv/build/outputs/apk/github/benchmark/app-tv-github-benchmark.apk

# Said first and last, passed or not: the interface of the TV is tried in the same place.
TRIED="Tried: the app on the interface of a phone ($PACKAGE)"
result=FAILED
echo "$TRIED" | tee "$out/summary.txt"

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

python3 -I .github/scripts/stream-proxy.py "$PROXY" "$PORT" "$out/connections.txt" &
sampler=$!
trap 'kill "$follower" $(pgrep -P "$follower") "$sampler" 2> /dev/null; echo "$TRIED, $result" | tee -a "$out/summary.txt"' EXIT
sleep 1

mark() { echo "$(date +%s.%N | cut -c1-14) mark $1" >> "$out/connections.txt"; }

# What the events say, replayed: for each step (from a mark to the next) the connections opened, the most connections that carried a stream
# at once, the most that carried none (the list, the guide: idle) at once, and at the end the streams and all that are open.
analyse() {
  python3 -I -c '
import sys
want = sys.argv[2] if len(sys.argv) > 2 else None
conns = {}
steps = [["start", 0, 0, 0, 0, 0]]
def counts():
    streams = sum(1 for carries in conns.values() if carries)
    return streams, len(conns) - streams
def reset(step):
    streams, idle = counts()
    step[2], step[3], step[4], step[5] = streams, idle, streams, len(conns)
for line in open(sys.argv[1]):
    parts = line.split()
    if len(parts) < 3: continue
    event, number = parts[1], parts[2]
    if event == "mark":
        steps.append([number, 0, 0, 0, 0, 0]); reset(steps[-1]); continue
    step = steps[-1]
    if event == "opened": conns[number] = False; step[1] += 1
    elif event == "request" and parts[3] == "stream": conns[number] = True
    elif event == "closed": conns.pop(number, None)
    else: continue
    streams, idle = counts()
    step[2] = max(step[2], streams); step[3] = max(step[3], idle); step[4] = streams; step[5] = len(conns)
if want:
    step = [s for s in steps if s[0] == want][-1]
    print(*step[1:])
else:
    print("step | connections opened | most stream connections at once | most idle (list, guide) at once | streams open at the end | all open at the end")
    for step in steps: print(" | ".join(str(x) for x in step))
    print("most stream connections open at once in the whole run:", max(step[2] for step in steps))
' "$out/connections.txt" "${1:-}"
}

summary() { { echo "$TRIED"; analyse; } | tee "$out/summary.txt"; }

# The numbers of a step: "opened most-streams most-idle streams-at-the-end all-at-the-end".
since() { analyse "$1"; }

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

began=$(date +%s)
steps=0
shot() {
  steps=$((steps + 1))
  local n
  n=$(printf '%02d' "$steps")
  device exec-out screencap -p > "$out/$n-$1.png" 2> /dev/null
  echo "$n. $2"
}

# The centre of what shows the text $1 (the lowest one, if several; what is written before what is
# only said, as the button of a line says its name too), "x y", or nothing. $2 "edit": the first field instead; "exact": the whole text; "said": only what
# is said, as a programme of the grid of the guide, whose title is written near the picture too while it is on.
# The button of a line, which says "Actions for" its name, is what shows that name for nobody but who asks for that button: its line may be cut, or gone from the screen.
find_text() {
  device exec-out 'rm -f /sdcard/screen.xml; uiautomator dump /sdcard/screen.xml > /dev/null 2>&1; cat /sdcard/screen.xml' > "$out/screen.new" 2> /dev/null
  python3 -I -c '
import re, sys, xml.etree.ElementTree as tree
try:
    root = tree.parse(sys.argv[1]).getroot()
except (OSError, tree.ParseError):
    sys.exit(1)
want, edit = sys.argv[2], sys.argv[3] == "edit"
ACTIONS = ("Actions for ", "Actions sur ")
best = None
rank = None
for node in root.iter("node"):
    if sys.argv[3] == "exact":
        if want not in (node.get("text"), node.get("content-desc")): continue
    elif sys.argv[3] == "said":
        if want not in (node.get("content-desc") or ""): continue
    elif edit:
        if not node.get("class", "").endswith("EditText"): continue
    else:
        if (node.get("content-desc") or "").startswith(ACTIONS) and not want.startswith("Actions "): continue
        if want not in ((node.get("text") or ""), (node.get("content-desc") or "")) and want not in (node.get("text") or "") and want not in (node.get("content-desc") or ""): continue
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    if x2 <= x1 or y2 <= y1: continue
    centre = ((x1 + x2) // 2, (y1 + y2) // 2)
    own = (want in (node.get("text") or ""), centre[1])
    if best is None or (edit is False and own > rank): best, rank = centre, own
    if edit: break
if best is None: sys.exit(1)
print(*best)' "$out/screen.new" "$1" "${2:-text}"
}

# Where the list is on the screen that was read last, "left top right bottom": the lowest thing that scrolls. The line of what plays, over it, does not.
# A list that shows whole does not scroll either: it is then where the buttons of its lines are.
list_box() {
  python3 -I -c '
import re, sys, xml.etree.ElementTree as tree
try: nodes = list(tree.parse(sys.argv[1]).getroot().iter("node"))
except (OSError, tree.ParseError): sys.exit(1)
box = lambda n: tuple(map(int, re.findall(r"\d+", n.get("bounds"))))
boxes = [box(n) for n in nodes if n.get("scrollable") == "true"]
if not boxes:
    lines = [box(n) for n in nodes if (n.get("content-desc") or "").startswith(("Actions for ", "Actions sur "))]
    if not lines: sys.exit(1)
    boxes = [(min(l[0] for l in lines), min(l[1] for l in lines), max(l[2] for l in lines), max(l[3] for l in lines))]
print(*max(boxes, key=lambda box: (box[3], box[2] - box[0])))' "$out/screen.new"
}

# To the beginning of the list. Begun inside it: above it, a finger moves nothing.
to_the_top() {
  local try x1 y1 x2 y2 x
  find_text "" > /dev/null
  read -r x1 y1 x2 y2 <<< "$(list_box)"
  [ -n "$y2" ] || fail "There is no list on the screen"
  x=$(((x1 + x2) / 2))
  for try in 1 2 3; do device shell input swipe "$x" $((y1 + 4)) "$x" $((y1 + 404)) 150; done
  sleep 1
}

# Scrolls the list from its beginning until $1 shows in it, whole or not, then says where, as find_text. The list may be lower than a line: each time by less
# than what it shows (the finger moves 21 px before the list does), so that nothing is passed over, until the height of two lines changes nothing: less may
# stay inside one line, of which the same is seen.
bring() {
  local where last= still=0 unread=0 x1 y1 x2 y2 x step
  to_the_top
  while true; do
    where=$(find_text "$1")
    read -r x1 y1 x2 y2 <<< "$(list_box)"
    if [ -z "$y2" ]; then
      [ $((unread += 1)) -lt 10 ] || return 1
      sleep 1
      continue
    fi
    # Not what is said of the channel that plays, over the list.
    if [ -n "$where" ] && [ "${where#* }" -ge "$y1" ] && [ "${where#* }" -lt "$y2" ]; then echo "$where"; return; fi
    if [ "$(md5sum < "$out/screen.new")" = "$last" ]; then still=$((still + 1)); else still=0; fi
    x=$(((x1 + x2) / 2)) step=$(((y2 - y1) / 2))
    [ "$step" -ge 90 ] || step=90
    [ "$step" -le $((y2 - y1 + 15)) ] || step=$((y2 - y1 + 15))
    [ "$still" -lt 2 ] || [ $((still * (step - 21))) -lt 264 ] || return 1
    last=$(md5sum < "$out/screen.new")
    device shell input swipe "$x" $((y2 - 4)) "$x" $((y2 - 4 - step)) 600
    sleep 1
  done
}

# The titles $2 (one per line) all show in the list, which is scrolled to its end from its beginning, and nothing on the way is a code
# instead of a name. The groups are all closed.
check_titles() {
  local try
  rm -f "$out"/titles-*.xml
  to_the_top
  for try in $(seq 9); do
    find_text "" > /dev/null
    cp "$out/screen.new" "$out/titles-$try.xml"
    device shell input swipe 540 1250 540 1050 600
    sleep 1
  done
  python3 -I -c '
import re, sys, xml.etree.ElementTree as tree
want, seen = sys.argv[1].split("\n"), []
for name in sys.argv[2:]:
    try: nodes = tree.parse(name).getroot().iter("node")
    except tree.ParseError: continue
    for node in nodes:
        for text in (node.get("text"), node.get("content-desc")):
            if text and text not in seen: seen.append(text)
codes = [t for t in seen if re.search(r"^(country|theme|country_theme|group|personal_group|channel|favourites|recent)(/|$)|%2F|\bnull\b|^@", t)]
missing = [t for t in want if t not in seen]
print("   groups read: " + ", ".join(t for t in seen if t in want))
if missing or codes: print("   missing:", missing, "codes:", codes, "seen:", seen); sys.exit(1)' "$2" "$out"/titles-*.xml || fail "$1: the groups are not called what they should be"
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

# Touches the line of the channel $1 in the list, brought into it: on this screen the list shows less than a line at a time.
choose() {
  local where
  where=$(bring "$1") || fail "'$1' is not in the list"
  device shell input tap $where
  echo "   touched '$1' in the list at $where"
}

# Has the list grouped by $3 from its first line, which says $1 to a screen reader and shows $2 before what is in use: it opens the ways there are.
# That line has no button of its own: list_box leaves it out of a list that shows whole, so bring would not find it.
rank_by() {
  to_the_top
  tap "$1"
  tap "$3" exact
  wait_text "$2$3"
  sleep 1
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

# The background of the app shows around the picture: on the older versions of Android, the view of the picture can clear what was drawn
# before it, and leave black where the background and the menu were.
check_background() {
  device exec-out screencap | python3 -I -c '
import struct, sys
raw = sys.stdin.buffer.read()
width, height = struct.unpack("<II", raw[:8])
base = len(raw) - width * height * 4
seen = total = 0
for y in range(0, height, 8):
    row = base + y * width * 4
    for x in range(0, width, 8):
        total += 1
        if all(abs(a - b) <= 1 for a, b in zip(raw[row + x * 4:row + x * 4 + 3], (11, 21, 36))): seen += 1
print(f"   the background shows on {100 * seen / total:.1f} % of the screen")
sys.exit(0 if seen > total * 0.005 else 1)' || fail "$1: the background of the app is not drawn around the picture"
}

# The picture of the window $2 x $3 in fullscreen, $4 (blue without it): it touches both edges of its long way, all the rest is black, and the top of the window
# holds none of the signs of the system. A message over the picture is let through. Tried for a minute: one that failed hides more.
check_fullscreen() {
  SECONDS=0
  until device exec-out screencap | python3 -I -c '
import struct, sys
raw = sys.stdin.buffer.read()
width, height = struct.unpack("<II", raw[:8])
base = len(raw) - width * height * 4
w, h, red = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3] == "red"
scale = min(width / w, height / h)
w, h = int(w * scale), int(h * scale)
left, top = (width - w) // 2, (height - h) // 2
seen_x, seen_y, other, signs, total = [], [], 0, 0, 0
for y in range(top + 2, top + h - 2, 4):
    for x in range(left + 2, left + w - 2, 4):
        at = base + (y * width + x) * 4
        r, g, b = raw[at:at + 3]
        total += 1
        if (r if red else b) > 150 and (b if red else r) < 90 and g < 90: seen_x.append(x); seen_y.append(y)
        elif max(r, g, b) > 8:
            other += 1
            if y < top + h * 0.03: signs += 1
wide = (max(seen_x) - min(seen_x)) / w if seen_x else 0
high = (max(seen_y) - min(seen_y)) / h if seen_y else 0
print(f"   picture over {100 * wide:.0f} % of the width and {100 * high:.0f} % of the height, {100 * other / total:.1f} % neither picture nor black, {signs} points at the top")
sys.exit(0 if max(wide, high) > 0.97 and other < total * 0.03 and signs == 0 else 1)' "$2" "$3" "${4:-blue}"; do
    [ "$SECONDS" -lt 60 ] || fail "$1: the picture does not have the window to itself"
    sleep 2
  done
  # What the screen reader is told of: the menu is not there either.
  find_text "Settings" > /dev/null && fail "$1: the menu is still there"
  grep -q "package=\"$PACKAGE\"" "$out/screen.new" || fail "$1: the screen could not be read"
}

# The channels over the picture of a window held sideways. They are found with the controls away, as a screen reader finds them.
open_drawer() {
  SECONDS=0
  until find_text "Settings" > /dev/null; do
    [ "$SECONDS" -lt "$SCREEN_LIMIT" ] || fail "The drawer of the channels could not be opened"
    # The first touch shows the controls, the next one is on their button, at the same place.
    tap "Channels" exact
    sleep 1
  done
}

# The list, that of each source, was last read two months ago, as far as the app knows, whose database is written under it as another of its connections would.
# Fails where the emulator has nothing to write it with.
make_list_late() {
  local late
  late=$(device shell "su 0 sqlite3 /data/data/$PACKAGE/databases/qorvel.db 'UPDATE source SET last_checked_at = last_checked_at - 5184000000, last_refreshed_at = last_refreshed_at - 5184000000; SELECT changes();'" 2>&1 | tr -d '\r' | tail -1)
  [ "$late" -ge 1 ] 2> /dev/null || { echo "   NOT PROVED: $1, the list could not be made late: ${late:-no answer}"; return 1; }
}

# What was asked for since the mark $1, "seconds kind path" a line, the seconds from the mark.
asked_for() {
  python3 -I -c '
import sys
start = None
for line in open(sys.argv[1]):
    parts = line.split()
    if parts[1:3] == ["mark", sys.argv[2]]: start = float(parts[0])
    elif start and parts[1] == "request": print(f"{float(parts[0]) - start:.1f}", parts[3], parts[4])' "$out/connections.txt" "$1"
}

# How many times one opening of the red channel asked for it since the mark $1. The stream lasts four seconds, then is asked for again: what
# is asked within two of the first is for one opening. That is more than once here: the server gives the stream a length, as to a file, and
# the player goes back to its beginning to know how long it lasts. A live has none.
asked_at_once() { asked_for "$1" | awk '$2 == "stream" && $3 ~ /ts-red/ { first = first == "" ? $1 : first; if ($1 - first < 2) n++ } END { print n + 0 }'; }

# Awake or Asleep, or nothing when the device does not answer: a silence is not a screen that is off.
wakefulness() { device shell dumpsys power | tr -d '\r' | sed -n 's/^ *mWakefulness=//p' | head -1; }

wake_up() {
  device shell input keyevent KEYCODE_WAKEUP
  device shell wm dismiss-keyguard
  device shell input keyevent KEYCODE_MENU
  local state
  state=$(wakefulness)
  [ "$state" = Awake ] || fail "The device did not wake up: ${state:-no answer}"
}

# Paused before the screen went off, the channel is found so by who looks and by a screen reader: nothing is asked for until it is played.
play_found_paused() {
  sleep 5
  asked_for "$1" | grep ' stream ' && fail "$1: the paused channel was asked for as the screen came back on"
  shot "$1" "$2"
  SECONDS=0
  until find_text "Play" exact > /dev/null; do
    if [ "$SECONDS" -ge 15 ]; then
      { device shell dumpsys window windows; device shell dumpsys activity top; } > "$out/windows.txt" 2> /dev/null
      fail "$1: a screen reader finds no button to play; the windows are in windows.txt"
    fi
    sleep 1
  done
  tap "Play" exact
  await_colour blue
}

# The system has nothing to run for the app: no service, no task, no alarm. That its process is still there says nothing.
no_task() {
  local services jobs alarms
  services=$(device shell dumpsys activity services "$PACKAGE" | tr -d '\r') || fail "$1: the services could not be read"
  jobs=$(device shell dumpsys jobscheduler | tr -d '\r') || fail "$1: the tasks could not be read"
  alarms=$(device shell dumpsys alarm | tr -d '\r') || fail "$1: the alarms could not be read"
  # Each says something of its own whatever the app does: nothing read is no proof.
  [ -n "$services" ] && [ -n "$jobs" ] && [ -n "$alarms" ] || fail "$1: the system did not tell what it runs"
  ! grep -F "ServiceRecord{" <<< "$services" | grep -F "$PACKAGE" || fail "$1: a service of the app is there"
  ! grep -E "JOB #[^ ]+" <<< "$jobs" | grep -F "$PACKAGE" || fail "$1: a task of the app is planned"
  ! grep -F "Alarm{" <<< "$alarms" | grep -F "$PACKAGE" || fail "$1: an alarm of the app is set"
  echo "   $1: no service, no task, no alarm"
}

# The app holds nothing: for $QUIET seconds, after $GIVE_BACK, no connection opened and none left open, be it an idle one of the list, and
# nothing the system would run for it.
await_quiet() {
  mark "quiet-$1"
  sleep "$GIVE_BACK"
  mark "silence-$1"
  sleep "$QUIET"
  read -r opened most idle streams all <<< "$(since "silence-$1")"
  echo "   $1: in $QUIET s of silence, $opened opened, $streams stream connections open, $all connections open (idle ones: $((all - streams)))"
  [ "$opened" = 0 ] && [ "$streams" = 0 ] || fail "$1: the app still used the stream ($opened opened, $streams stream connections open)"
  [ "$all" = 0 ] || fail "$1: the app left $all connections open"
  no_task "$1"
}

# Never two connections that carried a stream, at any moment of the step.
await_one() {
  read -r opened most idle streams all <<< "$(since "$1")"
  echo "   $1: $opened connections opened, at most $most stream connections at once, at most $idle idle ones (list, guide)"
  [ "$most" -le 1 ] || fail "$1: $most stream connections open at once"
}

# The APK for the emulator (x86, or x86_64 alone from Android 12 on), reduced by R8 as the published one.
abi=$(device shell getprop ro.product.cpu.abi | tr -d '\r')
echo "The emulator: Android $(device shell getprop ro.build.version.release | tr -d '\r'), API $(device shell getprop ro.build.version.sdk | tr -d '\r'), $abi"
[ "$abi" = x86 ] || ./gradlew :app-tv:assembleGithubBenchmark "-Pqorvel.emulatorAbi=$abi" --console=plain || fail "The app was not built for $abi"
python3 -I -c 'import sys, zipfile; sys.exit(0 if any(n.startswith(f"lib/{sys.argv[2]}/") for n in zipfile.ZipFile(sys.argv[1]).namelist()) else 1)' "$phone_apk" "$abi" \
  || fail "No $abi APK of the app"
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

# The small window of the system came with Android 8, and opens only while the picture moves: an emulator that has it plays streams that last.
has_small_window=
list=phone.m3u
[ "$(device shell getprop ro.build.version.sdk | tr -d '\r')" -lt 26 ] || { has_small_window=1; list=phone-long.m3u; }

. .github/scripts/force-interface.sh
force_interface touch || fail "The interface of a phone could not be asked for"

mark start
timeout "$SCREEN_LIMIT" adb shell am start -W -n "$ACTIVITY" < /dev/null
await_interface touch || fail "The interface of a phone was asked for and is not the one that opened"
wait_text "Add a source"
check_log "start"
shot start "The app starts and asks for a source"

tap "Add a source"
wait_text "Load"
tap "M3U link"
tap "" edit
device shell input text "http://10.0.2.2:$PROXY/$list"
sleep 1
# The keyboard, if one shows, covers the button.
device shell dumpsys input_method | grep -q 'mInputShown=true' && device shell input keyevent KEYCODE_BACK
sleep 2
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
check_background "portrait"
await_one channels

# The profiles are tried alone, when .try-profiles is at the root: the rest takes nearly all the time there is.
if [ -f .try-profiles ]; then
  . .github/scripts/try-profiles.sh
  check_log "at the end"
  summary
  result="passed, the profiles and who watches alone"
  exit 0
fi

# Where there is a small window, the guide, the search, an engine, a level, a movie and the change of the interface are tried before it, and nothing after: the rest is for the emulator of Android 7.
if [ -n "$has_small_window" ]; then
  sleep 6
  . .github/scripts/try-guide-search.sh
  . .github/scripts/try-movies.sh
  . .github/scripts/try-restart.sh
  . .github/scripts/try-small-window.sh
  check_log "at the end"
  summary
  echo "The reduced phone app goes on in the small window on one stream, and holds nothing once it is closed, off, paused or left"
  result="passed, the guide, the movies, the change of the interface and the small window alone"
  exit 0
fi

mark red
choose "La Grande"
await_colour red
shot red "The channel is changed: red, over TS"
await_one red
sleep 6

mark blue-again
choose "Canal Bleu"
await_colour blue
shot blue-again "Back to the blue channel"
await_one blue-again
sleep 6
. .github/scripts/try-guide-search.sh

# The fullscreen, over the programmes of a channel: Back gives the screen back as it was, then puts the programmes away, on one stream.
mark fullscreen
# The last button of a menu on the screen is the one of a channel: its group is above.
tap "Actions for"
tap "Programmes"
wait_text "Back"
tap "Fullscreen"
sleep 3
check_fullscreen "fullscreen upright" 1080 1440
shot fullscreen "The picture has the whole window, held upright"
device shell input keyevent KEYCODE_BACK
wait_text "Settings"
find_text "Back" > /dev/null || fail "The programmes are not back after the fullscreen"
check_background "after the fullscreen"
shot fullscreen-left "Back gives the menu, the bars and the programmes back"
device shell input keyevent KEYCODE_BACK
wait_text "Actions for"
shot programmes-left "Back puts the programmes away, the app stays"
device shell wm size 2340x1080
sleep 4
# Sideways the picture has the window by itself; its controls, shown by the turn, go after a few seconds.
sleep 6
check_fullscreen "sideways" 2340 1080
shot sideways "The picture has the whole window, held sideways, without asking for it"
# The drawer has the menu, and Back closes it alone.
open_drawer
shot drawer "The drawer of the channels, over the picture that goes on"
device shell input keyevent KEYCODE_BACK
sleep 1
find_text "Settings" > /dev/null && fail "Back did not close the drawer"
check_log "Back over the drawer"
check_fullscreen "after the drawer" 2340 1080
# A channel touched there plays over the whole window, the drawer gone; then back to the first one.
open_drawer
choose "La Grande"
check_fullscreen "another channel, sideways" 2340 1080 red
shot sideways-red "Another channel chosen in the drawer has the whole window"
open_drawer
choose "Canal Bleu"
check_fullscreen "back to the first channel, sideways" 2340 1080
device shell wm size 1080x2340
sleep 4
await_colour blue
await_one fullscreen
sleep 6

# The back key from the live screen leaves the app: it must hold nothing, and start again cleanly.
mark back
device shell input keyevent KEYCODE_BACK
sleep 2
await_quiet back
# After the wait: the launcher, never opened yet on a new emulator, takes a few seconds to draw over the app.
shot back "The back key leaves the live screen: another app is in front"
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
sleep 6
check_fullscreen "landscape" 2340 1080
shot landscape "The window turned to landscape: the same picture, over the whole window"
device shell wm size 1080x2340
sleep 4
await_colour blue
shot portrait "And back to portrait"
await_one rotate
sleep 6

# With its screen off, the emulator may suspend as a whole and leave adb without an answer. Its processor is kept running from here: the
# app is free to go on if it does not stop by itself, which asks more of it, not less.
device shell "su 0 sh -c 'echo try-mobile > /sys/power/wake_lock'"
device shell "su 0 cat /sys/power/wake_lock" | grep -q try-mobile || fail "The processor of the emulator could not be kept running"

mark screen-off
device shell input keyevent KEYCODE_SLEEP
await_quiet screen-off
mark screen-on
wake_up
await_colour blue
shot screen-on "The screen is back on: the picture plays again"
await_one screen-on
sleep 6

# The screen of the device: on while the channel plays, whatever its delay, and off once it is paused.
mark awake
screen_delay=$(device shell settings get system screen_off_timeout | tr -d '\r')
plugged=$(device shell settings get global stay_on_while_plugged_in | tr -d '\r')
device shell settings put global stay_on_while_plugged_in 0
device shell settings put system screen_off_timeout 10000
choose "La Grande"
await_colour red
choose "Canal Bleu"
await_colour blue
sleep 18
state=$(wakefulness)
[ "$state" = Awake ] || fail "The screen went off while the channel played: ${state:-no answer}"
echo "   18 s without a touch, for a delay of 10 s: the screen is on"
shot awake "The screen stays on while the channel plays"
tap "Pause"
sleep 25
state=$(wakefulness)
[ "$state" = Asleep ] || fail "The screen stays on while the channel is paused: ${state:-no answer}"
echo "   paused: the screen went off"
device shell settings put system screen_off_timeout "$screen_delay"
device shell settings put global stay_on_while_plugged_in "$plugged"
mark paused-on
wake_up
play_found_paused paused-on "The screen is back on: the channel is still paused"
await_one awake
sleep 6

# The groups of the list by their names, in the three rankings; more of them show where the texts are smaller.
mark titles
device shell wm density 200
sleep 3
rank_by "Group the channels" "Group: " "Theme"
check_titles "by theme" $'General\nSport\nNews\nKids\nMovies\nDocumentaries\nOther'
rank_by "Group the channels" "Group: " "Country + theme"
check_titles "by country and theme" $'France · General\nFrance · Sport\nBelgium · Kids\nGermany · Sport\nUnited Kingdom · Documentaries\nLATAM · Movies\nUnknown country · Other'
rank_by "Group the channels" "Group: " "Country"
check_titles "by country" $'France\nBelgium\nGermany\nUnited Kingdom\nLATAM\nUnknown country'
shot titles "The groups are called by their names in the three rankings"
device shell wm density 420
sleep 3
# Another ranking shuts every group: the one of the channels to choose is opened again.
choose "France"
await_one titles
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
sleep 6

# Left while the first channel waits for a list that is late, then opened again: nothing is held meanwhile, and the channel is taken once.
choose "La Grande"
await_colour red
sleep 6
device shell input keyevent KEYCODE_HOME
sleep 3
if make_list_late "left while the channel waits"; then
  touch "$out/hold-list"
  mark waits
  timeout "$SCREEN_LIMIT" adb shell am start -W -n "$ACTIVITY" < /dev/null
  SECONDS=0
  until asked_for waits | grep -q ' list '; do
    [ "$SECONDS" -lt 10 ] || fail "The list that is late was not asked for as the app opened"
    sleep 0.2
  done
  device shell input keyevent KEYCODE_HOME
  sleep 1
  asked_for waits | grep ' stream ' && fail "The channel did not wait for the list, or was asked for once the app was left"
  await_quiet left-waiting
  rm -f "$out/hold-list"
  asked_for waits | grep ' stream ' && fail "The channel was asked for with the app behind"
  mark reopened
  timeout "$SCREEN_LIMIT" adb shell am start -W -n "$ACTIVITY" < /dev/null
  await_colour red
  shot reopened "Left while the channel waited, and opened again: it plays"
  await_one reopened
  # A second opening would come after the first picture.
  sleep 2
  taken=$(asked_at_once reopened)
  once=$(asked_at_once red)
  lists=$(asked_for reopened | grep -c ' list ')
  echo "   opened again: the list asked for $lists time(s), the channel $taken time(s), as against $once for one opening of it"
  asked_for reopened | head -8 | sed 's/^/     /'
  [ "$once" -gt 0 ] && [ "$taken" = "$once" ] || fail "The channel was asked for $taken times, one opening of it takes $once"
  [ "$lists" = 1 ] || fail "The list was asked for $lists times"
else
  timeout "$SCREEN_LIMIT" adb shell am start -W -n "$ACTIVITY" < /dev/null
  await_colour red
fi
sleep 6
choose "Canal Bleu"
await_colour blue
sleep 6

. .github/scripts/try-movies.sh
. .github/scripts/try-restart.sh

# The same app in French: the whole system starts again in it.
# The app is left, then stopped before the system it runs on goes: what it would say as that dies is not of its own.
device shell input keyevent KEYCODE_HOME
sleep 3
device shell am force-stop "$PACKAGE"
device shell "su 0 sh -c 'setprop persist.sys.locale fr-FR; setprop sys.boot_completed 0; stop; start'"
SECONDS=0
until [ "$(device shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && device shell pm path "$PACKAGE" | grep -q package:; do
  [ "$SECONDS" -lt 180 ] || fail "The system did not start again in French"
  sleep 3
done
sleep 15
wake_up
mark french
timeout "$SCREEN_LIMIT" adb shell am start -W -n "$ACTIVITY" < /dev/null
await_colour blue
shot french-live "In French: the live"
# The app starts anew at the top of the list, where this screen shows the line of the group alone: its menu is another one.
choose $'Actions sur \xe2\x81\xa8Canal Bleu'
wait_text "Programmes"
shot french-menu "In French: the menu of a channel"
tap "Programmes"
wait_text "Retour"
shot french-programmes "In French: the programmes of a channel"
device shell input keyevent KEYCODE_BACK
device shell wm density 200
sleep 3
shot french-open "In French: the group of the channel open, with a long name and one without a name"
rank_by "Classer les chaînes" "Classer : " "Thème"
check_titles "by theme, in French" $'Généralistes\nSport\nInfos\nJeunesse\nCinéma\nDocumentaires\nAutres'
shot french-themes "In French: by theme"
rank_by "Classer les chaînes" "Classer : " "Pays + thème"
check_titles "by country and theme, in French" $'France · Généralistes\nBelgique · Jeunesse\nAllemagne · Sport\nLATAM · Cinéma\nPays inconnu · Autres'
shot french-both "In French: by country and theme"
rank_by "Classer les chaînes" "Classer : " "Pays"
check_titles "by country, in French" $'France\nBelgique\nAllemagne\nRoyaume-Uni\nLATAM\nPays inconnu'
shot french-countries "In French: by country"
tap "Réglages" exact
wait_text "Profils et sources"
shot french-settings "In French: the sections of the settings"
tap "Liste et guide" exact
wait_text "Regrouper les qualités"
find_text "Fournisseur" exact > /dev/null && fail "The mode of the groups is offered, and the list does not follow it"
shot french-groups "In French: how the list and the guide show the channels"
# In so wide a window the sections stay beside their page, which has no way back.
tap "Rangement" exact
wait_text "Chaînes sans guide"
tap "Chaînes sans guide" exact
sleep 2
shot french-gaps "In French: the channels without a guide"
await_one french

check_log "at the end"
summary
echo "The whole of it took $(($(date +%s) - began)) s"
echo "The reduced phone app starts, imports a list, plays HLS and TS, and holds nothing when it is left, off or behind"
result=passed
