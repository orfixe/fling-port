# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
# Unofficial port of Fling by Damion Rashford and Tatiana - see CREDITS.md and NOTICE
"""The panel's layout, chosen by the person: the order of the blocks, which ones show,
tiles per row and the size of the keys, with three presets.

fling.json:
    "layout": {"preset": "classic" | "compact" | "big" | null,
               "order":  ["cast", "tv", "apps", "modes", "volume", "keyboard"],
               "hidden": ["quick", ...],
               "tiles":  0 (as Fling picks) | 2..5,
               "keys":   "s" | "m" | "l"}

Only the blocks below can move or hide. The panel's header (LIVE, Help, Settings), the
connection and permission rows, warnings, the menu (Connect TV, Quit), the TV chooser,
the version and the authorship lines are not in this list at all, so no fling.json can
move or hide them: `normalize` drops every id it does not know.
"""
from __future__ import annotations

from PyQt6.QtCore import QPointF, QSize, Qt
from PyQt6.QtGui import QColor, QFont, QIcon, QPainter, QPainterPath, QPen, QPixmap, QGuiApplication
from PyQt6.QtWidgets import QHBoxLayout, QLabel, QPushButton, QToolButton, QVBoxLayout, QWidget

F = None          # the fling_app module (bind)

# id → (Russian, English) name in the editor; this order is the default one
BLOCKS = {
    "cast": ("Вкладка и трансляция", "Tab and casting"),
    "tv": ("На телевизоре", "On the TV"),
    "apps": ("Приложения", "Apps"),
    "modes": ("Стрелки и режимы", "Arrows and modes"),
    "volume": ("Громкость", "Volume"),
    "keyboard": ("Клавиатура и микрофон", "Keyboard and mic"),
}
# shown or hidden, never moved (they live in the footer)
FIXED = {
    "quick": ("Тема и язык", "Theme and language"),
}
MOVABLE = tuple(BLOCKS)
HIDABLE = frozenset(BLOCKS) | frozenset(FIXED)
# never in a layout: documented here, checked by the tests
LOCKED = ("header", "connect", "warnings", "menu", "chooser", "version", "credit")

TILES = (0, 2, 3, 4, 5)          # 0: Fling picks (3 with icons, 4 without)
KEYS = {"s": 0.85, "m": 1.0, "l": 1.25}

PRESETS = {
    "classic": {"order": list(MOVABLE), "hidden": [], "tiles": 0, "keys": "m"},
    "compact": {"order": ["cast", "tv", "modes", "volume", "apps", "keyboard"],
                "hidden": ["quick"], "tiles": 5, "keys": "s"},
    "big": {"order": ["tv", "modes", "volume", "apps", "keyboard", "cast"],
            "hidden": [], "tiles": 3, "keys": "l"},
}
PRESET_NAMES = {"classic": ("Классический", "Classic"), "compact": ("Компактный", "Compact"),
                "big": ("Крупные кнопки", "Big keys")}
DEFAULT = "classic"


def preset(pid: str) -> dict:
    p = PRESETS.get(pid) or PRESETS[DEFAULT]
    return {"preset": pid if pid in PRESETS else DEFAULT, "order": list(p["order"]),
            "hidden": list(p["hidden"]), "tiles": p["tiles"], "keys": p["keys"]}


def normalize(raw) -> dict:
    """Whatever fling.json holds → a layout the panel can show. Unknown ids, duplicates and
    wrong types are dropped; blocks it does not mention come back at their default place."""
    out = preset(DEFAULT)
    if not isinstance(raw, dict):
        return out
    order = []
    for b in raw.get("order") if isinstance(raw.get("order"), list) else []:
        if isinstance(b, str) and b in BLOCKS and b not in order:
            order.append(b)
    for i, b in enumerate(MOVABLE):            # a block it lacks: after its default neighbour
        if b not in order:
            prev = [order.index(x) for x in MOVABLE[:i] if x in order]
            order.insert(max(prev) + 1 if prev else 0, b)
    out["order"] = order
    hidden = raw.get("hidden") if isinstance(raw.get("hidden"), list) else []
    out["hidden"] = [b for b in dict.fromkeys(h for h in hidden if isinstance(h, str)) if b in HIDABLE]
    t = raw.get("tiles")
    out["tiles"] = t if isinstance(t, int) and not isinstance(t, bool) and t in TILES else 0
    k = raw.get("keys")
    out["keys"] = k if isinstance(k, str) and k in KEYS else "m"
    p = raw.get("preset")
    out["preset"] = p if isinstance(p, str) and p in PRESETS and same(out, preset(p)) else None
    return out


