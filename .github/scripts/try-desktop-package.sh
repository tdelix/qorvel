#!/usr/bin/env bash
# Tries a package of the app of the PC on a screen that is not there: it opens on an empty data folder, shows its window, ends without an error when
# the window is closed, and does it again over what it kept. Usage: try-desktop-package.sh <image folder | file.deb | file.AppImage> [report folder]
# Nothing is installed: a package is unpacked in a temporary folder, which holds the data too and goes at the end. Neither the picture on a real
# screen nor the sound is proved by it. Exit code: 0 it works, 1 it does not, 2 wrong use, 69 a tool is missing.
set -euo pipefail

readonly LARGEST=$((150 * 1000 * 1000))
readonly WINDOW_LIMIT=60 END_LIMIT=30
# The class of the window, which ties it to its entry in the menu.
readonly WINDOW_CLASS=io-github-zimbrel-qorvel-desktop-MainKt

fail() { echo "FAILED: $*" >&2; exit 1; }

[ $# -ge 1 ] && [ $# -le 2 ] && [ -e "$1" ] || { sed -n '2,5s/^# //p' "$0" >&2; exit 2; }
package=$(realpath "$1")
# A folder that holds one package and nothing else stands for it.
packages=("$package"/*.deb "$package"/*.AppImage)
for found in "${packages[@]}"; do [ ! -f "$found" ] || package=$found; done
work=$(mktemp -d)
report=${2:-$work/report}
mkdir -p "$report"
report=$(realpath "$report")
screen_pid= manager_pid= app_pid=
cleanup() {
  [ -z "$app_pid" ] || kill -9 "$app_pid" 2>/dev/null || true
  [ -z "$manager_pid" ] || kill "$manager_pid" 2>/dev/null || true
  [ -z "$screen_pid" ] || kill "$screen_pid" 2>/dev/null || true
  rm -rf "$work"
}
trap cleanup EXIT

# What a package holds, where it can be run from.
case "$package" in
  *.deb)
    dpkg-deb -x "$package" "$work/unpacked"
    dpkg-deb -e "$package" "$work/control"
    app=$work/unpacked/opt/qorvel
    ;;
  *.AppImage)
    [ -x "$package" ] || fail "the AppImage cannot be run"
    # Unpacked by itself: it is not mounted, which would need FUSE.
    (cd "$work" && "$package" --appimage-extract >/dev/null)
    app=$(dirname "$(dirname "$(find "$work/squashfs-root" -path '*/bin/qorvel' -print -quit)")")
    ;;
  *) app=$package ;;
esac
launcher=$app/bin/qorvel settings=$app/lib/app/qorvel.cfg
[ -x "$launcher" ] && [ -f "$settings" ] || fail "no app in $package"

if [ -f "$package" ]; then
  size=$(stat -c %s "$package")
  [ "$size" -lt "$LARGEST" ] || fail "$size bytes, $LARGEST at the most"
  echo "   the package: $size bytes"
fi
echo "   the app: $(du -sb "$app" | cut -f1) bytes unpacked"

# ELF, 64 bits, x86-64.
[ "$(od -An -tx1 -j18 -N2 "$launcher" | tr -d ' \n')" = 3e00 ] || fail "the launcher is not for x86-64"

# The version the app says is that of its package.
packaged=$(sed -n 's/^java-options=-Djpackage.app-version=//p' "$settings")
said=$(python3 -I - "$app/lib/app" <<'PYTHON'
import pathlib, sys, zipfile
for jar in pathlib.Path(sys.argv[1]).glob("*.jar"):
    with zipfile.ZipFile(jar) as archive:
        if "qorvel-desktop-build.properties" in archive.namelist():
            print(*(line[11:] for line in archive.read("qorvel-desktop-build.properties").decode().splitlines() if line.startswith("appVersion=")))
PYTHON
)
[ -n "$packaged" ] && [ "$said" = "$packaged" ] || fail "the app says ${said:-no version}, its package ${packaged:-none}"
echo "   version $said"

# Neither a service nor anything opened with the session.
started=$(find "$(dirname "$app")" "$work" \( -path '*/systemd/*' -o -path '*/autostart/*' -o -path '*/init.d/*' -o -name '*.service' \) -print -quit)
[ -z "$started" ] || fail "something starts by itself: $started"

if [ -d "$work/control" ]; then
  field() { dpkg-deb -f "$package" "$1"; }
  [ "$(field Architecture)" = amd64 ] || fail "architecture $(field Architecture)"
  case "$(field Version)" in "$said" | "$said"-*) ;; *) fail "the package is of $(field Version), the app of $said" ;; esac
  case "$(field Maintainer)" in *.invalid*) ;; *) fail "the maintainer has a real address" ;; esac
  [ -n "${ENGINE_PACKAGE:-}" ] || fail "ENGINE_PACKAGE must say the package of the engine"
  case "$(field Depends)" in *"$ENGINE_PACKAGE"*) ;; *) fail "the package does not ask for $ENGINE_PACKAGE: $(field Depends)" ;; esac
  # jpackage names what the machine of the build has: this one is of Debian alone.
  case ", $(field Depends)," in *", libjpeg62-turbo,"*) fail "Ubuntu has no libjpeg62-turbo, its libjpeg62 does as well: $(field Depends)" ;; esac
  entry=$(find "$app" -name '*.desktop' -print -quit)
  [ -n "$entry" ] || fail "no entry for the menu"
  grep -qx "StartupWMClass=$WINDOW_CLASS" "$entry" || fail "the entry of the menu is not that of the window"
  [ -x "$work/unpacked$(sed -n 's/^Exec=//p' "$entry")" ] || fail "the entry of the menu opens nothing"
  [ -f "$work/unpacked$(sed -n 's/^Icon=//p' "$entry")" ] || fail "the entry of the menu has no icon"
  echo "   depends on: $(field Depends)"
