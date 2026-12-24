"""Tests of meeting.py: python3 -I .github/scripts/test_meeting.py"""
import importlib.util
import pathlib
import threading
import time
import unittest
import urllib.error
import urllib.request

SPEC = importlib.util.spec_from_file_location("meeting", pathlib.Path(__file__).with_name("meeting.py"))
meeting = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(meeting)


class MeetingTest(unittest.TestCase):

    def setUp(self):
        self.now = 1.0
        self.server = meeting.serve(meeting.Meeting(clock=lambda: self.now))
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.base = f"http://127.0.0.1:{self.server.server_address[1]}"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()

    def ask(self, path, text=None):
        """The code, when it was said and the text."""
        try:
            with urllib.request.urlopen(urllib.request.Request(self.base + path, data=text), timeout=20) as answer:
                return answer.status, answer.headers["X-At-Millis"], answer.read()
        except urllib.error.HTTPError as refusal:
            with refusal:
                return refusal.code, None, b""

    def test_what_is_said_is_heard_with_the_time_it_was_said(self):
        self.assertEqual((200, "1000", b""), self.ask("/scene/made", b"a\nb"))
        self.now = 2.5
        self.assertEqual((200, "1000", b"a\nb"), self.ask("/scene/made?wait=5"))
        self.assertEqual((200, "2500", b""), self.ask("/scene/seen", b""))

    def test_saying_the_same_again_changes_nothing_and_something_else_is_refused(self):
        self.ask("/scene/made", b"a")
        self.now = 9
        self.assertEqual((200, "1000", b""), self.ask("/scene/made", b"a"))
        self.assertEqual(409, self.ask("/scene/made", b"b")[0])
        self.assertEqual(b"a", self.ask("/scene/made")[2])

    def test_whoever_waits_hears_it_as_soon_as_it_is_said(self):
        threading.Timer(0.3, self.ask, ("/scene/late", b"here")).start()
        began = time.monotonic()
        self.assertEqual(b"here", self.ask("/scene/late?wait=15")[2])
        self.assertLess(time.monotonic() - began, 5)

    def test_nothing_said_in_time_is_no_answer(self):
        self.assertEqual(204, self.ask("/scene/never?wait=0")[0])

    def test_a_side_that_failed_frees_the_one_that_waits_in_this_scene_alone(self):
        threading.Timer(0.3, self.ask, ("/scene/failed", b"first")).start()
        self.assertEqual(410, self.ask("/scene/made?wait=15")[0])
        self.assertEqual(204, self.ask("/other/made?wait=0")[0])
        # What was said before is still there to read.
        self.assertEqual(b"first", self.ask("/scene/failed")[2])

    def test_a_path_that_names_nothing_is_refused(self):
        for path in ("/", "/scene", "/scene/made/more", "/scene/ma.de", "/scene/made?wait=-1"):
            self.assertEqual(400, self.ask(path)[0], path)


if __name__ == "__main__":
    unittest.main()
