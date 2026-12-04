# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
"""fling_nettv: the text of the four protocols, and the remotes end to end against small
stand-ins on this computer (HTTP servers on the TVs' ports, a WebSocket server that speaks
webOS's registration). No TV is contacted. The stand-ins behave the way the protocols'
public descriptions say; what a real TV does is not checked here.

    python -m unittest discover -s desktop/tests
"""
import base64
import hashlib
import json
import os
import re
import socket
import sys
import threading
import time
import unittest
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))

import fling_nettv as NT  # noqa: E402

# The stand-ins listen on free ports the system gives; a connection from this process to a TV's
# own port on 127.0.0.1 is led to the stand-in that plays it. A TV port with no stand-in refuses
# at once: other programs here may hold 6466 or 3000, and other copies of these tests run at the
# same time (Windows lets a second server bind a port that is taken, and then either answers).
TV_PORTS = (1925, 1926, 3000, 3001, 6466, 8060, 55000)
LAN: dict = {}                                         # TV port → the stand-in's port
_connect = socket.create_connection


def _to_stand_in(address, *a, **k):
    host, port = address[0], address[1]
    if host == "127.0.0.1" and port in TV_PORTS:
        if port not in LAN:
            raise ConnectionRefusedError(f"no stand-in on {port}")
        address = (host, LAN[port])
    return _connect(address, *a, **k)


def setUpModule():
    socket.create_connection = _to_stand_in


def tearDownModule():
    socket.create_connection = _connect


def _fresh():
    LAN.clear()
    NT._philips_base.clear()
    NT._rc_cache.clear()
    NT._webos_port.clear()


class _Closer:
    """Takes a connection and closes it: a port where TLS never starts."""

    def __init__(self):
        self.srv = socket.socket()
        self.srv.bind(("127.0.0.1", 0))
        self.srv.listen(8)
        self.port = self.srv.getsockname()[1]
        threading.Thread(target=self._run, daemon=True).start()

    def _run(self):
        while True:
            try:
                c, _ = self.srv.accept()
            except OSError:
                return
            c.close()

    def close(self):
        self.srv.close()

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
    srv = ThreadingHTTPServer(("127.0.0.1", 0), handler)
    srv.daemon_threads = True
    LAN[port] = srv.server_address[1]
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv, handler


try:
    from PyQt6.QtCore import QCoreApplication
    from PyQt6.QtNetwork import QHostAddress
    from PyQt6.QtWebSockets import QWebSocketServer
    HAVE_QT = True
except Exception:                                      # the protocol tests above still run
    HAVE_QT = False


