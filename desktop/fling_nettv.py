# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
# Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
"""More TVs over their own network remotes — the same four systems as the phone app:

  webos    LG webOS: SSAP, JSON over a WebSocket (wss://TV:3001, older sets ws://TV:3000). The
           first time the TV asks on its screen, then hands out a key Flingport keeps. Remote keys go
           over a second socket the TV names.
  roku     Roku TVs (TCL, Hisense, Sharp, Philips… "Roku TV") and boxes: ECP, HTTP on port 8060.
  philips  Philips without Android TV: JointSpace, JSON over HTTP on port 1925.
  viera    Panasonic Viera: UPnP SOAP on port 55000 (sets that want a code first refuse).

fling_samsung.Hub hands the panel's keys, typing, apps, links and files to the remote of the
selected TV's kind, so the panel works on these TVs like on a Samsung. A TV where the Android
TV remote answers (port 6466) is never taken as one of these.

The first part of the file is the text of the protocols with no Qt in it. desktop/tests/test_nettv.py
runs all of it against protocol emulators (written from Roku's ECP page, aiowebostv, pylips and
panasonic_viera); none of it has run against a real TV of these makers. Not done at all: Philips
Android TV pairing (HTTPS 1926, digest auth) and the encrypted command of 2019+ Panasonic sets.
"""
from __future__ import annotations

import html
import json
import queue
import re
import socket
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor

KINDS = {"webos": "LG", "roku": "Roku", "philips": "Philips", "viera": "Panasonic"}
STALE_PRESS = 6.0        # s: a key press that waited this long in a remote's queue is dropped
PORTS = {"webos": (3001, 3000), "roku": (8060,), "philips": (1925,), "viera": (55000,)}
LABEL = {"webos": "LG · webOS", "roku": "Roku", "philips": "Philips · JointSpace", "viera": "Panasonic · Viera"}
WAKEUP = 224


def is_net(d) -> bool:
    return bool(d) and d.get("kind") in KINDS


def status_text(kind: str, state: str) -> str:
    return {"ready": LABEL[kind], "waiting": "Подтвердите на экране ТВ", "connecting": "Подключаюсь к ТВ…",
            "denied": "ТВ не разрешил подключение"}.get(state, f"{KINDS[kind]} · ТВ не отвечает")


def _tag(xml: str, name: str) -> str:
    m = re.search(rf"<{re.escape(name)}(?:\s[^>]*)?>([^<]*)</{re.escape(name)}>", xml or "")
    return html.unescape(m[1].strip()) if m else ""


