# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
"""fling_nettv: the text of the four protocols, and the remotes end to end against small
stand-ins on this computer (HTTP servers on the TVs' ports, a WebSocket server that speaks
webOS's registration). No TV is contacted. The stand-ins behave the way the protocols'
public descriptions say; what a real TV does is not checked here.

    python -m unittest discover -s desktop/tests
"""
import json
import os
import sys
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))

import fling_nettv as NT  # noqa: E402

ROKU_INFO = ('<?xml version="1.0" encoding="UTF-8" ?><device-info><vendor-name>TCL</vendor-name><model-name>55S425</model-name>'
             '<friendly-model-name>TCL 55S425</friendly-model-name><user-device-name>Living &amp; Room</user-device-name>'
             '<wifi-mac>aa:bb:cc:dd:ee:ff</wifi-mac><ethernet-mac>11:22:33:44:55:66</ethernet-mac>'
             '<supports-ethernet>true</supports-ethernet><is-tv>true</is-tv></device-info>')
ROKU_APPS = ('<apps><app id="12" type="appl" version="4">Netflix</app><app id="837" type="appl">YouTube</app>'
             '<app id="tvinput.hdmi1" type="tvin">HDMI 1</app><app id="13" type="appl">Prime Video</app>'
             '<app id="12" type="appl">Netflix again</app><app id="2285" type="appl">Tom &amp; Jerry</app></apps>')


