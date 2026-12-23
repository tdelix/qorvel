# Read by try-mobile-app.sh once the blue channel plays on the entry of the TV, and left the same way: the guide, the search and a reminder,
# over the guide of stream-proxy.py. One stream at most, whatever the screen, and none asked of the provider by the grid nor by the search.

# The small picture of the guide is of the colour $1. It is a fiftieth of the screen, less where the emulator leaves room around the phone: too little for the reading of the live screen.
await_guide_colour() {
  SECONDS=0
  until device exec-out screencap | python3 -I -c '
import struct, sys
raw = sys.stdin.buffer.read()
width, height = struct.unpack("<II", raw[:8])
base = len(raw) - width * height * 4
red = blue = total = 0
for y in range(0, height, 8):
    row = base + y * width * 4
    for x in range(0, width, 8):
        r, g, b = raw[row + x * 4:row + x * 4 + 3]
        total += 1
        if r > 150 and g < 90 and b < 90: red += 1
        elif b > 150 and r < 90 and g < 90: blue += 1
same, other = (red, blue) if sys.argv[1] == "red" else (blue, red)
print(f"   {100 * same / total:.2f} % {sys.argv[1]}, {100 * other / total:.2f} % of the other colour")
sys.exit(0 if same > total * 0.004 and other < total * 0.002 else 1)' "$1"; do
    [ "$SECONDS" -lt "$SCREEN_LIMIT" ] || fail "The guide does not show the $1 picture"
    check_log "waiting for the $1 picture in the guide"
    sleep 2
  done
}

# What the app asked of the provider since the mark $1, the pieces of the streams left out.
asked_since() {
  sed -n "/ mark $1\$/,\$p" "$out/connections.txt" | grep -E ' request [0-9]+ (list|guide) ' || true
}

mark guide
tap "Guide" exact
wait_text "Journal des régions"
await_guide_colour blue
check_log "the guide"
shot guide "The guide: the grid, and the picture that plays on"
device shell input swipe 900 1400 300 1400 400
sleep 2
shot guide-later "The hours went by under the finger"
device shell input swipe 300 1400 900 1400 400
await_one guide
[ -z "$(asked_since guide)" ] || fail "The guide asked the provider: $(asked_since guide)"

mark guide-watch
tap "La Grande"
await_guide_colour red
shot guide-red "A channel touched in the guide plays there"
await_one guide-watch
sleep 6

# Back closes the sheet, then the guide.
tap "Journal des régions"
wait_text "Close"
shot sheet "The sheet of a programme"
device shell input keyevent KEYCODE_BACK
sleep 1
find_text "Close" > /dev/null && fail "Back did not close the sheet"
find_text "Settings" > /dev/null || fail "Back left the app from the sheet"

# A programme of the red channel an hour from now is to be told; the blue one is watched meanwhile.
mark reminder
device shell input swipe 1000 1400 200 1400 400
sleep 1
tap "Soirée des territoires"
wait_text "Remind me"
tap "Remind me"
sleep 1
shot reminder-set "The reminder is set"
device shell input keyevent KEYCODE_BACK

mark search
# An emulator has the keys of a computer: the keyboard of the screen is asked for all the same.
device shell settings put secure show_ime_with_hard_keyboard 1
tap "Search" exact
sleep 2
tap "" edit
sleep 2
device shell input text "canal"
wait_text "Canal Bleu"
shot search "The search, with the keyboard"
device shell dumpsys input_method | grep -q 'mInputShown=true' || fail "The keyboard does not show over the search"
field=$(find_text "" edit | cut -d' ' -f2)
echo "   the keyboard shows, the field is at $field"
# The window ends at 1440 there, the keyboard starts at half of it.
[ -n "$field" ] && [ "$field" -lt 1100 ] || fail "The field of the search is under the keyboard"
device shell input keyevent KEYCODE_BACK
sleep 1
tap "Canal Bleu"
await_colour blue
shot search-watch "The channel found plays on its screen"
await_one search
[ -z "$(asked_since search)" ] || fail "The search asked the provider: $(asked_since search)"
sleep 6

mark reminder-due
tap "Guide" exact
wait_text "Journal des régions"
device shell settings put global auto_time 0
device shell "su 0 date \$(date -d @\$((\$(date +%s) + 3660)) +%m%d%H%M%Y.%S)" > /dev/null
wait_text "Ignore"
shot reminder "The reminder over the guide, the picture under it"
sleep 1
tap "Watch" exact
await_colour red
shot reminder-watch "Its channel plays on its screen"
await_one reminder-due
device shell "su 0 date \$(date -d @\$((\$(date +%s) - 3660)) +%m%d%H%M%Y.%S)" > /dev/null
device shell settings put global auto_time 1
sleep 6
tap "Previous channel"
await_colour blue
sleep 6

[ -n "$has_small_window" ] || return 0

mark guide-small
tap "Guide" exact
await_guide_colour blue
device shell input keyevent KEYCODE_HOME
sleep 5
device shell am stack list | grep -q "WindowingMode=pinned" || fail "Left from the guide while it plays: no small window"
shot guide-small "Left from the guide: the picture alone in the small window"
timeout "$SCREEN_LIMIT" adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$ACTIVITY" < /dev/null
wait_text "Journal des régions"
await_guide_colour blue
shot guide-again "The guide as it was"
await_one guide-small
sleep 6

mark search-left
tap "Search" exact
sleep 2
device shell input keyevent KEYCODE_HOME
await_quiet search-left
shot search-left "Left from the search, which shows no picture: nothing plays"
timeout "$SCREEN_LIMIT" adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$ACTIVITY" < /dev/null
tap "TV" exact
await_colour blue
await_one search-left
sleep 6
