# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
"""fling_nettv's Kodi (JSON-RPC) and plain DLNA renderer kinds, and the Fire TV bits of
fling_app / fling_remote, against stand-ins on 127.0.0.1 (ports the system picks). No TV is
contacted; what a real Kodi or renderer does is not checked here.

    python -m unittest discover -s desktop/tests
"""
import base64
import json
import os
import re
import sys
import threading
import time
import unittest
import unittest.mock
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))

import fling_nettv as NT  # noqa: E402

IP = "127.0.0.1"


class _Kodi(BaseHTTPRequestHandler):
    """Kodi's /jsonrpc: answers the calls Flingport makes, records them."""
    login = None                                         # ("kodi", "pw"): wants Basic auth
    calls: list = []
    players: list = []
    state: dict = {}

    def log_message(self, *a):
        pass

    def _send(self, code, data=b"", headers=()):
        self.send_response(code)
        for k, v in headers:
            self.send_header(k, v)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        cls = type(self)
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
        if self.path != "/jsonrpc":
            return self._send(404)
        if cls.login:
            want = "Basic " + base64.b64encode(":".join(cls.login).encode()).decode()
            if self.headers.get("Authorization") != want:
                return self._send(401, b"", (("WWW-Authenticate", 'Basic realm="Kodi"'),))
        m = json.loads(body)
        meth, p = m["method"], m.get("params") or {}
        cls.calls.append((meth, p))
        res = "OK"
        if meth == "JSONRPC.Ping":
            res = "pong"
        elif meth == "Application.GetProperties":
            res = {"name": "Kodi", "version": {"major": 21, "minor": 1}, "volume": cls.state.get("vol", 40),
                   "muted": cls.state.get("muted", False)}
        elif meth == "XBMC.GetInfoLabels":
            res = {"System.FriendlyName": "Kodi (den)"}
        elif meth == "Player.GetActivePlayers":
            res = cls.players
        elif meth == "Application.SetVolume" and isinstance(p.get("volume"), int):
            cls.state["vol"] = p["volume"]
        elif meth == "Player.Open" and "bad" in json.dumps(p):
            return self._send(200, json.dumps({"jsonrpc": "2.0", "id": 1, "error": {"code": -32602, "message": "Invalid params."}}).encode())
        self._send(200, json.dumps({"jsonrpc": "2.0", "id": m.get("id"), "result": res}).encode())


def _desc(port, kodi=False, rc=True, avt_v=1):
    rc_block = ("<service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>"
                "<controlURL>/rc</controlURL><SCPDURL>/rc.xml</SCPDURL></service>") if rc else ""
    return ('<?xml version="1.0"?><root xmlns="urn:schemas-upnp-org:device-1-0"><device>'
            '<deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>'
            f'<friendlyName>{"Kodi (den)" if kodi else "Hall TV"}</friendlyName>'
            f'<manufacturer>{"XBMC Foundation" if kodi else "Hisense"}</manufacturer>'
            f'<modelName>{"Kodi" if kodi else "55A6"}</modelName>'
            + (f"<presentationURL>http://{IP}:{kodi}/</presentationURL>" if kodi else "")
            + '<serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:'
            f'{avt_v}</serviceType><controlURL>/avt</controlURL><SCPDURL>/avt.xml</SCPDURL></service>{rc_block}'
            "</serviceList></device></root>")


