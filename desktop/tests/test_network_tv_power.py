# SPDX-License-Identifier: MIT
"""TVs with their own network remote (Samsung, LG, Roku, Philips, Panasonic): the sleep timer
and "Turn off / on" reach them, play / pause is two keys where the TV has two, a press that
waited behind a silent TV is dropped, and a stopped gateway port is really closed.
Run: python -m unittest discover -s desktop/tests"""
import json
import os
import socket
import sys
import time
import types
import unittest
import unittest.mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(__file__))
import fling_app  # noqa: E402,F401  (binds fling_remote and fling_samsung)
import fling_gateway as GW  # noqa: E402
import fling_nettv as NT  # noqa: E402
import fling_remote as R  # noqa: E402
import fling_samsung as SV  # noqa: E402
from test_nettv import HAVE_QT, _serve, setUpModule, tearDownModule  # noqa: E402,F401  (the TV ports lead to stand-ins)

SAMSUNG = {"kind": "samsung", "ip": "192.0.2.30", "name": "TV", "mac": "aa:bb:cc:dd:ee:01"}
LG = {"kind": "webos", "ip": "192.0.2.31", "name": "LG"}


class _Now:
    """bridge.run that answers at once, on this thread."""
    def run(self, work, cb):
        cb(SV._safe(work))


def hub(device, state="ready", net=None):
    keys, said, calls = [], [], []
    sam = types.SimpleNamespace(
        state=state, key=lambda name: keys.append(name) or sam.state == "ready",
        launch=lambda aid, typ=2, meta="": calls.append(("launch", aid)) or sam.state == "ready",
        connect_to=lambda d: calls.append(("connect", d["ip"])))
    h = types.SimpleNamespace(device=device, samsung=sam, apps=[], bridge=_Now(), _pause_next=True,
                              _off_busy=False, _off_when_ready=None,
                              _net=lambda: net, _reconnect=lambda: calls.append(("reconnect",)),
                              _say=lambda t: said.append(t), _clear=lambda: None)
    h._app_for = lambda link: SV.Hub._app_for(h, link)
    return h, keys, said, calls


class PowerOff(unittest.TestCase):
    def test_samsung_that_is_on_gets_the_power_key(self):
        h, keys, _, _ = hub(dict(SAMSUNG))
        with unittest.mock.patch.object(SV, "device_info", lambda ip, t=2.5: {"power": "on"}):
            self.assertTrue(SV.Hub.power_off(h))
        self.assertEqual(keys, ["KEY_POWER"])

    def test_samsung_in_standby_is_left_asleep(self):
        h, keys, _, _ = hub(dict(SAMSUNG))
        with unittest.mock.patch.object(SV, "device_info", lambda ip, t=2.5: {"power": "standby"}):
            self.assertTrue(SV.Hub.power_off(h))
        self.assertEqual(keys, [])                       # its power key toggles: it would turn on

    def test_samsung_that_doesnt_answer_gets_no_key(self):
        for state in ("ready", "error"):
            h, keys, _, calls = hub(dict(SAMSUNG), state=state)
            with unittest.mock.patch.object(SV, "device_info", lambda ip, t=2.5: None):
                self.assertTrue(SV.Hub.power_off(h))
            self.assertEqual((keys, calls), ([], []))    # a key on a guess would turn a sleeping TV on

    def test_samsung_on_with_a_dropped_link_goes_off_once_it_is_back(self):
        h, keys, _, calls = hub(dict(SAMSUNG), state="error")
        h.state = types.SimpleNamespace(changed=types.SimpleNamespace(emit=lambda: None))
        h.power_off = lambda: SV.Hub.power_off(h)
        with unittest.mock.patch.object(SV, "device_info", lambda ip, t=2.5: {"power": "on"}):
            SV.Hub.power_off(h)
            self.assertEqual((keys, calls), ([], [("connect", SAMSUNG["ip"])]))
            h.samsung.state = "ready"
            SV.Hub._on_remote(h, "ready")
            SV.Hub._on_remote(h, "ready")
        self.assertEqual(keys, ["KEY_POWER"])            # once

    def test_samsung_that_went_to_standby_while_the_link_came_back_is_left_asleep(self):
        h, keys, _, calls = hub(dict(SAMSUNG), state="error")
        h.state = types.SimpleNamespace(changed=types.SimpleNamespace(emit=lambda: None))
        h.power_off = lambda: SV.Hub.power_off(h)
        power = {"now": "on"}
        with unittest.mock.patch.object(SV, "device_info", lambda ip, t=2.5: {"power": power["now"]}):
            SV.Hub.power_off(h)
            power["now"] = "standby"
            h.samsung.state = "ready"
            SV.Hub._on_remote(h, "ready")
        self.assertEqual(keys, [])

    def test_two_requests_at_once_send_one_key(self):
        h, keys, _, _ = hub(dict(SAMSUNG))
        waiting = []
        h.bridge = types.SimpleNamespace(run=lambda work, cb: waiting.append((work, cb)))
        with unittest.mock.patch.object(SV, "device_info", lambda ip, t=2.5: {"power": "on"}):
            SV.Hub.power_off(h)
            SV.Hub.power_off(h)
            self.assertEqual(len(waiting), 1)
            work, cb = waiting[0]
            cb(work())
        self.assertEqual(keys, ["KEY_POWER"])

    def test_another_tv_chosen_meanwhile_gets_nothing(self):
        h, keys, _, _ = hub(dict(SAMSUNG))

        def info(ip, t=2.5):
            h.device = dict(SAMSUNG, ip="192.0.2.99")
            return {"power": "on"}
        with unittest.mock.patch.object(SV, "device_info", info):
            SV.Hub.power_off(h)
        self.assertEqual(keys, [])

    def test_lg_roku_philips_get_the_off_key(self):
        sent = []
        net = types.SimpleNamespace(key=lambda code: sent.append(code) or True, state="ready")
        h, keys, _, _ = hub(dict(LG), net=net)
        self.assertTrue(SV.Hub.power_off(h))
        self.assertEqual((sent, keys), ([223], []))

    def test_miracast_cant(self):
        h, keys, _, _ = hub({"kind": "miracast", "ip": "wfd:TV", "name": "TV"})
        self.assertFalse(SV.Hub.power_off(h))


