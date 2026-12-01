# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
"""Fling Agent (app.fling.tv) — Flingport's small companion on the TV, and what Flingport makes of it.

The agent (android/tvagent) keeps the TV reachable while it sleeps (puts back Low Power Standby
and the Wi-Fi sleep policy when an update resets them), watches storage, memory, heat, Wi-Fi and
ADB, and posts a notification on the TV when a person has to act. Flingport installs it over ADB
(only after "Helper on the TV" was allowed), grants it WRITE_SECURE_SETTINGS (and notifications),
starts it, and reads its state:

    adb shell content query --uri content://app.fling.tv.state/health

A TV that can't take the app (an install refused, an old firmware) is still checked: the one-off
`app_process … app.fling.tv.Agent health` from tv-icons.dex reports the same rows, read-only.
Java only, no native code: one APK for every processor (ARM 32 / 64, x86), Android 5.0 and later.

No Qt here: fling_app calls ensure() / health() from a worker thread and words the problems with
`describe()`."""
from __future__ import annotations

import os
import re
import sys
import time

PKG = "app.fling.tv"
APK = "tv-agent.apk"
URI = "content://app.fling.tv.state/health"
SERVICE = PKG + "/.AgentService"
VERSION_CODE = 7                    # android/tvagent/AndroidManifest.xml versionCode
_ROW = re.compile(r"Row: \d+ key=(.*?), value=(.*)$")

# code → (Russian text, English text); {d} is the agent's detail ("120 MB", "-81 dBm", "88 °C")
PROBLEMS = {
    "net_standby_off": ("ТВ отключает сеть во сне (Low Power Standby) — его не включить с компьютера.",
                        "The TV turns its network off in standby (Low Power Standby), so it can't be turned on from here."),
    "vendor_suspend": ("Приставка уходит в глубокий сон и пропадает из сети.",
                       "The box goes into deep sleep and drops off the network."),
    "wifi_sleeps": ("Wi‑Fi на ТВ засыпает вместе с экраном.", "The TV's Wi‑Fi sleeps with the screen."),
    "disk_low": ("На ТВ мало места: свободно {d}. Приложения могут не обновиться.",
                 "Little storage left on the TV: {d} free. Apps may fail to update."),
    "ram_low": ("На ТВ мало свободной памяти ({d}): приложения закрываются, LIVE может подтормаживать.",
                "Little free memory on the TV ({d}): apps get closed, LIVE may stutter."),
    "hot": ("ТВ сильно нагрелся: {d}.", "The TV is hot: {d}."),
    "wifi_weak": ("Слабый Wi‑Fi на ТВ ({d}): пульт и LIVE могут подтормаживать.",
                  "Weak Wi‑Fi on the TV ({d}): the remote and LIVE may lag."),
    "adb_off": ("На ТВ выключена отладка по сети: Flingport не видит приложения, файлы и LIVE.",
                "Network debugging is off on the TV: Flingport can't reach apps, files and LIVE."),
}
PHRASES = [
    ("Установка Fling Agent на ТВ. Если появится окно Play Protect — подтвердите пультом.",
     "Installing Fling Agent on the TV. If a Play Protect window appears, confirm with the remote."),
    ("отклик", "response"),
    ("Отклик", "Response"),
    ("Диагностика LIVE", "LIVE diagnostics"),
    ("Диагностика LIVE…", "LIVE diagnostics…"),
    ("аппаратно", "hardware"),
    ("программно", "software"),
    ("к/с", "fps"),
    ("Быстрее отклик — при 960 px · 60 к/с.", "Quicker response at 960 px · 60 fps."),
    ("Сеть до ТВ медленная: поставьте ТВ ближе к роутеру или подключите кабелем.",
     "The network to the TV is slow: move the TV closer to the router or use a cable."),
    ("Всё в порядке.", "All good."),
    ("Не получилось: курсор Fling Agent не виден на экране ТВ (открыты настройки ТВ или заставка). "
     "Откройте главный экран ТВ и повторите.",
     "Couldn't measure: Fling Agent's cursor isn't visible on the TV (its settings or the screen saver "
     "are open). Open the TV's home screen and try again."),
    ("пинг", "ping"),
    ("Пинг до ТВ", "Ping to the TV"),
    ("Как идёт видео", "How the video goes"),
    ("Отклик замерил Fling Agent: курсор в углу ТВ и время, когда он появился здесь.",
     "Fling Agent measured the response time: a cursor in the TV's corner and the time it took to show here."),
    ("Это только пинг. Ещё 50–150 мс уходит на сжатие кадра на ТВ; без Fling Agent это не замерить. Меньше всего — при 960 px · 60 к/с.",
     "This is only the ping. The video also waits for the TV to encode the frame, usually 50–150 ms; "
     "without Fling Agent that can't be measured. Lowest at 960 px · 60 fps."),
] + [(ru, en) for ru, en in PROBLEMS.values()]
FIXABLE = ("net_standby_off", "vendor_suspend", "wifi_sleeps")   # the agent (or Flingport over ADB) fixes these


