#!/usr/bin/env python3
"""Where the two emulators of TwoDevicesInstrumentedTest find each other: meeting.py <port file>

Listens on a free port of the loopback address, written to <port file> once it answers, until it is stopped. Each side says things under a name, once,
and waits for those of the other. Every answer carries X-At-Millis, when the thing was said on the clock of this process: two times said by two
emulators are then of one clock, whatever theirs show.

  POST /<scene>/<name>         says the body under that name. 409 if something else was said under it.
  GET  /<scene>/<name>?wait=S  what was said, waited for S seconds at most (60). 204 if nothing was; 410 once a side said "failed" in the scene.
"""
import http.server
import pathlib
import re
import sys
import threading
import time
import urllib.parse

PATH = re.compile(r"/([A-Za-z0-9-]+)/([A-Za-z0-9-]+)")
FAILED = "failed"
LONGEST_WAIT = 60
LARGEST = 64 << 20


class Meeting:
    """What was said: (scene, name) to (when, text)."""

    def __init__(self, clock=time.monotonic):
        self.clock = clock
        self.said = {}
        self.news = threading.Condition()

    def say(self, scene, name, text):
        """When it was said first, or None if something else was."""
        with self.news:
            at, kept = self.said.setdefault((scene, name), (round(self.clock() * 1000), text))
            self.news.notify_all()
            return at if kept == text else None

    def hear(self, scene, name, wait):
        """(200, when, text), or the code of why not."""
        def is_over():
            return (scene, name) in self.said or (scene, FAILED) in self.said
        with self.news:
            self.news.wait_for(is_over, timeout=wait)
            if (scene, name) in self.said:
                return (200, *self.said[scene, name])
            return (410 if (scene, FAILED) in self.said else 204), 0, b""


def handler_of(meeting):
    class Handler(http.server.BaseHTTPRequestHandler):
        def do_POST(self):
            asked = PATH.fullmatch(self.path)
            length = int(self.headers.get("Content-Length") or 0)
            if not asked or length > LARGEST:
                return self.answer(400)
            at = meeting.say(*asked.groups(), self.rfile.read(length))
            return self.answer(409) if at is None else self.answer(200, at)

        def do_GET(self):
            url = urllib.parse.urlsplit(self.path)
            asked = PATH.fullmatch(url.path)
            wait = urllib.parse.parse_qs(url.query).get("wait", ["0"])[0]
            if not asked or not wait.isdigit():
                return self.answer(400)
            return self.answer(*meeting.hear(*asked.groups(), min(int(wait), LONGEST_WAIT)))

        def answer(self, code, at=0, text=b""):
            self.send_response(code)
            if code == 200:
                self.send_header("X-At-Millis", str(at))
            if code != 204:
                self.send_header("Content-Length", str(len(text)))
            self.end_headers()
            if code != 204:
                self.wfile.write(text)

        def log_message(self, *_):
            pass  # What is said holds the words of a vault, even if it is one of a test.

    return Handler


def serve(meeting):
    """The server of [meeting], on a free port. Whoever starts it closes it."""
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler_of(meeting))
    server.daemon_threads = True
    return server


def main(port_file):
    server = serve(Meeting())
    file = pathlib.Path(port_file)
    # Whole or not there at all: the script reads it as soon as it is.
    part = file.with_suffix(".part")
    part.write_text(str(server.server_address[1]), encoding="utf-8")
    part.replace(file)
    server.serve_forever()


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