fi

missing=
for tool in Xvfb:xvfb openbox:openbox xdotool:xdotool; do command -v "${tool%:*}" >/dev/null || missing="$missing ${tool#*:}"; done
[ -z "$missing" ] || { echo "NOT TRIED on a screen, packages missing:$missing" >&2; exit 69; }

# The server picks a number that is free and says it.
Xvfb -displayfd 3 -screen 0 1280x800x24 -nolisten tcp 3>"$work/display" 2>"$report/screen.log" &
screen_pid=$!
for _ in $(seq 50); do [ ! -s "$work/display" ] || break; sleep 0.2; done
[ -s "$work/display" ] || fail "the screen did not start"
DISPLAY=:$(cat "$work/display")
export DISPLAY

# The data, the settings and the caches of whoever runs this are left alone, and their keyring: no session bus is given.
mkdir -p "$work/home" "$work/data" "$work/tmp"
# What manages the windows, as on a real desktop.
env -u DBUS_SESSION_BUS_ADDRESS HOME="$work/home" XDG_CONFIG_HOME="$work/home/.config" XDG_CACHE_HOME="$work/home/.cache" openbox >"$report/manager.log" 2>&1 &
manager_pid=$!
# As the button of the window does: asked of what manages the windows, by _NET_CLOSE_WINDOW. Keys sent to it are lost now and then.
ask_to_close() {
  python3 -I - "$1" <<'PYTHON'
import ctypes, sys

class Message(ctypes.Structure):
    """XClientMessageEvent, as large as an XEvent."""
    _fields_ = [("type", ctypes.c_int), ("serial", ctypes.c_ulong), ("send_event", ctypes.c_int), ("display", ctypes.c_void_p), ("window", ctypes.c_ulong),
                ("message_type", ctypes.c_ulong), ("format", ctypes.c_int), ("values", ctypes.c_long * 5), ("rest", ctypes.c_long * 12)]

x11 = ctypes.CDLL("libX11.so.6")
x11.XOpenDisplay.restype = ctypes.c_void_p
x11.XDefaultRootWindow.argtypes, x11.XDefaultRootWindow.restype = [ctypes.c_void_p], ctypes.c_ulong
x11.XInternAtom.argtypes, x11.XInternAtom.restype = [ctypes.c_void_p, ctypes.c_char_p, ctypes.c_int], ctypes.c_ulong
x11.XSendEvent.argtypes = [ctypes.c_void_p, ctypes.c_ulong, ctypes.c_int, ctypes.c_long, ctypes.c_void_p]
x11.XCloseDisplay.argtypes = [ctypes.c_void_p]
CLIENT_MESSAGE, TO_THE_MANAGER, BY_THE_USER = 33, 1 << 19 | 1 << 20, 2
display = x11.XOpenDisplay(None) or sys.exit("no screen")
message = Message(type=CLIENT_MESSAGE, window=int(sys.argv[1]), message_type=x11.XInternAtom(display, b"_NET_CLOSE_WINDOW", 0), format=32)
message.values[1] = BY_THE_USER
x11.XSendEvent(display, x11.XDefaultRootWindow(display), 0, TO_THE_MANAGER, ctypes.byref(message))
x11.XCloseDisplay(display)
PYTHON
}

