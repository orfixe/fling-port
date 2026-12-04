# SPDX-License-Identifier: MIT
"""README screenshots from the real windows, on demo data — repeatable and with nothing personal.

    python docs/screenshots/shoot.py            # both languages, into docs/screenshots
    python docs/screenshots/shoot.py en panel   # one language, some shots

Each language runs in its own process: Flingport reads the language once, at import. The conf
lives in a temporary APPDATA / LOCALAPPDATA, so the real fling.json is never read or touched.
TVs are on documentation addresses (192.0.2.x, 100.64.0.x) with demo names; nothing is
contacted on purpose (they don't exist), and the gateway is shown on a demo tailnet address.
Shots are taken at device pixel ratio 2. FLING_SHOT_THEME=light gives the light theme (the KDE shot:
run it on Linux with QT_QPA_PLATFORMTHEME=kde). To check other Windows scalings (100–200 %):
    FLING_SHOT_SCALE=1.25 FLING_SHOT_DIR=/tmp/x python docs/screenshots/shoot.py en settings-access"""
from __future__ import annotations

import json
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
DESKTOP = os.path.join(ROOT, "desktop")
# By default only the shots that need no staging. panel / settings / tv-chooser / catalog in the
# README are hand-staged (a tab playing, favourite apps, a paired remote): ask for them by name.
SHOTS = ("settings-access", "tray")
MORE = ("panel", "settings", "settings-remote", "tv-chooser", "catalog", "connect")

DEMO_TVS = [
    {"name": "Гостиная", "ip": "192.0.2.20", "model": "Mi TV Stick 4K", "kind": None},
    {"name": "Samsung Q80 (55)", "ip": "192.0.2.30", "model": "QE55Q80", "kind": "samsung"},
    {"name": "Спальня", "ip": "100.64.0.21", "model": "Chromecast with Google TV", "via": "tailscale"},
]
# FLING_SHOT_ICONS=<folder with tv-icons/*.png>: app tiles with the TV's icons (the folder Flingport
# keeps them in, %LOCALAPPDATA%/Fling/tv-icons); only these apps are copied into the shot.
ICON_APPS = {"com.google.android.youtube.tv": "YouTube", "com.netflix.ninja": "Netflix",
             "com.amazon.amazonvideo.livingroom": "Prime Video", "com.google.android.youtube.tvmusic": "YouTube Music",
             "org.videolan.vlc": "VLC", "com.valvesoftware.steamlink": "Steam Link",
             "com.nvidia.geforcenow": "GeForce NOW", "com.google.android.videos": "Google TV"}
DEMO_TVS_EN = [dict(d, name={"Гостиная": "Living room", "Спальня": "Bedroom"}.get(d["name"], d["name"]))
               for d in DEMO_TVS]


def conf_for(lang: str) -> dict:
    tvs = DEMO_TVS if lang == "ru" else DEMO_TVS_EN
    return {"lang": lang, "theme": os.environ.get("FLING_SHOT_THEME", "dark"), "accent": os.environ.get("FLING_SHOT_ACCENT", "blue"), "welcome_done": "9.9.9",
            "devices": tvs, "device": tvs[0], "remote_mode": "gateway",
            "gateway": {"on": True, "tvs": ["192.0.2.20", "192.0.2.30"],
                        "extra": [{"listen": 15555, "tv": "192.0.2.21", "port": 5555}]},
            "gateway_advanced": os.environ.get("FLING_SHOT_ADVANCED") == "1",
            "check_updates": False, "notify_track": True,
            "remote_pad": os.environ.get("FLING_SHOT_PAD", "dpad")}


