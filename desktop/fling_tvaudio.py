# SPDX-License-Identifier: MIT
"""The TV behind an Android TV box: its own volume (0–100), not the box's 15 steps.

A box (Xiaomi Mi TV Stick and the like) plugged into a TV keeps its own volume at the top
and the TV does the real volume. Over HDMI-CEC the box can send <User Control Pressed>
Volume Up to the TV, but Samsung TVs acknowledge it and do nothing, and they refuse
<Set Audio Volume Level> (Feature Abort) — so there is no level to show either.

So when the box sits on a Samsung TV that Fling already knows (it was paired once, the token
is in fling.json), the volume goes to that TV directly:
  - the level and mute are read over UPnP (RenderingControl GetVolume / GetMute, port 9197) —
    the TV's own 0–100, the number it shows on screen;
  - changes go as the TV's own remote keys over its network remote (KEY_VOLUP / KEY_VOLDOWN /
    KEY_MUTE). SetVolume over UPnP is refused while an HDMI input plays, and quick key bursts
    get dropped, so a slider move is walked step by step: key, read the level back, next key.

Which TV: chosen in Settings → Remote ("The TV behind the box"), or automatically — the
box's CEC says the TV is a Samsung (vendor 0x0000F0) and exactly one known Samsung answers.
"""
from __future__ import annotations

import re
import time
import urllib.request

from PyQt6.QtCore import QObject, QTimer

import fling_samsung as SV

_RC = "urn:schemas-upnp-org:service:RenderingControl:1"
_RC_PORT = 9197
_RC_PATH = "/upnp/control/RenderingControl1"
SAMSUNG_CEC_VENDOR = 0x0000F0
_KEYS = {24: "KEY_VOLUP", 25: "KEY_VOLDOWN", 164: "KEY_MUTE"}
_STEP_MS = 300                # one volume step: the TV drops keys sent faster than this
_POLL_MS = 2500               # the level while the panel is open
_STALE = 12.0                 # s: a level older than this no longer counts


def _soap(ip: str, action: str, timeout: float = 2.5, extra: str = "") -> str:
    body = ('<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
            's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>'
            f'<u:{action} xmlns:u="{_RC}"><InstanceID>0</InstanceID><Channel>Master</Channel>{extra}'
            f'</u:{action}></s:Body></s:Envelope>')
    req = urllib.request.Request(f"http://{ip}:{_RC_PORT}{_RC_PATH}", body.encode(), {
        "Content-Type": 'text/xml; charset="utf-8"', "SOAPACTION": f'"{_RC}#{action}"'})
    with urllib.request.urlopen(req, timeout=timeout) as r:      # noqa: S310 (LAN TV, fixed scheme)
        return r.read(8192).decode("utf-8", "replace")


def set_volume_direct(ip: str, level: int) -> bool:
    """UPnP SetVolume: the TV's level at once. True when the TV took it (read back). Some
    sets refuse it on some inputs ("Action Failed") — then the caller steps with keys."""
    level = max(0, min(100, int(level)))
    try:
        _soap(ip, "SetVolume", extra=f"<DesiredVolume>{level}</DesiredVolume>")
        return read_volume(ip)[0] == level
    except (OSError, ValueError):
        return False


def read_volume(ip: str) -> tuple[int, bool]:
    """(level 0–100, muted) as the TV reports it. Raises when the TV doesn't answer."""
    m = re.search(r"<CurrentVolume>(\d+)<", _soap(ip, "GetVolume"))
    if not m:
        raise OSError("no volume in the answer")
    muted = False
    try:
        mm = re.search(r"<CurrentMute>(\d)<", _soap(ip, "GetMute"))
        muted = bool(mm and mm.group(1) == "1")
    except OSError:
        pass
    return max(0, min(100, int(m.group(1)))), muted


def clean_name(name: str) -> str:
    """A Samsung calls itself "[TV] Samsung 7 Series (50)": show "Samsung 7 Series (50)"."""
    return re.sub(r"^\[TV\]\s*", "", name or "").strip()


