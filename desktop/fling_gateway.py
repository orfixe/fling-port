# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
"""This computer as a gateway to the TVs at home, over Tailscale.

Tailscale on the TV is no longer needed: the computer at home already is on the tailnet and
on the TV's network, so Flingport forwards the TV's ports from the computer's tailnet address
to the TV. A phone or a laptop away from home adds the TV by the *computer's* Tailscale
address — and gets the remote, ADB (apps, files, LIVE) and Cast as if it were the TV.

  phone (tailnet) ──► 100.x.y.z:5555 (this PC) ──► 192.0.2.20:5555 (the TV, home network)

Rules that keep it safe and fast:
  * listens only on this computer's Tailscale IPv4 — never 0.0.0.0, never the home network
    or the internet; and accepts only tailnet addresses (100.64.0.0/10) as the other end;
  * Windows: SO_EXCLUSIVEADDRUSE, so no other program can take over a forwarded port;
  * TCP_NODELAY and keep-alive on both legs: a key press is a few bytes and goes at once;
  * every TV keeps its standard ports (ADB 5555, remote 6466/6467, Cast 8009, Samsung
    8001/8002/9197…), so Flingport elsewhere finds them by itself. Two TVs that need the same port
    can't share one computer address: the second one's clashing ports are reported, not taken.

Pure sockets and threads, no Qt: `Gateway` is driven by fling_app (start / apply / stop) and
read by the UI through `snapshot()`. The settings card and the tray item are at the bottom."""
from __future__ import annotations

import collections
import ipaddress
import json
import socket
import sys
import threading
import time

import fling_platform as P

F = None          # fling_app, set by fling_app right after the import

IS_WIN = sys.platform == "win32"

# What a TV of each kind listens on (service name → ports). The ADB port is the one Flingport
# last reached the TV on (wireless debugging may use another); the gateway still offers 5555.
KIND_PORTS = {
    "androidtv": (("ADB", 5555), ("Пульт", 6466), ("Пульт", 6467), ("Cast", 8009), ("Cast", 8008)),
    "chromecast": (("Cast", 8009), ("Cast", 8008)),
    "samsung": (("Пульт", 8001), ("Пульт", 8002), ("Громкость", 9197)),
    "webos": (("Пульт", 3000), ("Пульт", 3001)),
    "roku": (("Пульт", 8060),),
    "philips": (("Пульт", 1925),),
    "viera": (("Пульт", 55000),),
}
ALL_PORTS = sorted({p for ps in KIND_PORTS.values() for _, p in ps})
FIREWALL_RULE = "Fling TV gateway (Tailscale)"
TAILNET_CIDR = "100.64.0.0/10"
BUF = 256 * 1024
CONNECT_TIMEOUT = 4.0
RECHECK = 30.0          # how often the computer's tailnet address is looked up again


def is_tailnet_ip(ip: str) -> bool:
    parts = (ip or "").split(".")
    if len(parts) != 4 or not all(p.isdigit() for p in parts):
        return False
    a, b = int(parts[0]), int(parts[1])
    return a == 100 and 64 <= b <= 127


def in_net(ip: str, net: "ipaddress.IPv4Network | None") -> bool:
    """`ip` inside the listening network; None means the tailnet (100.64.0.0/10)."""
    if net is None:
        return is_tailnet_ip(ip)
    try:
        return ipaddress.IPv4Address(ip) in net
    except ValueError:
        return False


def parse_extra(text: str) -> dict | None:
    """'15555 → 192.0.2.21:5555' (also '15555 192.0.2.21 5555', '15555=192.0.2.21:5555')
    → {"listen", "tv", "port"}; None when it isn't one."""
    import re
    m = re.fullmatch(r"\s*(\d{1,5})\s*(?:→|->|=|\s)\s*(\d{1,3}(?:\.\d{1,3}){3})\s*[: ]\s*(\d{1,5})\s*", text or "")
    if not m:
        return None
    lp, ip, tp = int(m[1]), m[2], int(m[3])
    try:
        addr = ipaddress.IPv4Address(ip)
    except ValueError:
        return None
    if not (1 <= lp <= 65535 and 1 <= tp <= 65535) or addr.is_loopback or addr.is_unspecified:
        return None
    return {"listen": lp, "tv": ip, "port": tp}


def _tune(s: socket.socket):
    for opt in ((socket.IPPROTO_TCP, socket.TCP_NODELAY, 1), (socket.SOL_SOCKET, socket.SO_KEEPALIVE, 1),
                (socket.SOL_SOCKET, socket.SO_RCVBUF, BUF), (socket.SOL_SOCKET, socket.SO_SNDBUF, BUF)):
        try:
            s.setsockopt(*opt)
        except OSError:
            pass


def _pump(src: socket.socket, dst: socket.socket, counter: list, conn: list | None = None):
    """src → dst until src closes; then half-close dst so the other direction can finish."""
    try:
        while True:
            data = src.recv(BUF)
            if not data:
                break
            dst.sendall(data)
            counter[0] += len(data)
            if conn is not None:
                conn[0] += len(data)
    except OSError:
        pass
    finally:
        try:
            dst.shutdown(socket.SHUT_WR)
        except OSError:
            pass


class Forward:
    """One listening port on the tailnet address → one port on one TV."""

    def __init__(self, gw: "Gateway", host: str, port: int, tv_ip: str, tv_port: int, label: str):
        self.gw, self.host, self.port = gw, host, port
        self.tv_ip, self.tv_port, self.label = tv_ip, tv_port, label
        self.sock: socket.socket | None = None
        self.error = ""
        self.active = 0
        self.total = 0
        self.bytes = [0]
        self.last_peer = ""
        self.last_at = 0.0
        self.fail = ""              # the TV refused / didn't answer the last time
        self._closed = False

    def start(self) -> bool:
        try:
            s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
            if IS_WIN and hasattr(socket, "SO_EXCLUSIVEADDRUSE"):
                s.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
            elif not IS_WIN:
                # Linux, macOS: a port whose last connections are still closing can be taken again
                # at once (the gateway switched off and on, a TV changed). Not on Windows: there
                # this option would let another program share the port.
                s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            s.bind((self.host, self.port))
            s.listen(16)
        except OSError as e:
            self.error = _bind_error(e)
            try:
                s.close()
            except Exception:
                pass
            return False
        self.sock = s
        threading.Thread(target=self._accept, daemon=True, name=f"gw:{self.port}").start()
        return True

    def stop(self):
        self._closed = True
        s, self.sock = self.sock, None
        if s:
            try:
                # Linux: close() alone leaves the accept() of the other thread waiting and the
                # port open — it took one more connection after the gateway was switched off.
                # shutdown() wakes it. (Windows refuses it on a listening socket; close() is enough.)
                s.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
            try:
                s.close()
            except OSError:
                pass

    def _accept(self):
        sock = self.sock
        while sock is not None and not self._closed:
            try:
                c, addr = sock.accept()
            except OSError:
                return
            if self._closed:                          # stopped while this one was coming in
                c.close()
                return
            ok = self.gw.allowed(addr[0]) if self.gw else is_tailnet_ip(addr[0])
            if not ok:                            # only the VPN's own network: belt and braces
                c.close()
                if self.gw:
                    self.gw.note(self, addr[0], 0, 0.0, "не из сети VPN — отклонено")
                continue
            threading.Thread(target=self._serve, args=(c, addr[0]), daemon=True).start()

    def _serve(self, c: socket.socket, peer: str):
        self.last_peer, self.last_at = peer, time.time()
        t0 = time.monotonic()
        try:
            t = socket.create_connection((self.tv_ip, self.tv_port), timeout=CONNECT_TIMEOUT)
        except OSError as e:
            self.fail = str(e.strerror or e)
            c.close()
            if self.gw:
                self.gw.note(self, peer, 0, time.monotonic() - t0, self.fail)
            return
        self.fail = ""
        t.settimeout(None)
        _tune(c); _tune(t)
        self.active += 1
        self.total += 1
        moved = [0]
        entry = self.gw.note(self, peer, 0, None, "") if self.gw else None   # open: shown at once
        try:
            back = threading.Thread(target=_pump, args=(t, c, self.bytes, moved), daemon=True)
            back.start()
            _pump(c, t, self.bytes, moved)
            back.join()
        finally:
            self.active -= 1
            if entry is not None:
                entry.update(bytes=moved[0], secs=round(time.monotonic() - t0, 2))
            for s in (c, t):
                try:
                    s.close()
                except OSError:
                    pass