class _Renderer(BaseHTTPRequestHandler):
    """A MediaRenderer: its description, AVTransport and RenderingControl."""
    desc = ""
    calls: list = []
    st: dict = {}

    def log_message(self, *a):
        pass

    def _send(self, code, text=""):
        data = text.encode()
        self.send_response(code)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        self._send(200, type(self).desc) if self.path == "/desc.xml" else self._send(404)

    def do_POST(self):
        cls = type(self)
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
        action = (self.headers.get("SOAPACTION") or "").strip('"')
        name = action.split("#")[-1]
        cls.calls.append((self.path, action, body))
        inner = ""
        if name == "GetTransportInfo":
            inner = f"<CurrentTransportState>{cls.st.get('t', 'STOPPED')}</CurrentTransportState>"
        elif name == "Play":
            cls.st["t"] = "PLAYING"
        elif name in ("Pause", "Stop"):
            cls.st["t"] = "PAUSED_PLAYBACK" if name == "Pause" else "STOPPED"
        elif name == "GetVolume":
            inner = f"<CurrentVolume>{cls.st.get('vol', 30)}</CurrentVolume>"
        elif name == "SetVolume":
            cls.st["vol"] = int(re.search(r"<DesiredVolume>(\d+)<", body)[1])
        elif name == "GetMute":
            inner = "<CurrentMute>0</CurrentMute>"
        self._send(200, f'<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body>'
                        f'<u:{name}Response xmlns:u="x">{inner}</u:{name}Response></s:Body></s:Envelope>')


def _start(base, **attrs):
    handler = type("H", (base,), {"calls": [], **attrs})
    srv = ThreadingHTTPServer((IP, 0), handler)          # a free high port
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv, handler, srv.server_address[1]


class _Case(unittest.TestCase):
    def serve(self, base, **attrs):
        srv, h, port = _start(base, **attrs)
        self.addCleanup(lambda: (srv.shutdown(), srv.server_close()))
        return h, port

    def setUp(self):
        NT._rc_cache.clear()


class Protocols(unittest.TestCase):
    def test_kinds(self):
        for k in ("kodi", "dlna"):
            self.assertIn(k, NT.KINDS)
            self.assertTrue(NT.PORTS[k])
            self.assertTrue(NT.is_net({"kind": k}))
            self.assertEqual(NT.status_text(k, "ready"), NT.LABEL[k])
        self.assertEqual(NT.status_text("kodi", "error"), "Kodi · ТВ не отвечает")
        for k in ("webos", "roku", "philips", "viera"):
            self.assertIn(k, NT.KINDS)
        self.assertTrue(all(isinstance(ru, str) and en for ru, en in NT.PHRASES))

    def test_kodi(self):
        self.assertEqual(json.loads(NT.kodi_request("Input.Up")),
                         {"jsonrpc": "2.0", "id": 1, "method": "Input.Up", "params": {}})
        self.assertEqual(NT.kodi_result('{"jsonrpc":"2.0","id":1,"result":"pong"}'), "pong")
        with self.assertRaises(NT.KodiError):
            NT.kodi_result('{"jsonrpc":"2.0","id":1,"error":{"code":-32601,"message":"Method not found."}}')
        with self.assertRaises(NT.KodiError):
            NT.kodi_result("<html>")
        with self.assertRaises(NT.KodiError):
            NT.kodi_result('{"x": 1}')
        self.assertEqual(NT.kodi_headers(("kodi", "pw")), {"Authorization": "Basic a29kaTpwdw=="})
        self.assertEqual(NT.kodi_headers(None), {})
        self.assertEqual(NT.KODI_KEYS[19], ("Input.Up", {}))
        self.assertEqual(NT.KODI_KEYS[24], ("Application.SetVolume", {"volume": "increment"}))
        self.assertEqual(NT.KODI_KEYS[164], ("Application.SetMute", {"mute": "toggle"}))
        self.assertEqual(NT.KODI_KEYS[9], ("Input.ExecuteAction", {"action": "number2"}))
        self.assertEqual(NT.kodi_open("https://youtu.be/dQw4w9WgXcQ"),
                         ("Player.Open", {"item": {"file": NT.KODI_YOUTUBE + "dQw4w9WgXcQ"}}))
        self.assertEqual(NT.kodi_open("http://10.0.0.2/a.mkv"), ("Player.Open", {"item": {"file": "http://10.0.0.2/a.mkv"}}))
        self.assertEqual(NT.kodi_open("plugin.video.jellyfin"), ("Addons.ExecuteAddon", {"addonid": "plugin.video.jellyfin"}))
        self.assertIsNone(NT.kodi_open("netflix://"))
        self.assertIsNone(NT.kodi_open(""))

    def test_dlna(self):
        i = NT.upnp_av_description(_desc(1), "http://10.0.0.9:49152/desc.xml")
        self.assertEqual((i["name"], i["model"], i["avt"], i["avt_service"]),
                         ("Hall TV", "Hisense 55A6", "http://10.0.0.9:49152/avt", "urn:schemas-upnp-org:service:AVTransport:1"))
        self.assertEqual(i["rc"]["control"], "http://10.0.0.9:49152/rc")
        self.assertIsNone(NT.upnp_av_description(_desc(1).replace("AVTransport", "ContentDirectory"), "http://x/"))
        self.assertIsNone(NT.upnp_av_description(_desc(1, rc=False), "http://10.0.0.9/d.xml")["rc"])
        head, body = NT.dlna_set_uri("urn:schemas-upnp-org:service:AVTransport:2", "http://h/a.mp3", "A & B", "audio/mpeg")
        self.assertEqual(head, '"urn:schemas-upnp-org:service:AVTransport:2#SetAVTransportURI"')
        self.assertIn("object.item.audioItem.musicTrack", body)
        self.assertIn("A &amp;amp; B", body)                        # DIDL inside the SOAP argument: escaped twice
        self.assertEqual(NT.dlna_set_uri(NT.UPNP_AVT, "u", "t", "video/mp4"), NT.av_set_uri("u", "t", "video/mp4"))


