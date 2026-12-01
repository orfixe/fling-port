# SPDX-License-Identifier: MIT
"""A Samsung TV's own apps as tiles (fling_samsung): the tile link keeps the app's id as the TV
gave it, and opening the tile sends exactly that id.
Run: python -m unittest discover -s desktop/tests"""
import os
import sys
import types
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_samsung as SV  # noqa: E402


class Links(unittest.TestCase):
    def test_round_trip(self):
        for aid, typ in (("111299001912", 2), ("org.tizen.browser", 4), ("3201907018807", 2), ("vYmY3ACVaa.emby", 2)):
            self.assertEqual(SV.parse_tizen(SV.tizen_link(aid, typ)), (aid, typ))

    def test_type_defaults_to_2(self):
        self.assertEqual(SV.parse_tizen("tizen:111299001912"), ("111299001912", 2))
        self.assertEqual(SV.parse_tizen(SV.tizen_link("111299001912", None)), ("111299001912", 2))

    def test_other_links_are_not_tizen(self):
        for bad in (None, 5, "", "netflix://", "https://example.com", "tizen:", "tizen:a b:2", "tizen:" + "x" * 121 + ":2",
                    "tizen:id;rm:2"):
            self.assertIsNone(SV.parse_tizen(bad), bad)


class Hub(unittest.TestCase):
    def hub(self, apps, state="ready"):
        sent, asked = [], []
        sam = types.SimpleNamespace(state=state, launch=lambda aid, typ=2, meta="": sent.append((aid, typ)) or True,
                                    request_apps=lambda: asked.append(1) or True)
        h = types.SimpleNamespace(apps=list(apps), samsung=sam, device={"kind": "samsung", "ip": "192.0.2.30"},
                                  _net=lambda: None, _reconnect=lambda: None, _say=lambda t: sent.append(("say", t)))
        h._app_for = lambda link: SV.Hub._app_for(h, link)
        return h, sent, asked

    def test_the_tvs_apps_by_name(self):
        h, _, asked = self.hub([("YouTube", "111299001912", 2), ("emby", "vYmY3ACVaa.emby", 2), ("Internet", "org.tizen.browser", 4)])
        self.assertEqual(SV.Hub.tv_apps(h), [("emby", "tizen:vYmY3ACVaa.emby:2"), ("Internet", "tizen:org.tizen.browser:4"),
                                              ("YouTube", "tizen:111299001912:2")])
        self.assertEqual(asked, [])

    def test_no_list_yet_asks_the_tv_again(self):
        h, _, asked = self.hub([])
        self.assertEqual(SV.Hub.tv_apps(h), [])
        self.assertEqual(asked, [1])
        h, _, asked = self.hub([], state="connecting")
        SV.Hub.tv_apps(h)
        self.assertEqual(asked, [])

    def test_another_tv_starts_without_the_last_ones_apps(self):
        h, _, _ = self.hub([("emby", "vYmY3ACVaa.emby", 2)])
        h._apps_of = "192.0.2.30"
        h._clear = lambda: None
        h.server = types.SimpleNamespace(stop=lambda: None)
        h.net = {}
        h.samsung.connect_to = lambda d: None
        h.samsung.close = lambda: None
        h.state = types.SimpleNamespace(changed=types.SimpleNamespace(emit=lambda: None))
        SV.Hub.select(h, {"kind": "samsung", "ip": "192.0.2.30"})          # the same TV again: its list stays
        self.assertEqual(len(h.apps), 1)
        SV.Hub.select(h, {"kind": "samsung", "ip": "192.0.2.31"})
        self.assertEqual(h.apps, [])
        self.assertEqual(h._apps_of, "192.0.2.31")

    def test_a_tile_opens_that_very_app(self):
        h, sent, _ = self.hub([("emby", "vYmY3ACVaa.emby", 2)])
        SV.Hub.launch(h, "tizen:vYmY3ACVaa.emby:2")
        self.assertEqual(sent, [("vYmY3ACVaa.emby", 2)])

    def test_known_apps_still_open_by_name(self):
        h, sent, _ = self.hub([("YouTube", "111299001912", 2)])
        SV.Hub.launch(h, "vnd.youtube.launch://")
        self.assertEqual(sent, [("111299001912", 2)])


if __name__ == "__main__":
    unittest.main()