def _bind_error(e: OSError) -> str:
    code = getattr(e, "winerror", None) or e.errno
    if code in (10048, 98, 48):
        return "порт занят другой программой"
    if code in (10049, 99, 49):
        return "нет такого адреса"
    if code in (10013, 13):
        return "доступ к порту запрещён"
    return str(e.strerror or e)


def ports_for(kind: str, adb_port: int = 5555):
    """[(label, listen port, TV port)] for a TV of this kind."""
    out = []
    for label, p in KIND_PORTS.get(kind) or ():
        out.append((label, p, adb_port if p == 5555 else p))
    return out


class Gateway:
    """The forwards for the chosen TVs, kept in step with the conf and the tailnet address.

    conf["gateway"] = {"on": bool, "tvs": [ip, …], "iface": "tailscale" | "<IPv4 of a VPN
    interface>", "extra": [{"listen", "tv", "port"}, …]}. `resolve(ip)` → (name, kind, adb port)
    or None comes from fling_app (the TV list); `tailnet_ip()` → this computer's 100.x or "", or
    (address, network) for another VPN — only that network may connect."""

    def __init__(self, conf: dict, resolve, tailnet_ip, on_change=None):
        self.conf = conf
        self.resolve = resolve
        self.tailnet_ip = tailnet_ip
        self.on_change = on_change or (lambda: None)
        self.host = ""
        self.forwards: dict[int, Forward] = {}
        self.clashes: list[tuple[str, int, str]] = []     # (tv ip, port, other tv's name)
        self.error = ""
        self.net = None                                    # None: the tailnet; else the VPN's network
        self.log: collections.deque = collections.deque(maxlen=200)
        self._lock = threading.RLock()
        self._wake = threading.Event()
        self._thread = None
        self._checked = 0.0

    # conf
    @property
    def cfg(self) -> dict:
        return self.conf.setdefault("gateway", {"on": False, "tvs": []})

    @property
    def on(self) -> bool:
        return bool(self.cfg.get("on"))

    def tvs(self) -> list[str]:
        return list(self.cfg.get("tvs") or [])

    def extra(self) -> list[dict]:
        return [e for e in (self.cfg.get("extra") or []) if isinstance(e, dict) and parse_extra(
            f"{e.get('listen')} {e.get('tv')}:{e.get('port')}")]

    def allowed(self, ip: str) -> bool:
        return in_net(ip, self.net)

    def note(self, f: "Forward", peer: str, moved: int, secs: float | None, error: str) -> dict:
        """One line of the connection log; secs None while the connection is still open."""
        e = {"at": time.time(), "peer": peer, "port": f.port, "tv": f"{f.tv_ip}:{f.tv_port}",
             "bytes": moved, "secs": None if secs is None else round(secs, 2), "error": error}
        self.log.append(e)
        return e

    # lifecycle
    def start(self):
        if self._thread is None:
            self._thread = threading.Thread(target=self._loop, daemon=True, name="gateway")
            self._thread.start()
        self.apply()

    def apply(self):
        """Re-read the conf now (after a toggle or a TV change)."""
        self._checked = 0.0
        self._wake.set()

    def stop(self):
        with self._lock:
            for f in self.forwards.values():
                f.stop()
            self.forwards.clear()

    def _loop(self):
        while True:
            self._wake.wait(RECHECK)
            self._wake.clear()
            try:
                self._sync()
            except Exception as e:          # never let the thread die: the next pass retries
                self.error = str(e)
                print("gateway:", e, flush=True)
            self.on_change()

    def _sync(self):
        if not self.on or not (self.tvs() or self.extra()):
            self.error = ""
            self.stop()
            self.host = ""
            return
        got = self.tailnet_ip() or ""
        host, net = (got if isinstance(got, tuple) else (got, None))
        self.net = net
        self.error = "" if host else ("no-tailnet" if (self.cfg.get("iface") or "tailscale") == "tailscale"
                                      else "no-address")
        want: dict[int, tuple] = {}
        clashes = []
        names = {}
        for ip in self.tvs():
            r = self.resolve(ip)
            if not r:
                continue
            name, kind, adb = r
            names[ip] = name
            for label, lp, tp in ports_for(kind, adb):
                if lp in want and want[lp][0] != ip:
                    clashes.append((ip, lp, names.get(want[lp][0], want[lp][0])))
                    continue
                want[lp] = (ip, tp, label)
        for e in self.extra():                               # the person's own forwards
            lp = int(e["listen"])
            if lp in want:
                clashes.append((e["tv"], lp, names.get(want[lp][0], want[lp][0])))
                continue
            want[lp] = (e["tv"], int(e["port"]), "Свой")
        self.clashes = clashes
        with self._lock:
            if host != self.host:            # the address changed: start over
                self.stop()
                self.host = host
            if not host:
                return
            for lp in list(self.forwards):
                f = self.forwards[lp]
                if lp not in want or (f.tv_ip, f.tv_port) != want[lp][:2] or f.sock is None:
                    f.stop()
                    del self.forwards[lp]
            for lp, (ip, tp, label) in want.items():
                if lp not in self.forwards:
                    f = Forward(self, host, lp, ip, tp, label)
                    f.start()
                    self.forwards[lp] = f

    # read by the UI
    def snapshot(self) -> dict:
        """{"on", "host", "error", "tvs": {ip: [{label, port, ok, error, active, total, fail}]},
        "clashes", "active"} — cheap, safe from any thread."""
        with self._lock:
            fw = list(self.forwards.values())
        tvs: dict[str, list] = {}
        for f in sorted(fw, key=lambda f: f.port):
            tvs.setdefault(f.tv_ip, []).append({
                "label": f.label, "port": f.port, "ok": f.sock is not None, "error": f.error,
                "active": f.active, "total": f.total, "fail": f.fail, "bytes": f.bytes[0],
                "peer": f.last_peer, "at": f.last_at})
        return {"on": self.on, "host": self.host, "error": self.error, "tvs": tvs,
                "clashes": list(self.clashes), "active": sum(f.active for f in fw),
                "network": str(self.net) if self.net else TAILNET_CIDR}

    def status_json(self) -> str:
        """Everything about the gateway in one JSON (Copy state, `fling gateway status`)."""
        snap = self.snapshot()
        snap.update(iface=self.cfg.get("iface") or "tailscale", extra=self.extra(), tv_list=self.tvs(),
                    log=list(self.log)[-30:])
        return json.dumps(snap, ensure_ascii=False, indent=1)

    def add_extra(self, e: dict) -> bool:
        ex = [x for x in self.extra() if int(x["listen"]) != int(e["listen"])]
        self.cfg["extra"] = ex + [e]
        self.apply()
        return True

    def remove_extra(self, listen: int):
        self.cfg["extra"] = [x for x in self.extra() if int(x["listen"]) != int(listen)]
        self.apply()

    def set_on(self, on: bool):
        self.cfg["on"] = bool(on)
        self.apply()

    def set_tv(self, ip: str, on: bool):
        tvs = [t for t in self.tvs() if t != ip]
        if on:
            tvs.append(ip)
        self.cfg["tvs"] = tvs
        self.apply()


