# SPDX-License-Identifier: MIT
"""Volume (fling_app): the panel's slider over ADB really sets the TV's level — Android 14
accepts `media_session volume --set` and ignores it, so the level is read back and walked with
the keys — and the TV-volume slider lets go of its target when the walk ends.
Run: python -m unittest discover -s desktop/tests"""
import os
import sys
import types
import unittest
import unittest.mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_app as A  # noqa: E402


class Tv:
    """A stand-in for `adb shell` on a TV: its music stream, 0..top."""
    def __init__(self, level, top=15, takes_set=False, deaf=False):
        self.level, self.top, self.takes_set, self.deaf = level, top, takes_set, deaf
        self.calls = []

    def adb(self, ip, args, timeout=20):
        self.calls.append(args)
        out = ""
        if "--get" in args:
            out = "" if self.top is None else f"[V] volume is {self.level} in range [0..{self.top}]\n"
        elif "--set" in args and self.takes_set:
            self.level = int(args[-1])
        elif "keyevent" in args and not self.deaf:
            for code in args[args.index("keyevent") + 1:]:
                self.level = max(0, min(self.top, self.level + (1 if code == "24" else -1)))
        return types.SimpleNamespace(stdout=out, stderr="", returncode=0)

    def keys(self):
        return [a for a in self.calls if "keyevent" in a]


def run(tv, pct):
    with unittest.mock.patch.object(A, "adb_cmd", tv.adb), unittest.mock.patch.object(A.AG, "link_for", lambda *a, **k: None), \
            unittest.mock.patch.object(A.time, "sleep", lambda s: None):
        return A.adb_set_volume("192.0.2.20", pct)


class AdbVolume(unittest.TestCase):
    def test_android_14_ignores_set_the_keys_walk_it(self):
        for start, pct, want in ((3, 60, 9), (12, 20, 3), (5, 100, 15), (5, 0, 0)):
            tv = Tv(start)
            self.assertEqual(run(tv, pct), (want, 15), (start, pct))
            self.assertEqual(tv.level, want)
            self.assertEqual(len(tv.keys()), 1)                  # all the steps in one adb call
            self.assertEqual(len(tv.keys()[0]) - 3, abs(want - start))

    def test_a_tv_that_takes_set_gets_no_keys(self):
        tv = Tv(3, takes_set=True)
        self.assertEqual(run(tv, 60), (9, 15))
        self.assertEqual(tv.keys(), [])

    def test_already_there_sends_nothing(self):
        tv = Tv(9)
        self.assertEqual(run(tv, 60), (9, 15))
        self.assertEqual([a for a in tv.calls if "--get" not in a], [])

    def test_a_tv_whose_level_doesnt_move_ends_after_three_tries(self):
        tv = Tv(15, deaf=True)                       # fixed volume (HDMI-CEC): the keys go to the TV
        self.assertEqual(run(tv, 20), (15, 15))
        self.assertEqual(len(tv.keys()), 3)

    def test_a_tv_that_doesnt_say_its_volume_is_an_error(self):
        tv = Tv(0, top=None)
        with self.assertRaises(OSError):             # the caller falls back to the Cast volume
            run(tv, 50)

    def test_other_scales(self):
        tv = Tv(10, top=100)
        self.assertEqual(run(tv, 37), (37, 100))     # 27 steps: one call of at most 30 keys
        tv = Tv(0, top=100)
        self.assertEqual(run(tv, 100), (100, 100))   # 100 steps: four calls
        self.assertEqual(len(tv.keys()), 4)


class TvVolumeTarget(unittest.TestCase):
    def state(self, want, timer_active=False):
        emitted = []
        return types.SimpleNamespace(_tv_vol_want=want, _tv_vol_timer=types.SimpleNamespace(isActive=lambda: timer_active),
                                     changed=types.SimpleNamespace(emit=lambda: emitted.append(1))), emitted

    def test_a_walk_that_stopped_short_frees_the_slider(self):
        s, emitted = self.state(40)
        A.State._on_tv_volume_walked(s)
        self.assertIsNone(s._tv_vol_want)
        self.assertEqual(emitted, [1])

    def test_a_newer_target_waiting_to_go_is_kept(self):
        s, emitted = self.state(40, timer_active=True)
        A.State._on_tv_volume_walked(s)
        self.assertEqual((s._tv_vol_want, emitted), (40, []))

    def test_nothing_asked_nothing_changes(self):
        s, emitted = self.state(None)
        A.State._on_tv_volume_walked(s)
        self.assertEqual(emitted, [])


if __name__ == "__main__":
    unittest.main()
