# SPDX-License-Identifier: MIT
"""Tonal colours (fling_themes.tonal): readable pairs for every theme and accent.
Run: python -m unittest discover -s desktop/tests"""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_themes as TH  # noqa: E402


def _lum(h):
    r, g, b = (TH._lin(int(h[i:i + 2], 16) / 255) for i in (1, 3, 5))
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def contrast(a, b):
    la, lb = sorted((_lum(a), _lum(b)), reverse=True)
    return (la + 0.05) / (lb + 0.05)


class TonalTest(unittest.TestCase):
    def test_tone_scale(self):
        self.assertEqual(round(TH.tone("#000000")), 0)
        self.assertEqual(round(TH.tone("#ffffff")), 100)
        for t in (10, 30, 50, 80, 90):
            self.assertLess(abs(TH.tone(TH.at_tone(1.0, 0.1, t)) - t), 1.0)

    def test_pairs_readable_everywhere(self):
        accents = {p[5] for p in TH.PRESETS.values()} | {c for pair in TH.ACCENTS.values() for c in pair}
        for pid, (_, _, dark, bg, _fg, _own) in TH.PRESETS.items():
            for acc in accents:
                r = TH.tonal(acc, bg, dark)
                for a, b in (("tonal", "on_tonal"), ("primary", "on_primary"),
                             ("primary_container", "on_primary_container")):
                    self.assertGreaterEqual(contrast(r[a], r[b]), 4.5, (pid, acc, a))
                self.assertGreaterEqual(contrast(r["tonal"], bg), 1.2, (pid, acc))   # keys stand out

    def test_grey_accent_gives_grey_keys(self):
        r = TH.tonal("#a1a1a6", "#000000", True)
        ch = [int(r["tonal"][i:i + 2], 16) for i in (1, 3, 5)]
        self.assertLessEqual(max(ch) - min(ch), 4)


if __name__ == "__main__":
    unittest.main()