def self_test(host: str, port: int, forward: "Forward | None" = None,
              timeout: float = CONNECT_TIMEOUT + 1) -> float | None:
    """Connect to our own forward like a tailnet device would: ms until the gateway reached the
    TV, or None. With `forward` the answer is exact (its connection count goes up once the TV
    side is open); without it, an open connection that the gateway doesn't close counts."""
    t0 = time.perf_counter()
    before = forward.total if forward else 0
    try:
        with socket.create_connection((host, port), timeout=timeout) as s:
            s.settimeout(0.05)
            while time.perf_counter() - t0 < timeout:
                if forward and forward.total > before:
                    return (time.perf_counter() - t0) * 1000
                try:
                    if s.recv(1, socket.MSG_PEEK) == b"":
                        return None            # the gateway closed it: the TV refused
                    if not forward:
                        break                  # the TV spoke first: it is there
                except socket.timeout:
                    pass
                except OSError:
                    return None
            if forward:
                return None
    except OSError:
        return None
    return (time.perf_counter() - t0) * 1000


def test(gw: "Gateway", port: int) -> float | None:
    f = gw.forwards.get(port)
    return self_test(gw.host, port, f) if f and gw.host else None


# ---------------------------------------------------------------- Windows Firewall

def firewall_spec(gw: "Gateway | None") -> tuple[str, str]:
    """(ports, remote network) the rule has to cover for the gateway as it is set now."""
    ports = set(ALL_PORTS)
    net = TAILNET_CIDR
    if gw is not None:
        ports |= {int(e["listen"]) for e in gw.extra()}
        if gw.net is not None:
            net = str(gw.net)
    return ",".join(str(p) for p in sorted(ports)), net


def firewall_current(gw: "Gateway") -> bool | None:
    """The rule is there and covers today's ports and network (what Flingport allowed is remembered)."""
    have = firewall_rule_exists()
    if have is None or not have:
        return have
    spec = "|".join(firewall_spec(gw))
    return gw.cfg.get("fw", spec if not gw.extra() and gw.net is None else "") == spec


def firewall_rule_exists() -> bool | None:
    if not IS_WIN:
        return None
    try:
        r = P.run(["netsh", "advfirewall", "firewall", "show", "rule", f"name={FIREWALL_RULE}"],
                  capture_output=True, text=True, timeout=8, encoding="oem", errors="replace")
    except Exception:
        return None
    return r.returncode == 0 and FIREWALL_RULE in (r.stdout or "")


def firewall_allow(gw: "Gateway | None" = None) -> bool:
    """One inbound rule, made with the user's consent (UAC): TCP to the TV ports (and the
    person's own forwards), only from the VPN's network (the tailnet by default). Returns True
    when the elevated netsh was started."""
    if not IS_WIN:
        return False
    import ctypes
    ports, net = firewall_spec(gw)
    ipaddress.IPv4Network(net)                      # nothing but a network goes into the command
    if not all(p.isdigit() for p in ports.split(",")):
        return False
    if gw is not None:
        gw.cfg["fw"] = f"{ports}|{net}"
    cmd = (f'/c netsh advfirewall firewall delete rule name="{FIREWALL_RULE}" >nul 2>&1 & '
           f'netsh advfirewall firewall add rule name="{FIREWALL_RULE}" dir=in action=allow '
           f'protocol=TCP localport={ports} remoteip={net} profile=any')
    try:
        rc = ctypes.windll.shell32.ShellExecuteW(None, "runas", "cmd.exe", cmd, None, 0)
    except Exception:
        return False
    return rc > 32


# ---------------------------------------------------------------- texts

PHRASES = [
    ("ПК как шлюз к ТВ", "This computer as a gateway to the TV"),
    ("Tailscale на телевизоре не нужен: телефон или ноутбук вне дома подключается к ТВ через этот компьютер. "
     "Flingport слушает только адрес Tailscale этого компьютера и пускает только устройства вашей сети Tailscale.",
     "No Tailscale on the TV needed: a phone or laptop away from home reaches the TV through this computer. "
     "Flingport listens only on this computer's Tailscale address and lets in only devices on your tailnet."),
    ("Какие ТВ доступны через шлюз", "Which TVs the gateway serves"),
    ("На телефоне или ноутбуке добавьте ТВ по адресу ", "On the phone or laptop, add the TV by the address "),
    (" — это адрес этого компьютера в Tailscale.", " — that's this computer's Tailscale address."),
    ("Tailscale на этом компьютере не подключён. Шлюз включится, когда Tailscale подключится.",
     "Tailscale isn't connected on this computer; the gateway starts by itself once it is."),
    ("Отметьте телевизоры ниже.", "Tick the TVs below."),
    ("Пока нет телевизоров. Добавьте ТВ в окне «Подключение ТВ».",
     "No TVs yet. Add one in the Connect TV window."),
    ("Разрешить в брандмауэре", "Allow in the firewall"),
    ("Брандмауэр Windows: правило есть", "Windows Firewall: the rule is in place"),
    ("Брандмауэр Windows может не пускать устройства к шлюзу. Правило разрешит только порты ТВ и только "
     "адреса Tailscale (100.64.0.0/10). Windows спросит разрешение администратора.",
     "Windows Firewall may keep devices away from the gateway. The rule allows only the TV ports and only "
     "Tailscale addresses (100.64.0.0/10). Windows will ask for administrator approval."),
    ("Проверить", "Check"),
    ("Проверяю…", "Checking…"),
    ("ТВ отвечает через шлюз", "The TV answers through the gateway"),
    ("ТВ не отвечает через шлюз", "The TV doesn't answer through the gateway"),
    ("подключений: ", "connections: "),
    ("последний: ", "last: "),
    ("ТВ не ответил: ", "the TV didn't answer: "),
    ("порт занят другой программой", "the port is taken by another program"),
    ("нет адреса Tailscale", "no Tailscale address"),
    ("доступ к порту запрещён", "access to the port is denied"),
    ("порт {port} уже у «{name}»", "port {port} is already used for “{name}”"),
    ("Громкость", "volume"),
    ("Пульт", "remote"),
]


