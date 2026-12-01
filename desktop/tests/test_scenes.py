# SPDX-License-Identifier: MIT
"""Scenes (fling_remote): every step a ready-made scene uses is one the runner knows and the
editor can name, and a scene's keys are real TV keys.
Run: python -m unittest discover -s desktop/tests"""
import os
import sys
import types
import unittest
import unittest.mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_app  # noqa: E402,F401  (binds fling_remote: its tr())
import fling_remote as R  # noqa: E402

STEPS = {"wake", "off", "app", "key", "wait", "sleep", "volume",
         "cast_tab", "cast_clip", "cast", "text", "shot", "live"}


class Scenes(unittest.TestCase):
    def state(self, apps=()):
        return types.SimpleNamespace(tv_app=None, conf={}, device=None, devices=[], _apps=list(apps))

    def test_scene_keys_are_tv_keys(self):
        for key, _title in R.SCENE_KEYS:
            self.assertIn(key, R.K)

    def test_templates_use_known_steps(self):
        with unittest.mock.patch.object(R, "fav_apps", lambda s: s._apps):
            for apps in ((), ({"name": "YouTube", "pkg": "com.google.android.youtube.tv"},)):
                names = set()
                for sc in R.scene_templates(self.state(apps)):
                    self.assertTrue(sc["name"])
                    self.assertNotIn(sc["name"], names)
                    names.add(sc["name"])
                    self.assertTrue(sc["steps"])
                    for st in sc["steps"]:
                        self.assertIn(st["do"], STEPS)
                        if st["do"] == "key":
                            self.assertIn(st["key"], R.K)

    def test_scene_link(self):
        self.assertTrue(R.scene_link_ok("https://example.com/a"))
        self.assertTrue(R.scene_link_ok("http://" + "a" * (R.SCENE_LINK_MAX - 7)))
        for bad in (None, 5, "", "ftp://example.com", "example.com", "file:///c:/x", "https://" + "a" * R.SCENE_LINK_MAX):
            self.assertFalse(R.scene_link_ok(bad), bad)

    def test_every_step_has_words(self):
        samples = [{"do": "cast_tab"}, {"do": "cast_clip"}, {"do": "cast", "url": "https://example.com/a"},
                   {"do": "text", "text": "hello"}, {"do": "shot"}, {"do": "live"},
                   {"do": "key", "key": "down", "n": 3}, {"do": "key", "key": "home"}]
        for st in samples:
            text = R.Remote.step_text(None, st)
            self.assertNotEqual(text, st["do"])
        self.assertTrue(R.Remote.step_text(None, {"do": "key", "key": "down", "n": 3}).endswith("×3"))
        self.assertNotIn("×", R.Remote.step_text(None, {"do": "key", "key": "home"}))


if __name__ == "__main__":
    import unittest.mock  # noqa: F401
    unittest.main()