class Kodi(_Case):
    def test_probe_and_names(self):
        h, port = self.serve(_Kodi, players=[], state={})
        self.assertEqual(NT.kodi_probe(IP, port), "pong")
        d = NT.kodi_identify(IP, ports=(port,))
        self.assertEqual(d, {"ip": IP, "name": "Kodi (den)", "model": "Kodi 21.1", "kind": "kodi", "port": port})
        h.login = ("kodi", "pw")
        self.assertEqual(NT.kodi_probe(IP, port), "auth")
        self.assertEqual(NT.kodi_probe(IP, port, ("kodi", "nope")), "auth")
        self.assertEqual(NT.kodi_probe(IP, port, ("kodi", "pw")), "pong")
        self.assertEqual(NT.kodi_identify(IP, ports=(port,))["name"], "Kodi")       # no login: the plain name

    def test_not_kodi(self):
        _r, port = self.serve(_Renderer, desc="", st={})
        self.assertIsNone(NT.kodi_probe(IP, port))
        self.assertIsNone(NT.kodi_identify(IP, ports=(port,)))

    def test_volume(self):
        h, port = self.serve(_Kodi, players=[], state={"vol": 40}, login=("kodi", "pw"))
        b = NT.volume_backend("kodi")
        tv, conf = {"ip": IP, "port": port}, {"samsung": {"kodi_auth": {IP: ["kodi", "pw"]}}}
        self.assertEqual(b.read(tv, conf), (40, False))
        self.assertTrue(b.set(tv, conf, 70))
        self.assertEqual(h.state["vol"], 70)
        self.assertTrue(b.key(tv, conf, 25))
        self.assertEqual(h.calls[-1], ("Application.SetVolume", {"volume": "decrement"}))
        self.assertFalse(b.key(tv, conf, 19))
        self.assertIsNone(b.read(tv, {}))                                         # no login