def _tr(s: str) -> str:
    return F.tr(s) if F else s


# ---------------------------------------------------------------- app glue

def attach(state):
    """Make state.gateway and start it (fling_app calls this once, on the Qt thread)."""
    import fling_tailscale as TS

    def resolve(ip):
        d = next((d for d in state.devices if d.get("ip") == ip), None)
        if not d:
            return None
        kind = state.device_kind(d)
        if kind not in KIND_PORTS:
            kind = "androidtv"
        try:
            adb = F.adb_port_for(ip, state.conf) if F else 5555
        except Exception:
            adb = 5555
        return d.get("name") or ip, kind, adb

    def tailnet_ip():
        want = (state.conf.get("gateway") or {}).get("iface") or "tailscale"
        if want != "tailscale":                       # another VPN: its address, its network only
            for it in interfaces():
                if it["ip"] == want:
                    return it["ip"], it["net"]
            return ""
        try:
            net = TS.tailnet()
        except Exception:
            return ""
        me = net.get("self") or {}
        ip = me.get("ip") or ""
        return ip if net.get("running") and is_tailnet_ip(ip) else ""

    def changed():
        state.bridge.call.emit(lambda: getattr(state, "gateway_changed", lambda: None)())

    gw = state.gateway = Gateway(state.conf, resolve, tailnet_ip, changed)
    gw.start()
    if IS_WIN:                                    # no idle sleep while the gateway serves (on mains)
        from PyQt6.QtCore import QTimer
        held = {"on": False}

        def check():
            want = awake_wanted(state)[0]
            if want != held["on"]:
                held["on"] = stay_awake(want)
                print("gateway: the computer", "stays awake" if want else "may sleep", flush=True)
        state._awake_timer = QTimer(interval=30000)
        state._awake_timer.timeout.connect(check)
        state._awake_timer.start()
        state.awake_check = check
        QTimer.singleShot(0, check)
    return gw


_VPN_HINTS = ("tailscale", "zerotier", "netbird", "wireguard", "wg", "openvpn", "tap", "tun", "vpn",
              "headscale", "nebula", "hamachi", "radmin")


def interfaces() -> list[dict]:
    """IPv4 addresses on this computer that could carry a VPN: [{"name", "ip", "net", "vpn"}].
    Loopback and link-local are left out; VPN-looking adapters first."""
    out = []
    try:
        from PyQt6.QtNetwork import QAbstractSocket, QNetworkInterface
        for it in QNetworkInterface.allInterfaces():
            if not (it.flags() & QNetworkInterface.InterfaceFlag.IsUp):
                continue
            name = it.humanReadableName() or it.name()
            for e in it.addressEntries():
                a = e.ip()
                if a.protocol() != QAbstractSocket.NetworkLayerProtocol.IPv4Protocol or a.isLoopback():
                    continue
                ip = a.toString()
                if ip.startswith("169.254."):
                    continue
                plen = e.prefixLength() if e.prefixLength() > 0 else 32
                if plen >= 31:          # point-to-point (WireGuard, Tailscale report /32): its /24
                    plen = 10 if is_tailnet_ip(ip) else 24
                net = ipaddress.IPv4Network(f"{ip}/{plen}", strict=False)
                low = name.lower()
                vpn = is_tailnet_ip(ip) or any(h in low for h in _VPN_HINTS)
                out.append({"name": name, "ip": ip, "net": net, "vpn": vpn})
    except Exception as e:
        print("gateway: interfaces:", e, flush=True)
    return sorted(out, key=lambda d: (not d["vpn"], d["name"].lower()))


# ---------------------------------------------------------------- the computer stays awake

_ES_CONTINUOUS, _ES_SYSTEM_REQUIRED = 0x80000000, 0x00000001


def stay_awake(on: bool) -> bool:
    """Windows: keep the computer out of idle sleep (the screen still turns off) while the
    gateway serves. Must be called from the same long-lived thread (the Qt one): the request
    belongs to the thread. Closing the lid still sleeps. Returns whether it is held now."""
    if not IS_WIN:
        return False
    import ctypes
    flags = _ES_CONTINUOUS | (_ES_SYSTEM_REQUIRED if on else 0)
    try:
        ctypes.windll.kernel32.SetThreadExecutionState(ctypes.c_uint32(flags))
    except Exception:
        return False
    return on


def awake_wanted(state) -> tuple[bool, str]:
    """(hold the computer awake?, why) — gateway on, the switch on, on mains power."""
    gw = getattr(state, "gateway", None)
    if not gw or not gw.on:
        return False, "off"
    if not state.conf.get("gateway_no_sleep", True):
        return False, "switched-off"
    if P.on_battery():
        return False, "battery"
    return True, "held"


def save(state):
    F.save_conf(state.conf)
    state.gateway.apply()


# ---------------------------------------------------------------- Settings → Remote access: modes + guide

MODES = (
    ("off", "Только дома", "Удалённого доступа нет: Flingport работает с ТВ в домашней сети."),
    ("gateway", "Через этот компьютер",
     "Tailscale нужен только на этом компьютере и на телефоне. Компьютер должен быть включён."),
    ("direct", "Напрямую к ТВ",
     "Tailscale стоит на самом телевизоре, компьютер не нужен."),
)

