# SPDX-License-Identifier: MIT
"""YouTube audio track (fling_app): a tab cast with a dub picked in the browser asks the TV's
YouTube app for the same track — the id is checked against the video being cast, and the
command goes out in the form the YouTube Lounge API takes (setAudioTrack, videoId + audioTrackId).
Run: python -m unittest discover -s desktop/tests"""
import os
import sys
import time
import types
import unittest
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_app as A  # noqa: E402

URL = "https://www.youtube.com/watch?v=demoVideo01"


class TrackFromTabTest(unittest.TestCase):
    def test_the_tabs_track(self):
        self.assertEqual(A.yt_audio_track({"id": "ru.3", "video": "demoVideo01"}, URL), "ru.3")
        self.assertEqual(A.yt_audio_track({"id": "es-419.10", "video": "demoVideo01"},
                                          "https://youtu.be/demoVideo01?t=5"), "es-419.10")

    def test_another_video_or_no_track(self):
        self.assertIsNone(A.yt_audio_track({"id": "ru.3", "video": "otherVideo2"}, URL))
        self.assertIsNone(A.yt_audio_track({"id": "ru.3"}, URL))
        self.assertIsNone(A.yt_audio_track({"id": "ru.3", "video": "demoVideo01"}, "https://example.com/watch?v=demoVideo01"))
        self.assertIsNone(A.yt_audio_track(None, URL))
        self.assertIsNone(A.yt_audio_track("ru.3", URL))

    def test_only_a_plain_id(self):
        for bad in ("", "und", "ru.3&x=1", "ru 3", "a" * 41, 3, None, ["ru.3"]):
            self.assertIsNone(A.yt_audio_track({"id": bad, "video": "demoVideo01"}, URL), bad)


class Reply:
    status_code = 200

    def __init__(self, content=b"", js=None):
        self.content, self._js = content, js

    def json(self):
        return self._js

    def raise_for_status(self):
        pass


class LoungeCommandTest(unittest.TestCase):
    def test_set_audio_track_as_casttube_sends_commands(self):
        posts = []

        def post(url, headers=None, data=None, params=None, timeout=None):
            posts.append((url, headers, data, params))
            if "get_lounge_token_batch" in url:
                return Reply(js={"screens": [{"loungeToken": "demo-token"}]})
            return Reply(content=b'[[0,["c","demoSID","",8]],[1,["S","demoGS"]]]')
        with mock.patch("requests.post", post):
            A.yt_lounge_command("demo-screen", "setAudioTrack", {"videoId": "demoVideo01", "audioTrackId": "ru.3"})
        self.assertEqual(len(posts), 3)                       # the lounge token, the bind, the command
        self.assertEqual(posts[0][2], {"screen_ids": "demo-screen"})
        url, headers, data, params = posts[2]
        self.assertTrue(url.endswith("/api/lounge/bc/bind"))
        self.assertEqual(headers["X-YouTube-LoungeId-Token"], "demo-token")
        self.assertEqual(data, {"req0__sc": "setAudioTrack", "count": 1,
                                "req0_videoId": "demoVideo01", "req0_audioTrackId": "ru.3"})
        self.assertEqual((params["SID"], params["gsessionid"]), ("demoSID", "demoGS"))


class FakeCast:
    available = True

    def __init__(self, ids, screen="demo-screen"):
        self.ids, self.screen, self.asked = list(ids), screen, 0

    def info(self, ip):
        self.asked += 1
        cid = self.ids.pop(0) if len(self.ids) > 1 else self.ids[0]
        if cid is OSError:
            raise OSError("no answer")
        return {"state": "BUFFERING", "content_id": cid} if cid else {"state": "IDLE"}

    def youtube_screen(self, ip):
        return self.screen


