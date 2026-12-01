# SPDX-License-Identifier: MIT
"""The Android TV remote session (fling_app.ATV): Turn on / off by what the TV says once the
session is up, and a refused app link is said on the panel.
Seen on a Google TV 14 emulator: SLEEP and WAKEUP are ignored over this protocol, POWER works.
Run: python -m unittest discover -s desktop/tests"""
import logging
import os
import sys
import types
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_app as A  # noqa: E402
import fling_remote as R  # noqa: E402


def atv(is_on):
    keys = []
    remote = types.SimpleNamespace(is_on=is_on, send_key_command=keys.append)
    return types.SimpleNamespace(_send=lambda host, fn: fn(remote)), keys


class Power(unittest.TestCase):
    def test_power_toggles_only_towards_the_state_asked_for(self):
        for is_on, want, sent in ((True, False, [26]), (False, True, [26]), (True, True, []), (False, False, [])):
            a, keys = atv(is_on)
            A.ATV.set_power(a, "192.0.2.20", want)
            self.assertEqual(keys, sent, (is_on, want))

    def test_a_tv_that_says_nothing_gets_the_one_way_key(self):
        a, keys = atv(None)
        A.ATV.set_power(a, "192.0.2.20", False)
        A.ATV.set_power(a, "192.0.2.20", True)
        self.assertEqual(keys, [223, 224])

    def test_the_menu_asks_the_session_not_the_last_known_state(self):
        asked = []
        for tv_on in (None, True, False):          # what the panel last heard: not what decides
            s = types.SimpleNamespace(device={"ip": "192.0.2.20"}, ip="192.0.2.20", tv_paired=True, tv_on=tv_on,
                                      online={}, adb_ok=lambda: False,
                                      atv=types.SimpleNamespace(set_power=lambda ip, on: asked.append((ip, on))))
            rx = types.SimpleNamespace(s=s, wake_box=lambda: self.fail("Wake-on-LAN for a TV that answers"))
            self.assertTrue(R.Remote.tv_off(rx))
            self.assertTrue(R.Remote.tv_on(rx))
        self.assertEqual(asked, [("192.0.2.20", False), ("192.0.2.20", True)] * 3)


class Refusals(unittest.TestCase):
    def test_a_refused_app_link_is_said_once_on_the_panel(self):
        said = []
        log = logging.getLogger("androidtvremote2")
        before = list(log.handlers)
        A.ATV._watch_refusals(types.SimpleNamespace(error=types.SimpleNamespace(emit=said.append)))
        try:
            log.error("Received an error from the device: %s",
                      'value: true message { remote_app_link_launch_request { app_link: "market://launch?id=x" } }')
            log.error("Received an error from the device: %s", "value: true message { remote_key_inject { } }")
            log.error("Something else: %s", "app_link")
        finally:
            for h in log.handlers[:]:
                if h not in before:
                    log.removeHandler(h)
        self.assertEqual(len(said), 1)
        self.assertEqual(A.tr(said[0]) != "", True)


if __name__ == "__main__":
    unittest.main()
