# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
# Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
"""docs/screenshots/hero.gif: the panel going through every built-in theme in random order.

    python docs/screenshots/make_hero_gif.py          # shoots the panel in each theme, then builds
    python docs/screenshots/make_hero_gif.py --reuse  # builds from the shots of the last run

Shots come from shoot.py (staged panel, English, the theme's own accent) into
docs/screenshots/.hero-gif/. App tiles get icons from %LOCALAPPDATA%/Fling/tv-icons when it is there
(FLING_SHOT_ICONS to use another folder). Needs Pillow.
"""
import os
import random
import subprocess
import sys

from PyQt6.QtCore import QRectF, Qt
from PyQt6.QtGui import QColor, QFont, QImage, QPainter, QPainterPath
from PyQt6.QtWidgets import QApplication
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, "desktop"))
import fling_themes as TH  # noqa: E402

SHOTS = os.path.join(HERE, ".hero-gif")
W, H = 1040, 900
PANEL_H = 800
STAGE = QColor("#1f2147")
RADIUS = 18
HOLD_MS, STEP_MS, STEPS = 850, 40, 7
SEED = 7


def shoot(pid):
    out = os.path.join(SHOTS, pid)
    os.makedirs(out, exist_ok=True)
    env = dict(os.environ, FLING_SHOT_DIR=out, FLING_SHOT_THEME=pid, FLING_SHOT_ACCENT="theme",
               FLING_SHOT_STAGE="1")
    icons = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Fling", "tv-icons")
    if os.path.isdir(icons):
        env.setdefault("FLING_SHOT_ICONS", icons)
    subprocess.run([sys.executable, os.path.join(HERE, "shoot.py"), "en", "panel"], env=env, check=True)


def order():
    ids = list(TH.PRESETS)
    rnd = random.Random(SEED)
    while True:
        rnd.shuffle(ids)
        dark = [TH.PRESETS[i][2] for i in ids]
        if all(dark[i] != dark[i + 1] or dark[i] != dark[i + 2] for i in range(len(ids) - 2)):
            return ids                     # no three dark or three light in a row


def card(pid):
    img = QImage(os.path.join(SHOTS, pid, "panel-en.png"))
    img = img.scaledToHeight(PANEL_H, Qt.TransformationMode.SmoothTransformation)
    out = QImage(img.size(), QImage.Format.Format_ARGB32_Premultiplied)
    out.fill(Qt.GlobalColor.transparent)
    p = QPainter(out)
    p.setRenderHint(QPainter.RenderHint.Antialiasing)
    path = QPainterPath()
    path.addRoundedRect(QRectF(0, 0, img.width(), img.height()), RADIUS, RADIUS)
    p.setClipPath(path)
    p.drawImage(0, 0, img)
    p.end()
    return out


def ease(t):
    return 1 - (1 - t) ** 3


class Stage:
    def __init__(self, ids):
        self.ids = ids
        self.cards = {i: card(i) for i in ids}
        cw = next(iter(self.cards.values())).width()
        self.px, self.py = (W - cw - 110 - 300) // 2, (H - PANEL_H) // 2
        self.lx = self.px + cw + 110
        self.row = 64
        self.ly = (H - self.row * len(ids)) // 2
        self.cw = cw

    def frame(self, old, new, t, pill_y):
        img = QImage(W, H, QImage.Format.Format_RGB32)
        img.fill(STAGE)
        p = QPainter(img)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        p.setRenderHint(QPainter.RenderHint.TextAntialiasing)
        for k in range(10, 0, -1):         # soft shadow
            sh = QPainterPath()
            sh.addRoundedRect(QRectF(self.px - k, self.py - k + 10, self.cw + 2 * k, PANEL_H + 2 * k),
                              RADIUS + k, RADIUS + k)
            p.fillPath(sh, QColor(0, 0, 0, 9))
        p.drawImage(self.px, self.py, self.cards[old])
        if t > 0:
            cut = round(PANEL_H * ease(t))
            p.drawImage(self.px, self.py, self.cards[new], 0, 0, self.cw, cut)
            if t < 1:
                acc = QColor(TH.PRESETS[new][5])
                p.fillRect(self.px, self.py + cut - 2, self.cw, 4, acc)
        pill = QPainterPath()
        pill.addRoundedRect(QRectF(self.lx - 14, pill_y + 6, 300, self.row - 12), 14, 14)
        p.fillPath(pill, QColor(255, 255, 255, 34))
        cur = new if t >= 0.5 else old
        f = QFont("Segoe UI", 1)
        f.setPixelSize(28)
        for n, pid in enumerate(self.ids):
            _, en, dark, bg, fg, acc = TH.PRESETS[pid]
            y = self.ly + n * self.row
            sw = QPainterPath()
            sw.addRoundedRect(QRectF(self.lx, y + 16, 32, 32), 9, 9)
            p.fillPath(sw, QColor(bg))
            p.setPen(QColor(255, 255, 255, 70))
            p.drawPath(sw)
            dot = QPainterPath()
            dot.addEllipse(QRectF(self.lx + 9, y + 25, 14, 14))
            p.fillPath(dot, QColor(acc))
            f.setWeight(QFont.Weight.DemiBold if pid == cur else QFont.Weight.Normal)
            p.setFont(f)
            p.setPen(QColor(255, 255, 255, 255 if pid == cur else 140))
            p.drawText(QRectF(self.lx + 52, y, 260, self.row), Qt.AlignmentFlag.AlignVCenter, en)
        p.end()
        return img


def to_pil(img):
    img = img.convertToFormat(QImage.Format.Format_RGB888)
    ptr = img.constBits()
    ptr.setsize(img.sizeInBytes())
    return Image.frombuffer("RGB", (img.width(), img.height()), bytes(ptr), "raw", "RGB",
                            img.bytesPerLine(), 1)


def main():
    app = QApplication(sys.argv)   # noqa: F841
    ids = order()
    if "--reuse" not in sys.argv:
        for pid in ids:
            shoot(pid)
    st = Stage(ids)
    frames, delays = [], []
    for n, new in enumerate(ids):
        old = ids[n - 1]
        y0, y1 = st.ly + (n - 1) % len(ids) * st.row, st.ly + n * st.row
        if n == 0:
            y0 = st.ly + (len(ids) - 1) * st.row
        for s in range(1, STEPS + 1):
            t = s / STEPS
            frames.append(st.frame(old, new, t, y0 + (y1 - y0) * ease(t)))
            delays.append(STEP_MS)
        delays[-1] = HOLD_MS
    pil = [to_pil(f).quantize(colors=256, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.NONE)
           for f in frames]
    path = os.path.join(HERE, "hero.gif")
    pil[0].save(path, save_all=True, append_images=pil[1:], duration=delays, loop=0, optimize=True)
    print(path, len(pil), "frames", os.path.getsize(path) // 1024, "KB", " > ".join(ids))


if __name__ == "__main__":
    main()
