# Read by try-mobile-app.sh once the blue channel plays on the entry of the TV, and left the same way: the interface is changed while a channel plays,
# from that of a phone to that of the TV, and back while the TV plays. What the app has is there on both, each time in another process, and at no
# moment are two streams open: neither within a process, nor from the end of the one to the start of the next. Then the same through the settings:
# the interface chosen there is kept, given back, left without an answer in front and behind another app, and stopped while it asks.

app_process() { device shell pidof "$PACKAGE" | tr -d '\r'; }

# The activity in front, by its class.
front_activity() { device shell dumpsys activity activities | tr -d '\r' | grep -E 'm?ResumedActivity' | grep -oE "$PACKAGE/[A-Za-z0-9_.]+" | head -1 | sed "s|^$PACKAGE/||; s|^\\.|$PACKAGE.|"; }

# The app was told of the interface $1: the activity $2 is in front, in another process than $3, and the one that opened it is gone.
await_restart() {
  local now= front=
  SECONDS=0
  until now=$(app_process) && [ -n "$now" ] && [ "$now" != "$3" ] && front=$(front_activity) && [ "$front" = "$2" ]; do
    [ "$SECONDS" -lt "$SCREEN_LIMIT" ] || fail "The app did not start again on the interface $1: process ${now:-none} after $3, ${front:-no activity} in front"
    ! grep -aqE "AndroidRuntime: Process: $PACKAGE[,:]" "$out/logcat.txt" || check_log "changing the interface to $1"
    sleep 1
  done
  echo "   the interface $1: process $now after $3, $front in front, within $SECONDS s"
  sleep 2
  [ -z "$(device shell pidof "$PACKAGE:restart" | tr -d '\r')" ] || fail "The process that opens the app anew stays"
}

# A channel counts as watched after five seconds in one go. The red one does where it plays on; where it stops after four, for each start of it,
# the last channel watched is still the blue one, which played before.
watched="La Grande" watched_colour=red
[ -n "$has_small_window" ] || { watched="Canal Bleu" watched_colour=blue; }

# Its stream is one connection for as long as it lasts: the one that must be closed.
choose "La Grande"
await_colour red
sleep 6

mark to-tv
former=$(app_process)
force_interface tv || fail "The interface of the TV could not be asked for"
await_restart tv "$PACKAGE.tv.MainActivity" "$former"
device shell wm size reset
device shell wm density reset
# The source of the phone is there, and the channel it watched last: the TV opens on it.
wait_text "$watched"
await_colour "$watched_colour"
check_log "the interface of the TV"
shot restart-tv "The interface of the TV, on the channel that was watched"
await_one to-tv
sleep 6

mark to-touch
former=$(app_process)
device shell wm size 1080x2340
device shell wm density 420
sleep 2
force_interface touch || fail "The interface of a phone could not be asked for"
await_restart touch "$PACKAGE.mobile.MainActivity" "$former"
wait_text "Settings"
await_colour "$watched_colour"
shot restart-touch "And back, on the channel that was watched"
await_one to-touch

# From here the interface is the one the settings are told, as on any device: nothing is forced.
TV_ACTIVITY=$PACKAGE.tv.MainActivity TOUCH_ACTIVITY=$PACKAGE.mobile.MainActivity
TV_CHOICE="For the remote, from a distance." TOUCH_CHOICE="For the finger, close up." GO_BACK="Go back to the phone and tablet interface"