PHRASES += [
    ("Режим удалённого доступа", "Remote access mode"),
    ("Только дома", "Home only"),
    ("Через этот компьютер", "Through this computer"),
    ("Напрямую к ТВ", "Directly to the TV"),
    ("Удалённого доступа нет: Flingport работает с ТВ в домашней сети.",
     "No remote access: Flingport works with the TV on the home network."),
    ("Tailscale нужен только на этом компьютере и на телефоне. Компьютер должен быть включён.",
     "Tailscale is needed only on this computer and on the phone. The computer has to stay on."),
    ("Tailscale стоит на самом телевизоре, компьютер не нужен.",
     "Tailscale runs on the TV itself, no computer needed."),
    ("Подключение по шагам", "Step by step"),
    ("Tailscale установлен на этом компьютере", "Tailscale is installed on this computer"),
    ("Tailscale не найден. Установите его, войдите — и вернитесь сюда.",
     "Tailscale isn't found. Install it, sign in and come back here."),
    ("Вход в Tailscale выполнен", "Signed in to Tailscale"),
    ("Откройте Tailscale и войдите (Google, Microsoft, GitHub…). Тот же аккаунт понадобится на телефоне.",
     "Open Tailscale and sign in (Google, Microsoft, GitHub…). The phone will need the same account."),
    ("Открыть Tailscale", "Open Tailscale"),
    ("Аккаунт: ", "Account: "),
    ("ТВ для шлюза выбраны", "TVs for the gateway are chosen"),
    ("Брандмауэр пускает устройства Tailscale", "The firewall lets Tailscale devices in"),
    ("Телефон или ноутбук", "Phone or laptop"),
    ("Установите там Tailscale с тем же аккаунтом и добавьте ТВ в Flingport по адресу {ip}.",
     "Install Tailscale there with the same account and add the TV in Flingport by the address {ip}."),
    ("Tailscale на телевизоре", "Tailscale on the TV"),
    ("Установите Tailscale на ТВ из Google Play и войдите в тот же аккаунт.",
     "Install Tailscale on the TV from Google Play and sign in with the same account."),
    ("Найдено ТВ в сети Tailscale: ", "TVs on the tailnet: "),
    ("Установить на ТВ…", "Install on the TV…"),
    ("ТВ добавлен в Flingport", "The TV is added to Flingport"),
    ("Добавьте его в списке «Телевизоры в сети Tailscale» ниже.",
     "Add it in the “TVs on the tailnet” list below."),
    ("Удалённый доступ выключен. Выберите режим выше и пройдите шаги.",
     "Remote access is off. Pick a mode above and follow the steps."),
    ("Не нужно на этой системе", "Not needed on this system"),
    ("Компьютер не засыпает, пока работает шлюз", "The computer stays awake while the gateway serves"),
    ("На зарядке компьютер не уходит в сон, экран гаснет как обычно. Если закрыть крышку, компьютер уснёт.",
     "On mains power the computer doesn't sleep; the screen turns off as usual. Closing the lid "
     "puts it to sleep."),
    ("От батареи компьютер может уснуть — подключите зарядку.",
     "On battery the computer may sleep; plug in the charger."),
    ("Выключено: когда компьютер уснёт, ТВ станет недоступен.",
     "Off: once the computer sleeps, the TV can't be reached."),
    ("Адрес шлюза", "Gateway address"),
    ("Tailscale (автоматически)", "Tailscale (automatic)"),
    ("Пускает только из сети ", "Lets in only from the network "),
    ("Этого адреса сейчас нет на компьютере. Шлюз ждёт подключения VPN.",
     "This address isn't on the computer right now; the gateway waits for the VPN to connect."),
    ("Свои пробросы", "Own forwards"),
    ("порт → адрес ТВ:порт и Enter, например 15555 → 192.0.2.21:5555",
     "port → TV address:port and Enter, e.g. 15555 → 192.0.2.21:5555"),
    ("Не понял. Нужно так: 15555 → 192.0.2.21:5555", "Didn't get that. Like this: 15555 → 192.0.2.21:5555"),
    ("Нет. Пригодится, например, для второго Android TV: 15555 → его адрес:5555.",
     "None. Handy for a second Android TV, for example: 15555 → its address:5555."),
    ("Журнал подключений", "Connection log"),
    ("Скопировать состояние (JSON)", "Copy the state (JSON)"),
    ("Подключений пока не было.", "No connections yet."),
    ("открыто", "open"),
    ("не из сети VPN — отклонено", "not from the VPN's network, refused"),
    ("нет такого адреса", "no such address"),
    ("Убрать", "Remove"),
    ("Свой", "Own"),
    ("Порты или сеть шлюза поменялись — обновите правило.",
     "The gateway's ports or network changed; update the rule."),
]


def mode_of(state) -> str:
    m = state.conf.get("remote_mode")
    if m in ("off", "gateway", "direct"):
        return m
    if state.gateway.on:
        return "gateway"
    return "direct" if any(_is_tailnet_dev(d) for d in state.devices) else "off"


def set_mode(state, mode: str):
    state.conf["remote_mode"] = mode
    gw = state.gateway
    gw.cfg["on"] = mode == "gateway"
    if gw.on and not gw.tvs() and state.device and not _is_tailnet_dev(state.device):
        gw.cfg["tvs"] = [state.device["ip"]]
    save(state)
    getattr(state, "awake_check", lambda: None)()


def _is_tailnet_dev(d) -> bool:
    import fling_tailscale as TS
    return TS.is_tailscale(d)


def _open_tailscale_app():
    import os
    import subprocess
    if IS_WIN:
        for env in ("ProgramFiles", "ProgramW6432"):
            p = os.path.join(os.environ.get(env, ""), "Tailscale", "tailscale-ipn.exe")
            if os.path.isfile(p):
                subprocess.Popen([p], close_fds=True)
                return
    from PyQt6.QtCore import QUrl
    from PyQt6.QtGui import QDesktopServices
    QDesktopServices.openUrl(QUrl("https://login.tailscale.com/admin/machines"))


class _Step:
    """One row of the guide: mark, title, a note under it, an optional button on the right."""

    def __init__(self, lay, title, button=None):
        from PyQt6.QtCore import Qt
        from PyQt6.QtWidgets import QHBoxLayout, QLabel, QVBoxLayout, QWidget
        import fling_settings as S
        self.w = QWidget()
        h = QHBoxLayout(self.w); h.setContentsMargins(0, 2, 0, 2); h.setSpacing(10)
        self.mark = QLabel(); self.mark.setFixedSize(18, 18)
        h.addWidget(self.mark, 0, Qt.AlignmentFlag.AlignTop)
        col = QVBoxLayout(); col.setSpacing(1)
        col.addWidget(F.label(title, 12.5))
        self.note = F.plain(S.note(""))
        col.addWidget(self.note)
        h.addLayout(col, 1)
        self.btn = button
        if button:
            h.addWidget(button, 0, Qt.AlignmentFlag.AlignTop)
        lay.addWidget(self.w)
        self.set(None, "")

    def set(self, ok, note="", show_btn=None):
        import fling_tailscale as TS
        T = F.T
        col = T.green if ok else (T.orange if ok is None else T.fg_a(0.4))
        self.mark.setPixmap(TS._mark_pixmap(18, ok, col))
        self.note.setText(_tr(note) if note else "")
        self.note.setVisible(bool(note))
        if self.btn is not None:
            self.btn.setVisible(bool(not ok) if show_btn is None else bool(show_btn))


