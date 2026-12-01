# SPDX-License-Identifier: MIT
"""Fling Agent's report parsing and the catalog's choice of build for old / 32-bit TVs."""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import fling_tvagent as AG  # noqa: E402


class AgentRows(unittest.TestCase):
    def test_content_query_rows(self):
        out = ("Row: 0 key=agent, value=app\n"
               "Row: 1 key=sdk, value=34\n"
               "Row: 2 key=abis, value=arm64-v8a,armeabi-v7a,armeabi\n"
               "Row: 3 key=problem, value=disk_low\t312 MB\n"
               "Row: 4 key=problem, value=wifi_weak\t-81 dBm\n"
               "Row: 5 key=fixed, value=low_power_standby_enabled=0\n")
        r = AG.parse_rows(out)
        self.assertEqual(r["kv"]["sdk"], "34")
        self.assertEqual(r["kv"]["abis"], "arm64-v8a,armeabi-v7a,armeabi")
        self.assertEqual(r["problems"], [("disk_low", "312 MB"), ("wifi_weak", "-81 dBm")])
        self.assertEqual(r["fixed"], ["low_power_standby_enabled=0"])

    def test_dex_lines(self):
        r = AG.parse_rows("agent\tadb\nsdk\t21\nproblem\tnet_standby_off\tlow_power_standby_enabled=1\n")
        self.assertEqual(r["kv"]["sdk"], "21")
        self.assertEqual(r["problems"], [("net_standby_off", "low_power_standby_enabled=1")])

    def test_describe(self):
        self.assertIn("312 MB", AG.describe("disk_low", "312 MB"))
        self.assertEqual(AG.describe("unknown_code", ""), "unknown_code")
        for code in AG.FIXABLE:
            self.assertIn(code, AG.PROBLEMS)


class CatalogBuilds(unittest.TestCase):
    def setUp(self):
        import fling_catalog as C
        self.C = C

    def test_own_processor_before_universal(self):
        have = {"": "app-universal.apk", "armeabi-v7a": "app-v7a.apk", "arm64-v8a": "app-arm64.apk"}
        self.assertEqual(self.C._pick_abi(["armeabi-v7a"], have), "armeabi-v7a")     # 32-bit userspace TV
        self.assertEqual(self.C._pick_abi(["arm64-v8a", "armeabi-v7a"], have), "arm64-v8a")
        self.assertEqual(self.C._pick_abi(["x86"], have), "")                          # no x86 build: universal
        self.assertIsNone(self.C._pick_abi(["x86", self.C.NO_UNIVERSAL], have))
        self.assertEqual(self.C._pick_abi(["armeabi-v7a"], {"": "a.apk"}), "")

    def test_fdroid_respects_old_android(self):
        entry = {"versions": {
            "new": {"manifest": {"versionCode": 30, "usesSdk": {"minSdkVersion": 26}, "nativecode": []}},
            "old": {"manifest": {"versionCode": 20, "usesSdk": {"minSdkVersion": 21}, "nativecode": []}},
        }}
        v, abi = self.C.fdroid_pick(entry, ["armeabi-v7a"], sdk=23)
        self.assertEqual(v["manifest"]["versionCode"], 20)
        v, abi = self.C.fdroid_pick(entry, ["armeabi-v7a"], sdk=34)
        self.assertEqual(v["manifest"]["versionCode"], 30)
        with self.assertRaises(Exception):
            self.C.fdroid_pick(entry, ["armeabi-v7a"], sdk=19)


class FakeAgent:
    """Fling Agent's control link (android/tvagent/Link.java) on 127.0.0.1, protocol 1."""

    def __init__(self, hello=True):
        import socket
        import threading
        self.srv = socket.socket()
        self.srv.bind(("127.0.0.1", 0))
        self.srv.listen(4)
        self.port = self.srv.getsockname()[1]
        self.hello, self.level, self.seen = hello, 3, []
        threading.Thread(target=self._serve, daemon=True).start()

    def _serve(self):
        import json
        while True:
            try:
                c, _ = self.srv.accept()
            except OSError:
                return
            if not self.hello:                      # an agent before 6: adb accepts, nobody answers
                c.close()
                continue
            f = c.makefile("rwb")

            def send(o):
                f.write((json.dumps(o) + "\n").encode())
                f.flush()
            send({"ev": "hello", "proto": 1, "code": 6, "features": ["ping", "now", "launch", "volume", "sub"],
                  "perm": {"usage": True, "media": True}})
            for raw in f:
                req = json.loads(raw)
                self.seen.append(req)
                op, rid = req["op"], req["id"]
                if op == "ping":
                    send({"id": rid, "ok": True, "t": 1})
                elif op == "launch":
                    if req.get("pkg") == "com.example.none":
                        send({"id": rid, "ok": False, "err": "missing"})
                    else:
                        send({"id": rid, "ok": True})
                elif op == "volume":
                    if "set" in req:
                        self.level = req["set"]
                    send({"id": rid, "ok": True, "volume": {"level": self.level, "max": 15, "muted": False}})
                elif op == "sub":
                    send({"id": rid, "ok": True})
                    send({"ev": "fg", "pkg": "com.example.player"})
                elif op == "now":
                    send({"id": rid, "ok": True, "fg": "com.example.player", "uptime": 10000, "sessions": [
                        {"pkg": "com.example.player", "state": 3, "pos": 5000, "speed": 1.0, "upd": 8000,
                         "title": "Song", "artist": "Band", "dur": 200000}]})
                else:
                    send({"id": rid, "ok": False, "err": "unknown_op"})

    def close(self):
        self.srv.close()