launch() {
  local name=$1 pid window= code=0
  env -u DBUS_SESSION_BUS_ADDRESS -u XDG_RUNTIME_DIR -u WAYLAND_DISPLAY HOME="$work/home" XDG_DATA_HOME="$work/data" XDG_CACHE_HOME="$work/home/.cache" \
    TMPDIR="$work/tmp" JAVA_TOOL_OPTIONS="-Duser.home=$work/home -Djava.io.tmpdir=$work/tmp" "$launcher" >"$report/$name.log" 2>&1 &
  pid=$! app_pid=$!
  SECONDS=0
  until window=$(xdotool search --onlyvisible --class "^$WINDOW_CLASS\$" 2>/dev/null | head -1) && [ -n "$window" ]; do
    kill -0 "$pid" 2>/dev/null || { wait "$pid" || code=$?; tail -20 "$report/$name.log" >&2; fail "the $name ended before its window, code $code"; }
    [ "$SECONDS" -lt "$WINDOW_LIMIT" ] || { kill "$pid"; fail "the $name shows no window after $WINDOW_LIMIT s"; }
    sleep 0.5
  done
  [ "$(xdotool getwindowname "$window")" = QorveL ] || { kill "$pid"; fail "the window of the $name is named otherwise"; }
  echo "   $name: its window within $SECONDS s"
  # The time to open the database and to draw what follows.
  sleep 5
  kill -0 "$pid" 2>/dev/null || { wait "$pid" || code=$?; fail "the $name ended by itself, code $code"; }
  # Java may have made its window again since it was first seen.
  window=$(xdotool search --onlyvisible --class "^$WINDOW_CLASS\$" 2>/dev/null | head -1) || true
  [ -n "$window" ] || fail "the window of the $name went"
  ask_to_close "$window" || fail "the window of the $name cannot be closed"
  SECONDS=0
  while kill -0 "$pid" 2>/dev/null; do
    [ "$SECONDS" -lt "$END_LIMIT" ] || { kill -9 "$pid"; fail "the $name is still there $END_LIMIT s after its window was closed"; }
    sleep 0.2
  done
  app_pid=
  wait "$pid" || code=$?
  [ "$code" -eq 0 ] || { tail -20 "$report/$name.log" >&2; fail "the $name ended with code $code"; }
  ! grep -qE '^Exception|^Caused by|Error:|^qorvel: ' "$report/$name.log" || { grep -E '^Exception|^Caused by|Error:|^qorvel: ' "$report/$name.log" >&2; fail "the $name complained"; }
  echo "   $name: closed, code 0"
}

launch "first launch"
[ -s "$work/data/qorvel/qorvel.db" ] || fail "no database in the data folder"
launch "second launch"
echo "It works: $(basename "$package")"