class Protocols(unittest.TestCase):
    def test_roku(self):
        i = NT.roku_info(ROKU_INFO)
        self.assertEqual((i["name"], i["model"], i["mac"]), ("Living & Room", "Roku TCL 55S425", "11:22:33:44:55:66"))
        self.assertIsNone(NT.roku_info("<html>router</html>"))
        apps = NT.roku_apps(ROKU_APPS)
        self.assertEqual(apps, [("Netflix", "12"), ("YouTube", "837"), ("HDMI 1", "tvinput.hdmi1"),
                                ("Prime Video", "13"), ("Tom & Jerry", "2285")])
        self.assertEqual(NT.roku_lit("ж"), "/keypress/Lit_%D0%B6")
        self.assertEqual(NT.roku_lit(" "), "/keypress/Lit_%20")
        self.assertEqual(NT.ROKU_KEYS[23], "Select")
        self.assertEqual(NT.roku_launch("13", apps), "/launch/13")
        self.assertEqual(NT.roku_launch("https://www.youtube.com/watch?v=dQw4w9WgXcQ", apps),
                         "/launch/837?contentId=dQw4w9WgXcQ&mediaType=live")
        self.assertEqual(NT.roku_launch("netflix://", apps), "/launch/12")
        self.assertIsNone(NT.roku_launch("spotify://", apps))            # the TV has no such app
        self.assertIsNone(NT.roku_launch("https://example.com/", apps))  # no browser
        self.assertEqual(NT.roku_launch("https://youtu.be/dQw4w9WgXcQ", []), "/launch/837?contentId=dQw4w9WgXcQ&mediaType=live")
        self.assertEqual(NT.roku_play("http://192.168.1.5:8080/a b.mp4", "My film", "video/mp4"),
                         "/input/15985?t=v&u=http%3A%2F%2F192.168.1.5%3A8080%2Fa%20b.mp4&videoName=My%20film&videoFormat=mp4")
        self.assertTrue(NT.roku_play("http://x/s.mp3", "Song", "audio/mpeg").endswith("&songname=Song&songformat=mp3"))

    def test_philips(self):
        s = NT.philips_system('{"menulanguage":"Dutch","name":"Philips TV","softwareversion":"x","model":"55PFL6007T/12"}')
        self.assertEqual(s, {"name": "Philips TV", "model": "Philips 55PFL6007T/12", "api": 1})
        self.assertEqual(NT.philips_system('{"name":"Bedroom","model":"43PUS6101","api_version":{"Major":5}}')["api"], 5)
        for bad in ("<html>", '{"status":"ok"}', "[1,2]"):
            self.assertIsNone(NT.philips_system(bad))
        self.assertEqual(NT.philips_macs('[{"type":"Wifi","mac":"AA:BB:CC:DD:EE:01"},{"type":"Ethernet","mac":"AA:BB:CC:DD:EE:02"},{"mac":"bad"}]'),
                         ["aa:bb:cc:dd:ee:02", "aa:bb:cc:dd:ee:01"])
        self.assertEqual(NT.PHILIPS_KEYS[26], "Standby")
        self.assertEqual(NT.PHILIPS_KEYS[12], "Digit5")

    def test_viera(self):
        self.assertEqual(NT.VIERA_KEYS[24], "NRC_VOLUP-ONOFF")
        self.assertEqual(NT.VIERA_KEYS[7], "NRC_D0-ONOFF")
        action, body = NT.soap(NT.VIERA_NRC, "X_SendKey", X_KeyEvent="NRC_MUTE-ONOFF")
        self.assertEqual(action, '"urn:panasonic-com:service:p00NetworkControl:1#X_SendKey"')
        self.assertIn('<u:X_SendKey xmlns:u="urn:panasonic-com:service:p00NetworkControl:1">'
                      "<X_KeyEvent>NRC_MUTE-ONOFF</X_KeyEvent></u:X_SendKey>", body)
        action, body = NT.av_set_uri("http://192.168.1.5:8080/f.mp4?a=1&b=2", "Tom & <Jerry>", "video/mp4")
        self.assertEqual(action, '"urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI"')
        self.assertIn("<CurrentURI>http://192.168.1.5:8080/f.mp4?a=1&amp;b=2</CurrentURI>", body)
        self.assertIn("&lt;dc:title&gt;Tom &amp;amp; &amp;lt;Jerry&amp;gt;&lt;/dc:title&gt;", body)   # escaped twice
        self.assertNotIn("<DIDL-Lite", body)
        i = NT.viera_info("<root><friendlyName>Viera ST60</friendlyName><manufacturer>Panasonic</manufacturer>"
                          "<modelNumber>TX-P50ST60E</modelNumber></root>")
        self.assertEqual(i, {"name": "Viera ST60", "model": "Panasonic TX-P50ST60E"})
        self.assertIsNone(NT.viera_info("<root><manufacturer>Other</manufacturer></root>"))

    def test_webos(self):
        reg = json.loads(NT.webos_register(None))
        self.assertEqual((reg["type"], reg["payload"]["pairingType"]), ("register", "PROMPT"))
        self.assertNotIn("client-key", reg["payload"])
        self.assertIn("CONTROL_INPUT_TEXT", reg["payload"]["manifest"]["permissions"])
        self.assertEqual(json.loads(NT.webos_register("k1"))["payload"]["client-key"], "k1")
        self.assertEqual(json.loads(NT.webos_request("c1", NT.URI_TEXT, {"text": "ж", "replace": 0})),
                         {"type": "request", "id": "c1", "uri": NT.URI_TEXT, "payload": {"text": "ж", "replace": 0}})
        self.assertNotIn("payload", json.loads(NT.webos_request("c2", NT.URI_OFF)))
        self.assertEqual(NT.webos_button("UP"), "type:button\nname:UP\n\n")
        self.assertEqual(NT.webos_socket("wss://192.168.1.9:3001/resources/abc/netinput.pointer.sock"),
                         ("wss", 3001, "/resources/abc/netinput.pointer.sock"))
        self.assertEqual(NT.webos_socket("ws://tv/x"), ("ws", 80, "/x"))
        for bad in (None, "http://tv/x", "wss://tv:99999/x", "wss://tv/ x"):
            self.assertIsNone(NT.webos_socket(bad))
        apps = NT.webos_launch_points({"launchPoints": [{"id": "netflix", "title": "Netflix"}, {"id": "youtube.leanback.v4", "title": "YouTube"},
                                                        {"id": "bad id", "title": "x"}, {"id": "netflix", "title": "again"}, "junk"]})
        self.assertEqual(apps, [("Netflix", "netflix"), ("YouTube", "youtube.leanback.v4")])
        self.assertEqual(NT.webos_launch("netflix", apps), (NT.URI_LAUNCH, {"id": "netflix"}))
        uri, p = NT.webos_launch("https://youtu.be/dQw4w9WgXcQ", apps)
        self.assertEqual((uri, p["id"], p["contentId"]), (NT.URI_LAUNCH, "youtube.leanback.v4", "v=dQw4w9WgXcQ"))
        self.assertEqual(NT.webos_launch("https://example.com/", apps), (NT.URI_OPEN, {"target": "https://example.com/"}))
        self.assertIsNone(NT.webos_launch("com.unknown.app", apps))
        self.assertEqual(NT.webos_launch("com.some.app", []), (NT.URI_LAUNCH, {"id": "com.some.app"}))
        self.assertEqual(NT.webos_macs({"wiredInfo": {"macAddress": "AA:BB:CC:00:11:22"}, "wifiInfo": {"macAddress": "00:00:00:00:00:00"}}),
                         ["aa:bb:cc:00:11:22"])
        self.assertEqual(NT.webos_macs({"device_id": "AA-BB-CC-00-11-33"}), ["aa:bb:cc:00:11:33"])

    def test_kinds(self):
        self.assertTrue(NT.is_net({"kind": "webos"}))
        self.assertFalse(NT.is_net({"kind": "samsung"}))
        self.assertFalse(NT.is_net(None))
        self.assertEqual(NT.status_text("roku", "ready"), "Roku")
        self.assertEqual(NT.status_text("webos", "waiting"), "Подтвердите на экране ТВ")
        self.assertEqual(NT.status_text("philips", "error"), "Philips · ТВ не отвечает")


