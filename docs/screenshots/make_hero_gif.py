# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
# Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
"""docs/screenshots/hero.gif, extension.gif and controls.gif from real shots of every Flingport.

    python docs/screenshots/make_hero_gif.py           # shoot everything, then build them
    python docs/screenshots/make_hero_gif.py --reuse   # build from the shots of the last run

hero.gif: Windows panel, KDE Plasma panel and Android app side by side, going through the 11
desktop themes in random order. The phone has no such presets: it takes the nearest of its own
(light / dark / AMOLED and an accent).
extension.gif: the panel before the browser extension ("Install") and after, with the popup.
controls.gif: the PC panel and the phone, mode by mode: which control suits which task.

Sources (all on demo data, nothing is contacted):
  Windows   shoot.py here
  KDE       shoot.py in WSL (FLING_HERO_WSL, default Ubuntu-26.04, with PyQt6 + plasma-integration;
            FLING_HERO_WSL_PY: its python with catt and androidtvremote2)
  extension shoot_popup.py (headless Chrome / Edge)
  Android   a debug build on an emulator (FLING_HERO_ADB, default emulator-5554), demo mode
App tiles get the TV's icons from %LOCALAPPDATA%/Fling/tv-icons when it is there.
Shots are kept in docs/screenshots/.hero-gif/. Needs Pillow.
"""
import json
import os
import random
import shutil
import subprocess
import sys
import tempfile
import time
from xml.sax.saxutils import escape

from PyQt6.QtCore import QRectF, Qt
from PyQt6.QtGui import QColor, QFont, QImage, QPainter, QPainterPath, QPen
from PyQt6.QtSvg import QSvgRenderer
from PyQt6.QtWidgets import QApplication
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, "desktop"))
import fling_themes as TH  # noqa: E402

SHOTS = os.path.join(HERE, ".hero-gif")
ICONS = os.environ.get("FLING_SHOT_ICONS") or os.path.join(os.environ.get("LOCALAPPDATA", ""), "Fling", "tv-icons")
WSL = os.environ.get("FLING_HERO_WSL", "Ubuntu-26.04")
WSL_PY = os.environ.get("FLING_HERO_WSL_PY", "~/fling-shot-venv/bin/python")
ADB_SERIAL = os.environ.get("FLING_HERO_ADB", "emulator-5554")
STAGE = QColor("#1f2147")
RADIUS = 16
STEP_MS, STEPS = 40, 7
SEED = 7

# the phone's nearest look for each desktop preset: (theme, amoled, accent)
PHONE = {"dark": ("dark", False, "blue"), "midnight": ("dark", False, "blue"), "oled": ("dark", True, "blue"),
         "nord": ("dark", False, "teal"), "mocha": ("dark", False, "purple"), "forest": ("dark", False, "green"),
         "light": ("light", False, "blue"), "frost": ("light", False, "blue"), "paper": ("light", False, "amber"),
         "latte": ("light", False, "purple"), "sage": ("light", False, "green")}
TILES = {"com.google.android.youtube.tv": "YouTube", "com.netflix.ninja": "Netflix",
         "com.amazon.amazonvideo.livingroom": "Prime Video", "com.google.android.youtube.tvmusic": "YouTube Music",
         "org.videolan.vlc": "VLC", "com.valvesoftware.steamlink": "Steam Link",
         "com.nvidia.geforcenow": "GeForce NOW", "com.google.android.videos": "Google TV"}

# controls.gif: (device, mode, task, how)
CONTROLS = [("pc", "dpad", "Menus and apps", "Arrows: the keyboard drives the TV"),
            ("phone", 0, "Menus and apps", "Buttons under the thumb"),
            ("pc", "mouse", "Web pages on the TV", "Mouse: the PC's mouse is the TV's cursor"),
            ("phone", 1, "Long lists", "Touchpad: swipe for arrows, tap for OK"),
            ("pc", "num", "Channels and inputs", "Numbers, CH, Input, Guide"),
            ("phone", 2, "A cursor from the sofa", "Mouse: slide to move, tap to click"),
            ("pc", "media", "Films and series", "Media: seek, subtitles, audio track"),
            ("pc", "media", "TV behind a box", "HDMI‑CEC finds it: two volume sliders")]


def path(*p):
    out = os.path.join(SHOTS, *p)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    return out


