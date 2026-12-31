# To be sourced: force_interface tv, or touch, before the app is opened. The emulators are images of a phone, and the app opens the interface of
# the device it is on: the builds that are never published (debug, benchmark, nonMinifiedBenchmark) read this setting first. The release does not.
force_interface() {
  local told
  timeout 30 adb shell settings put global qorvel_interface "$1" < /dev/null
  told=$(timeout 30 adb shell settings get global qorvel_interface < /dev/null | tr -d '\r')
  [ "$told" = "$1" ] && { echo "The app opens the interface: $told"; return 0; }
  echo "::error::The app could not be told to open the interface $1: ${told:-no answer}"
  return 1
}

# Once the app is opened: await_interface tv, or touch. An app that opened the other interface says so here, and not as a text or a focus that
# never comes. The activity of the TV leads to that of a phone: the last one in front counts.
await_interface() {
  local opened= until=$((SECONDS + ${FRONT_LIMIT:-30}))
  while true; do
    case $(timeout 30 adb shell dumpsys activity activities < /dev/null | tr -d '\r' | grep -E 'm?ResumedActivity' | head -1) in
      *io.github.zimbrel.qorvel/*.tv.MainActivity*) opened=tv ;;
      *io.github.zimbrel.qorvel/*.mobile.MainActivity*) opened=touch ;;
      *) opened= ;;
    esac
    [ "$opened" != "$1" ] || { echo "The app opened the interface: $1"; return 0; }
    [ "$SECONDS" -lt "$until" ] || break
    sleep 1
  done
  echo "::error::The app opened ${opened:-no screen of its own}, not the interface asked for: $1"
  return 1
}