def child(lang: str, shots: list[str]):
    os.environ["QT_ENABLE_HIGHDPI_SCALING"] = "0"   # an exact scale, whatever the screen
    os.environ["QT_SCALE_FACTOR"] = os.environ.get("FLING_SHOT_SCALE", "2")
    os.environ["FLING_NO_GUARD"] = "1"
    sys.path.insert(0, DESKTOP)
    from PyQt6.QtCore import QTimer
    from PyQt6.QtWidgets import QApplication
    import fling_app as A
    import fling_gateway as GW
    import fling_platform as P
    P.RemoteKeyHook.start = lambda self, *a, **k: None   # a picture never takes the real keyboard

    app = QApplication(sys.argv)
    app.setQuitOnLastWindowClosed(False)
    conf = A.load_conf()
    A.apply_color_scheme(app, conf)
    A.T = A.Theme(app, conf)
    app.setStyleSheet(A.app_css())                  # as main() does: without it the panel's body is
    A.install_translation()                         # filled with the system's window colour, not the theme's

    # a demo tailnet: nothing is asked of the real Tailscale
    import fling_tailscale as TS
    demo_net = {"cli": "tailscale", "error": None, "running": True, "state": "Running",
                "self": {"host": "home-pc", "ip": "100.64.0.10"}, "login": "demo@example.com",
                "suffix": "tail0000.ts.net",
                "peers": [{"id": "1", "host": "bedroom-tv", "dns": "", "short": "bedroom-tv", "ip": "100.64.0.21",
                           "os": "android", "online": True, "relay": "", "direct": True, "tv": 2},
                          {"id": "2", "host": "phone", "dns": "", "short": "phone", "ip": "100.64.0.31",
                           "os": "android", "online": True, "relay": "", "direct": True, "tv": 0}]}
    TS.tailnet = lambda cli=None: demo_net
    TS.ping = lambda *a, **k: {"ms": 18.0, "direct": True, "relay": ""}
    GW.firewall_rule_exists = lambda: True
    GW.firewall_current = lambda gw: True
    GW.test = lambda gw, port: 12.0                 # the self-check through the gateway: passed
    import ipaddress
    GW.interfaces = lambda: [
        {"name": "Tailscale", "ip": "100.64.0.10", "net": ipaddress.IPv4Network("100.64.0.0/10"), "vpn": True},
        {"name": "ZeroTier One", "ip": "10.147.17.5", "net": ipaddress.IPv4Network("10.147.17.0/24"), "vpn": True},
        {"name": "Ethernet", "ip": "192.0.2.10", "net": ipaddress.IPv4Network("192.0.2.0/24"), "vpn": False}]

    import fling_samsung as SV                     # no real Miracast / Wi-Fi Direct names in a picture
    SV.miracast_sinks = lambda *a, **k: []
    state = A.State()
    state.devices = [d for d in state.devices if not d["ip"].startswith("wfd:")]
    state.check_online = lambda *a, **k: None
    state.scan = lambda *a, **k: None               # never the real network: its TVs must not get into a picture
    for d in state.devices:
        state.online[d["ip"]] = True
    if os.environ.get("FLING_SHOT_STAGE") == "1":   # the README panel: a tab, a paired remote, a box in a TV
        state.atv.paired = lambda host: True
        state.adb_ok = lambda: True
        state.conf["ext_seen"] = True
        state.conf["tv_helper"] = "yes" if os.environ.get("FLING_SHOT_ICONS") else "no"
        tab = {"title": "Big Buck Bunny", "url": "https://vimeo.com/1084537"}
        if os.environ.get("FLING_SHOT_NOEXT") == "1":   # no extension yet: the "Install" line
            state.conf["ext_seen"] = False
            A.current_tab = lambda browser_tab=None: None
            state.tab = None
        else:
            A.current_tab = lambda browser_tab=None: dict(tab)   # what refresh() reads
            state.tab = dict(tab)
        state.tv_on, state.tv_app = True, "com.google.android.youtube.tv"
        tva = state.tva
        tva.active = lambda: True
        tva.keys_only = lambda: False
        tva.volume = lambda: {"level": 24, "max": 100, "muted": False, "tv": "Samsung Q80 (55)"}
        tva.box_volume = lambda: {"level": 15, "max": 15, "muted": False}
    if os.environ.get("FLING_SHOT_CASTING") == "1":  # a video plays on the TV (YouTube)
        type(state).panel = property(lambda self: "casting")
        state.refresh = lambda *a, **k: None       # the demo TV answers nothing: keep the staged video
        state.status = {"state": "PLAYING", "app": "YouTube", "title": os.environ.get("FLING_SHOT_TITLE") or "Big Buck Bunny 60fps 4K",
                        "subtitle": "Blender · YouTube", "elapsed": 154.0, "duration": 634.0,
                        "content_id": os.environ.get("FLING_SHOT_VID", "aqz-KE-bpKQ")}
    panel = A.Panel(state)
    state._panel_ref = panel
    state.panel_visible = panel.isVisible

    # the gateway as it looks with two TVs served: listening is faked, nothing binds
    gw = GW.Gateway(state.conf, lambda ip: next(((d["name"], state.device_kind(d) if d.get("kind") != "samsung"
                                                  else "samsung", 5555) for d in state.devices if d["ip"] == ip), None),
                    lambda: "100.64.0.10")
    state.gateway = gw
    gw.host = "100.64.0.10"
    for ip in gw.tvs():
        r = gw.resolve(ip)
        kind = r[1] if r[1] in GW.KIND_PORTS else "androidtv"
        for label, lp, tp in GW.ports_for(kind):
            f = GW.Forward(gw, gw.host, lp, ip, tp, label)
            f.sock = object()
            gw.forwards[lp] = f
    for e in gw.extra():
        f = GW.Forward(gw, gw.host, e["listen"], e["tv"], e["port"], "Свой")
        f.sock = object()
        gw.forwards[e["listen"]] = f
    gw.forwards[6466].active, gw.forwards[6466].total = 1, 14
    gw.forwards[6466].last_peer = "100.64.0.31"
    import time as _t
    gw.forwards[6466].last_at = _t.time() - 60
    for i, (peer, port, tv, b, secs, err) in enumerate((
            ("100.64.0.31", 6466, "192.0.2.20:6466", 18_400, 312.0, ""),
            ("100.64.0.31", 5555, "192.0.2.20:5555", 48_300_000, 95.2, ""),
            ("100.64.0.44", 8001, "192.0.2.30:8001", 0, 4.0, "timed out"))):
        gw.log.appendleft({"at": _t.time() - 120 * (i + 1), "peer": peer, "port": port, "tv": tv,
                           "bytes": b, "secs": secs, "error": err})

    outdir = os.environ.get("FLING_SHOT_DIR") or HERE
    out = lambda name: os.path.join(outdir, f"{name}-{lang}.png")
    queue = list(shots)

    def save(w, name):
        w.grab().save(out(name))
        if name == "panel" and os.environ.get("FLING_SHOT_NOEXT") == "1":   # where "Install" is, for make_hero_gif
            r = panel.i_ext.geometry()
            r.moveTopLeft(panel.i_ext.mapTo(panel, r.topLeft() - r.topLeft()))
            k = w.grab().width() / w.width()
            with open(out("panel-install").replace(".png", ".json"), "w") as f:
                json.dump([round(v * k) for v in (r.x(), r.y(), r.width(), r.height())], f)
        print("saved", out(name), flush=True)

    def step():
        if not queue:
            app.quit()
            return
        name = queue.pop(0)
        try:
            if name == "panel":
                panel.show_panel()
                wait = 3500 if os.environ.get("FLING_SHOT_STAGE") == "1" else 900   # past the "Connected" flash
                if os.environ.get("FLING_SHOT_CASTING") == "1":
                    wait = 7000                            # and the cover has come
                QTimer.singleShot(wait, lambda: (save(panel, "panel"), panel.hide(), step()))
                return
            if name.startswith("settings"):
                page = {"settings": "appearance", "settings-remote": "remote",
                        "settings-access": "tailscale"}[name]
                A.open_settings(panel, page)
                import fling_settings as S
                win = getattr(panel, "_settings", None) or next(
                    w for w in app.topLevelWidgets() if isinstance(w, S.SettingsWindow))
                win.resize(900, 690 if name == "settings" else (800 if name == "settings-access" else 320))
                if name == "settings-access":
                    win.resize(900, 940)
                QTimer.singleShot(900, lambda: (save(win, name), win.hide(), step()))
                return
            if name == "connect":                  # Connect TV, opened from the open panel: its own window
                panel.show_panel()
                panel.open_setup()
                w = panel._setup
                print("connect: own window", w.isWindow() and panel._view is not w, w.size().width(), w.size().height(), flush=True)
                QTimer.singleShot(1500, lambda: (save(w, name), w.hide(), panel.hide(), step()))
                return
            if name == "tv-chooser":
                import fling_devices as D
                D.open_picker(A, panel, search=False)
                w = getattr(panel, "_picker", None) or next(
                    x for x in app.topLevelWidgets() if x.isVisible() and x is not panel)
                QTimer.singleShot(1200, lambda: (save(w, name), w.hide(), step()))
                return
            if name == "catalog":
                import fling_tools
                w = fling_tools.open_window(tab="catalog")
                card = os.environ.get("FLING_SHOT_CARD")   # one app's card (catalog-<key>-<lang>.png)
                if card:
                    import fling_catalog as CAT

                    def one():
                        c = next((x for x in w.findChildren(CAT.AppCard) if x.app.key == card), None)
                        if c is not None:
                            save(c, f"catalog-{card}")
                        w.hide(); step()
                    QTimer.singleShot(1500, one)
                    return
                QTimer.singleShot(1200, lambda: (save(w, name), w.hide(), step()))
                return
            if name == "tray":
                t = A.Tray.__new__(A.Tray)
                from PyQt6.QtCore import QObject
                from PyQt6.QtWidgets import QMenu
                QObject.__init__(t)
                t.state, t.panel = state, panel
                t.menu = QMenu()
                type(state).panel = property(lambda self: "casting")   # a video Flingport sent plays: its keys show
                t.build_menu()
                t.menu.popup(panel.screen().availableGeometry().center())
                QTimer.singleShot(900, lambda: (save(t.menu, "tray-menu"), t.menu.hide(), step()))
                return
        except Exception as e:
            import traceback
            traceback.print_exc()
            print("failed", name, e, flush=True)
        step()

    QTimer.singleShot(500, step)
    app.exec()
    os._exit(0)