def phone_file(look):
    return "-".join(map(str, look)) + ".png"


# ------------------------------------------------------------------ shooting

def shoot_pc(theme, pad, out, noext=False):
    with tempfile.TemporaryDirectory() as tmp:
        env = dict(os.environ, FLING_SHOT_DIR=tmp, FLING_SHOT_THEME=theme, FLING_SHOT_ACCENT="theme",
                   FLING_SHOT_STAGE="1", FLING_SHOT_PAD=pad, FLING_SHOT_NOEXT="1" if noext else "")
        if os.path.isdir(ICONS):
            env["FLING_SHOT_ICONS"] = ICONS
        subprocess.run([sys.executable, os.path.join(HERE, "shoot.py"), "en", "panel"], env=env, check=True,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        shutil.copy(os.path.join(tmp, "panel-en.png"), out)
        if noext:
            shutil.copy(os.path.join(tmp, "panel-install-en.json"), out.replace(".png", ".json"))


def wsl_path(p):
    p = os.path.abspath(p).replace("\\", "/")
    return f"/mnt/{p[0].lower()}{p[2:]}"


def shoot_kde(theme, out):
    icons = f"FLING_SHOT_ICONS={wsl_path(ICONS)} " if os.path.isdir(ICONS) else ""
    d = "/tmp/fling-kde-shot"      # no shell variables: wsl.exe hands the line to one more shell
    cmd = (f"set -e; rm -rf {d}; mkdir -p {d}; cd {wsl_path(ROOT)}; QT_QPA_PLATFORM=offscreen QT_QPA_PLATFORMTHEME=kde "
           f"FLING_SHOT_DIR={d} FLING_SHOT_THEME={theme} FLING_SHOT_ACCENT=theme FLING_SHOT_STAGE=1 {icons}"
           f"{WSL_PY} docs/screenshots/shoot.py en panel >/dev/null 2>&1; cp {d}/panel-en.png {wsl_path(out)}")
    subprocess.run(["wsl", "-d", WSL, "--", "bash", "-lc", cmd], check=True)


def adb(*args):
    exe = shutil.which("adb") or os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", "adb.exe")
    return subprocess.run([exe, "-s", ADB_SERIAL, *args], check=True, capture_output=True).stdout


def phone_prefs(theme, amoled, accent, pad):
    have = [p for p in TILES if os.path.isfile(os.path.join(ICONS, p + ".png"))]
    apps = json.dumps([{"name": TILES[p], "pkg": p} for p in have])
    fling = f"""<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="welcome_done" value="true" />
    <boolean name="help_seen" value="true" />
    <boolean name="setup_shown" value="true" />
    <long name="upd_checked" value="4102444800000" />
    <string name="lang">en</string>
    <string name="tv_helper">yes</string>
    <string name="theme">{theme}</string>
    <boolean name="amoled" value="{'true' if amoled else 'false'}" />
    <string name="accent">{accent}</string>
    <int name="padMode" value="{pad}" />
    <string name="apps:Living room">{escape(apps, {'"': '&quot;'})}</string>
</map>
"""
    names = ("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <int name=\"_version\" value=\"2\" />\n"
             + "".join(f"    <string name=\"{p}\">{escape(TILES[p])}</string>\n" for p in have) + "</map>\n")
    return have, {"fling": fling, "tv-icons": names}


_icons_pushed = False


def shoot_phone(theme, amoled, accent, pad, out):
    global _icons_pushed
    have, prefs = phone_prefs(theme, amoled, accent, pad)
    adb("shell", "am", "force-stop", "app.fling")
    if not _icons_pushed:
        adb("shell", "run-as", "app.fling", "mkdir", "-p", "files/tv-icons")
        for p in have:
            adb("push", os.path.join(ICONS, p + ".png"), f"/data/local/tmp/{p}.png")
            adb("shell", f"run-as app.fling cp /data/local/tmp/{p}.png files/tv-icons/{p}.png")
        _icons_pushed = True
    with tempfile.TemporaryDirectory() as tmp:
        for name, text in prefs.items():
            f = os.path.join(tmp, name + ".xml")
            with open(f, "w", encoding="utf-8") as fh:
                fh.write(text)
            adb("push", f, f"/data/local/tmp/{name}.xml")
            adb("shell", f"run-as app.fling cp /data/local/tmp/{name}.xml shared_prefs/{name}.xml")
    adb("shell", "am", "start", "-n", "app.fling/.MainActivity", "--ez", "demo", "true")
    time.sleep(4)
    with open(out, "wb") as f:
        f.write(adb("exec-out", "screencap", "-p"))


def shoot_all(ids):
    import shoot_popup
    for scheme in ("light", "dark"):
        shoot_popup.shoot(scheme, path("ext", scheme + ".png"))
    for pid in ids:
        print("theme", pid, flush=True)
        shoot_pc(pid, "dpad", path("win", pid + ".png"))
        shoot_kde(pid, path("kde", pid + ".png"))
    for look in sorted(set(PHONE.values())):
        print("phone", look, flush=True)
        shoot_phone(*look, 0, path("phone", phone_file(look)))
    shoot_pc("dark", "dpad", path("ctl", "pc-noext.png"), noext=True)
    for dev, mode, *_ in CONTROLS:
        print("controls", dev, mode, flush=True)
        if dev == "pc":
            shoot_pc("dark", mode, path("ctl", f"pc-{mode}.png"))
        else:
            shoot_phone("dark", False, "blue", mode, path("ctl", f"phone-{mode}.png"))


# ------------------------------------------------------------------ drawing

def rounded(img: QImage, width: int, crop=None) -> QImage:
    if crop:
        img = img.copy(*crop)
    img = img.scaledToWidth(width, Qt.TransformationMode.SmoothTransformation)
    out = QImage(img.size(), QImage.Format.Format_ARGB32_Premultiplied)
    out.fill(Qt.GlobalColor.transparent)
    p = QPainter(out)
    p.setRenderHint(QPainter.RenderHint.Antialiasing)
    clip = QPainterPath()
    clip.addRoundedRect(QRectF(0, 0, img.width(), img.height()), RADIUS, RADIUS)
    p.setClipPath(clip)
    p.drawImage(0, 0, img)
    p.end()
    return out


def phone_card(file, width):
    img = QImage(file)
    k = img.width() / 1080
    return rounded(img, width, (0, round(130 * k), img.width(), round(2150 * k)))


def shadow(p, x, y, w, h):
    for k in range(10, 0, -1):
        sh = QPainterPath()
        sh.addRoundedRect(QRectF(x - k, y - k + 10, w + 2 * k, h + 2 * k), RADIUS + k, RADIUS + k)
        p.fillPath(sh, QColor(0, 0, 0, 9))


def ease(t):
    t = min(1.0, max(0.0, t))
    return 1 - (1 - t) ** 3


def wipe(p, x, y, old, new, t, line):
    if t <= 0:
        p.drawImage(x, y, old)
        return
    p.drawImage(x, y, old)
    cut = round(new.height() * ease(t))
    p.drawImage(x, y, new, 0, 0, new.width(), cut)
    if t < 1:
        p.fillRect(x, y + cut - 2, new.width(), 4, line)


def mark(name, colour, size):
    with open(os.path.join(HERE, "os", f"{name}.svg"), encoding="utf-8") as f:
        svg = f.read()
    svg = svg.replace('fill="#ffffff"', "").replace("<svg ", f'<svg fill="{colour}" ', 1)
    img = QImage(size, size, QImage.Format.Format_ARGB32_Premultiplied)
    img.fill(Qt.GlobalColor.transparent)
    p = QPainter(img)
    p.setRenderHint(QPainter.RenderHint.Antialiasing)
    QSvgRenderer(svg.encode("utf-8")).render(p, QRectF(0, 0, size, size))
    p.end()
    return img


def font(px, bold=False):
    f = QFont("Segoe UI", 1)
    f.setPixelSize(px)
    f.setWeight(QFont.Weight.DemiBold if bold else QFont.Weight.Normal)
    return f


def canvas(w, h):
    img = QImage(w, h, QImage.Format.Format_RGB32)
    img.fill(STAGE)
    p = QPainter(img)
    p.setRenderHint(QPainter.RenderHint.Antialiasing)
    p.setRenderHint(QPainter.RenderHint.TextAntialiasing)
    return img, p


def to_pil(img):
    img = img.convertToFormat(QImage.Format.Format_RGB888)
    ptr = img.constBits()
    ptr.setsize(img.sizeInBytes())
    return Image.frombuffer("RGB", (img.width(), img.height()), bytes(ptr), "raw", "RGB", img.bytesPerLine(), 1)


def save_gif(frames, delays, name):
    pil = [to_pil(f).quantize(colors=256, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.NONE) for f in frames]
    out = os.path.join(HERE, name)
    pil[0].save(out, save_all=True, append_images=pil[1:], duration=delays, loop=0, optimize=True)
    print(out, len(pil), "frames", os.path.getsize(out) // 1024, "KB", flush=True)


# ------------------------------------------------------------------ hero.gif

def order():
    ids = list(TH.PRESETS)
    rnd = random.Random(SEED)
    while True:
        rnd.shuffle(ids)
        dark = [TH.PRESETS[i][2] for i in ids]
        if all(dark[i] != dark[i + 1] or dark[i] != dark[i + 2] for i in range(len(ids) - 2)):
            return ids


def hero(ids):
    CW = (330, 330, 320)                      # Windows, KDE, Android
    GAP, M, MARK, LABEL = 60, 50, 46, 56
    cards = {}
    for pid in ids:
        cards[pid] = [rounded(QImage(os.path.join(SHOTS, "win", pid + ".png")), CW[0]),
                      rounded(QImage(os.path.join(SHOTS, "kde", pid + ".png")), CW[1]),
                      phone_card(os.path.join(SHOTS, "phone", phone_file(PHONE[pid])), CW[2])]
    H0 = max(c.height() for v in cards.values() for c in v)
    W = sum(CW) + GAP * (len(CW) - 1) + 2 * M
    H = M + H0 + 30 + MARK + 26 + LABEL + 30
    marks = [[mark("windows", "#0078D4", MARK)], [mark("kde", "#1D99F3", MARK)], [mark("android", "#3DDC84", MARK)]]
    xs = [M + sum(CW[:i]) + GAP * i for i in range(len(CW))]

    def frame(old, new, t):
        img, p = canvas(W, H)
        line = QColor(TH.PRESETS[new][5])
        for i in range(len(CW)):
            a, b = cards[old][i], cards[new][i]
            hh = max(a.height(), b.height())
            y = M + (H0 - hh) // 2
            shadow(p, xs[i], y, CW[i], hh)
            wipe(p, xs[i], y, a, b, t * 1.3 - i * 0.1, line)
            row = marks[i]
            mx = xs[i] + (CW[i] - len(row) * MARK - (len(row) - 1) * 18) // 2
            for m in row:
                p.drawImage(mx, M + H0 + 30, m)
                mx += MARK + 18
        cur = new if t >= 0.5 else old
        _, en, dark, bg, fg, acc = TH.PRESETS[cur]
        ly = M + H0 + 30 + MARK + 26
        p.setFont(font(26, True))
        label = f"Theme: {en}"
        tw = p.fontMetrics().horizontalAdvance(label)
        total = 44 + tw + 28 + len(ids) * 16
        x0 = (W - total) // 2
        pill = QPainterPath()
        pill.addRoundedRect(QRectF(x0 - 18, ly, total + 36, LABEL), LABEL / 2, LABEL / 2)
        p.fillPath(pill, QColor(255, 255, 255, 26))
        sw = QPainterPath()
        sw.addRoundedRect(QRectF(x0, ly + 12, 32, 32), 9, 9)
        p.fillPath(sw, QColor(bg))
        p.setPen(QColor(255, 255, 255, 70))
        p.drawPath(sw)
        dot = QPainterPath()
        dot.addEllipse(QRectF(x0 + 9, ly + 21, 14, 14))
        p.fillPath(dot, QColor(acc))
        p.setPen(QColor("#ffffff"))
        p.drawText(QRectF(x0 + 44, ly, tw + 4, LABEL), Qt.AlignmentFlag.AlignVCenter, label)
        dx = x0 + 44 + tw + 28
        k = ids.index(cur)
        p.setPen(Qt.PenStyle.NoPen)
        for n in range(len(ids)):
            r = 5 if n == k else 3.5
            p.setBrush(QColor(255, 255, 255, 230 if n == k else 70))
            p.drawEllipse(QRectF(dx + n * 16 + 8 - r, ly + LABEL / 2 - r, 2 * r, 2 * r))
        p.end()
        return img

    frames, delays = [], []
    for n, new in enumerate(ids):
        old = ids[n - 1]
        for s in range(1, STEPS + 1):
            frames.append(frame(old, new, s / STEPS))
            delays.append(STEP_MS)
        delays[-1] = 1100
    save_gif(frames, delays, "hero.gif")


# ------------------------------------------------------------------ controls.gif

def controls():
    PCW, PHW, M, MID, GAP = 330, 320, 50, 420, 44
    pc = {m: rounded(QImage(os.path.join(SHOTS, "ctl", f"pc-{m}.png")), PCW) for d, m, *_ in CONTROLS if d == "pc"}
    ph = {m: phone_card(os.path.join(SHOTS, "ctl", f"phone-{m}.png"), PHW) for d, m, *_ in CONTROLS if d == "phone"}
    H0 = max(c.height() for c in list(pc.values()) + list(ph.values()))
    W = M + PCW + GAP + MID + GAP + PHW + M
    H = M + H0 + 30 + 46 + M
    xpc, xmid, xph = M, M + PCW + GAP, M + PCW + GAP + MID + GAP
    ROW = 84
    ly = M + (H0 - ROW * len(CONTROLS)) // 2
    accent = QColor("#0a84ff")
    win, android = mark("windows", "#0078D4", 46), mark("android", "#3DDC84", 46)

    def frame(step, t, pc_old, pc_new, ph_old, ph_new):
        img, p = canvas(W, H)
        for x, old, new, w in ((xpc, pc[pc_old], pc[pc_new], PCW), (xph, ph[ph_old], ph[ph_new], PHW)):
            hh = max(old.height(), new.height())
            y = M + (H0 - hh) // 2
            shadow(p, x, y, w, hh)
            wipe(p, x, y, old, new, t if old is not new else 1, accent)
        p.drawImage(xpc + (PCW - 46) // 2, M + H0 + 30, win)
        p.drawImage(xph + (PHW - 46) // 2, M + H0 + 30, android)
        prev = (step - 1) % len(CONTROLS)
        y0, y1 = ly + prev * ROW, ly + step * ROW
        py = y0 + (y1 - y0) * ease(t)
        pill = QPainterPath()
        pill.addRoundedRect(QRectF(xmid, py + 4, MID, ROW - 8), 16, 16)
        p.fillPath(pill, QColor(255, 255, 255, 30))
        cur = step if t >= 0.5 else prev
        for n, (dev, mode, task, how) in enumerate(CONTROLS):
            y = ly + n * ROW
            on = n == cur
            al = Qt.AlignmentFlag.AlignVCenter | (Qt.AlignmentFlag.AlignLeft if dev == "pc" else Qt.AlignmentFlag.AlignRight)
            p.setFont(font(22, True))
            p.setPen(QColor(255, 255, 255, 255 if on else 120))
            p.drawText(QRectF(xmid + 20, y + 12, MID - 40, 32), al, f"←  {task}" if dev == "pc" else f"{task}  →")
            p.setFont(font(17))
            p.setPen(QColor(255, 255, 255, 200 if on else 90))
            p.drawText(QRectF(xmid + 20, y + 44, MID - 40, 28), al, how)
        p.end()
        return img

    frames, delays = [], []
    pc_cur, ph_cur = "media", 2
    for n, (dev, mode, *_) in enumerate(CONTROLS):
        pc_new = mode if dev == "pc" else pc_cur
        ph_new = mode if dev == "phone" else ph_cur
        for s in range(1, STEPS + 1):
            frames.append(frame(n, s / STEPS, pc_cur, pc_new, ph_cur, ph_new))
            delays.append(STEP_MS)
        delays[-1] = 1500
        pc_cur, ph_cur = pc_new, ph_new
    save_gif(frames, delays, "controls.gif")


# ------------------------------------------------------------------ extension.gif

# (caption, the panel's shot, popup shown, ring round "Install")
EXT_STEPS = [("Flingport can't see the browser's tabs yet", "pc-noext", False, True),
             ("Install: Flingport adds its extension to Chrome or Edge", "pc-noext", True, True),
             ("Any tab to the TV in one click: from the panel or the browser", "pc-dpad", True, False),
             ("Win+Shift+C from any app; change it in Settings → Casting", "pc-dpad", True, False)]


def extension():
    PW, POPW, M, GAP, CAP = 440, 330, 50, 70, 64
    with open(os.path.join(SHOTS, "ctl", "pc-noext.json")) as f:
        ring = json.load(f)
    top = ring[1] - 150                                       # from the tab block down to "Quit Flingport"
    crops = {}
    for name in ("pc-noext", "pc-dpad"):
        img = QImage(os.path.join(SHOTS, "ctl", name + ".png"))
        crops[name] = rounded(img, PW, (0, top, img.width(), 452))
    k = PW / QImage(os.path.join(SHOTS, "ctl", "pc-noext.png")).width()
    popup = rounded(QImage(os.path.join(SHOTS, "ext", "dark.png")), POPW)
    H0 = max(popup.height(), crops["pc-dpad"].height())
    W = M + PW + GAP + POPW + M
    H = M + CAP + 24 + H0 + 30 + 46 + M
    browsers = [mark("chrome", "#4285F4", 46), mark("firefox", "#FF7139", 46)]
    win = mark("windows", "#0078D4", 46)
    accent = QColor("#0a84ff")
    xp, xq, y0 = M, M + PW + GAP, M + CAP + 24

    def frame(step, t, pulse):
        cap, shot, show, ringed = EXT_STEPS[step]
        _, pshot, was, pring = EXT_STEPS[step - 1]
        img, p = canvas(W, H)
        new = crops[shot]
        py = y0 + (H0 - new.height()) // 2
        shadow(p, xp, py, PW, new.height())
        wipe(p, xp, py, crops[pshot], new, t if pshot != shot else 1, accent)
        if ringed and (t >= 1 or pring):
            c = QColor(accent)
            c.setAlpha(int(110 + 145 * pulse))
            p.setPen(QPen(c, 3))
            p.setBrush(Qt.BrushStyle.NoBrush)
            p.drawRoundedRect(QRectF(xp + 6, py + (ring[1] - top) * k - 5, PW - 12, ring[3] * k + 10), 12, 12)
        a = (1.0 if was else ease(t)) if show else ((1 - ease(t)) if was else 0.0)
        qy = y0 + (H0 - popup.height()) // 2
        if a < 1:                                              # where the popup goes: an outline
            box = QPainterPath()
            box.addRoundedRect(QRectF(xq, qy, POPW, popup.height()), RADIUS, RADIUS)
            p.setPen(QPen(QColor(255, 255, 255, 60), 2, Qt.PenStyle.DashLine))
            p.setBrush(Qt.BrushStyle.NoBrush)
            p.drawPath(box)
            p.setFont(font(20))
            p.setPen(QColor(255, 255, 255, 110))
            p.drawText(QRectF(xq, qy, POPW, popup.height()), Qt.AlignmentFlag.AlignCenter, "Browser extension")
        if a > 0:
            p.setOpacity(a)
            dx = round((1 - a) * 60)
            shadow(p, xq + dx, qy, POPW, popup.height())
            p.drawImage(xq + dx, qy, popup)
            p.setOpacity(1)
        p.drawImage(xp + (PW - 46) // 2, y0 + H0 + 30, win)
        mx = xq + (POPW - 2 * 46 - 18) // 2
        for m in browsers:
            p.drawImage(mx, y0 + H0 + 30, m)
            mx += 46 + 18
        cur = step if t >= 0.5 else (step - 1) % len(EXT_STEPS)
        p.setFont(font(26, True))
        p.setPen(QColor("#ffffff"))
        p.drawText(QRectF(M, M, W - 2 * M, CAP), Qt.AlignmentFlag.AlignCenter,
                   f"{cur + 1}.  {EXT_STEPS[cur][0]}")
        p.end()
        return img

    frames, delays = [], []
    for n in range(len(EXT_STEPS)):
        for s in range(1, STEPS + 1):
            frames.append(frame(n, s / STEPS, 1.0))
            delays.append(STEP_MS)
        for pulse in (0.2, 1.0, 0.2, 1.0):
            frames.append(frame(n, 1.0, pulse))
            delays.append(450)
    save_gif(frames, delays, "extension.gif")


def main():
    app = QApplication(sys.argv)   # noqa: F841
    sys.path.insert(0, HERE)
    ids = order()
    if "--reuse" not in sys.argv:
        shoot_all(ids)
    hero(ids)
    extension()
    controls()


if __name__ == "__main__":
    main()
