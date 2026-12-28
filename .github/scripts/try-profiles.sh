# Read by try-mobile-app.sh when .try-profiles is at the root, once the blue channel plays, instead of all the rest: a second profile and a child's are
# made, the one in use is given a PIN, and it is asked who watches. Then the profile is changed from any screen and the question is answered, on the
# interface of a phone where the emulator has the small window (Android 8 or later), and on that of the TV, with the remote alone, on Android 7. The
# former ends on the interface of the TV chosen in the settings, which a finger leaves. Nothing is asked for behind the question, and one stream at most.

ADULT_PIN=2468 CHILD_PIN=1357
QUESTION="Who is watching?" PIN_WRONG="That is not the PIN."

open_app() { timeout "$SCREEN_LIMIT" adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$ACTIVITY" < /dev/null; }

front_activity() { device shell dumpsys activity activities | tr -d '\r' | grep -E 'm?ResumedActivity' | grep -oE "$PACKAGE/[A-Za-z0-9_.]+" | head -1 | sed "s|^$PACKAGE/||; s|^\\.|$PACKAGE.|"; }

hide_keyboard() {
  sleep 1
  device shell dumpsys input_method | grep -q 'mInputShown=true' && device shell input keyevent KEYCODE_BACK
  sleep 1
}

# The text $1 is gone from the screen.
await_gone() {
  SECONDS=0
  while find_text "$1" > /dev/null || ! grep -q "package=\"$PACKAGE\"" "$out/screen.new"; do
    [ "$SECONDS" -lt 60 ] || fail "'$1' stays"
    check_log "waiting for '$1' to go"
    sleep 1
  done
}

# The app is opened anew at the step $1, in its former interface or in the one forced meanwhile, and asks who watches: nothing plays nor is asked for behind it.
opens_on_the_question() {
  device shell input keyevent KEYCODE_HOME
  sleep 2
  device shell am force-stop "$PACKAGE"
  sleep 3
  mark "$1"
  open_app
  wait_text "$QUESTION"
  nothing_behind "$1"
}

nothing_behind() {
  sleep 6
  local asked
  asked=$(asked_for "$1")
  [ -z "$asked" ] || fail "$1: asked for behind the question: $asked"
  read -r opened most idle streams all <<< "$(since "$1")"
  [ "$opened" = 0 ] && [ "$streams" = 0 ] || fail "$1: $opened connections opened behind the question, $streams streams open"
  echo "   $1: nothing asked for behind the question"
}

# More than five minutes away, then back on the question.
away_then_asked() {
  device shell input keyevent KEYCODE_HOME
  sleep 315
  mark "$1"
  open_app
  wait_text "$QUESTION"
  nothing_behind "$1"
  shot "$1" "Back after more than five minutes, who watches is asked again"
}

# Types the PIN $1 in the sheet of a phone.
give_pin() {
  tap "" edit
  device shell input text "$1"
  hide_keyboard
  tap "OK" exact
}

add_profile() {
  tap "$1" exact
  wait_text "Name of the profile"
  tap "" edit
  device shell input text "$2"
  hide_keyboard
  tap "Save" exact
}

new_pin() {
  wait_text "The same PIN again"
  tap "" edit
  device shell input text "$1"
  hide_keyboard
  # The field, not its name over it.
  tap "The same PIN again" said
  device shell input text "$1"
  hide_keyboard
  tap "Save" exact
}

sleep 6
mark profiles
tap "Settings" exact
tap "Profiles and sources" exact
wait_text "Sources and guides"
! find_text "Ask who is watching" > /dev/null || fail "Who watches is offered to be asked with a single profile"
tap "Profiles" exact
wait_text "Add a profile"
add_profile "Add a profile" Lea
wait_text "Edit, Lea"
add_profile "Add a child’s profile" Tom
new_pin "$CHILD_PIN"
# The adults' profiles without a PIN are told of.
tap "Later" exact
tap "Edit, Main profile"
tap "Make a PIN" exact
new_pin "$ADULT_PIN"
wait_text "The new PIN is saved."
device shell input keyevent KEYCODE_BACK
wait_text "Sources and guides"
tap "Ask who is watching" exact
sleep 2
shot profiles "Three profiles, the one in use has a PIN, and who watches is asked"

on_the_phone() {
  tap "TV" exact
  await_colour blue
  wait_text "Profile, Main profile"
  shot phone-pill "The profile in use, at the top of the phone"
  tap "Profile, Main profile"
  wait_text "Manage profiles"
  shot phone-cards "The profiles, one touch away"
  tap "Lea" exact
  wait_text "Profile, Lea"
  shot phone-lea "Changed in two touches"
  await_one profiles

  opens_on_the_question phone-start
  shot phone-question "Who watches is asked as the app opens"
  tap "Main profile" exact
  wait_text "PIN of “Main profile”"
  shot phone-pin "An adult who has a PIN gives it"
  give_pin 0000
  wait_text "$PIN_WRONG"
  give_pin "$ADULT_PIN"
  await_colour blue
  shot phone-main "The PIN is given: its last channel plays"
  await_one phone-start
  sleep 6

  opens_on_the_question phone-back
  device shell input keyevent KEYCODE_BACK
  wait_text "The PIN of this profile"
  hide_keyboard
  tap "Cancel" exact
  await_gone "The PIN of this profile"
  wait_text "$QUESTION"
  nothing_behind phone-back
  shot phone-kept "Back asks for the PIN of the one in use, and without it the question stays"
  tap "Lea" exact
  wait_text "Profile, Lea"

  # Nothing plays there: the app goes behind without its small window.
  tap "Settings" exact
  sleep 2
  away_then_asked phone-away
  tap "Tom" exact
  wait_text "Profile, Tom"

  # The interface of the TV, chosen from the profile of a child, and left with a finger.
  device shell settings delete global qorvel_interface
  tap "Settings" exact
  tap "Appearance" exact
  tap "Interface" exact
  tap "For the remote, from a distance."
  wait_text "The PIN of this profile"
  give_pin "$CHILD_PIN"
  tap "Keep" exact
  [ "$(front_activity)" = "$PACKAGE.tv.MainActivity" ] || fail "The interface of the TV is not in front"
  wait_text "$QUESTION"
  shot finger-question "The interface of the TV was chosen, and asks who watches"
  tap "$QUESTION"
  wait_text "Change the interface?"
  shot finger-offer "A touch of the screen offers the way back"
  tap "Go back to the phone and tablet interface"
  wait_text "The PIN of this profile"
  tap "" edit
  sleep 3
  shot finger-pin "A child gives its PIN, typed with a finger"
  device shell dumpsys input_method | grep -E 'mInputShown=' | head -1
  device shell input text 0000
  tap "OK" exact
  wait_text "$PIN_WRONG"
  [ "$(front_activity)" = "$PACKAGE.tv.MainActivity" ] || fail "A wrong PIN changed the interface"
  tap "" edit
  device shell input text "$CHILD_PIN"
  tap "OK" exact
  SECONDS=0
  until [ "$(front_activity)" = "$PACKAGE.mobile.MainActivity" ]; do
    [ "$SECONDS" -lt "$SCREEN_LIMIT" ] || fail "The interface of a phone did not come back"
    sleep 1
  done
  sleep 5
  shot finger-back "And back on the interface of a phone"
}

# What the focus of the remote is on, its texts joined.
focused() {
  find_text "" > /dev/null
  python3 -I -c '
import sys, xml.etree.ElementTree as tree
try: root = tree.parse(sys.argv[1]).getroot()
except (OSError, tree.ParseError): sys.exit()
found = [n for n in root.iter("node") if n.get("focused") == "true"]
if found: print("|".join(t for n in found[-1].iter("node") for t in (n.get("text"), n.get("content-desc")) if t))' "$out/screen.new"
}

press() { device shell input keyevent "$1"; }

# Waits for the focus on $1, the key $2 pressed again up to $3 times to get there.
await_focus() {
  local now= key=${2:-} left=${3:-0}
  SECONDS=0
  until now=$(focused) && [[ $now == *"$1"* ]]; do
    [ "$SECONDS" -lt 60 ] || fail "The focus is not on '$1' but on '${now:-nothing}'"
    check_log "waiting for the focus on '$1'"
    if [ -n "$now" ] && [ "$left" -gt 0 ]; then
      press "$key"
      left=$((left - 1))
    fi
    sleep 1
  done
  echo "   the focus is on '$now'"
}

# From the screen of the channels to the pill of the profile $1 at the top of the menu, which opens on the entry in use.
to_the_pill() {
  # How many there are is not the same for a child.
  await_focus "TV, 2 of " KEYCODE_DPAD_LEFT 3
  await_focus "Profile, $1" KEYCODE_DPAD_UP 4
}

remote_pin() {
  device shell input text "$1"
  sleep 1
  press KEYCODE_DPAD_DOWN
  await_focus "OK"
  press KEYCODE_DPAD_CENTER
}

on_the_tv() {
  force_interface tv || fail "The interface of the TV could not be asked for"
  device shell wm size reset
  device shell wm density reset
  opens_on_the_question tv-start
  await_focus "Main profile"
  shot tv-question "Who watches is asked as the TV opens"
  press KEYCODE_BACK
  wait_text "The PIN of this profile"
  shot tv-pin "Back asks for the PIN of the one in use"
  press KEYCODE_BACK
  await_gone "The PIN of this profile"
  wait_text "$QUESTION"
  nothing_behind tv-start
  await_focus "Main profile"
  press KEYCODE_DPAD_CENTER
  wait_text "The PIN of this profile"
  remote_pin 0000
  wait_text "$PIN_WRONG"
  remote_pin "$ADULT_PIN"
  await_colour blue
  shot tv-main "The PIN is given: its last channel plays"
  await_one tv-start
  sleep 6

  mark tv-cards
  to_the_pill "Main profile"
  shot tv-menu "The profile in use, at the top of the menu"
  press KEYCODE_DPAD_CENTER
  wait_text "Manage profiles"
  await_focus "Lea"
  shot tv-cards "The profiles, one press away"
  press KEYCODE_DPAD_CENTER
  await_gone "Manage profiles"
  to_the_pill Lea
  shot tv-lea "Changed in two presses"
  press KEYCODE_DPAD_CENTER
  wait_text "Manage profiles"
  await_focus "Tom"
  press KEYCODE_DPAD_CENTER
  await_gone "Manage profiles"
  to_the_pill Tom
  press KEYCODE_DPAD_CENTER
  wait_text "Manage profiles"
  await_focus "Main profile" KEYCODE_DPAD_UP 3
  press KEYCODE_DPAD_CENTER
  wait_text "The PIN of this profile"
  shot tv-child "A child does not leave its profile without the PIN"
  remote_pin "$CHILD_PIN"
  await_gone "Manage profiles"
  # Changed from the menu, the TV shows its channels, and none plays.
  to_the_pill "Main profile"
  await_one tv-cards

  away_then_asked tv-away
  await_focus "Main profile"
  press KEYCODE_DPAD_DOWN
  await_focus "Lea"
  press KEYCODE_DPAD_CENTER
  await_gone "$QUESTION"
  shot tv-chosen "Another one is chosen"
}

if [ -n "$has_small_window" ]; then on_the_phone; else on_the_tv; fi
