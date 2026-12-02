# SPDX-License-Identifier: MIT
"""The TV behind an Android TV box: its own volume (0–100), not the box's 15 steps.

A box (Xiaomi Mi TV Stick and the like) plugged into a TV keeps its own volume at the top
and the TV does the real volume. Which TV it is, the box's HDMI-CEC tells: the TV's vendor id
(`dumpsys hdmi_control`, logical address 0) → a kind (Samsung, LG webOS, Philips, Panasonic
Viera, Sony and other UPnP renderers…). Then, by kind:

  samsung  Samsung TVs acknowledge CEC <User Control Pressed> Volume Up and do nothing, and
           refuse <Set Audio Volume Level> — so when Flingport already knows that Samsung (it was
           paired once, the token is in fling.json) the volume goes to the TV directly:
             - the level and mute are read over UPnP (RenderingControl GetVolume / GetMute,
               port 9197) — the TV's own 0–100, the number it shows on screen;
             - a slider move is UPnP SetVolume first; when the TV refuses it (some inputs), the
               TV's own remote keys over its network remote (KEY_VOLUP / KEY_VOLDOWN), walked
               step by step with read-back (quick key bursts get dropped).
  others   fling_nettv's volume backends (webOS, Philips, Viera, Roku, plain UPnP): a backend
           that reads gives the TV slider; one that sets moves it directly, else keys with
           read-back; one that can't read (Roku) leaves only − / mute / + for the TV and the
           box's own slider.
  CEC      the last resort, and only when the person picks it in Settings ("HDMI-CEC"): the
           box's HDMI-CEC volume forwarding is turned on and − / + go to the box, which passes
           them to the TV. No level over CEC, so no slider at all. Never offered behind a Samsung
           (it ignores CEC volume, and the forwarding breaks the box's own volume). Flingport never
           turns it on by itself, and whether a box forwards is read from the box, not guessed
           from a level that doesn't move.

Which TV: chosen in Settings → Remote ("The TV behind the box"), or automatically — the TVs
Flingport knows of the CEC's kind (plus, for UPnP / unknown makers, the media renderers in the
box's /24) and exactly one of them answers.
"""
from __future__ import annotations

import queue
import re
import threading
import time
import urllib.request

from PyQt6.QtCore import QObject, QTimer

import fling_nettv as NT
import fling_samsung as SV