class RemoteMenu(unittest.TestCase):
    """fling_remote.Remote.tv_off / tv_on: what the sleep timer, a scene and the "⋯" menu call."""
    def rx(self, device, ready=True, off=True):
        calls, errors = [], []
        sv = types.SimpleNamespace(ready=ready, power_off=lambda: calls.append("off") or off,
                                   power_on=lambda: calls.append("on"))
        s = types.SimpleNamespace(device=device, ip=device["ip"], sv=sv, tv_paired=False, adb_ok=lambda: False,
                                  online={}, _set=lambda **kw: errors.append(kw.get("last_error")))
        return types.SimpleNamespace(s=s, wake_box=lambda: self.fail("a box's Wake-on-LAN for a network TV")), calls, errors

    def test_off_goes_to_the_tvs_own_remote(self):
        for d in (SAMSUNG, LG, {"kind": "roku", "ip": "192.0.2.32"}, {"kind": "philips", "ip": "192.0.2.33"},
                  {"kind": "viera", "ip": "192.0.2.34"}):
            rx, calls, errors = self.rx(dict(d))
            self.assertTrue(R.Remote.tv_off(rx), d)
            self.assertEqual((calls, errors), (["off"], []), d)

    def test_off_says_so_when_the_tv_cant(self):
        rx, calls, errors = self.rx({"kind": "miracast", "ip": "wfd:TV"}, off=False)
        self.assertFalse(R.Remote.tv_off(rx))
        self.assertEqual(len(errors), 1)

    def test_on_wakes_only_a_tv_that_isnt_answering(self):
        rx, calls, _ = self.rx(dict(SAMSUNG), ready=True)
        self.assertTrue(R.Remote.tv_on(rx))
        self.assertEqual(calls, [])
        rx, calls, _ = self.rx(dict(LG), ready=False)
        self.assertTrue(R.Remote.tv_on(rx))
        self.assertEqual(calls, ["on"])
        # a Roku's or a Philips's "ready" only says the last request was answered: it may be off since
        for kind in ("roku", "philips"):
            rx, calls, _ = self.rx({"kind": kind, "ip": "192.0.2.32"}, ready=True)
            self.assertTrue(R.Remote.tv_on(rx))
            self.assertEqual(calls, ["on"], kind)