def _arp_ips(macs: set[str]) -> list[str]:
    """IPs this computer's ARP / neighbour table has for these MACs (no network traffic)."""
    import subprocess
    out = []
    for cmd in (["arp", "-a"], ["ip", "neigh"]):
        try:
            text = subprocess.run(cmd, capture_output=True, text=True, timeout=5,
                                  creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0)).stdout
        except (OSError, subprocess.SubprocessError):
            continue
        for line in text.splitlines():
            ip = re.search(r"\b(\d{1,3}(?:\.\d{1,3}){3})\b", line)
            mac = re.search(r"([0-9a-fA-F]{2}(?:[-:][0-9a-fA-F]{2}){5})", line)
            if ip and mac and mac.group(1).replace("-", ":").lower() in macs:
                out.append(ip.group(1))
    return out


def _subnet_8001(near_ip: str) -> list[str]:
    """Addresses in the box's /24 that answer on a Samsung remote port (one quick pass)."""
    import socket
    from concurrent.futures import ThreadPoolExecutor
    base = near_ip.rsplit(".", 1)[0]

    def probe(n):
        ip = f"{base}.{n}"
        if ip == near_ip:
            return None
        try:
            with socket.create_connection((ip, 8001), timeout=0.35):
                return ip
        except OSError:
            return None
    with ThreadPoolExecutor(64) as ex:
        return [ip for ip in ex.map(probe, range(1, 255)) if ip]


def find_allowed_samsungs(tokens: dict, near_ip: str) -> list[dict]:
    """Samsung TVs on the network that already allowed Fling (a token by MAC or IP): SSDP
    first, then the ARP table for the tokens' MACs, then the Samsung port in the box's /24."""
    def allowed(tv):
        return bool(tv and (tokens.get(tv.get("mac") or "") or tokens.get(tv.get("ip") or "")))
    found = [tv for tv in SV.discover(3.0)[0] if allowed(tv)]
    if found:
        return found
    macs = {k.lower() for k in tokens if re.fullmatch(r"[0-9a-fA-F:]{17}", k)}
    ips = _arp_ips(macs) or (_subnet_8001(near_ip) if near_ip else [])
    return [tv for tv in (SV.device_info(ip) for ip in dict.fromkeys(ips)) if allowed(tv)]


def cec_tv_vendor(dumpsys: str) -> int | None:
    """The TV's CEC vendor id from `dumpsys hdmi_control` on the box (logical address 0)."""
    for line in (dumpsys or "").splitlines():
        if "logical_address: 0x00" in line:
            m = re.search(r"vendor_id: (\d+)", line)
            if m:
                return int(m.group(1))
    return None