_RC = "urn:schemas-upnp-org:service:RenderingControl:1"
_RC_PORT = 9197
_RC_PATH = "/upnp/control/RenderingControl1"
SAMSUNG_CEC_VENDOR = 0x0000F0
_KEYS = {24: "KEY_VOLUP", 25: "KEY_VOLDOWN", 164: "KEY_MUTE"}
_STEP_MS = 300                # one volume step: the TV drops keys sent faster than this
# Holding a volume key (Samsung network remote "Press" … "Release"): measured on a Samsung TV (2018) behind a
# box, 1 s held = 13 steps, 2 s = 31 → ~18 steps/s after ~0.28 s. Held for 85 % of a long way, the
# rest exact; a move of up to _HOLD_FROM steps stays single presses.
_HOLD_FROM = 4
_HOLD_RATE = 18.0
_HOLD_DELAY_MS = 280
_HOLD_SHARE = 0.85
_SETTLE_MS = 450
_POLL_MS = 2500               # the level while the panel is open
_STALE = 12.0                 # s: a level older than this no longer counts
_SHOWN = 600.0                # s: the slider stays with the last level this long (the panel opens at
                              #    its final layout; a fresh read updates the number, not the rows)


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
    """A Samsung calls itself "[TV] Samsung Q80 (55)": show "Samsung Q80 (55)"."""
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
    """Samsung TVs on the network that already allowed Flingport (a token by MAC or IP): SSDP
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
            m = re.search(r"vendor_id: (0x[0-9a-fA-F]+|\d+)", line)
            if m:
                v = m.group(1)
                v = int(v, 16) if v.lower().startswith("0x") else int(v)
                return v if 0 < v < 0xFFFFFF else None    # 0 / 0xFFFFFF: the TV gave none
    return None


def cec_tv_name(dumpsys: str) -> str:
    """The name the TV gives itself over CEC (its OSD name), "" when none."""
    for line in (dumpsys or "").splitlines():
        if "logical_address: 0x00" in line:
            m = re.search(r"display_name: (.*?)(?:\s+\w+: |$)", line)
            if m:
                return m.group(1).strip()
    return ""


# CEC vendor id → the kind of network volume for that maker (fling_nettv's vendor_kind when it
# has one). Makers with no own backend here ("upnp") are reached as UPnP media renderers.
_VENDOR_KINDS = {
    SAMSUNG_CEC_VENDOR: "samsung",
    0x00E091: "webos",        # LG
    0x00903E: "philips",
    0x008045: "viera",        # Panasonic
    0x080046: "upnp",         # Sony
    0x08001F: "upnp",         # Sharp
    0x534850: "upnp",         # Sharp
    0x000039: "upnp",         # Toshiba
    0x000CE7: "upnp",         # Toshiba
    0x6B746D: "upnp",         # Vizio
}


def vendor_kind(vendor: int | None) -> str | None:
    """"samsung", "webos", "philips", "viera", "upnp"… for a CEC vendor id; None: not known."""
    if vendor is None:
        return None
    if int(vendor) == SAMSUNG_CEC_VENDOR:
        return "samsung"                  # whatever fling_nettv says: the Samsung path is this file's
    fn = getattr(NT, "vendor_kind", None)
    if fn is not None:
        try:
            k = fn(int(vendor))
            if k:
                return k
        except Exception:
            pass
    return _VENDOR_KINDS.get(int(vendor))


class _SamsungBackend:
    """The Samsung path as a volume backend: UPnP read / SetVolume (the keys go over the TV's
    network remote, which lives on TvAudio: the warm channel, the retries)."""
    kind = "samsung"
    can_read = True
    can_set = True

    @staticmethod
    def read(tv, conf):
        try:
            return read_volume(tv["ip"])
        except Exception:
            return None

    @staticmethod
    def set(tv, conf, level):
        return set_volume_direct(tv["ip"], level)

    @staticmethod
    def key(tv, conf, code):
        return False                      # TvAudio sends Samsung keys itself


SAMSUNG = _SamsungBackend()


def backend(kind: str | None):
    """The volume backend for a TV of this kind, or None (no network way to its volume)."""
    if kind == "samsung":
        return SAMSUNG
    fn = getattr(NT, "volume_backend", None)
    if not kind or fn is None:
        return None
    try:
        return fn(kind)
    except Exception:
        return None


def known_tvs(devices, conf: dict) -> list[dict]:
    """TVs Flingport knows and may drive without a new "Allow?" on their screen: Samsungs with a
    permission token, LGs with a key, Philips / Panasonic / Roku (no permission needed)."""
    sam = conf.get("samsung") or {}
    tokens = sam.get("tokens") or {}
    keys = sam.get("webos_keys") or {}
    seen, out = set(), []
    for d in list(devices) + list(sam.get("tvs") or []):
        ip = d.get("ip") or ""
        kind = d.get("kind", "samsung")
        if not ip or ip in seen:
            continue
        if kind == "samsung":
            if not (tokens.get(d.get("mac") or "") or tokens.get(ip)):
                continue
        elif kind == "webos":
            if not (keys.get(d.get("mac") or "") or keys.get(ip)):
                continue
        elif kind not in ("philips", "viera", "roku"):
            continue
        seen.add(ip)
        out.append(dict(d, kind=kind))
    return out


def fitting(cands: list[dict], kind: str | None, vendor: int | None) -> list[dict]:
    """The candidates that can be the TV the box's CEC names. Vendor not read (no ADB): the
    Samsungs, as before (another maker only when chosen in Settings). A known maker: its kind;
    "upnp" or a maker with no kind: Roku TVs (made by many makers) and the media renderers
    found next to the box."""
    if vendor is None:
        return [c for c in cands if c["kind"] == "samsung"]
    if kind in (None, "upnp"):
        return [c for c in cands if c["kind"] in ("roku", "upnp")]
    return [c for c in cands if c["kind"] == kind]


def pick(alive: list[dict], reach: dict, here: set, current: dict | None) -> dict | None:
    """Of the candidates still possible, the one TV — or None when it isn't clear which."""
    if len(alive) > 1:                    # still unsure: the ones that did answer
        alive = [c for c in alive if reach.get(c["ip"])] or alive
    if len(alive) > 1:                    # …then the ones on this network's TV list
        alive = [c for c in alive if c["ip"] in here] or alive
    if current and any(c["ip"] == current["ip"] for c in alive):
        return current                    # keep the one that answered
    return alive[0] if len(alive) == 1 else None