class _Tv(BaseHTTPRequestHandler):
    """A stand-in TV: answers GETs from `pages`, records every request."""
    pages: dict = {}
    refuse: set = set()
    seen: list = []

    def log_message(self, *a):
        pass

    def _serve(self, method):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode("utf-8", "replace")
        type(self).seen.append((method, self.path, body, self.headers.get("SOAPACTION")))
        if any(self.path.startswith(p) for p in type(self).refuse):
            self.send_response(500)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        out = type(self).pages.get(self.path, "" if method == "POST" else None)
        if out is None:
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        data = out.encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        self._serve("GET")

    def do_POST(self):
        self._serve("POST")


def _serve(port, pages, refuse=()):
    handler = type("Tv", (_Tv,), {"pages": dict(pages), "refuse": set(refuse), "seen": []})
    try:
        srv = ThreadingHTTPServer(("127.0.0.1", port), handler)
    except OSError as e:
        raise unittest.SkipTest(f"port {port} is taken on this computer: {e}")
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv, handler


try:
    from PyQt6.QtCore import QCoreApplication
    from PyQt6.QtNetwork import QHostAddress
    from PyQt6.QtWebSockets import QWebSocketServer
    HAVE_QT = True
except Exception:                                      # the protocol tests above still run
    HAVE_QT = False


