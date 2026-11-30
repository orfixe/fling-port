# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
# Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
"""The real names and icons of the TV's apps, read on the TV itself — as the phone app does.

ADB alone gives only package names (labels and icons are resources inside each APK). So a
small program (tv-icons.dex, source android/tvtool/Icons.java) is pushed to /data/local/tmp —
as scrcpy-server is — and run with app_process: it asks the TV's PackageManager and prints
"package TAB label TAB base64 PNG" per app. It reads only; nothing on the TV is changed.

Icons are kept in Flingport's data folder (tv-icons/<package>.png), names beside them
(names.json), so the tiles show them later without ADB. Nothing goes onto the TV unasked:
the helper runs only once the person said yes (conf "tv_helper": "yes" | "no").

Everything that talks to the TV here blocks: call it off the UI thread.
"""
from __future__ import annotations

import base64
import hashlib
import json
import os
import re
import sys
import threading

import fling_platform as P

DEX = "tv-icons.dex"
DEVICE_PATH = "/data/local/tmp/fling-icons.dex"       # the same file the phone app keeps there
SIZE = 192
PKG_RE = re.compile(r"[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+")
DIR = os.path.join(P.DATA, "tv-icons")
NAMES = os.path.join(DIR, "names.json")
_RUN = f"CLASSPATH={DEVICE_PATH} app_process / app.fling.tv.Icons "

_lock = threading.Lock()
_labels: dict[str, str] | None = None
_checked: set[str] = set()          # TVs whose copy of the helper is known to be this one
version = 0                         # grows when names or icons arrive: the tiles redraw


def dex_path() -> str | None:
    here = os.path.dirname(os.path.abspath(__file__))
    for p in (os.path.join(getattr(sys, "_MEIPASS", "") or here, "assets", DEX),
              os.path.join(os.path.dirname(sys.executable), "assets", DEX),
              os.path.join(here, DEX),
              os.path.join(here, "..", "android", "assets", DEX)):
        if os.path.isfile(p):
            return p
    return None


def available() -> bool:
    return dex_path() is not None


def allowed(conf: dict) -> bool:
    return conf.get("tv_helper") == "yes"


def asked(conf: dict) -> bool:
    return conf.get("tv_helper") in ("yes", "no")


def _names() -> dict[str, str]:
    global _labels
    if _labels is None:
        try:
            with open(NAMES, encoding="utf-8") as f:
                got = json.load(f)
            _labels = {k: v for k, v in got.items() if isinstance(k, str) and isinstance(v, str)}
        except Exception:
            _labels = {}
    return _labels


def label(pkg: str | None) -> str | None:
    """The app's own name as the TV shows it, read before; or None."""
    return _names().get(pkg) if pkg else None


def icon_file(pkg: str | None) -> str | None:
    """The icon read from the TV before (a PNG file), or None."""
    if not pkg or not PKG_RE.fullmatch(pkg):
        return None
    p = os.path.join(DIR, pkg + ".png")
    return p if os.path.isfile(p) else None


def missing(pkgs) -> list[str]:
    return [p for p in dict.fromkeys(pkgs) if p and PKG_RE.fullmatch(p) and not icon_file(p)]


def _run(adb, ip: str, args: str, timeout: int) -> str:
    """adb(ip, [args…], timeout) → CompletedProcess (fling_app.adb_cmd). Pushes the helper when
    the TV has another version (or none), then runs it."""
    dex = dex_path()
    if not dex:
        raise OSError("tv-icons.dex is missing from this Flingport")
    if ip not in _checked:
        with open(dex, "rb") as f:
            want = hashlib.sha256(f.read()).hexdigest()
        have = (adb(ip, ["shell", f"sha256sum {DEVICE_PATH} 2>/dev/null"], 8).stdout or "").strip()
        if not have.startswith(want):
            r = adb(ip, ["push", dex, DEVICE_PATH], 30)
            if r.returncode != 0:
                raise OSError((r.stderr or r.stdout or "adb push failed").strip()[-200:])
    r = adb(ip, ["shell", _RUN + args], timeout)
    out = r.stdout or ""
    if ip in _checked and ("ClassNotFoundException" in out or "inaccessible or not found" in out):
        adb(ip, ["push", dex, DEVICE_PATH], 30)        # the file went away meanwhile: again
        out = adb(ip, ["shell", _RUN + args], timeout).stdout or ""
    _checked.add(ip)
    return out


def run_agent(adb, ip: str, args: str = "health", timeout: int = 20) -> str:
    """The one-off Fling Agent check (app.fling.tv.Agent in the same dex): the TV's state and
    problems for a TV without the Fling Agent app. Reads only."""
    _run(adb, ip, "info", 15)                      # pushes the dex when the TV has another one
    r = adb(ip, ["shell", f"CLASSPATH={DEVICE_PATH} app_process / app.fling.tv.Agent {args}"], timeout)
    return r.stdout or ""


def _save(out: str, only=None) -> list[str]:
    """"pkg TAB label TAB png" lines → files and names; the packages that came with an icon."""
    global version
    got, names = [], {}
    os.makedirs(DIR, exist_ok=True)
    for line in out.splitlines():
        f = line.strip("\r\n").split("\t")
        if len(f) < 3 or not PKG_RE.fullmatch(f[0]) or (only is not None and f[0] not in only) or not f[2].strip():
            continue
        try:
            png = base64.b64decode(f[2].strip(), validate=False)
        except Exception:
            continue
        if not png.startswith(b"\x89PNG") or len(png) > 2_000_000:
            continue
        tmp = os.path.join(DIR, f"{f[0]}.{os.getpid()}.tmp")
        with open(tmp, "wb") as o:
            o.write(png)
        os.replace(tmp, os.path.join(DIR, f[0] + ".png"))
        if f[1].strip():
            names[f[0]] = f[1].strip()[:80]
        got.append(f[0])
    with _lock:
        if names:
            all_ = _names()
            all_.update(names)
            tmp = f"{NAMES}.{os.getpid()}.tmp"
            with open(tmp, "w", encoding="utf-8") as o:
                json.dump(all_, o, ensure_ascii=False, indent=0)
            os.replace(tmp, NAMES)
        if got:
            version += 1
    return got


def fetch(adb, ip: str, pkgs) -> list[str]:
    """Names and icons of these packages from the TV; the ones that came back."""
    ok = [p for p in dict.fromkeys(pkgs) if p and PKG_RE.fullmatch(p)]   # validated: they go through the TV's shell
    if not ok:
        return []
    return _save(_run(adb, ip, " ".join([str(SIZE), *ok]), 60), set(ok))


def all_apps(adb, ip: str) -> list[str]:
    """Every app the TV's launcher lists, with its name and icon saved; the packages, in order."""
    return _save(_run(adb, ip, f"apps {SIZE}", 90))
