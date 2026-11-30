# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
# Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
"""Fast keys over ADB: one long-lived control-only scrcpy session per TV.

`adb shell input keyevent N` starts a new adb process on this computer and a new Java VM
(app_process) on the TV for every press: 300+ ms each, and held keys queue up. Here
scrcpy-server runs once on the TV with video=false audio=false control=true; every press is
two 14-byte INJECT_KEYCODE messages (down, up) over a socket that stays open, so it lands in
a few milliseconds. Same idea as the Android app's FastKeys / ControlSession.

Wire format (scrcpy ≥ 2.0, control socket client → TV, big-endian):
    u8 type = 0 (INJECT_KEYCODE), u8 action (0 down, 1 up), u32 keycode, u32 repeat, u32 metastate

The TV side is the scrcpy-server that ships with the scrcpy Flingport already uses for LIVE; the
server refuses a client of another version, so the version comes from that same scrcpy.
Nothing here runs on the UI thread: `press()` only queues, a worker connects and sends.
Never `adb kill-server` — the adb server is shared with other programs on this computer.
"""
from __future__ import annotations

import os
import queue
import re
import secrets
import socket
import struct
import subprocess
import sys
import threading
import time
from typing import Callable

IDLE_S = 600.0                  # no key for 10 min: the session ends (the next press starts it again)
BACKOFF_S = (2.0, 5.0, 15.0, 30.0, 60.0)   # waits after failed starts in a row
CONNECT_TRIES = 60              # the server creates its socket a moment after it starts: 60 × 100 ms
TYPE_INJECT_KEYCODE = 0
KEY_DOWN, KEY_UP = 0, 1
_KEY = struct.Struct(">BBIII")  # 14 bytes


def key_msg(action: int, keycode: int, repeat: int = 0, meta: int = 0) -> bytes:
    """One INJECT_KEYCODE control message."""
    return _KEY.pack(TYPE_INJECT_KEYCODE, action & 0xFF, keycode & 0xFFFFFFFF,
                     repeat & 0xFFFFFFFF, meta & 0xFFFFFFFF)


def press_msg(keycode: int) -> bytes:
    """A whole press: down then up, in one write."""
    return key_msg(KEY_DOWN, keycode) + key_msg(KEY_UP, keycode)


# ---- a mouse plugged into the TV (UHID, as the Android app's MouseView / ScrcpyProto) ----
TYPE_UHID_CREATE, TYPE_UHID_INPUT, TYPE_UHID_DESTROY = 12, 13, 14
MOUSE_ID = 3
# a 5-button wheel mouse (scrcpy's app/src/hid/hid_mouse.c): 5-byte reports —
# buttons (bit 0 left, 1 right, 2 middle), x, y, wheel, horizontal pan, each -127..127
HID_MOUSE = bytes([
    0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x09, 0x01, 0xA1, 0x00,
    0x05, 0x09, 0x19, 0x01, 0x29, 0x05, 0x15, 0x00, 0x25, 0x01, 0x95, 0x05, 0x75, 0x01, 0x81, 0x02,
    0x95, 0x01, 0x75, 0x03, 0x81, 0x01,
    0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
    0x05, 0x0C, 0x0A, 0x38, 0x02, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x01, 0x81, 0x06,
    0xC0, 0xC0])
LEFT, RIGHT, MIDDLE = 1, 2, 4


def uhid_create(dev_id: int, name: str, desc: bytes, vendor: int = 0, product: int = 0) -> bytes:
    """UHID_CREATE (scrcpy 5: id u16, vendor u16, product u16, name u8-len, descriptor u16-len):
    the server opens /dev/uhid on the TV and Android sees a device plugged in."""
    n = name.encode("utf-8")[:255]
    return struct.pack(">BHHHB", TYPE_UHID_CREATE, dev_id, vendor, product, len(n)) + n + \
        struct.pack(">H", len(desc)) + desc


def uhid_input(dev_id: int, report: bytes) -> bytes:
    return struct.pack(">BHH", TYPE_UHID_INPUT, dev_id, len(report)) + report


def uhid_destroy(dev_id: int) -> bytes:
    return struct.pack(">BH", TYPE_UHID_DESTROY, dev_id)


def _c127(v: int) -> int:
    return max(-127, min(127, int(v)))