class Frozen(unittest.TestCase):
    """An agent the TV froze keeps its socket open and never answers."""
    class Silent:
        alive = True
        closed = False

        def call(self, op, timeout=4.0, **args):
            raise AG.AgentError("timeout")

        def close(self):
            self.closed = True

    class Awake(Silent):
        def call(self, op, timeout=4.0, **args):
            return {"ok": True}

    def test_silent_link_is_dropped(self):
        lk = self.Silent()
        AG._links["tv:1"] = lk
        try:
            self.assertFalse(AG.answering("tv:1", lk, timeout=0.1))
            self.assertTrue(lk.closed)
            self.assertNotIn("tv:1", AG._links)
            self.assertIsNone(AG.link_for("adb", "tv:1"))      # not tried again at once
        finally:
            AG._links.pop("tv:1", None); AG._link_miss.pop("tv:1", None)

    def test_answering_link_stays(self):
        lk = self.Awake()
        AG._links["tv:2"] = lk
        try:
            self.assertTrue(AG.answering("tv:2", lk))
            self.assertIs(AG._links.get("tv:2"), lk)
        finally:
            AG._links.pop("tv:2", None)


class Link(unittest.TestCase):
    def setUp(self):
        self.agent = FakeAgent()
        self.events = []
        self.lk = AG.AgentLink(None, "fake", on_event=self.events.append, port=self.agent.port)
        self.assertTrue(self.lk.open())

    def tearDown(self):
        self.lk.close()
        self.agent.close()

    def test_hello_and_features(self):
        self.assertEqual(self.lk.code, 6)
        self.assertTrue(self.lk.has("launch"))
        self.assertFalse(self.lk.has("text"))
        self.assertTrue(self.lk.perm("media"))

    def test_requests(self):
        self.assertLess(self.lk.ping(), 3000)
        self.assertIsNone(self.lk.launch(pkg="com.example.player"))
        self.assertEqual(self.lk.launch(pkg="com.example.none"), "missing")
        self.assertIsNone(self.lk.launch(uri="example://watch/1"))
        self.assertEqual(self.agent.seen[-1], {"id": self.agent.seen[-1]["id"], "op": "launch", "uri": "example://watch/1"})
        self.assertEqual(self.lk.volume(set=9)["level"], 9)
        with self.assertRaises(AG.AgentError):
            self.lk.call("text", s="x")

    def test_events(self):
        import time
        self.lk.subscribe(("fg", "media"))
        for _ in range(50):
            if self.events:
                break
            time.sleep(0.02)
        self.assertEqual(self.events, [{"ev": "fg", "pkg": "com.example.player"}])
        self.assertEqual(self.lk.subs, ("fg", "media"))

    def test_now_playing(self):
        d = AG.now_playing(self.lk.now())
        self.assertEqual((d["state"], d["title"], d["artist"], d["package"]), ("PLAYING", "Song", "Band", "com.example.player"))
        self.assertAlmostEqual(d["elapsed"], 7.0)
        self.assertEqual(d["duration"], 200)

    def test_closed(self):
        self.agent.close()
        self.lk.close()
        self.assertFalse(self.lk.alive)
        with self.assertRaises(AG.AgentError):
            self.lk.ping()


class LinkCompat(unittest.TestCase):
    def test_old_agent(self):
        a = FakeAgent(hello=False)
        try:
            self.assertFalse(AG.AgentLink(None, "fake", port=a.port).open())
        finally:
            a.close()

    def test_now_playing_rules(self):
        self.assertIsNone(AG.now_playing({"sessions": None}))           # no media access: dumpsys
        self.assertEqual(AG.now_playing({"sessions": []}), {"state": "IDLE"})
        d = AG.now_playing({"uptime": 0, "sessions": [
            {"pkg": "com.google.android.apps.mediashell", "state": 3, "pos": 0, "title": "Cast"},
            {"pkg": "com.example.a", "state": 2, "pos": 1000, "title": "Paused"},
            {"pkg": "com.example.b", "state": 3, "pos": 0, "title": "Live"}]})
        self.assertEqual(d["package"], "com.example.b")

    def test_link_for_backs_off(self):
        tries = []

        class Never(AG.AgentLink):
            def open(self, timeout=2.0):
                tries.append(self.serial)
                return False
        old = AG.AgentLink
        AG.AgentLink = Never
        try:
            AG.forget_link("s1")
            self.assertIsNone(AG.link_for("adb", "s1"))
            self.assertIsNone(AG.link_for("adb", "s1"))
            self.assertEqual(tries, ["s1"])
            AG.forget_link("s1")
            self.assertIsNone(AG.link_for("adb", "s1"))
            self.assertEqual(tries, ["s1", "s1"])
        finally:
            AG.AgentLink = old
            AG.forget_link("s1")


if __name__ == "__main__":
    unittest.main()