class Dlna(_Case):
    def test_identify(self):
        _h, port = self.serve(_Renderer, st={})
        _h.desc = _desc(port)
        loc = f"http://{IP}:{port}/desc.xml"
        d = NT.dlna_identify(IP, loc)
        self.assertEqual(d, {"ip": IP, "name": "Hall TV", "model": "Hisense 55A6", "kind": "dlna", "location": loc, "port": port})
        self.assertIsNone(NT._dlna_at(IP, f"http://10.0.0.1:{port}/desc.xml", time.monotonic() + 1))   # another address
        _h.desc = _desc(port, rc=False).replace("AVTransport", "ContentDirectory")
        self.assertIsNone(NT.dlna_renderer(IP, loc, timeout=0.5))

    def test_soft_renderers(self):
        """PCs, phones and NAS players are not listed; TVs, boxes, receivers and an Xbox are."""
        for maker, model in (("Microsoft Corporation", "Windows Media Player"), ("Bubblesoft", "BubbleUPnP Renderer"),
                             ("VideoLAN", "VLC"), ("Synology Inc", "DS918+"), ("Plex, Inc.", "Plex Media Player"),
                             ("", "gmediarender")):
            self.assertTrue(NT.soft_renderer(maker, model), (maker, model))
        for maker, model in (("Hisense", "55A6"), ("TCL", "C735"), ("Denon", "AVR-X2700H"), ("Sony", "STR-DN1080"),
                             ("Microsoft Corporation", "Xbox One"), ("Sharp", "4T-C50")):
            self.assertFalse(NT.soft_renderer(maker, model), (maker, model))
        h, port = self.serve(_Renderer, st={})
        h.desc = _desc(port).replace("Hisense", "Microsoft Corporation").replace("55A6", "Windows Media Player")
        self.assertIsNone(NT.dlna_identify(IP, f"http://{IP}:{port}/desc.xml"))

    def test_kodi_renderer(self):
        _k, kport = self.serve(_Kodi, players=[], state={})
        h, port = self.serve(_Renderer, st={})
        h.desc = _desc(port, kodi=kport)
        d = NT.dlna_identify(IP, f"http://{IP}:{port}/desc.xml")
        self.assertEqual((d["kind"], d["port"], d["name"]), ("kodi", kport, "Kodi (den)"))

    def test_volume(self):
        h, port = self.serve(_Renderer, st={"vol": 30})
        h.desc = _desc(port)
        b = NT.volume_backend("dlna")
        tv = {"ip": IP, "location": f"http://{IP}:{port}/desc.xml"}
        self.assertEqual(b.read(tv, {}), (30, False))
        self.assertTrue(b.set(tv, {}, 55))
        self.assertEqual(h.st["vol"], 55)

    def test_identify_order(self):
        """identify(): Kodi before Philips, the renderer last; neither where the Android TV remote answers."""
        kh, kport = self.serve(_Kodi, players=[], state={})
        h, port = self.serve(_Renderer, st={})
        h.desc = _desc(port)
        real, atv = NT._open, {"on": False}
        fixed = {8060, 55000, 3000, 3001, 1925, 8008, 8009}

        def fake_open(ip, p, timeout=0.6):
            if p == 6466:
                return atv["on"]
            return False if p in fixed else real(ip, p, timeout)
        loc = f"http://{IP}:{port}/desc.xml"
        with unittest.mock.patch.object(NT, "_open", fake_open), unittest.mock.patch.object(NT, "KODI_PORTS", (kport,)):
            self.assertEqual(NT.identify(IP, "", loc)["kind"], "kodi")
            with unittest.mock.patch.object(NT, "KODI_PORTS", (port,)):        # no JSON-RPC there
                self.assertEqual(NT.identify(IP, "", loc)["kind"], "dlna")
            atv["on"] = True
            self.assertIsNone(NT.identify(IP, "", loc))


try:
    from PyQt6.QtCore import QCoreApplication
    HAVE_QT = True
except Exception:
    HAVE_QT = False