def apk_path() -> str | None:
    here = os.path.dirname(os.path.abspath(__file__))
    for p in (os.path.join(getattr(sys, "_MEIPASS", "") or here, "assets", APK),
              os.path.join(os.path.dirname(sys.executable), "assets", APK),
              os.path.join(here, APK),
              os.path.join(here, "..", "android", "assets", APK)):
        if os.path.isfile(p):
            return p
    return None


def parse_rows(out: str) -> dict:
    """`content query` or `Agent health` output → {"kv": {...}, "problems": [(code, detail)], "fixed": [..]}."""
    kv, problems, fixed = {}, [], []
    for line in (out or "").splitlines():
        line = line.rstrip("\r")
        m = _ROW.match(line)
        if m:
            k, v = m[1], m[2]
        elif "\t" in line:
            k, v = line.split("\t", 1)
        else:
            continue
        if k == "problem":
            code, _, detail = v.partition("\t")
            problems.append((code.strip(), detail.strip()))
        elif k == "fixed":
            fixed.append(v.strip())
        else:
            kv[k.strip()] = v.strip()
    return {"kv": kv, "problems": problems, "fixed": fixed}


def installed_code(adb, ip: str) -> int:
    """The agent's versionCode on the TV, 0 when it isn't there."""
    r = adb(ip, ["shell", f"dumpsys package {PKG} | grep -m1 versionCode="], 12)
    m = re.search(r"versionCode=(\d+)", r.stdout or "")
    return int(m[1]) if m else 0


def ensure(adb, ip: str, sdk: int | None = None) -> str:
    """Install (or update) Fling Agent, grant what it needs, start it. "ok", or why not.
    `adb(ip, args, timeout)` → CompletedProcess (fling_app.adb_cmd)."""
    apk = apk_path()
    if not apk:
        return "no-apk"
    if installed_code(adb, ip) < VERSION_CODE:
        r = adb(ip, ["install", "-r", apk], 120)
        out = (r.stdout or "") + (r.stderr or "")
        if "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in out:            # an agent signed by someone else
            adb(ip, ["uninstall", PKG], 30)
            r = adb(ip, ["install", apk], 120)
            out = (r.stdout or "") + (r.stderr or "")
        if "Success" not in out:
            m = re.search(r"(INSTALL_[A-Z_]+|Failure \[[^\]]+\])", out)
            return m[1] if m else (out.strip()[-120:] or "install failed")
    if sdk is None:
        r = adb(ip, ["shell", "getprop ro.build.version.sdk"], 8)
        sdk = int((r.stdout or "").strip()) if (r.stdout or "").strip().isdigit() else None
    adb(ip, ["shell", f"pm grant {PKG} android.permission.WRITE_SECURE_SETTINGS"], 12)
    adb(ip, ["shell", f"appops set {PKG} SYSTEM_ALERT_WINDOW allow"], 12)      # the exact cursor in LIVE
    adb(ip, ["shell", f"appops set {PKG} GET_USAGE_STATS allow"], 12)          # the app in front (AgentLink)
    adb(ip, ["shell", "cmd appops write-settings"], 12)     # on disk now: Android writes them up to 30 min later
    if (sdk or 0) >= 27:                                                        # what plays (AgentLink)
        adb(ip, ["shell", f"cmd notification allow_listener {PKG}/{PKG}.MediaListener"], 12)
    if (sdk or 0) >= 33:
        adb(ip, ["shell", f"pm grant {PKG} android.permission.POST_NOTIFICATIONS"], 12)
    start = "start-foreground-service" if (sdk or 26) >= 26 else "startservice"
    adb(ip, ["shell", f"am {start} -n {SERVICE}"], 12)
    return "ok"


def health(adb, ip: str, run_dex=None) -> dict | None:
    """The TV's state from the agent app, else from the one-off dex (run_dex(args) → output)."""
    r = adb(ip, ["shell", f"content query --uri {URI}"], 15)
    out = r.stdout or ""
    if "Row:" in out:
        res = parse_rows(out)
        res["source"] = "app"
        return res
    if run_dex is not None:
        try:
            res = parse_rows(run_dex("health"))
        except Exception:
            return None
        if res["kv"]:
            res["source"] = "dex"
            return res
    return None


