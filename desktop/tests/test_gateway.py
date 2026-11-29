# SPDX-License-Identifier: MIT
"""fling_gateway: forwards, the tailnet-only rule, port clashes, the conf switch.

A fake "TV" is an echo server on 127.0.0.1; the gateway listens on 127.0.0.2 (loopback) —
the source check is relaxed for loopback by patching is_tailnet_ip in the forward module."""
import json
import os
import socket
import sys
import threading
import time
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_gateway as GW  # noqa: E402


def echo_server():
    s = socket.socket()
    s.bind(("127.0.0.1", 0))
    s.listen(4)

    def run():
        while True:
            try:
                c, _ = s.accept()
            except OSError:
                return

            def serve(c=c):
                with c:
                    while True:
                        d = c.recv(65536)
                        if not d:
                            return
                        c.sendall(d)
            threading.Thread(target=serve, daemon=True).start()
    threading.Thread(target=run, daemon=True).start()
    return s, s.getsockname()[1]


def free_port():
    s = socket.socket()
    s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]
    s.close()
    return p


class TailnetRule(unittest.TestCase):
    def test_range(self):
        self.assertTrue(GW.is_tailnet_ip("100.64.0.1"))
        self.assertTrue(GW.is_tailnet_ip("100.127.255.254"))
        self.assertFalse(GW.is_tailnet_ip("100.128.0.1"))
        self.assertFalse(GW.is_tailnet_ip("192.0.2.20"))
        self.assertFalse(GW.is_tailnet_ip("127.0.0.1"))
        self.assertFalse(GW.is_tailnet_ip("bogus"))

    def test_ports_for(self):
        p = GW.ports_for("androidtv", adb_port=37000)
        self.assertIn(("ADB", 5555, 37000), p)
        self.assertIn(("Пульт", 6466, 6466), p)
        self.assertEqual([lp for _, lp, _ in GW.ports_for("samsung")], [8001, 8002, 9197])


class Forwarding(unittest.TestCase):
    def setUp(self):
        self._orig = GW.is_tailnet_ip
        GW.is_tailnet_ip = lambda ip: ip.startswith("127.")
        self.tv, self.tv_port = echo_server()

    def tearDown(self):
        GW.is_tailnet_ip = self._orig
        self.tv.close()

    def test_round_trip_and_counts(self):
        lp = free_port()
        f = GW.Forward(None, "127.0.0.1", lp, "127.0.0.1", self.tv_port, "ADB")
        self.assertTrue(f.start(), f.error)
        try:
            with socket.create_connection(("127.0.0.1", lp), timeout=3) as c:
                c.sendall(b"hello tv")
                self.assertEqual(c.recv(64), b"hello tv")
                big = os.urandom(600_000)
                c.sendall(big)
                got = b""
                while len(got) < len(big):
                    got += c.recv(1 << 20)
                self.assertEqual(got, big)
            time.sleep(0.2)
            self.assertEqual(f.total, 1)
            self.assertIsNotNone(GW.self_test("127.0.0.1", lp, f))
            time.sleep(0.2)
            self.assertEqual(f.active, 0)
            self.assertGreaterEqual(f.bytes[0], 2 * 600_000)
        finally:
            f.stop()

    def test_refuses_non_tailnet_source(self):
        GW.is_tailnet_ip = lambda ip: False
        lp = free_port()
        f = GW.Forward(None, "127.0.0.1", lp, "127.0.0.1", self.tv_port, "ADB")
        self.assertTrue(f.start())
        try:
            with socket.create_connection(("127.0.0.1", lp), timeout=3) as c:
                c.settimeout(2)
                self.assertEqual(c.recv(8), b"")       # closed without reaching the TV
            self.assertEqual(f.total, 0)
        finally:
            f.stop()

    def test_tv_down_is_reported(self):
        dead = free_port()
        lp = free_port()
        f = GW.Forward(None, "127.0.0.1", lp, "127.0.0.1", dead, "ADB")
        self.assertTrue(f.start())
        try:
            self.assertIsNone(GW.self_test("127.0.0.1", lp, f, timeout=5))
            time.sleep(0.1)
            self.assertTrue(f.fail)
        finally:
            f.stop()

    def test_busy_port(self):
        lp = free_port()
        a = GW.Forward(None, "127.0.0.1", lp, "127.0.0.1", self.tv_port, "ADB")
        b = GW.Forward(None, "127.0.0.1", lp, "127.0.0.1", self.tv_port, "ADB")
        self.assertTrue(a.start())
        try:
            self.assertFalse(b.start())
            self.assertEqual(b.error, "порт занят другой программой")
        finally:
            a.stop()


