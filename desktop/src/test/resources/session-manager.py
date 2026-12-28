"""A session manager for the tests: it says what is held of it and let go, and tells of the sleep its input asks for."""
import os
import sys

import gi

gi.require_version("Gio", "2.0")
from gi.repository import Gio, GLib  # noqa: E402

PATH, NAME = "/org/freedesktop/login1", "org.freedesktop.login1"
INTERFACE = Gio.DBusNodeInfo.new_for_xml(
    f"""<node><interface name="{NAME}.Manager"><method name="Inhibit">
    <arg type="s" direction="in"/><arg type="s" direction="in"/><arg type="s" direction="in"/><arg type="s" direction="in"/>
    <arg type="h" direction="out"/></method></interface></node>"""
).interfaces[0]


def say(text):
    print(text, flush=True)


def let_go(fd, _condition):
    os.close(fd)
    say("let go")
    return False


def on_call(_connection, _sender, _path, _interface, _method, values, call):
    what, _who, _why, how = values.unpack()
    ours, theirs = os.pipe()
    files = Gio.UnixFDList.new()
    files.append(theirs)
    os.close(theirs)
    GLib.unix_fd_add_full(GLib.PRIORITY_DEFAULT, ours, GLib.IOCondition.HUP, let_go)
    say(f"held {what} {how}")
    call.return_value_with_unix_fd_list(GLib.Variant("(h)", (0,)), files)


def on_input(channel, _condition):
    line = channel.readline()
    if not line:
        loop.quit()
        return False
    connection.emit_signal(None, PATH, f"{NAME}.Manager", "PrepareForSleep", GLib.Variant("(b)", (line.strip() == "sleep",)))
    return True


flags = Gio.DBusConnectionFlags.AUTHENTICATION_CLIENT | Gio.DBusConnectionFlags.MESSAGE_BUS_CONNECTION
connection = Gio.DBusConnection.new_for_address_sync(sys.argv[1], flags, None, None)
connection.register_object(PATH, INTERFACE, on_call, None, None)
Gio.bus_own_name_on_connection(connection, NAME, Gio.BusNameOwnerFlags.NONE, lambda *_: say("ready"), None)
GLib.unix_fd_add_full(GLib.PRIORITY_DEFAULT, 0, GLib.IOCondition.IN | GLib.IOCondition.HUP, lambda *_: on_input(sys.stdin, None))
loop = GLib.MainLoop()
loop.run()
