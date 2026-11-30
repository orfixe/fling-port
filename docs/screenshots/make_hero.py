# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
# Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
"""Compose docs/screenshots/hero.png: the Windows panel, the browser extension, KDE Plasma
and Android as even cards in one row.

    python docs/screenshots/make_hero.py

Every screenshot is cropped to its panel, scaled to the same UI scale (1.5 px per
logical pixel), given rounded corners and a soft shadow, and the cards are
centred on one line on a rounded blue-violet stage in the logo's colours.
"""
import os
import sys

from PyQt6.QtCore import QPointF, QRect, QRectF, Qt
from PyQt6.QtGui import QColor, QImage, QLinearGradient, QPainter, QPainterPath, QRadialGradient
from PyQt6.QtWidgets import (QApplication, QGraphicsDropShadowEffect, QGraphicsPixmapItem,
                             QGraphicsScene)
from PyQt6.QtGui import QPixmap
from PyQt6.QtSvg import QSvgRenderer

HERE = os.path.dirname(os.path.abspath(__file__))
SCALE = 1.5           # output px per logical UI px
GAP, MARGIN, RADIUS = 64, 72, 16


def bbox(img, is_panel):
    """Bounding box of the pixels that belong to the panel."""
    w, h = img.width(), img.height()
    xs = [x for x in range(w) if is_panel(img.pixelColor(x, h - 40))]
    ys = [y for y in range(h) if is_panel(img.pixelColor(w // 2, y))]
    return QRect(min(xs), min(ys), max(xs) - min(xs) + 1, max(ys) - min(ys) + 1)


def card(img, logical_width):
    k = SCALE * logical_width / img.width()
    img = img.scaled(round(img.width() * k), round(img.height() * k),
                     Qt.AspectRatioMode.IgnoreAspectRatio, Qt.TransformationMode.SmoothTransformation)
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


# under each card, the marks of where it runs, in the brands' colours (Simple Icons, CC0; see CREDITS)
MARKS = ([("windows", "#0078D4")],
         [("chrome", "#4285F4"), ("firefox", "#FF7139")],
         [("kde", "#1D99F3")],
         [("android", "#3DDC84")])
MARK, MARK_GAP, MARK_TOP = 60, 26, 40


def mark(name, colour):
    """A Simple Icons SVG filled with one colour, MARK px square."""
    with open(os.path.join(HERE, "os", f"{name}.svg"), encoding="utf-8") as f:
        svg = f.read()
    svg = svg.replace('fill="#ffffff"', "").replace("<svg ", f'<svg fill="{colour}" ', 1)
    img = QImage(MARK, MARK, QImage.Format.Format_ARGB32_Premultiplied)
    img.fill(Qt.GlobalColor.transparent)
    p = QPainter(img)
    p.setRenderHint(QPainter.RenderHint.Antialiasing)
    QSvgRenderer(svg.encode("utf-8")).render(p, QRectF(0, 0, MARK, MARK))
    p.end()
    return img


def load():
    shots = []
    # Windows panel (offscreen render at 2x, 342 logical px: remote modes, favourite apps)
    w = QImage(os.path.join(HERE, "panel-en.png"))
    shots.append(card(w, 342))
    # browser extension popup (2x, 320 css px)
    e = QImage(os.path.join(HERE, "extension-popup-en.png"))
    shots.append(card(e, 320))
    # KDE Plasma: the same panel with Breeze and Plasma's Qt theme, light (shoot.py on Linux, 2x:
    # QT_QPA_PLATFORMTHEME=kde FLING_SHOT_THEME=light FLING_SHOT_STAGE=1 shoot.py en panel)
    l = QImage(os.path.join(HERE, "linux-panel-en.png"))
    shots.append(card(l, 342))
    # Android phone screen (1 dp = 1 px)
    a = QImage(os.path.join(HERE, "android-en.png"))      # the emulator in demo mode, 1080 px wide
    shots.append(card(a, 330))
    return shots


def main():
    app = QApplication(sys.argv)   # noqa: F841 (needed for QGraphicsEffect rendering)
    shots = load()
    H = max(s.height() for s in shots)
    W = sum(s.width() for s in shots) + GAP * (len(shots) - 1) + 2 * MARGIN
    BOTTOM = MARK_TOP + MARK                      # the marks' row under the cards
    scene = QGraphicsScene(0, 0, W, H + 2 * MARGIN + BOTTOM)
    x = MARGIN
    for k, s in enumerate(shots):
        row = MARKS[k] if k < len(MARKS) else []
        rw = len(row) * MARK + (len(row) - 1) * MARK_GAP
        mx = x + (s.width() - rw) / 2
        for name, colour in row:
            m = QGraphicsPixmapItem(QPixmap.fromImage(mark(name, colour)))
            m.setTransformationMode(Qt.TransformationMode.SmoothTransformation)
            m.setPos(QPointF(mx, MARGIN + H + MARK_TOP))
            scene.addItem(m)
            mx += MARK + MARK_GAP
        it = QGraphicsPixmapItem(QPixmap.fromImage(s))
        it.setTransformationMode(Qt.TransformationMode.SmoothTransformation)
        it.setPos(QPointF(x, MARGIN + (H - s.height()) / 2))     # centred on one line
        sh = QGraphicsDropShadowEffect()
        sh.setBlurRadius(42); sh.setOffset(0, 10); sh.setColor(QColor(0, 0, 0, 90))
        it.setGraphicsEffect(sh)
        scene.addItem(it)
        x += s.width() + GAP
    out = QImage(int(W), int(H + 2 * MARGIN + BOTTOM), QImage.Format.Format_ARGB32_Premultiplied)
    out.fill(Qt.GlobalColor.transparent)
    p = QPainter(out)
    p.setRenderHint(QPainter.RenderHint.Antialiasing)
    p.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform)
    stage = QPainterPath(); stage.addRoundedRect(QRectF(0, 0, W, H + 2 * MARGIN + BOTTOM), 36, 36)
    g = QLinearGradient(0, 0, W, H + 2 * MARGIN + BOTTOM)
    g.setColorAt(0, QColor("#1d3b78")); g.setColorAt(0.55, QColor("#2a2a6e")); g.setColorAt(1, QColor("#3b2470"))
    p.fillPath(stage, g)
    glow = QRadialGradient(W * 0.5, -H * 0.2, W * 0.6)
    glow.setColorAt(0, QColor(120, 160, 255, 70)); glow.setColorAt(1, QColor(120, 160, 255, 0))
    p.fillPath(stage, glow)
    scene.render(p)
    p.end()
    path = os.path.join(HERE, "hero.png")
    out.save(path)
    print(path, out.width(), out.height())


if __name__ == "__main__":
    main()