def same(a: dict, b: dict) -> bool:
    return all(a.get(k) == b.get(k) for k in ("order", "tiles", "keys")) and \
        set(a.get("hidden", ())) == set(b.get("hidden", ()))


def load(conf: dict) -> dict:
    return normalize(conf.get("layout"))


def store(conf: dict, lay: dict) -> None:
    """Into the settings dict (the caller saves fling.json)."""
    lay = normalize(lay)
    if same(lay, preset(DEFAULT)):
        conf.pop("layout", None)                # the default: nothing to keep
    else:
        conf["layout"] = lay


def move(lay: dict, block: str, step: int) -> dict:
    order = list(lay["order"])
    if block in order:
        i = order.index(block)
        j = max(0, min(len(order) - 1, i + step))
        order.insert(j, order.pop(i))
    return normalize({**lay, "order": order, "preset": None})


def toggle(lay: dict, block: str) -> dict:
    hidden = list(lay["hidden"])
    if block in hidden:
        hidden.remove(block)
    elif block in HIDABLE:
        hidden.append(block)
    return normalize({**lay, "hidden": hidden, "preset": None})


def key_scale(lay: dict) -> float:
    return KEYS.get(lay.get("keys"), 1.0)


# ---------------------------------------------------------------- texts

PHRASES = [(ru, en) for ru, en in (*BLOCKS.values(), *FIXED.values(), *PRESET_NAMES.values())] + [
    ("Вид панели", "Panel layout"), ("Изменить вид панели", "Edit the panel layout"),
    ("В ряд", "Per row"), ("Кнопки", "Keys"), ("Авто", "Auto"),
    ("Переставить плитки", "Arrange tiles"), ("Сбросить", "Reset"), ("Готово", "Done"),
    ("Отмена", "Cancel"), ("Выше", "Up"), ("Ниже", "Down"),
    ("Показать", "Show"), ("Скрыть", "Hide"),
]


def bind(mod) -> None:
    global F
    if F is not None:
        return
    F = mod
    mod.EN_PHRASES.extend(PHRASES)
    mod.EN_PHRASES.sort(key=lambda kv: -len(kv[0]))


def name(block: str) -> str:
    ru, en = BLOCKS.get(block) or FIXED.get(block) or (block, block)
    return en if F is not None and F.LANG == "en" else ru


def preset_name(pid: str) -> str:
    ru, en = PRESET_NAMES[pid]
    return en if F is not None and F.LANG == "en" else ru


# ---------------------------------------------------------------- the editor

def _icon(kind: str, size: int, color: QColor) -> QIcon:
    """pencil · eye · eye_off · up · down, drawn (crisp at any scale)."""
    scr = QGuiApplication.primaryScreen()
    dpr = (scr.devicePixelRatio() if scr else 1.0) * 2
    pm = QPixmap(int(size * dpr), int(size * dpr))
    pm.setDevicePixelRatio(dpr)
    pm.fill(Qt.GlobalColor.transparent)
    p = QPainter(pm)
    p.setRenderHint(QPainter.RenderHint.Antialiasing)
    pen = QPen(color, max(1.2, size / 10))
    pen.setCapStyle(Qt.PenCapStyle.RoundCap)
    pen.setJoinStyle(Qt.PenJoinStyle.RoundJoin)
    p.setPen(pen)
    s = size
    if kind == "pencil":
        path = QPainterPath(QPointF(s * .22, s * .78))
        for x, y in ((s * .26, s * .6), (s * .66, s * .2), (s * .8, s * .34), (s * .4, s * .74)):
            path.lineTo(x, y)
        path.closeSubpath()
        p.drawPath(path)
        p.drawLine(QPointF(s * .58, s * .28), QPointF(s * .72, s * .42))
    elif kind in ("eye", "eye_off"):
        path = QPainterPath(QPointF(s * .1, s * .5))
        path.quadTo(s * .5, s * .1, s * .9, s * .5)
        path.quadTo(s * .5, s * .9, s * .1, s * .5)
        p.drawPath(path)
        p.drawEllipse(QPointF(s * .5, s * .5), s * .12, s * .12)
        if kind == "eye_off":
            p.drawLine(QPointF(s * .18, s * .82), QPointF(s * .82, s * .18))
    elif kind == "up":
        p.drawPolyline([QPointF(s * .28, s * .62), QPointF(s * .5, s * .38), QPointF(s * .72, s * .62)])
    elif kind == "down":
        p.drawPolyline([QPointF(s * .28, s * .38), QPointF(s * .5, s * .62), QPointF(s * .72, s * .38)])
    p.end()
    return QIcon(pm)