@unittest.skipUnless(HAVE_QT, "PyQt6 is not installed")
class Remotes(_Case):
    @classmethod
    def setUpClass(cls):
        cls.app = QCoreApplication.instance() or QCoreApplication([])

    def setUp(self):
        super().setUp()
        self.conf, self.saves, self.said, self.states = {}, [], [], []
        self.remotes = NT.make_remotes(self.conf, lambda: self.saves.append(1))
        for r in self.remotes.values():
            r.said.connect(self.said.append)
            r.state_changed.connect(lambda st, k=r.kind: self.states.append((k, st)))
        self.addCleanup(lambda: [r.close() for r in self.remotes.values()])

    def pump(self, until, sec=5.0):
        end = time.monotonic() + sec
        while time.monotonic() < end:
            self.app.processEvents()
            if until():
                return True
            time.sleep(0.005)
        return False

    def test_kodi(self):
        h, port = self.serve(_Kodi, players=[{"playerid": 1, "type": "video"}], state={})
        r = self.remotes["kodi"]
        r.connect_to({"ip": IP, "kind": "kodi", "name": "Kodi", "port": port})
        self.assertTrue(self.pump(lambda: r.state == "ready"), self.states)
        r.key(19); r.key(85); r.key(24); r.key(9999); r.text("ж1"); r.launch("https://youtu.be/dQw4w9WgXcQ")
        r.launch("netflix://")
        want = [("Input.Up", {}), ("Player.GetActivePlayers", {}), ("Player.PlayPause", {"playerid": 1, "play": "toggle"}),
                ("Application.SetVolume", {"volume": "increment"}), ("Input.SendText", {"text": "ж1", "done": False}),
                ("Player.Open", {"item": {"file": NT.KODI_YOUTUBE + "dQw4w9WgXcQ"}})]
        self.assertTrue(self.pump(lambda: h.calls[1:] == want), h.calls)
        self.assertEqual(self.said, ["Этого приложения нет на ТВ."])
        r.play("http://10.0.0.2/f.mp4", "f", "video/mp4")
        self.assertEqual(h.calls[-1], ("Player.Open", {"item": {"file": "http://10.0.0.2/f.mp4"}}))
        with self.assertRaises(RuntimeError):
            r.play("http://10.0.0.2/bad.mp4", "f", "video/mp4")
        r.launch("http://10.0.0.2/bad.mkv")                               # a JSON-RPC error: said, the link stays
        self.assertTrue(self.pump(lambda: "ТВ отклонил команду" in self.said), self.said)
        self.assertEqual(r.state, "ready")

    def test_kodi_login(self):
        h, port = self.serve(_Kodi, players=[], state={}, login=("osmc", "s3cret"))
        r = self.remotes["kodi"]
        asked = []
        r.ask = lambda tv: asked.append(tv["ip"]) or ("osmc", "s3cret")
        r.connect_to({"ip": IP, "kind": "kodi", "name": "Kodi", "port": port})
        self.assertTrue(self.pump(lambda: r.state == "ready"), self.states)
        self.assertIn(("kodi", "denied"), self.states)
        self.assertEqual(asked, [IP])
        self.assertEqual(self.conf["kodi_auth"], {IP: ["osmc", "s3cret"]})
        self.assertTrue(self.saves)
        r.key(3)
        self.assertTrue(self.pump(lambda: h.calls and h.calls[-1] == ("Input.Home", {})), h.calls)

    def test_kodi_login_cancelled(self):
        _h, port = self.serve(_Kodi, players=[], state={}, login=("kodi", "x"))
        r = self.remotes["kodi"]
        r.ask = lambda tv: None
        r.connect_to({"ip": IP, "kind": "kodi", "name": "Kodi", "port": port})
        self.assertTrue(self.pump(lambda: r.state == "denied"), self.states)
        self.pump(lambda: False, 0.3)
        self.assertEqual(r.state, "denied")
        self.assertNotIn("kodi_auth", self.conf)
        self.assertIn("Kodi просит пароль веб-сервера", self.said)

    def test_dlna(self):
        h, port = self.serve(_Renderer, st={"vol": 30})
        h.desc = _desc(port)
        r = self.remotes["dlna"]
        tv = {"ip": IP, "kind": "dlna", "name": "Hall TV", "location": f"http://{IP}:{port}/desc.xml", "port": port}
        r.connect_to(tv)
        self.assertTrue(self.pump(lambda: r.state == "ready"), self.states)
        r.play("http://10.0.0.2/f.mp4", "f", "video/mp4")
        self.assertEqual([c[1].split("#")[1] for c in h.calls], ["Stop", "SetAVTransportURI", "Play"])
        self.assertTrue(all(c[0] == "/avt" for c in h.calls))
        self.assertIn("http://10.0.0.2/f.mp4", h.calls[1][2])
        del h.calls[:]
        r.key(85); r.key(24); r.key(19); r.text("x")
        self.assertTrue(self.pump(lambda: h.st.get("vol") == 31 and h.st.get("t") == "PAUSED_PLAYBACK"), (h.calls, h.st))
        self.assertEqual(self.said, ["Этот ТВ не принимает текст"])
        r.key(85)
        self.assertTrue(self.pump(lambda: h.st.get("t") == "PLAYING"), h.calls)
        r.key(86)
        self.assertTrue(self.pump(lambda: h.st.get("t") == "STOPPED"), h.calls)

    def test_dlna_moved(self):
        """The description moved (a new port after a restart): the old one fails, it is looked up again."""
        h, port = self.serve(_Renderer, st={})
        h.desc = _desc(port)
        r = self.remotes["dlna"]
        tv = {"ip": IP, "kind": "dlna", "name": "Hall TV", "location": f"http://{IP}:{port}/gone.xml", "port": port}
        with unittest.mock.patch.object(NT, "_ssdp_locations", lambda ip, deadline: [f"http://{IP}:{port}/desc.xml"]):
            r.connect_to(tv)
            self.assertTrue(self.pump(lambda: r.state == "ready"), self.states)
        self.assertEqual(tv["location"], f"http://{IP}:{port}/desc.xml")

    def test_dlna_gone(self):
        r = self.remotes["dlna"]
        with unittest.mock.patch.object(NT, "_ssdp_locations", lambda ip, deadline: []):
            r.connect_to({"ip": IP, "kind": "dlna", "name": "x", "location": f"http://{IP}:9/desc.xml"})
            self.assertTrue(self.pump(lambda: r.state == "error", 8), self.states)