def describe(code: str, detail: str, lang: str = "ru") -> str:
    ru, _ = PROBLEMS.get(code, (code, code))
    return ru.replace("{d}", detail or "")          # P.notify words it in English through tr()


# ---------------------------------------------------------------- the picture's real delay

# Where the probe cursor goes: the picture's bottom-right corner, out of the way of what is shown.
_PROBE_SPOTS = ((0.955, 0.90), (0.915, 0.90), (0.955, 0.84), (0.915, 0.84), (0.935, 0.87))


def _changed_near(before, after, w, h, cx, cy) -> bool:
    """The agent's cursor appeared around (cx, cy): enough pixels there changed brightness clearly
    (it is drawn white with a dark edge, so any background shows it)."""
    hits = 0
    for y in range(max(0, cy - 4), min(h, cy + 18)):
        row = y * w * 4
        for x in range(max(0, cx - 4), min(w, cx + 14)):
            k = row + x * 4
            d = abs(after[k] - before[k]) + abs(after[k + 1] - before[k + 1]) + abs(after[k + 2] - before[k + 2])
            if d > 150:
                hits += 1
                if hits >= 6:
                    return True
    return False


def measure_delay(adb_exe: str, serial: str, grab, tries: int = 5, samples: list | None = None) -> float | None:
    """The picture's real delay in LIVE, TV to this screen: Fling Agent draws its cursor in a corner of
    the TV and `grab()` → (w, h, BGRA) of the LIVE window is read until that spot changes. Milliseconds
    (the median of `tries`), or None (no agent, or nothing showed). Worker thread; ~1-2 s."""
    import statistics
    feed = CursorFeed(adb_exe, serial)
    if not feed.open():
        return None
    got = []
    try:
        for fx, fy in _PROBE_SPOTS[:tries]:
            feed.hide()
            time.sleep(0.4)
            first = grab()
            if not first:
                return None
            w, h, before = first
            cx, cy = int(fx * w), int(fy * h)
            t0 = time.perf_counter()
            feed.move(fx, fy)
            while time.perf_counter() - t0 < 1.2:
                g = grab()
                if g and g[0] == w and g[1] == h and _changed_near(before, g[2], w, h, cx, cy):
                    got.append((time.perf_counter() - t0) * 1000)
                    break
        if samples is not None:
            samples.extend(got)
    finally:
        feed.hide()
        feed.close()
    return statistics.median(got) if got else None


# ---------------------------------------------------------------- the exact cursor for LIVE

