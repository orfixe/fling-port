# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
# Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
"""Typing on the TV over ADB in any alphabet, through Flingport's own keyboard on the TV.

Android's `input text` knows only Latin letters, digits and signs. Flingport's keyboard
(android/tvkeyboard, the same small APK the phone app uses) is an input method that draws
nothing and takes text from Flingport over ADB: the PC switches the TV to it, sends the text and
hands the TV back to the keyboard it had — all within a second.

Protocol (android/tvkeyboard/FlingKeyboard.java): the abstract socket "fling-kb" on the TV,
reachable only by the shell user (adb forward), one UTF-8 line per command:
  V <ime id>      the keyboard to go back to
  S <base64>      the focused field becomes exactly this text
  E               the field's action (search / go), else Enter
  X               hand the TV back to the previous keyboard
"""
from __future__ import annotations

import base64
import os
import socket
import sys
import time

PKG = "app.fling.keyboard"
IME = "app.fling.keyboard/.FlingKeyboard"
SOCKET = "fling-kb"
BRIDGE = "com.google.android.tv.remote.service"   # the remote service's IME: never set by hand
APK = "tv-keyboard.apk"


def apk_path() -> str | None:
    """The bundled APK: next to the frozen app, next to this file (Linux install) or in the repo."""
    here = os.path.dirname(os.path.abspath(__file__))
    for p in (os.path.join(getattr(sys, "_MEIPASS", "") or here, "assets", APK),
              os.path.join(here, APK),
              os.path.join(here, "..", "android", "assets", APK)):
        if os.path.isfile(p):
            return os.path.abspath(p)
    return None


def type_text(adb, text: str, enter: bool = False) -> None:
    """Put `text` into the TV's focused field. `adb(args, timeout)` runs `adb -s <tv> …` and
    returns a CompletedProcess. Blocking (call it off the UI thread); raises OSError."""
    def sh(cmd: str, t: float = 8) -> str:
        r = adb(["shell", cmd], t)
        return (r.stdout or "") + (r.stderr or "")

    if PKG not in sh(f"pm path {PKG}"):
        apk = apk_path()
        if not apk:
            raise OSError("tv-keyboard.apk is missing from this Flingport")
        r = adb(["install", "-r", apk], 90)
        if "Success" not in (r.stdout or "") + (r.stderr or ""):
            raise OSError(((r.stderr or r.stdout or "").strip() or "install failed")[:200])
    prev = sh("settings get secure default_input_method").strip().splitlines()
    prev = prev[0].strip() if prev else ""
    if prev == IME or prev.startswith(BRIDGE):
        # Ours left over, or the remote service's bridge (it crashes when set by hand):
        # go back to the TV's first ordinary keyboard instead.
        prev = next((l.strip() for l in sh("ime list -s").splitlines()
                     if l.strip() and l.strip() != IME and not l.strip().startswith(BRIDGE)), "")
    sh(f"ime enable {IME} >/dev/null 2>&1; ime set {IME}")
    r = adb(["forward", "tcp:0", f"localabstract:{SOCKET}"], 8)
    port = (r.stdout or "").strip()
    if not port.isdigit():
        raise OSError(((r.stderr or r.stdout or "").strip() or "adb forward failed")[:200])
    try:
        s = None
        for _ in range(25):                       # the keyboard starts its socket when switched on
            try:
                c = socket.create_connection(("127.0.0.1", int(port)), timeout=2)
            except OSError:
                time.sleep(0.15)
                continue
            # adb accepts the local end at once; nobody listening on the TV → it closes it
            c.settimeout(0.25)
            try:
                closed = c.recv(1) == b""
            except socket.timeout:
                closed = False                    # open and quiet: the keyboard is there
            except OSError:
                closed = True
            if not closed:
                c.settimeout(5)
                s = c
                break
            c.close()
            time.sleep(0.15)
        if s is None:
            raise OSError("the TV keyboard did not answer")
        with s:
            lines = []
            if prev:
                lines.append(f"V {prev}")
            lines.append("S " + base64.b64encode(text.encode("utf-8")).decode("ascii"))
            if enter:
                lines.append("E")
            lines.append("X")                      # back to the TV's own keyboard
            s.sendall(("\n".join(lines) + "\n").encode("utf-8"))
            time.sleep(0.3)                        # let it read before the line closes
    finally:
        adb(["forward", "--remove", f"tcp:{port}"], 5)
        # The keyboard hands the TV back itself, but Android lets an input method switch only
        # while a field is focused: make sure the TV's own keyboard is back in any case.
        if prev:
            for _ in range(3):
                if sh("settings get secure default_input_method").strip() != IME:
                    break
                sh(f"ime set {prev}")
                time.sleep(0.2)
