# SPDX-License-Identifier: MIT
"""Flingport on the computer against a real Samsung TV that already allowed it: the TV's own
network remote (keys) and its volume, each checked by asking the TV for its level.

    python desktop/tests/e2e_samsung.py <the TV's address>

Not a unit test. A temporary profile; the TV's entry and its permission are copied from the
real fling.json (read only), so the TV shows no new "Allow?". The volume goes one step up and
back, two steps down and back, mute on and off: it ends where it was."""
from __future__ import annotations

import json
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
DESKTOP = os.path.dirname(HERE)


def real_conf() -> dict:
    for p in (os.path.join(os.environ.get("APPDATA") or "", "Fling", "fling.json"),
              os.path.expanduser("~/.config/fling.json")):
        try:
            with open(p, encoding="utf-8") as f:
                return json.load(f)
        except (OSError, ValueError):
            pass
    return {}


def main():
    ip = next((a for a in sys.argv[1:] if not a.startswith("-")), "")
    if "--child" in sys.argv:
        return child(ip)
    sam = real_conf().get("samsung") or {}
    tv = next((t for t in sam.get("tvs") or [] if t.get("ip") == ip), None)
    tokens = {k: v for k, v in (sam.get("tokens") or {}).items() if tv and k in (tv.get("mac"), tv.get("ip"))}
    if not tv or not tokens:
        print("this TV isn't in Flingport's settings, or it never allowed Flingport:", ip or "(no address)")
        return 2
    with tempfile.TemporaryDirectory(prefix="fling-e2e-") as tmp:
        roam, local = os.path.join(tmp, "Roaming"), os.path.join(tmp, "Local")
        for d in (os.path.join(roam, "Fling"), os.path.join(local, "Fling"), os.path.join(tmp, ".config")):
            os.makedirs(d)
        dev = dict(tv, kind="samsung")
        conf = {"lang": "en", "welcome_done": "9.9.9", "check_updates": False, "devices": [dev], "device": dev,
                "samsung": {"tvs": [tv], "tokens": tokens}}
        for path in (os.path.join(roam, "Fling", "fling.json"), os.path.join(tmp, ".config", "fling.json")):
            with open(path, "w", encoding="utf-8") as f:
                json.dump(conf, f)
        env = dict(os.environ, APPDATA=roam, LOCALAPPDATA=local, HOME=tmp, XDG_CONFIG_HOME=tmp,
                   QT_QPA_PLATFORM="offscreen", FLING_NO_GUARD="1", PYTHONIOENCODING="utf-8")
        return subprocess.run([sys.executable, os.path.abspath(__file__), "--child", ip],
                              env=env, cwd=DESKTOP, timeout=300).returncode


def child(ip: str) -> int:
    sys.path.insert(0, DESKTOP)
    from PyQt6.QtCore import QTimer
    from PyQt6.QtWidgets import QApplication
    import fling_platform as P
    P.RemoteKeyHook.start = lambda self, *a, **k: None
    P.GlobalHotkey.start = lambda self, *a, **k: None
    P.notify = lambda *a, **k: None
    import fling_app as A
    import fling_remote as R
    import fling_tvaudio as TA

    app = QApplication(sys.argv)
    app.setQuitOnLastWindowClosed(False)
    A.T = A.Theme(app, A.load_conf())
    state = A.State()
    state.panel_visible = lambda: True
    results = []

    def check(name, ok, detail=""):
        results.append((name, bool(ok), detail))
        print(("PASS  " if ok else "FAIL  ") + name + (f"  [{detail}]" if detail else ""), flush=True)

    def level():
        try:
            return TA.read_volume(ip)
        except (OSError, ValueError) as e:
            return None, repr(e)

    steps = []

    def step(fn, wait=0.0):
        steps.append((fn, wait))

    def run_next():
        if not steps:
            bad = [r for r in results if not r[1]]
            print(f"\n{len(results) - len(bad)} of {len(results)} checks passed", flush=True)
            os._exit(1 if bad else 0)
        fn, wait = steps.pop(0)
        try:
            fn()
        except Exception as e:
            import traceback
            traceback.print_exc()
            check(getattr(fn, "__name__", "step"), False, repr(e))
        QTimer.singleShot(int(wait * 1000), run_next)

    v0: list = []

    def start():
        on, ports = A.State._probe(state.device, {})
        check("online check: the Samsung answers", on is True, f"{on} {ports}")
        check("kind: Samsung", state.device_kind(state.device) == "samsung")
        state.sv.select(state.device)
    step(start, 8.0)

    def wait_apps():                                 # the list comes a moment after the remote is ready
        if state.sv.ready and not state.sv.apps:
            state.sv.tv_apps()
    step(wait_apps, 6.0)

    def linked():
        check("the TV's remote is connected, no new permission asked", state.sv.ready,
              f"{state.sv.samsung.state} · {state.sv.status_text()}")
        apps = list(state.sv.apps)
        check("the TV's own apps come", len(apps) > 0, f"{len(apps)}: " + ", ".join(a[0] for a in apps[:8]))
        v = level()
        v0.append(v)
        check("volume: the TV reports its level", isinstance(v[0], int), str(v))
    step(linked)

    def up():
        state.tv_key(R.K["vol_up"])
    step(up, 2.5)

    def up_check():
        v = level()
        check("key Volume up: one step louder", v[0] == min(100, v0[0][0] + 1), f"{v0[0]} -> {v}")
        state.tv_key(R.K["vol_down"])
    step(up_check, 2.5)

    def down_check():
        v = level()
        check("key Volume down: back", v[0] == v0[0][0], f"{v}")
        state.tv_key(R.K["mute"])
    step(down_check, 2.5)

    def mute_check():
        v = level()
        check("key Mute: the TV is muted", v[1] is (not v0[0][1]), f"{v}")
        state.tv_key(R.K["mute"])
    step(mute_check, 2.5)

    def unmute_check():
        v = level()
        check("key Mute again: as it was", v[1] is v0[0][1], f"{v}")
        want = max(0, v0[0][0] - 2)
        ok = TA.set_volume_direct(ip, want)
        check("volume set at once (the slider's way)", ok and level()[0] == want, f"asked {want}, got {level()}")
        TA.set_volume_direct(ip, v0[0][0])
    step(unmute_check, 2.0)

    def end():
        v = level()
        check("the volume ends where it was", v[0] == v0[0][0] and v[1] is v0[0][1], f"{v0[0]} -> {v}")
        check("no error left on the panel", not state.last_error, str(state.last_error))
    step(end)

    QTimer.singleShot(500, run_next)
    return app.exec()


if __name__ == "__main__":
    sys.exit(main())
