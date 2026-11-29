# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
"""This computer as a gateway to the TVs at home, over Tailscale.

Tailscale on the TV is no longer needed: the computer at home already is on the tailnet and
on the TV's network, so Fling forwards the TV's ports from the computer's tailnet address
to the TV. A phone or a laptop away from home adds the TV by the *computer's* Tailscale
address — and gets the remote, ADB (apps, files, LIVE) and Cast as if it were the TV.

  phone (tailnet) ──► 100.x.y.z:5555 (this PC) ──► 192.0.2.20:5555 (the TV, home network)

Rules that keep it safe and fast:
  * listens only on this computer's Tailscale IPv4 — never 0.0.0.0, never the home network
    or the internet; and accepts only tailnet addresses (100.64.0.0/10) as the other end;
  * Windows: SO_EXCLUSIVEADDRUSE, so no other program can take over a forwarded port;
  * TCP_NODELAY and keep-alive on both legs: a key press is a few bytes and goes at once;
  * every TV keeps its standard ports (ADB 5555, remote 6466/6467, Cast 8009, Samsung
    8001/8002/9197…), so Fling elsewhere finds them by itself. Two TVs that need the same port
    can't share one computer address: the second one's clashing ports are reported, not taken.

Pure sockets and threads, no Qt: `Gateway` is driven by fling_app (start / apply / stop) and
read by the UI through `snapshot()`. The settings card and the tray item are at the bottom."""
from __future__ import annotations

import socket
import sys
import threading
import time

import fling_platform as P

F = None          # fling_app, set by fling_app right after the import

IS_WIN = sys.platform == "win32"

# What a TV of each kind listens on (service name → ports). The ADB port is the one Fling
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


def _tune(s: socket.socket):
    for opt in ((socket.IPPROTO_TCP, socket.TCP_NODELAY, 1), (socket.SOL_SOCKET, socket.SO_KEEPALIVE, 1),
                (socket.SOL_SOCKET, socket.SO_RCVBUF, BUF), (socket.SOL_SOCKET, socket.SO_SNDBUF, BUF)):
        try:
            s.setsockopt(*opt)
        except OSError:
            pass


def _pump(src: socket.socket, dst: socket.socket, counter: list):
    """src → dst until src closes; then half-close dst so the other direction can finish."""
    try:
        while True:
            data = src.recv(BUF)
            if not data:
                break
            dst.sendall(data)
            counter[0] += len(data)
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
        if self.sock:
            try:
                self.sock.close()
            except OSError:
                pass
            self.sock = None

    def _accept(self):
        while not self._closed:
            try:
                c, addr = self.sock.accept()
            except OSError:
                return
            if not is_tailnet_ip(addr[0]):        # only the tailnet: belt and braces
                c.close()
                continue
            threading.Thread(target=self._serve, args=(c, addr[0]), daemon=True).start()

    def _serve(self, c: socket.socket, peer: str):
        self.last_peer, self.last_at = peer, time.time()
        try:
            t = socket.create_connection((self.tv_ip, self.tv_port), timeout=CONNECT_TIMEOUT)
        except OSError as e:
            self.fail = str(e.strerror or e)
            c.close()
            return
        self.fail = ""
        t.settimeout(None)
        _tune(c); _tune(t)
        self.active += 1
        self.total += 1
        try:
            back = threading.Thread(target=_pump, args=(t, c, self.bytes), daemon=True)
            back.start()
            _pump(c, t, self.bytes)
            back.join()
        finally:
            self.active -= 1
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
        return "нет адреса Tailscale"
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

    conf["gateway"] = {"on": bool, "tvs": [ip, …]}. `resolve(ip)` → (name, kind, adb port)
    or None comes from fling_app (the TV list); `tailnet_ip()` → this computer's 100.x or ""."""

    def __init__(self, conf: dict, resolve, tailnet_ip, on_change=None):
        self.conf = conf
        self.resolve = resolve
        self.tailnet_ip = tailnet_ip
        self.on_change = on_change or (lambda: None)
        self.host = ""
        self.forwards: dict[int, Forward] = {}
        self.clashes: list[tuple[str, int, str]] = []     # (tv ip, port, other tv's name)
        self.error = ""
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
        if not self.on or not self.tvs():
            self.error = ""
            self.stop()
            self.host = ""
            return
        host = self.tailnet_ip() or ""
        self.error = "" if host else "no-tailnet"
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
                "clashes": list(self.clashes), "active": sum(f.active for f in fw)}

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

