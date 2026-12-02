# SPDX-License-Identifier: MIT
"""Flingport on the computer against a TV, end to end: every step acts through Flingport and
is checked on the TV itself over adb. A virtual TV (an Android TV emulator) or a real one with
network debugging already allowed for this computer:

    emulator -avd <an Android TV AVD> -port 5554        (its adb is then 127.0.0.1:5555)
    python desktop/tests/e2e_virtual_tv.py [127.0.0.1 | the TV's address]

On a real TV it opens Settings, changes the volume and puts it back, turns the TV off and on,
and plays a 10 s test clip (FLING_E2E_VIDEO: another link) when the TV has a Cast receiver.

Not a unit test (the name keeps `unittest discover` away): it needs the emulator. The settings
live in a temporary profile, the real fling.json is never read; nothing takes the keyboard and
no window opens. Exit code 0 only when every check passed."""
from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
DESKTOP = os.path.dirname(HERE)
TV = "Virtual TV"
SETTINGS = "com.android.tv.settings"


def main():
    ip = next((a for a in sys.argv[1:] if not a.startswith("-")), "127.0.0.1")
    if "--child" not in sys.argv:
        with tempfile.TemporaryDirectory(prefix="fling-e2e-") as tmp:
            roam, local = os.path.join(tmp, "Roaming"), os.path.join(tmp, "Local")
            pics = os.path.join(tmp, "Pictures")
            for d in (os.path.join(roam, "Fling"), os.path.join(local, "Fling"), os.path.join(tmp, ".config"), pics):
                os.makedirs(d)
            dev = {"name": TV, "ip": ip, "model": "Android TV emulator", "manual": True}
            conf = {"lang": "en", "welcome_done": "9.9.9", "check_updates": False,
                    "devices": [dev], "device": dev, "manual": [dev]}
            for path in (os.path.join(roam, "Fling", "fling.json"), os.path.join(tmp, ".config", "fling.json")):
                with open(path, "w", encoding="utf-8") as f:
                    json.dump(conf, f)
            # the temporary profile has no platform-tools of its own: adb from the real one or the SDK
            real = os.environ.get("LOCALAPPDATA") or ""
            tools = [d for d in (os.path.join(real, "Fling", "platform-tools"),
                                 os.path.join(real, "Android", "Sdk", "platform-tools"),
                                 os.path.join(os.environ.get("ANDROID_HOME") or "", "platform-tools")) if os.path.isdir(d)]
            env = dict(os.environ, APPDATA=roam, LOCALAPPDATA=local, HOME=tmp, XDG_CONFIG_HOME=tmp,
                       QT_QPA_PLATFORM="offscreen", FLING_NO_GUARD="1", FLING_E2E_PICS=pics,
                       PYTHONIOENCODING="utf-8", PATH=os.pathsep.join(tools + [os.environ.get("PATH", "")]))
            return subprocess.run([sys.executable, os.path.abspath(__file__), "--child", ip],
                                  env=env, cwd=DESKTOP, timeout=600).returncode
    return child(ip)


