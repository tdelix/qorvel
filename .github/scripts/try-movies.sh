# Read by try-mobile-app.sh once the blue channel plays on the entry of the TV, and left the same way: another engine for a channel, another
# rendering level while it plays, then a movie of a panel (stream-proxy.py) opened, left for another app and closed. One stream at most.

# How much code of its APK the app has in its memory, in MB. libVLC, about 30 MB of it, is loaded from the APK with the first stream it opens,
# and says nothing in the log.
code_in_memory() {
  device shell "su 0 cat /proc/$(device shell pidof "$PACKAGE" | tr -d '\r')/maps" | tr -d '\r' | python3 -I -c '
import sys
total = 0
for line in sys.stdin:
    parts = line.split()
    if len(parts) >= 6 and "x" in parts[1] and "/data/app/" in line and (".apk" in line or ".so" in line):
        start, end = (int(x, 16) for x in parts[0].split("-"))
        total += end - start
print(total // 1000000)'
}

# Scrolls what shows by parts of its height, $1 "down" to what is under or "up" to what is above, until the text $2 is on the screen. $3 as in find_text.
scroll_to() {
  local x1 y1 x2 y2 x middle part
  SECONDS=0
  until find_text "$2" "${3:-text}" > /dev/null; do
    [ "$SECONDS" -lt "$SCREEN_LIMIT" ] || fail "'$2' did not show within $SCREEN_LIMIT s, scrolling $1"
    check_log "scrolling $1 to '$2'"
    read -r x1 y1 x2 y2 <<< "$(list_box)"
    if [ -n "$y2" ]; then
      x=$(((x1 + x2) / 2)) middle=$(((y1 + y2) / 2)) part=$(((y2 - y1) / 4))
      [ "$1" = down ] || part=$((-part))
      device shell input swipe "$x" $((middle + part)) "$x" $((middle - part)) 600
    fi
    sleep 1
  done
}

# The live screen is on the red TS channel: libVLC reads it, then the engine is given back to the app.
mark engine
choose "La Grande"
await_colour red
sleep 6
tap $'Actions for \xe2\x81\xa8La Grande'
tap "Playback engine…"
wait_text "Media3"
shot engines "The engines there are for a channel"
before=$(code_in_memory)
tap "libVLC" exact
SECONDS=0
until now=$(code_in_memory) && [ "$now" -gt $((before + 10)) ]; do
  [ "$SECONDS" -lt 40 ] || fail "libVLC is not loaded: ${now:-?} MB of code in memory, $before before"
  sleep 1
done
echo "   libVLC is loaded: $now MB of code in memory, $before before"
sleep 4
await_colour red
check_log "libVLC"
shot engine-libvlc "The channel plays with libVLC"
await_one engine
sleep 6
mark engine-back
tap $'Actions for \xe2\x81\xa8La Grande'
tap "Playback engine…"
wait_text "Media3"
tap "Automatic" exact
sleep 4
await_colour red
shot engine-back "And with the engine of the app again"
await_one engine-back
sleep 6

# The level is changed while the channel plays: its stream is left as it is, and no provider is asked for anything.
mark level
tap "Settings" exact
tap "Appearance"
wait_text "Visual effects"
shot appearance "The appearance, and the level in use"
tap "Visual effects"
wait_text "Rich"
tap "Rich"
sleep 2
shot level "Another rendering level"
tap "Back" exact
wait_text "Visual effects"
find_text "Rich" > /dev/null || fail "The level chosen is not told by the appearance"
[ -z "$(asked_since level)" ] || fail "The change of level asked the provider: $(asked_since level)"
tap "TV" exact
await_colour red
shot level-live "The channel goes on under the new level"
await_one level

# A panel, given by its link: the movies come from it alone.
mark panel
tap "Settings" exact
tap "Profiles and sources" exact
tap "Sources and guides" exact
tap "Add a source"
wait_text "M3U list address"
tap "M3U link"
tap "" edit
device shell input text "'http://10.0.2.2:$PROXY/get.php?username=fictif&password=fictif&type=m3u_plus'"
sleep 1
device shell dumpsys input_method | grep -q 'mInputShown=true' && device shell input keyevent KEYCODE_BACK
sleep 2
# The channel that goes on has its line under the form, which leaves the button below the end of the smaller window.
device shell input swipe 540 1000 540 500 400
sleep 1
tap "Load"
wait_text "Source added"
check_log "the panel is imported"
shot panel "The panel is added"
await_one panel
sleep 6

mark movie
tap "Movies" exact
wait_text "La Route Rouge"
shot movies "The movies of the panel"
tap "La Route Rouge"
# The story is under the buttons, below the end of the smaller windows. Play is found again after it: scrolled, the sheet may have put it out of sight.
scroll_to down "Une histoire"
shot movie-story "The story, at the end of the sheet of a movie"
scroll_to up "Play" exact
shot movie-sheet "The sheet of a movie, with what plays it"
[ "$(since movie | cut -d' ' -f4)" = 0 ] || echo "   a stream is still open under the sheet: that of the channel"
mark movie-plays
tap "Play" exact
await_colour red
check_log "the movie"
shot movie "The movie plays"
asked_for movie-plays | grep -q "mkv-red" || fail "What plays is not the movie"
await_one movie-plays

# Left for another app while it plays: nothing is held. It ended meanwhile, or goes on from where it was.
if [ -z "${has_small_window:-}" ]; then
  mark movie-left
  device shell input keyevent KEYCODE_HOME
  await_quiet movie-left
  mark movie-again
  timeout "$SCREEN_LIMIT" adb shell am start -W -n "$ACTIVITY" < /dev/null
  sleep 6
  check_log "the movie brought back"
  shot movie-again "The app is back on the movie"
  await_one movie-again
fi

mark movie-closed
tap "TV" exact
await_colour red
shot movie-closed "The movie is over: the channel plays again"
await_one movie-closed
asked_for movie-closed | grep "mkv-red" && fail "The movie goes on under the channel"
sleep 6
choose "Canal Bleu"
await_colour blue
sleep 6