def mouse_report(buttons: int, dx: int = 0, dy: int = 0, wheel: int = 0, pan: int = 0) -> bytes:
    """One HID_MOUSE input report; values clamped to -127..127."""
    return struct.pack(">Bbbbb", buttons & 0x1F, _c127(dx), _c127(dy), _c127(wheel), _c127(pan))


def device_path(version: str) -> str:
    """Our own file name (as the Android app's), not scrcpy-server.jar: the desktop scrcpy of
    LIVE pushes that one and removes it on exit."""
    return f"/data/local/tmp/fling-scrcpy-server-{version}.jar"


def server_command(version: str, scid: int) -> str:
    """The TV's sh command line. cleanup=false: Flingport changes no TV setting that needs restoring,
    and with cleanup the server deletes its own jar — the next session would upload it again."""
    return (f"CLASSPATH={device_path(version)} app_process / com.genymobile.scrcpy.Server {version}"
            f" scid={scid:08x} log_level=info tunnel_forward=true video=false audio=false control=true"
            f" send_device_meta=false send_dummy_byte=true"
            f" cleanup=false power_off_on_close=false clipboard_autosync=false stay_awake=false")


# ---------------------------------------------------------------- the server file on this computer

_SERVER_CACHE: dict = {}


def find_server(scrcpy_exe: str | None, run: Callable = subprocess.run) -> tuple[str, str] | None:
    """(local scrcpy-server path, its version) for the scrcpy Flingport uses, else None.
    The version is scrcpy's own (`scrcpy --version`, cached per file)."""
    cands = []
    env = os.environ.get("SCRCPY_SERVER_PATH")
    if env:
        cands.append(env)
    if scrcpy_exe:
        d = os.path.dirname(os.path.realpath(scrcpy_exe))
        cands += [os.path.join(d, "scrcpy-server"),
                  os.path.join(d, "..", "share", "scrcpy", "scrcpy-server")]
    if sys.platform != "win32":
        cands += ["/usr/share/scrcpy/scrcpy-server", "/usr/local/share/scrcpy/scrcpy-server",
                  "/opt/homebrew/share/scrcpy/scrcpy-server", "/snap/scrcpy/current/usr/share/scrcpy/scrcpy-server"]
    path = next((os.path.normpath(c) for c in cands if c and os.path.isfile(c)), None)
    if not path or not scrcpy_exe:
        return None
    try:
        key = (scrcpy_exe, os.path.getmtime(scrcpy_exe), path, os.path.getsize(path))
    except OSError:
        return None
    if key not in _SERVER_CACHE:
        ver = None
        try:
            r = run([scrcpy_exe, "--version"], capture_output=True, text=True, timeout=8,
                    encoding="utf-8", errors="replace")
            m = re.search(r"scrcpy\s+v?(\d+(?:\.\d+)+)", (r.stdout or "") + (r.stderr or ""))
            ver = m.group(1) if m else None
        except Exception as e:
            print("fastkeys: scrcpy --version:", e, flush=True)
        _SERVER_CACHE[key] = ver
    ver = _SERVER_CACHE[key]
    return (path, ver) if ver else None


# ---------------------------------------------------------------- one TV