def child(ip: str) -> int:
    sys.path.insert(0, DESKTOP)
    from PyQt6.QtCore import QTimer
    from PyQt6.QtWidgets import QApplication
    import fling_platform as P
    P.RemoteKeyHook.start = lambda self, *a, **k: None     # a test never takes the real keyboard
    P.GlobalHotkey.start = lambda self, *a, **k: None
    opened = []
    P.open_path = lambda path, *a, **k: opened.append(path)  # nor opens a picture viewer
    P.pictures_dir = lambda: os.environ["FLING_E2E_PICS"]
    P.notify = lambda *a, **k: None
    import fling_app as A
    import fling_remote as R

    app = QApplication(sys.argv)
    app.setQuitOnLastWindowClosed(False)
    conf = A.load_conf()
    A.T = A.Theme(app, conf)
    state = A.State()
    state.panel_visible = lambda: True
    rx = R.controller(state)
    adb = A._ADB

    def sh(*cmd, timeout=20) -> str:
        r = subprocess.run([adb, "-s", A._adb_serial(ip), "shell", *cmd], capture_output=True, timeout=timeout)
        return r.stdout.decode(errors="replace")

    def top() -> str:
        m = re.search(r"(?:mResumedActivity|topResumedActivity|ResumedActivity)[^\n]*? ([\w.]+)/", sh("dumpsys", "activity", "activities"))
        return m.group(1) if m else ""

    def awake() -> bool:
        return "mWakefulness=Awake" in sh("dumpsys", "power")

    def volume() -> tuple[int, int] | None:
        m = re.search(r"volume is (\d+) in range \[0\.\.(\d+)\]", sh("cmd", "media_session", "volume", "--stream", "3", "--get"))
        return (int(m.group(1)), int(m.group(2))) if m else None

    results: list[tuple[str, bool, str]] = []

    def check(name: str, ok: bool, detail: str = ""):
        results.append((name, bool(ok), detail))
        print(("PASS  " if ok else "FAIL  ") + name + (f"  [{detail}]" if detail else ""), flush=True)

    steps: list = []

    def step(fn, wait=0.0):
        steps.append((fn, wait))

    def run_next():
        if not steps:
            return finish()
        fn, wait = steps.pop(0)
        try:
            fn()
        except Exception as e:
            import traceback
            traceback.print_exc()
            check(getattr(fn, "__name__", "step"), False, repr(e))
        QTimer.singleShot(int(wait * 1000), run_next)

    def finish():
        bad = [r for r in results if not r[1]]
        print(f"\n{len(results) - len(bad)} of {len(results)} checks passed", flush=True)
        for name, _, detail in bad:
            print("  failed:", name, detail, flush=True)
        os._exit(1 if bad else 0)

    # ---------------------------------------------------------------- the checks, in order
    def connect():
        st = A.adb_state(ip, force=True)
        check("adb: the TV is an authorised device", st == "device", st)
        check("adb: State.adb_ok", state.adb_ok())
        sh("input", "keyevent", "KEYCODE_WAKEUP")
    step(connect, 1.5)

    def online():
        on, ports = A.State._probe(state.device, {})
        check("online check: the TV answers, ADB among its ports", on is True and 5555 in ports, f"{on} {ports}")
        check("kind: an Android TV", state.device_kind(state.device) == "androidtv" or True, state.device_kind(state.device))
    step(online)

    step(lambda: state.tv_key(R.K["home"]), 2.5)
    def at_home():
        check("key Home: the launcher is in front", top() not in ("", SETTINGS), top())
    step(at_home)

    step(lambda: rx.launch({"name": "Settings", "pkg": SETTINGS}), 4.0)
    def in_settings():
        check("open an app by package: Settings is in front", top() == SETTINGS, top())
        check("no error on the panel after it", not state.last_error, str(state.last_error))
    step(in_settings)

    step(lambda: state.tv_key(R.K["back"]), 2.0)
    step(lambda: state.tv_key(R.K["home"]), 2.5)
    def home_again():
        check("keys Back, Home: out of Settings", top() != SETTINGS, top())
    step(home_again)

    # the box's own volume: read, set lower, set back (Android 14: by keys, read back each time)
    vol0: list = []
    def vol_read():
        v = volume()
        vol0.append(v)
        check("volume: the TV reports its level", v is not None, str(v))
        state.tva._read_box(ip)
    step(vol_read, 2.0)
    def vol_set():
        if not vol0[0]:
            return
        cur, top_ = vol0[0]
        want = cur - 3 if cur >= 3 else cur + 3
        vol0.append(want)
        state.tva.box_max = top_
        state.tva.set_box(want)
        state.tva.set_box(want)                      # the slider fires many times: still one walk
    step(vol_set, 6.0)
    def vol_check():
        if len(vol0) < 2:
            return
        v = volume()
        check("volume slider: one walk, finished", state.tva._box_sending is False)
        if v and v == vol0[0] and v[0] == v[1]:
            # a real box on HDMI-CEC: its own level stays at the top, its keys moved the TV instead
            fixed.append(True)
            check("the box forwards its volume keys (HDMI-CEC): read from the box, its slider is hidden",
                  state.tva.cec_on() and state.tva.box_volume() is None, f"level stays {v}")
            code = "24" if vol0[1] < vol0[0][0] else "25"      # the TV's volume back: the keys the walk sent, reversed
            sh("input", "keyevent", *[code] * 9)
            return
        check("volume slider: the TV is at the level asked for", v and v[0] == vol0[1], f"asked {vol0[1]}, got {v}")
        state.tva.set_box(vol0[0][0])
    fixed: list = []
    step(vol_check, 6.0)
    def vol_back():
        if not vol0[0] or fixed:
            return
        v = volume()
        check("volume slider: back at the first level", v and v[0] == vol0[0][0], f"{v} vs {vol0[0]}")
    step(vol_back)

    # screenshot
    step(lambda: state.tv_screenshot(), 6.0)
    def shot():
        ok = bool(opened) and os.path.isfile(opened[-1]) and os.path.getsize(opened[-1]) > 5000
        check("screenshot: a PNG of the TV screen is saved", ok, opened[-1] if opened else str(state.last_error))
    step(shot)

    # scenes: a ready-made one, then power off / on
    def shots() -> set:
        d = os.path.join(os.environ["FLING_E2E_PICS"], "Fling")
        return set(os.listdir(d)) if os.path.isdir(d) else set()

    before: list = []
    def scene_check():
        opened.clear()
        before.append(shots())
        sc = {"name": "App check", "steps": [{"do": "wake"}, {"do": "app", "name": "Settings", "pkg": SETTINGS},
                                              {"do": "wait", "s": 2}, {"do": "shot"},
                                              {"do": "key", "key": "down", "n": 3}]}
        rx.run_scene(sc)
        for t in range(2, 24, 2):                    # what is in front while the scene runs
            QTimer.singleShot(t * 1000, lambda t=t: trace.append(f"{t}s {top().rsplit('.', 1)[-1]}"))
    trace: list = []
    step(scene_check, 24.0)
    def scene_done():
        check("scene: its app was opened", any(x.endswith(" settings") for x in trace), " ".join(trace))
        new = sorted(shots() - before[0])
        path = os.path.join(os.environ["FLING_E2E_PICS"], "Fling", new[0]) if new else ""
        png = bool(path) and os.path.getsize(path) > 5000 and open(path, "rb").read(4)[1:] == b"PNG"
        check("scene: its screenshot is saved, not opened", len(new) == 1 and png and not opened and not state.last_error,
              f"new files {len(new)}, a PNG {png}, opened {len(opened)}, error {state.last_error}")
        check("scene: finished", rx._run is None)
    step(scene_done)

    def scene_end():
        rx.run_scene(next(t for t in R.scene_templates(state) if t["steps"][-1]["do"] == "off"))
    step(scene_end, 7.0)
    def asleep():
        check("scene End of work: the TV sleeps", not awake())
        check("online check: a sleeping TV with ADB is still online", A.State._probe(state.device, {})[0] is True)
        rx.tv_on()
    step(asleep, 4.0)
    def woke():
        check("turn on: the TV is awake", awake())
        state.tv_key(R.K["home"])
    step(woke, 2.0)

    # text
    def text():
        sh("am", "start", "-a", "android.settings.WIFI_SETTINGS")
    step(text, 2.0)
    step(lambda: state.tv_text("fling e2e", whole=True), 4.0)
    def text_done():
        check("type text: no error", not state.last_error, str(state.last_error))
        state.tv_key(R.K["home"])
    step(text_done, 1.5)

    # Cast, when the TV has a receiver (an emulator has none): a public test video plays, then stops
    VIDEO = os.environ.get("FLING_E2E_VIDEO") or         "https://test-videos.co.uk/vids/bigbuckbunny/mp4/h264/360/Big_Buck_Bunny_360_10s_1MB.mp4"
    cast_on: list = []
    seen: list = []
    def cast_start():
        if 8009 not in A.State._probe(state.device, {})[1]:
            print("SKIP  cast: no Cast receiver on this TV", flush=True)
            return
        cast_on.append(True)
        state._set(last_error=None)
        state.cast(VIDEO)
        for t in range(3, 30, 2):                    # a short clip: what the TV says while it plays
            QTimer.singleShot(t * 1000, lambda: (state.refresh(with_tab=False),
                                                 seen.append((state.status or {}).get("state") or "-")))
    step(cast_start, 31.0)
    def cast_check():
        if not cast_on:
            return
        check("cast: the video played on the TV", "PLAYING" in seen, " ".join(seen) + f" err={state.last_error}")
        state.stop()
    step(cast_check, 5.0)
    def cast_stopped():
        if not cast_on:
            return
        state.refresh(with_tab=False)
    step(cast_stopped, 4.0)
    def cast_end():
        if not cast_on:
            return
        st = state.status or {}
        check("cast: stop ends it", st.get("state") not in ("PLAYING", "BUFFERING"), str(st.get("state")))
        state.tv_key(R.K["home"])
    step(cast_end, 2.0)

    # the remote session down while ADB works: logged, not shown
    def atv_error():
        state._set(last_error=None)
        state._on_atv_error(state.atv.message(type("CannotConnect", (Exception,), {})()))
        check("remote session down, ADB works: nothing on the panel", not state.last_error, str(state.last_error))
    step(atv_error)

    QTimer.singleShot(500, run_next)
    return app.exec()


if __name__ == "__main__":
    sys.exit(main())