def _esc(s: str) -> str:
    return (s or "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace('"', "&quot;")


def _enc(s: str) -> str:
    return urllib.parse.quote(s or "", safe="")


_YT = re.compile(r"(?:v=|youtu\.be/|shorts/|embed/|live/)([A-Za-z0-9_-]{6,})")
_DIGITS = {7 + i: str(i) for i in range(10)}

# ---------------------------------------------------------------- LG webOS (SSAP)

URI_POINTER = "ssap://com.webos.service.networkinput/getPointerInputSocket"
URI_OFF = "ssap://system/turnOff"
URI_APPS = "ssap://com.webos.applicationManager/listLaunchPoints"
URI_LAUNCH = "ssap://system.launcher/launch"
URI_OPEN = "ssap://system.launcher/open"
URI_MEDIA = "ssap://media.viewer/open"
URI_TEXT = "ssap://com.webos.service.ime/insertText"
URI_DELETE = "ssap://com.webos.service.ime/deleteCharacters"
URI_ENTER = "ssap://com.webos.service.ime/sendEnterKey"
URI_NET = "ssap://com.webos.service.connectionmanager/getinfo"
URI_SW = "ssap://com.webos.service.update/getCurrentSWInformation"
WEBOS_ST = "urn:lge-com:service:webos-second-screen:1"
WEBOS_YOUTUBE = "youtube.leanback.v4"
WEBOS_PERMISSIONS = [
    "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CLOSE", "TEST_OPEN", "TEST_PROTECTED", "CONTROL_AUDIO",
    "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK", "CONTROL_INPUT_MEDIA_RECORDING", "CONTROL_INPUT_MEDIA_PLAYBACK",
    "CONTROL_INPUT_TV", "CONTROL_POWER", "CONTROL_TV_SCREEN", "READ_APP_STATUS", "READ_CURRENT_CHANNEL",
    "READ_INPUT_DEVICE_LIST", "READ_NETWORK_STATE", "READ_RUNNING_APPS", "READ_TV_CHANNEL_LIST",
    "WRITE_NOTIFICATION_TOAST", "READ_POWER_STATE", "READ_COUNTRY_INFO", "CONTROL_INPUT_TEXT",
    "CONTROL_MOUSE_AND_KEYBOARD", "READ_INSTALLED_APPS", "READ_SETTINGS"]
# LG Connect SDK's signed manifest, as aiowebostv and pywebostv send it: newer sets grant
# only what a signed manifest lists (getCurrentSWInformation wants READ_UPDATE_INFO)
WEBOS_SIGNED = {
    "appId": "com.lge.test", "created": "20140509",
    "localizedAppNames": {"": "LG Remote App", "ko-KR": "리모컨 앱", "zxx-XX": "ЛГ Rэмotэ AПП"},
    "localizedVendorNames": {"": "LG Electronics"},
    "permissions": ["TEST_SECURE", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD", "READ_INSTALLED_APPS",
                    "READ_LGE_SDX", "READ_NOTIFICATIONS", "SEARCH", "WRITE_SETTINGS", "WRITE_NOTIFICATION_ALERT",
                    "CONTROL_POWER", "READ_CURRENT_CHANNEL", "READ_RUNNING_APPS", "READ_UPDATE_INFO",
                    "UPDATE_FROM_REMOTE_APP", "READ_LGE_TV_INPUT_EVENTS", "READ_TV_CURRENT_TIME"],
    "serial": "2f930e2d2cfe083771f68e4fe7bb07", "vendorId": "com.lge"}
WEBOS_SIGNATURE = (
    "eyJhbGdvcml0aG0iOiJSU0EtU0hBMjU2Iiwia2V5SWQiOiJ0ZXN0LXNpZ25pbmctY2VydCIsInNpZ25hdHVyZVZlcnNpb24iOjF9."
    "hrVRgjCwXVvE2OOSpDZ58hR+59aFNwYDyjQgKk3auukd7pcegmE2CzPCa0bJ0ZsRAcKkCTJrWo5iDzNhMBWRyaMOv5zWSrthlf7G128q"
    "vIlpMT0YNY+n/FaOHE73uLrS/g7swl3/qH/BGFG2Hu4RlL48eb3lLKqTt2xKHdCs6Cd4RMfJPYnzgvI4BNrFUKsjkcu+WD4OO2A27Pq1n"
    "50cMchmcaXadJhGrOqH5YmHdOCj5NSHzJYrsW0HPlpuAx/ECMeIZYDh6RMqaFM2DXzdKX9NmmyqzJ3o/0lkk/N97gfVRLW5hA29yeAwa"
    "CViZNCP8iC9aO0q9fQojoa7NQnAtw==")
WEBOS_KEYS = {
    19: "UP", 20: "DOWN", 21: "LEFT", 22: "RIGHT", 23: "ENTER", 4: "BACK", 111: "EXIT", 3: "HOME",
    82: "MENU", 176: "MENU", 24: "VOLUMEUP", 25: "VOLUMEDOWN", 164: "MUTE", 166: "CHANNELUP",
    167: "CHANNELDOWN", 126: "PLAY", 127: "PAUSE", 86: "STOP", 89: "REWIND", 88: "REWIND",
    90: "FASTFORWARD", 87: "FASTFORWARD", 165: "INFO", 172: "GUIDE", 175: "CC", 178: "INPUT_HUB",
    84: "SEARCH", 183: "RED", 184: "GREEN", 185: "YELLOW", 186: "BLUE", **_DIGITS}
_WEBOS_APPS = (("netflix", "netflix", "netflix"), ("primevideo", "amazon", "amazon"), ("amazon", "amazon", "amazon"),
               ("disney", "disney", "com.disney.disneyplus-prod"), ("spotify", "spotify", "spotify-beehive"),
               ("plex", "plex", "cdp-30"))


def webos_register(client_key: str | None) -> str:
    p = {"forcePairing": False, "pairingType": "PROMPT",
         "manifest": {"appVersion": "1.1", "manifestVersion": 1, "permissions": WEBOS_PERMISSIONS, "signed": WEBOS_SIGNED,
                      "signatures": [{"signature": WEBOS_SIGNATURE, "signatureVersion": 1}]}}
    if client_key:
        p["client-key"] = client_key
    return json.dumps({"type": "register", "id": "reg", "payload": p})


def webos_request(id_: str, uri: str, payload: dict | None = None) -> str:
    m = {"type": "request", "id": id_, "uri": uri}
    if payload:
        m["payload"] = payload
    return json.dumps(m)


def webos_button(name: str) -> str:
    return f"type:button\nname:{name}\n\n"


def webos_socket(path: str | None) -> tuple[str, int, str] | None:
    """(scheme, port, path) of the socket the TV named for remote keys; None when it is no such address."""
    m = re.fullmatch(r"(wss?)://(?:\[[^\]/]+\]|[^/:\s]+)(?::(\d{1,5}))?(/[\x21-\x7e]*)?", (path or "").strip())
    if not m:
        return None
    port = int(m[2]) if m[2] else (443 if m[1] == "wss" else 80)
    return (m[1], port, m[3] or "/") if 1 <= port <= 65535 else None


def webos_launch_points(payload: dict) -> list[tuple[str, str]]:
    """(title, id) of the TV's home-screen apps, in its order."""
    out, seen = [], set()
    for a in (payload or {}).get("launchPoints") or []:
        if not isinstance(a, dict):
            continue
        id_, title = str(a.get("id") or ""), str(a.get("title") or "").strip()
        if title and id_ not in seen and re.fullmatch(r"[A-Za-z0-9][\w.\-]{0,120}", id_):
            seen.add(id_)
            out.append((title, id_))
    return out[:200]


def webos_macs(payload: dict) -> list[str]:
    out = []
    p = payload or {}
    for s in ((p.get("wiredInfo") or {}).get("macAddress"), (p.get("wifiInfo") or {}).get("macAddress"), p.get("device_id")):
        hexs = re.sub(r"[^0-9a-fA-F]", "", str(s or "")).lower()
        if len(hexs) == 12 and hexs != "0" * 12 and re.fullmatch(r"[0-9a-fA-F:\-. ]+", str(s)):
            mac = ":".join(hexs[i:i + 2] for i in range(0, 12, 2))
            if mac not in out:
                out.append(mac)
    return out


def _id_with(word: str, usual: str, apps) -> str:
    ids = [i for _, i in apps]
    if usual in ids:
        return usual
    return next((i for i in ids if word in i.lower()), usual)


def webos_launch(link: str, apps) -> tuple[str, dict] | None:
    """A tile's id or link, or a web page → (uri, payload); None when the TV has no such app."""
    link = (link or "").strip()
    if not link:
        return None
    if any(i == link for _, i in apps):
        return URI_LAUNCH, {"id": link}
    s = link.lower()
    if "youtube" in s or "youtu.be" in s:
        p = {"id": _id_with("youtube", WEBOS_YOUTUBE, apps)}
        yt = _YT.search(link)
        if yt:
            p["contentId"] = "v=" + yt[1]
            p["params"] = {"contentTarget": "https://www.youtube.com/tv?v=" + yt[1]}
        return URI_LAUNCH, p
    for word, in_id, usual in _WEBOS_APPS:
        if word in s:
            return URI_LAUNCH, {"id": _id_with(in_id, usual, apps)}
    if s.startswith(("http://", "https://")):
        return URI_OPEN, {"target": link}               # the TV's browser
    if not apps and re.fullmatch(r"[A-Za-z0-9][\w.\-]{0,120}", link):
        return URI_LAUNCH, {"id": link}                 # the list isn't read yet
    return None


def webos_media(url: str, title: str, mime: str) -> dict:
    return {"target": url, "title": title or "", "description": "", "mimeType": mime or "video/mp4",
            "iconSrc": "", "loop": False}


# ---------------------------------------------------------------- Roku (ECP)

ROKU_ST = "roku:ecp"
ROKU_PLAYER = "15985"                                   # "Play on Roku"
ROKU_KEYS = {19: "Up", 20: "Down", 21: "Left", 22: "Right", 23: "Select", 66: "Enter", 67: "Backspace",
             4: "Back", 3: "Home", 24: "VolumeUp", 25: "VolumeDown", 164: "VolumeMute", 85: "Play",
             126: "Play", 127: "Play", 89: "Rev", 88: "Rev", 90: "Fwd", 87: "Fwd", 165: "Info", 82: "Info",
             176: "Info", 166: "ChannelUp", 167: "ChannelDown", 84: "Search", 26: "Power", 223: "PowerOff",
             224: "PowerOn"}
_ROKU_APPS = (("netflix", "netflix", "12"), ("primevideo", "prime", "13"), ("amazon", "prime", "13"),
              ("disney", "disney", "291097"), ("spotify", "spotify", "22297"), ("plex", "plex", "13535"),
              ("tubi", "tubi", "41468"))


def roku_lit(ch: str) -> str:
    return "/keypress/Lit_" + _enc(ch)


def roku_info(xml: str) -> dict | None:
    if "<device-info" not in (xml or ""):
        return None
    name = _tag(xml, "user-device-name") or _tag(xml, "friendly-device-name") or _tag(xml, "default-device-name") or "Roku"
    model = _tag(xml, "friendly-model-name") or f"{_tag(xml, 'vendor-name')} {_tag(xml, 'model-name')}".strip()
    net = _tag(xml, "network-type").lower()             # the adapter in use wakes, not the other one
    wired = net == "ethernet" or (not net and _tag(xml, "supports-ethernet") == "true")
    mac = _tag(xml, "ethernet-mac") if wired else _tag(xml, "wifi-mac")
    return {"name": name, "model": f"Roku {model}".strip(),
            "mac": (mac or _tag(xml, "wifi-mac") or _tag(xml, "ethernet-mac")).lower()}


def roku_apps(xml: str) -> list[tuple[str, str]]:
    out, seen = [], set()
    for attrs, name in re.findall(r"<app\s+([^>]*)>([^<]*)</app>", xml or ""):
        m = re.search(r'\bid="([A-Za-z0-9][\w.\-]{0,60})"', attrs)
        name = name.strip().replace("&apos;", "'").replace("&quot;", '"').replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
        if m and name and m[1] not in seen:
            seen.add(m[1])
            out.append((name, m[1]))
    return out[:300]


def _roku_id(word: str, usual: str, apps) -> str | None:
    for name, id_ in apps:
        if word in name.lower().replace(" ", ""):
            return id_
    return None if apps else usual                      # the list is read and has none: not on this TV


def roku_launch(link: str, apps) -> str | None:
    link = (link or "").strip()
    if not link:
        return None
    if any(i == link for _, i in apps):
        return "/launch/" + link
    s = link.lower()
    if "youtube" in s or "youtu.be" in s:
        id_ = _roku_id("youtube", "837", apps)
        yt = _YT.search(link)
        return None if id_ is None else f"/launch/{id_}" + (f"?contentId={yt[1]}&mediaType=live" if yt else "")
    for word, in_name, usual in _ROKU_APPS:
        if word in s:
            id_ = _roku_id(in_name, usual, apps)
            return None if id_ is None else "/launch/" + id_
    if not apps and "://" not in s and re.fullmatch(r"[A-Za-z0-9][\w.\-]{0,60}", link):
        return "/launch/" + link
    return None


def roku_play(url: str, title: str, mime: str) -> str:
    m = (mime or "").lower()
    if m.startswith("image/"):
        return f"/input/{ROKU_PLAYER}?t=p&u={_enc(url)}&tr=crossfade"
    if m.startswith("audio/"):
        fmt = "m4a" if any(x in m for x in ("mp4", "aac", "m4a")) else "flac" if "flac" in m else "mp3"
        return f"/input/{ROKU_PLAYER}?t=a&u={_enc(url)}&songname={_enc(title)}&songformat={fmt}"
    fmt = "hls" if "mpegurl" in m or ".m3u8" in url.lower() else "mkv" if "matroska" in m else "dash" if "dash" in m else "mp4"
    return f"/input/{ROKU_PLAYER}?t=v&u={_enc(url)}&videoName={_enc(title)}&videoFormat={fmt}"


# ---------------------------------------------------------------- Philips (JointSpace)

PHILIPS_KEYS = {19: "CursorUp", 20: "CursorDown", 21: "CursorLeft", 22: "CursorRight", 23: "Confirm", 66: "Confirm",
                4: "Back", 3: "Home", 24: "VolumeUp", 25: "VolumeDown", 164: "Mute", 26: "Standby", 223: "Standby",
                85: "PlayPause", 126: "Play", 127: "Pause", 86: "Stop", 89: "Rewind", 90: "FastForward",
                87: "Next", 88: "Previous", 165: "Info", 166: "ChannelStepUp", 167: "ChannelStepDown",
                175: "Subtitle", 178: "Source", 82: "Options", 176: "Options", 84: "Find", 183: "RedColour",
                184: "GreenColour", 185: "YellowColour", 186: "BlueColour", **{k: "Digit" + v for k, v in _DIGITS.items()}}


PHILIPS_SYSTEM = ("system", "6/system", "1/system")   # where sets of each API answer "who are you"


def philips_system(text: str) -> dict | None:
    """{name, model, api} from GET /system; None when it isn't a JointSpace answer."""
    try:
        m = json.loads(text)
    except ValueError:
        return None
    if not isinstance(m, dict) or not ({"api_version", "menulanguage", "softwareversion"} & m.keys()
                                       or {"name", "model"} <= m.keys()):
        return None
    api = m.get("api_version") if isinstance(m.get("api_version"), dict) else {}
    major = api.get("Major", 1)
    major = major if isinstance(major, int) and 1 <= major <= 9 else 1
    return {"name": str(m.get("name") or "").strip() or "Philips TV",
            "model": ("Philips " + str(m.get("model") or "").strip()).strip(), "api": major}


def philips_macs(text: str) -> list[str]:
    try:
        devs = json.loads(text)
    except ValueError:
        return []
    wired, other = [], []
    for d in devs if isinstance(devs, list) else []:
        mac = str((d or {}).get("mac") or "") if isinstance(d, dict) else ""
        if len(re.sub(r"[^0-9a-fA-F]", "", mac)) == 12:
            how = f"{d.get('type') or ''} {d.get('id') or ''}".lower()      # "Wired"/"Ethernet", id "eth0"
            (wired if ("eth" in how or "wired" in how) and "wireless" not in how else other).append(mac.lower())
    return wired + other


def philips_power(text: str) -> bool | None:
    """GET /<api>/powerstate: True on, False standby or off, None unknown."""
    try:
        m = json.loads(text)
    except ValueError:
        return None
    st = str(m.get("powerstate") or "").strip().lower() if isinstance(m, dict) else ""
    return True if st == "on" else False if st in ("standby", "off", "standbykeep") else None


# ---------------------------------------------------------------- Panasonic Viera

VIERA_NRC = "urn:panasonic-com:service:p00NetworkControl:1"
UPNP_AVT = "urn:schemas-upnp-org:service:AVTransport:1"
_VIERA = {19: "UP", 20: "DOWN", 21: "LEFT", 22: "RIGHT", 23: "ENTER", 66: "ENTER", 4: "RETURN", 3: "HOME",
          24: "VOLUP", 25: "VOLDOWN", 164: "MUTE", 26: "POWER", 223: "POWER", 126: "PLAY", 85: "PLAY", 127: "PAUSE",
          86: "STOP", 89: "REW", 90: "FF", 87: "SKIP_NEXT", 88: "SKIP_PREV", 165: "INFO", 166: "CH_UP",
          167: "CH_DOWN", 172: "EPG", 175: "STTL", 178: "CHG_INPUT", 82: "MENU", 176: "MENU", 111: "CANCEL",
          183: "RED", 184: "GREEN", 185: "YELLOW", 186: "BLUE", **{k: "D" + v for k, v in _DIGITS.items()}}
VIERA_KEYS = {k: f"NRC_{v}-ONOFF" for k, v in _VIERA.items()}


def soap(service: str, action: str, **args) -> tuple[str, str]:
    """A UPnP SOAP call: (the SOAPACTION header's value, the body)."""
    inner = "".join(f"<{k}>{_esc(str(v))}</{k}>" for k, v in args.items())
    body = ('<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
            's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>'
            f'<u:{action} xmlns:u="{service}">{inner}</u:{action}></s:Body></s:Envelope>')
    return f'"{service}#{action}"', body


def av_set_uri(url: str, title: str, mime: str) -> tuple[str, str]:
    mime = mime or "video/mp4"
    cls = ("object.item.audioItem.musicTrack" if mime.startswith("audio/") else
           "object.item.imageItem.photo" if mime.startswith("image/") else "object.item.videoItem")
    didl = ('<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" '
            'xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="-1" restricted="1">'
            f'<dc:title>{_esc(title or "Flingport")}</dc:title><upnp:class>{cls}</upnp:class>'
            f'<res protocolInfo="http-get:*:{_esc(mime)}:*">{_esc(url)}</res></item></DIDL-Lite>')
    return soap(UPNP_AVT, "SetAVTransportURI", InstanceID=0, CurrentURI=url, CurrentURIMetaData=didl)


def viera_info(xml: str) -> dict | None:
    if "p00NetworkControl" not in (xml or "") and "panasonic" not in _tag(xml, "manufacturer").lower():
        return None
    return {"name": _tag(xml, "friendlyName") or "Panasonic Viera",
            "model": ("Panasonic " + (_tag(xml, "modelNumber") or _tag(xml, "modelName"))).strip()}


# ---------------------------------------------------------------- talking to a TV (blocking: off the UI thread)

class Refused(Exception):
    """The TV answered with an HTTP error: it is there, it said no. `code`: the HTTP status."""
    code = 0


def http(method: str, url: str, body: str | None = None, ctype: str | None = None, headers: dict | None = None,
         timeout: float = 4.0, limit: int = 512 * 1024) -> bytes:
    data = None if method == "GET" else (body or "").encode()
    req = urllib.request.Request(url, data=data, method=method, headers=dict(headers or {}))
    if ctype:
        req.add_header("Content-Type", ctype)
    try:
        with urllib.request.build_opener(urllib.request.ProxyHandler({}),
                                         urllib.request.HTTPSHandler(context=_insecure())).open(req, timeout=timeout) as r:
            return r.read(limit)
    except urllib.error.HTTPError as e:
        err = Refused(f"HTTP {e.code}")
        err.code = e.code
        raise err from None


def _insecure():
    """TLS for a TV on the home network: its certificate is self-signed, so it is not checked."""
    import ssl
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    return ctx


def _open(ip: str, port: int, timeout: float = 0.6) -> bool:
    try:
        with socket.create_connection((ip, port), timeout=timeout):
            return True
    except OSError:
        return False


def _ws_hello(ip: str, timeout: float = 2.5) -> bool:
    """Asks an address "who is there" in webOS's protocol (the TV shows nothing): True when it answers."""
    import base64
    import os
    import ssl
    for tls, port in ((True, 3001), (False, 3000)):
        try:
            raw = socket.create_connection((ip, port), timeout=timeout)
        except OSError:
            continue
        try:
            raw.settimeout(timeout)
            s = raw
            if tls:
                ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
                ctx.check_hostname = False
                ctx.verify_mode = ssl.CERT_NONE          # the TV's certificate is self-signed
                s = ctx.wrap_socket(raw)
            key = base64.b64encode(os.urandom(16)).decode()
            s.sendall((f"GET / HTTP/1.1\r\nHost: {ip}:{port}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                       f"Sec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n\r\n").encode())
            head = b""
            while b"\r\n\r\n" not in head and len(head) < 8192:
                chunk = s.recv(1024)
                if not chunk:
                    break
                head += chunk
            if b" 101" not in head.split(b"\r\n", 1)[0]:
                continue
            msg = json.dumps({"type": "hello", "id": "hello"}).encode()
            mask = os.urandom(4)
            s.sendall(bytes([0x81, 0x80 | len(msg)]) + mask + bytes(b ^ mask[i & 3] for i, b in enumerate(msg)))
            got = head.split(b"\r\n\r\n", 1)[1] + s.recv(4096)
            return b'"type"' in got
        except (OSError, ValueError):
            continue
        finally:
            try:
                raw.close()
            except OSError:
                pass
    return False


def identify(ip: str, hints: str = "", location: str = "") -> dict | None:
    """What kind of TV answers at this address: {ip, name, model, kind, …} or None. `hints`:
    what its SSDP answers said (lower case); `location`: its UPnP description, when one came."""
    atv = None

    def android_tv() -> bool:                           # Flingport's normal remote drives such a TV
        nonlocal atv
        if atv is None:
            atv = _open(ip, 6466)
        return atv

    try:
        if _open(ip, 8060) and not android_tv():
            i = roku_info(http("GET", f"http://{ip}:8060/query/device-info", timeout=2.5).decode("utf-8", "replace"))
            if i:
                return dict(i, ip=ip, kind="roku")
        if _open(ip, 55000):
            i = viera_info(http("GET", f"http://{ip}:55000/nrc/ddd.xml", timeout=2.5).decode("utf-8", "replace"))
            if i:
                return dict(i, ip=ip, kind="viera")
        if (_open(ip, 3001) or _open(ip, 3000)) and ("lge" in hints or "webos" in hints or _ws_hello(ip)):
            name, model = "LG webOS TV", "LG"
            if location.startswith("http://"):
                try:
                    u = urllib.parse.urlparse(location)
                    xml = http("GET", f"http://{ip}:{u.port or 80}{u.path or '/'}", timeout=2.5).decode("utf-8", "replace")
                    name = _tag(xml, "friendlyName") or name
                    model = ("LG " + (_tag(xml, "modelNumber") or _tag(xml, "modelName"))).strip()
                except Exception:
                    pass
            return {"ip": ip, "name": name, "model": model, "kind": "webos"}
        k = kodi_identify(ip)
        if k and not android_tv():
            return k
        if _open(ip, 1925) and not android_tv():
            for path in PHILIPS_SYSTEM:
                try:
                    i = philips_system(http("GET", f"http://{ip}:1925/{path}", timeout=2.5).decode("utf-8", "replace"))
                except Refused:
                    continue
                if i:
                    try:
                        macs = philips_macs(http("GET", f"http://{ip}:1925/{i['api']}/network/devices", timeout=2.5).decode("utf-8", "replace"))
                        if macs:
                            i["mac"] = macs[0]
                    except Exception:
                        pass
                    return dict(i, ip=ip, kind="philips")
        if not android_tv() and _not_cast(ip):
            return dlna_identify(ip, location)
    except Exception:
        pass
    return None


_SSDP_ST = (WEBOS_ST, ROKU_ST, VIERA_NRC, "urn:schemas-upnp-org:device:MediaRenderer:1")


def local_ipv4() -> list[str]:
    """This computer's own IPv4 addresses, without loopback and link-local ones."""
    out: list[str] = []
    try:
        for a in socket.gethostbyname_ex(socket.gethostname())[2]:
            if not a.startswith(("127.", "169.254.")) and a not in out:
                out.append(a)
    except OSError:
        pass
    return out


def ssdp_search(sts, timeout: float = 3.0, mx: int = 2) -> list[tuple[str, str]]:
    """An SSDP search for every type in `sts`: [(the answer's text, the address it came from)].
    The question leaves by the system's own choice of network and by every address this
    computer has: with a VPN or a virtual adapter (Hyper-V, VirtualBox, WSL) the system's
    choice can be a network the TV is not on, and then no TV was ever found."""
    import select
    socks = []
    for src in (None, *local_ipv4()):
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
        try:
            s.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 2)
            if src:
                s.bind((src, 0))
                s.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton(src))
            s.setblocking(False)
            sent = 0
            for st in sts:
                msg = (f'M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: "ssdp:discover"\r\n'
                       f"MX: {mx}\r\nST: {st}\r\n\r\n").encode()
                for _ in range(2):
                    try:
                        s.sendto(msg, ("239.255.255.250", 1900))
                        sent += 1
                    except OSError:
                        pass
            if not sent:
                raise OSError("no route for multicast")
            socks.append(s)
        except OSError:
            s.close()
    out: list[tuple[str, str]] = []
    try:
        end = time.monotonic() + timeout
        while socks and len(out) < 1024:
            left = end - time.monotonic()
            if left <= 0:
                break
            try:
                ready = select.select(socks, [], [], min(0.4, left))[0]
            except (OSError, ValueError):
                break
            for s in ready:
                try:
                    data, addr = s.recvfrom(65535)
                except OSError:                          # Windows: an ICMP "port unreachable"
                    continue
                out.append((data.decode(errors="replace"), addr[0]))
    finally:
        for s in socks:
            s.close()
    return out


def discover(timeout: float = 3.0, skip=()) -> list[dict]:
    """LG, Roku, Philips, Panasonic, Kodi and plain DLNA renderers on the network (SSDP, then each
    address says what it is)."""
    seen: dict[str, list[str]] = {}
    for text, ip in ssdp_search(_SSDP_ST, timeout):
        if ip not in seen and len(seen) >= 64:
            continue
        loc = re.search(r"(?im)^location:\s*(\S+)", text)
        had = seen.setdefault(ip, ["", ""])
        if len(had[0]) < 65536:
            had[0] += text.lower()
        if loc and ("lge" in text.lower() or not had[1]):
            had[1] = loc.group(1)
    ips = [ip for ip in sorted(seen) if ip not in skip]
    if not ips:
        return []
    with ThreadPoolExecutor(max_workers=min(8, len(ips))) as ex:
        found = ex.map(lambda ip: identify(ip, seen[ip][0], seen[ip][1]), ips)
    return [d for d in found if d]


def wake(mac: str, ip: str | None = None) -> bool:
    hexs = re.sub(r"[^0-9a-fA-F]", "", mac or "")
    if len(hexs) != 12:
        return False
    packet = b"\xff" * 6 + bytes.fromhex(hexs) * 16
    targets = {"255.255.255.255"}
    if ip and ip.count(".") == 3:
        targets.add(".".join(ip.split(".")[:3] + ["255"]))
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        for _ in range(3):
            for t in targets:
                for port in (9, 7):
                    try:
                        s.sendto(packet, (t, port))
                    except OSError:
                        pass
    finally:
        s.close()
    return True


# ---------------------------------------------------------------- volume (blocking: off the UI thread)
#
# The TV's own volume for the "TV behind an Android TV box" feature: read the level (0–100) and
# mute, set a level, volume keys — over the TV's network protocol. Every call blocks for at
# most a few seconds, never raises and never makes the TV ask anything on its screen.

URI_GET_VOLUME = "ssap://audio/getVolume"
URI_SET_VOLUME = "ssap://audio/setVolume"
URI_VOLUME_UP = "ssap://audio/volumeUp"
URI_VOLUME_DOWN = "ssap://audio/volumeDown"
URI_SET_MUTE = "ssap://audio/setMute"
UPNP_RC = "urn:schemas-upnp-org:service:RenderingControl:1"
UPNP_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"
VOLUME_UP, VOLUME_DOWN, VOLUME_MUTE = 24, 25, 164
_SSDP_PORT = 1900
_T = 2.5                                                 # one request's timeout, seconds

# HDMI-CEC vendor ids (IEEE OUIs the TV reports in <Device Vendor ID>) → the kind that drives its
# volume. Source: libCEC include/cectypes.h, enum cec_vendor_id (Pulse-Eight), and Android's
# HdmiControlService dumpsys. Brands with no network volume of their own get "upnp": most of
# their sets are DLNA MediaRenderers. Hisense and TCL report no id of their own that is
# documented anywhere reliable, so they stay unknown (None).
CEC_VENDORS = {
    0x0000F0: "samsung",
    0x00E091: "webos",       # LG
    0x00903E: "philips",
    0x008045: "viera",       # Panasonic
    0x080046: "upnp",        # Sony (Bravia: RenderingControl on port 52323)
    0x08001F: "upnp",        # Sharp
    0x534850: "upnp",        # Sharp ("SHP")
    0x000039: "upnp",        # Toshiba
    0x000CE7: "upnp",        # Toshiba
    0x00D0D5: "upnp",        # Grundig
    0x000982: "upnp",        # Loewe
    0x6B746D: "upnp",        # Vizio
}


def vendor_kind(cec_vendor_id: int) -> str | None:
    try:
        return CEC_VENDORS.get(int(cec_vendor_id))
    except (TypeError, ValueError):
        return None


def _to100(raw: float, lo: float, hi: float) -> int:
    if hi <= lo:
        return 0
    return max(0, min(100, round((raw - lo) * 100 / (hi - lo))))


def _from100(level: int, lo: int, hi: int) -> int:
    level = max(0, min(100, int(level)))
    return lo + round(level * (hi - lo) / 100) if hi > lo else lo


def _int(v) -> int | None:
    if isinstance(v, bool):
        return None
    try:
        return int(float(v))
    except (TypeError, ValueError):
        return None


def _truth(v) -> bool:
    return v is True or str(v).strip().lower() in ("1", "true", "on", "yes")


class VolumeBackend:
    """One TV system's volume. All methods block (call them on a worker thread), return within
    a few seconds and never raise. `tv`: {"ip", …} as Flingport keeps it; `conf`: Flingport's settings
    (state.conf["samsung"], the section make_remotes gets; state.conf itself works too)."""
    kind = ""
    can_read = False                                     # the level is known
    can_set = False                                      # an absolute level can be set

    def read(self, tv: dict, conf: dict) -> tuple[int, bool] | None:
        """(level 0..100, muted), or None."""
        return None

    def set(self, tv: dict, conf: dict, level: int) -> bool:
        """level 0..100; True when the TV took it."""
        return False

    def key(self, tv: dict, conf: dict, code: int) -> bool:
        """Android keycodes 24 volume up, 25 down, 164 mute; True when the TV took it."""
        return False


# ------------------------------------------- LG webOS: a small blocking WebSocket client (RFC 6455)

class _Ws:
    def __init__(self, sock, rest: bytes):
        self.s, self.buf = sock, rest

    @classmethod
    def open(cls, host: str, port: int, tls: bool, deadline: float, path: str = "/") -> "_Ws":
        import base64
        import os
        raw = socket.create_connection((host, port), timeout=max(0.05, min(1.5, deadline - time.monotonic())))
        try:
            raw.settimeout(max(0.05, deadline - time.monotonic()))
            s = _insecure().wrap_socket(raw) if tls else raw
            key = base64.b64encode(os.urandom(16)).decode()
            s.sendall((f"GET {path} HTTP/1.1\r\nHost: {host}:{port}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                       f"Sec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n\r\n").encode())
            head = b""
            while b"\r\n\r\n" not in head:
                if len(head) > 16384:
                    raise ValueError("no WebSocket")
                chunk = s.recv(4096)
                if not chunk:
                    raise ValueError("closed")
                head += chunk
            head, rest = head.split(b"\r\n\r\n", 1)
            if b" 101" not in head.split(b"\r\n", 1)[0]:
                raise ValueError("no WebSocket")
            return cls(s, rest)
        except BaseException:
            raw.close()
            raise

    def close(self):
        try:
            self.s.close()
        except OSError:
            pass

    def _send(self, op: int, data: bytes):
        import os
        n = len(data)
        head = bytes([0x80 | op]) + (bytes([0x80 | n]) if n < 126 else bytes([0x80 | 126]) + n.to_bytes(2, "big")
                                     if n < 65536 else bytes([0x80 | 127]) + n.to_bytes(8, "big"))
        mask = os.urandom(4)
        self.s.sendall(head + mask + bytes(b ^ mask[i & 3] for i, b in enumerate(data)))

    def send(self, text: str):
        self._send(0x1, text.encode())

    def _read(self, n: int, deadline: float) -> bytes:
        while len(self.buf) < n:
            left = deadline - time.monotonic()
            if left <= 0:
                raise socket.timeout("timed out")
            self.s.settimeout(left)
            chunk = self.s.recv(65536)
            if not chunk:
                raise ConnectionError("closed")
            self.buf += chunk
        out, self.buf = self.buf[:n], self.buf[n:]
        return out

    def recv(self, deadline: float) -> str | None:
        """The next text message; None when the other end closed."""
        parts = b""
        while True:
            b0, b1 = self._read(2, deadline)
            n = b1 & 0x7F
            if n == 126:
                n = int.from_bytes(self._read(2, deadline), "big")
            elif n == 127:
                n = int.from_bytes(self._read(8, deadline), "big")
            if n > 1024 * 1024:
                raise ValueError("frame too big")
            mask = self._read(4, deadline) if b1 & 0x80 else b""
            data = self._read(n, deadline)
            if mask:
                data = bytes(b ^ mask[i & 3] for i, b in enumerate(data))
            op = b0 & 0x0F
            if op == 0x8:
                return None
            if op == 0x9:
                self._send(0xA, data)
                continue
            if op in (0x1, 0x0):
                parts += data
                if b0 & 0x80:
                    return parts.decode("utf-8", "replace")
            # 0x2 binary, 0xA pong: not ours


def _webos_key(tv: dict, conf: dict) -> str | None:
    # conf is state.conf["samsung"] (as make_remotes gets it); state.conf itself is accepted too
    for c in (conf or {}, ((conf or {}).get("samsung") or {})):
        keys = c.get("webos_keys") if isinstance(c, dict) else None
        if isinstance(keys, dict):
            # the address first: the MAC is the TV's own word about itself, and a TV naming
            # another TV's MAC must not be sent that TV's key
            k = keys.get(tv.get("ip")) or keys.get(tv.get("mac") or "")
            if k:
                return str(k)
    return None


_lock = threading.Lock()
_webos_port: dict[str, tuple[bool, int]] = {}            # ip → the socket that answered last


def _webos(tv: dict, conf: dict, work, timeout: float = 3.0):
    """Opens a socket to the TV, registers with the stored key, runs work(request) and closes.
    request(uri, payload) → the answer's payload, or None. Without a stored key nothing is sent:
    registering without one would make the TV ask on its screen."""
    ip, key = (tv or {}).get("ip"), _webos_key(tv or {}, conf)
    if not ip or not key:
        return None
    deadline = time.monotonic() + timeout
    with _lock:
        first = _webos_port.get(ip)
    order = [(True, 3001), (False, 3000)]
    if first in order:
        order.remove(first)
        order.insert(0, first)
    for tls, port in order:
        if time.monotonic() >= deadline:
            break
        try:
            ws = _Ws.open(ip, port, tls, deadline)
        except (OSError, ValueError):
            continue
        try:
            ws.send(webos_register(key))
            reg_by = deadline
            while True:
                m = json.loads(ws.recv(reg_by) or "null")
                if not isinstance(m, dict):
                    return None
                p = m.get("payload") if isinstance(m.get("payload"), dict) else {}
                if m.get("id") != "reg":
                    continue
                if m.get("type") == "registered":
                    break
                if m.get("type") == "error":
                    return None
                if p.get("pairingType"):
                    # The TV may be about to ask: a known key is "registered" at once, so wait a
                    # moment only, then close — closing takes the question off the screen.
                    reg_by = min(deadline, time.monotonic() + 0.5)
            with _lock:
                _webos_port[ip] = (tls, port)
            seq = [0]

            def request(uri: str, payload: dict | None = None) -> dict | None:
                seq[0] += 1
                id_ = f"vol{seq[0]}"
                ws.send(webos_request(id_, uri, payload))
                while True:
                    a = json.loads(ws.recv(deadline) or "null")
                    if not isinstance(a, dict):
                        return None
                    if a.get("id") == id_:
                        p = a.get("payload") if isinstance(a.get("payload"), dict) else {}
                        return p if a.get("type") == "response" and p.get("returnValue") is not False else None
            return work(request)
        except (OSError, ValueError):
            return None
        finally:
            ws.close()
    return None


def webos_volume(payload: dict | None) -> tuple[int, bool] | None:
    """(volume, muted) from getVolume's answer: older sets {volume, muted}, newer
    {volumeStatus: {volume, muteStatus}}. None when the TV does not know (sound on an external
    speaker answers volume -1)."""
    if not isinstance(payload, dict):
        return None
    vs = payload.get("volumeStatus") if isinstance(payload.get("volumeStatus"), dict) else payload
    vol = _int(vs.get("volume", payload.get("volume")))
    if vol is None or vol < 0:
        return None
    muted = next((vs[k] for k in ("muteStatus", "muted", "mute") if k in vs),
                 next((payload[k] for k in ("muteStatus", "muted", "mute") if k in payload), False))
    return max(0, min(100, vol)), _truth(muted)


class _WebOsVolume(VolumeBackend):
    kind, can_read, can_set = "webos", True, True        # webOS's own scale is 0–100

    def read(self, tv, conf):
        try:
            return _webos(tv, conf, lambda req: webos_volume(req(URI_GET_VOLUME)))
        except Exception:
            return None

    def set(self, tv, conf, level):
        try:
            v = max(0, min(100, int(level)))
            return bool(_webos(tv, conf, lambda req: req(URI_SET_VOLUME, {"volume": v}) is not None))
        except Exception:
            return False

    def key(self, tv, conf, code):
        try:
            code = int(code)

            def work(req):
                if code == VOLUME_UP:
                    return req(URI_VOLUME_UP) is not None
                if code == VOLUME_DOWN:
                    return req(URI_VOLUME_DOWN) is not None
                if code == VOLUME_MUTE:
                    now = webos_volume(req(URI_GET_VOLUME))
                    return now is not None and req(URI_SET_MUTE, {"mute": not now[1]}) is not None
                return False
            return code in (VOLUME_UP, VOLUME_DOWN, VOLUME_MUTE) and bool(_webos(tv, conf, work))
        except Exception:
            return False


# ------------------------------------------- Philips JointSpace: /<api>/audio/volume

_philips_base: dict[str, str] = {}                       # ip → the base that answered


def philips_volume(text: str) -> tuple[int, int, int, bool] | None:
    """(current, min, max, muted) from GET /<api>/audio/volume."""
    try:
        m = json.loads(text)
    except ValueError:
        return None
    if not isinstance(m, dict):
        return None
    cur, lo, hi = _int(m.get("current")), _int(m.get("min", 0)), _int(m.get("max", 100))
    if cur is None or lo is None or hi is None or hi <= lo:
        return None
    return cur, lo, hi, _truth(m.get("muted"))


def _philips_get(tv: dict) -> tuple[str, tuple[int, int, int, bool]] | None:
    """(base, volume). Tries the base that answered last, the TV's API, 6 and 1 over HTTP on
    1925, then API 6 over HTTPS on 1926 (Android-TV Philips). Those sets want digest auth with
    a pairing Flingport does not do: their 401 means "not without pairing", so None."""
    ip = tv.get("ip")
    if not ip:
        return None
    bases = [f"http://{ip}:1925/{a}/" for a in dict.fromkeys(x for x in (tv.get("api"), 6, 1) if isinstance(x, int))]
    bases.append(f"https://{ip}:1926/6/")
    with _lock:
        last = _philips_base.get(ip)
    if last in bases:
        bases.remove(last)
        bases.insert(0, last)
    deadline = time.monotonic() + 3.0
    for base in bases:
        left = deadline - time.monotonic()
        if left <= 0.05:
            break
        try:
            v = philips_volume(http("GET", base + "audio/volume", timeout=min(_T, left)).decode("utf-8", "replace"))
        except Refused as e:
            if e.code in (401, 403):
                return None                              # Android-TV Philips: needs pairing
            continue
        except Exception:
            if base.startswith("http://") and not _open(ip, 1925, 0.3):
                bases = [b for b in bases if not b.startswith("http://")]   # nothing on 1925 at all
            continue
        if v:
            with _lock:
                _philips_base[ip] = base
            return base, v
    return None


class _PhilipsVolume(VolumeBackend):
    kind, can_read, can_set = "philips", True, True

    def read(self, tv, conf):
        try:
            got = _philips_get(tv)
            if not got:
                return None
            cur, lo, hi, muted = got[1]
            return _to100(cur, lo, hi), muted
        except Exception:
            return None

    def set(self, tv, conf, level):
        try:
            got = _philips_get(tv)
            if not got:
                return False
            base, (_cur, lo, hi, muted) = got
            raw = _from100(level, lo, hi)
            http("POST", base + "audio/volume", json.dumps({"muted": muted, "current": raw}), "application/json", timeout=_T)
            return True
        except Exception:
            return False

    def key(self, tv, conf, code):
        try:
            k = {VOLUME_UP: "VolumeUp", VOLUME_DOWN: "VolumeDown", VOLUME_MUTE: "Mute"}.get(int(code))
            got = _philips_get(tv) if k else None
            if not got:
                return False
            http("POST", got[0] + "input/key", json.dumps({"key": k}), "application/json", timeout=_T)
            return True
        except Exception:
            return False


# ------------------------------------------- UPnP RenderingControl (generic DLNA TVs, Panasonic)

_rc_cache: dict[str, tuple[float, dict | None]] = {}      # ip → (when, renderer or None)
_RC_MISS_TTL = 60.0                                      # s before an address without one is asked again
# Where well-known TVs keep their MediaRenderer description: Samsung, Sony Bravia, Panasonic.
_KNOWN_DESCRIPTIONS = ((9197, "/dmr"), (52323, "/dmr.xml"), (55000, "/dmr/ddd.xml"))


def upnp_parse_description(xml: str, url: str) -> dict | None:
    """{"control", "scpd", "service"} of the RenderingControl in a device description."""
    base = _tag(xml, "URLBase") or url
    for block in re.findall(r"<service>(.*?)</service>", xml or "", re.S):
        st = _tag(block, "serviceType")
        if re.fullmatch(r"urn:schemas-upnp-org:service:RenderingControl:\d+", st) and _tag(block, "controlURL"):
            scpd = _tag(block, "SCPDURL")
            return {"control": urllib.parse.urljoin(base, _tag(block, "controlURL")),
                    "scpd": urllib.parse.urljoin(base, scpd) if scpd else "", "service": st}
    return None


def upnp_volume_range(scpd: str) -> tuple[int, int] | None:
    """(min, max) of the Volume state variable in a RenderingControl service description."""
    for block in re.findall(r"<stateVariable\b[^>]*>(.*?)</stateVariable>", scpd or "", re.S):
        if _tag(block, "name") == "Volume":
            lo, hi = _int(_tag(block, "minimum") or 0), _int(_tag(block, "maximum"))
            if hi is not None and lo is not None and hi > lo:
                return lo, hi
    return None


def _renderer_at(ip: str, url: str, deadline: float) -> dict | None:
    u = urllib.parse.urlparse(url)
    if u.scheme != "http" or u.hostname != ip:           # only this TV's own address is asked
        return None
    try:
        xml = http("GET", url, timeout=max(0.1, min(_T, deadline - time.monotonic()))).decode("utf-8", "replace")
    except Exception:
        return None
    rc = upnp_parse_description(xml, url)
    if not rc:
        return None
    out = {"control": rc["control"], "max": 100, "min": 0, "service": rc["service"]}
    if rc["scpd"] and deadline - time.monotonic() > 0.1:
        try:
            r = upnp_volume_range(http("GET", rc["scpd"], timeout=min(_T, deadline - time.monotonic())).decode("utf-8", "replace"))
            if r:
                out["min"], out["max"] = r
        except Exception:
            pass
    return out


def _ssdp_locations(ip: str, deadline: float) -> list[str]:
    """Description URLs this address gives, the MediaRenderer's first. Asked directly (many TVs
    answer only "ssdp:all" sent to them, not a search by type) and by multicast."""
    found: dict[str, bool] = {}                          # location → it said MediaRenderer / RenderingControl
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    try:
        s.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 2)
        s.settimeout(0.1)
        for st, targets in ((UPNP_RENDERER, ((ip, _SSDP_PORT), ("239.255.255.250", 1900))),
                            (UPNP_RC, ((ip, _SSDP_PORT),)), ("ssdp:all", ((ip, _SSDP_PORT),))):
            msg = (f'M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: "ssdp:discover"\r\nMX: 1\r\n'
                   f"ST: {st}\r\n\r\n").encode()
            for target in targets:
                try:
                    s.sendto(msg, target)
                except OSError:
                    pass
        quiet_by = deadline
        while time.monotonic() < min(deadline, quiet_by):
            try:
                data, addr = s.recvfrom(65535)
            except socket.timeout:
                continue
            except (OSError, ConnectionError):           # Windows: an ICMP "port unreachable"
                continue
            if addr[0] != ip:
                continue
            text = data.decode(errors="replace")
            loc = re.search(r"(?im)^location:\s*(\S+)", text)
            if not loc:
                continue
            renderer = bool(re.search(r"(?im)^(?:st|nt):.*(?:MediaRenderer|RenderingControl)", text))
            found[loc[1]] = found.get(loc[1], False) or renderer
            if renderer:
                break
            quiet_by = min(quiet_by, time.monotonic() + 0.3)    # the rest of its answers come together
    except OSError:
        pass
    finally:
        s.close()
    return sorted(found, key=lambda u: not found[u])[:6]


def upnp_renderer(ip: str, timeout: float = 2.5, location: str | None = None) -> dict | None:
    """The TV's UPnP RenderingControl: {"control": its absolute controlURL, "max": the volume's
    maximum when the TV states it, else 100} (plus "min" and "service"), or None. Looks at
    `location` (a description URL already known), the usual places of known makers, then asks
    by SSDP. Kept per address (a miss for a minute)."""
    try:
        with _lock:
            hit = _rc_cache.get(ip)
        if hit and (hit[1] is not None or time.monotonic() - hit[0] < _RC_MISS_TTL):
            return dict(hit[1]) if hit[1] else None
        deadline = time.monotonic() + timeout
        found = None
        urls = [location] if location else []
        urls += [f"http://{ip}:{port}{path}" for port, path in _KNOWN_DESCRIPTIONS]
        for url in urls:
            if time.monotonic() >= deadline:
                break
            port = urllib.parse.urlparse(url).port or 80
            if url == location or _open(ip, port, min(0.3, max(0.05, deadline - time.monotonic()))):
                found = _renderer_at(ip, url, deadline)
                if found:
                    break
        if not found and time.monotonic() < deadline:
            hard = deadline + 0.5                        # the descriptions an answer names still get a moment
            for url in _ssdp_locations(ip, min(deadline, time.monotonic() + 1.5)):
                if time.monotonic() >= hard - 0.1:
                    break
                found = _renderer_at(ip, url, hard)
                if found:
                    break
        with _lock:
            _rc_cache[ip] = (time.monotonic(), found)
        return dict(found) if found else None
    except Exception:
        return None


def _forget_renderer(ip: str):
    with _lock:
        _rc_cache.pop(ip, None)


def _rc_call(rc: dict, action: str, timeout: float = _T, **args) -> str:
    service = rc.get("service") or UPNP_RC
    head, body = soap(service, action, InstanceID=0, Channel="Master", **args)
    return http("POST", rc["control"], body, 'text/xml; charset="utf-8"', {"SOAPACTION": head},
                timeout=timeout).decode("utf-8", "replace")


def _soap_value(xml: str, name: str) -> str | None:
    m = re.search(rf"<(?:[\w.-]+:)?{re.escape(name)}(?:\s[^>]*)?>([^<]*)<", xml or "")
    return m[1].strip() if m else None


def upnp_read(rc: dict) -> tuple[int, bool] | None:
    """(the TV's own volume, muted) over RenderingControl — not scaled. Raises when the TV
    does not answer."""
    vol = _int(_soap_value(_rc_call(rc, "GetVolume"), "CurrentVolume"))
    if vol is None:
        return None
    try:
        muted = _truth(_soap_value(_rc_call(rc, "GetMute"), "CurrentMute"))
    except Refused:                                      # GetMute is optional in the standard
        muted = False
    return vol, muted


class _UpnpVolume(VolumeBackend):
    """Generic DLNA TV (Sony Bravia, Samsung, most others): RenderingControl GetVolume /
    SetVolume / GetMute / SetMute; the keys are one step via read + set."""
    kind, can_read, can_set = "upnp", True, True

    def _rc(self, tv: dict) -> dict | None:
        rc = tv.get("rc")
        if isinstance(rc, dict) and rc.get("control"):
            return rc
        return upnp_renderer(tv["ip"], location=tv.get("location")) if tv.get("ip") else None

    def _range(self, rc: dict) -> tuple[int, int]:
        lo, hi = _int(rc.get("min", 0)) or 0, _int(rc.get("max", 100)) or 100
        return (lo, hi) if hi > lo else (0, 100)

    def _lost(self, tv: dict, e: Exception):
        if not isinstance(e, Refused) and not isinstance(tv.get("rc"), dict) and tv.get("ip"):
            _forget_renderer(tv["ip"])                   # look for it again next time

    def read(self, tv, conf):
        try:
            rc = self._rc(tv)
            if not rc:
                return None
            got = upnp_read(rc)
            return (_to100(got[0], *self._range(rc)), got[1]) if got else None
        except Exception as e:
            self._lost(tv, e)
            return None

    def _set_raw(self, rc: dict, raw: int) -> bool:
        _rc_call(rc, "SetVolume", DesiredVolume=raw)
        try:
            got = upnp_read(rc)                          # some sets answer OK and keep their level
        except Exception:
            return True
        return got is None or abs(got[0] - raw) <= 1

    def set(self, tv, conf, level):
        try:
            rc = self._rc(tv)
            return bool(rc) and self._set_raw(rc, _from100(level, *self._range(rc)))
        except Exception as e:
            self._lost(tv, e)
            return False

    def key(self, tv, conf, code):
        try:
            code = int(code)
            rc = self._rc(tv) if code in (VOLUME_UP, VOLUME_DOWN, VOLUME_MUTE) else None
            if not rc:
                return False
            got = upnp_read(rc)
            if not got:
                return False
            if code == VOLUME_MUTE:
                _rc_call(rc, "SetMute", DesiredMute=0 if got[1] else 1)
                return True
            lo, hi = self._range(rc)
            raw = max(lo, min(hi, got[0] + (1 if code == VOLUME_UP else -1)))
            return raw == got[0] or self._set_raw(rc, raw)
        except Exception as e:
            self._lost(tv, e)
            return False


class _VieraVolume(_UpnpVolume):
    """Panasonic Viera: RenderingControl at http://TV:55000/dmr/control_0 (checked against the
    TV's description at /dmr/ddd.xml when it has one). The keys go as the TV's own remote keys
    first (the TV shows its volume bar); sets that want a code for those get read + set."""
    kind = "viera"

    def _rc(self, tv):
        rc = tv.get("rc")
        if isinstance(rc, dict) and rc.get("control"):
            return rc
        ip = tv.get("ip")
        if not ip:
            return None
        with _lock:
            hit = _rc_cache.get(ip)
        if hit and hit[1]:
            return dict(hit[1])
        if not _open(ip, 55000, 0.5):
            return None                                  # not there: no wider search for a Panasonic
        found = _renderer_at(ip, f"http://{ip}:55000/dmr/ddd.xml", time.monotonic() + 1.5)
        if found:
            with _lock:
                _rc_cache[ip] = (time.monotonic(), found)
        return found or {"control": f"http://{ip}:55000/dmr/control_0", "max": 100, "min": 0, "service": UPNP_RC}

    def key(self, tv, conf, code):
        try:
            k = VIERA_KEYS.get(int(code)) if int(code) in (VOLUME_UP, VOLUME_DOWN, VOLUME_MUTE) else None
            if not k or not tv.get("ip"):
                return False
            head, body = soap(VIERA_NRC, "X_SendKey", X_KeyEvent=k)
            http("POST", f"http://{tv['ip']}:55000/nrc/control_0", body, 'text/xml; charset="utf-8"',
                 {"SOAPACTION": head}, timeout=_T)
            return True
        except Refused:
            return super().key(tv, conf, code)
        except Exception:
            return False


class _RokuVolume(VolumeBackend):
    """Roku: ECP has no volume level, only the keys — and only a Roku TV acts on them (a box
    answers and does nothing)."""
    kind = "roku"

    def key(self, tv, conf, code):
        try:
            k = {VOLUME_UP: "VolumeUp", VOLUME_DOWN: "VolumeDown", VOLUME_MUTE: "VolumeMute"}.get(int(code))
            if not k or not tv.get("ip"):
                return False
            http("POST", f"http://{tv['ip']}:8060/keypress/{k}", "", timeout=_T)
            return True
        except Exception:
            return False


_BACKENDS = {b.kind: b for b in (_WebOsVolume(), _PhilipsVolume(), _VieraVolume(), _RokuVolume(), _UpnpVolume())}


def volume_backend(kind: str) -> VolumeBackend | None:
    """"webos" | "philips" | "viera" | "roku" | "upnp" → its volume; None for anything else."""
    return _BACKENDS.get(kind)


# ---------------------------------------------------------------- Kodi and plain DLNA renderers
#
#   kodi   Kodi (LibreELEC, OSMC, a PC): JSON-RPC over HTTP, port 8080 by default; the web
#          server's login and password, when it asks for them, are kept in conf["kodi_auth"].
#   dlna   any other UPnP MediaRenderer (Hisense, TCL, Sharp, Sonos, a receiver): files and links
#          over AVTransport, volume over RenderingControl, play / pause / stop. Taken only when
#          nothing else answers at the address.

KINDS.update({"kodi": "Kodi", "dlna": "DLNA"})
PORTS.update({"kodi": (8080,), "dlna": (9197, 52323, 49152, 49153, 1400, 7676, 8200)})
LABEL.update({"kodi": "Kodi · JSON-RPC", "dlna": "DLNA · MediaRenderer"})
PHRASES = [
    ("Логин", "Login"), ("Пароль", "Password"),
    ("Kodi просит пароль веб-сервера", "Kodi asks for its web server password"),
    ("Этот ТВ не меняет громкость по сети", "This TV doesn't change its volume over the network"),
]

KODI_PORTS = (8080,)
KODI_YOUTUBE = "plugin://plugin.video.youtube/play/?video_id="
_KODI_ACTIONS = {67: "backspace", 86: "stop", 89: "rewind", 90: "fastforward", 87: "skipnext", 88: "skipprevious",
                 166: "channelup", 167: "channeldown", 175: "showsubtitles", **{k: "number" + v for k, v in _DIGITS.items()}}
KODI_KEYS = {19: ("Input.Up", {}), 20: ("Input.Down", {}), 21: ("Input.Left", {}), 22: ("Input.Right", {}),
             23: ("Input.Select", {}), 66: ("Input.Select", {}), 4: ("Input.Back", {}), 111: ("Input.Back", {}),
             3: ("Input.Home", {}), 82: ("Input.ContextMenu", {}), 176: ("Input.ContextMenu", {}),
             165: ("Input.Info", {}), 24: ("Application.SetVolume", {"volume": "increment"}),
             25: ("Application.SetVolume", {"volume": "decrement"}), 164: ("Application.SetMute", {"mute": "toggle"}),
             **{k: ("Input.ExecuteAction", {"action": a}) for k, a in _KODI_ACTIONS.items()}}
KODI_PLAY = {85: "toggle", 126: True, 127: False}


class KodiError(Exception):
    """Kodi answered with a JSON-RPC error."""


def kodi_request(method: str, params: dict | None = None) -> str:
    return json.dumps({"jsonrpc": "2.0", "id": 1, "method": method, "params": params or {}})


def kodi_headers(auth) -> dict:
    if not auth or not any(auth):
        return {}
    import base64
    return {"Authorization": "Basic " + base64.b64encode(f"{auth[0]}:{auth[1]}".encode()).decode()}


def kodi_result(text: str):
    try:
        m = json.loads(text)
    except ValueError:
        raise KodiError("not JSON-RPC") from None
    if not isinstance(m, dict) or ("result" not in m and m.get("error") is None):
        raise KodiError("not JSON-RPC")
    if m.get("error") is not None:
        e = m["error"]
        raise KodiError(str(e.get("message") if isinstance(e, dict) else e))
    return m["result"]


def kodi_call(ip: str, port: int, method: str, params: dict | None = None, auth=None, timeout: float = _T):
    """One JSON-RPC call: its result. Raises Refused (HTTP 401: login), KodiError, OSError."""
    raw = http("POST", f"http://{ip}:{int(port)}/jsonrpc", kodi_request(method, params), "application/json",
               kodi_headers(auth), timeout=timeout)
    return kodi_result(raw.decode("utf-8", "replace"))


def kodi_probe(ip: str, port: int, auth=None, timeout: float = 2.0) -> str | None:
    """JSONRPC.Ping: "pong", "auth" (Kodi wants a login) or None (not Kodi)."""
    req = urllib.request.Request(f"http://{ip}:{int(port)}/jsonrpc", data=kodi_request("JSONRPC.Ping").encode(),
                                 method="POST", headers={"Content-Type": "application/json", **kodi_headers(auth)})
    try:
        with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(req, timeout=timeout) as r:
            return "pong" if kodi_result(r.read(65536).decode("utf-8", "replace")) == "pong" else None
    except urllib.error.HTTPError as e:
        realm = str(e.headers.get("WWW-Authenticate") or "").lower()
        e.close()
        return "auth" if e.code == 401 and ("kodi" in realm or "xbmc" in realm) else None
    except Exception:
        return None


def kodi_names(ip: str, port: int, auth=None) -> dict:
    """{name, model} as Kodi says them."""
    out = {}
    try:
        p = kodi_call(ip, port, "Application.GetProperties", {"properties": ["name", "version"]}, auth)
        v = p.get("version") or {}
        out["model"] = f"{p.get('name') or 'Kodi'} {v.get('major', '')}.{v.get('minor', '')}".strip(" .")
    except Exception:
        pass
    try:
        n = kodi_call(ip, port, "XBMC.GetInfoLabels", {"labels": ["System.FriendlyName"]}, auth)
        if str(n.get("System.FriendlyName") or "").strip():
            out["name"] = str(n["System.FriendlyName"]).strip()
    except Exception:
        pass
    return out


def kodi_open(link: str) -> tuple[str, dict] | None:
    """A link → (method, params): YouTube through Kodi's YouTube add-on, a stream or a file in
    Kodi's player, an add-on id; None for anything else."""
    link = (link or "").strip()
    s = link.lower()
    yt = _YT.search(link) if ("youtube" in s or "youtu.be" in s) else None
    if yt:
        return "Player.Open", {"item": {"file": KODI_YOUTUBE + yt[1]}}
    if re.fullmatch(r"(?:https?|plugin|smb|nfs|rtsp|rtmp)://\S+", link, re.I):
        return "Player.Open", {"item": {"file": link}}
    if re.fullmatch(r"(?:plugin|script|service)\.[\w.\-]{1,120}", link):
        return "Addons.ExecuteAddon", {"addonid": link}
    return None


def _kodi_auth(conf: dict, ip: str):
    for c in (conf or {}, (conf or {}).get("samsung") or {}):
        a = (c.get("kodi_auth") or {}).get(ip) if isinstance(c, dict) else None
        if isinstance(a, (list, tuple)) and len(a) == 2:
            return str(a[0]), str(a[1])
    return None


def _not_cast(ip: str) -> bool:
    """No Android TV remote and no Cast at the address: Flingport's usual ways don't drive it."""
    return not any(_open(ip, p, 0.4) for p in (6466, 8009))


def kodi_identify(ip: str, auth=None, ports=None) -> dict | None:
    for port in ports or KODI_PORTS:
        if not _open(ip, port):
            continue
        got = kodi_probe(ip, port, auth)
        if got:
            d = {"ip": ip, "name": "Kodi", "model": "Kodi", "kind": "kodi", "port": port}
            if got == "pong":
                d.update(kodi_names(ip, port, auth))
            return d
    return None


def upnp_av_description(xml: str, url: str) -> dict | None:
    """{name, model, maker, avt, avt_service, rc, web} of a MediaRenderer description that has an
    AVTransport; None otherwise."""
    base = _tag(xml, "URLBase") or url
    avt = None
    for block in re.findall(r"<service>(.*?)</service>", xml or "", re.S):
        st = _tag(block, "serviceType")
        if re.fullmatch(r"urn:schemas-upnp-org:service:AVTransport:\d+", st) and _tag(block, "controlURL"):
            avt = (urllib.parse.urljoin(base, _tag(block, "controlURL")), st)
            break
    if not avt:
        return None
    rc = upnp_parse_description(xml, url)
    maker, model = _tag(xml, "manufacturer"), _tag(xml, "modelName") or _tag(xml, "modelNumber")
    return {"name": _tag(xml, "friendlyName") or "DLNA", "model": " ".join(x for x in (maker, model) if x) or "DLNA",
            "maker": maker, "avt": avt[0], "avt_service": avt[1], "web": _tag(xml, "presentationURL"),
            "rc": {"control": rc["control"], "service": rc["service"], "min": 0, "max": 100} if rc else None}


def _dlna_at(ip: str, url: str, deadline: float) -> dict | None:
    u = urllib.parse.urlparse(url or "")
    if u.scheme != "http" or u.hostname != ip:           # only this address's own description
        return None
    try:
        xml = http("GET", url, timeout=max(0.1, min(_T, deadline - time.monotonic()))).decode("utf-8", "replace")
    except Exception:
        return None
    i = upnp_av_description(xml, url)
    if not i or urllib.parse.urlparse(i["avt"]).hostname != ip:
        return None
    if i["rc"] and i["rc"]["control"] and urllib.parse.urlparse(i["rc"]["control"]).hostname != ip:
        i["rc"] = None
    return dict(i, location=url, port=u.port or 80)


def dlna_renderer(ip: str, location: str = "", timeout: float = 3.0) -> dict | None:
    """The MediaRenderer at this address, with its control URLs: at `location`, at the usual
    places, else where its SSDP answer says."""
    deadline = time.monotonic() + timeout
    urls = [location] if location else []
    urls += [f"http://{ip}:{p}{path}" for p, path in _KNOWN_DESCRIPTIONS if _open(ip, p, 0.3)]
    for url in urls:
        got = _dlna_at(ip, url, deadline)
        if got:
            return got
    if time.monotonic() < deadline:
        for url in _ssdp_locations(ip, min(deadline, time.monotonic() + 1.5)):
            got = _dlna_at(ip, url, deadline + 0.5)
            if got:
                return got
    return None


# Renderers that are a program on a PC, phone or NAS, not a TV, a box or a receiver: by maker / model
_SOFT_RENDERER = re.compile(r"microsoft|windows media|bubbleupnp|videolan|vlc|foobar|mediamonkey|jriver|"
                            r"gmediarender|gmrender|rygel|upmpdcli|mpd|plex|jellyfin|emby|synology|qnap|asustor", re.I)


def soft_renderer(maker: str, model: str) -> bool:
    s = f"{maker} {model}"
    return bool(_SOFT_RENDERER.search(s)) and "xbox" not in s.lower()


def dlna_identify(ip: str, location: str = "") -> dict | None:
    """A plain MediaRenderer as a TV of its own ("dlna"); a Kodi's renderer becomes "kodi" when its
    JSON-RPC answers. Never this computer itself (Windows Media Player's renderer)."""
    if ip in local_ipv4():
        return None
    r = dlna_renderer(ip, location)
    if not r:
        return None
    if re.search(r"kodi|xbmc", f"{r['maker']} {r['model']}", re.I):
        web = urllib.parse.urlparse(r.get("web") or "")
        k = kodi_identify(ip, ports=tuple(dict.fromkeys((*((web.port,) if web.port else ()), *KODI_PORTS))))
        if k:
            return k
    if soft_renderer(r["maker"], r["model"]):
        return None
    return {"ip": ip, "name": r["name"], "model": r["model"], "kind": "dlna", "location": r["location"], "port": r["port"]}


def dlna_set_uri(service: str, url: str, title: str, mime: str) -> tuple[str, str]:
    head, body = av_set_uri(url, title, mime)
    return (head, body) if service == UPNP_AVT else (head.replace(UPNP_AVT, service), body.replace(UPNP_AVT, service))


class _DlnaVolume(_UpnpVolume):
    kind = "dlna"


class _KodiVolume(VolumeBackend):
    """Kodi's own volume (0..100) and mute: Application.GetProperties / SetVolume / SetMute."""
    kind, can_read, can_set = "kodi", True, True

    def _call(self, tv, conf, method, params=None):
        return kodi_call(tv["ip"], int(tv.get("port") or KODI_PORTS[0]), method, params, _kodi_auth(conf, tv["ip"]))

    def read(self, tv, conf):
        try:
            p = self._call(tv, conf, "Application.GetProperties", {"properties": ["volume", "muted"]})
            v = _int(p.get("volume"))
            return None if v is None else (max(0, min(100, v)), bool(p.get("muted")))
        except Exception:
            return None

    def set(self, tv, conf, level):
        try:
            self._call(tv, conf, "Application.SetVolume", {"volume": max(0, min(100, int(level)))})
            return True
        except Exception:
            return False

    def key(self, tv, conf, code):
        try:
            k = KODI_KEYS.get(int(code)) if int(code) in (VOLUME_UP, VOLUME_DOWN, VOLUME_MUTE) else None
            if not k:
                return False
            self._call(tv, conf, *k)
            return True
        except Exception:
            return False


_BACKENDS.update({b.kind: b for b in (_KodiVolume(), _DlnaVolume())})


# ---------------------------------------------------------------- the remotes (Qt)

def make_remotes(conf: dict, save) -> dict:
    """kind → its remote. Built here so the protocol part above imports without Qt."""
    from PyQt6.QtCore import QObject, QTimer, QUrl, pyqtSignal

    class Remote(QObject):
        """States as fling_samsung.SamsungRemote: off, connecting, waiting, ready, denied, error."""
        state_changed = pyqtSignal(str)
        said = pyqtSignal(str)                          # a short message for the panel
        kind = ""

        def __init__(self):
            super().__init__()
            self.tv: dict | None = None
            self.state = "off"
            self.apps: list[tuple[str, str]] = []

        def _set(self, st: str):
            if st != self.state:
                self.state = st
                self.state_changed.emit(st)

        def text(self, s: str) -> bool:
            self.said.emit("Этот ТВ не принимает текст")
            return True

        def launch(self, link: str) -> bool:
            self.said.emit("Этот ТВ не открывает ссылки")
            return True

        def play(self, url: str, title: str, mime: str):
            raise RuntimeError("Этот ТВ не принимает файлы")

    class HttpRemote(Remote):
        """Roku, Philips, Panasonic: no lasting connection — "ready" means the TV answered the
        last request. One worker thread sends the requests in order."""
        _result = pyqtSignal(object, object)            # (generation, state or message)

        def __init__(self):
            super().__init__()
            self._q: queue.Queue = queue.Queue()
            self._gen = 0
            self._result.connect(self._on_result)
            threading.Thread(target=self._loop, daemon=True, name=f"fling-{self.kind}").start()

        def _loop(self):
            while True:
                gen, fn, ok, at = self._q.get()
                if gen != self._gen:
                    continue                            # another TV was chosen meanwhile
                if at is not None and time.monotonic() - at > STALE_PRESS:
                    continue                            # it waited behind a TV that didn't answer
                try:
                    fn()
                    if ok:
                        self._result.emit(gen, "ready")
                except Refused as e:
                    print(f"{self.kind}: refused: {e}", flush=True)
                    self._result.emit(gen, ("say", "ТВ отклонил команду"))
                except Exception as e:
                    print(f"{self.kind}: no answer: {e!r}", flush=True)
                    self._result.emit(gen, "error")

        def _on_result(self, gen, res):
            if gen != self._gen:
                return
            if isinstance(res, tuple):
                self.said.emit(res[1])
            else:
                self._set(res)

        def _do(self, fn, ok=True, keep=False) -> bool:
            """`keep`: run it however long it waited (the hello); a key press or a launch that
            waited longer than STALE_PRESS is not what the person wants any more."""
            if self.tv is None:
                return False
            self._q.put((self._gen, fn, ok, None if keep else time.monotonic()))
            return True

        def connect_to(self, tv: dict):
            self._gen += 1
            self.tv = tv
            self.apps = []
            self._set("connecting")
            self._do(lambda: self._hello(tv), keep=True)

        def close(self):
            self._gen += 1
            self.tv = None
            self._set("off")

        def _hello(self, tv):
            raise NotImplementedError

        def _url(self, path: str) -> str:
            return f"http://{self.tv['ip']}:{PORTS[self.kind][0]}{path}"

    class Roku(HttpRemote):
        kind = "roku"

        def _hello(self, tv):
            if not roku_info(http("GET", f"http://{tv['ip']}:8060/query/device-info", timeout=2.5).decode("utf-8", "replace")):
                raise OSError("not a Roku")
            try:
                self.apps = roku_apps(http("GET", f"http://{tv['ip']}:8060/query/apps").decode("utf-8", "replace"))
            except Exception:
                pass

        def _post(self, path: str):
            url = self._url(path)
            return self._do(lambda: http("POST", url, ""))

        def key(self, code: int) -> bool:
            k = ROKU_KEYS.get(int(code))
            return self._post("/keypress/" + k) if k else True

        def text(self, s: str) -> bool:
            tv = self.tv
            return self._do(lambda: [http("POST", f"http://{tv['ip']}:8060{roku_lit(ch)}", "") for ch in s]) if tv else False

        def launch(self, link: str) -> bool:
            path = roku_launch(link, self.apps)
            if path is None:
                self.said.emit("Этого приложения нет на ТВ.")
                return True
            return self._post(path)

        def play(self, url: str, title: str, mime: str):
            http("POST", self._url(roku_play(url, title, mime)), "")

    class Philips(HttpRemote):
        kind = "philips"

        def _base(self, tv=None) -> str:
            tv = tv or self.tv
            return f"http://{tv['ip']}:1925/{tv.get('api') or 1}/"

        def _hello(self, tv):
            for path in PHILIPS_SYSTEM:
                try:
                    i = philips_system(http("GET", f"http://{tv['ip']}:1925/{path}", timeout=2.5).decode("utf-8", "replace"))
                except Refused:
                    continue
                if i:
                    tv["api"] = i["api"]
                    return
            raise OSError("not a Philips")

        def key(self, code: int) -> bool:
            k = PHILIPS_KEYS.get(int(code))
            if not k:
                return True
            tv, base = self.tv, self._base() if self.tv else ""
            if k == "Play" and tv and (tv.get("api") or 1) == 1:
                k = "PlayPause"                         # API 1 has no Play key

            def send():
                if int(code) == 223:                    # the sleep timer: never turn a sleeping TV on
                    try:
                        if philips_power(http("GET", base + "powerstate", timeout=2.5).decode("utf-8", "replace")) is False:
                            return
                    except Refused:
                        pass
                http("POST", base + "input/key", json.dumps({"key": k}), "application/json")
            return self._do(send) if tv else False

    class Viera(HttpRemote):
        kind = "viera"

        def _hello(self, tv):
            if not viera_info(http("GET", f"http://{tv['ip']}:55000/nrc/ddd.xml", timeout=2.5).decode("utf-8", "replace")):
                raise OSError("not a Viera")

        def _call(self, path: str, call: tuple[str, str]):
            http("POST", self._url(path), call[1], 'text/xml; charset="utf-8"', {"SOAPACTION": call[0]})

        def connect_to(self, tv: dict):
            self._play_pause = True
            super().connect_to(tv)

        def key(self, code: int) -> bool:
            code = int(code)
            if code != 85 and code not in VIERA_KEYS:
                return True

            def send():
                c = code
                if c == 85:                             # play / pause is two buttons on this TV
                    c = 127 if getattr(self, "_play_pause", True) else 126
                self._call("/nrc/control_0", soap(VIERA_NRC, "X_SendKey", X_KeyEvent=VIERA_KEYS[c]))
                if code == 85:                          # only a press the TV took flips it
                    self._play_pause = c == 126
            return self._do(send)

        def play(self, url: str, title: str, mime: str):
            self._play_pause = True
            self._call("/dmr/control_0", av_set_uri(url, title, mime))
            self._call("/dmr/control_0", soap(UPNP_AVT, "Play", InstanceID=0, Speed=1))

    class WebOs(Remote):
        kind = "webos"

        def __init__(self):
            super().__init__()
            from PyQt6.QtWebSockets import QWebSocket
            self._QWebSocket = QWebSocket
            self.ws = None
            self.ptr = None
            self._plain = False
            self._seq = 0
            self._pending: list = []                    # keys pressed while their socket was opening
            self._play_pause = True                     # play / pause is two buttons on this TV
            self._timer = QTimer(self)
            self._timer.setSingleShot(True)
            self._timer.timeout.connect(self._on_wait)

        def _socket(self, url: str, on_text, on_closed, on_error):
            ws = self._QWebSocket("", parent=self)
            ws.sslErrors.connect(lambda _errs, w=ws: w.ignoreSslErrors())   # the TV's certificate is self-signed
            ws.textMessageReceived.connect(on_text)
            ws.disconnected.connect(lambda w=ws: on_closed(w))
            err = getattr(ws, "errorOccurred", None) or getattr(ws, "error", None)
            if err is not None:
                err.connect(lambda *_a, w=ws: on_error(w))
            ws.open(QUrl(url))
            return ws

        def _keys(self) -> dict:
            return conf.setdefault("webos_keys", {})

        def connect_to(self, tv: dict, plain: bool = False):
            self.close()
            self.tv, self._plain = tv, plain
            self.apps = []
            self._set("connecting")
            tls_port, plain_port = PORTS["webos"]
            url = f"ws://{tv['ip']}:{plain_port}/" if plain else f"wss://{tv['ip']}:{tls_port}/"
            ws = self._socket(url, self._on_message, self._on_closed, self._on_error)
            ws.connected.connect(lambda w=ws: w is self.ws and w.sendTextMessage(
                webos_register(self._keys().get(tv["ip"]) or self._keys().get(tv.get("mac") or ""))))
            self.ws = ws
            self._timer.start(8000)

        def close(self):
            self._timer.stop()
            for name in ("ptr", "ws"):
                ws = getattr(self, name)
                setattr(self, name, None)
                if ws is not None:
                    ws.abort()
                    ws.deleteLater()
            self._pending = []
            self._set("off")

        def _fail(self):
            tv = self.tv
            if tv and not self._plain and self.state == "connecting":
                self.connect_to(tv, plain=True)         # a set that has only the open port
            else:
                self._timer.stop()
                self._set("error")

        def _on_error(self, ws):
            if ws is self.ws and self.state == "connecting" and ws.state().name != "ConnectedState":
                self._fail()

        def _on_closed(self, ws):
            if ws is not self.ws:
                return
            if self.state == "connecting":
                self._fail()
            elif self.state != "denied":
                self._set("error" if self.state != "ready" else "off")

        def _on_wait(self):
            if self.state == "connecting":
                self._fail()                            # nothing at all in 8 s
            elif self.state == "waiting":
                self._set("error")                      # nobody answered the TV's question

        def _request(self, uri: str, payload: dict | None = None, id_: str | None = None) -> bool:
            if self.ws is None or self.state != "ready":
                return False
            self._seq += 1
            self.ws.sendTextMessage(webos_request(id_ or f"c{self._seq}", uri, payload))
            return True

        def _on_message(self, text: str):
            try:
                m = json.loads(text)
            except ValueError:
                return
            if not isinstance(m, dict):
                return
            typ, id_ = m.get("type"), m.get("id")
            p = m.get("payload") if isinstance(m.get("payload"), dict) else {}
            tv = self.tv
            if typ == "registered":
                self._timer.stop()
                key = p.get("client-key")
                if key and tv:
                    self._keys()[tv["ip"]] = str(key)
                    if tv.get("mac"):                   # the address changes (DHCP), the TV doesn't
                        self._keys()[tv["mac"]] = str(key)
                    save()
                self._set("ready")
                for id2, uri in (("ptr", URI_POINTER), ("apps", URI_APPS), ("net", URI_NET), ("sw", URI_SW)):
                    self._request(uri, None, id2)
            elif typ == "error" and id_ == "reg":
                self._timer.stop()
                self._set("denied" if str(m.get("error") or "").strip().startswith("403") else "error")
            elif typ == "response" and id_ == "reg" and p.get("pairingType") and self.state == "connecting":
                self._set("waiting")                    # the TV asks on its screen
                self._timer.start(60000)
            elif typ == "response" and id_ == "ptr":
                self._open_pointer(p.get("socketPath"))
            elif typ == "response" and id_ == "apps":
                self.apps = webos_launch_points(p)
            elif typ == "response" and id_ in ("net", "sw") and tv:
                macs = webos_macs(p)
                if macs and (id_ == "net" or not tv.get("mac")) and tv.get("mac") != macs[0]:
                    tv["mac"] = macs[0]                 # to turn it on later (Wake-on-LAN)
                    key = self._keys().get(tv["ip"])
                    if key:                             # and to know the TV again under a new address
                        self._keys().setdefault(macs[0], key)   # never over another TV's key: the MAC is its word
                    save()

        def _open_pointer(self, path):
            u = webos_socket(path)
            if not u or not self.tv:
                return
            old, self.ptr = self.ptr, None
            if old is not None:
                old.abort()
                old.deleteLater()
            ws = self._socket(f"{u[0]}://{self.tv['ip']}:{u[1]}{u[2]}", lambda _t: None,
                              lambda w: setattr(self, "ptr", None) if w is self.ptr else None, lambda w: None)

            def opened(w=ws):
                if w is self.ptr:
                    for name, at in self._pending:
                        if time.monotonic() - at < 4:           # an older press is not what the person wants now
                            w.sendTextMessage(webos_button(name))
                self._pending = []
            ws.connected.connect(opened)
            self.ptr = ws

        def _button(self, name: str) -> bool:
            if self.state != "ready":
                return False
            if self.ptr is not None and self.ptr.state().name == "ConnectedState":
                self.ptr.sendTextMessage(webos_button(name))
            else:
                self._pending = (self._pending + [(name, time.monotonic())])[-8:]
                if self.ptr is None:
                    self._request(URI_POINTER, None, "ptr")
            return True

        def key(self, code: int) -> bool:
            code = int(code)
            if code in (26, 223):
                return self._request(URI_OFF)
            if code == 66:
                return self._request(URI_ENTER)         # the keyboard's Enter
            if code == 67:
                return self._request(URI_DELETE, {"count": 1})
            if code == 85:
                name = "PAUSE" if self._play_pause else "PLAY"
                self._play_pause = not self._play_pause
            else:
                name = WEBOS_KEYS.get(code)
            return self._button(name) if name else True

        def text(self, s: str) -> bool:
            return self._request(URI_TEXT, {"text": s, "replace": 0})

        def launch(self, link: str) -> bool:
            r = webos_launch(link, self.apps)
            if r is None:
                self.said.emit("Этого приложения нет на ТВ.")
                return True
            self._play_pause = True
            return self._request(*r)

        def play(self, url: str, title: str, mime: str):
            self._play_pause = True
            if not self._request(URI_MEDIA, webos_media(url, title, mime)):
                raise RuntimeError("Нет соединения с ТВ")

    return {r.kind: r for r in (WebOs(), Roku(), Philips(), Viera(), *_more_remotes(Remote, HttpRemote, conf, save))}


def _more_remotes(Remote, HttpRemote, conf: dict, save) -> list:
    """Kodi and the plain DLNA renderer, on make_remotes' base classes."""
    from PyQt6.QtCore import QTimer, pyqtSignal

    class Dlna(HttpRemote):
        kind = "dlna"

        def __init__(self):
            super().__init__()
            self._r: dict | None = None
            self._playing = False

        def connect_to(self, tv: dict):
            self._r, self._playing = None, False
            super().connect_to(tv)

        def _find(self, tv) -> dict:
            r = dlna_renderer(tv["ip"], tv.get("location") or "")
            if not r and tv.get("location"):
                r = dlna_renderer(tv["ip"])              # many renderers take a new port on every start
            if not r:
                raise OSError("no MediaRenderer")
            tv["location"], tv["port"] = r["location"], r["port"]
            return r

        def _hello(self, tv):
            self._r = self._find(tv)

        def _soap(self, r, action: str, **args) -> str:
            head, body = soap(r["avt_service"], action, InstanceID=0, **args)
            return http("POST", r["avt"], body, 'text/xml; charset="utf-8"', {"SOAPACTION": head}).decode("utf-8", "replace")

        def key(self, code: int) -> bool:
            code, tv = int(code), self.tv
            if not tv:
                return False
            if code in (VOLUME_UP, VOLUME_DOWN, VOLUME_MUTE):
                def vol():
                    r = self._r or self._find(tv)
                    if not r.get("rc"):
                        self._result.emit(self._gen, ("say", "Этот ТВ не меняет громкость по сети"))
                    elif not _DlnaVolume().key(dict(tv, rc=r["rc"]), conf, code):
                        raise Refused("RenderingControl")
                return self._do(vol)
            act = {85: "", 126: "Play", 127: "Pause", 86: "Stop", 87: "Next", 88: "Previous"}.get(code)
            if act is None:
                return True

            def send():
                r = self._r or self._find(tv)
                a = act
                if not a:                               # one play / pause button: the renderer says which
                    try:
                        st = (_soap_value(self._soap(r, "GetTransportInfo"), "CurrentTransportState") or "").upper()
                    except Refused:
                        st = ""
                    a = "Pause" if st == "PLAYING" or (not st and self._playing) else "Play"
                self._soap(r, a, **({"Speed": 1} if a == "Play" else {}))
                self._playing = a == "Play" or (self._playing and a in ("Next", "Previous"))
            return self._do(send)

        def play(self, url: str, title: str, mime: str):
            tv = self.tv
            if not tv:
                raise RuntimeError("Нет соединения с ТВ")
            r = self._r or self._find(tv)
            try:
                self._soap(r, "Stop")
            except Exception:
                pass
            head, body = dlna_set_uri(r["avt_service"], url, title, mime)
            http("POST", r["avt"], body, 'text/xml; charset="utf-8"', {"SOAPACTION": head})
            self._soap(r, "Play", Speed=1)
            self._playing = True

    class Kodi(HttpRemote):
        kind = "kodi"
        _login = pyqtSignal(object, object)              # (generation, tv): Kodi wants a login
        ask = None                                        # (tv) → (login, password) | None; None: a dialog

        def __init__(self):
            super().__init__()
            self._login.connect(self._on_login)

        def _auth(self, tv):
            return _kodi_auth(conf, tv.get("ip") or "")

        def connect_to(self, tv: dict):
            self._gen += 1
            self.tv = tv
            self.apps = []
            self._set("connecting")
            gen = self._gen
            self._do(lambda: self._hello(tv, gen), ok=False, keep=True)

        def _hello(self, tv, gen=None):
            got = kodi_probe(tv["ip"], int(tv.get("port") or KODI_PORTS[0]), self._auth(tv))
            if got == "auth":
                self._login.emit(gen, tv)
            elif got == "pong":
                self._result.emit(gen, "ready")
            else:
                raise OSError("no Kodi")

        def _on_login(self, gen, tv):
            if gen != self._gen:
                return
            self._set("denied")
            self.said.emit("Kodi просит пароль веб-сервера")
            QTimer.singleShot(0, lambda: self._ask(gen, tv))

        def _ask(self, gen, tv):
            if gen != self._gen:
                return
            got = (self.ask or _kodi_dialog)(tv)
            if got and gen == self._gen:
                conf.setdefault("kodi_auth", {})[tv["ip"]] = [str(got[0]), str(got[1])]
                save()
                self.connect_to(tv)

        def _call(self, tv, method: str, params: dict | None = None):
            try:
                return kodi_call(tv["ip"], int(tv.get("port") or KODI_PORTS[0]), method, params, self._auth(tv))
            except KodiError as e:
                raise Refused(str(e)) from None

        def key(self, code: int) -> bool:
            code, tv = int(code), self.tv
            if not tv:
                return False
            if code in KODI_PLAY:
                def pp():
                    for p in self._call(tv, "Player.GetActivePlayers") or []:
                        if isinstance(p, dict) and isinstance(p.get("playerid"), int):
                            self._call(tv, "Player.PlayPause", {"playerid": p["playerid"], "play": KODI_PLAY[code]})
                return self._do(pp)
            k = KODI_KEYS.get(code)
            return self._do(lambda: self._call(tv, *k)) if k else True

        def text(self, s: str) -> bool:
            tv = self.tv
            return self._do(lambda: self._call(tv, "Input.SendText", {"text": s, "done": False})) if tv else False

        def launch(self, link: str) -> bool:
            r, tv = kodi_open(link), self.tv
            if r is None:
                self.said.emit("Этого приложения нет на ТВ.")
                return True
            return self._do(lambda: self._call(tv, *r)) if tv else False

        def play(self, url: str, title: str, mime: str):
            tv = self.tv
            if not tv:
                raise RuntimeError("Нет соединения с ТВ")
            try:
                self._call(tv, "Player.Open", {"item": {"file": url}})
            except Refused as e:
                raise RuntimeError(str(e)) from None

    return [Kodi(), Dlna()]


def _kodi_dialog(tv: dict):
    """Asks for Kodi's web server login: (login, password) or None."""
    from PyQt6.QtWidgets import QApplication, QDialog, QDialogButtonBox, QFormLayout, QLineEdit
    if not isinstance(QApplication.instance(), QApplication):
        return None
    import fling_samsung as SV
    tr = SV.F.tr if SV.F else (lambda s: s)
    dlg = QDialog()
    dlg.setWindowTitle(f"Kodi · {tv.get('name') or tv.get('ip')}")
    form = QFormLayout(dlg)
    login, password = QLineEdit("kodi"), QLineEdit()
    password.setEchoMode(QLineEdit.EchoMode.Password)
    form.addRow(tr("Логин"), login)
    form.addRow(tr("Пароль"), password)
    bb = QDialogButtonBox(QDialogButtonBox.StandardButton.Ok | QDialogButtonBox.StandardButton.Cancel)
    bb.accepted.connect(dlg.accept)
    bb.rejected.connect(dlg.reject)
    form.addRow(bb)
    password.setFocus()
    if dlg.exec() != QDialog.DialogCode.Accepted or not (login.text().strip() or password.text()):
        return None
    return login.text().strip(), password.text()