class FireTv(unittest.TestCase):
    def test_apps(self):
        import fling_remote as R
        yt = {"name": "YouTube", "pkg": "com.google.android.youtube.tv", "link": "vnd.youtube.launch://"}
        self.assertEqual([a["pkg"] for a in R.firetv_apps(yt)], ["com.amazon.firetv.youtube", "com.google.android.youtube.tv"])
        self.assertEqual([a["pkg"] for a in R.firetv_apps({"pkg": "com.amazon.amazonvideo.livingroom"})],
                         ["com.amazon.avod", "com.amazon.amazonvideo.livingroom"])
        self.assertEqual(R.firetv_apps({"pkg": "com.netflix.ninja"}), [{"pkg": "com.netflix.ninja"}])
        self.assertIn("com.amazon.tv.launcher", R._HIDDEN)

    def test_detect(self):
        import fling_app as F
        self.assertTrue(F.is_firetv("Amazon", "AFTMM"))
        self.assertTrue(F.is_firetv("", "AFTKA"))
        self.assertFalse(F.is_firetv("Xiaomi", "MiTV-AFKR0"))
        self.assertFalse(F.is_firetv("", ""))

        class R:
            def __init__(self, out, code=0):
                self.stdout, self.returncode = out, code
        with unittest.mock.patch.object(F, "adb_cmd", lambda ip, args, timeout=0: R("Amazon/AFTSSS\n")):
            self.assertEqual(F.adb_firetv("192.0.2.5"), "AFTSSS")
        with unittest.mock.patch.object(F, "adb_cmd", lambda ip, args, timeout=0: R("Google/Chromecast\n")):
            self.assertIsNone(F.adb_firetv("192.0.2.5"))
        with unittest.mock.patch.object(F, "adb_cmd", lambda ip, args, timeout=0: R("", 1)):
            self.assertIsNone(F.adb_firetv("192.0.2.5"))


if __name__ == "__main__":
    unittest.main()