class CursorFeed:
    """Sends the computer's mouse position over the LIVE picture to Fling Agent, which draws its
    cursor on the TV exactly there (android/tvagent/CursorOverlay). With it LIVE's "TV cursor" mode
    clicks through scrcpy's absolute mouse (--mouse=sdk) instead of a relative HID mouse that
    Android accelerates and that drifts from the picture.

    open() connects (adb forward to the agent's abstract socket "fling-cursor") and says whether the
    agent answered; move(fx, fy) with 0..1 of the picture, hide(), close(). Sends only changes."""

    def __init__(self, adb_exe: str, serial: str):
        self.adb_exe, self.serial = adb_exe, serial
        self.sock = None
        self.port = 0
        self._last = None

    def open(self, timeout: float = 2.0) -> bool:
        import socket
        import subprocess
        try:
            r = subprocess.run([self.adb_exe, "-s", self.serial, "forward", "tcp:0", "localabstract:fling-cursor"],
                               capture_output=True, text=True, timeout=5,
                               creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
            self.port = int((r.stdout or "0").strip() or 0)
            if not self.port:
                return False
            s = socket.create_connection(("127.0.0.1", self.port), timeout=timeout)
            s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            s.sendall(b"P\n")
            if b"ok" not in s.recv(8):
                s.close()
                return False
            s.settimeout(0.5)
            self.sock = s
            return True
        except Exception:
            self.close()
            return False

    def _send(self, line: str):
        if self.sock is None:
            return
        try:
            self.sock.sendall(line.encode())
        except OSError:
            self.close()

    def move(self, fx: float, fy: float):
        if not (0.0 <= fx <= 1.0 and 0.0 <= fy <= 1.0):
            return self.hide()
        p = (min(65535, int(fx * 65536)), min(65535, int(fy * 65536)))
        if p != self._last:
            self._last = p
            self._send(f"M {p[0]} {p[1]}\n")

    def hide(self):
        if self._last != "H":
            self._last = "H"
            self._send("H\n")

    def close(self):
        import subprocess
        if self.sock is not None:
            try:
                self.sock.close()
            except OSError:
                pass
            self.sock = None
        if self.port:
            try:
                subprocess.run([self.adb_exe, "-s", self.serial, "forward", "--remove", f"tcp:{self.port}"],
                               capture_output=True, timeout=5, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
            except Exception:
                pass
            self.port = 0


# ---------------------------------------------------------------- the control link (agent 6+)

LINK_SOCKET = "fling-agent"
PROTO = 1
LINK_SINCE = 6                      # versionCode that has the link; older agents: ADB shell ways
EVENTS = ("fg", "media", "volume", "screen", "apps")


class AgentError(Exception):
    pass


class AgentLink:
    """Flingport's control link to the agent (android/tvagent/Link.java): adb forward to the abstract
    socket "fling-agent", one JSON object per line. The agent opens with
    {"ev": "hello", "proto": 1, "code": 6, "features": [...], "perm": {...}}; requests carry an "id"
    and get {"id", "ok", ...} or {"id", "ok": false, "err"}; after subscribe() it pushes
    {"ev": "fg" | "media" | "volume" | "screen" | "apps", ...} to `on_event(msg)` (reader thread).

    Features are named by the agent (has("launch")); a newer agent may add ops and fields, never
    change these. An agent before LINK_SINCE has no socket: open() says False."""

    def __init__(self, adb_exe: str | None, serial: str, on_event=None, port: int = 0):
        import threading
        self.adb_exe, self.serial, self.on_event = adb_exe, serial, on_event
        self.port, self._own_port = port, not port
        self.sock = None
        self.hello: dict = {}
        self.subs: tuple = ()
        self._id = 0
        self._lock = threading.Lock()
        self._wait: dict = {}

    def _adb(self, *args):
        import subprocess
        return subprocess.run([self.adb_exe, "-s", self.serial, *args], capture_output=True, text=True,
                              timeout=5, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))

    def open(self, timeout: float = 2.0) -> bool:
        import json
        import socket
        import threading
        try:
            if not self.port:
                r = self._adb("forward", "tcp:0", f"localabstract:{LINK_SOCKET}")
                self.port = int((r.stdout or "0").strip() or 0)
                if not self.port:
                    return False
            s = socket.create_connection(("127.0.0.1", self.port), timeout=timeout)
            s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            f = s.makefile("rb")
            hello = json.loads(f.readline().decode("utf-8") or "{}")     # an old agent: adb closes at once
            if hello.get("ev") != "hello" or int(hello.get("proto") or 0) < 1:
                s.close()
                self.close()
                return False
            s.settimeout(None)
            self.sock, self.hello = s, hello
            threading.Thread(target=self._read, args=(s, f), daemon=True, name="fling-agent-link").start()
            return True
        except Exception:
            self.close()
            return False

    @property
    def alive(self) -> bool:
        return self.sock is not None

    @property
    def code(self) -> int:
        return int(self.hello.get("code") or 0)

    def has(self, feature: str) -> bool:
        return feature in (self.hello.get("features") or ())

    def perm(self, name: str) -> bool:
        return bool((self.hello.get("perm") or {}).get(name))

    def _read(self, s, f):
        import json
        try:
            for raw in f:
                try:
                    msg = json.loads(raw.decode("utf-8"))
                except ValueError:
                    continue
                if "ev" in msg and "id" not in msg:
                    cb = self.on_event
                    if cb is not None:
                        try:
                            cb(msg)
                        except Exception:
                            pass
                    continue
                w = self._wait.pop(msg.get("id"), None)
                if w is not None:
                    w[1] = msg
                    w[0].set()
        except (OSError, ValueError):
            pass
        if self.sock is s:
            self.close()

    def call(self, op: str, timeout: float = 4.0, **args) -> dict:
        """One request; the agent's answer, or AgentError (its "err", or "closed" / "timeout")."""
        import json
        import threading
        s = self.sock
        if s is None:
            raise AgentError("closed")
        with self._lock:
            self._id += 1
            rid = self._id
        w = [threading.Event(), None]
        self._wait[rid] = w
        try:
            s.sendall((json.dumps(dict(args, id=rid, op=op)) + "\n").encode("utf-8"))
        except OSError:
            self._wait.pop(rid, None)
            self.close()
            raise AgentError("closed")
        if not w[0].wait(timeout):
            self._wait.pop(rid, None)
            raise AgentError("timeout")
        r = w[1]
        if r is None:
            raise AgentError("closed")
        if not r.get("ok"):
            raise AgentError(str(r.get("err") or "failed"))
        return r

    def ping(self) -> float:
        """Round trip to the agent and back in ms (ADB's link included)."""
        t0 = time.perf_counter()
        self.call("ping", timeout=3)
        return (time.perf_counter() - t0) * 1000

    def now(self) -> dict:
        """{"fg": package | None, "screen": bool, "volume": {...}, "sessions": [...] | None, "uptime": ms}."""
        return self.call("now")

    def launch(self, pkg: str = "", uri: str = "") -> str | None:
        """Opens an app (its TV launcher entry) or a link; None, or the agent's reason
        ("missing", "no_activity", "denied", "bad_pkg", "closed", "timeout")."""
        try:
            self.call("launch", timeout=8, **{k: v for k, v in (("pkg", pkg), ("uri", uri)) if v})
            return None
        except AgentError as e:
            return str(e)

    def volume(self, set: int | None = None, delta: int | None = None, mute: bool | None = None,
               ui: bool = False) -> dict:
        """The music stream: {"level", "max", "muted", "fixed"} after the change, if any."""
        args = {k: v for k, v in (("set", set), ("delta", delta), ("mute", mute)) if v is not None}
        return self.call("volume", ui=ui, **args)["volume"]

    def dim(self, level: int | None = None) -> int:
        """Dims the picture (a black layer, 0–80 %); the level now in force. AgentError "overlay"
        when the TV doesn't let the agent draw over other apps."""
        args = {} if level is None else {"level": int(level)}
        return int(self.call("dim", **args).get("dim", 0))

    def subscribe(self, events=EVENTS):
        self.call("sub", events=list(events))
        self.subs = tuple(events)

    def close(self):
        s, self.sock = self.sock, None
        if s is not None:
            try:
                s.close()
            except OSError:
                pass
        for w in list(self._wait.values()):
            w[0].set()
        self._wait.clear()
        if self.port and self._own_port and self.adb_exe:
            try:
                self._adb("forward", "--remove", f"tcp:{self.port}")
            except Exception:
                pass
        if self._own_port:
            self.port = 0


_links: dict = {}
_link_miss: dict = {}


def link_for(adb_exe: str, serial: str, retry: float = 60.0) -> AgentLink | None:
    """The open link to this TV's agent, opened on first use; None (for `retry` s) when the agent
    is older, not running or ADB is off. Worker threads only."""
    lk = _links.get(serial)
    if lk is not None and lk.alive:
        return lk
    if time.monotonic() - _link_miss.get(serial, -retry) < retry:
        return None
    lk = AgentLink(adb_exe, serial)
    if lk.open():
        _links[serial] = lk
        _link_miss.pop(serial, None)
        return lk
    _links.pop(serial, None)
    _link_miss[serial] = time.monotonic()
    return None


def answering(serial: str, lk: AgentLink, timeout: float = 1.0) -> bool:
    """The agent answers right now. Android 14 freezes an app in the background: its socket
    stays open and nothing comes back, so a call would wait out its whole timeout. A silent
    agent's link is dropped (tried again in a minute) and the caller takes its other way."""
    try:
        lk.call("ping", timeout=timeout)
        return True
    except AgentError:
        _links.pop(serial, None)
        _link_miss[serial] = time.monotonic()
        lk.close()
        return False


def forget_link(serial: str):
    """After a (re)install: try the link again at once."""
    _link_miss.pop(serial, None)
    lk = _links.pop(serial, None)
    if lk is not None:
        lk.close()


_STATE = {3: "PLAYING", 6: "BUFFERING", 2: "PAUSED"}


def now_playing(now: dict) -> dict | None:
    """The agent's `now` → the same dict as fling_app.adb_now_playing; None without media access
    (then dumpsys media_session still can). Playing beats buffering beats paused; Cast's
    mediashell only when nothing else plays."""
    ss = now.get("sessions")
    if ss is None:
        return None
    rank = {3: 0, 6: 1, 2: 2}
    live = [x for x in ss if x.get("state") in rank and x.get("title")]
    if not live:
        return {"state": "IDLE"}
    live.sort(key=lambda x: (rank[x["state"]], x.get("pkg") == "com.google.android.apps.mediashell"))
    x = live[0]
    pos = (x.get("pos") or 0) / 1000
    if x["state"] == 3 and x.get("upd"):
        pos += max(0, (now.get("uptime") or 0) - x["upd"]) / 1000 * (x.get("speed") or 1.0)
    out = {"state": _STATE[x["state"]], "elapsed": max(0.0, pos), "title": x["title"],
           "artist": x.get("artist"), "package": x.get("pkg")}
    if x.get("dur"):
        out["duration"] = x["dur"] / 1000
    return out
