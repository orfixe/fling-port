# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
# Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
"""The panel's layout, chosen by the person: the order of the blocks, which ones show,
tiles per row, the size of the keys and the remote's page, with presets.

fling.json:
    "layout": {"preset": "classic" | "compact" | "big" | null,
               "order":  ["tv", "modes", "volume", "apps", "keyboard", "cast"],
               "hidden": ["quick", ...],
               "tiles":  0 (as Flingport picks) | 2..5,
               "keys":   "s" | "m" | "l",
               "pad":    null (the tabs) | "dpad" | "media"}

Only the blocks below can move or hide. The panel's header (LIVE, Help, Settings), the
connection and permission rows, warnings, the menu (Connect TV, Quit), the TV chooser,
the version and the authorship lines are not in this list at all, so no fling.json can
move or hide them: `normalize` drops every id it does not know.
"""
from __future__ import annotations

from PyQt6.QtCore import QEvent, QPointF, QRectF, QSize, Qt, QTimer
from PyQt6.QtGui import QColor, QFont, QIcon, QPainter, QPainterPath, QPen, QPixmap, QGuiApplication
from PyQt6.QtWidgets import (QApplication, QFrame, QGridLayout, QHBoxLayout, QPushButton, QToolButton, QVBoxLayout,
                             QWidget)

F = None          # the fling_app module (bind)

# id → (Russian, English) name in the editor; this order is the default one
BLOCKS = {
    "tv": ("На телевизоре", "On the TV"),
    "modes": ("Стрелки и режимы", "Arrows and modes"),
    "volume": ("Громкость", "Volume"),
    "apps": ("Приложения", "Apps"),
    "keyboard": ("Клавиатура", "Keyboard"),
    "cast": ("Что играет и трансляция", "Now playing and casting"),
}
# shown or hidden, never moved (they live in the footer)
FIXED = {
    "quick": ("Тема и язык", "Theme and language"),
}
MOVABLE = tuple(BLOCKS)
HIDABLE = frozenset(BLOCKS) | frozenset(FIXED)
# never in a layout: documented here, checked by the tests
LOCKED = ("header", "connect", "warnings", "menu", "chooser", "version", "credit")

TILES = (0, 2, 3, 4, 5)          # 0: Flingport picks (3 with icons, 4 without)
KEYS = {"s": 0.85, "m": 1.0, "l": 1.25}
PADS = (None, "dpad", "media")   # None: the tabs; else only that page, no tabs
RING_BIG = 1.2                   # the ring on its own ("pad": "dpad"): this much bigger

PRESETS = {
    "classic": {"order": list(MOVABLE), "hidden": [], "tiles": 0, "keys": "m", "pad": None},
    "compact": {"order": ["cast", "tv", "modes", "volume", "apps", "keyboard"],
                "hidden": ["quick"], "tiles": 5, "keys": "s", "pad": None},
    "big": {"order": ["tv", "modes", "volume", "apps", "keyboard", "cast"],
            "hidden": [], "tiles": 3, "keys": "l", "pad": None},
    "dpad": {"order": list(MOVABLE), "hidden": ["apps", "keyboard", "cast", "quick"],
             "tiles": 0, "keys": "l", "pad": "dpad"},
    "media": {"order": ["cast", "tv", "modes", "volume", "apps", "keyboard"],
              "hidden": ["apps", "keyboard"], "tiles": 0, "keys": "l", "pad": "media"},
}
PRESET_NAMES = {"classic": ("Классический", "Classic"), "compact": ("Компактный", "Compact"),
                "big": ("Крупные кнопки", "Big keys"), "dpad": ("Крестик", "D-pad"),
                "media": ("Медиа", "Media")}
PAD_NAMES = ("Вкладки", "Крестик", "Медиа")
DEFAULT = "classic"


def preset(pid: str) -> dict:
    p = PRESETS.get(pid) or PRESETS[DEFAULT]
    return {"preset": pid if pid in PRESETS else DEFAULT, "order": list(p["order"]),
            "hidden": list(p["hidden"]), "tiles": p["tiles"], "keys": p["keys"], "pad": p["pad"]}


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
    d = raw.get("pad")
    out["pad"] = d if isinstance(d, str) and d in PADS else None
    p = raw.get("preset")
    out["preset"] = p if isinstance(p, str) and p in PRESETS and same(out, preset(p)) else None
    return out