class _QtCase(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.app = QCoreApplication.instance() or QCoreApplication([])

    def setUp(self):
        _fresh()
        old = NT.PORTS["webos"]
        self.addCleanup(NT.PORTS.__setitem__, "webos", old)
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


@unittest.skipUnless(HAVE_QT, "PyQt6 with QtWebSockets is not installed")
class Remotes(_QtCase):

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
        self.assertTrue(srv.listen(QHostAddress("127.0.0.1"), 0))
        port, tls = srv.serverPort(), _Closer()
        self.addCleanup(tls.close)
        NT.PORTS["webos"] = (tls.port, port)            # the Qt sockets: a TLS port that closes, the open one
        LAN[3001], LAN[3000] = tls.port, port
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
                    ws.sendTextMessage(json.dumps({"type": "response", "id": m["id"], "payload": {"socketPath": f"ws://192.0.2.77:{port}/ptr/sock", "returnValue": True}}))
                elif m.get("uri") == NT.URI_APPS:
                    ws.sendTextMessage(json.dumps({"type": "response", "id": m["id"], "payload": {"launchPoints": [{"id": "netflix", "title": "Netflix"}]}}))
                elif m.get("uri") == NT.URI_NET:
                    ws.sendTextMessage(json.dumps({"type": "response", "id": m["id"], "payload": {"wiredInfo": {"macAddress": "AA:BB:CC:00:11:22"}}}))
                elif m.get("uri") == NT.URI_SW:                  # only a signed manifest grants READ_UPDATE_INFO
                    reg = next(x for x in log["main"] if x["type"] == "register")["payload"]["manifest"]
                    log["sw"] = "READ_UPDATE_INFO" in (reg.get("signed") or {}).get("permissions", []) and bool(reg.get("signatures"))
                    if log["sw"]:
                        ws.sendTextMessage(json.dumps({"type": "response", "id": m["id"], "payload": {"returnValue": True, "device_id": "aa:bb:cc:00:11:33"}}))
                    else:
                        ws.sendTextMessage(json.dumps({"type": "error", "id": m["id"], "error": "401 insufficient permissions", "payload": {}}))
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
        self.assertTrue(self.pump(lambda: "sw" in log))
        self.assertTrue(log["sw"])                                # the signed manifest got READ_UPDATE_INFO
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
        a, b = _Closer(), _Closer()
        self.addCleanup(a.close)
        self.addCleanup(b.close)
        NT.PORTS["webos"] = (a.port, b.port)
        r = self.remotes["webos"]
        r.connect_to({"ip": "127.0.0.1", "kind": "webos", "name": "LG"})
        self.assertTrue(self.pump(lambda: r.state == "error", 12), self.states)

# ---------------------------------------------------------------- volume: stand-ins with a volume

class _VolHttp(BaseHTTPRequestHandler):
    """A stand-in TV whose answers come from `answer(method, path, body, soapaction) → (code, text)`."""
    answer = None
    seen: list = []

    def log_message(self, *a):
        pass

    def _go(self, method):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode("utf-8", "replace")
        type(self).seen.append((method, self.path, body, self.headers.get("SOAPACTION")))
        code, text = type(self).answer(method, self.path, body, self.headers.get("SOAPACTION") or "")
        data = (text or "").encode()
        try:
            self.send_response(code)
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
        except OSError:
            pass

    def do_GET(self):
        self._go("GET")

    def do_POST(self):
        self._go("POST")


def _vol_serve(port, answer):
    handler = type("VolTv", (_VolHttp,), {"answer": staticmethod(answer), "seen": []})
    srv = ThreadingHTTPServer(("127.0.0.1", 0), handler)
    if port:
        LAN[port] = srv.server_address[1]
    srv.daemon_threads = True
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv, handler


def _rc_description(control="/dmr/control_0", scpd="/dmr/rc.xml", base=""):
    return ('<?xml version="1.0"?><root xmlns="urn:schemas-upnp-org:device-1-0">' + (f"<URLBase>{base}</URLBase>" if base else "")
            + "<device><deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType><friendlyName>TV</friendlyName>"
            "<serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>"
            "<controlURL>/dmr/avt</controlURL><SCPDURL>/dmr/avt.xml</SCPDURL></service>"
            "<service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>"
            f"<controlURL>{control}</controlURL><SCPDURL>{scpd}</SCPDURL></service></serviceList></device></root>")


def _rc_scpd(lo, hi):
    return ('<scpd><serviceStateTable><stateVariable sendEvents="no"><name>Mute</name><dataType>boolean</dataType></stateVariable>'
            f'<stateVariable sendEvents="no"><name>Volume</name><dataType>ui2</dataType><allowedValueRange><minimum>{lo}</minimum>'
            f"<maximum>{hi}</maximum><step>1</step></allowedValueRange></stateVariable></serviceStateTable></scpd>")


class _Renderer:
    """A RenderingControl's state and its SOAP answers (namespaced the way Samsung and Sony answer)."""

    def __init__(self, vol=20, muted=False, keeps_level=False, no_mute=False):
        self.vol, self.muted, self.keeps_level, self.no_mute = vol, muted, keeps_level, no_mute
        self.calls = []

    def soap(self, body, action):
        name = action.strip('"').split("#")[-1]
        self.calls.append(name)
        ok = lambda inner="": (200, f'<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body>'
                                    f'<u:{name}Response xmlns:u="urn:schemas-upnp-org:service:RenderingControl:1">{inner}'
                                    f"</u:{name}Response></s:Body></s:Envelope>")
        if "<InstanceID>0</InstanceID>" not in body or "<Channel>Master</Channel>" not in body:
            return 500, "<fault/>"
        if name == "GetVolume":
            return ok(f"<CurrentVolume>{self.vol}</CurrentVolume>")
        if name == "SetVolume":
            if not self.keeps_level:
                self.vol = int(re.search(r"<DesiredVolume>(\d+)<", body)[1])
            return ok()
        if name == "GetMute" and not self.no_mute:
            return ok(f"<CurrentMute>{1 if self.muted else 0}</CurrentMute>")
        if name == "SetMute" and not self.no_mute:
            self.muted = re.search(r"<DesiredMute>(\w+)<", body)[1] in ("1", "true")
            return ok()
        return 500, "<s:Fault>401 Invalid Action</s:Fault>"


class _WsTv:
    """A tiny webOS stand-in on ws://…:3000 (no TLS; nothing on 3001): RFC 6455 framing
    by hand, the TV's registration (only the key `known` is let in — any other gets the
    on-screen question and then nothing) and the audio service."""

    def __init__(self, known="K", new_format=False, vol=11, mute=False, silent=False):
        self.known, self.new_format, self.vol, self.mute, self.silent = known, new_format, vol, mute, silent
        self.got, self.conns = [], 0
        self.srv = socket.socket()
        self.srv.bind(("127.0.0.1", 0))
        LAN[3000] = self.srv.getsockname()[1]
        self.srv.listen(4)
        threading.Thread(target=self._accept, daemon=True).start()

    def close(self):
        self.srv.close()

    def _accept(self):
        while True:
            try:
                c, _ = self.srv.accept()
            except OSError:
                return
            self.conns += 1
            threading.Thread(target=self._client, args=(c,), daemon=True).start()

    @staticmethod
    def _frame(op, data):
        n = len(data)
        return bytes([0x80 | op]) + (bytes([n]) if n < 126 else bytes([126]) + n.to_bytes(2, "big")) + data

    def _client(self, c):
        c.settimeout(5)
        f = c.makefile("rb")
        try:
            head = b""
            while not head.endswith(b"\r\n\r\n"):
                head += f.read(1)
            if self.silent:
                time.sleep(5)
                return
            key = re.search(rb"Sec-WebSocket-Key: (\S+)", head)[1]
            acc = base64.b64encode(hashlib.sha1(key + b"258EAFA5-E914-47DA-95CA-C5AB0DC85B11").digest())
            c.sendall(b"HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                      b"Sec-WebSocket-Accept: " + acc + b"\r\n\r\n")
            send = lambda m: c.sendall(self._frame(0x1, json.dumps(m).encode()))
            while True:
                b0, b1 = f.read(2)
                n = b1 & 0x7F
                if n == 126:
                    n = int.from_bytes(f.read(2), "big")
                mask = f.read(4)
                data = bytes(b ^ mask[i & 3] for i, b in enumerate(f.read(n)))
                if b0 & 0x0F == 0x8:
                    return
                if b0 & 0x0F != 0x1:
                    continue
                m = json.loads(data)
                self.got.append(m)
                if m["type"] == "register":
                    c.sendall(self._frame(0x9, b"hi"))                       # a ping: the client must cope
                    if m["payload"].get("client-key") != self.known:
                        send({"type": "response", "id": m["id"], "payload": {"pairingType": "PROMPT", "returnValue": True}})
                        continue                                            # the TV asks; nobody answers
                    send({"type": "registered", "id": m["id"], "payload": {"client-key": self.known}})
                    continue
                uri, p, out = m.get("uri"), m.get("payload") or {}, {"returnValue": True}
                if uri == NT.URI_GET_VOLUME:
                    out.update({"volumeStatus": {"volume": self.vol, "muteStatus": self.mute, "soundOutput": "tv_speaker",
                                                 "padding": "x" * 200}} if self.new_format else {"volume": self.vol, "muted": self.mute})
                elif uri == NT.URI_SET_VOLUME:
                    self.vol = p["volume"]
                elif uri == NT.URI_VOLUME_UP:
                    self.vol += 1
                elif uri == NT.URI_VOLUME_DOWN:
                    self.vol -= 1
                elif uri == NT.URI_SET_MUTE:
                    self.mute = p["mute"]
                else:
                    out = {"returnValue": False, "errorText": "no such service"}
                send({"type": "response", "id": m["id"], "payload": out})
        except (OSError, ValueError, TypeError):
            pass
        finally:
            f.close()
            c.close()


class Volume(unittest.TestCase):
    """The volume backends against the stand-ins above: all blocking, nothing contacts a TV."""
    TV = {"ip": "127.0.0.1"}

    def setUp(self):
        _fresh()

    def serve(self, port, answer):
        srv, handler = _vol_serve(port, answer)
        self.addCleanup(lambda: (srv.shutdown(), srv.server_close()))
        return handler

    def test_interface(self):
        for kind in ("webos", "philips", "viera", "roku", "upnp"):
            b = NT.volume_backend(kind)
            self.assertIsInstance(b, NT.VolumeBackend)
            self.assertEqual(b.kind, kind)
        self.assertIsNone(NT.volume_backend("samsung"))
        self.assertIsNone(NT.volume_backend("nope"))
        self.assertEqual((NT.volume_backend("roku").can_read, NT.volume_backend("roku").can_set), (False, False))
        self.assertTrue(all(NT.volume_backend(k).can_read and NT.volume_backend(k).can_set for k in ("webos", "philips", "viera", "upnp")))

    def test_vendor_kind(self):
        self.assertEqual([NT.vendor_kind(v) for v in (0x0000F0, 0x00E091, 0x080046, 0x00903E, 0x008045, 0x08001F, 0x000039)],
                         ["samsung", "webos", "upnp", "philips", "viera", "upnp", "upnp"])
        self.assertIsNone(NT.vendor_kind(0x123456))
        self.assertIsNone(NT.vendor_kind(None))

    def test_parsers(self):
        self.assertEqual(NT.webos_volume({"returnValue": True, "volume": 7, "muted": True}), (7, True))
        self.assertEqual(NT.webos_volume({"volumeStatus": {"volume": 30, "muteStatus": False}}), (30, False))
        self.assertIsNone(NT.webos_volume({"volume": -1, "muted": False}))              # sound on an external speaker
        self.assertIsNone(NT.webos_volume(None))
        self.assertEqual(NT.philips_volume('{"muted":false,"current":15,"min":0,"max":60}'), (15, 0, 60, False))
        self.assertIsNone(NT.philips_volume('{"current":1,"min":5,"max":5}'))
        self.assertIsNone(NT.philips_volume("<html>"))
        rc = NT.upnp_parse_description(_rc_description(), "http://10.0.0.9:55000/dmr/ddd.xml")
        self.assertEqual(rc, {"control": "http://10.0.0.9:55000/dmr/control_0", "scpd": "http://10.0.0.9:55000/dmr/rc.xml",
                              "service": NT.UPNP_RC})
        rc = NT.upnp_parse_description(_rc_description("control", "rc.xml", base="http://10.0.0.9:52323/sony/"), "http://x/")
        self.assertEqual(rc["control"], "http://10.0.0.9:52323/sony/control")
        self.assertIsNone(NT.upnp_parse_description("<root><service><serviceType>urn:x</serviceType></service></root>", "http://x/"))
        self.assertEqual(NT.upnp_volume_range(_rc_scpd(0, 50)), (0, 50))
        self.assertIsNone(NT.upnp_volume_range("<scpd/>"))
        self.assertEqual((NT._to100(30, 0, 60), NT._from100(50, 0, 60), NT._from100(150, 10, 20), NT._to100(5, 10, 20)), (50, 30, 20, 0))

    # ---- LG webOS

    def lg(self, **kw):
        tv = _WsTv(**kw)
        self.addCleanup(tv.close)
        return tv

    def test_webos(self):
        tv = self.lg(vol=11)
        conf = {"webos_keys": {"127.0.0.1": "K"}}                        # state.conf["samsung"]
        b = NT.volume_backend("webos")
        self.assertEqual(b.read(self.TV, conf), (11, False))
        self.assertTrue(b.set(self.TV, conf, 42))
        self.assertEqual(tv.vol, 42)
        self.assertTrue(b.key(self.TV, conf, 24))
        self.assertTrue(b.key(self.TV, {"samsung": conf}, 25))           # or state.conf itself
        self.assertTrue(b.key(self.TV, conf, 164))
        self.assertEqual((tv.vol, tv.mute), (42, True))
        self.assertEqual(b.read(self.TV, conf), (42, True))
        self.assertFalse(b.key(self.TV, conf, 19))                       # not a volume key
        uris = [m.get("uri") for m in tv.got if m["type"] == "request"]
        self.assertEqual(uris, [NT.URI_GET_VOLUME, NT.URI_SET_VOLUME, NT.URI_VOLUME_UP, NT.URI_VOLUME_DOWN,
                                NT.URI_GET_VOLUME, NT.URI_SET_MUTE, NT.URI_GET_VOLUME])
        self.assertTrue(all(m["payload"].get("client-key") == "K" for m in tv.got if m["type"] == "register"))
        self.assertEqual(next(m["payload"] for m in tv.got if m.get("uri") == NT.URI_SET_VOLUME), {"volume": 42})

    def test_webos_new_firmware(self):
        self.lg(new_format=True, vol=64, mute=True)
        conf = {"webos_keys": {"127.0.0.1": "K"}}
        self.assertEqual(NT.volume_backend("webos").read(self.TV, conf), (64, True))

    def test_webos_without_a_key_sends_nothing(self):
        tv = self.lg()
        b = NT.volume_backend("webos")
        self.assertIsNone(b.read(self.TV, {}))
        self.assertFalse(b.set(self.TV, {"samsung": {}}, 10))
        self.assertFalse(b.key(self.TV, {"webos_keys": {"10.0.0.1": "K"}}, 24))
        time.sleep(0.1)
        self.assertEqual(tv.conns, 0)                                    # the TV was never even asked

    def test_webos_stale_key_does_not_wait_on_the_question(self):
        tv = self.lg(known="NEW")
        NT._webos_port["127.0.0.1"] = (False, 3000)                     # the open port answered last time
        t = time.monotonic()
        self.assertIsNone(NT.volume_backend("webos").read(self.TV, {"webos_keys": {"127.0.0.1": "OLD"}}))
        self.assertLess(time.monotonic() - t, 1.5)                       # closed right away: the question goes away
        self.assertFalse(any(m["type"] == "request" for m in tv.got))

    def test_webos_timeout(self):
        self.lg(silent=True)                                             # takes the connection, says nothing
        t = time.monotonic()
        self.assertIsNone(NT.volume_backend("webos").read(self.TV, {"webos_keys": {"127.0.0.1": "K"}}))
        self.assertLess(time.monotonic() - t, 3.6)

    def test_webos_nobody_home(self):
        for call in (lambda b: b.read(self.TV, {"webos_keys": {"127.0.0.1": "K"}}),
                     lambda b: b.key(self.TV, {"webos_keys": {"127.0.0.1": "K"}}, 24)):
            t = time.monotonic()
            self.assertFalse(call(NT.volume_backend("webos")))
            self.assertLess(time.monotonic() - t, 3.6)                   # (Windows takes ~2 s to refuse on 127.0.0.1)

    # ---- Philips

    def philips(self, api=6, state=None, code=None, delay=0.0):
        st = state if state is not None else {"muted": False, "current": 15, "min": 0, "max": 60}

        def answer(method, path, body, _a):
            if delay:
                time.sleep(delay)
            if code:
                return code, ""
            if path == f"/{api}/audio/volume":
                if method == "GET":
                    return 200, json.dumps(st)
                st.update(json.loads(body))
                return 200, ""
            if path == f"/{api}/input/key" and method == "POST":
                return 200, ""
            return 404, ""
        return self.serve(1925, answer), st

    def test_philips(self):
        h, st = self.philips()
        b = NT.volume_backend("philips")
        self.assertEqual(b.read(self.TV, {}), (25, False))               # 15 of 0..60
        self.assertTrue(b.set(self.TV, {}, 50))
        self.assertEqual(st["current"], 30)
        self.assertEqual(b.read(self.TV, {}), (50, False))
        self.assertTrue(b.key(self.TV, {}, 24))
        self.assertTrue(b.key(self.TV, {}, 164))
        self.assertFalse(b.key(self.TV, {}, 3))
        keys = [json.loads(body)["key"] for m, p, body, _ in h.seen if p == "/6/input/key"]
        self.assertEqual(keys, ["VolumeUp", "Mute"])
        st["muted"] = True
        self.assertEqual(b.read(self.TV, {}), (50, True))

    def test_philips_api1(self):
        h, st = self.philips(api=1, state={"muted": False, "current": 30, "min": 10, "max": 50})
        b = NT.volume_backend("philips")
        self.assertEqual(b.read(self.TV, {}), (50, False))
        self.assertTrue(b.set(self.TV, {}, 100))
        self.assertEqual(st["current"], 50)
        self.assertEqual([p for _m, p, *_ in h.seen][:2], ["/6/audio/volume", "/1/audio/volume"])
        n = len(h.seen)
        b.read(self.TV, {})
        self.assertEqual([p for _m, p, *_ in h.seen[n:]], ["/1/audio/volume"])     # the API that answered is kept

    def test_philips_needs_pairing(self):
        self.philips(code=401)                                           # Android-TV Philips: digest auth
        b = NT.volume_backend("philips")
        self.assertIsNone(b.read(self.TV, {}))
        self.assertFalse(b.set(self.TV, {}, 10))
        self.assertFalse(b.key(self.TV, {}, 24))

    def test_philips_timeout(self):
        self.philips(delay=4.0)
        t = time.monotonic()
        self.assertIsNone(NT.volume_backend("philips").read(self.TV, {}))
        self.assertLess(time.monotonic() - t, 3.6)

    def test_nothing_there(self):
        for kind in ("philips", "viera", "roku", "upnp"):
            b = NT.volume_backend(kind)
            tv = {"ip": "127.0.0.1", "rc": {"control": "http://127.0.0.1:9/x"}} if kind == "upnp" else self.TV
            for call in (lambda: b.read(tv, {}), lambda: b.set(tv, {}, 5), lambda: b.key(tv, {}, 24)):
                t = time.monotonic()
                self.assertFalse(call())
                self.assertLess(time.monotonic() - t, 3.6, kind)
        self.assertIsNone(NT.volume_backend("upnp").read({}, {}))         # no address at all

    # ---- Panasonic Viera

    def viera(self, r, nrc=200, description=True):
        def answer(method, path, body, action):
            if method == "GET" and path == "/dmr/ddd.xml" and description:
                return 200, _rc_description()
            if method == "GET" and path == "/dmr/rc.xml":
                return 200, _rc_scpd(0, 100)
            if method == "POST" and path == "/dmr/control_0":
                return r.soap(body, action)
            if method == "POST" and path == "/nrc/control_0":
                return nrc, ""
            return 404, ""
        return self.serve(55000, answer)

    def test_viera(self):
        r = _Renderer(vol=33, muted=True)
        h = self.viera(r)
        b = NT.volume_backend("viera")
        self.assertEqual(b.read(self.TV, {}), (33, True))
        self.assertTrue(b.set(self.TV, {}, 12))
        self.assertEqual(r.vol, 12)
        self.assertTrue(b.key(self.TV, {}, 24))                          # the TV's own remote key
        nrc = [(body, a) for m, p, body, a in h.seen if p == "/nrc/control_0"]
        self.assertIn("<X_KeyEvent>NRC_VOLUP-ONOFF</X_KeyEvent>", nrc[0][0])
        self.assertEqual(r.vol, 12)                                      # (the stand-in's keys do nothing)

    def test_viera_that_wants_a_code(self):
        r = _Renderer(vol=10)
        self.viera(r, nrc=500, description=False)                        # no description: the usual control URL
        b = NT.volume_backend("viera")
        self.assertTrue(b.key(self.TV, {}, 24))                          # refused → one step by read + set
        self.assertEqual(r.vol, 11)
        self.assertTrue(b.key(self.TV, {}, 164))
        self.assertTrue(r.muted)
        self.assertEqual(b.read(self.TV, {}), (11, True))

    # ---- generic UPnP

    def _serve_renderer(self, r, lo=0, hi=50):
        def answer(method, path, body, action):
            if method == "GET" and path == "/desc.xml":
                return 200, _rc_description("/upnp/control/RC1", "/rc.xml")
            if method == "GET" and path == "/rc.xml":
                return 200, _rc_scpd(lo, hi)
            if method == "POST" and path == "/upnp/control/RC1":
                return r.soap(body, action)
            return 404, ""
        srv, h = _vol_serve(0, answer)
        self.addCleanup(lambda: (srv.shutdown(), srv.server_close()))
        return srv.server_address[1], h

    def test_upnp(self):
        r = _Renderer(vol=25)
        port, h = self._serve_renderer(r, 0, 50)
        old = NT._KNOWN_DESCRIPTIONS
        NT._KNOWN_DESCRIPTIONS = ()
        self.addCleanup(setattr, NT, "_KNOWN_DESCRIPTIONS", old)
        tv = {"ip": "127.0.0.1", "location": f"http://127.0.0.1:{port}/desc.xml"}
        rc = NT.upnp_renderer("127.0.0.1", location=tv["location"])
        self.assertEqual((rc["control"], rc["max"]), (f"http://127.0.0.1:{port}/upnp/control/RC1", 50))
        b = NT.volume_backend("upnp")
        self.assertEqual(b.read(tv, {}), (50, False))                    # 25 of 0..50
        self.assertTrue(b.set(tv, {}, 100))
        self.assertEqual(r.vol, 50)
        self.assertTrue(b.key(tv, {}, 24))                               # at the top already: nothing to do
        self.assertEqual(r.vol, 50)
        self.assertTrue(b.key(tv, {}, 25))
        self.assertEqual(r.vol, 49)
        self.assertTrue(b.key(tv, {}, 164))
        self.assertTrue(r.muted)
        self.assertTrue(b.key(tv, {}, 164))
        self.assertFalse(r.muted)
        self.assertFalse(b.key(tv, {}, 19))
        # the dict the other side may keep itself: {"control", "max"}
        self.assertEqual(b.read({"ip": "127.0.0.1", "rc": {"control": rc["control"], "max": 50}}, {}), (98, False))

    def test_upnp_set_that_does_not_take(self):
        r = _Renderer(vol=10, keeps_level=True, no_mute=True)        # answers OK, keeps its level (Samsung on HDMI)
        port, _h = self._serve_renderer(r, 0, 100)
        tv = {"ip": "127.0.0.1", "rc": {"control": f"http://127.0.0.1:{port}/upnp/control/RC1", "max": 100}}
        b = NT.volume_backend("upnp")
        self.assertEqual(b.read(tv, {}), (10, False))                    # no GetMute: not muted
        self.assertFalse(b.set(tv, {}, 60))
        self.assertFalse(b.key(tv, {}, 164))                             # no SetMute either

    def test_upnp_by_ssdp(self):
        r = _Renderer(vol=7)
        port, _h = self._serve_renderer(r, 0, 100)
        udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        udp.bind(("127.0.0.1", 0))
        self.addCleanup(udp.close)
        asked = []

        def ssdp():
            while True:
                try:
                    data, addr = udp.recvfrom(4096)
                except OSError:
                    return
                st = re.search(rb"(?im)^ST:\s*(\S+)", data)[1].decode()
                asked.append(st)
                if st == "ssdp:all":                                     # like a Samsung: only to "all"
                    udp.sendto((f"HTTP/1.1 200 OK\r\nST: upnp:rootdevice\r\nLOCATION: http://127.0.0.1:{port}/other\r\n\r\n").encode(), addr)
                    udp.sendto((f"HTTP/1.1 200 OK\r\nST: {NT.UPNP_RENDERER}\r\nLOCATION: http://127.0.0.1:{port}/desc.xml\r\n\r\n").encode(), addr)
        threading.Thread(target=ssdp, daemon=True).start()
        old = NT._SSDP_PORT, NT._KNOWN_DESCRIPTIONS
        NT._SSDP_PORT, NT._KNOWN_DESCRIPTIONS = udp.getsockname()[1], ()
        self.addCleanup(lambda: (setattr(NT, "_SSDP_PORT", old[0]), setattr(NT, "_KNOWN_DESCRIPTIONS", old[1])))
        self.assertEqual(NT.volume_backend("upnp").read(self.TV, {}), (7, False))
        self.assertIn(NT.UPNP_RENDERER, asked)
        n = len(asked)
        self.assertEqual(NT.volume_backend("upnp").read(self.TV, {}), (7, False))
        self.assertEqual(len(asked), n)                                  # kept per address

    def test_upnp_nothing_found_is_remembered(self):
        old = NT._SSDP_PORT, NT._KNOWN_DESCRIPTIONS
        NT._SSDP_PORT, NT._KNOWN_DESCRIPTIONS = 9, ()
        self.addCleanup(lambda: (setattr(NT, "_SSDP_PORT", old[0]), setattr(NT, "_KNOWN_DESCRIPTIONS", old[1])))
        t = time.monotonic()
        self.assertIsNone(NT.upnp_renderer("127.0.0.1", timeout=1.0))
        self.assertLess(time.monotonic() - t, 2.0)
        t = time.monotonic()
        self.assertIsNone(NT.upnp_renderer("127.0.0.1"))
        self.assertLess(time.monotonic() - t, 0.1)

    # ---- Roku

    def test_roku(self):
        h = self.serve(8060, lambda m, p, b, a: (200, "") if m == "POST" and p.startswith("/keypress/") else (404, ""))
        b = NT.volume_backend("roku")
        self.assertIsNone(b.read(self.TV, {}))
        self.assertFalse(b.set(self.TV, {}, 50))
        for code in (24, 25, 164):
            self.assertTrue(b.key(self.TV, {}, code))
        self.assertFalse(b.key(self.TV, {}, 3))
        self.assertEqual([p for m, p, *_ in h.seen], ["/keypress/VolumeUp", "/keypress/VolumeDown", "/keypress/VolumeMute"])


# ---------------------------------------------------------------- protocol emulators
#
# Each stand-in below answers the way the protocol's public description (and the libraries that
# drive real sets: Roku's ECP page, aiowebostv, pylips, panasonic_viera) says a TV answers, and
# refuses what such a TV refuses. Still no real TV.

ROKU_DEVICE_INFO = """<?xml version="1.0" encoding="UTF-8" ?>
<device-info>
  <udn>29380000-0000-1000-8000-000000000000</udn>
  <serial-number>X00000000000</serial-number>
  <device-id>S00000000000</device-id>
  <vendor-name>TCL</vendor-name>
  <model-name>7105X</model-name>
  <model-number>7105X</model-number>
  <friendly-model-name>TCL&#8226;Roku TV</friendly-model-name>
  <supports-ethernet>true</supports-ethernet>
  <wifi-mac>02:00:00:00:00:0a</wifi-mac>
  <ethernet-mac>02:00:00:00:00:0b</ethernet-mac>
  <network-type>wifi</network-type>
  <user-device-name>Kitchen TV</user-device-name>
  <default-device-name>TCL&#8226;Roku TV - X00000000000</default-device-name>
  <is-tv>true</is-tv>
  <power-mode>PowerOn</power-mode>
  <ecp-setting-mode>{mode}</ecp-setting-mode>
</device-info>
"""
ROKU_QUERY_APPS = """<?xml version="1.0" encoding="UTF-8" ?>
<apps>
  <app id="tvinput.hdmi1" type="tvin" version="1.0.0">HDMI 1</app>
  <app id="12" subtype="ndka" type="appl" version="5.1.120079027">Netflix</app>
  <app id="837" subtype="ndka" type="appl" version="2.21.100100071">YouTube</app>
  <app id="291097" subtype="rsga" type="appl" version="1.38.2024012500">Disney Plus</app>
</apps>
"""


class _Roku(BaseHTTPRequestHandler):
    """ECP on 8060: queries are GET, commands POST with no body (any other method: 405); with
    "Control by mobile apps" not Enabled (Roku OS 14.1+) keypresses get 403."""
    mode, seen = "enabled", []

    def log_message(self, *a):
        pass

    def _out(self, code, text="", ctype="text/xml; charset=utf-8"):
        data = text.encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        type(self).seen.append(("GET", self.path))
        if self.path == "/query/device-info":
            return self._out(200, ROKU_DEVICE_INFO.format(mode=type(self).mode))
        if self.path == "/query/apps":
            return self._out(200, ROKU_QUERY_APPS)
        if self.path.startswith(("/keypress/", "/launch/", "/input/")):
            return self._out(405)
        self._out(404)

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        type(self).seen.append(("POST", self.path))
        if n:
            self.rfile.read(n)
        p = self.path
        if p.startswith("/keypress/"):
            key = urllib.parse.unquote(p[10:])
            if type(self).mode != "enabled":
                return self._out(403)
            ok = key in ROKU_ECP_KEYS or (key.startswith("Lit_") and len(key) == 5)
            return self._out(200 if ok else 400)
        if p.startswith("/launch/"):
            app = p[8:].split("?")[0]
            return self._out(200 if app in ("12", "837", "291097", "tvinput.hdmi1") else 404)
        if p.startswith("/input/15985?"):
            q = urllib.parse.parse_qs(p.split("?", 1)[1])
            return self._out(200 if q.get("t") and q.get("u") else 400)
        self._out(404)


ROKU_ECP_KEYS = {"Home", "Rev", "Fwd", "Play", "Select", "Left", "Right", "Down", "Up", "Back", "InstantReplay", "Info",
                 "Backspace", "Search", "Enter", "FindRemote", "VolumeDown", "VolumeMute", "VolumeUp", "PowerOff", "PowerOn",
                 "Power", "ChannelUp", "ChannelDown", "InputTuner", "InputHDMI1", "InputHDMI2", "InputHDMI3", "InputHDMI4",
                 "InputAV1"}

PHILIPS_V6_KEYS = {"Standby", "Back", "Find", "RedColour", "GreenColour", "YellowColour", "BlueColour", "Home", "VolumeUp",
                   "VolumeDown", "Mute", "Options", "Dot", *(f"Digit{i}" for i in range(10)), "Info", "CursorUp",
                   "CursorDown", "CursorLeft", "CursorRight", "Confirm", "Next", "Previous", "Adjust", "WatchTV",
                   "Viewmode", "Teletext", "Subtitle", "ChannelStepUp", "ChannelStepDown", "Source", "AmbilightOnOff",
                   "PlayPause", "Play", "Pause", "FastForward", "Stop", "Rewind", "Record", "Online"}
PHILIPS_V1_KEYS = PHILIPS_V6_KEYS - {"Play"}


class _Philips(BaseHTTPRequestHandler):
    """JointSpace on 1925 without auth: API 1 (2011–2015) answers only under /1/; API 6 (Saphi,
    non-Android 2016+) answers /system and /6/…; unknown keys get 400."""
    api, power, seen = 6, "On", []
    volume = {"muted": False, "current": 12, "min": 0, "max": 60}

    def log_message(self, *a):
        pass

    def _out(self, code, obj=None):
        data = b"" if obj is None else json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _route(self):
        api, p = type(self).api, self.path
        if api == 1:
            return p[3:] if p.startswith("/1/") else None
        if p == "/system":
            return "system"
        return p[3:] if p.startswith(f"/{api}/") else None

    def do_GET(self):
        type(self).seen.append(("GET", self.path, None))
        r, c = self._route(), type(self)
        if r == "system":
            if c.api == 1:
                return self._out(200, {"menulanguage": "English", "name": "Living room", "country": "Germany",
                                       "serialnumber": "ZZ0000000000", "softwareversion": "QF1EU-0.150.102.0",
                                       "model": "42PFL6008K/12"})
            return self._out(200, {"menulanguage": "English", "name": "Living room", "country": "Germany",
                                   "serialnumber_encrypted": "x=\n", "softwareversion_encrypted": "y=\n",
                                   "model_encrypted": "z=\n", "deviceid_encrypted": "w=\n", "nettvversion": "6.0.2",
                                   "epgsource": "one", "api_version": {"Major": 6, "Minor": 2, "Patch": 0},
                                   "featuring": {"systemfeatures": {"tvtype": "consumer", "pairing_type": "none",
                                                                    "secured_transport": "false"}}})
        if r == "audio/volume":
            return self._out(200, c.volume)
        if r == "powerstate" and c.api >= 5:
            return self._out(200, {"powerstate": c.power})
        if r == "network/devices" and c.api >= 5:
            return self._out(200, [{"id": "wlan0", "type": "Wireless", "mac": "02:00:00:00:01:0a", "ip": "",
                                    "wake-on-lan": "Disabled"},
                                   {"id": "eth0", "type": "Wired", "mac": "02:00:00:00:01:0b", "ip": "192.0.2.20",
                                    "wake-on-lan": "Enabled"}])
        self._out(404)

    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
        type(self).seen.append(("POST", self.path, body))
        r, c = self._route(), type(self)
        try:
            m = json.loads(body)
        except ValueError:
            return self._out(400)
        if r == "input/key":
            return self._out(200 if m.get("key") in (PHILIPS_V1_KEYS if c.api == 1 else PHILIPS_V6_KEYS) else 400)
        if r == "audio/volume" and isinstance(m.get("current"), int):
            c.volume = dict(c.volume, current=max(c.volume["min"], min(c.volume["max"], m["current"])),
                            muted=bool(m.get("muted")))
            return self._out(200)
        self._out(404)


VIERA_DDD = """<?xml version="1.0"?>
<root xmlns="urn:schemas-upnp-org:device-1-0">
<specVersion><major>1</major><minor>0</minor></specVersion>
<device>
<deviceType>urn:panasonic-com:device:p00RemoteController:1</deviceType>
<friendlyName>55GZ950</friendlyName>
<manufacturer>Panasonic</manufacturer>
<modelName>Panasonic VIErA</modelName>
<modelNumber>TX-55GZ950B</modelNumber>
<UDN>uuid:4d454930-0200-1000-8001-000000000000</UDN>
<serviceList><service>
<serviceType>urn:panasonic-com:service:p00NetworkControl:1</serviceType>
<serviceId>urn:upnp-org:serviceId:p00NetworkControl</serviceId>
<SCPDURL>/nrc/sdd_0.xml</SCPDURL><controlURL>/nrc/control_0</controlURL><eventSubURL>/nrc/event_0</eventSubURL>
</service></serviceList>
</device>
</root>
"""
VIERA_DMR = """<?xml version="1.0"?>
<root xmlns="urn:schemas-upnp-org:device-1-0"><device>
<deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType><friendlyName>55GZ950</friendlyName>
<manufacturer>Panasonic</manufacturer><serviceList>
<service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
<serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId><SCPDURL>/dmr/RenderingControl.xml</SCPDURL>
<controlURL>/dmr/control_0</controlURL><eventSubURL>/dmr/event_0</eventSubURL></service>
<service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
<serviceId>urn:upnp-org:serviceId:AVTransport</serviceId><SCPDURL>/dmr/AVTransport.xml</SCPDURL>
<controlURL>/dmr/control_0</controlURL><eventSubURL>/dmr/event_2</eventSubURL></service>
</serviceList></device></root>
"""
VIERA_FAULT = ('<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
               's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><s:Fault><faultcode>s:Client</faultcode>'
               '<faultstring>UPnPError</faultstring><detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0">'
               '<errorCode>{code}</errorCode><errorDescription>{text}</errorDescription></UPnPError></detail></s:Fault>'
               '</s:Body></s:Envelope>')


class _Viera(BaseHTTPRequestHandler):
    """Viera on 55000: NRC and DMR SOAP. A SOAP call must carry the envelope, Content-Type
    text/xml and a SOAPACTION naming the same service and action as the body, or it gets a 500
    fault. `encrypted` (2019+ sets): plain X_SendKey gets the fault panasonic_viera reads as
    "pair first"; the DMR side (volume, playback) still answers."""
    encrypted, seen = False, []
    vol, muted = 20, False

    def log_message(self, *a):
        pass

    def _out(self, code, text=""):
        data = text.encode()
        self.send_response(code)
        self.send_header("Content-Type", 'text/xml; charset="utf-8"')
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        type(self).seen.append(("GET", self.path, None, None))
        if self.path == "/nrc/ddd.xml":
            return self._out(200, VIERA_DDD)
        if self.path == "/dmr/ddd.xml":
            return self._out(200, VIERA_DMR)
        self._out(404)

    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
        action = self.headers.get("SOAPACTION") or ""
        c = type(self)
        c.seen.append(("POST", self.path, body, action))
        m = re.fullmatch(r'"urn:([\w:.-]+)#(\w+)"', action)
        inner = re.search(r'<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"[^>]*><s:Body>'
                          r'<u:(\w+) xmlns:u="urn:([\w:.-]+)">(.*)</u:\1></s:Body></s:Envelope>', body, re.S)
        if (not m or not inner or (m[1], m[2]) != (inner[2], inner[1])
                or not (self.headers.get("Content-Type") or "").startswith("text/xml")):
            return self._out(500, VIERA_FAULT.format(code=401, text="Invalid Action"))
        service, name, args = m[1], m[2], dict(re.findall(r"<(\w+)>([^<]*)</\1>", inner[3]))
        ok = lambda out="": self._out(200, f'<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
                                           f's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:{name}Response '
                                           f'xmlns:u="urn:{service}">{out}</u:{name}Response></s:Body></s:Envelope>')
        if self.path == "/nrc/control_0" and service == "panasonic-com:service:p00NetworkControl:1":
            if name == "X_SendKey":
                if c.encrypted:
                    return self._out(500, VIERA_FAULT.format(code=401, text="Unauthorized"))
                if re.fullmatch(r"NRC_[A-Z0-9_]+-ONOFF", args.get("X_KeyEvent", "")):
                    return ok()
            return self._out(500, VIERA_FAULT.format(code=401, text="Invalid Action"))
        if self.path == "/dmr/control_0" and service == "schemas-upnp-org:service:RenderingControl:1":
            if args.get("InstanceID") != "0" or args.get("Channel") != "Master":
                return self._out(500, VIERA_FAULT.format(code=402, text="Invalid Args"))
            if name == "GetVolume":
                return ok(f"<CurrentVolume>{c.vol}</CurrentVolume>")
            if name == "SetVolume":
                c.vol = int(args["DesiredVolume"])
                return ok()
            if name == "GetMute":
                return ok(f"<CurrentMute>{int(c.muted)}</CurrentMute>")
            if name == "SetMute":
                c.muted = args["DesiredMute"] in ("1", "true")
                return ok()
        if self.path == "/dmr/control_0" and service == "schemas-upnp-org:service:AVTransport:1":
            if name == "SetAVTransportURI" and args.get("CurrentURI") and "&lt;DIDL-Lite" in inner[3]:
                return ok()
            if name == "Play" and args.get("Speed") == "1":
                return ok()
        self._out(500, VIERA_FAULT.format(code=401, text="Invalid Action"))


def _emulate(port, handler, **state):
    h = type(handler.__name__, (handler,), dict(state, seen=[]))
    srv = ThreadingHTTPServer(("127.0.0.1", 0), h)
    srv.daemon_threads = True
    LAN[port] = srv.server_address[1]
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv, h


@unittest.skipUnless(HAVE_QT, "PyQt6 with QtWebSockets is not installed")
class Emulators(_QtCase):
    """The real remotes, identify() and volume backends against the emulators above."""

    def emulate(self, port, handler, **state):
        srv, h = _emulate(port, handler, **state)
        self.servers.append(srv)
        return h

    def posts(self, h):
        return [p for m, p, *_ in h.seen if m == "POST"]

    # ---- Roku

    def test_roku(self):
        h = self.emulate(8060, _Roku)
        d = NT.identify("127.0.0.1")
        self.assertEqual((d["kind"], d["name"], d["model"]), ("roku", "Kitchen TV", "Roku TCL•Roku TV"))
        self.assertEqual(d["mac"], "02:00:00:00:00:0a")                  # on Wi-Fi: the Wi-Fi MAC wakes it
        r = self.remotes["roku"]
        r.connect_to(d)
        self.assertTrue(self.pump(lambda: r.state == "ready"), self.states)
        self.assertEqual([i for _, i in r.apps], ["tvinput.hdmi1", "12", "837", "291097"])
        for code in (19, 20, 21, 22, 23, 4, 3, 24, 25, 164, 85, 89, 90, 165, 166, 167, 26, 224, 223, 66, 67):
            r.key(code)
        r.text("a €")
        r.launch("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        r.launch("disney+")
        n = 21 + 3 + 2
        self.assertTrue(self.pump(lambda: len(self.posts(h)) == n, 8), h.seen)
        self.assertEqual(self.said, [])
        self.assertEqual(r.state, "ready")
        sent = self.posts(h)
        self.assertEqual(sent[21:24], ["/keypress/Lit_a", "/keypress/Lit_%20", "/keypress/Lit_%E2%82%AC"])
        self.assertEqual(sent[24], "/launch/837?contentId=dQw4w9WgXcQ&mediaType=live")
        self.assertEqual(sent[25], "/launch/291097")
        r.play("http://192.0.2.5:8080/a.mp4", "A", "video/mp4")
        r.play("http://192.0.2.5:8080/b.mp3", "B", "audio/mpeg")
        r.play("http://192.0.2.5:8080/c.jpg", "C", "image/jpeg")
        self.assertEqual(len(self.posts(h)), n + 3)
        b = NT.volume_backend("roku")
        self.assertTrue(all(b.key({"ip": "127.0.0.1"}, {}, k) for k in (24, 25, 164)))

    def test_roku_mobile_control_limited(self):
        h = self.emulate(8060, _Roku, mode="limited")
        r = self.remotes["roku"]
        r.connect_to(NT.identify("127.0.0.1"))
        self.assertTrue(self.pump(lambda: r.state == "ready"), self.states)
        r.key(19)
        self.assertTrue(self.pump(lambda: self.said == ["ТВ отклонил команду"]), self.said)
        self.assertEqual(r.state, "ready")
        self.assertFalse(NT.volume_backend("roku").key({"ip": "127.0.0.1"}, {}, 24))
        self.assertEqual(self.posts(h), ["/keypress/Up", "/keypress/VolumeUp"])

    # ---- Philips

    def test_philips_api6(self):
        h = self.emulate(1925, _Philips, api=6)
        d = NT.identify("127.0.0.1")
        self.assertEqual((d["kind"], d["name"], d["model"], d["api"]), ("philips", "Living room", "Philips", 6))
        self.assertEqual(d["mac"], "02:00:00:00:01:0b")                  # the wired one, listed second
        r = self.remotes["philips"]
        r.connect_to(d)
        self.assertTrue(self.pump(lambda: r.state == "ready"), self.states)
        codes = (19, 20, 21, 22, 23, 4, 3, 24, 25, 164, 85, 126, 127, 86, 89, 90, 87, 88, 165, 166, 167, 175, 178,
                 82, 84, 183, 184, 185, 186, 7, 16, 26)
        for code in codes:
            r.key(code)
        self.assertTrue(self.pump(lambda: len(self.posts(h)) == len(codes), 8), h.seen)
        self.assertEqual(r.state, "ready")
        self.assertEqual(self.said, [])                                  # every key name is one the TV knows
        h.power = "Standby"
        r.key(223)                                                       # the sleep timer on a TV in standby
        r.key(3)
        self.assertTrue(self.pump(lambda: len(self.posts(h)) == len(codes) + 1), h.seen)
        self.assertEqual(json.loads(h.seen[-1][2]), {"key": "Home"})
        b, tv = NT.volume_backend("philips"), {"ip": "127.0.0.1", "api": 6}
        self.assertEqual(b.read(tv, {}), (20, False))                    # 12 of 0..60
        self.assertTrue(b.set(tv, {}, 50))
        self.assertEqual(h.volume["current"], 30)
        self.assertTrue(b.key(tv, {}, 164))

    def test_philips_api1(self):
        h = self.emulate(1925, _Philips, api=1)
        d = NT.identify("127.0.0.1")
        self.assertEqual((d["kind"], d["model"], d["api"]), ("philips", "Philips 42PFL6008K/12", 1))
        r = self.remotes["philips"]
        r.connect_to(d)
        self.assertTrue(self.pump(lambda: r.state == "ready"), self.states)
        for code in (126, 85, 127, 19, 26):
            r.key(code)
        self.assertTrue(self.pump(lambda: len(self.posts(h)) == 5), h.seen)
        self.assertEqual([json.loads(b)["key"] for m, _p, b in h.seen if m == "POST"],
                         ["PlayPause", "PlayPause", "Pause", "CursorUp", "Standby"])
        self.assertEqual(self.said, [])
        self.assertEqual(NT.volume_backend("philips").read({"ip": "127.0.0.1", "api": 1}, {}), (20, False))

    def test_philips_android_is_not_taken(self):
        self.emulate(1925, _Philips, api=6)
        atv = _Closer()                                                  # the Android TV remote's port answers
        self.addCleanup(atv.close)
        LAN[6466] = atv.port
        self.assertIsNone(NT.identify("127.0.0.1"))

    # ---- Panasonic

    def test_viera(self):
        h = self.emulate(55000, _Viera)
        d = NT.identify("127.0.0.1")
        self.assertEqual((d["kind"], d["name"], d["model"]), ("viera", "55GZ950", "Panasonic TX-55GZ950B"))
        r = self.remotes["viera"]
        r.connect_to(d)
        self.assertTrue(self.pump(lambda: r.state == "ready"), self.states)
        codes = (19, 20, 21, 22, 23, 4, 3, 24, 25, 164, 26, 85, 85, 86, 89, 90, 87, 88, 165, 166, 167, 172, 175, 178,
                 82, 111, 183, 7, 16)
        for code in codes:
            r.key(code)
        self.assertTrue(self.pump(lambda: len(self.posts(h)) == len(codes), 8), h.seen)
        self.assertEqual(self.said, [])
        keys = [re.search(r"<X_KeyEvent>(.*?)<", b)[1] for m, p, b, _a in h.seen if m == "POST"]
        self.assertEqual(keys[11:13], ["NRC_PAUSE-ONOFF", "NRC_PLAY-ONOFF"])
        r.play("http://192.0.2.5:8080/a.mp4?x=1&y=2", "A & B", "video/mp4")
        b, tv = NT.volume_backend("viera"), {"ip": "127.0.0.1"}
        self.assertEqual(b.read(tv, {}), (20, False))
        self.assertTrue(b.set(tv, {}, 35))
        self.assertEqual(h.vol, 35)
        self.assertTrue(b.key(tv, {}, 24))

    def test_viera_encrypted(self):
        h = self.emulate(55000, _Viera, encrypted=True)
        r = self.remotes["viera"]
        r.connect_to(NT.identify("127.0.0.1"))
        self.assertTrue(self.pump(lambda: r.state == "ready"), self.states)
        r.key(19)
        self.assertTrue(self.pump(lambda: self.said == ["ТВ отклонил команду"]), self.said)
        b, tv = NT.volume_backend("viera"), {"ip": "127.0.0.1"}
        self.assertTrue(b.key(tv, {}, 24))                               # the key is refused: one step by read + set
        self.assertEqual(h.vol, 21)
        r.play("http://192.0.2.5:8080/a.mp4", "A", "video/mp4")          # playback is not behind the code


if __name__ == "__main__":
    unittest.main()