def firewall_rule_exists() -> bool | None:
    if not IS_WIN:
        return None
    try:
        r = P.run(["netsh", "advfirewall", "firewall", "show", "rule", f"name={FIREWALL_RULE}"],
                  capture_output=True, text=True, timeout=8, encoding="oem", errors="replace")
    except Exception:
        return None
    return r.returncode == 0 and FIREWALL_RULE in (r.stdout or "")


def firewall_allow() -> bool:
    """One inbound rule, made with the user's consent (UAC): TCP to the known TV ports, only
    from tailnet addresses. Returns True when the elevated netsh was started."""
    if not IS_WIN:
        return False
    import ctypes
    ports = ",".join(str(p) for p in ALL_PORTS)
    cmd = (f'/c netsh advfirewall firewall delete rule name="{FIREWALL_RULE}" >nul 2>&1 & '
           f'netsh advfirewall firewall add rule name="{FIREWALL_RULE}" dir=in action=allow '
           f'protocol=TCP localport={ports} remoteip={TAILNET_CIDR} profile=any')
    try:
        rc = ctypes.windll.shell32.ShellExecuteW(None, "runas", "cmd.exe", cmd, None, 0)
    except Exception:
        return False
    return rc > 32


# ---------------------------------------------------------------- texts

PHRASES = [
    ("ПК как шлюз к ТВ", "This computer as a gateway to the TV"),
    ("Tailscale на телевизоре не нужен: телефон или ноутбук вне дома подключается к ТВ через этот компьютер. "
     "Fling слушает только адрес Tailscale этого компьютера и пускает только устройства вашей сети Tailscale.",
     "No Tailscale on the TV needed: a phone or laptop away from home reaches the TV through this computer. "
     "Fling listens only on this computer's Tailscale address and lets in only devices on your tailnet."),
    ("Шлюз к ТВ через Tailscale", "TV gateway over Tailscale"),
    ("Какие ТВ доступны через шлюз", "Which TVs the gateway serves"),
    ("На телефоне или ноутбуке добавьте ТВ по адресу ", "On the phone or laptop, add the TV by the address "),
    (" — это адрес этого компьютера в Tailscale.", " — that's this computer's Tailscale address."),
    ("Tailscale на этом компьютере не подключён — шлюз включится сам, когда он подключится.",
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
    ("Шлюз: ", "Gateway: "),
    ("Шлюз выключен", "Gateway off"),
    ("Шлюз ждёт Tailscale", "Gateway waits for Tailscale"),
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
    return gw


def save(state):
    F.save_conf(state.conf)
    state.gateway.apply()


def tray_label(state) -> str:
    gw = getattr(state, "gateway", None)
    if not gw or not gw.on:
        return "Шлюз к ТВ через Tailscale"
    snap = gw.snapshot()
    if snap["error"] == "no-tailnet":
        return "Шлюз ждёт Tailscale"
    return "Шлюз: " + snap["host"] + (f" · {snap['active']}" if snap["active"] else "")


def toggle(state):
    gw = state.gateway
    gw.cfg["on"] = not gw.on
    if gw.on and not gw.tvs() and state.device:          # first switch-on: the current TV
        gw.cfg["tvs"] = [state.device["ip"]]
    save(state)


# ---------------------------------------------------------------- Settings → Remote access: modes + guide

MODES = (
    ("off", "Только дома", "Удалённого доступа нет: Fling работает с ТВ в домашней сети."),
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
    ("Удалённого доступа нет: Fling работает с ТВ в домашней сети.",
     "No remote access: Fling works with the TV on the home network."),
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
    ("Установите там Tailscale с тем же аккаунтом и добавьте ТВ в Fling по адресу {ip}.",
     "Install Tailscale there with the same account and add the TV in Fling by the address {ip}."),
    ("Tailscale на телевизоре", "Tailscale on the TV"),
    ("Установите Tailscale на ТВ из Google Play и войдите в тот же аккаунт.",
     "Install Tailscale on the TV from Google Play and sign in with the same account."),
    ("Найдено ТВ в сети Tailscale: ", "TVs on the tailnet: "),
    ("Установить на ТВ…", "Install on the TV…"),
    ("ТВ добавлен в Fling", "The TV is added to Fling"),
    ("Добавьте его в списке «Телевизоры в сети Tailscale» ниже.",
     "Add it in the “TVs on the tailnet” list below."),
    ("Удалённый доступ выключен. Выберите режим выше, Fling проведёт по шагам.",
     "Remote access is off. Pick a mode above and Fling walks you through it."),
    ("Не нужно на этой системе", "Not needed on this system"),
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
            f"QPushButton:checked{{background:{css(T.accent)};border-color:{css(T.accent)};color:white}}")
        group.addButton(b); btns[key] = b
        seg.addWidget(b, 1)
    lay.addLayout(seg)
    desc = S.note("")
    lay.addWidget(desc)
    v.addWidget(box)

    v.addWidget(S.section("Подключение по шагам"))
    gbox, lay = S.card()
    lay.setSpacing(4)
    off_note = S.note("Удалённый доступ выключен. Выберите режим выше, Fling проведёт по шагам.")
    lay.addWidget(off_note)
    st_inst = _Step(lay, "Tailscale установлен на этом компьютере",
                    S.button("Скачать Tailscale", lambda: QDesktopServices.openUrl(QUrl(TS.DOWNLOAD)), primary=True))
    st_login = _Step(lay, "Вход в Tailscale выполнен", S.button("Открыть Tailscale", _open_tailscale_app, primary=True))
    st_tvs = _Step(lay, "ТВ для шлюза выбраны")
    tv_box = QWidget(); tv_lay = QVBoxLayout(tv_box); tv_lay.setContentsMargins(28, 0, 0, 4); tv_lay.setSpacing(4)
    lay.addWidget(tv_box)
    st_fw = _Step(lay, "Брандмауэр пускает устройства Tailscale",
                  S.button("Разрешить в брандмауэре", lambda: (firewall_allow(), QTimer.singleShot(5000, refresh))))
    st_test = _Step(lay, "ТВ отвечает через шлюз")
    st_phone = _Step(lay, "Телефон или ноутбук")
    st_phone.note.setTextInteractionFlags(Qt.TextInteractionFlag.TextSelectableByMouse)   # the address copies from here
    st_tvts = _Step(lay, "Tailscale на телевизоре",
                    S.button("Установить на ТВ…", lambda: TS.install_tailscale_on_tv(state)))
    st_added = _Step(lay, "ТВ добавлен в Fling")
    v.addWidget(gbox)

    gw_steps = (st_tvs, st_fw, st_test, st_phone)
    direct_steps = (st_tvts, st_added)
    info = {"net": None, "fw": None, "test": None}
    tv_rows: dict = {}

    def run_test():
        """By itself, with the slow refresh: Fling connects to its own forward like the phone would."""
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
            st_tvs.set(bool(chosen), "" if chosen else "Отметьте телевизоры ниже.")
            for ip, lab in tv_rows.items():
                lab.setText(_port_line(ip, snap) if ip in chosen else "")
                lab.setVisible(bool(lab.text()))
            fw = info["fw"]
            if not IS_WIN:
                st_fw.set(True, "Не нужно на этой системе", show_btn=False)
            else:
                st_fw.set(bool(fw), "Брандмауэр Windows: правило есть" if fw else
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
                             _tr("Установите там Tailscale с тем же аккаунтом и добавьте ТВ в Fling по адресу {ip}.")
                             .replace("{ip}", host))
            else:
                st_phone.set(False, "Tailscale на этом компьютере не подключён — шлюз включится сам, когда он подключится."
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
        state.bg(lambda: (TS.tailnet(), firewall_rule_exists()), done)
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
