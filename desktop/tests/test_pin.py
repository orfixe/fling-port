# SPDX-License-Identifier: MIT
"""The pinned remote's saved geometry (fling_pin): read back, kept on the visible screens.
Run: python -m unittest discover -s desktop/tests"""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_pin as PIN  # noqa: E402

ONE = [(0, 0, 1920, 1040)]
TWO = [(0, 0, 1920, 1040), (1920, 0, 1280, 984)]


class PinTest(unittest.TestCase):
    def test_conf_round_trip(self):
        p = PIN.pin_conf({"pinned": {"x": 100, "y": 200, "w": 260, "h": 340, "top": True, "on": True}})
        self.assertEqual(p, {"x": 100, "y": 200, "w": 260, "h": 340, "top": True, "on": True})
        self.assertEqual(PIN.clamp_geometry(p, ONE, (260, 340)), (100, 200, 260, 340))

    def test_bad_conf(self):
        for bad in (None, 5, "x", [], {"x": "1", "y": None, "w": True, "h": float("nan"), "top": 1, "on": "yes"}):
            p = PIN.pin_conf({"pinned": bad})
            self.assertEqual(p, {"x": None, "y": None, "w": None, "h": None, "top": False, "on": False})
            self.assertIsNone(PIN.clamp_geometry(p, ONE, (260, 340)))
        self.assertFalse(PIN.pin_conf({})["on"])

    def test_no_size_saved(self):
        p = PIN.pin_conf({"pinned": {"x": 10, "y": 20}})
        self.assertEqual(PIN.clamp_geometry(p, ONE, (260, 340)), (10, 20, 260, 340))

    def test_clamped_into_screen(self):
        p = {"x": 1800, "y": 1000, "w": 260, "h": 340}
        self.assertEqual(PIN.clamp_geometry(p, ONE, (260, 340)), (1660, 700, 260, 340))
        p = {"x": -500, "y": -90, "w": 260, "h": 340}
        self.assertEqual(PIN.clamp_geometry(p, ONE, (260, 340)), (0, 0, 260, 340))

    def test_second_screen(self):
        p = {"x": 2100, "y": 100, "w": 300, "h": 400}
        self.assertEqual(PIN.clamp_geometry(p, TWO, (260, 340)), (2100, 100, 300, 400))
        p = {"x": 3100, "y": 900, "w": 300, "h": 400}          # hangs off the second screen
        self.assertEqual(PIN.clamp_geometry(p, TWO, (260, 340)), (2900, 584, 300, 400))

    def test_screen_gone(self):
        p = {"x": 2100, "y": 100, "w": 300, "h": 400}
        self.assertEqual(PIN.clamp_geometry(p, ONE, (260, 340)), (1620, 100, 300, 400))

    def test_size_limits(self):
        p = {"x": 0, "y": 0, "w": 50, "h": 9000}
        self.assertEqual(PIN.clamp_geometry(p, ONE, (260, 340)), (0, 0, PIN.MIN_W, 1040))

    def test_no_screens(self):
        self.assertIsNone(PIN.clamp_geometry({"x": 0, "y": 0, "w": 260, "h": 340}, [], (260, 340)))


if __name__ == "__main__":
    unittest.main()