class FastKeys:
    """The control-only scrcpy session of one TV.

    adb():     path of the adb to run (Flingport's, may change in the Tools window)
    serial():  `ip:port` for adb -s (the port that last worked)
    server():  (local scrcpy-server, version) or None
    run/popen: subprocess.run / Popen without a console window (fling_platform)
    fallback:  fallback(keycode) — the old way, for presses that were queued but couldn't be sent
    """

    def __init__(self, ip: str, adb: Callable[[], str], serial: Callable[[], str],
                 server: Callable[[], tuple[str, str] | None], run: Callable = subprocess.run,
                 popen: Callable = subprocess.Popen, fallback: Callable[[int], None] | None = None,
                 log: Callable[[str], None] | None = None, idle: float = IDLE_S,
                 connect: Callable = socket.create_connection):
        self.ip = ip
        self._adb, self._serial, self._server = adb, serial, server
        self._run, self._popen, self._connect = run, popen, connect
        self._fallback = fallback
        self._log = log or (lambda m: print(m, flush=True))
        self._idle = idle
        self._lock = threading.Lock()
        self._q: queue.Queue = queue.Queue()
        self._sock: socket.socket | None = None
        self._proc: subprocess.Popen | None = None
        self._fwd: tuple[str, int] | None = None        # (serial, local port)
        self._worker: threading.Thread | None = None
        self._ready = False
        self._stopped = False
        self._fails = 0
        self._next_try = 0.0
        self._last_key = time.monotonic()
        self._srv_log: list[str] = []
        self.version: str | None = None
        self._plugs: dict[int, bytes] = {}   # UHID devices: plugged again on every new session

    # ------------------------------------------------------------ API (any thread)

    @property
    def ready(self) -> bool:
        return self._ready

    def press(self, keycode: int) -> bool:
        """Queue one press. False when the session isn't up (it is started in the background):
        the caller sends this press the old way."""
        self._last_key = time.monotonic()
        with self._lock:
            if self._stopped:
                return False
            if self._ready:
                self._q.put(int(keycode))
                return True
            self._ensure_worker()
        return False

    def send(self, msg: bytes) -> bool:
        """Queue a raw control message (UHID input…). False when the session isn't up yet
        (it starts in the background): the message is dropped — a pointer move needs no retry."""
        self._last_key = time.monotonic()
        with self._lock:
            if self._stopped:
                return False
            if self._ready:
                self._q.put(bytes(msg))
                return True
            self._ensure_worker()
        return False

    def plug(self, dev_id: int, create: bytes):
        """A UHID device on the TV for as long as it is plugged (sent again after a reconnect)."""
        with self._lock:
            self._plugs[dev_id] = bytes(create)
        if not self.send(create):
            self.start()

    def unplug(self, dev_id: int):
        with self._lock:
            had = self._plugs.pop(dev_id, None)
        if had is not None:
            self.send(uhid_destroy(dev_id))

    def start(self):
        """Start the session in the background (no press)."""
        with self._lock:
            if not self._stopped:
                self._last_key = time.monotonic()
                self._ensure_worker()

    def stop(self, wait: float = 0.0):
        """End for good (quit, another TV). The worker cleans up (closes the socket, so the server
        on the TV exits, and removes the forward); `wait` > 0 waits that long for it (quit)."""
        with self._lock:
            self._stopped = True
            self._ready = False
        self._q.put(None)
        w = self._worker
        if w is None or not w.is_alive():
            self._teardown()
        elif wait > 0:
            w.join(wait)

    # ------------------------------------------------------------ worker

    def _ensure_worker(self):        # under _lock
        if self._worker and self._worker.is_alive():
            return
        if time.monotonic() < self._next_try:
            return
        self._worker = threading.Thread(target=self._main, daemon=True, name=f"fastkeys-{self.ip}")
        self._worker.start()

    def _main(self):
        try:
            t0 = time.monotonic()
            self._open()
            with self._lock:
                if self._stopped:
                    raise _Stopped()
                self._fails, self._ready = 0, True
                for create in self._plugs.values():   # devices plugged before this session
                    self._q.put(create)
            self._log(f"fastkeys: {self.ip} ready in {int((time.monotonic() - t0) * 1000)} ms"
                      f" (scrcpy-server {self.version})")
            self._loop()
        except _Stopped:
            pass
        except Exception as e:
            with self._lock:
                self._fails += 1
                self._next_try = time.monotonic() + BACKOFF_S[min(self._fails, len(BACKOFF_S)) - 1]
            self._log(f"fastkeys: {self.ip} not started: {e}")
        finally:
            with self._lock:
                self._ready = False
            self._teardown()
            self._drain_to_fallback()

    def _loop(self):
        while True:
            try:
                code = self._q.get(timeout=1.0)
            except queue.Empty:
                if self._stopped:
                    return
                if time.monotonic() - self._last_key > self._idle:
                    self._log(f"fastkeys: {self.ip} idle, closing")
                    return
                if self._proc is not None and self._proc.poll() is not None:
                    raise OSError("the server on the TV exited")
                continue
            if code is None:
                return
            try:
                self._sock.sendall(code if isinstance(code, bytes) else press_msg(code))
            except OSError as e:
                if not isinstance(code, bytes):
                    self._give_back(code)
                with self._lock:
                    self._next_try = 0.0              # a dropped link: the next press tries again
                raise OSError(f"send: {e}")

    def _give_back(self, code):
        if self._fallback:
            try:
                self._fallback(code)
            except Exception as e:
                self._log(f"fastkeys: fallback: {e}")

    def _drain_to_fallback(self):
        while True:
            try:
                code = self._q.get_nowait()
            except queue.Empty:
                return
            if code is not None and not isinstance(code, bytes):
                self._give_back(code)

    # ------------------------------------------------------------ session

    def _adbx(self, *args, timeout=15) -> subprocess.CompletedProcess:
        return self._run([self._adb(), "-s", self._serial(), *args], capture_output=True, text=True,
                         timeout=timeout, encoding="utf-8", errors="replace")

    def _open(self):
        srv = self._server()
        if not srv:
            raise OSError("no scrcpy-server on this computer")
        local, version = srv
        self.version = version
        self._push(local, version)
        serial = self._serial()
        scid = secrets.randbits(31)
        r = self._adbx("forward", "tcp:0", f"localabstract:scrcpy_{scid:08x}", timeout=8)
        port = (r.stdout or "").strip().splitlines()[-1:] or [""]
        if r.returncode != 0 or not port[0].isdigit():
            raise OSError(f"adb forward: {(r.stderr or r.stdout or '').strip()[:160]}")
        self._fwd = (serial, int(port[0]))
        self._proc = self._popen([self._adb(), "-s", serial, "shell", server_command(version, scid)],
                                 stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        threading.Thread(target=self._read_log, args=(self._proc,), daemon=True,
                         name=f"fastkeys-log-{self.ip}").start()
        self._sock = self._dial(self._fwd[1])
        threading.Thread(target=self._drain_socket, args=(self._sock,), daemon=True,
                         name=f"fastkeys-rx-{self.ip}").start()

    def _push(self, local: str, version: str):
        """Upload the server only when the TV has no file of the same size under our name."""
        remote = device_path(version)
        size = os.path.getsize(local)
        r = self._adbx("shell", f"stat -c %s {remote} 2>/dev/null", timeout=8)
        if r.returncode == 0 and (r.stdout or "").strip() == str(size):
            return
        r = self._adbx("push", local, remote, timeout=60)
        if r.returncode != 0:
            raise OSError(f"adb push: {(r.stderr or r.stdout or '').strip()[:160]}")

    def _dial(self, port: int) -> socket.socket:
        """adb forward accepts the TCP connection even before the server listens; the server's
        dummy byte says it is really there (EOF instead: not yet, try again)."""
        for _ in range(CONNECT_TRIES):
            if self._stopped:
                raise _Stopped()
            if self._proc is not None and self._proc.poll() is not None:
                time.sleep(0.2)                         # let its last words arrive
                raise OSError(self._why() or "the server on the TV exited")
            s = None
            try:
                s = self._connect(("127.0.0.1", port), 3)
                s.settimeout(3)
                if s.recv(1):
                    s.settimeout(None)
                    try:
                        s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)   # each press goes now
                    except OSError:
                        pass
                    return s
            except OSError:
                pass
            if s is not None:
                try:
                    s.close()
                except OSError:
                    pass
            time.sleep(0.1)
        raise OSError(self._why() or "no answer from scrcpy-server")

    def _why(self) -> str | None:
        lines = [x.strip() for x in self._srv_log if x.strip()]
        for x in reversed(lines):
            if x.startswith("ERROR") or "Exception" in x:
                return x[:200]
        return lines[-1][:200] if lines else None

    def _read_log(self, proc):
        try:
            for raw in iter(proc.stdout.readline, b""):
                line = raw.decode("utf-8", "replace").rstrip()
                if line:
                    self._srv_log.append(line)
                    del self._srv_log[:-40]
        except Exception:
            pass

    def _drain_socket(self, s):
        """Device messages (clipboard, acks) aren't used, but are read so the socket never fills;
        EOF means the server is gone."""
        try:
            while s.recv(4096):
                pass
        except OSError:
            pass
        if s is self._sock and self._ready:
            self._log(f"fastkeys: {self.ip} the TV closed the session")
            with self._lock:
                self._ready = False
            self._q.put(None)          # the worker ends; the next press starts a new session

    def _teardown(self):
        s, self._sock = self._sock, None
        if s is not None:
            try:
                s.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
            try:
                s.close()                       # the server exits when its control socket closes
            except OSError:
                pass
        p, self._proc = self._proc, None
        if p is not None:
            try:
                p.wait(timeout=2)
            except Exception:
                try:
                    p.kill()
                except Exception:
                    pass
        fwd, self._fwd = self._fwd, None
        if fwd is not None:
            try:
                self._run([self._adb(), "-s", fwd[0], "forward", "--remove", f"tcp:{fwd[1]}"],
                          capture_output=True, timeout=6)
            except Exception:
                pass


class _Stopped(Exception):
    pass