def walk(be, tv: dict, conf: dict, want, sleep=time.sleep) -> tuple[int | None, int | None]:
    """Blocking: take a non-Samsung TV's volume to want() (re-read each step: the slider may
    move on). SetVolume when the backend has it, else keys with read-back.
    Returns (the level reached or None, the target it was for)."""
    w = want()
    if w is None:
        return None, None
    if be.can_set:
        for _ in range(4):
            if not be.set(tv, conf, w):
                break
            if want() == w:
                r = be.read(tv, conf) if be.can_read else None
                return (r[0] if r else w), w
            w = want()
            if w is None:
                return None, None
    if not be.can_read:
        return None, w
    r = be.read(tv, conf)
    n = 2 * abs(w - r[0]) + 6 if r else 0
    while r and n > 0:
        w = want()
        if w is None or r[0] == w:
            break
        if not be.key(tv, conf, 24 if w > r[0] else 25):
            break
        sleep(0.3)
        r = be.read(tv, conf)
        n -= 1
    return (r[0] if r else None), w


def cec_audio_system(dumpsys: str) -> dict | None:
    """The AV receiver or soundbar on the box's HDMI-CEC bus (logical address 5), as the box
    sees it: {"name", "vendor", "active"} — active: the sound goes through it (CEC "system
    audio"), so the volume that counts is its own. None: there is none."""
    found = None
    for line in (dumpsys or "").splitlines():
        if "logical_address: 0x05" in line:
            name = re.search(r"display_name: (.*?)(?:\s+\w+: |$)", line)
            vendor = re.search(r"vendor_id: (0x[0-9a-fA-F]+|\d+)", line)
            v = vendor.group(1) if vendor else ""
            found = {"name": re.sub(r"[^\w .+()\-]", "", name.group(1)).strip()[:40] if name else "",
                     "vendor": (int(v, 16) if v.lower().startswith("0x") else int(v)) if v else None}
    if found is None:
        return None
    m = re.search(r"mSystemAudioActivated: (\w+)", dumpsys or "")
    found["active"] = bool(m and m.group(1).lower() == "true")
    return found


def cec_offered(vendor: int | None, audio_system: bool = False) -> bool:
    """"HDMI-CEC" can be chosen for this box's volume. With an AV receiver or soundbar on the bus
    always: over CEC the volume keys go to it, whatever the TV. Otherwise for any TV but a
    Samsung (it acknowledges CEC volume and does nothing, and the forwarding breaks the box's
    own volume); a maker the box couldn't name is not held against the TV."""
    if audio_system:
        return True
    return vendor is None or (int(vendor) != SAMSUNG_CEC_VENDOR and vendor_kind(vendor) != "samsung")


def cec_forwarding(adb) -> bool | None:
    """Does the box pass its volume keys to the TV over HDMI-CEC right now? The box's own
    setting (Android 12+: `cec_setting`, older: the global setting); None when it doesn't say."""
    try:
        r = adb(["shell", "cmd", "hdmi_control", "cec_setting", "get", "volume_control_enabled"])
        m = re.search(r"volume_control_enabled\s*=\s*(\d)", r.stdout or "")
        if m:
            if m.group(1) != "1":
                return False
            # the setting stays "1" with HDMI-CEC itself switched off: nothing is forwarded then
            on = re.search(r"hdmi_cec_enabled\s*=\s*(\d)",
                           adb(["shell", "cmd", "hdmi_control", "cec_setting", "get", "hdmi_cec_enabled"]).stdout or "")
            return not (on and on.group(1) == "0")
        v = (adb(["shell", "settings", "get", "global", "hdmi_control_volume_control_enabled"]).stdout or "").strip()
        if v not in ("0", "1"):
            return None
        master = (adb(["shell", "settings", "get", "global", "hdmi_control_enabled"]).stdout or "").strip()
        return v == "1" and master != "0"
    except Exception:
        return None