class TvAudio(QObject):
    """Lives on State (`state.tva`)."""

    def __init__(self, state):
        super().__init__()
        self.s = state
        self.bridge = SV._Bridge()
        tokens = state.conf.setdefault("samsung", {}).setdefault("tokens", {})
        self.remote = SV.SamsungRemote(tokens, lambda: self._F().save_conf(self.s.conf))
        self.remote.state_changed.connect(self._on_remote)
        self.level: int | None = None
        self.muted = False
        self.want: int | None = None          # where the slider asked the TV to go
        self._read_at = 0.0
        self._miss_at = 0.0                   # the last read the TV didn't answer
        self._tv: dict | None = None          # the TV the level belongs to
        self._stepping = False
        self._steps_left = 0
        self._reading = False
        self._pending: list[str] = []         # keys pressed while the network remote connects
        self._cec: dict[str, int | None] = {}  # box ip → its TV's CEC vendor (None: unknown)
        self._cec_busy: set[str] = set()
        self._reach: dict[str, bool] = {}     # TV ip → answered UPnP on the last look
        self._reach_at = 0.0
        self._reach_busy = False
        self._disc_at = -1e9                  # last SSDP look for the Samsung behind the box
        self._disc_busy = False
        # the box's own volume (its 15 or so steps), shown under the TV's
        self.box_level: int | None = None
        self.box_max: int | None = None
        self.box_want: int | None = None
        self._box_at = 0.0
        self._box_busy = False
        self._box_timer = QTimer(self)
        self._box_timer.setSingleShot(True)
        self._box_timer.setInterval(200)          # wait until the slider stops moving
        self._box_timer.timeout.connect(self._send_box)
        self._poll = QTimer(self)
        self._poll.setInterval(_POLL_MS)
        self._poll.timeout.connect(self._tick)
        self._poll.start()
        QTimer.singleShot(1500, self._tick)

    @staticmethod
    def _F():
        return SV.F                       # the running fling_app (it may be __main__: never import it again)

    # ---- which TV
    def candidates(self) -> list[dict]:
        """Samsung TVs Fling knows and may use (it has their permission token)."""
        conf = self.s.conf
        tokens = (conf.get("samsung") or {}).get("tokens") or {}
        seen, out = set(), []
        for d in list(self.s.devices) + list((conf.get("samsung") or {}).get("tvs") or []):
            ip = d.get("ip") or ""
            if not ip or ip in seen or d.get("kind", "samsung") != "samsung":
                continue
            if not (tokens.get(d.get("mac") or "") or tokens.get(ip)):
                continue
            seen.add(ip)
            out.append(dict(d, kind="samsung"))
        return out

    def _box(self) -> dict | None:
        d = self.s.device
        return d if d and not SV.is_sv(d) else None

    def _pref(self):
        import fling_remote as R
        box = self._box()
        return ((self.s.conf.get("tv_prefs") or {}).get(R.tv_id(self.s)) or {}).get("audio_tv") if box else None

    def set_pref(self, value: str | None):
        """None = automatic, "off" = the box's own volume, else the TV's ip."""
        import fling_remote as R
        mine = self.s.conf.setdefault("tv_prefs", {}).setdefault(R.tv_id(self.s), {})
        if value is None:
            mine.pop("audio_tv", None)
        else:
            mine["audio_tv"] = value
        self._F().save_conf(self.s.conf)
        self._reset()
        self._tick()
        self.s.changed.emit()

    def tv(self) -> dict | None:
        """The Samsung TV this box is plugged into, if Fling knows it."""
        box = self._box()
        if not box:
            return None
        pref = self._pref()
        if pref == "off":
            return None
        cands = self.candidates()
        if pref:
            return next((c for c in cands if pref in (c.get("ip"), c.get("mac"))), None)
        vendor = self._cec.get(box.get("ip") or "")
        if vendor is not None and vendor != SAMSUNG_CEC_VENDOR:
            return None                       # the box's CEC says: not a Samsung TV
        alive = [c for c in cands if self.s.online.get(c["ip"]) is not False
                 and self._reach.get(c["ip"]) is not False]
        if len(alive) > 1:                    # still unsure: the ones that did answer
            alive = [c for c in alive if self._reach.get(c["ip"])] or alive
        if len(alive) > 1:                    # …then the ones on this network's TV list
            here = {d.get("ip") for d in self.s.devices}
            alive = [c for c in alive if c["ip"] in here] or alive
        if self._tv and any(c["ip"] == self._tv["ip"] for c in alive):
            return self._tv                   # keep the one that answered
        return alive[0] if len(alive) == 1 else None

    def active(self) -> bool:
        """The panel shows this TV's volume (a fresh level is known)."""
        t = self.tv()
        return bool(t and self._tv and t["ip"] == self._tv["ip"] and self.level is not None
                    and time.monotonic() - self._read_at < _STALE)

    def volume(self) -> dict:
        return {"level": self.level or 0, "max": 100, "muted": self.muted, "tv": (self._tv or {}).get("name")}

    # ---- reading the level
    def _reset(self):
        self.level, self.want, self._tv = None, None, None
        self._stepping = False

    def _tick(self):
        box = self._box()
        if box and self.s.adb_ok():
            self._probe_cec(box.get("ip") or "")
        self._probe_reach()
        t = self.tv()
        if not t and box and self._cec.get(box.get("ip") or "") == SAMSUNG_CEC_VENDOR and self._pref() != "off":
            self._discover()          # the box sits on a Samsung Fling has no address for (yet)
        if not t:
            if self._tv is not None:
                self._reset()
                self.s.changed.emit()
            return
        visible = getattr(self.s, "panel_visible", None)
        # the panel closed and the TV not answering (off): a look every 30 s, not every 2.5 s
        unknown = self.level is None and time.monotonic() - self._miss_at > 30
        if self._stepping or unknown or (visible and visible()):
            self._read(t)
            # the box's own volume rarely changes (Fling updates it when it sets it): an ADB
            # read every 8 s, not on every 2.5 s tick (each read is an `adb shell` on the box)
            if box and self.s.adb_ok() and self.box_want is None and time.monotonic() - self._box_at > 8:
                self._read_box(box.get("ip") or "")
        # The panel is open: have the TV's remote channel ready before the first press (the
        # TV can take seconds to answer). Only for a TV that already allowed Fling — never a
        # new "Allow?" on its screen — and not more often than every 30 s.
        if visible and visible() and self.level is not None and self.remote.state in ("off", "error") \
                and self._has_token(t) and time.monotonic() - getattr(self, "_warm_at", -1e9) > 30:
            self._warm_at = time.monotonic()
            self._ensure_remote(t)

    def _has_token(self, t) -> bool:
        tokens = (self.s.conf.get("samsung") or {}).get("tokens") or {}
        return bool(tokens.get(t.get("mac") or "") or tokens.get(t.get("ip") or ""))

    # ---- the box's own volume
    def box_volume(self) -> dict | None:
        """{"level", "max"} of the box itself: over ADB (the music stream), else what the box
        reports over the remote session."""
        if self.box_level is not None and self.box_max and time.monotonic() - self._box_at < _STALE:
            return {"level": self.box_level, "max": self.box_max}
        v = self.s.tv_volume if self.s.tv_paired else None
        if v and v.get("max"):
            return {"level": int(v.get("level") or 0), "max": int(v["max"])}
        return None

    def _read_box(self, ip):
        if self._box_busy or not ip:
            return
        self._box_busy = True
        F = self._F()

        def work():
            r = F.adb_cmd(ip, ["shell", "cmd", "media_session", "volume", "--stream", "3", "--get"], timeout=8)
            m = re.search(r"volume is (\d+) in range \[0\.\.(\d+)\]", r.stdout or "")
            return (int(m.group(1)), int(m.group(2))) if m else None

        def done(res):
            self._box_busy = False
            if isinstance(res, tuple) and self.box_want is None:
                changed = res != (self.box_level, self.box_max)
                self.box_level, self.box_max = res
                self._box_at = time.monotonic()
                if changed:
                    self.s.changed.emit()
        self.bridge.run(work, done)

    def set_box(self, level: int):
        """Set the box's own volume (debounced while the slider moves)."""
        self.box_want = max(0, min(int(self.box_max or 15), int(level)))
        self._box_timer.start()

    def _send_box(self):
        want, box = self.box_want, self._box()
        if want is None or not box:
            self.box_want = None
            return
        ip = box.get("ip") or ""
        if self.s.adb_ok():
            F = self._F()

            def level():
                r = F.adb_cmd(ip, ["shell", "cmd", "media_session", "volume", "--stream", "3", "--get"], timeout=8)
                m = re.search(r"volume is (\d+) in range \[0\.\.(\d+)\]", r.stdout or "")
                return int(m.group(1)) if m else None

            def work():
                # Android 14 ignores `media_session volume --set` (and `cmd audio set-volume`) from
                # the shell: step with the volume keys and read the level back, as a remote would.
                # (The box's own keys stay on the box: its CEC volume forwarding is off.)
                cur = level()
                for _ in range(3):
                    if cur is None or cur == want:
                        break
                    code = "24" if want > cur else "25"
                    F.adb_cmd(ip, ["shell", "input", "keyevent", *[code] * min(30, abs(want - cur))], timeout=15)
                    time.sleep(0.3)
                    cur = level()
                return cur

            def done(cur):
                if self.box_want == want:
                    got = cur if isinstance(cur, int) else want
                    self.box_level, self.box_want, self._box_at = got, None, time.monotonic()
                    self.s.changed.emit()
            self.bridge.run(work, done)
        elif self.s.tv_paired:
            self.s.set_tv_volume(want)            # over the remote session
            self.box_want = None

    def _discover(self):
        """The box's CEC says Samsung but no known Samsung answers (its address was never
        saved, or it changed): look for Samsung TVs on the network (SSDP) and remember those
        that already allowed Fling (a token by MAC or IP). At most every 5 minutes."""
        if self._disc_busy or time.monotonic() - self._disc_at < 300:
            return
        self._disc_busy = True

        def done(res):
            self._disc_busy = False
            self._disc_at = time.monotonic()
            if not isinstance(res, list):
                return
            sam = self.s.conf.setdefault("samsung", {})
            tokens = sam.get("tokens") or {}
            tvs = sam.setdefault("tvs", [])
            added = False
            for tv in res:
                ip, mac = tv.get("ip") or "", tv.get("mac") or ""
                if not ip or not (tokens.get(mac) or tokens.get(ip)):
                    continue                  # never allowed Fling: it would ask "Allow?" — not now
                old = next((x for x in tvs if (mac and x.get("mac") == mac) or x.get("ip") == ip), None)
                if old is None:
                    tvs.append(dict(tv)); added = True
                elif old.get("ip") != ip:
                    old.update(tv); added = True
            if added:
                self._F().save_conf(self.s.conf)
                self._reach, self._reach_at = {}, 0.0
                print("tv audio: found the Samsung behind the box", flush=True)
                self._tick()
        tokens = dict((self.s.conf.get("samsung") or {}).get("tokens") or {})
        near = (self._box() or {}).get("ip") or ""
        self.bridge.run(lambda: find_allowed_samsungs(tokens, near), done)

    def _probe_reach(self):
        """Which known Samsung TVs answer right now (another room / network: no)."""
        if (self._reach_busy or not self._box() or self._pref() == "off"
                or time.monotonic() - self._reach_at < (60 if self._reach else 10)):
            return
        ips = [c["ip"] for c in self.candidates()]
        # No known Samsung: nothing to look at. (An empty answer used to start the next look at
        # once from done() — thousands of threads a second while a box was chosen.)
        # One known TV that answered needs no look; one that didn't is looked at again (a minute
        # apart) — else a TV off at the first look stayed "away" until Fling restarted.
        if not ips or (len(ips) < 2 and all(self._reach.get(ip) for ip in ips)):
            return
        self._reach_busy = True

        def work():
            out = {}
            for ip in ips:
                try:
                    read_volume(ip)
                    out[ip] = True
                except Exception:
                    out[ip] = False
            return out

        def done(res):
            self._reach_busy = False
            self._reach_at = time.monotonic()
            if isinstance(res, dict):
                if any(v and not self._reach.get(ip) for ip, v in res.items()):
                    self._miss_at = 0.0           # a TV answered just now: read its level at once
                self._reach = res
                self._tick()
        self.bridge.run(work, done)

    def _probe_cec(self, ip):
        if not ip or ip in self._cec or ip in self._cec_busy:
            return
        self._cec_busy.add(ip)
        F = self._F()

        def work():
            r = F.adb_cmd(ip, ["shell", "dumpsys hdmi_control | grep -m4 logical_address"], timeout=8)
            return cec_tv_vendor(r.stdout) if r.returncode == 0 else None

        def done(v):
            self._cec_busy.discard(ip)
            self._cec[ip] = v if isinstance(v, int) else None
            if isinstance(v, int) and v != SAMSUNG_CEC_VENDOR and not self._pref():
                self._reset()
                self.s.changed.emit()
        self.bridge.run(work, done)

    def _read(self, t, then=None):
        if self._reading:
            if then:                              # a poll is out: ask again right after it
                QTimer.singleShot(150, lambda: self._read(t, then))
            return
        self._reading = True
        ip = t["ip"]

        def done(res):
            self._reading = False
            if isinstance(res, Exception):
                self._miss_at = time.monotonic()
                if self._tv and self._tv["ip"] == ip and time.monotonic() - self._read_at > _STALE:
                    self.level = None             # the TV is off / away: back to the box's volume
                    self.s.changed.emit()
                if then:
                    then(None)
                return
            level, muted = res
            changed = (level, muted) != (self.level, self.muted) or not self._tv or self._tv["ip"] != ip
            self._tv, self.level, self.muted, self._read_at = t, level, muted, time.monotonic()
            if changed:
                self.s.changed.emit()
            if then:
                then(level)
        self.bridge.run(lambda: read_volume(ip), done)

    # ---- the network remote
    def _ensure_remote(self, t) -> bool:
        r = self.remote
        if r.state == "ready" and r.tv and r.tv.get("ip") == t["ip"]:
            return True
        if r.state not in ("connecting", "waiting") or not r.tv or r.tv.get("ip") != t["ip"]:
            r.connect_to(t)
        return False

    def _on_remote(self, st):
        print(f"tv audio: samsung remote {st}", flush=True)
        if st == "ready":
            self._retried = False
            keys, self._pending = self._pending, []
            for k in keys:
                self.remote.key(k)
            if keys:
                QTimer.singleShot(500, lambda: self._tv and self._read(self._tv))
        elif st == "waiting":
            self.s._set(last_error="Нажмите «Разрешить» на экране ТВ")
        elif st == "error" and self._pending and not getattr(self, "_retried", False) and self._tv:
            # The TV's remote channel times out now and then (several clients on it, a busy
            # TV while a video plays): try once more and keep the presses.
            self._retried = True
            t = self._tv
            QTimer.singleShot(700, lambda: self.remote.connect_to(t))
        elif st in ("denied", "error") and self._pending:
            self._pending = []
            self._retried = False
            self.s._set(last_error="Громкость телевизора: ТВ Samsung не ответил по сети.")

    def key(self, code: int) -> bool:
        """Volume − / + / mute for the TV behind the box. False: not for us (use the box)."""
        name = _KEYS.get(int(code))
        t = self.tv()
        if not name or not t:
            return False
        self.want = None
        self._stepping = False
        if self._ensure_remote(t):
            before = self.level
            self.remote.key(name)

            def check(level):
                # The channel can look open while the TV has dropped it (seen while a video
                # plays): nothing moved → connect again and repeat this press once.
                if (name != "KEY_MUTE" and level is not None and before is not None and level == before
                        and not (name == "KEY_VOLUP" and level >= 100) and not (name == "KEY_VOLDOWN" and level <= 0)
                        and not self._pending):
                    print("tv audio: a press did nothing, reconnecting", flush=True)
                    self._pending.append(name)
                    self.remote.connect_to(t)
            QTimer.singleShot(600, lambda: self._read(t, check))
        elif len(self._pending) < 10:
            self._pending.append(name)
        return True

    def set_level(self, target: int):
        """Walk the TV's volume to `target` (0–100), a step at a time with read-back."""
        t = self.tv()
        if not t:
            return
        self.want = max(0, min(100, int(target)))
        self._steps_left = 2 * abs(self.want - (self.level or 0)) + 6
        if self._stepping or getattr(self, "_direct_busy", False):
            return                              # the running set picks up the newest `want`
        # UPnP SetVolume first: the level at once, no stream of remote keys (a long walk of
        # KEY_VOLDOWN could stall, and a stray key opens apps in the TV's menu). Keys only
        # when the TV refuses it.
        self._direct_busy = True
        want, ip = self.want, t["ip"]

        def done(ok):
            self._direct_busy = False
            if ok is True:
                self.level, self._read_at = want, time.monotonic()
                if self.want == want:
                    self.want = None
                    self.s.changed.emit()
                else:                           # the slider moved on meanwhile
                    self.set_level(self.want)
                return
            if self.want is not None and not self._stepping:
                self._stepping = True
                self._step(t)
        self.bridge.run(lambda: set_volume_direct(ip, want), done)

    def _step(self, t):
        if not self._stepping or self.want is None:
            self._stepping = False
            return
        if not self._ensure_remote(t):
            self._steps_left -= 1
            if self._steps_left <= 0 or self.remote.state in ("denied", "error"):
                self._stepping, self.want = False, None
                self.s.changed.emit()
                return
            QTimer.singleShot(400, lambda: self._step(t))
            return

        def got(level):
            if not self._stepping or self.want is None:
                return
            self._steps_left -= 1
            if level is None or level == self.want or self._steps_left <= 0:
                self._stepping, self.want = False, None
                self.s.changed.emit()
                return
            self.remote.key("KEY_VOLUP" if self.want > level else "KEY_VOLDOWN")
            QTimer.singleShot(_STEP_MS, lambda: self._step(t))
        self._read(t, got)