class _Advanced:
    """"For advanced users", folded by default: the VPN address the gateway listens on, the
    person's own forwards, the connection log and the state as JSON. One link opens it."""

    def __init__(self, state, lay, render):
        from PyQt6.QtCore import Qt
        from PyQt6.QtGui import QGuiApplication
        from PyQt6.QtWidgets import QHBoxLayout, QLabel, QLineEdit, QMenu, QPushButton, QVBoxLayout, QWidget
        import fling_settings as S
        T, css = F.T, F.Theme.css
        self.state, self.render = state, render
        self.link = S.link_button("Для опытных", self.flip, icon_name="gear")
        lay.addWidget(self.link, 0, Qt.AlignmentFlag.AlignLeft)
        self.box = QWidget()
        v = QVBoxLayout(self.box); v.setContentsMargins(28, 0, 0, 0); v.setSpacing(6)
        lay.addWidget(self.box)

        # where the gateway listens
        row = QHBoxLayout(); row.setSpacing(10)
        row.addWidget(F.label("Адрес шлюза", 12), 0)
        self.iface = S.button("", self.pick_iface)
        row.addWidget(self.iface, 0)
        row.addStretch(1)
        v.addLayout(row)
        self.iface_note = F.plain(S.note(""))
        v.addWidget(self.iface_note)

        # own forwards
        v.addWidget(F.label("Свои пробросы", 12))
        self.extra_box = QWidget()
        self.extra_lay = QVBoxLayout(self.extra_box); self.extra_lay.setContentsMargins(0, 0, 0, 0)
        self.extra_lay.setSpacing(2)
        v.addWidget(self.extra_box)
        self.edit = QLineEdit()
        self.edit.setPlaceholderText(_tr("порт → адрес ТВ:порт и Enter, например 15555 → 192.0.2.21:5555"))
        self.edit.setFont(F.font(12)); self.edit.setFixedHeight(28)
        self.edit.setStyleSheet(
            f"QLineEdit{{border:1px solid {css(T.fg_a(0.16))};border-radius:7px;padding:0 9px;"
            f"background:{css(T.fg_a(0.05))};color:{css(T.fg)}}}QLineEdit:focus{{border-color:{css(T.accent)}}}")
        self.edit.returnPressed.connect(self.add)
        v.addWidget(self.edit)
        self.edit_note = S.note("")
        self.edit_note.hide()
        v.addWidget(self.edit_note)

        # the log
        head = QHBoxLayout()
        head.addWidget(F.label("Журнал подключений", 12), 1)
        self.copy = S.link_button("Скопировать состояние (JSON)", self.copy_state, icon_name="copy")
        head.addWidget(self.copy, 0)
        v.addLayout(head)
        self.log = QLabel()
        self.log.setFont(F.font(10.5, mono=True))
        self.log.setTextFormat(Qt.TextFormat.PlainText)
        self.log.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)
        self.log.setWordWrap(True)
        self.log.setStyleSheet(f"color:{css(T.fg_a(0.75))};background:{css(T.fg_a(0.05))};"
                               f"border-radius:7px;padding:6px 8px")
        v.addWidget(self.log)
        self._clip = QGuiApplication.clipboard
        self._menu_cls, self._btn_cls, self._row_cls = QMenu, QPushButton, (QWidget, QHBoxLayout)
        self.box.setVisible(bool(state.conf.get("gateway_advanced")))
        self.extras_drawn = None
        self.ifaces = []

    def flip(self):
        on = not self.box.isVisible()
        self.state.conf["gateway_advanced"] = on
        F.save_conf(self.state.conf)
        self.box.setVisible(on)
        if on:
            self.refresh_ifaces()
        self.update()

    def refresh_ifaces(self):
        self.state.bg(interfaces, lambda r, e: (setattr(self, "ifaces", r or []), self.update()))

    def pick_iface(self):
        m = self._menu_cls(self.iface)
        gw = self.state.gateway
        cur = gw.cfg.get("iface") or "tailscale"
        a = m.addAction(_tr("Tailscale (автоматически)"), lambda: self.set_iface("tailscale"))
        a.setCheckable(True); a.setChecked(cur == "tailscale")
        if self.ifaces:
            m.addSeparator()
        for it in self.ifaces:
            if is_tailnet_ip(it["ip"]):
                continue
            a = m.addAction(f"{it['name']} — {it['ip']}", lambda ip=it["ip"]: self.set_iface(ip))
            a.setCheckable(True); a.setChecked(cur == it["ip"])
        m.exec(self.iface.mapToGlobal(self.iface.rect().bottomLeft()))

    def set_iface(self, ip):
        self.state.gateway.cfg["iface"] = ip
        save(self.state)
        self.update(); self.render()

    def add(self):
        e = parse_extra(self.edit.text())
        if not e:
            self.edit_note.setText(_tr("Не понял. Нужно так: 15555 → 192.0.2.21:5555"))
            self.edit_note.show()
            return
        self.edit_note.hide()
        self.edit.clear()
        self.state.gateway.add_extra(e)
        save(self.state)
        self.extras_drawn = None
        self.update(); self.render()

    def remove(self, listen):
        self.state.gateway.remove_extra(listen)
        save(self.state)
        self.extras_drawn = None
        self.update(); self.render()

    def copy_state(self):
        from PyQt6.QtCore import QTimer
        self._clip().setText(self.state.gateway.status_json())
        self.copy.setText(_tr("Скопировано"))
        QTimer.singleShot(1600, lambda: self.copy.setText(_tr("Скопировать состояние (JSON)")))

    def update(self):
        if not self.box.isVisible():
            return
        from PyQt6.QtCore import Qt
        import fling_settings as S
        gw = self.state.gateway
        snap = gw.snapshot()
        cur = gw.cfg.get("iface") or "tailscale"
        name = "Tailscale" if cur == "tailscale" else next(
            (f"{i['name']} — {i['ip']}" for i in self.ifaces if i["ip"] == cur), cur)
        self.iface.setText(_tr(name) + "  ▾")
        self.iface_note.setText(
            (_tr("Пускает только из сети ") + snap["network"]) if snap["host"] or cur == "tailscale" else
            _tr("Этого адреса сейчас нет на компьютере. Шлюз ждёт подключения VPN."))
        ex = gw.extra()
        key = repr(ex)
        if key != self.extras_drawn:                 # rebuild the rows only when they change
            self.extras_drawn = key
            while self.extra_lay.count():
                it = self.extra_lay.takeAt(0)
                if it.widget():
                    it.widget().deleteLater()
            if not ex:
                self.extra_lay.addWidget(S.note("Нет. Пригодится, например, для второго Android TV: 15555 → его адрес:5555."))
            W, H = self._row_cls
            for e in ex:
                r = W(); h = H(r); h.setContentsMargins(0, 0, 0, 0); h.setSpacing(6)
                lab = F.plain(F.label(f"{e['listen']} → {e['tv']}:{e['port']}", 12))
                h.addWidget(lab, 0)
                x = self._btn_cls(); x.setText("✕"); x.setFlat(True); x.setFixedSize(22, 22)
                x.setCursor(Qt.CursorShape.PointingHandCursor); x.setToolTip(_tr("Убрать"))
                x.setStyleSheet(f"QPushButton{{border:none;color:{F.Theme.css(F.T.fg_a(0.5))}}}"
                                f"QPushButton:hover{{color:{F.Theme.css(F.T.fg)}}}")
                x.clicked.connect(lambda _=False, lp=e["listen"]: self.remove(lp))
                h.addWidget(x, 0)
                st = next((r2 for rows in snap["tvs"].values() for r2 in rows if r2["port"] == int(e["listen"])), None)
                h.addWidget(S.note(("✓" if st["ok"] else "✗ " + _tr(st["error"])) if st else ""), 0)
                h.addStretch(1)
                self.extra_lay.addWidget(r)
        lines = []
        for x in list(gw.log)[-8:][::-1]:
            t = time.strftime("%H:%M:%S", time.localtime(x["at"]))
            what = (_tr(x["error"]) if x["error"] else _tr("открыто") if x["secs"] is None
                    else f"{_size(x['bytes'])} · {x['secs']:.1f} s")
            lines.append(f"{t}  {x['peer']} → :{x['port']} ({x['tv']})  {what}")
        self.log.setText("\n".join(lines) or _tr("Подключений пока не было."))