def enable_cec_volume(adb) -> bool:
    """The box passes its volume keys to the TV over HDMI-CEC. `adb(args)` → CompletedProcess.
    Android 12+ has `cec_setting`; older ones the global setting."""
    def ok(r):
        text = ((r.stdout or "") + (getattr(r, "stderr", "") or "")).lower()
        return r.returncode == 0 and not re.search(r"unknown|error|exception|invalid|not found", text)
    try:
        if ok(adb(["shell", "cmd", "hdmi_control", "cec_setting", "set", "volume_control_enabled", "1"])):
            return True
        return ok(adb(["shell", "settings", "put", "global", "hdmi_control_volume_control_enabled", "1"]))
    except Exception:
        return False


def disable_cec_volume(adb) -> bool:
    """Back to the box keeping its volume keys (what Flingport turned on, Settings → Off)."""
    try:
        a = adb(["shell", "cmd", "hdmi_control", "cec_setting", "set", "volume_control_enabled", "0"])
        b = adb(["shell", "settings", "put", "global", "hdmi_control_volume_control_enabled", "0"])
        return a.returncode == 0 or b.returncode == 0
    except Exception:
        return False


def _ssdp_renderers(near_ip: str, timeout: float = 2.5) -> list[str]:
    """Addresses in the box's /24 that answer an SSDP search for media renderers."""
    import socket
    base = near_ip.rsplit(".", 1)[0] + "."
    msg = ('M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: "ssdp:discover"\r\nMX: 2\r\n'
           'ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n').encode()
    out: list[str] = []
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    try:
        s.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 2)
        s.settimeout(0.4)
        for _ in range(2):
            s.sendto(msg, ("239.255.255.250", 1900))
        end = time.time() + timeout
        while time.time() < end and len(out) < 64:
            try:
                _data, addr = s.recvfrom(65535)
            except socket.timeout:
                continue
            if addr[0].startswith(base) and addr[0] not in out:
                out.append(addr[0])
    except OSError:
        pass
    finally:
        s.close()
    return out