def pencil_icon(size=15, color=None) -> QIcon:
    return _icon("pencil", size, color or F.T.fg_a(0.6))


class LayoutEditor(QWidget):
    """Inside the panel, at the top: presets, the blocks (up / down, show / hide), tiles per
    row, key size. Every change shows at once below; «Готово» keeps it, «Сбросить» brings
    back the default, closing the panel without «Готово» brings back what was saved."""

    def __init__(self, panel):
        super().__init__()
        self.panel = panel
        self.setObjectName("layed")
        self.setAttribute(Qt.WidgetAttribute.WA_StyledBackground)
        T, css = F.T, F.Theme.css
        self.setStyleSheet(f"QWidget#layed{{background:{css(T.surface1)};border-radius:10px}}")
        self.lay = load(panel.state.conf)
        v = QVBoxLayout(self)
        v.setContentsMargins(10, 8, 10, 8)
        v.setSpacing(5)
        top = QHBoxLayout(); top.setSpacing(4)
        top.addWidget(F.label("Вид панели", 11.5, T.fg, QFont.Weight.DemiBold), 1)
        top.addWidget(self._link("Сбросить", lambda: self._set(preset(DEFAULT))))
        v.addLayout(top)
        pr = QHBoxLayout(); pr.setSpacing(4)
        self.presets = {}
        for pid in PRESETS:
            b = QPushButton(preset_name(pid))
            b.setFont(F.font(10.5))
            b.setFixedHeight(24)
            b.setCursor(Qt.CursorShape.PointingHandCursor)
            b.setFocusPolicy(Qt.FocusPolicy.NoFocus)
            b.clicked.connect(lambda _=False, p=pid: self._set(preset(p)))
            self.presets[pid] = b
            pr.addWidget(b)
        v.addLayout(pr)
        self.rows_box = QVBoxLayout(); self.rows_box.setSpacing(0)
        v.addLayout(self.rows_box)
        self.rows = {}
        for b in (*MOVABLE, *FIXED):
            self.rows[b] = self._row(b)
        # tiles per row · key size, on one line
        g = QHBoxLayout(); g.setSpacing(5)
        g.addWidget(F.label("В ряд", 10.5, T.fg_a(0.7)))
        self.tiles = F.MiniSeg([F.tr("Авто"), *map(str, TILES[1:])], 0,
                               lambda i: self._set({**self.lay, "tiles": TILES[i], "preset": None}))
        g.addWidget(self.tiles)
        g.addStretch(1)
        g.addWidget(F.label("Кнопки", 10.5, T.fg_a(0.7)))
        self.keys = F.MiniSeg(["S", "M", "L"], 1,
                              lambda i: self._set({**self.lay, "keys": "sml"[i], "preset": None}))
        g.addWidget(self.keys)
        v.addLayout(g)
        # arrange tiles · cancel · done
        e = QHBoxLayout(); e.setSpacing(6)
        self.arrange = self._link("Переставить плитки", lambda: self.panel.grid_box.set_edit(True))
        e.addWidget(self.arrange)
        e.addStretch(1)
        e.addWidget(F.small_button("Отмена", self.cancel))
        done = F.small_button("Готово", self.done)
        done.setStyleSheet(F.tonal_css(6, "padding:0 10px;", accent=True))
        e.addWidget(done)
        v.addLayout(e)
        self._paint()

    def _row(self, block):
        T = F.T
        w = QWidget()
        h = QHBoxLayout(w); h.setContentsMargins(0, 0, 0, 0); h.setSpacing(2)
        eye = self._tool(lambda: self._set(toggle(self.lay, block)))
        h.addWidget(eye)
        lab = F.label(name(block), 11, T.fg)
        h.addWidget(lab, 1)
        up = down = None
        if block in BLOCKS:
            up = self._tool(lambda: self._set(move(self.lay, block, -1)), _icon("up", 14, T.fg_a(0.75)), "Выше")
            down = self._tool(lambda: self._set(move(self.lay, block, 1)), _icon("down", 14, T.fg_a(0.75)), "Ниже")
            h.addWidget(up); h.addWidget(down)
        self.rows_box.addWidget(w)
        return {"w": w, "eye": eye, "label": lab, "up": up, "down": down}

    def _link(self, text, fn):
        b = QPushButton(F.tr(text))
        b.setFont(F.font(10.5))
        b.setCursor(Qt.CursorShape.PointingHandCursor)
        b.setFocusPolicy(Qt.FocusPolicy.NoFocus)
        b.setStyleSheet(f"QPushButton{{border:none;background:transparent;padding:2px 4px;"
                        f"color:{F.Theme.css(F.T.accent)}}}")
        b.clicked.connect(fn)
        return b

    def _tool(self, fn, icon=None, tip=None):
        b = QToolButton()
        b.setFixedSize(24, 21)
        b.setIconSize(QSize(14, 14))
        b.setCursor(Qt.CursorShape.PointingHandCursor)
        b.setFocusPolicy(Qt.FocusPolicy.NoFocus)
        b.setStyleSheet(f"QToolButton{{border:none;border-radius:5px;background:transparent}}"
                        f"QToolButton:hover{{background:{F.Theme.css(F.T.tonal)}}}"
                        f"QToolButton:disabled{{background:transparent}}")
        if icon is not None:
            b.setIcon(icon)
        if tip:
            b.setToolTip(F.tr(tip))
        sp = b.sizePolicy(); sp.setRetainSizeWhenHidden(True); b.setSizePolicy(sp)
        b.clicked.connect(fn)
        return b

    def _set(self, lay):
        self.lay = normalize(lay)
        if self.lay.get("preset") is None:              # by hand, yet the same as a preset
            for pid in PRESETS:
                if same(self.lay, preset(pid)):
                    self.lay["preset"] = pid
        self._paint()
        self.panel.apply_layout(self.lay)

    def _paint(self):
        T, css = F.T, F.Theme.css
        lay = self.lay
        for pid, b in self.presets.items():
            b.setStyleSheet(F.tonal_css(6, "padding:0 6px;", accent=lay.get("preset") == pid))
        for i, block in enumerate(lay["order"]):         # rows in the panel's own order
            self.rows_box.removeWidget(self.rows[block]["w"])
            self.rows_box.insertWidget(i, self.rows[block]["w"])
        for block, r in self.rows.items():
            off = block in lay["hidden"]
            r["eye"].setIcon(_icon("eye_off" if off else "eye", 14, T.fg_a(0.4 if off else 0.75)))
            r["eye"].setToolTip(F.tr("Показать" if off else "Скрыть"))
            r["label"].setStyleSheet(f"color:{css(T.fg_a(0.4) if off else T.fg)};background:transparent")
            if r["up"] is not None:
                i = lay["order"].index(block)
                r["up"].setVisible(i > 0)                   # the place stays: rows keep their arrows aligned
                r["down"].setVisible(i < len(lay["order"]) - 1)
        self.tiles._select(TILES.index(lay["tiles"]))
        self.keys._select("sml".index(lay["keys"]))
        self.arrange.setVisible("apps" not in lay["hidden"])

    def done(self):
        c = self.panel.state.conf
        store(c, self.lay)
        F.save_conf(c)
        self.panel.close_editor(keep=True)

    def cancel(self):
        self.panel.close_editor(keep=False)