def same(a: dict, b: dict) -> bool:
    return all(a.get(k) == b.get(k) for k in ("order", "tiles", "keys", "pad")) and \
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


def ring_scale(lay: dict) -> float:
    return key_scale(lay) * (RING_BIG if lay.get("pad") == "dpad" else 1.0)


# the keys' look: fling.json "keys_style", "keys_shape" (the first value is the default)
STYLES = {"tonal": ("Тональные", "Tonal"), "filled": ("Залитые", "Filled"),
          "outline": ("Контур", "Outline"), "ghost": ("Без фона", "No fill")}
SHAPES = {"round": ("Круг", "Round"), "squircle": ("Скруглённые", "Rounded"),
          "square": ("Квадрат", "Square")}


def look(conf) -> dict:
    """{"keys_style", "keys_shape"} from fling.json; unknown values → the default."""
    conf = conf if isinstance(conf, dict) else {}
    out = {}
    for k, names in (("keys_style", STYLES), ("keys_shape", SHAPES)):
        v = conf.get(k)
        out[k] = v if isinstance(v, str) and v in names else next(iter(names))
    return out


def store_look(conf: dict, lk: dict) -> None:
    for k, v in look(lk).items():
        if v == next(iter(STYLES if k == "keys_style" else SHAPES)):
            conf.pop(k, None)
        else:
            conf[k] = v


# ---------------------------------------------------------------- texts