def _size(n: int) -> str:
    for unit in ("B", "KB", "MB", "GB"):
        if n < 1024 or unit == "GB":
            return f"{n:.0f} {unit}" if unit == "B" else f"{n:.1f} {unit}"
        n /= 1024
    return f"{n} B"


def _port_line(ip, snap) -> str:
    rows = snap["tvs"].get(ip) or []
    if not rows:
        return "; ".join(_tr("порт {port} уже у «{name}»").replace("{port}", str(p)).replace("{name}", n)
                         for t, p, n in snap["clashes"] if t == ip)
    parts = [f"{_tr(r['label'])} {r['port']} " + ("✓" if r["ok"] else f"✗ ({_tr(r['error'])})") for r in rows]
    line = " · ".join(parts)
    act = sum(r["active"] for r in rows)
    if act:
        line += " · " + _tr("подключений: ") + str(act)
    last = max(rows, key=lambda r: r["at"])
    if last["peer"]:
        line += " · " + _tr("последний: ") + last["peer"] + " " + time.strftime("%H:%M", time.localtime(last["at"]))
    fail = next((r["fail"] for r in rows if r["fail"]), "")
    if fail:
        line += " · " + _tr("ТВ не ответил: ") + fail
    return line


def mode_section(win, v):
    """The mode switch and the live checklist at the top of Settings → Remote access."""
    from PyQt6.QtCore import QTimer, Qt, QUrl
    from PyQt6.QtGui import QDesktopServices, QFont
    from PyQt6.QtWidgets import QButtonGroup, QHBoxLayout, QPushButton, QVBoxLayout, QWidget
    import fling_settings as S
    import fling_tailscale as TS
    state = win.state
    T = F.T
    css = F.Theme.css

    v.addWidget(S.section("Режим удалённого доступа"))
    box, lay = S.card()
    seg = QHBoxLayout(); seg.setSpacing(6)
    group = QButtonGroup(box); group.setExclusive(True)
    btns = {}
    for key, title, _ in MODES:
        b = QPushButton(); b.setText(title); b.setCheckable(True)
        b.setFont(F.font(12, QFont.Weight.DemiBold)); b.setFixedHeight(30)
        b.setCursor(Qt.CursorShape.PointingHandCursor)
        b.setStyleSheet(
            f"QPushButton{{border:1px solid {css(T.fg_a(0.14))};border-radius:8px;padding:0 12px;"
            f"background:{css(T.fg_a(0.04))};color:{css(T.fg)}}}"
            f"QPushButton:hover{{background:{css(T.acc_a(0.16))}}}"
            f"QPushButton:checked{{background:{css(T.primary)};border-color:{css(T.primary)};color:{css(T.on_primary)}}}")
        group.addButton(b); btns[key] = b
        seg.addWidget(b, 1)
    lay.addLayout(seg)
    desc = S.note("")
    lay.addWidget(desc)
    v.addWidget(box)

    v.addWidget(S.section("Подключение по шагам"))
    gbox, lay = S.card()
    lay.setSpacing(4)
    off_note = S.note("Удалённый доступ выключен. Выберите режим выше и пройдите шаги.")
    lay.addWidget(off_note)
    st_inst = _Step(lay, "Tailscale установлен на этом компьютере",
                    S.button("Скачать Tailscale", lambda: QDesktopServices.openUrl(QUrl(TS.DOWNLOAD)), primary=True))
    st_login = _Step(lay, "Вход в Tailscale выполнен", S.button("Открыть Tailscale", _open_tailscale_app, primary=True))
    st_tvs = _Step(lay, "ТВ для шлюза выбраны")
    awake_sw = S.Toggle(state.conf.get("gateway_no_sleep", True))

    def set_awake(on):
        state.conf["gateway_no_sleep"] = bool(on)
        F.save_conf(state.conf)
        getattr(state, "awake_check", lambda: None)()
        render()
    awake_sw.toggled.connect(set_awake)
    st_awake = _Step(lay, "Компьютер не засыпает, пока работает шлюз", awake_sw)
    tv_box = QWidget(); tv_lay = QVBoxLayout(tv_box); tv_lay.setContentsMargins(28, 0, 0, 4); tv_lay.setSpacing(4)
    lay.addWidget(tv_box)
    st_fw = _Step(lay, "Брандмауэр пускает устройства Tailscale",
                  S.button("Разрешить в брандмауэре",
                           lambda: (firewall_allow(state.gateway), save(state), QTimer.singleShot(5000, refresh))))
    st_test = _Step(lay, "ТВ отвечает через шлюз")
    st_phone = _Step(lay, "Телефон или ноутбук")
    st_phone.note.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)   # the address copies from here
    adv = _Advanced(state, lay, lambda: render())
    st_tvts = _Step(lay, "Tailscale на телевизоре",
                    S.button("Установить на ТВ…", lambda: TS.install_tailscale_on_tv(state)))
    st_added = _Step(lay, "ТВ добавлен в Flingport")
    v.addWidget(gbox)

    gw_steps = (st_tvs, st_awake, st_fw, st_test, st_phone)
    direct_steps = (st_tvts, st_added)
    info = {"net": None, "fw": None, "test": None}
    tv_rows: dict = {}

    def run_test():
        """By itself, with the slow refresh: Flingport connects to its own forward like the phone would."""
        snap = state.gateway.snapshot()
        host = snap["host"]
        ports = [r["port"] for rows in snap["tvs"].values() for r in rows if r["ok"]]
        if mode_of(state) != "gateway" or not host or not ports or info.get("testing"):
            return
        info["testing"] = True
        order = sorted(ports, key=lambda p: (p not in (6466, 5555, 8001, 8009), p))[:3]

        def done(r, e):
            info["testing"] = False
            ok = [(p, ms) for p, ms in (r or []) if ms is not None]
            info["test"] = (True, f"{ok[0][1]:.0f} ms") if ok else (False, "")
            render()
        state.bg(lambda: [(p, test(state.gateway, p)) for p in order], done)

    def tv_list():
        while tv_lay.count():
            it = tv_lay.takeAt(0)
            if it.widget():
                it.widget().deleteLater()
        tv_rows.clear()
        devs = [d for d in state.devices if not _is_tailnet_dev(d) and d.get("kind") != "miracast"]
        if not devs:
            tv_lay.addWidget(S.note("Пока нет телевизоров. Добавьте ТВ в окне «Подключение ТВ»."))
        chosen = set(state.gateway.tvs())
        for d in devs:
            row = QWidget(); h = QHBoxLayout(row); h.setContentsMargins(0, 0, 0, 0); h.setSpacing(8)
            sw = S.Toggle(d["ip"] in chosen)
            sw.toggled.connect(lambda on, ip=d["ip"]: (state.gateway.set_tv(ip, on), save(state), render()))
            h.addWidget(sw, 0, Qt.AlignmentFlag.AlignTop)
            col = QVBoxLayout(); col.setSpacing(0)
            col.addWidget(F.plain(F.label(d.get("name") or d["ip"], 12)))
            st = F.plain(S.note(""))
            col.addWidget(st)
            h.addLayout(col, 1)
            tv_lay.addWidget(row)
            tv_rows[d["ip"]] = st

    def render():
        mode = mode_of(state)
        for k, b in btns.items():
            b.setChecked(k == mode)
        desc.setText(_tr(next(d for k, _, d in MODES if k == mode)))
        off = mode == "off"
        off_note.setVisible(off)
        for s in (st_inst, st_login):
            s.w.setVisible(not off)
        for s in gw_steps:
            s.w.setVisible(mode == "gateway")
        tv_box.setVisible(mode == "gateway")
        adv.link.setVisible(mode == "gateway")
        adv.box.setVisible(mode == "gateway" and bool(state.conf.get("gateway_advanced")))
        adv.update()
        for s in direct_steps:
            s.w.setVisible(mode == "direct")
        if off:
            return
        net = info["net"]
        have_cli = bool(net and net.get("cli"))
        running = bool(net and net.get("running"))
        st_inst.set(have_cli if net else None,
                    "Tailscale не найден. Установите его, войдите — и вернитесь сюда." if net and not have_cli else "",
                    show_btn=bool(net) and not have_cli)
        login = (net or {}).get("login") or ""
        st_login.set(running if have_cli else False,
                     (_tr("Аккаунт: ") + login) if running and login else
                     ("Откройте Tailscale и войдите (Google, Microsoft, GitHub…). Тот же аккаунт понадобится на телефоне."
                      if have_cli and not running else ""),
                     show_btn=have_cli and not running)
        if mode == "gateway":
            snap = state.gateway.snapshot()
            chosen = [ip for ip in state.gateway.tvs() if any(d["ip"] == ip for d in state.devices)]
            st_tvs.set(bool(chosen or state.gateway.extra()), "" if chosen else "Отметьте телевизоры ниже.")
            for ip, lab in tv_rows.items():
                lab.setText(_port_line(ip, snap) if ip in chosen else "")
                lab.setVisible(bool(lab.text()))
            want, why = awake_wanted(state)
            if not IS_WIN:
                st_awake.w.hide()
            else:
                st_awake.set(True if want else (None if why == "battery" else False), {
                    "held": "На зарядке компьютер не уходит в сон, экран гаснет как обычно. Если закрыть крышку, компьютер уснёт.",
                    "battery": "От батареи компьютер может уснуть — подключите зарядку.",
                    "switched-off": "Выключено: когда компьютер уснёт, ТВ станет недоступен."}.get(why, ""),
                    show_btn=True)
            fw = info["fw"]
            if not IS_WIN:
                st_fw.set(True, "Не нужно на этой системе", show_btn=False)
            else:
                st_fw.set(bool(fw), "Брандмауэр Windows: правило есть" if fw else
                          "Порты или сеть шлюза поменялись — обновите правило." if fw is False and firewall_rule_exists() else
                          "Брандмауэр Windows может не пускать устройства к шлюзу. Правило разрешит только порты ТВ и "
                          "только адреса Tailscale (100.64.0.0/10). Windows спросит разрешение администратора.")
            host = snap["host"]
            ready = bool(host and any(r["ok"] for rows in snap["tvs"].values() for r in rows))
            t = info["test"]
            if t is None:
                st_test.set(None, "Проверяю…" if ready else "")
            else:
                st_test.set(t[0], t[1] or "ТВ не отвечает через шлюз")
            if host:
                st_phone.set(True if t and t[0] else None,
                             _tr("Установите там Tailscale с тем же аккаунтом и добавьте ТВ в Flingport по адресу {ip}.")
                             .replace("{ip}", host))
            else:
                st_phone.set(False, "Tailscale на этом компьютере не подключён. Шлюз включится, когда Tailscale подключится."
                             if net else "")
        else:
            peers = [p for p in (net or {}).get("peers", []) if TS.tv_score(p.get("host", ""), p.get("os", "")) >= 1]
            st_tvts.set(bool(peers) if running else None,
                        (_tr("Найдено ТВ в сети Tailscale: ") + ", ".join(p.get("host", "") for p in peers[:3]))
                        if peers else "Установите Tailscale на ТВ из Google Play и войдите в тот же аккаунт.",
                        show_btn=not peers)
            added = [d for d in state.devices if _is_tailnet_dev(d)]
            st_added.set(bool(added), ", ".join(d.get("name") or d["ip"] for d in added[:3]) if added else
                         "Добавьте его в списке «Телевизоры в сети Tailscale» ниже.")

    def refresh():
        def done(r, e):
            if r:
                info["net"], info["fw"] = r
            render()
        state.bg(lambda: (TS.tailnet(), firewall_current(state.gateway)), done)
        if adv.box.isVisible():
            adv.refresh_ifaces()
        run_test()

    def pick(key):
        set_mode(state, key)
        info["test"] = None
        tv_list(); render()
        QTimer.singleShot(1500, run_test)          # the forwards are up by then
    for key, b in btns.items():
        b.clicked.connect(lambda _=False, k=key: pick(k))

    tv_list()
    render()
    refresh()
    fast = QTimer(gbox, interval=2000)          # ports, connections: from memory, cheap
    fast.timeout.connect(render)
    fast.start()
    slow = QTimer(gbox, interval=15000)         # Tailscale state and the firewall: a process each
    slow.timeout.connect(refresh)
    slow.start()
    return gbox