class SamsungKeys(unittest.TestCase):
    def test_play_pause_is_two_keys(self):
        h, keys, _, _ = hub(dict(SAMSUNG))
        for _ in range(3):
            SV.Hub.key(h, 85)
        SV.Hub.key(h, 19)
        self.assertEqual(keys, ["KEY_PAUSE", "KEY_PLAY", "KEY_PAUSE", "KEY_UP"])

    def test_a_press_that_didnt_go_doesnt_flip_it(self):
        h, keys, _, calls = hub(dict(SAMSUNG), state="off")
        SV.Hub.key(h, 85)
        h.samsung.state = "ready"
        SV.Hub.key(h, 85)
        self.assertEqual(keys, ["KEY_PAUSE", "KEY_PAUSE"])
        self.assertEqual(calls, [("reconnect",)])

    def test_a_tile_on_a_dropped_link_connects_again(self):
        h, _, said, calls = hub(dict(SAMSUNG), state="off")
        SV.Hub.launch(h, "tizen:111299001912:2")
        self.assertEqual(calls, [("launch", "111299001912"), ("reconnect",)])
        h, _, said, calls = hub(dict(SAMSUNG))
        h._pause_next = False
        SV.Hub.launch(h, "tizen:111299001912:2")
        self.assertEqual(calls, [("launch", "111299001912")])
        self.assertTrue(h._pause_next)                   # a new app plays: the next press pauses
        SV.Hub.launch(h, "some.unknown.app")
        self.assertEqual(len(said), 1)

    def test_turning_on_doesnt_take_the_remote_from_another_tv(self):
        h, _, _, calls = hub(dict(SAMSUNG), state="off")
        later = []
        timer = types.SimpleNamespace(singleShot=lambda ms, fn: later.append(fn))
        with unittest.mock.patch.object(SV, "QTimer", timer), unittest.mock.patch.object(SV, "wake", lambda *a: True), \
                unittest.mock.patch.object(SV, "device_info", lambda ip, t=2.5: {"power": "on"}):
            SV.Hub.power_on(h)
            h.device = dict(SAMSUNG, ip="192.0.2.99")     # another Samsung is chosen before the TV answers
            later.pop(0)()
            self.assertEqual(calls, [])
            h2, _, _, calls2 = hub(dict(SAMSUNG), state="off")
            SV.Hub.power_on(h2)
            later.pop(0)()
            self.assertEqual(calls2, [("connect", SAMSUNG["ip"])])