class GatewaySync(unittest.TestCase):
    def test_conf_drives_forwards_and_clashes(self):
        conf = {"gateway": {"on": True, "tvs": ["192.0.2.20", "192.0.2.21", "192.0.2.30"]}}
        devs = {"192.0.2.20": ("Mi TV Stick 4K", "androidtv", 5555),
                "192.0.2.21": ("Гостиная", "androidtv", 5555),          # same ports: clashes
                "192.0.2.30": ("Samsung Q80 (55)", "samsung", 5555)}   # own ports: fits
        gw = GW.Gateway(conf, devs.get, lambda: "127.0.0.1")
        made = []

        class FakeForward(GW.Forward):
            def start(self):
                made.append((self.port, self.tv_ip))
                self.sock = object()
                return True

            def stop(self):
                self.sock = None

        orig, GW.Forward = GW.Forward, FakeForward
        try:
            gw._sync()
        finally:
            GW.Forward = orig
        ports = {p: ip for p, ip in made}
        self.assertEqual(ports[5555], "192.0.2.20")
        self.assertEqual(ports[8001], "192.0.2.30")
        self.assertNotIn("192.0.2.21", ports.values())
        self.assertTrue(all(c[0] == "192.0.2.21" for c in gw.clashes))
        self.assertEqual({c[2] for c in gw.clashes}, {"Mi TV Stick 4K"})

    def test_off_and_no_tailnet(self):
        conf = {"gateway": {"on": False, "tvs": ["192.0.2.20"]}}
        gw = GW.Gateway(conf, lambda ip: ("TV", "androidtv", 5555), lambda: "")
        gw._sync()
        self.assertEqual(gw.forwards, {})
        gw.set_on(True)
        gw._sync()
        self.assertEqual(gw.error, "no-tailnet")
        self.assertEqual(gw.forwards, {})
        self.assertTrue(conf["gateway"]["on"])
        gw.set_tv("192.0.2.20", False)
        self.assertEqual(gw.tvs(), [])


class Advanced(unittest.TestCase):
    def test_parse_extra(self):
        want = {"listen": 15555, "tv": "192.0.2.21", "port": 5555}
        for t in ("15555 → 192.0.2.21:5555", "15555->192.0.2.21:5555", "15555 192.0.2.21 5555",
                  " 15555=192.0.2.21:5555 "):
            self.assertEqual(GW.parse_extra(t), want, t)
        for bad in ("", "abc", "70000 → 192.0.2.21:5555", "15555 → 127.0.0.1:5555", "15555 → 0.0.0.0:1",
                    "15555 → 192.0.2.300:5555", "15555 → 192.0.2.21:0"):
            self.assertIsNone(GW.parse_extra(bad), bad)

    def test_in_net(self):
        import ipaddress
        self.assertTrue(GW.in_net("100.70.1.2", None))
        self.assertFalse(GW.in_net("192.0.2.5", None))
        zt = ipaddress.IPv4Network("10.147.17.0/24")
        self.assertTrue(GW.in_net("10.147.17.9", zt))
        self.assertFalse(GW.in_net("10.147.18.9", zt))
        self.assertFalse(GW.in_net("100.70.1.2", zt))      # another VPN's network: refused

    def test_extra_forwards_and_clash(self):
        import ipaddress
        conf = {"gateway": {"on": True, "tvs": ["192.0.2.20"],
                            "extra": [{"listen": 15555, "tv": "192.0.2.21", "port": 5555},
                                      {"listen": 5555, "tv": "192.0.2.22", "port": 5555},
                                      {"listen": "bad"}]}}
        gw = GW.Gateway(conf, lambda ip: ("Living room", "androidtv", 5555),
                        lambda: ("10.147.17.5", ipaddress.IPv4Network("10.147.17.0/24")))
        made = {}

        class Fake(GW.Forward):
            def start(self):
                made[self.port] = (self.tv_ip, self.tv_port, self.label)
                self.sock = object()
                return True

            def stop(self):
                self.sock = None
        orig, GW.Forward = GW.Forward, Fake
        try:
            gw._sync()
        finally:
            GW.Forward = orig
        self.assertEqual(made[15555], ("192.0.2.21", 5555, "Свой"))
        self.assertEqual(made[5555][0], "192.0.2.20")           # the chosen TV keeps its port
        self.assertIn(("192.0.2.22", 5555, "Living room"), gw.clashes)
        self.assertEqual(len(gw.extra()), 2)                      # the broken entry is ignored
        self.assertTrue(gw.allowed("10.147.17.77"))
        self.assertFalse(gw.allowed("100.70.1.2"))
        ports, net = GW.firewall_spec(gw)
        self.assertIn("15555", ports.split(","))
        self.assertEqual(net, "10.147.17.0/24")
        js = json.loads(gw.status_json())
        self.assertEqual(js["network"], "10.147.17.0/24")
        self.assertEqual(js["iface"], "tailscale")
        gw.remove_extra(15555)
        self.assertEqual([e["listen"] for e in gw.extra()], [5555])

    def test_log_records_connections(self):
        GW_is = GW.is_tailnet_ip
        tv, tv_port = echo_server()
        gw = GW.Gateway({"gateway": {}}, lambda ip: None, lambda: "")
        GW.is_tailnet_ip = lambda ip: ip.startswith("127.")
        try:
            lp = free_port()
            f = GW.Forward(gw, "127.0.0.1", lp, "127.0.0.1", tv_port, "ADB")
            self.assertTrue(f.start())
            with socket.create_connection(("127.0.0.1", lp), timeout=3) as c:
                c.sendall(b"abc"); c.recv(8)
            time.sleep(0.3)
            f.stop()
            last = gw.log[-1]
            self.assertEqual(last["port"], lp)
            self.assertEqual(last["bytes"], 6)                    # 3 there, 3 back
            self.assertEqual(last["error"], "")
        finally:
            GW.is_tailnet_ip = GW_is
            tv.close()


if __name__ == "__main__":
    unittest.main()