class SendTest(unittest.TestCase):
    def send(self, cast, wait=15.0):
        clock = [0.0]

        def sleep(s):
            clock[0] += s
        with mock.patch.object(A, "CAST", cast), mock.patch.object(A, "yt_lounge_command") as cmd, \
                mock.patch.object(A.time, "sleep", sleep), mock.patch.object(A.time, "monotonic", lambda: clock[0]):
            return A.yt_send_audio_track("192.0.2.10", "demoVideo01", "ru.3", wait), cmd, clock[0]

    def test_sent_once_the_tv_reports_the_video(self):
        cast = FakeCast([None, OSError, "otherVideo2", "demoVideo01"])
        sent, cmd, _ = self.send(cast)
        self.assertTrue(sent)
        self.assertEqual(cast.asked, 4)
        cmd.assert_called_once_with("demo-screen", "setAudioTrack", {"videoId": "demoVideo01", "audioTrackId": "ru.3"})

    def test_sent_after_the_wait_when_the_tv_reports_nothing(self):
        sent, cmd, took = self.send(FakeCast([None]), wait=5.0)
        self.assertTrue(sent)
        self.assertLessEqual(took, 6.0)
        cmd.assert_called_once()

    def test_not_sent_when_youtube_is_not_what_runs(self):
        sent, cmd, _ = self.send(FakeCast(["demoVideo01"], screen=None))
        self.assertFalse(sent)
        cmd.assert_not_called()

    def test_not_sent_without_a_cast_connection_here(self):
        cast = FakeCast(["demoVideo01"])
        cast.available = False
        sent, cmd, _ = self.send(cast)
        self.assertFalse(sent)
        self.assertEqual(cast.asked, 0)
        cmd.assert_not_called()


class CastTabTest(unittest.TestCase):
    def tab(self, media):
        return {"url": URL, "title": "Demo video", "browser": "Chrome", "media": media, "at": time.monotonic()}

    def cast_tab(self, media):
        st = types.SimpleNamespace(browser_tab=self.tab(media), cast=mock.Mock(),
                                   bg=lambda fn, done: done(fn(), None))
        A.State.cast_tab(st)
        return st.cast.call_args

    def test_the_tabs_dub_goes_with_the_cast(self):
        call = self.cast_tab({"time": 0, "duration": 600, "src": "",
                              "audio_track": {"id": "ru.3", "video": "demoVideo01"}})
        self.assertEqual(call.kwargs["audio_track"], "ru.3")

    def test_no_track_without_a_dub(self):
        self.assertIsNone(self.cast_tab({"time": 0, "duration": 600, "src": ""}).kwargs["audio_track"])
        self.assertIsNone(self.cast_tab(None).kwargs["audio_track"])


class AfterCastTest(unittest.TestCase):
    """State.cast: the track is asked for after catt has started the video, on that TV."""

    def cast(self, url, track, error=None):
        st = types.SimpleNamespace(
            device={"ip": "192.0.2.10", "name": "Demo TV"}, ip="192.0.2.10", cast_in_flight=False,
            last_error=None, media=mock.Mock(), changed=mock.Mock(), _set=mock.Mock(), _yt_audio=mock.Mock())
        st.media.start_for.return_value = None

        def catt(args, timeout=25, after=None):
            st.last_error = error
            after()
        st._catt = catt
        with mock.patch.object(A.SV, "is_sv", lambda d: False), mock.patch.object(A.TS, "cast_blocked", lambda d: None):
            A.State.cast(st, url, audio_track=track)
        return st._yt_audio

    def test_asked_after_a_youtube_cast(self):
        self.cast(URL, "ru.3").assert_called_once_with("192.0.2.10", "demoVideo01", "ru.3")

    def test_not_asked_without_a_track_or_after_a_failure(self):
        self.cast(URL, None).assert_not_called()
        self.cast(URL, "ru.3", error="Телевизор не ответил.").assert_not_called()
        self.cast("https://example.com/video.mp4", "ru.3").assert_not_called()


if __name__ == "__main__":
    unittest.main()
