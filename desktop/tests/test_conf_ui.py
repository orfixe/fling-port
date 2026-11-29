# SPDX-License-Identifier: MIT
"""fling.json loading and small Settings widgets, offscreen.
Run: python -m unittest discover -s desktop/tests"""
import json
import os
import sys
import tempfile
import unittest

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
os.environ.setdefault("FLING_NO_GUARD", "1")
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from PyQt6.QtGui import QColor  # noqa: E402
from PyQt6.QtWidgets import QApplication  # noqa: E402

import fling_app as F  # noqa: E402

APP = QApplication.instance() or QApplication([])


class LoadConfTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.old = F.CONF
        F.CONF = os.path.join(self.dir.name, "fling.json")

    def tearDown(self):
        F.CONF = self.old
        self.dir.cleanup()

    def _bad(self):
        return [n for n in os.listdir(self.dir.name) if n.startswith("fling.json.bad-")]

    def _write(self, data: bytes):
        with open(F.CONF, "wb") as f:
            f.write(data)

    def test_missing(self):
        self.assertEqual(F.load_conf(), {})
        self.assertEqual(self._bad(), [])

    def test_good_and_bom(self):
        self._write(json.dumps({"tv": "192.0.2.5"}).encode())
        self.assertEqual(F.load_conf(), {"tv": "192.0.2.5"})
        self._write(b"\xef\xbb\xbf" + json.dumps({"tv": "192.0.2.6"}).encode())
        self.assertEqual(F.load_conf(), {"tv": "192.0.2.6"})
        self.assertEqual(self._bad(), [])

    def test_corrupt_kept_once(self):
        raw = b'{"tokens": {"192.0.2.5": "abc"'
        self._write(raw)
        self.assertEqual(F.load_conf(), {})
        self.assertEqual(F.load_conf(), {})
        bad = self._bad()
        self.assertEqual(len(bad), 1)
        with open(os.path.join(self.dir.name, bad[0]), "rb") as f:
            self.assertEqual(f.read(), raw)
        F.save_conf({"lang": "en"})
        self.assertEqual(F.load_conf(), {"lang": "en"})
        self.assertEqual(len(self._bad()), 1)

    def test_not_an_object_kept(self):
        self._write(b"[1, 2]")
        self.assertEqual(F.load_conf(), {})
        self.assertEqual(len(self._bad()), 1)

    def test_empty_not_kept(self):
        self._write(b"")
        self.assertEqual(F.load_conf(), {})
        self.assertEqual(self._bad(), [])


class ColorFieldTest(unittest.TestCase):
    def test_image_matches_hsl(self):
        import fling_settings as S
        w = S.ColorField()
        img = w._image()
        W, H = w.width(), w.height()
        for x, y in ((0, 0), (W - 1, 0), (W // 2, H // 2), (W // 3, H - 1), (W - 1, H - 1), (77, 20)):
            want = QColor.fromHsl(round(359 * x / (W - 1)), round(255 - 215 * y / (H - 1)), 128)
            got = img.pixelColor(x, y)
            for a, b in ((got.red(), want.red()), (got.green(), want.green()), (got.blue(), want.blue())):
                self.assertLessEqual(abs(a - b), 6, (x, y, got.name(), want.name()))


class HeldKeyTest(unittest.TestCase):
    def test_hidden_while_held_stops_repeating(self):
        import time
        from PyQt6.QtCore import QPoint, Qt
        from PyQt6.QtTest import QTest
        from PyQt6.QtWidgets import QVBoxLayout, QWidget
        if F.T is None:
            F.T = F.Theme(APP, {})
        n = {"up": 0, "vol": 0}
        pad, _ = F.build_dpad(lambda k: (lambda: n.__setitem__("up", n["up"] + 1)) if k == "up" else (lambda: None))
        ring = pad.findChild(F.DPadRing)
        vol = F.Pill("plus", "+", lambda: n.__setitem__("vol", n["vol"] + 1), repeat=True)
        host = QWidget(); lay = QVBoxLayout(host); lay.addWidget(pad); lay.addWidget(vol)
        host.show()
        QTest.mousePress(ring, Qt.MouseButton.LeftButton, pos=QPoint(ring.width() // 2, 8))
        QTest.mousePress(vol, Qt.MouseButton.LeftButton, pos=QPoint(5, 5))
        QTest.qWait(600)
        self.assertGreater(n["up"], 1)
        self.assertGreater(n["vol"], 1)
        host.hide()
        held = dict(n)
        end = time.monotonic() + 0.6
        while time.monotonic() < end:
            APP.processEvents(); time.sleep(0.02)
        self.assertEqual(n, held)


if __name__ == "__main__":
    unittest.main()