open_app() { timeout "$SCREEN_LIMIT" adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$ACTIVITY" < /dev/null; }

# The interface $2 is chosen in the settings of a phone, whose activity $3 then opens. The step is $1.
choose_interface() {
  tap "Settings" exact
  tap "Appearance" exact
  tap "Interface" exact
  wait_text "$2"
  shot "$1-choice" "The interfaces the settings offer"
  mark "$1"
  former=$(app_process)
  tap "$2"
  await_restart "$1" "$3" "$former"
}

# While the question of the step $1 is on the screen, nothing plays behind it.
nothing_plays() {
  shot "$1-question" "The question of the interface just opened"
  read -r opened most idle streams all <<< "$(since "$1")"
  echo "   $1: $streams stream connections open behind the question"
  [ "$streams" = 0 ] || fail "$1: a channel plays behind the question"
}

device shell settings delete global qorvel_interface
# The TV asks for a screen held sideways. Nothing tells an emulator that it is held upright again, as the sensor of a phone does: it is told
# each time, as what reads the screen writes down the way it was held.
turns=$(device shell settings get system accelerometer_rotation | tr -d '\r')
upright() {
  device shell settings put system accelerometer_rotation 0
  device shell settings put system user_rotation 0
  sleep 2
}
sleep 6
choose_interface keep-touch "$TOUCH_CHOICE" "$TOUCH_ACTIVITY"
nothing_plays keep-touch
tap "Keep" exact
SECONDS=0
while find_text "Keep" exact > /dev/null; do
  [ "$SECONDS" -lt 20 ] || fail "The question stays once it is answered"
  sleep 1
done
# Longer than the time of the question: what is kept stays.
sleep 15
[ "$(front_activity)" = "$TOUCH_ACTIVITY" ] || fail "The interface that was kept is gone"
shot keep-touch "Kept: the interface of a phone"
tap "TV" exact
await_colour "$watched_colour"
await_one keep-touch
sleep 6

choose_interface go-back "$TV_CHOICE" "$TV_ACTIVITY"
nothing_plays go-back
former=$(app_process)
tap "$GO_BACK"
await_restart go-back "$TOUCH_ACTIVITY" "$former"
upright
await_colour "$watched_colour"
shot go-back "Given back by a finger: the interface of a phone"
await_one go-back
sleep 6

choose_interface no-answer "$TV_CHOICE" "$TV_ACTIVITY"
former=$(app_process)
nothing_plays no-answer
await_restart no-answer "$TOUCH_ACTIVITY" "$former"
upright
await_colour "$watched_colour"
shot no-answer "Without an answer: the interface of a phone"
await_one no-answer
sleep 6

# The app is stopped while it asks: the trial is over.
choose_interface stopped "$TV_CHOICE" "$TV_ACTIVITY"
nothing_plays stopped
former=$(app_process)
[ -n "$former" ] && [ "$(front_activity)" = "$TV_ACTIVITY" ] || fail "The app was not asking any more when it was to be stopped"
device shell am force-stop "$PACKAGE"
sleep 2
open_app
await_restart stopped "$TOUCH_ACTIVITY" "$former"
upright
await_colour "$watched_colour"
shot stopped "Stopped while it asked: the interface of a phone, and no question"
await_one stopped
sleep 6

# Behind another app at the end of the time: it ends, and no screen opens.
choose_interface behind-asked "$TV_CHOICE" "$TV_ACTIVITY"
nothing_plays behind-asked
device shell input keyevent KEYCODE_HOME
SECONDS=0
while [ -n "$(app_process)" ]; do
  [ "$SECONDS" -lt 40 ] || fail "The app stays once nobody answered it behind another"
  sleep 1
done
echo "   the app ended within $SECONDS s behind another"
sleep 5
[ -z "$(app_process)$(front_activity)" ] || fail "The app opened again over another"
read -r opened most idle streams all <<< "$(since behind-asked)"
[ "$all" = 0 ] || fail "The app ended and left $all connections open"
open_app
upright
wait_text "Settings"
[ "$(front_activity)" = "$TOUCH_ACTIVITY" ] || fail "The interface before the trial did not come back"
await_colour "$watched_colour"
await_one behind-asked
sleep 6

choose_interface keep-tv "$TV_CHOICE" "$TV_ACTIVITY"
nothing_plays keep-tv
tap "Keep" exact
await_colour "$watched_colour"
shot keep-tv "Kept: the interface of the TV, on the channel that was watched"
await_one keep-tv
sleep 6

# And back from the settings of the TV, by the remote: the list over the picture, the column of the groups, what is on its left, then its last entry, the settings, past its first one, the profile.
for way in LEFT LEFT LEFT UP UP CENTER; do device shell input keyevent "KEYCODE_DPAD_$way"; sleep 1; done
# The first section, where the remote is: the last ones are below the edge of the panel on so small a screen.
wait_text "Subtitles, language, stop, start"
# Playback, Organise, List and guide, then Appearance, whose third line is the interface.
for way in DOWN DOWN DOWN RIGHT DOWN DOWN CENTER; do device shell input keyevent "KEYCODE_DPAD_$way"; sleep 1; done
wait_text "$TOUCH_CHOICE"
shot from-tv-choice "The interfaces the settings of the TV offer"
mark from-tv
former=$(app_process)
device shell input keyevent KEYCODE_DPAD_DOWN
sleep 1
device shell input keyevent KEYCODE_DPAD_CENTER
await_restart from-tv "$TOUCH_ACTIVITY" "$former"
nothing_plays from-tv
upright
tap "Keep" exact
tap "TV" exact
await_colour "$watched_colour"
shot from-tv "The interface of a phone, chosen in the settings of the TV"
check_log "the interface chosen in the settings"
await_one from-tv
sleep 6

# As the rest of the script was started.
device shell settings put system accelerometer_rotation "${turns/null/1}"
force_interface touch || fail "The interface of a phone could not be asked for"
choose "Canal Bleu"
await_colour blue
sleep 6