def main():
    args = sys.argv[1:]
    if args and args[0] == "--child":
        return child(args[1], args[2:])
    langs = [a for a in args if a in ("ru", "en")] or ["ru", "en"]
    shots = [a for a in args if a in SHOTS + MORE] or list(SHOTS)
    for lang in langs:
        with tempfile.TemporaryDirectory(prefix="fling-shots-") as tmp:
            roam, local = os.path.join(tmp, "Roaming"), os.path.join(tmp, "Local")
            os.makedirs(os.path.join(roam, "Fling")); os.makedirs(os.path.join(local, "Fling"))
            os.makedirs(os.path.join(tmp, ".config"))
            for path in (os.path.join(roam, "Fling", "fling.json"),          # Windows
                         os.path.join(tmp, ".config", "fling.json")):        # Linux (~/.config)
                with open(path, "w", encoding="utf-8") as f:
                    json.dump(conf_for(lang), f, ensure_ascii=False)
            icons = os.environ.get("FLING_SHOT_ICONS")
            if icons:
                import shutil
                conf = conf_for(lang)
                tv = conf["device"]["name"]
                have = [p for p in ICON_APPS if os.path.isfile(os.path.join(icons, p + ".png"))]
                conf["tv_prefs"] = {tv: {"apps": [{"name": ICON_APPS[p], "pkg": p} for p in have]}}
                for path in (os.path.join(roam, "Fling", "fling.json"), os.path.join(tmp, ".config", "fling.json")):
                    with open(path, "w", encoding="utf-8") as f:
                        json.dump(conf, f, ensure_ascii=False)
                for data in (os.path.join(local, "Fling", "tv-icons"), os.path.join(tmp, ".local", "share", "fling", "tv-icons")):
                    os.makedirs(data, exist_ok=True)
                    for p in have:
                        shutil.copy(os.path.join(icons, p + ".png"), data)
                    with open(os.path.join(data, "names.json"), "w", encoding="utf-8") as f:
                        json.dump({p: ICON_APPS[p] for p in have}, f)
            cap = os.environ.get("FLING_SHOT_CAP")       # a low screen: the panel no taller than this
            env = dict(os.environ, **({"FLING_PANEL_CAP": cap} if cap else {"FLING_PANEL_NO_CAP": "1"}), APPDATA=roam, LOCALAPPDATA=local, HOME=tmp, XDG_CONFIG_HOME=tmp)
            subprocess.run([sys.executable, os.path.abspath(__file__), "--child", lang, *shots],
                           env=env, cwd=DESKTOP, timeout=180)


if __name__ == "__main__":
    main()
