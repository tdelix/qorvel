# Read by try-mobile-app.sh on an emulator of Android 8 or later, once the blue channel plays: the app is left while it plays, and its picture
# goes on in the small window of the system. The rules are those of the rest: one stream at most, none once the window is closed, the
# screen off, or the app left by Back or paused.

# "small x1 y1 x2 y2" or "large x1 y1 x2 y2": how the system holds the app and where; nothing when it does not show it.
held() {
  device shell am stack list | tr -d '\r' | python3 -I -c '
import re, sys
mode = None
blocks, block = [], []
for line in sys.stdin:
    if re.match(r"\s*RootTask |\s*Stack ", line): block = []; blocks.append(block)
    block.append(line)
for block in blocks:
    text = "".join(block)
    task = re.search(r"taskId=\d+: " + re.escape(sys.argv[1]) + r"/\S* bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\].*visible=true", text)
    if task: print("small" if "WindowingMode=pinned" in text else "large", *task.groups()); break' "$PACKAGE"
}

await_held() {
  SECONDS=0
  until [ "$(held | cut -d' ' -f1)" = "$1" ]; do
    [ "$SECONDS" -lt 20 ] || fail "$2: the app should be $1, it is: $(held)"
    sleep 1
  done
}

# The app is behind for good: no small window, for five seconds.
never_small() {
  local try
  for try in 1 2 3 4 5; do
    [ "$(held | cut -d' ' -f1)" != small ] || fail "$1: the small window is there"
    sleep 1
  done
}

# The small window holds nothing but the colour $1, black around it at most, in the proportions of the picture (square, or 3:4 as the decoder of some emulators gives it).
check_small() {
  SECONDS=0
  until device exec-out screencap | python3 -I -c '
import struct, sys
raw = sys.stdin.buffer.read()
width, height = struct.unpack("<II", raw[:8])
base = len(raw) - width * height * 4
want, (x1, y1, x2, y2) = sys.argv[1], map(int, sys.argv[2:6])
same = other = total = 0
# Its corners are round: read a little inside.
for y in range(y1 + 12, y2 - 12, 4):
    for x in range(x1 + 12, x2 - 12, 4):
        at = base + (y * width + x) * 4
        r, g, b = raw[at:at + 3]
        total += 1
        if (r if want == "red" else b) > 150 and g < 90 and (b if want == "red" else r) < 90: same += 1
        elif max(r, g, b) > 24: other += 1
shape = (x2 - x1) / (y2 - y1)
print(f"   small window {x2 - x1}x{y2 - y1}: {100 * same / total:.0f} % {want}, {100 * other / total:.1f} % of something else")
sys.exit(0 if same > total * 0.9 and other < total * 0.03 and min(abs(shape - 3 / 4), abs(shape - 1)) < 0.05 else 1)' "$1" $(held | cut -d' ' -f2-); do
    [ "$SECONDS" -lt 60 ] || fail "The small window does not show the $1 picture alone"
    sleep 2
  done
}

go_home() { device shell input keyevent KEYCODE_HOME; }
open_app() { timeout "$SCREEN_LIMIT" adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$ACTIVITY" < /dev/null; }

mark small
go_home
await_held small "left while it plays"
check_small blue
shot small "Left while it plays: the picture goes on in the small window"
sleep 15
await_one small

# A touch on the window shows its command, drawn by the system. Where this reader does not see it, it is said, not taken for a success.
mark small-pause
read -r _ x1 y1 x2 y2 <<< "$(held)"
device shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
sleep 1
shot small-commands "The command of the small window"
if find_text "Pause" > /dev/null; then
  find_text "Next channel" > /dev/null && fail "The small window still changes the channel"
else
  echo "   NOT PROVED: the command of the small window could not be read (see the picture)"
fi
await_one small-pause
sleep 6

mark small-back
open_app
await_held large "brought back"
wait_text "Settings"
shot small-back "Back in the app: the screen of before"
await_one small-back
sleep 6

mark small-fullscreen
tap "Fullscreen"
sleep 3
go_home
await_held small "left in fullscreen"
open_app
await_held large "brought back in fullscreen"
sleep 3
find_text "Settings" > /dev/null && fail "The fullscreen was not found again"
shot small-fullscreen "The fullscreen is found again"
device shell input keyevent KEYCODE_BACK
wait_text "Settings"
await_one small-fullscreen
sleep 6

device shell "su 0 sh -c 'echo try-mobile > /sys/power/wake_lock'"
mark small-off
go_home
await_held small "before the screen goes off"
device shell input keyevent KEYCODE_SLEEP
await_quiet small-off
# A list that is late, which the app would wait for as it opens, does not hold the picture of the small window back.
is_late=
make_list_late "the small window waits for nothing" && is_late=1
touch "$out/hold-list"
mark small-on
wake_up
sleep 10
echo "   the screen back on, the app is: $(held)"
if [ "$(held | cut -d' ' -f1)" = small ]; then
  first=$(asked_for small-on | awk '$2 == "stream" { print $1; exit }')
  echo "   its channel was asked for ${first:-never} s after the screen${is_late:+, a list being late}"
  awk "BEGIN { exit !(${first:-99} < 6) }" || fail "The small window waits before its picture"
  asked_for small-on | grep ' list ' && fail "The list is refreshed beside the small window"
  check_small blue
else
  echo "   NOT PROVED: the small window is not there once the screen is back on"
fi
rm -f "$out/hold-list"
shot small-on "The screen back on after the small window"
await_one small-on
sleep 6

# Dragged down to the cross of the system.
open_app
await_held large "before the window is closed"
wait_text "Settings"
sleep 6
go_home
await_held small "before it is closed"
mark small-closed
read -r _ x1 y1 x2 y2 <<< "$(held)"
device shell input swipe $(((x1 + x2) / 2)) $(((y1 + y2) / 2)) 540 2200 1500
sleep 2
never_small "closed"
await_quiet small-closed
shot small-closed "The window closed: nothing plays"

mark paused
open_app
wait_text "Settings"
sleep 6
tap "Pause"
go_home
never_small "left while paused"
await_quiet paused
shot paused "Left while paused: no window, nothing plays"

mark paused-off
open_app
wait_text "Settings"
device shell input keyevent KEYCODE_SLEEP
await_quiet paused-off
mark paused-on
wake_up
play_found_paused paused-on "The screen back on: the channel is still paused"
await_one paused-on
sleep 6

# From a channel that plays: no window opens over one that does not, whatever leaves the app.
mark back-key
device shell input keyevent KEYCODE_BACK
never_small "left by Back"
await_quiet back-key
shot back-key "Left by Back: no window, nothing plays"