def find_renderers(near_ip: str, skip=(), extra=(), ssdp=None) -> list[dict]:
    """Media renderers next to the box whose RenderingControl answers (fling_nettv's
    upnp_renderer): {ip, kind: "upnp", control, max}."""
    fn = getattr(NT, "upnp_renderer", None)
    if fn is None or not near_ip:
        return []
    from concurrent.futures import ThreadPoolExecutor
    base = near_ip.rsplit(".", 1)[0] + "."
    ips = [ip for ip in dict.fromkeys(list((ssdp or _ssdp_renderers)(near_ip)) + [e for e in extra if e.startswith(base)])
           if ip != near_ip and ip not in skip]
    if not ips:
        return []

    def one(ip):
        try:
            return fn(ip)
        except Exception:
            return None
    with ThreadPoolExecutor(min(8, len(ips))) as ex:
        got = list(ex.map(one, ips))
    return [dict(r, ip=ip, kind="upnp") for ip, r in zip(ips, got) if isinstance(r, dict) and r.get("control")]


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
        # other makers: media renderers next to the box, the CEC forwarding fallback
        self._renderers: list[dict] = []      # UPnP renderers found in the box's /24
        self._scan_at = -1e9
        self._scan_busy = False
        self._scanned: set[str] = set()       # box ips whose neighbourhood was looked at
        self._cec_name: dict[str, str] = {}   # box ip → the TV's CEC name
        self._fwd: dict[str, bool | None] = {}    # box ip → it forwards its volume keys over CEC (as the box says)
        self._avr: dict[str, dict | None] = {}    # box ip → the AV receiver / soundbar on its CEC bus
        self._cec_at: dict[str, float] = {}       # box ip → when its CEC was last read (again every minute)
        self._fwd_gen: dict[str, int] = {}        # box ip → bumped by every change Flingport makes to its forwarding
        self._net_busy = False
        self._q: queue.Queue | None = None    # one worker: a TV's keys go out in order
        # the box's own volume (its 15 or so steps), shown under the TV's
        self.box_level: int | None = None
        self.box_max: int | None = None
        self.box_want: int | None = None
        self._box_at = 0.0
        self._box_busy = False
        self._box_sending = False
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
        """TVs Flingport knows and may use (a Samsung's token, an LG's key, …), every kind, and
        the media renderers found next to the box."""
        out = known_tvs(self.s.devices, self.s.conf)
        seen = {c["ip"] for c in out}
        return out + [dict(r) for r in self._renderers if r["ip"] not in seen]

    def _vendor(self) -> int | None:
        return self._cec.get((self._box() or {}).get("ip") or "")

    def audio_system(self) -> dict | None:
        """The AV receiver / soundbar the box sees on HDMI-CEC ({"name", "vendor", "active"}), or None."""
        return self._avr.get((self._box() or {}).get("ip") or "")

    def cec_offered(self) -> bool:
        return bool(self._box()) and cec_offered(self._vendor(), bool(self.audio_system()))

    def _fitting(self) -> list[dict]:
        """The candidates of the kind the box's CEC names, with a volume backend to use."""
        v = self._vendor()
        return [c for c in fitting(self.candidates(), vendor_kind(v), v) if backend(c["kind"]) is not None]

    def _nconf(self) -> dict:
        return self.s.conf.setdefault("samsung", {})

    def _mine(self, create=False) -> dict:
        import fling_remote as R
        if create:
            return self.s.conf.setdefault("tv_prefs", {}).setdefault(R.tv_id(self.s), {})
        return (self.s.conf.get("tv_prefs") or {}).get(R.tv_id(self.s)) or {}

    def cec_on(self) -> bool:
        """This box passes its − / + to the TV over HDMI-CEC: what the box itself says; until it
        has been asked, what Flingport last set."""
        box = self._box()
        if not box:
            return False
        fwd = self._fwd.get(box.get("ip") or "")
        return fwd if fwd is not None else self._mine().get("cec_volume") == "on"

    def mode(self) -> str | None:
        """How − / + reach the TV behind the box: "net" (a level: the TV slider), "keys" (over
        the network, no level), "cec" (the box forwards them), "off", None (the box's own)."""
        if not self._box():
            return None
        if self._pref() == "off":
            return "off"
        t = self.tv()
        if t:
            be = backend(t["kind"])
            return "net" if be is not None and be.can_read else "keys"
        return "cec" if self.cec_on() else None

    def keys_only(self) -> bool:
        """The TV gets − / mute / + but reports no level: no TV slider (the keys instead)."""
        return self.mode() in ("keys", "cec")

    def _box(self) -> dict | None:
        d = self.s.device
        return d if d and not SV.is_sv(d) else None

    def _pref(self):
        import fling_remote as R
        box = self._box()
        return ((self.s.conf.get("tv_prefs") or {}).get(R.tv_id(self.s)) or {}).get("audio_tv") if box else None

    def set_pref(self, value: str | None):
        """None = automatic (the TV over the network, else the box's own volume), "off" = the
        box's own volume, "cec" = the box passes − / + to the TV over HDMI-CEC, else the TV's ip."""
        import fling_remote as R
        mine = self.s.conf.setdefault("tv_prefs", {}).setdefault(R.tv_id(self.s), {})
        ours = mine.get("cec_volume") == "on"     # forwarding Flingport turned on itself
        if value is None:
            mine.pop("audio_tv", None)
        else:
            mine["audio_tv"] = value
        if value == "cec":
            self._cec_set(True)
        elif ours or (value == "off" and self.cec_on()):
            self._cec_set(False)                  # the box's − / + its own again
        else:
            mine.pop("cec_volume", None)
        self._F().save_conf(self.s.conf)
        self._reset()
        self._tick()
        self.s.changed.emit()

    def tv(self) -> dict | None:
        """The Samsung TV this box is plugged into, if Flingport knows it."""
        box = self._box()
        if not box:
            return None
        pref = self._pref()
        if pref in ("off", "cec"):
            return None
        if pref:
            return next((c for c in self.candidates() if pref in (c.get("ip"), c.get("mac"))
                         and backend(c["kind"]) is not None), None)
        # the box's CEC names the maker: only TVs of that kind (a Samsung box: only Samsungs)
        alive = [c for c in self._fitting() if self.s.online.get(c["ip"]) is not False
                 and self._reach.get(c["ip"]) is not False]
        return pick(alive, self._reach, {d.get("ip") for d in self.s.devices}, self._tv)

    def active(self) -> bool:
        """The panel shows this TV's volume (a fresh level is known)."""
        t = self.tv()
        return bool(t and self._tv and t["ip"] == self._tv["ip"] and self.level is not None
                    and time.monotonic() - self._read_at < _SHOWN)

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
        if not t and box and self._cec.get(box.get("ip") or "") == SAMSUNG_CEC_VENDOR and self._pref() not in ("off", "cec"):
            self._discover()          # the box sits on a Samsung Flingport has no address for (yet)
        if not t and box and self._pref() is None:
            vendor = self._cec.get(box.get("ip") or "")
            if vendor is not None and vendor_kind(vendor) in (None, "upnp"):
                self._scan(box.get("ip") or "")   # a Sony & co: a UPnP renderer next to the box?
        if not t:
            if self._tv is not None:
                self._reset()
                self.s.changed.emit()
            return
        visible = getattr(self.s, "panel_visible", None)
        be = backend(t["kind"])
        if be is None or not be.can_read:
            # a TV that takes keys but tells no level (Roku): only the box's own slider to read
            if box and visible and visible() and self.s.adb_ok() and self.box_want is None \
                    and time.monotonic() - self._box_at > 8:
                self._read_box(box.get("ip") or "")
            return
        # the panel closed and the TV not answering (off): a look every 30 s, not every 2.5 s
        unknown = self.level is None and time.monotonic() - self._miss_at > 30
        if self._stepping or unknown or (visible and visible()):
            self._read(t)
            # the box's own volume rarely changes (Flingport updates it when it sets it): an ADB
            # read every 8 s, not on every 2.5 s tick (each read is an `adb shell` on the box)
            if box and self.s.adb_ok() and self.box_want is None and time.monotonic() - self._box_at > 8:
                self._read_box(box.get("ip") or "")
        # The panel is open: have the TV's remote channel ready before the first press (the
        # TV can take seconds to answer). Only for a TV that already allowed Flingport — never a
        # new "Allow?" on its screen — and not more often than every 30 s.
        if visible and visible() and self.level is not None and self.remote.state in ("off", "error") \
                and t["kind"] == "samsung" and self._has_token(t) and time.monotonic() - getattr(self, "_warm_at", -1e9) > 30:
            self._warm_at = time.monotonic()
            self._ensure_remote(t)

    def _has_token(self, t) -> bool:
        tokens = (self.s.conf.get("samsung") or {}).get("tokens") or {}
        return bool(tokens.get(t.get("mac") or "") or tokens.get(t.get("ip") or ""))

    # ---- the box's own volume
    def box_volume(self) -> dict | None:
        """{"level", "max"} of the box itself: over ADB (the music stream), else what the box
        reports over the remote session. None while the box forwards its volume keys to the TV
        over CEC: its keys move the TV then, not the box."""
        if self.cec_on():
            return None
        if self.box_level is not None and self.box_max and time.monotonic() - self._box_at < _SHOWN:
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
        if self._box_sending:                     # one walk at a time: two would add their keys up
            return
        if self.s.adb_ok():
            self._box_sending = True
            F = self._F()

            def level():
                r = F.adb_cmd(ip, ["shell", "cmd", "media_session", "volume", "--stream", "3", "--get"], timeout=8)
                m = re.search(r"volume is (\d+) in range \[0\.\.(\d+)\]", r.stdout or "")
                return int(m.group(1)) if m else None

            def work():
                # Android 14 ignores `media_session volume --set` (and `cmd audio set-volume`) from
                # the shell: step with the volume keys and read the level back, as a remote would.
                # (The box's own keys stay on the box: its CEC volume forwarding is off.)
                cur = first = level()
                for _ in range(3):
                    if cur is None or cur == want:
                        break
                    code = "24" if want > cur else "25"
                    F.adb_cmd(ip, ["shell", "input", "keyevent", *[code] * min(30, abs(want - cur))], timeout=15)
                    time.sleep(0.3)
                    cur = level()
                return cur, first

            def done(res):
                self._box_sending = False
                cur, first = res if isinstance(res, tuple) else (None, None)
                if self.box_want is not None and self.box_want != want:
                    self._box_timer.start()               # the slider moved meanwhile: its last value
                    return
                if isinstance(cur, int) and cur == first and want != cur:
                    # the keys went out and the level didn't move: the box forwards them after
                    # all (the setting changed on the box). Ask the box, don't guess.
                    self._cec.pop(ip, None)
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
        that already allowed Flingport (a token by MAC or IP). At most every 5 minutes."""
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
                    continue                  # never allowed Flingport: it would ask "Allow?" — not now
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
        if (self._reach_busy or not self._box() or self._pref() in ("off", "cec")
                or time.monotonic() - self._reach_at < (60 if self._reach else 10)):
            return
        cands = [c for c in self._fitting() if backend(c["kind"]).can_read]
        ips = [c["ip"] for c in cands]
        # No known Samsung: nothing to look at. (An empty answer used to start the next look at
        # once from done() — thousands of threads a second while a box was chosen.)
        # One known TV that answered needs no look; one that didn't is looked at again (a minute
        # apart) — else a TV off at the first look stayed "away" until Flingport restarted.
        if not ips or (len(ips) < 2 and all(self._reach.get(ip) for ip in ips)):
            return
        self._reach_busy = True

        def work():
            out = {}
            for c in cands:
                try:
                    self._read_blocking(c)
                    out[c["ip"]] = True
                except Exception:
                    out[c["ip"]] = False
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
        # the maker is read once; the forwarding setting and the receiver can change on the box
        # (its own Settings, a soundbar switched on): read again every minute
        if not ip or ip in self._cec_busy or (ip in self._cec and time.monotonic() - self._cec_at.get(ip, -1e9) < 60):
            return
        self._cec_busy.add(ip)
        F = self._F()
        gen = self._fwd_gen.get(ip, 0)

        def work():
            r = F.adb_cmd(ip, ["shell", "dumpsys hdmi_control | grep -E -m16 'logical_address|mSystemAudioActivated'"],
                          timeout=8)
            return (r.stdout or "") if r.returncode == 0 else "", cec_forwarding(lambda a: F.adb_cmd(ip, a, timeout=8))

        def done(res):
            self._cec_busy.discard(ip)
            text, fwd = res if isinstance(res, tuple) else ("", None)
            self._cec_at[ip] = time.monotonic()
            first = ip not in self._cec
            if not text and not first:
                return                            # the box didn't answer this time: keep what is known
            avr = cec_audio_system(text)
            if gen != self._fwd_gen.get(ip, 0):
                fwd = self._fwd.get(ip)           # Flingport changed the forwarding meanwhile: this read is older
            if fwd != self._fwd.get(ip) or avr != self._avr.get(ip):
                self._fwd[ip], self._avr[ip] = fwd, avr
                self.s.changed.emit()
            v = cec_tv_vendor(text)
            self._cec_name[ip] = cec_tv_name(text)
            self._cec[ip] = v if isinstance(v, int) else None
            if first and isinstance(v, int) and v != SAMSUNG_CEC_VENDOR and not self._pref():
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
        self.bridge.run(lambda: self._read_blocking(t), done)

    def _read_blocking(self, t):
        """(level, muted) of this TV, raising when it doesn't answer."""
        if t["kind"] == "samsung":
            return read_volume(t["ip"])
        r = backend(t["kind"]).read(t, self._nconf())
        if not r:
            raise OSError("no volume in the answer")
        return max(0, min(100, int(r[0]))), bool(r[1])

    # ---- other makers: renderers next to the box, CEC forwarding, the keys in order
    def _scan(self, near):
        """Media renderers in the box's /24 whose volume answers (Sony and other makers with
        no own backend). At most every 5 minutes."""
        if self._scan_busy or not near or time.monotonic() - self._scan_at < 300:
            return
        self._scan_busy = True
        skip = {c["ip"] for c in known_tvs(self.s.devices, self.s.conf)}
        extra = [d.get("ip") or "" for d in self.s.devices]
        names = {d.get("ip"): d.get("name") for d in self.s.devices if d.get("name")}

        def done(res):
            self._scan_busy = False
            self._scan_at = time.monotonic()
            self._scanned.add(near)
            if not isinstance(res, list):
                return
            found = [dict(r, name=r.get("name") or names.get(r["ip"]) or f"UPnP · {r['ip']}") for r in res]
            if [r["ip"] for r in found] != [r["ip"] for r in self._renderers]:
                self._renderers = found
                print(f"tv audio: {len(found)} media renderer(s) next to the box", flush=True)
                self.s.changed.emit()
            self._tick()
        self.bridge.run(lambda: find_renderers(near, skip, extra), done)

    def _cec_set(self, on: bool):
        """Turn the box's HDMI-CEC volume forwarding on (the person chose "HDMI-CEC") or off.
        Never behind a Samsung; without ADB nothing can be set and the choice is marked failed."""
        box = self._box()
        ip = (box or {}).get("ip") or ""
        mine = self._mine(create=True)
        if on and not cec_offered(self._cec.get(ip), bool(self._avr.get(ip))):
            mine["cec_volume"] = "failed"
            return
        if not ip or not self.s.adb_ok():
            mine["cec_volume"] = "failed" if on else "off"
            return
        F = self._F()
        self._fwd_gen[ip] = self._fwd_gen.get(ip, 0) + 1

        def done(ok):
            mine["cec_volume"] = ("on" if ok is True else "failed") if on else "off"
            if ok is True:
                self._fwd[ip] = on
                self._fwd_gen[ip] = self._fwd_gen.get(ip, 0) + 1
            if on and ok is True and mine.get("audio_tv") != "cec":
                self._cec_set(False)              # another choice was made while it was being switched on
                return
            F.save_conf(self.s.conf)
            print(f"tv audio: HDMI-CEC volume forwarding on the box: {mine['cec_volume']}", flush=True)
            self.s.changed.emit()
        fn = enable_cec_volume if on else disable_cec_volume
        self.bridge.run(lambda: fn(lambda a: F.adb_cmd(ip, a, timeout=8)), done)

    def _serial(self, work, cb):
        """Run `work` on the one worker (in order), `cb(result)` on the UI thread."""
        if self._q is None:
            self._q = queue.Queue()
            threading.Thread(target=self._serve, daemon=True).start()
        self._q.put((work, cb))

    def _serve(self):
        while True:
            work, cb = self._q.get()
            self.bridge.done.emit(cb, SV._safe(work))

    def _net_key(self, t, code) -> bool:
        be = backend(t["kind"])
        if be is None:
            return False
        self.want = None
        conf = self._nconf()

        def done(ok):
            if ok is not True:
                self.s._set(last_error="Громкость телевизора: ТВ не ответил по сети.")
            elif be.can_read:
                QTimer.singleShot(400, lambda: self._read(t))
        self._serial(lambda: be.key(t, conf, int(code)), done)
        return True

    def _net_set(self, t, target):
        be = backend(t["kind"])
        if be is None or not (be.can_set or be.can_read):
            return
        self.want = max(0, min(100, int(target)))
        if self._net_busy:
            return                                # the running walk picks up the newest `want`
        self._net_busy = True
        conf = self._nconf()

        def done(res):
            self._net_busy = False
            level, target = res if isinstance(res, tuple) else (None, None)
            if isinstance(level, int):
                self._tv, self.level, self._read_at = t, level, time.monotonic()
            if self.want is not None and target is not None and self.want != target:
                self._net_set(t, self.want)       # the slider moved on after the walk ended
                return
            self.want = None
            self.s.changed.emit()
        self._serial(lambda: walk(be, t, conf, lambda: self.want), done)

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
            return False                      # CEC forwarding: the box passes them on itself
        if t["kind"] != "samsung":
            return self._net_key(t, code)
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
        if t["kind"] != "samsung":
            self._net_set(t, target)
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
            code = "KEY_VOLUP" if self.want > level else "KEY_VOLDOWN"
            far = abs(self.want - level)
            if far > _HOLD_FROM:
                # a big move: hold the key like on the TV's own remote — the TV repeats it at its
                # own pace (~18 steps/s on a Samsung TV (2018) vs ~3/s for single presses, which it drops
                # when faster) — for about 85 % of the way, then exact presses with read-back
                ms = _HOLD_DELAY_MS + int(far * _HOLD_SHARE / _HOLD_RATE * 1000)
                self.remote.key(code, "Press")
                QTimer.singleShot(ms, lambda: (self.remote.key(code, "Release"),
                                               QTimer.singleShot(_SETTLE_MS, lambda: self._step(t))))
                return
            self.remote.key(code)
            QTimer.singleShot(_STEP_MS, lambda: self._step(t))
        self._read(t, got)