PHRASES = [(ru, en) for ru, en in (*BLOCKS.values(), *FIXED.values(), *PRESET_NAMES.values(),
                                    *STYLES.values(), *SHAPES.values())] + [
    ("Кнопки", "Keys"), ("Форма", "Shape"),
    ("Вид панели", "Panel layout"), ("Шаблон", "Preset"), ("Блоки", "Blocks"),
    ("Плиток в ряд", "Tiles per row"), ("Размер кнопок", "Key size"), ("Авто", "Auto"),
    ("Пульт", "Remote"), ("Вкладки", "Tabs"),
    ("Порядок плиток — правый клик по плитке в панели.", "Tile order: right-click a tile in the panel."),
    ("Шаг назад", "Undo"), ("Вернуть как было", "Revert"), ("По умолчанию", "Default"),
    ("Выше", "Up"), ("Ниже", "Down"), ("Показать", "Show"), ("Скрыть", "Hide"),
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
    """eye · eye_off · up · down, drawn (crisp at any scale)."""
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
    if kind in ("eye", "eye_off"):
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


class PanelShot(QWidget):
    """The real panel, drawn small: its body rendered off screen and scaled to fit."""

    W, MIN_W, MAX_H = 260, 100, 560

    def __init__(self, panel):
        super().__init__()
        self.panel = panel
        self.pm = None
        self.setMinimumWidth(self.MIN_W)        # a narrow Settings window: smaller, not cut off
        self.setMaximumWidth(self.W)
        self.setMinimumHeight(200)

    def sizeHint(self):
        return QSize(self.W, self.height())

    def minimumSizeHint(self):
        return QSize(self.MIN_W, 200)

    def resizeEvent(self, e):
        super().resizeEvent(e)
        if e.oldSize().width() != e.size().width():
            self._fit_height()

    def _fit_height(self):
        if self.pm is not None and self.pm.width() > 0:
            k = (self.width() - 2) / (self.pm.width() / self.pm.devicePixelRatio())
            self.setFixedHeight(min(self.MAX_H, round(self.pm.height() / self.pm.devicePixelRatio() * k) + 2))

    def refresh(self):
        p = self.panel
        if p is None:
            return
        scr = QGuiApplication.screenAt(p.pos()) or QGuiApplication.primaryScreen()
        # a hidden panel ignores its layout requests: settle the nested layouts, innermost first
        for w in reversed(p.body.findChildren(QWidget)):
            if w.layout() is not None:
                w.layout().activate()
        if p.isVisible():
            p.place()
        else:
            p._fit(scr.availableGeometry())
        self.pm = p.body.grab()
        self._fit_height()
        self.update()

    def paintEvent(self, e):
        T = F.T
        p = QPainter(self); p.setRenderHint(QPainter.RenderHint.Antialiasing)
        p.setRenderHint(QPainter.RenderHint.SmoothPixmapTransform)
        r = QRectF(self.rect()).adjusted(0.5, 0.5, -0.5, -0.5)
        clip = QPainterPath(); clip.addRoundedRect(r, 12, 12)
        p.setClipPath(clip)
        p.fillRect(self.rect(), T.bg)
        if self.pm is not None and self.pm.width() > 0:
            dpr = self.pm.devicePixelRatio()
            w, h = self.pm.width() / dpr, self.pm.height() / dpr
            k = min((self.width() - 2) / w, (self.height() - 2) / h)   # a tall panel: whole, narrower
            p.save(); p.translate((self.width() - w * k) / 2, 1); p.scale(k, k)
            p.drawPixmap(0, 0, self.pm)
            p.restore()
        p.setClipping(False)
        p.setPen(QPen(T.fg_a(0.14), 1)); p.setBrush(Qt.BrushStyle.NoBrush)
        p.drawRoundedRect(r, 12, 12)
        p.end()


class LayoutPage(QWidget):
    """Settings → Panel layout. Each change is saved and shown on the panel at once;
    «Шаг назад» steps back one change, «Вернуть как было» restores the layout the page was
    opened with, «По умолчанию» the default."""

    def __init__(self, state, panel, heading, section, note):
        super().__init__()
        T = F.T
        self.state, self.panel = state, panel
        self.lay = load(state.conf)
        self.start = dict(self.lay)
        self.history: list[dict] = []
        root = QVBoxLayout(self); root.setContentsMargins(*F.PAGE_MARGINS); root.setSpacing(F.PAGE_SPACING)
        root.addWidget(heading("Вид панели"))
        body = QHBoxLayout(); body.setSpacing(22)
        left = QVBoxLayout(); left.setSpacing(8)

        left.addWidget(section("Шаблон"))
        pr = QGridLayout(); pr.setHorizontalSpacing(6); pr.setVerticalSpacing(6)
        self.presets = {}
        for i, pid in enumerate(PRESETS):
            b = QPushButton(preset_name(pid))
            b.setFont(F.font(12))
            b.setFixedHeight(F.BTN_H)
            b.setCursor(Qt.CursorShape.PointingHandCursor)
            b.clicked.connect(lambda _=False, p=pid: self._set(preset(p)))
            self.presets[pid] = b
            pr.addWidget(b, i // 3, i % 3)
        pr.setColumnStretch(3, 1)
        left.addLayout(pr)

        left.addWidget(section("Блоки"))
        box = QFrame(); box.setObjectName("lcard"); box.setStyleSheet(F.card_css("lcard"))
        self.rows_box = QVBoxLayout(box); self.rows_box.setContentsMargins(10, 6, 10, 6); self.rows_box.setSpacing(0)
        self.rows = {}
        for b in (*MOVABLE, *FIXED):
            self.rows[b] = self._row(b)
        left.addWidget(box)

        g = QGridLayout(); g.setHorizontalSpacing(10); g.setVerticalSpacing(8); g.setContentsMargins(0, 6, 0, 0)
        g.addWidget(F.label("Плиток в ряд", 12, T.fg_a(0.75)), 0, 0)
        self.tiles = F.MiniSeg([F.tr("Авто"), *map(str, TILES[1:])], 0,
                               lambda i: self._set({**self.lay, "tiles": TILES[i], "preset": None}))
        g.addWidget(self.tiles, 0, 1, Qt.AlignmentFlag.AlignLeft)
        g.addWidget(F.label("Размер кнопок", 12, T.fg_a(0.75)), 1, 0)
        self.keys = F.MiniSeg(["S", "M", "L"], 1,
                              lambda i: self._set({**self.lay, "keys": "sml"[i], "preset": None}))
        g.addWidget(self.keys, 1, 1, Qt.AlignmentFlag.AlignLeft)
        g.addWidget(F.label("Пульт", 12, T.fg_a(0.75)), 2, 0)
        self.pad = F.MiniSeg([F.tr(t) for t in PAD_NAMES], 0,
                             lambda i: self._set({**self.lay, "pad": PADS[i], "preset": None}))
        g.addWidget(self.pad, 2, 1, Qt.AlignmentFlag.AlignLeft)
        lk = look(state.conf)
        g.addWidget(F.label("Кнопки", 12, T.fg_a(0.75)), 3, 0)
        self.style = F.MiniSeg([F.tr(ru) for ru, _ in STYLES.values()], list(STYLES).index(lk["keys_style"]),
                               lambda i: self._look("keys_style", list(STYLES)[i]))
        g.addWidget(self.style, 3, 1, Qt.AlignmentFlag.AlignLeft)
        g.addWidget(F.label("Форма", 12, T.fg_a(0.75)), 4, 0)
        self.shape = F.MiniSeg([F.tr(ru) for ru, _ in SHAPES.values()], list(SHAPES).index(lk["keys_shape"]),
                               lambda i: self._look("keys_shape", list(SHAPES)[i]))
        g.addWidget(self.shape, 4, 1, Qt.AlignmentFlag.AlignLeft)
        g.setColumnStretch(2, 1)
        left.addLayout(g)
        left.addWidget(note("Порядок плиток — правый клик по плитке в панели."))

        acts = QHBoxLayout(); acts.setSpacing(8); acts.setContentsMargins(0, 8, 0, 0)
        self.b_undo = self._button("Шаг назад", self.undo)
        self.b_revert = self._button("Вернуть как было", self.revert)
        self.b_default = self._button("По умолчанию", self.default)
        for b in (self.b_undo, self.b_revert, self.b_default):
            acts.addWidget(b)
        acts.addStretch(1)
        left.addLayout(acts)
        left.addStretch(1)
        body.addLayout(left, 1)

        right = QVBoxLayout(); right.setSpacing(6)
        right.addWidget(F.label("Предпросмотр", 11, T.fg_a(0.55), QFont.Weight.DemiBold))
        self.shot = PanelShot(panel)
        right.addWidget(self.shot)
        right.addStretch(1)
        if panel is not None:
            body.addLayout(right, 0)
        root.addLayout(body, 1)
        self._paint()

    def showEvent(self, e):
        super().showEvent(e)
        win = self.window()
        if not getattr(self, "_watching", False):
            win.installEventFilter(self)
            self._watching = True
            self._fresh = True
        lay = load(self.state.conf)
        if self._fresh:                     # the Settings window was opened anew
            self._fresh = False
            self.start, self.history = dict(lay), []
        elif not same(lay, self.lay):       # changed elsewhere (the tiles' menu)
            self.history.append(self.lay)
        self.lay = self._named(lay)
        self._paint()
        QTimer.singleShot(0, self.shot.refresh)

    def eventFilter(self, obj, e):
        if e.type() == QEvent.Type.Hide and obj is self.window():
            self._fresh = True
        return False

    def _button(self, text, fn):
        b = QPushButton(F.tr(text))
        b.setFont(F.font(12))
        b.setFixedHeight(F.BTN_H)
        b.setCursor(Qt.CursorShape.PointingHandCursor)
        b.setStyleSheet(F.secondary_css())
        b.clicked.connect(fn)
        return b

    def _row(self, block):
        T = F.T
        w = QWidget()
        h = QHBoxLayout(w); h.setContentsMargins(0, 3, 0, 3); h.setSpacing(4)
        eye = self._tool(lambda: self._set(toggle(self.lay, block)))
        h.addWidget(eye)
        lab = F.label(name(block), 12.5, T.fg)
        h.addWidget(lab, 1)
        up = down = None
        if block in BLOCKS:
            up = self._tool(lambda: self._set(move(self.lay, block, -1)), _icon("up", 16, T.fg_a(0.75)), "Выше")
            down = self._tool(lambda: self._set(move(self.lay, block, 1)), _icon("down", 16, T.fg_a(0.75)), "Ниже")
            h.addWidget(up); h.addWidget(down)
        self.rows_box.addWidget(w)
        return {"w": w, "eye": eye, "label": lab, "up": up, "down": down}

    def _tool(self, fn, icon=None, tip=None):
        b = QToolButton()
        b.setFixedSize(28, 26)
        b.setIconSize(QSize(16, 16))
        b.setCursor(Qt.CursorShape.PointingHandCursor)
        b.setStyleSheet(f"QToolButton{{border:none;border-radius:6px;background:transparent}}"
                        f"QToolButton:hover{{background:{F.Theme.css(F.T.tonal)}}}")
        if icon is not None:
            b.setIcon(icon)
        if tip:
            b.setToolTip(F.tr(tip))
        sp = b.sizePolicy(); sp.setRetainSizeWhenHidden(True); b.setSizePolicy(sp)
        b.clicked.connect(fn)
        return b

    @staticmethod
    def _named(lay):
        lay = normalize(lay)
        if lay.get("preset") is None:
            for pid in PRESETS:
                if same(lay, preset(pid)):
                    lay["preset"] = pid
        return lay

    def _set(self, lay, record=True):
        lay = self._named(lay)
        if same(lay, self.lay) and lay.get("preset") == self.lay.get("preset"):
            return
        if record:
            self.history.append(self.lay)
        self.lay = lay
        c = self.state.conf
        store(c, lay)
        F.save_conf(c)
        if self.panel is not None:
            self.panel.apply_layout(lay)
        self._paint()
        QTimer.singleShot(0, self.shot.refresh)

    def _look(self, key, value):
        c = self.state.conf
        lk = {**look(c), key: value}
        store_look(c, lk)
        F.save_conf(c)
        F.T.key_style, F.T.key_shape = lk["keys_style"], lk["keys_shape"]
        self.b_default.setEnabled(not same(self.lay, preset(DEFAULT)) or look(c) != look({}))
        for w in QApplication.allWidgets():
            if isinstance(w, (F.KeyButton, F.DPadRing)):
                w.update()
        QTimer.singleShot(0, self.shot.refresh)

    def default(self):
        self._set(preset(DEFAULT))
        if look(self.state.conf) != look({}):
            for k, v in look({}).items():
                self._look(k, v)
            self.style._select(0); self.shape._select(0)

    def undo(self):
        if self.history:
            self._set(self.history.pop(), record=False)

    def revert(self):
        self._set(self.start)

    def _paint(self):
        T, css = F.T, F.Theme.css
        lay = self.lay
        for pid, b in self.presets.items():
            b.setStyleSheet(F.tonal_css(F.BTN_R, "padding:0 14px;", accent=lay.get("preset") == pid))
        for i, block in enumerate(lay["order"]):
            self.rows_box.removeWidget(self.rows[block]["w"])
            self.rows_box.insertWidget(i, self.rows[block]["w"])
        for block, r in self.rows.items():
            off = block in lay["hidden"]
            r["eye"].setIcon(_icon("eye_off" if off else "eye", 16, T.fg_a(0.4 if off else 0.75)))
            r["eye"].setToolTip(F.tr("Показать" if off else "Скрыть"))
            r["label"].setStyleSheet(f"color:{css(T.fg_a(0.4) if off else T.fg)};background:transparent")
            if r["up"] is not None:
                i = lay["order"].index(block)
                r["up"].setVisible(i > 0)
                r["down"].setVisible(i < len(lay["order"]) - 1)
        self.tiles._select(TILES.index(lay["tiles"]))
        self.keys._select("sml".index(lay["keys"]))
        self.pad._select(PADS.index(lay["pad"]))
        self.b_undo.setEnabled(bool(self.history))
        self.b_revert.setEnabled(not same(lay, self.start))
        self.b_default.setEnabled(not same(lay, preset(DEFAULT)) or look(self.state.conf) != look({}))