@unittest.skipUnless(HAVE_QT, "PyQt6 with QtWebSockets is not installed")
class NetRemotes(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        from PyQt6.QtCore import QCoreApplication
        cls.app = QCoreApplication.instance() or QCoreApplication([])

    def setUp(self):
        self.conf, self.saves = {}, []
        self.remotes = NT.make_remotes(self.conf, lambda: self.saves.append(1))
        self.servers = []

    def tearDown(self):
        for r in self.remotes.values():
            r.close()
        for s in self.servers:
            s.shutdown()
            s.server_close()

    def pump(self, until, sec=5.0):
        end = time.monotonic() + sec
        while time.monotonic() < end:
            self.app.processEvents()
            if until():
                return True
            time.sleep(0.005)
        return False

    def test_a_press_that_waited_too_long_is_dropped(self):
        r = self.remotes["roku"]
        r.tv = {"ip": "192.0.2.32", "kind": "roku"}
        ran = []
        r._q.put((r._gen, lambda: ran.append("old"), False, time.monotonic() - NT.STALE_PRESS - 1))
        r._q.put((r._gen, lambda: ran.append("hello"), False, None))       # the hello never goes stale
        r._do(lambda: ran.append("new"), ok=False)
        self.assertTrue(self.pump(lambda: len(ran) == 2), ran)
        self.assertEqual(ran, ["hello", "new"])

    def test_panasonic_play_pause_is_two_keys(self):
        srv, h = _serve(55000, {"/nrc/ddd.xml": "<root><friendlyName>Viera</friendlyName>"
                                                "<manufacturer>Panasonic</manufacturer></root>"})
        self.servers.append(srv)
        r = self.remotes["viera"]
        r.connect_to({"ip": "127.0.0.1", "kind": "viera", "name": "tv"})
        self.assertTrue(self.pump(lambda: r.state == "ready"))
        r.key(85); r.key(85); r.key(85)
        posts = lambda: [b for m, _p, b, _ in h.seen if m == "POST"]
        self.assertTrue(self.pump(lambda: len(posts()) == 3), h.seen)
        self.assertEqual(["PAUSE" in b for b in posts()], [True, False, True])
        self.assertIn("NRC_PLAY-ONOFF", posts()[1])

    def test_lg_key_is_kept_under_the_tvs_mac_too(self):
        r = self.remotes["webos"]
        r.tv = {"ip": "192.0.2.31", "kind": "webos"}
        r.state = "connecting"
        r._on_message(json.dumps({"type": "registered", "id": "reg", "payload": {"client-key": "k1"}}))
        self.assertEqual(self.conf["webos_keys"], {"192.0.2.31": "k1"})
        r._on_message(json.dumps({"type": "response", "id": "net",
                                  "payload": {"wiredInfo": {"macAddress": "AA:BB:CC:DD:EE:03"}}}))
        self.assertEqual(self.conf["webos_keys"], {"192.0.2.31": "k1", "aa:bb:cc:dd:ee:03": "k1"})
        # the same TV under a new address: found by its MAC, so it doesn't ask on its screen again
        moved = {"ip": "192.0.2.77", "mac": "aa:bb:cc:dd:ee:03"}
        self.assertEqual(NT._webos_key(moved, self.conf), "k1")
        r.tv, r.state = moved, "connecting"
        r._on_message(json.dumps({"type": "registered", "id": "reg", "payload": {"client-key": "k2"}}))
        self.assertEqual(self.conf["webos_keys"]["aa:bb:cc:dd:ee:03"], "k2")
        # another address that claims the same MAC doesn't replace that TV's key
        r.tv, r.state = {"ip": "192.0.2.88", "kind": "webos"}, "connecting"
        r._on_message(json.dumps({"type": "registered", "id": "reg", "payload": {"client-key": "other"}}))
        r._on_message(json.dumps({"type": "response", "id": "net",
                                  "payload": {"wiredInfo": {"macAddress": "AA:BB:CC:DD:EE:03"}}}))
        self.assertEqual(self.conf["webos_keys"]["aa:bb:cc:dd:ee:03"], "k2")


class GatewayStop(unittest.TestCase):
    def test_a_stopped_port_is_closed_and_free(self):
        tv = socket.socket()
        tv.bind(("127.0.0.1", 0))
        tv.listen(4)
        probe = socket.socket()
        probe.bind(("127.0.0.1", 0))
        lp = probe.getsockname()[1]
        probe.close()
        orig, GW.is_tailnet_ip = GW.is_tailnet_ip, lambda ip: ip.startswith("127.")
        f = g = None
        try:
            f = GW.Forward(None, "127.0.0.1", lp, "127.0.0.1", tv.getsockname()[1], "ADB")
            self.assertTrue(f.start(), f.error)
            with socket.create_connection(("127.0.0.1", lp), timeout=3):
                pass
            f.stop()
            with self.assertRaises(OSError):             # nobody listens there any more
                socket.create_connection(("127.0.0.1", lp), timeout=1).close()
            g = GW.Forward(None, "127.0.0.1", lp, "127.0.0.1", tv.getsockname()[1], "ADB")
            self.assertTrue(g.start(), g.error)          # and the port can be taken again at once
        finally:
            GW.is_tailnet_ip = orig
            for x in (f, g):
                if x is not None:
                    x.stop()
            tv.close()


class Search(unittest.TestCase):
    def test_search_runs_and_gives_pairs(self):
        got = NT.ssdp_search(("urn:flingport-test:none:1",), timeout=0.3, mx=1)
        self.assertIsInstance(got, list)
        for text, ip in got:
            self.assertIsInstance(text, str)
            self.assertIsInstance(ip, str)

    def test_local_addresses_leave_loopback_out(self):
        for a in NT.local_ipv4():
            self.assertFalse(a.startswith(("127.", "169.254.")), a)


if __name__ == "__main__":
    unittest.main()
