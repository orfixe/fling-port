# SPDX-License-Identifier: MIT
"""The panel layout (fling_layout): presets, editing, and that no fling.json can move or
hide the locked parts. Run: python -m unittest discover -s desktop/tests"""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_layout as LY  # noqa: E402


class LayoutTest(unittest.TestCase):
    def test_default(self):
        d = LY.normalize(None)
        self.assertEqual(d["order"], ["tv", "modes", "volume", "apps", "keyboard", "cast"])
        self.assertEqual(d["hidden"], [])
        self.assertEqual((d["tiles"], d["keys"], d["preset"]), (0, "m", "classic"))

    def test_presets_valid(self):
        for pid in LY.PRESETS:
            p = LY.preset(pid)
            n = LY.normalize(p)
            self.assertEqual(n["preset"], pid)
            self.assertTrue(LY.same(n, p))
            self.assertEqual(sorted(n["order"]), sorted(LY.MOVABLE))
        self.assertNotEqual(LY.preset("compact")["keys"], LY.preset("big")["keys"])

    def test_unknown_and_bad_entries_dropped(self):
        n = LY.normalize({"order": ["apps", "apps", 7, "nope", None, "tv"],
                          "hidden": ["apps", "credit", "chooser", "menu", "version", "footer", 3, "apps"],
                          "tiles": 99, "keys": "xl", "preset": "evil", "extra": {"x": 1}})
        self.assertEqual(sorted(n["order"]), sorted(LY.MOVABLE))
        self.assertEqual(n["order"], ["apps", "tv", "modes", "volume", "keyboard", "cast"])   # the rest: at their default place
        self.assertEqual(n["hidden"], ["apps"])
        self.assertEqual((n["tiles"], n["keys"], n["preset"]), (0, "m", None))
        self.assertNotIn("extra", n)

    def test_wrong_types(self):
        for raw in ([], "x", 5, {"order": "tv", "hidden": "apps", "tiles": True, "keys": 2}):
            n = LY.normalize(raw)
            self.assertEqual(n["order"], list(LY.MOVABLE))
            self.assertEqual(n["hidden"], [])
            self.assertEqual(n["tiles"], 0)

    def test_locked_never_in_a_layout(self):
        for locked in LY.LOCKED:
            self.assertNotIn(locked, LY.HIDABLE)
            self.assertNotIn(locked, LY.MOVABLE)
            n = LY.normalize({"order": [locked], "hidden": [locked]})
            self.assertNotIn(locked, n["order"])
            self.assertNotIn(locked, n["hidden"])
            self.assertNotIn(locked, LY.toggle(n, locked)["hidden"])

    def test_missing_block_back_at_its_place(self):
        n = LY.normalize({"order": ["keyboard", "tv", "cast"]})
        self.assertEqual(n["order"], ["keyboard", "tv", "modes", "volume", "apps", "cast"])   # after every default predecessor

    def test_move_and_toggle(self):
        d = LY.normalize(None)
        m = LY.move(d, "apps", -1)
        self.assertEqual(m["order"][:4], ["tv", "modes", "apps", "volume"])
        self.assertEqual(LY.move(m, "tv", -1)["order"], m["order"])   # already first
        self.assertIsNone(m["preset"])
        h = LY.toggle(d, "volume")
        self.assertEqual(h["hidden"], ["volume"])
        self.assertEqual(LY.toggle(h, "volume")["hidden"], [])
        self.assertEqual(LY.toggle(d, "quick")["hidden"], ["quick"])
        self.assertEqual(LY.move(d, "quick", 1)["order"], d["order"])  # quick: hide only

    def test_store(self):
        c = {"layout": {"keys": "l"}}
        LY.store(c, LY.preset("classic"))
        self.assertNotIn("layout", c)                 # the default leaves nothing behind
        LY.store(c, LY.preset("big"))
        self.assertEqual(LY.load(c)["preset"], "big")
        self.assertEqual(LY.key_scale(LY.load(c)), LY.KEYS["l"])

    def test_pad(self):
        self.assertIsNone(LY.normalize(None)["pad"])
        for bad in ("mouse", "num", "", 1, True, ["dpad"]):
            self.assertIsNone(LY.normalize({"pad": bad})["pad"])
        n = LY.normalize({"pad": "media"})
        self.assertEqual(n["pad"], "media")
        self.assertIsNone(n["preset"])
        self.assertEqual(LY.toggle(n, "apps")["pad"], "media")      # an edit keeps the pad
        self.assertEqual(LY.move(n, "apps", -1)["pad"], "media")
        self.assertFalse(LY.same(n, LY.normalize(None)))
        # fling.json from before "pad": still the preset it was
        self.assertEqual(LY.normalize({"preset": "big", "order": LY.PRESETS["big"]["order"], "hidden": [],
                                       "tiles": 3, "keys": "l"})["preset"], "big")

    def test_dpad_and_media_presets(self):
        d = LY.preset("dpad")
        self.assertEqual(d["pad"], "dpad")
        self.assertEqual(set(LY.MOVABLE) - set(d["hidden"]), {"tv", "modes", "volume"})   # tv: the power key
        self.assertGreater(LY.ring_scale(d), LY.key_scale(d))
        self.assertLessEqual(round(140 * LY.ring_scale(d)), 340 - 24)   # the ring fits the panel
        m = LY.preset("media")
        self.assertEqual(m["pad"], "media")
        self.assertIn("apps", m["hidden"]); self.assertIn("keyboard", m["hidden"])
        for b in ("cast", "modes", "volume"):
            self.assertNotIn(b, m["hidden"])
        self.assertEqual(LY.ring_scale(m), LY.key_scale(m))
        c = {}
        LY.store(c, m)
        self.assertEqual(LY.load(c)["preset"], "media")
        self.assertIsNone(LY.normalize({**m, "pad": None, "preset": "media"})["preset"])

    def test_texts_have_english(self):
        ru = {r for r, _ in LY.PHRASES}
        for r, e in LY.PHRASES:
            self.assertTrue(r and e and r != e or r == e == "")
        for block in (*LY.BLOCKS, *LY.FIXED):
            self.assertIn((LY.BLOCKS.get(block) or LY.FIXED[block])[0], ru)
        for r in (*(v[0] for v in LY.PRESET_NAMES.values()), *LY.PAD_NAMES):
            self.assertIn(r, ru)

    def test_key_look(self):
        self.assertEqual(LY.look({}), {"keys_style": "tonal", "keys_shape": "round"})
        self.assertEqual(LY.look(None), {"keys_style": "tonal", "keys_shape": "round"})
        self.assertEqual(LY.look({"keys_style": "outline", "keys_shape": "squircle"}),
                         {"keys_style": "outline", "keys_shape": "squircle"})
        self.assertEqual(LY.look({"keys_style": "neon", "keys_shape": 3}),
                         {"keys_style": "tonal", "keys_shape": "round"})
        c = {"keys_style": "ghost", "keys_shape": "square"}
        LY.store_look(c, {"keys_style": "tonal", "keys_shape": "square"})
        self.assertEqual(c, {"keys_shape": "square"})


if __name__ == "__main__":
    unittest.main()