@unittest.skipUnless(HAVE_QT, "PyQt6 with QtWebSockets is not installed")
class Remotes(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.app = QCoreApplication.instance() or QCoreApplication([])

    def setUp(self):
        self.conf, self.saves, self.said, self.states = {}, [], [], []
        self.remotes = NT.make_remotes(self.conf, lambda: self.saves.append(1))
        for r in self.remotes.values():
            r.said.connect(self.said.append)
            r.state_changed.connect(lambda st, k=r.kind: self.states.append((k, st)))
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

    def tv(self, port, pages, refuse=()):
        srv, handler = _serve(port, pages, refuse)
        self.servers.append(srv)
        return handler

    def test_roku(self):
        h = self.tv(8060, {"/query/device-info": ROKU_INFO, "/query/apps": ROKU_APPS})
        self.assertEqual(NT.identify("127.0.0.1")["kind"], "roku")
        r = self.remotes["roku"]
        r.connect_to({"ip": "127.0.0.1", "kind": "roku", "name": "tv"})
        self.assertTrue(self.pump(lambda: r.state == "ready"), self.states)
        self.assertEqual(len(r.apps), 5)
        r.key(19); r.key(26); r.key(9999); r.text("aж"); r.launch("netflix://"); r.launch("https://example.com/")
        want = ["/keypress/Up", "/keypress/Power", "/keypress/Lit_a", "/keypress/Lit_%D0%B6", "/launch/12"]
        self.assertTrue(self.pump(lambda: [p for m, p, *_ in h.seen if m == "POST"] == want), h.seen)
        self.assertEqual(self.said, ["Этого приложения нет на ТВ."])     # no browser on a Roku
        r.play("http://10.0.0.2/f.mp4", "f", "video/mp4")
        self.assertTrue(h.seen[-1][1].startswith("/input/15985?t=v&u=http%3A%2F%2F10.0.0.2%2Ff.mp4"))

    def test_roku_goes_away(self):
        srv, _h = _serve(8060, {"/query/device-info": ROKU_INFO})
        r = self.remotes["roku"]
        r.connect_to({"ip": "127.0.0.1", "kind": "roku", "name": "tv"})
        self.assertTrue(self.pump(lambda: r.state == "ready"))
        srv.shutdown(); srv.server_close()
        r.key(19)
        self.assertTrue(self.pump(lambda: r.state == "error", 8), self.states)

    def test_philips(self):
        h = self.tv(1925, {"/system": '{"name":"Bedroom","model":"43PUS6101","api_version":{"Major":5}}',
                           "/5/network/devices": '[{"type":"Ethernet","mac":"AA:BB:CC:DD:EE:02"}]',
                           "/5/powerstate": '{"powerstate":"Standby"}'})
        d = NT.identify("127.0.0.1")
        self.assertEqual((d["kind"], d["name"], d["api"], d["mac"]), ("philips", "Bedroom", 5, "aa:bb:cc:dd:ee:02"))
        r = self.remotes["philips"]
        r.connect_to(d)
        self.assertTrue(self.pump(lambda: r.state == "ready"), self.states)
        r.key(24)
        r.key(223)                                       # the sleep timer: the TV says it is in standby
        r.key(3)
        posts = lambda: [(p, b) for m, p, b, _ in h.seen if m == "POST"]
        self.assertTrue(self.pump(lambda: len(posts()) == 2), h.seen)
        self.assertEqual(posts(), [("/5/input/key", '{"key": "VolumeUp"}'), ("/5/input/key", '{"key": "Home"}')])
        r.text("x")
        self.assertEqual(self.said, ["Этот ТВ не принимает текст"])

    def test_viera(self):
        h = self.tv(55000, {"/nrc/ddd.xml": "<root><friendlyName>Viera</friendlyName><manufacturer>Panasonic</manufacturer>"
                                            "<modelNumber>TX-1</modelNumber></root>"})
        d = NT.identify("127.0.0.1")
        self.assertEqual((d["kind"], d["model"]), ("viera", "Panasonic TX-1"))
        r = self.remotes["viera"]
        r.connect_to(d)
        self.assertTrue(self.pump(lambda: r.state == "ready"), self.states)
        r.key(164)
        self.assertTrue(self.pump(lambda: any(m == "POST" for m, *_ in h.seen)), h.seen)
        m, path, body, action = h.seen[-1]
        self.assertEqual((path, action), ("/nrc/control_0", '"urn:panasonic-com:service:p00NetworkControl:1#X_SendKey"'))
        self.assertIn("<X_KeyEvent>NRC_MUTE-ONOFF</X_KeyEvent>", body)
        r.play("http://10.0.0.2/f.mp4", "f", "video/mp4")
        self.assertEqual([a.split("#")[1].strip('"') for *_x, a in h.seen[-2:]], ["SetAVTransportURI", "Play"])

    def test_viera_that_wants_a_code(self):
        self.tv(55000, {"/nrc/ddd.xml": "<root><manufacturer>Panasonic</manufacturer></root>"}, refuse=("/nrc/control_0",))
        r = self.remotes["viera"]
        r.connect_to({"ip": "127.0.0.1", "kind": "viera", "name": "tv"})
        self.assertTrue(self.pump(lambda: r.state == "ready"))
        r.key(24)
        self.assertTrue(self.pump(lambda: self.said == ["ТВ отклонил команду"]), self.said)
        self.assertEqual(r.state, "ready")               # the TV is there: it said no

    def _webos_tv(self, deny=False, known_key=None):
        srv = QWebSocketServer("tv", QWebSocketServer.SslMode.NonSecureMode)
        if not srv.listen(QHostAddress("127.0.0.1"), 3000):
            self.skipTest("port 3000 is taken on this computer")
        log = {"main": [], "ptr": [], "socks": []}

        def incoming():
            ws = srv.nextPendingConnection()
            log["socks"].append(ws)
            if ws.requestUrl().path().startswith("/ptr"):
                ws.textMessageReceived.connect(log["ptr"].append)
                return

            def on_text(text):
                m = json.loads(text)
                log["main"].append(m)
                if m["type"] == "hello":
                    ws.sendTextMessage(json.dumps({"type": "hello", "id": m["id"], "payload": {"deviceOS": "webOS"}}))
                elif m["type"] == "register":
                    if deny:
                        ws.sendTextMessage(json.dumps({"type": "error", "id": m["id"], "error": "403 User denied access"}))
                        return
                    if not (known_key and m["payload"].get("client-key") == known_key):
                        ws.sendTextMessage(json.dumps({"type": "response", "id": m["id"], "payload": {"pairingType": "PROMPT", "returnValue": True}}))
                    ws.sendTextMessage(json.dumps({"type": "registered", "id": m["id"], "payload": {"client-key": "KEY1"}}))
                elif m.get("uri") == NT.URI_POINTER:
                    ws.sendTextMessage(json.dumps({"type": "response", "id": m["id"], "payload": {"socketPath": "ws://192.168.1.77:3000/ptr/sock", "returnValue": True}}))
                elif m.get("uri") == NT.URI_APPS:
                    ws.sendTextMessage(json.dumps({"type": "response", "id": m["id"], "payload": {"launchPoints": [{"id": "netflix", "title": "Netflix"}]}}))
                elif m.get("uri") == NT.URI_NET:
                    ws.sendTextMessage(json.dumps({"type": "response", "id": m["id"], "payload": {"wiredInfo": {"macAddress": "AA:BB:CC:00:11:22"}}}))
            ws.textMessageReceived.connect(on_text)
        srv.newConnection.connect(incoming)
        self.addCleanup(srv.close)
        return log

    def test_webos(self):
        log = self._webos_tv()
        tv = {"ip": "127.0.0.1", "kind": "webos", "name": "LG"}
        r = self.remotes["webos"]
        r.connect_to(tv)                                 # wss on 3001 first, then the open port
        self.assertTrue(self.pump(lambda: r.state == "ready", 12), self.states)
        self.assertIn(("webos", "waiting"), self.states)          # the TV asked on its screen
        self.assertEqual(self.conf["webos_keys"], {"127.0.0.1": "KEY1"})
        self.assertTrue(self.pump(lambda: tv.get("mac") == "aa:bb:cc:00:11:22" and r.apps == [("Netflix", "netflix")]))
        self.assertTrue(self.saves)
        r.key(19); r.key(85); r.key(85)                  # up, then play/pause twice: two different buttons
        self.assertTrue(self.pump(lambda: log["ptr"] == ["type:button\nname:UP\n\n", "type:button\nname:PAUSE\n\n", "type:button\nname:PLAY\n\n"]), log["ptr"])
        r.key(66); r.text("привет"); r.launch("netflix"); r.launch("https://example.com/"); r.key(26)
        sent = lambda: [(m.get("uri"), m.get("payload")) for m in log["main"] if m["type"] == "request" and m["id"].startswith("c")]
        self.assertTrue(self.pump(lambda: len(sent()) == 5), sent())
        self.assertEqual(sent(), [(NT.URI_ENTER, None), (NT.URI_TEXT, {"text": "привет", "replace": 0}),
                                  (NT.URI_LAUNCH, {"id": "netflix"}), (NT.URI_OPEN, {"target": "https://example.com/"}),
                                  (NT.URI_OFF, None)])
        r.play("http://10.0.0.2/f.mp4", "f", "video/mp4")
        self.assertTrue(self.pump(lambda: sent()[-1][0] == NT.URI_MEDIA))

    def test_webos_known_key_asks_nothing(self):
        self._webos_tv(known_key="KEY0")
        self.conf["webos_keys"] = {"127.0.0.1": "KEY0"}
        r = self.remotes["webos"]
        r.connect_to({"ip": "127.0.0.1", "kind": "webos", "name": "LG"})
        self.assertTrue(self.pump(lambda: r.state == "ready", 12), self.states)
        self.assertNotIn(("webos", "waiting"), self.states)

    def test_webos_denied(self):
        self._webos_tv(deny=True)
        r = self.remotes["webos"]
        r.connect_to({"ip": "127.0.0.1", "kind": "webos", "name": "LG"})
        self.assertTrue(self.pump(lambda: r.state == "denied", 12), self.states)
        self.assertFalse(r.key(19))

    def test_webos_hello(self):
        self._webos_tv()
        box = {}
        t = threading.Thread(target=lambda: box.update(d=NT.identify("127.0.0.1")), daemon=True)
        t.start()
        self.assertTrue(self.pump(lambda: not t.is_alive(), 12))
        self.assertEqual(box["d"]["kind"], "webos")

    def test_nobody_home(self):
        r = self.remotes["webos"]
        r.connect_to({"ip": "127.0.0.1", "kind": "webos", "name": "LG"})
        self.assertTrue(self.pump(lambda: r.state == "error", 12), self.states)


if __name__ == "__main__":
    unittest.main()
