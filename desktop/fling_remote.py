# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
"""Remote-control modes for the Flingport panel (the "On the TV" section).

  * favourite apps: pin / reorder / rename / remove, add the app that is open on the TV,
    a catalog app or any installed app (list over ADB) — remembered per TV;
  * modes under the app grid: Arrows (the round d-pad), Touchpad (drag = arrows,
    click = OK), Numbers (digits, channels, input, guide…) and Media keys;
  * scenes ("Movie night": turn on the TV → open an app → volume 20 %) — also from the
    panel's ⋯ menu and the command line (`fling scene "Movie night"`);
  * a sleep timer (turn the TV off in N minutes), explicit Turn on / Turn off;
  * optional system-wide TV keys (Windows RegisterHotKey, off by default).

fling_app.py is a monolith; this module keeps the new remote features out of it and talks
to it through `F` (the fling_app module, set by `bind()`), so widgets here reuse its
theme, translation and helpers. Only safe ADB commands are used here (input keyevent,
monkey / am start to open an app, listing packages) — nothing that removes or resets."""
from __future__ import annotations

import math
import re
import threading
import time

from PyQt6.QtCore import QEvent, QObject, QPointF, QRectF, QSize, Qt, QTimer
from PyQt6.QtGui import QAction, QColor, QCursor, QFont, QFontMetrics, QGuiApplication, QIcon, QPainter, QPainterPath, QPalette, QPen, QPixmap
from PyQt6.QtWidgets import (QApplication, QCheckBox, QGridLayout, QHBoxLayout, QInputDialog, QLabel,
                             QListWidget, QMenu, QPushButton, QSizePolicy, QStackedWidget, QStyle,
                             QStyleOptionButton, QVBoxLayout, QWidget)

import fling_fastkeys as FK      # the TV's mouse over the fast-keys session
import fling_tvicons as TI        # names and icons of the TV's apps (the helper on the TV)

F = None          # the fling_app module (bind)

# Android key codes (the Android TV Remote protocol uses the same numbers)
K = dict(power=26, home=3, back=4, up=19, down=20, left=21, right=22, ok=23, vol_up=24, vol_down=25,
         mute=164, play_pause=85, stop=86, next=87, prev=88, rewind=89, ffwd=90,
         info=165, ch_up=166, ch_down=167, guide=172, captions=175, settings=176, input=178,
         red=183, green=184, yellow=185, blue=186, audio=222, sleep=223, wakeup=224)
K.update({str(d): 7 + d for d in range(10)})

MAX_APPS = 15
PKG_RE = re.compile(r"[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+")
SLEEP_CHOICES = (15, 30, 45, 60, 90, 120)
MODES = (("dpad", "Стрелки"), ("mouse", "Мышь"), ("num", "Цифры"), ("media", "Медиа"))

# Names for packages found on the TV over ADB (only used to label them)
KNOWN_APPS = {
    "com.google.android.youtube.tvmusic": "YouTube Music", "com.google.android.youtube.tvkids": "YouTube Kids",
    "org.xbmc.kodi": "Kodi", "org.videolan.vlc": "VLC", "tv.twitch.android.app": "Twitch",
    "org.jellyfin.androidtv": "Jellyfin", "tv.pluto.android": "Pluto TV", "com.apple.atve.androidtv.appletv": "Apple TV",
    "com.wbd.stream": "Max", "com.hulu.livingroomplus": "Hulu", "com.cbs.ott": "Paramount+",
    "com.teamsmart.videomanager.tv": "SmartTube", "com.liskovsoft.smarttubetv.beta": "SmartTube",
    "ru.ivi.client": "ivi", "ru.more.play": "Okko", "com.android.tv.settings": "Настройки",
    "com.google.android.videos": "Google TV", "com.google.android.play.games": "Play Игры",
    "com.android.vending": "Google Play",
}
_GENERIC = {"tv", "android", "app", "apps", "atv", "androidtv", "leanback", "livingroom", "ott", "client",
            "mobile", "player", "ninja", "launcher", "com", "org", "net", "ru", "beta", "free", "stream"}
_HIDDEN = {"com.google.android.tvlauncher", "com.google.android.apps.tv.launcherx",
           "com.google.android.apps.tv.launcher", "com.google.android.leanbacklauncher",
           "com.android.tv.settings", "com.mitv.tvhome.atv",          # as the phone app: no tiles for these
           "app.fling.keyboard", "app.fling.padtest"}
# Fire TV: the same apps under Amazon's own packages, tried before the Google TV ones
FIRETV_PKGS = {"com.google.android.youtube.tv": ("com.amazon.firetv.youtube",),
               "com.amazon.amazonvideo.livingroom": ("com.amazon.avod",)}
KNOWN_APPS.update({"com.amazon.firetv.youtube": "YouTube", "com.amazon.avod": "Prime Video"})
_HIDDEN.add("com.amazon.tv.launcher")

EN = [
    # modes
    ("Стрелки", "Arrows"), ("Цифры", "Numbers"), ("Медиа", "Media"),
    ("Нужна отладка (ADB)", "Needs debugging (ADB)"), ("«Подключение ТВ…» → шаг 3", "“Connect TV…” → step 3"),
    ("Мышь управляет ТВ", "The mouse drives the TV"), ("Alt или Esc — отпустить", "Alt or Esc lets it go"),
    ("Щёлкните — мышь будет управлять ТВ", "Click to drive the TV with the mouse"),
    ("Левая — щелчок, правая — назад, колёсико — прокрутка", "Left clicks, right goes back, the wheel scrolls"),
    ("Скорость курсора на ТВ", "Pointer speed on the TV"),
    ("Скорость %s · правый щелчок — изменить", "Speed %s · right-click to change"),
    ("Ведите по панели — стрелки\nЩелчок — OK\nПравая кнопка — Назад",
     "Drag on the pad for arrows\nClick for OK\nRight-click for Back"),
    ("Канал +", "Channel +"), ("Канал −", "Channel −"), ("Источник", "Input"), ("Телегид", "Guide"),
    ("Инфо", "Info"), ("Источник сигнала (HDMI, антенна…)", "Input source (HDMI, antenna…)"),
    ("Телепрограмма", "TV guide"), ("Сведения о передаче", "Programme info"),
    ("Настройки ТВ", "TV settings"), ("Субтитры", "Subtitles"), ("Звуковая дорожка", "Audio track"),
    ("Предыдущий трек", "Previous track"), ("Следующий трек", "Next track"),
    ("Перемотка назад", "Rewind"), ("Перемотка вперёд", "Fast-forward"),
    ("Пауза / Играть", "Play / Pause"), ("Стоп", "Stop"),
    ("Красная кнопка", "Red button"), ("Зелёная кнопка", "Green button"),
    ("Жёлтая кнопка", "Yellow button"), ("Синяя кнопка", "Blue button"),
    ("Цветные кнопки — для телеканалов и телетекста", "Colour buttons — for TV channels and teletext"),
    # favourite apps
    ("Добавить приложение", "Add an app"), ("Сдвинуть влево", "Move left"), ("Сдвинуть вправо", "Move right"),
    ("Переименовать…", "Rename…"), ("Убрать", "Remove"),
    ("Щелчок — открыть на ТВ, правая кнопка — изменить", "Click to open on the TV, right-click to edit"),
    ("Открытое на ТВ: ", "Open on the TV: "), ("Приложения на ТВ", "Apps on the TV"),
    ("Нужен ADB — «Подключение ТВ…»", "Needs ADB — “Connect TV…”"), ("Загружаю список…", "Loading the list…"),
    ("Не удалось получить список", "Couldn't get the list"), ("Все приложения уже добавлены", "All apps are already added"),
    ("Указать пакет…", "Enter a package…"), ("Вернуть стандартный набор", "Restore the default set"),
    ("Мест больше нет — уберите какое-нибудь приложение", "No more room — remove an app first"),
    ("Имя пакета приложения (например, org.videolan.vlc):", "App package name (for example, org.videolan.vlc):"),
    ("Название на кнопке:", "Button label:"), ("Flingport — приложение", "Flingport — app"),
    ("Это не похоже на имя пакета Android.", "That doesn't look like an Android package name."),
    ("Не удалось открыть приложение: ", "Couldn't open the app: "),
    ("Открыть приложение можно, когда пульт связан с ТВ или подключён ADB.",
     "Apps open once the remote is paired with the TV or ADB is connected."),
    ("приложение не найдено на ТВ", "the app isn't on the TV"),
    ("%s не установлено на ТВ.", "%s isn't installed on the TV."),
    ("%s открывается через ADB — включите на ТВ «Для разработчиков» → «Отладка по сети».",
     "%s opens over ADB — turn on “Developer options” → “Network debugging” on the TV."),
    # tiles
    ("Перетащите плитку, чтобы переставить", "Drag a tile to move it"),
    ("Щелчок — открыть на ТВ, долгое нажатие — изменить", "Click: open on the TV · long press: arrange"),
    ("По умолчанию", "Default"), ("Изменить плитки", "Arrange tiles"),
    ("Показывает названия и иконки приложений ТВ.", "Shows the names and icons of the TV's apps."),
    ("Помощник на ТВ", "TV helper"),
    ("Поставить", "Install"), ("Без помощника", "Without it"),
    ("Добавить приложение с ТВ", "Add an app from the TV"),
    ("Все приложения с ТВ уже на плитках", "Every app on the TV has a tile already"),
    # more menu, power, sleep timer
    ("Ещё: сцены, таймер сна, затемнение, включение", "More: scenes, sleep timer, dimming, power"),
    ("Включить ТВ", "Turn on the TV"), ("Выключить ТВ", "Turn off the TV"),
    ("Таймер сна", "Sleep timer"), ("Отменить таймер", "Cancel the timer"),
    ("Затемнение", "Dimming"), ("Выкл.", "Off"),
    ("Затемняет картинку чёрным слоем поверх неё. Подсветку ТВ это не меняет.",
     "Dims the picture with a black layer over it. The TV's backlight stays as it is."),
    ("Затемнение работает через Fling Agent на ТВ — нужен ADB.",
     "Dimming works through Fling Agent on the TV — ADB is needed."),
    ("ТВ не разрешил Fling Agent рисовать поверх приложений.",
     "The TV didn't let Fling Agent draw over other apps."),
    ("Таймер сна: ТВ выключится через ", "Sleep timer: the TV turns off in "),
    ("Через минуту ТВ выключится по таймеру сна.", "The sleep timer turns the TV off in a minute."),
    ("Таймер сна: выключаю ТВ.", "Sleep timer: turning the TV off."),
    ("Таймер сна отменён: выбран другой ТВ.", "Sleep timer cancelled: another TV was selected."),
    ("Таймер сна отменён.", "Sleep timer cancelled."),
    ("Отменить", "Cancel"),
    ("Не могу выключить ТВ: нет связи ни с пультом, ни с ADB.",
     "Can't turn the TV off: neither the remote nor ADB is connected."),
    ("Не могу включить ТВ: нет связи ни с пультом, ни с ADB.",
     "Can't turn the TV on: neither the remote nor ADB is connected."),
    ("Клавиши пульта в любой программе", "Remote keys in any app"),
    ("Ctrl+Alt+Shift и стрелки, Enter, Backspace, Home — пульт; Page Up / Page Down — громкость; "
     "Пробел — пауза; End — без звука. Работает, даже когда панель закрыта.",
     "Ctrl+Alt+Shift with the arrows, Enter, Backspace or Home control the TV; Page Up / Page Down set the volume; "
     "Space pauses; End mutes. Works even with the panel closed."),
    ("Медиаклавиши клавиатуры управляют ТВ", "Keyboard media keys control the TV"),
    ("Клавиши «Играть/Пауза», «Следующий», «Предыдущий» и «Стоп» на клавиатуре управляют ТВ, "
     "а не плеерами на компьютере.",
     "The keyboard's Play/Pause, Next, Previous and Stop keys control the TV instead of players on the computer."),
    ("Эти сочетания уже заняты другой программой: ", "These shortcuts are already taken by another app: "),
    # scenes
    ("Сцены", "Scenes"), ("Новая сцена…", "New scene…"), ("Изменить", "Edit"), ("Сцен пока нет", "No scenes yet"),
    ("Вечер кино", "Movie night"), ("Сцена «", "Scene “"), ("»: ", "”: "), ("» не найдена.", "” not found."),
    ("» запущена.", "” started."),
    ("ТВ не сообщает громкость — шаг пропущен.", "the TV doesn't report its volume — step skipped."),
    ("ТВ «", "TV “"), ("» не найден — сцена выполнена на текущем ТВ.", "” not found — the scene ran on the current TV."),
    ("Flingport — сцена", "Flingport — scene"), ("Сцена", "Scene"),
    ("Сцена выполняет шаги по порядку: например, включает ТВ, открывает приложение и ставит громкость. "
     "Запустить её можно из меню «⋯» на панели, из меню значка в трее или командой ",
     "A scene runs its steps in order: for example, it turns on the TV, opens an app and sets the volume. "
     "Run it from the “⋯” menu on the panel, from the tray icon menu or with the command "),
    ("Название", "Name"), ("Сначала переключиться на ТВ: ", "Switch to this TV first: "),
    ("Добавить шаг", "Add a step"), ("Выше", "Up"), ("Ниже", "Down"), ("Удалить шаг", "Delete step"),
    ("Удалить сцену", "Delete scene"), ("Сохранить", "Save"), ("Запустить", "Run"),
    ("Открыть приложение", "Open an app"), ("Громкость ТВ…", "TV volume…"), ("Кнопка пульта", "Remote button"),
    ("Подождать…", "Wait…"), ("Громкость ТВ, % от максимума:", "TV volume, % of the maximum:"),
    ("Подождать, секунд:", "Wait, seconds:"), ("Открыть: ", "Open: "), ("Громкость ТВ: ", "TV volume: "),
    ("Кнопка: ", "Button: "), ("Подождать ", "Wait "), ("Таймер сна: ", "Sleep timer: "),
    ("Добавьте хотя бы один шаг.", "Add at least one step."), ("Дайте сцене название.", "Give the scene a name."),
    ("Удалить сцену «", "Delete the scene “"), ("»?", "”?"),
    ("Домой", "Home"), ("Назад", "Back"), ("Без звука", "Mute"), ("Play Игры", "Play Games"),
    ("ТВ ещё не прислал свои приложения", "The TV hasn't sent its apps yet"),
    # scenes for work: what is on the computer goes to the TV, what is on the TV comes back
    ("Готовые сцены", "Ready-made scenes"),
    ("Вкладка браузера на ТВ", "Browser tab to the TV"), ("Ссылка из буфера на ТВ", "Copied link to the TV"),
    ("Снимок экрана ТВ", "TV screenshot"), ("Проверка приложения", "App check"),
    ("Экран ТВ на компьютере", "TV screen on the computer"), ("Конец работы", "End of work"),
    ("Отправить вкладку браузера", "Cast the browser tab"), ("Отправить скопированную ссылку", "Cast the copied link"),
    ("Отправить ссылку…", "Cast a link…"), ("Напечатать текст…", "Type text…"),
    ("Сделать снимок экрана ТВ", "Take a TV screenshot"), ("Открыть LIVE (экран ТВ)", "Open LIVE (the TV screen)"),
    ("Ссылка (http:// или https://):", "Link (http:// or https://):"), ("Текст для ТВ:", "Text for the TV:"),
    ("Сколько раз нажать:", "How many presses:"),
    ("Отправить: ", "Cast: "), ("Напечатать: ", "Type: "), ("Снимок экрана ТВ в «Изображения»", "TV screenshot to Pictures"),
    ("Ссылка должна начинаться с http:// или https://.", "The link must start with http:// or https://."),
    ("Ссылка слишком длинная.", "The link is too long."),
    ("Этот ТВ не выключается по сети.", "This TV can't be turned off over the network."),
    ("Вверх", "Up"), ("Вниз", "Down"), ("Влево", "Left"), ("Вправо", "Right"),
    ("Следующее", "Next"), ("Предыдущее", "Previous"), ("Громче", "Volume up"), ("Тише", "Volume down"),
    ("Субтитры", "Captions"), ("Сведения", "Info"), ("Стоп", "Stop"),
]


def bind(mod) -> None:
    """Called once by fling_app: shared helpers + the English phrases of this module."""
    global F
    if F is not None:
        return
    F = mod
    mod.EN_PHRASES.extend(EN)
    mod.EN_PHRASES.sort(key=lambda kv: -len(kv[0]))
    mod.EN_REGEX.append((re.compile(r"(\d+) мин\b"), r"\1 min"))


def tr(s: str) -> str:
    return F.tr(s)


def _dpr() -> float:
    scr = QGuiApplication.primaryScreen()
    return scr.devicePixelRatio() if scr else 1.0


def icon(name: str, size: int = 16, color: QColor | None = None) -> QIcon:
    """Small drawn icons this module needs and fling_app doesn't have (crisp at any DPI)."""
    dpr = _dpr() * 2
    pm = QPixmap(int(size * dpr), int(size * dpr))
    pm.setDevicePixelRatio(dpr)
    pm.fill(Qt.GlobalColor.transparent)
    p = QPainter(pm)
    p.setRenderHint(QPainter.RenderHint.Antialiasing)
    col = QColor(color or F.T.fg)
    s = float(size)
    if name == "more":                               # three dots
        p.setPen(Qt.PenStyle.NoPen); p.setBrush(col)
        r = s * 0.09
        for x in (0.25, 0.5, 0.75):
            p.drawEllipse(QPointF(s * x, s / 2), r, r)
    elif name == "moon":                             # crescent
        p.setPen(Qt.PenStyle.NoPen); p.setBrush(col)
        a = QPainterPath(); a.addEllipse(QRectF(s * .14, s * .14, s * .72, s * .72))
        b = QPainterPath(); b.addEllipse(QRectF(s * .38, s * .02, s * .62, s * .62))
        p.drawPath(a.subtracted(b))
    elif name == "plus":
        pen = QPen(col, s * 0.11); pen.setCapStyle(Qt.PenCapStyle.RoundCap); p.setPen(pen)
        p.drawLine(QPointF(s / 2, s * .25), QPointF(s / 2, s * .75))
        p.drawLine(QPointF(s * .25, s / 2), QPointF(s * .75, s / 2))
    p.end()
    return QIcon(pm)


# ---------------------------------------------------------------- favourite apps (per TV)

def catalog() -> list[dict]:
    return [{"name": n, "link": l, "pkg": p} for n, l, p in F.TV_APPS]


def label_for(pkg: str) -> str:
    for n, _, p in F.TV_APPS:
        if p == pkg:
            return n
    if pkg in KNOWN_APPS:
        return tr(KNOWN_APPS[pkg])
    parts = [x for x in pkg.split(".") if x.lower() not in _GENERIC]
    tail = parts[-1] if parts else pkg.split(".")[-1]
    return tail[:1].upper() + tail[1:]


def tv_id(s) -> str:
    """Per-TV settings are kept under the TV's name: it survives a new IP from the router."""
    return (s.device or {}).get("name") or s.ip or ""


def fav_apps(s) -> list[dict]:
    got = ((s.conf.get("tv_prefs") or {}).get(tv_id(s)) or {}).get("apps")
    return [dict(a) for a in got] if isinstance(got, list) else catalog()


def set_fav_apps(s, apps: list[dict] | None) -> None:
    prefs = s.conf.setdefault("tv_prefs", {})
    mine = prefs.setdefault(tv_id(s), {})
    if apps is None:
        mine.pop("apps", None)
    else:
        mine["apps"] = [{k: v for k, v in a.items() if k in ("name", "link", "pkg") and v} for a in apps][:MAX_APPS]
    F.save_conf(s.conf)
    s.changed.emit()


def adb_launch_args(app: dict) -> list[list[str]]:
    """ADB ways to open an app, tried in order. Package names are validated: the args go
    through the TV's shell."""
    pkg, link = app.get("pkg") or "", app.get("link") or ""
    out = []
    if PKG_RE.fullmatch(pkg):
        out.append(["shell", "monkey", "-p", pkg, "-c", "android.intent.category.LEANBACK_LAUNCHER", "1"])
        out.append(["shell", "monkey", "-p", pkg, "-c", "android.intent.category.LAUNCHER", "1"])
    elif link and re.fullmatch(r"[A-Za-z][\w+.-]*://[\w\-./?=&%:#~+]*", link):
        out.append(["shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", f"'{link}'"])
    return out


def firetv_apps(app: dict) -> list[dict]:
    """The app as a Fire TV has it: Amazon's package first, then the usual one."""
    return [dict(app, pkg=p) for p in FIRETV_PKGS.get(app.get("pkg") or "", ())] + [app]


def agent_launch(ip: str, app: dict) -> str | None:
    """Opens the app through Fling Agent 6+: None (opened), "missing", or why not (then ADB's ways)."""
    pkg, link = app.get("pkg") or "", app.get("link") or ""
    lk = F.AG.link_for(F._ADB, F._adb_serial(ip))
    if lk is None or not lk.has("launch"):
        return "no-agent"
    if not F.AG.answering(F._adb_serial(ip), lk):          # frozen by the TV: ADB opens it now, not in 8 s
        return "no-agent"
    if PKG_RE.fullmatch(pkg):
        return lk.launch(pkg=pkg)
    if "://" in link:
        return lk.launch(uri=link)
    return "no-target"


def parse_launcher_apps(text: str) -> list[str]:
    """`cmd package query-activities --brief …` / `pm list packages` → package names."""
    pkgs = []
    for line in (text or "").splitlines():
        line = line.strip()
        m = re.match(r"(?:package:)?([A-Za-z][\w.]*\.[\w.]+)(?:/|$)", line)
        if m and PKG_RE.fullmatch(m[1]) and m[1] not in pkgs and m[1] not in _HIDDEN:
            pkgs.append(m[1])
    return pkgs


# ---------------------------------------------------------------- controller: power, sleep timer, scenes, hotkeys

class Remote(QObject):
    """Lives on State (`state.rx`). No polling: timers run only while a sleep timer or a
    scene is running."""

    def __init__(self, state):
        super().__init__()
        self.s = state
        self.sleep_at = None             # monotonic deadline
        self.sleep_ip = None
        self._sleep_t = QTimer(self, singleShot=True)
        self._sleep_t.timeout.connect(self._sleep_tick)
        self._warned = False
        self._tv_apps: dict[str, list[str] | None] = {}     # ip → installed launcher apps (ADB), None = loading
        self._run = None                 # running scene token
        self._hotkeys = None
        state.changed.connect(self._watch_device)
        if F.P.IS_WIN and (state.conf.get("tv_hotkeys") or state.conf.get("tv_media_keys")):
            QTimer.singleShot(0, self.restart_hotkeys)
        app = QApplication.instance()
        if app is not None:
            app.aboutToQuit.connect(self.stop_hotkeys)

    # --- keys and apps
    def key(self, code: int):
        if self.s.ip:
            self.s.tv_key(code)

    def launch(self, app: dict):
        s = self.s
        if not s.ip:
            s._set(last_error="Телевизор не выбран — нажмите «Выбрать» внизу панели.")
            return
        if F.SV.is_sv(s.device):                              # Samsung: its own remote knows the apps
            s.tv_launch(app.get("link") or app.get("pkg"))
            return
        # ADB first: it opens any installed app by its package. Over the remote protocol many TVs
        # (Google TV on Xiaomi, for one) refuse market://launch?id=… and https:// links: only an
        # app's own link (vnd.youtube.launch://, netflix://) opens there.
        link = app.get("link") or ""
        own_link = "://" in link and not link.startswith(("http://", "https://", "market://"))
        name = app.get("name") or label_for(app.get("pkg") or "")
        if s.adb_ok():
            tries = firetv_apps(app) if (s.device or {}).get("firetv") else [app]
            ip, ways = s.ip, [w for a in tries for w in adb_launch_args(a)]

            def work():
                for a in tries:
                    err = agent_launch(ip, a)
                    if err != "missing":
                        break
                if err in (None, "missing"):
                    return err
                for args in ways:
                    r = F.adb_cmd(ip, args, timeout=12)
                    out = (r.stdout or "") + (r.stderr or "")
                    if r.returncode == 0 and "No activities found" not in out and "Error" not in out:
                        return None
                return "missing"

            def done(err, e):
                if not (e or err) or s.ip != ip:             # opened, or another TV chosen meanwhile
                    return
                if s.tv_paired and own_link:                  # ADB couldn't: the remote may still
                    s.atv.launch(ip, link)
                elif err == "missing":
                    s._set(last_error=tr("%s не установлено на ТВ.") % name)
                else:
                    s._set(last_error=tr("Не удалось открыть приложение: ") + tr(str(e or err)))
            s.bg(work, done)
            return
        if s.tv_paired and own_link:
            s.atv.launch(s.ip, link)
            return
        s._set(last_error=tr("%s открывается через ADB — включите на ТВ «Для разработчиков» → «Отладка по сети».") % name)

    def tv_apps(self, on_done) -> list[str] | None:
        """Launcher apps installed on the TV (ADB). Cached per TV; None while loading."""
        ip = self.s.ip
        if ip in self._tv_apps:
            return self._tv_apps[ip]
        self._tv_apps[ip] = None

        def work():
            r = F.adb_cmd(ip, ["shell", "cmd", "package", "query-activities", "--brief", "-a",
                               "android.intent.action.MAIN", "-c", "android.intent.category.LEANBACK_LAUNCHER"], timeout=15)
            pkgs = parse_launcher_apps(r.stdout) if r.returncode == 0 else []
            if not pkgs:
                r = F.adb_cmd(ip, ["shell", "pm", "list", "packages", "-3"], timeout=15)
                pkgs = parse_launcher_apps(r.stdout) if r.returncode == 0 else []
            return sorted(pkgs, key=lambda p: label_for(p).lower())

        def done(pkgs, e):
            self._tv_apps[ip] = pkgs or []
            if e or not pkgs:
                self._tv_apps.pop(ip, None)      # try again next time
            on_done(pkgs or [], e)
        self.s.bg(work, done)
        return None

    # --- power. POWER toggles, so it is sent only when the TV itself has just reported the
    # opposite state over the remote session; otherwise the one-way WAKEUP / SLEEP keys.
    def wake_box(self) -> bool:
        """The box doesn't answer (asleep, network off): Wake-on-LAN to it and to the TV it's
        plugged into, then wait for ADB and turn it on properly. False when no MAC is known."""
        import fling_keepawake as KA
        import fling_nettv as NT
        s = self.s
        ip = s.ip
        if not ip or ":" in ip:
            return False
        sent = KA.wake(s.conf, ip, s.tva.tv(), NT.wake)
        if not sent:
            s._set(last_error="Не знаю MAC-адрес приставки — включите её пультом один раз, Flingport его запомнит.")
            return False
        F.P.notify(tr("Включаю ТВ по сети…"))

        def work():
            return KA.wait_for(lambda: F.adb_wake_probe(ip))

        def done(ok, e):
            if s.ip != ip:
                return
            if ok:
                F.P.notify(tr("ТВ включён"))
                s.online[ip] = True                     # the green dot at once
                s.bg(lambda: F.adb_cmd(ip, ["shell", "input", "keyevent", "KEYCODE_WAKEUP"], timeout=8))
                s.changed.emit()
            else:
                s._set(last_error="ТВ не проснулся по сети. Включите его пультом один раз — Flingport настроит "
                                  "его, чтобы он оставался на связи во сне.")
        s.bg(work, done)
        return True

    def tv_on(self):
        s = self.s
        if F.SV.is_sv(s.device):               # a Samsung, LG, Roku, Philips, Panasonic: its own way
            if F.SV.is_miracast(s.device):
                return False
            # a Samsung's and an LG's link is a lasting one: "ready" is "on". A Roku's and a
            # Philips's only says the last request was answered — it may be off since.
            lasting = (s.device or {}).get("kind") in ("samsung", "webos", "viera")
            if not (s.sv.ready and lasting):
                s.sv.power_on()
            return True
        if s.ip and s.online.get(s.ip) is False and not s.adb_ok():
            return self.wake_box()             # asleep with its network off: wake it over the LAN
        if s.tv_paired and s.ip:
            s.atv.set_power(s.ip, True)            # by what the TV says once the session is up
        elif s.adb_ok():
            ip = s.ip
            s.bg(lambda: F.adb_cmd(ip, ["shell", "input", "keyevent", "KEYCODE_WAKEUP"], timeout=8))
        else:
            return self.wake_box() or False    # no remote, no ADB: maybe it sleeps with the network off
        return True

    def tv_off(self):
        s = self.s
        if F.SV.is_sv(s.device):               # no Android TV remote and no ADB on these: their own key
            if not s.sv.power_off():
                s._set(last_error="Этот ТВ не выключается по сети.")
                return False
            return True
        if s.tv_paired and s.ip:
            s.atv.set_power(s.ip, False)
        elif s.adb_ok():
            ip = s.ip
            s.bg(lambda: F.adb_cmd(ip, ["shell", "input", "keyevent", "KEYCODE_SLEEP"], timeout=8))
        else:
            s._set(last_error="Не могу выключить ТВ: нет связи ни с пультом, ни с ADB.")
            return False
        return True

    # --- dimming (Fling Agent 7+: a black layer over the picture)
    dim_level = 0

    def set_dim(self, level: int):
        s, ip = self.s, self.s.ip
        if not ip or not s.adb_ok():
            s._set(last_error="Затемнение работает через Fling Agent на ТВ — нужен ADB.")
            return

        def work():
            lk = F.AG.link_for(F._ADB, F._adb_serial(ip))
            if lk is None or not lk.has("dim"):
                return "agent"
            try:
                return lk.dim(level)
            except F.AG.AgentError as e:
                return "overlay" if "overlay" in str(e) else "agent"

        def done(r):
            if isinstance(r, int):
                self.dim_level = r
            elif r == "overlay":
                s._set(last_error="ТВ не разрешил Fling Agent рисовать поверх приложений.")
            else:
                s._set(last_error="Затемнение работает через Fling Agent на ТВ — нужен ADB.")
        s.bg(work, done)

    # --- sleep timer
    @property
    def sleep_left(self) -> float | None:
        return max(0.0, self.sleep_at - time.monotonic()) if self.sleep_at else None

    def set_sleep(self, minutes: int | None, quiet=False):
        if not minutes:
            was = self.sleep_at is not None
            self.sleep_at = self.sleep_ip = None
            self._sleep_t.stop()
            if was and not quiet:
                F.notify_send("Таймер сна отменён.")
            self.s.changed.emit()
            return
        self.sleep_at = time.monotonic() + minutes * 60
        self.sleep_ip = self.s.ip
        self._warned = minutes <= 1
        self._arm()
        if not quiet:
            F.notify_send(f"Таймер сна: ТВ выключится через {minutes} мин")
        self.s.changed.emit()

    def _arm(self):
        left = self.sleep_left
        if left is None:
            return
        if not self._warned and left > 60:
            self._sleep_t.start(int(min(left - 60, 3600) * 1000) + 50)
        else:
            self._sleep_t.start(int(min(left, 3600) * 1000) + 50)

    def _sleep_tick(self):
        left = self.sleep_left
        if left is None:
            return
        if left > 0.5:
            if not self._warned and left <= 61:
                self._warned = True
                F.notify_send("Через минуту ТВ выключится по таймеру сна.")
            self._arm()
            self.s.changed.emit()                 # the "turns off in N min" line
            return
        self.sleep_at = self.sleep_ip = None
        F.notify_send("Таймер сна: выключаю ТВ.")
        self.tv_off()
        self.s.changed.emit()

    def _watch_device(self):
        if self.sleep_at and self.sleep_ip and self.s.ip != self.sleep_ip:
            self.set_sleep(None, quiet=True)
            F.notify_send("Таймер сна отменён: выбран другой ТВ.")

    # --- scenes
    def scenes(self) -> list[dict]:
        got = self.s.conf.get("scenes")
        return [x for x in got if isinstance(x, dict) and x.get("name")] if isinstance(got, list) else []

    def save_scenes(self, scenes: list[dict]):
        self.s.conf["scenes"] = scenes
        F.save_conf(self.s.conf)

    def run_scene_named(self, name: str):
        name = (name or "").strip().strip('"').strip()
        for sc in self.scenes():
            if sc["name"].casefold() == name.casefold():
                return self.run_scene(sc)
        F.notify_send(tr("Сцена «") + name + tr("» не найдена."))

    def run_scene(self, sc: dict):
        token = self._run = object()
        steps = list(sc.get("steps") or [])
        s = self.s
        if not s.panel_visible():
            F.notify_send(tr("Сцена «") + sc["name"] + tr("» запущена."))

        def alive():
            return self._run is token

        def wait_until(cond, timeout, then):
            end = time.monotonic() + timeout
            def poll():
                if not alive():
                    return
                if cond() or time.monotonic() >= end:
                    then()
                else:
                    QTimer.singleShot(250, poll)
            poll()

        def note(msg):
            s._set(last_error=tr("Сцена «") + sc["name"] + tr("»: ") + tr(msg))

        def step(i):
            if not alive() or i >= len(steps):
                if alive():
                    self._run = None
                return
            st = steps[i]
            do = st.get("do")
            nxt = lambda delay=0.4: QTimer.singleShot(int(delay * 1000), lambda: step(i + 1))
            if do == "wake":
                if self.tv_on():
                    # the TV pushes is_on when it is up; a TV known only over ADB gets a few seconds
                    paired = s.tv_paired
                    wait_until(lambda: paired and s.tv_on is True, 12 if paired else 4, lambda: nxt(1.5))
                else:
                    nxt()
            elif do == "off":
                self.tv_off(); nxt(1.0)
            elif do == "app":
                self.launch(st); nxt(2.5)
            elif do == "key" and st.get("key") in K:
                n = max(1, min(20, int(st.get("n") or 1)))
                for j in range(n):                             # the TV drops keys sent faster
                    QTimer.singleShot(j * 300, lambda: alive() and self.key(K[st["key"]]))
                nxt(0.5 + (n - 1) * 0.3)
            elif do == "cast_tab":
                s.cast_tab(); nxt(3.0)
            elif do == "cast_clip":
                s.cast_clipboard(); nxt(3.0)
            elif do == "cast" and scene_link_ok(st.get("url")):
                s.cast(st["url"]); nxt(3.0)
            elif do == "text" and st.get("text"):
                s.tv_text(str(st["text"])[:500], whole=True); nxt(1.0)
            elif do == "shot":
                s.tv_screenshot(show=False); nxt(2.5)
            elif do == "live":
                F.open_live(s); nxt(1.0)
            elif do == "wait":
                nxt(max(0.0, min(600.0, float(st.get("s", 1) or 0))))
            elif do == "sleep":
                self.set_sleep(int(st.get("min") or 30)); nxt()
            elif do == "volume":
                def set_vol():
                    v = F.tv_volume_known(s)
                    if not v:
                        note("ТВ не сообщает громкость — шаг пропущен.")
                    else:
                        top = int(v["max"])
                        s.atv.set_volume(s.ip, max(0, min(top, round(top * int(st.get("pct", 20)) / 100))))
                    nxt(1.0)
                wait_until(lambda: F.tv_volume_known(s) is not None, 6, set_vol)
            else:
                nxt(0)

        want = sc.get("tv")
        if want and (s.device or {}).get("name") != want:
            d = next((x for x in s.devices if x.get("name") == want), None)
            if d is None:
                s._set(last_error=tr("ТВ «") + want + tr("» не найден — сцена выполнена на текущем ТВ."))
                step(0)
            else:
                s.select_device(d)
                wait_until(lambda: not s.tv_paired or (s.atv.connected and s.atv.host == s.ip), 8, lambda: step(0))
        else:
            step(0)

    def step_text(self, st: dict) -> str:
        do = st.get("do")
        if do == "wake":
            return tr("Включить ТВ")
        if do == "off":
            return tr("Выключить ТВ")
        if do == "app":
            return tr("Открыть: ") + (st.get("name") or st.get("pkg") or st.get("link") or "?")
        if do == "volume":
            return tr("Громкость ТВ: ") + f"{int(st.get('pct', 20))}%"
        if do == "key":
            n = max(1, min(20, int(st.get("n") or 1)))
            return tr("Кнопка: ") + tr(dict(SCENE_KEYS).get(st.get("key"), st.get("key") or "?")) + (f" ×{n}" if n > 1 else "")
        if do == "cast_tab":
            return tr("Отправить вкладку браузера")
        if do == "cast_clip":
            return tr("Отправить скопированную ссылку")
        if do == "cast":
            return tr("Отправить: ") + str(st.get("url") or "?")[:60]
        if do == "text":
            return tr("Напечатать: ") + str(st.get("text") or "")[:40]
        if do == "shot":
            return tr("Снимок экрана ТВ в «Изображения»")
        if do == "live":
            return tr("Открыть LIVE (экран ТВ)")
        if do == "wait":
            return tr(f"Подождать {int(st.get('s', 1))} с")
        if do == "sleep":
            return tr(f"Таймер сна: {int(st.get('min') or 30)} мин")
        return str(do)

    # --- system-wide TV keys (Windows, opt-in)
    def restart_hotkeys(self):
        self.stop_hotkeys()
        if not F.P.IS_WIN:
            return
        combos = []
        if self.s.conf.get("tv_hotkeys"):
            m = TvHotkeys.CAS
            combos += [(m, 0x26, "up", True), (m, 0x28, "down", True), (m, 0x25, "left", True),
                       (m, 0x27, "right", True), (m, 0x0D, "ok", False), (m, 0x08, "back", False),
                       (m, 0x24, "home", False), (m, 0x21, "vol_up", True), (m, 0x22, "vol_down", True),
                       (m, 0x20, "play_pause", False), (m, 0x23, "mute", False)]
        if self.s.conf.get("tv_media_keys"):
            combos += [(0, 0xB3, "play_pause", False), (0, 0xB0, "next", False),
                       (0, 0xB1, "prev", False), (0, 0xB2, "stop", False)]
        if not combos:
            return
        self._hotkeys = TvHotkeys(combos, lambda a: self.s.bridge.call.emit(lambda: self.hotkey(a)))
        failed = self._hotkeys.start()
        if failed:
            self.s._set(last_error=tr("Эти сочетания уже заняты другой программой: ") + ", ".join(failed))

    def stop_hotkeys(self):
        if self._hotkeys:
            self._hotkeys.stop()
            self._hotkeys = None

    def hotkey(self, action: str):
        s = self.s
        casting = s.panel == "casting"
        if action == "play_pause" and (casting or not s.remote_ready):
            s.toggle_play() if casting else None
        elif action in ("next", "prev") and s.yt_live:
            s.yt_next() if action == "next" else s.yt_prev()
        elif action in ("vol_up", "vol_down") and not s.remote_ready:
            s.set_volume(s.volume + (5 if action == "vol_up" else -5))
        elif s.remote_ready and action in K:
            s.tv_key(K[action])


class TvHotkeys:
    """Windows RegisterHotKey for several keys on one private message-loop thread (not a
    keyboard hook: Windows hands us only these combinations)."""
    MOD_ALT, MOD_CONTROL, MOD_SHIFT, MOD_NOREPEAT = 1, 2, 4, 0x4000
    CAS = MOD_CONTROL | MOD_ALT | MOD_SHIFT
    NAMES = {0x26: "↑", 0x28: "↓", 0x25: "←", 0x27: "→", 0x0D: "Enter", 0x08: "Backspace", 0x24: "Home",
             0x21: "Page Up", 0x22: "Page Down", 0x20: "Space", 0x23: "End", 0xB3: "Play/Pause",
             0xB0: "Next", 0xB1: "Previous", 0xB2: "Stop"}

    def __init__(self, combos, on_action):
        self.combos, self.on_action = combos, on_action
        self._tid = None
        self._failed: list[str] = []
        self._ready = threading.Event()

    def start(self) -> list[str]:
        self._thread = threading.Thread(target=self._loop, daemon=True, name="fling-tv-keys")
        self._thread.start()
        self._ready.wait(2)
        return self._failed

    def _loop(self):
        import ctypes
        from ctypes import wintypes
        user32, kernel32 = ctypes.windll.user32, ctypes.windll.kernel32
        self._tid = kernel32.GetCurrentThreadId()
        ids = {}
        for i, (mods, vk, action, repeat) in enumerate(self.combos, start=100):
            if user32.RegisterHotKey(None, i, mods | (0 if repeat else self.MOD_NOREPEAT), vk):
                ids[i] = action
            else:
                self._failed.append(("Ctrl+Alt+Shift+" if mods else "") + self.NAMES.get(vk, hex(vk)))
        self._ready.set()
        msg = wintypes.MSG()
        while ids and user32.GetMessageW(ctypes.byref(msg), None, 0, 0) > 0:
            if msg.message == 0x0312 and msg.wParam in ids:      # WM_HOTKEY
                try:
                    self.on_action(ids[msg.wParam])
                except Exception as e:
                    print("tv keys:", e, flush=True)
        for i in ids:
            user32.UnregisterHotKey(None, i)

    def stop(self):
        if self._tid:
            import ctypes
            ctypes.windll.user32.PostThreadMessageW(self._tid, 0x0012, 0, 0)    # WM_QUIT
            self._thread.join(1)          # its keys are free again before a new set registers them


def controller(state) -> Remote:
    rx = getattr(state, "rx", None)
    if rx is None:
        rx = state.rx = Remote(state)
    return rx


SCENE_KEYS = (("home", "Домой"), ("back", "Назад"), ("ok", "OK"),
              ("up", "Вверх"), ("down", "Вниз"), ("left", "Влево"), ("right", "Вправо"),
              ("play_pause", "Пауза / Играть"), ("stop", "Стоп"), ("next", "Следующее"), ("prev", "Предыдущее"),
              ("vol_up", "Громче"), ("vol_down", "Тише"), ("mute", "Без звука"),
              ("captions", "Субтитры"), ("info", "Сведения"), ("input", "Источник"), ("settings", "Настройки ТВ"))


SCENE_LINK_MAX = 2000


def scene_link_ok(url) -> bool:
    """A scene casts only a web link of a sane length."""
    return isinstance(url, str) and url.startswith(("http://", "https://")) and len(url) <= SCENE_LINK_MAX


def scene_templates(state) -> list[dict]:
    """Ready-made scenes for work at a computer: each opens in the editor, nothing is saved or
    run until the person says so. Only what Flingport already does by hand, in one go."""
    apps = fav_apps(state)
    app = next((a for a in apps if a.get("pkg") == state.tv_app), apps[0] if apps else None)
    check = [{"do": "wake"}]
    if app:
        check.append({"do": "app", **{k: app[k] for k in ("name", "link", "pkg") if app.get(k)}})
    check += [{"do": "wait", "s": 5}, {"do": "shot"}]
    return [
        {"name": tr("Вкладка браузера на ТВ"), "steps": [{"do": "wake"}, {"do": "cast_tab"}, {"do": "volume", "pct": 15}]},
        {"name": tr("Ссылка из буфера на ТВ"), "steps": [{"do": "wake"}, {"do": "cast_clip"}]},
        {"name": tr("Снимок экрана ТВ"), "steps": [{"do": "shot"}]},
        {"name": tr("Проверка приложения"), "steps": check},
        {"name": tr("Экран ТВ на компьютере"), "steps": [{"do": "wake"}, {"do": "live"}]},
        {"name": tr("Конец работы"), "steps": [{"do": "key", "key": "home"}, {"do": "wait", "s": 1}, {"do": "off"}]},
    ]


# ---------------------------------------------------------------- menus (panel "⋯" and the tray)

DIM_CHOICES = (0, 20, 40, 60, 80)


def fill_more_menu(m: QMenu, state, panel, tray=False):
    rx = controller(state)
    m.setToolTipsVisible(True)
    sm = m.addMenu(tr("Сцены"))
    fill_scenes_menu(sm, state, panel)
    tm = m.addMenu(tr("Таймер сна"))
    left = rx.sleep_left
    for mins in SLEEP_CHOICES:
        tm.addAction(tr(f"{mins} мин"), lambda n=mins: rx.set_sleep(n))
    if left is not None:
        tm.addSeparator()
        tm.addAction(tr("Отменить таймер"), lambda: rx.set_sleep(None))
    dm = m.addMenu(tr("Затемнение"))
    dm.setToolTipsVisible(True)
    dm.menuAction().setToolTip(tr("Затемняет картинку чёрным слоем поверх неё. Подсветку ТВ это не меняет."))
    for pct in DIM_CHOICES:
        a = dm.addAction(tr("Выкл.") if pct == 0 else f"{pct} %", lambda p=pct: rx.set_dim(p))
        a.setCheckable(True)
        a.setChecked(rx.dim_level == pct)
    if not tray:
        m.addSeparator()
        m.addAction(tr("Включить ТВ"), rx.tv_on)
        m.addAction(tr("Выключить ТВ"), rx.tv_off)
    if F.P.IS_WIN:
        m.addSeparator()
        _hotkey_items(m, state)


def _hotkey_items(m: QMenu, state):
    if F.P.IS_WIN:
        for key, title, tip in (
                ("tv_hotkeys", "Клавиши пульта в любой программе",
                 "Ctrl+Alt+Shift и стрелки, Enter, Backspace, Home — пульт; Page Up / Page Down — громкость; "
                 "Пробел — пауза; End — без звука. Работает, даже когда панель закрыта."),
                ("tv_media_keys", "Медиаклавиши клавиатуры управляют ТВ",
                 "Клавиши «Играть/Пауза», «Следующий», «Предыдущий» и «Стоп» на клавиатуре управляют ТВ, "
                 "а не плеерами на компьютере.")):
            a = m.addAction(tr(title), lambda k=key: _toggle_conf(state, k))
            a.setCheckable(True); a.setChecked(bool(state.conf.get(key)))
            a.setToolTip(tr(tip))


def _toggle_conf(state, key):
    state.conf[key] = not state.conf.get(key)
    F.save_conf(state.conf)
    controller(state).restart_hotkeys()


def fill_scenes_menu(sm: QMenu, state, panel):
    rx = controller(state)
    scenes = rx.scenes()
    for sc in scenes:
        sm.addAction(sc["name"], lambda sc=sc: rx.run_scene(sc))
    if not scenes:
        sm.addAction(tr("Сцен пока нет")).setEnabled(False)
    sm.addSeparator()
    sm.addAction(tr("Новая сцена…"), lambda: open_scene_editor(state, panel, None))
    tm = sm.addMenu(tr("Готовые сцены"))
    for t in scene_templates(state):
        tm.addAction(t["name"], lambda t=t: open_scene_editor(state, panel, None, t))
    if scenes:
        em = sm.addMenu(tr("Изменить"))
        for i, sc in enumerate(scenes):
            em.addAction(sc["name"], lambda i=i: open_scene_editor(state, panel, i))


def more_button(panel) -> QPushButton:
    """The "⋯" key in the remote header: scenes, sleep timer, turn on / off."""
    b = F.KeyButton(text=" ", size=32)
    b.setText("")
    b.setIcon(icon("more", 16, F.T.fg))
    b.setIconSize(QSize(16, 16))
    b.setToolTip("Ещё: сцены, таймер сна, затемнение, включение")

    def show():
        m = QMenu(panel)
        fill_more_menu(m, panel.state, panel)
        m.exec(b.mapToGlobal(b.rect().bottomLeft()))
    b.clicked.connect(show)
    return b


class SleepRow(QWidget):
    """"Sleep timer: the TV turns off in 25 min  [Cancel]" under the remote header."""

    def __init__(self, state):
        super().__init__()
        self.s = state
        self.row = QWidget()
        self.row.setObjectName("sleeprow")
        self.row.setAttribute(Qt.WidgetAttribute.WA_StyledBackground)
        self.row.setStyleSheet(f"QWidget#sleeprow{{background:{F.Theme.css(F.T.acc_a(0.12))};border-radius:6px}}")
        h = QHBoxLayout(self.row); h.setContentsMargins(8, 3, 4, 3); h.setSpacing(6)
        moon = QLabel(); moon.setPixmap(icon("moon", 12, F.T.accent).pixmap(12, 12)); moon.setFixedSize(12, 12)
        self.text = F.label("", 10.5, F.T.accent, QFont.Weight.DemiBold)
        cancel = QPushButton()
        cancel.setText("Отменить")
        cancel.setFont(F.font(10.5, QFont.Weight.DemiBold))
        cancel.setCursor(Qt.CursorShape.PointingHandCursor)
        cancel.setFocusPolicy(Qt.FocusPolicy.NoFocus)
        cancel.setFixedHeight(22)
        cancel.setStyleSheet(
            f"QPushButton{{border:none;border-radius:5px;padding:0 8px;color:{F.Theme.css(F.T.accent)};"
            f"background:{F.Theme.css(F.T.fg_a(0.07))}}}")
        F.Wash(cancel, F.T.acc_a(0.22), 5)               # eased hover, as on the keys
        cancel.clicked.connect(lambda: controller(state).set_sleep(None))
        h.addWidget(moon, 0, Qt.AlignmentFlag.AlignVCenter); h.addWidget(self.text, 1); h.addWidget(cancel)
        v = QVBoxLayout(self); v.setContentsMargins(10, 0, 10, 6); v.addWidget(self.row)
        self.hide()

    def sync(self):
        left = controller(self.s).sleep_left
        if left is None:
            self.setVisible(False)
            return
        self.text.setText(f"Таймер сна: ТВ выключится через {max(1, math.ceil(left / 60))} мин")
        self.setVisible(True)


# ---------------------------------------------------------------- the favourite-apps grid
#
# The tiles above the remote, as on the phone: each TV has its own; with nothing chosen yet they
# are the apps that TV really has (the well-known ones first); a long press on a tile starts
# arranging — drag a tile onto another to move it there, ✕ takes it off, "+" adds one from the
# TV's own list. Names and icons come from Flingport's helper on the TV (fling_tvicons), once the
# person agreed to it.

AUTO_APPS = 8                      # tiles Flingport makes by itself
_ICONS: dict = {}                  # (package, pixels, icons version) → QIcon


def saved_apps(s) -> list[dict] | None:
    """The tiles the person (or Flingport, once) chose for this TV; None: nothing chosen yet."""
    got = ((s.conf.get("tv_prefs") or {}).get(tv_id(s)) or {}).get("apps")
    return [dict(a) for a in got] if isinstance(got, list) else None


def tile_name(a: dict) -> str:
    pkg = a.get("pkg") or ""
    made = label_for(pkg) if pkg else ""
    name = a.get("name") or made
    own = TI.label(pkg)
    return own if own and name == made else name     # a name made from the package → the TV's own


def tile_icon(pkg: str | None, size: int = 16) -> QIcon | None:
    """The app's icon from the TV, corners rounded like a launcher icon; None when not read yet."""
    path = TI.icon_file(pkg)
    if not path:
        return None
    key = (pkg, size, TI.version)
    if key not in _ICONS:
        src = QPixmap(path)
        if src.isNull():
            return None
        dpr = _dpr()
        px = max(1, int(size * dpr))
        src = src.scaled(px, px, Qt.AspectRatioMode.KeepAspectRatio, Qt.TransformationMode.SmoothTransformation)
        pm = QPixmap(px, px)
        pm.fill(Qt.GlobalColor.transparent)
        p = QPainter(pm)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        clip = QPainterPath()
        clip.addRoundedRect(QRectF(0, 0, px, px), px * 0.22, px * 0.22)
        p.setClipPath(clip)
        p.drawPixmap((px - src.width()) // 2, (px - src.height()) // 2, src)
        p.end()
        pm.setDevicePixelRatio(dpr)
        _ICONS[key] = QIcon(pm)
    return _ICONS[key]


class Tile(QPushButton):
    """One app: a click opens it on the TV; a long press (or a drag while arranging) moves it."""
    HOLD_MS = 450

    def __init__(self, grid, index: int, app: dict):
        super().__init__()
        self.grid, self.index, self.app = grid, index, app
        self.pkg = app.get("pkg")
        self.name = tile_name(app)
        self.setFixedHeight(grid.tile_h)
        self.setFocusPolicy(Qt.FocusPolicy.NoFocus)
        self.setCursor(Qt.CursorShape.PointingHandCursor)
        self.setSizePolicy(QSizePolicy.Policy.Ignored, QSizePolicy.Policy.Fixed)
        ic = tile_icon(self.pkg)
        self.has_icon = ic is not None
        if ic is not None:
            self.setIcon(ic)
            self.setIconSize(QSize(16, 16))
        self._active = self._target = self._lifted = False
        self._press = None
        self._moved = False
        self._hold = QTimer(self, singleShot=True, interval=self.HOLD_MS)
        self._hold.timeout.connect(self._held)
        self._tint = F.Tint(self) if F.motion() else None   # painted hover / press, as on the keys
        self.badge = QPushButton(self)                      # take the tile off: only while arranging
        self.badge.setIcon(F.glyph("close", 8, QColor("white"), 2.2))   # drawn: the ✕ character costs a font search
        self.badge.setIconSize(QSize(8, 8))
        self.badge.setFixedSize(14, 14)
        self.badge.setFocusPolicy(Qt.FocusPolicy.NoFocus)
        self.badge.setCursor(Qt.CursorShape.PointingHandCursor)
        self.badge.setStyleSheet(f"QPushButton{{border:none;border-radius:7px;color:white;background:{F.Theme.css(F.T.red)}}}")
        self.badge.setToolTip(tr("Убрать"))
        self.badge.clicked.connect(lambda: grid._remove(self.index))
        self.badge.setVisible(grid.edit)
        self.setContextMenuPolicy(Qt.ContextMenuPolicy.CustomContextMenu)
        self.customContextMenuRequested.connect(lambda pos: grid._chip_menu(self.index, self.mapToGlobal(pos)))
        self.clicked.connect(lambda: controller(grid.s).launch(app))
        self._paint()
        self._tip()

    def _tip(self):
        self.setToolTip(self.name + "\n" + (tr("Перетащите плитку, чтобы переставить") if self.grid.edit
                                           else tr("Щелчок — открыть на ТВ, долгое нажатие — изменить")))

    def set_active(self, a: bool):
        if a != self._active:
            self._active = a
            self._paint()

    def mark(self, target=False, lifted=False):
        if (target, lifted) != (self._target, self._lifted):
            self._target, self._lifted = target, lifted
            self._paint()

    def _paint(self):
        T, css = F.T, F.Theme.css
        on = self._active or self._target
        self.setFont(F.font(10.5, QFont.Weight.DemiBold if on else QFont.Weight.Normal))
        pad = "padding:0 4px;text-align:left;" if self.has_icon else ""
        st = F.tonal_css(6, pad, accent=on)            # tonal tiles, like the phone's
        if self._tint is not None:
            st = f"QPushButton{{border:none;border-radius:6px;{pad}background:transparent}}"
        elif self._target:
            st += f"QPushButton{{background:{css(T.primary)};color:{css(T.on_primary)}}}"
        elif self._lifted:
            st += f"QPushButton{{color:{css(T.fg_a(0.35))}}}"
        if st != getattr(self, "_st", None):         # a new style sheet re-styles the tile: only on a change
            self._st = st
            self.setStyleSheet(st)
        self._elide()

    def _elide(self):
        room = self.width() - (30 if self.has_icon else 10) - (10 if self.grid.edit else 0)   # the ✕ badge
        fm = QFontMetrics(self.font())
        QPushButton.setText(self, fm.elidedText(self.name, Qt.TextElideMode.ElideRight, max(room, 20)))

    def paintEvent(self, e):
        if self._tint is None:
            return super().paintEvent(e)
        T = F.T
        if self._target or self.isDown():
            bg, fg, hv = T.primary, T.on_primary, T.primary
        elif self._active:
            bg, fg = T.primary_container, T.on_primary_container
            hv = F.Theme.mix(bg, fg, 0.10)
        else:
            bg, fg, hv = T.tonal, T.on_tonal, T.tonal_hover
        bg, fg = self._tint.colors(bg, fg, hv, self.isEnabled())
        if self._lifted:
            fg = T.fg_a(0.35)
        elif not self.isEnabled():
            fg = QColor(fg); fg.setAlphaF(0.4)
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        p.setPen(Qt.PenStyle.NoPen)
        p.setBrush(bg)
        p.drawRoundedRect(QRectF(self.rect()), 6, 6)
        opt = QStyleOptionButton()
        self.initStyleOption(opt)
        opt.palette.setColor(QPalette.ColorRole.ButtonText, fg)
        self.style().drawControl(QStyle.ControlElement.CE_PushButton, opt, p, self)
        p.end()

    def resizeEvent(self, e):
        super().resizeEvent(e)
        self.badge.move(self.width() - self.badge.width(), 0)
        self._elide()

    # --- a click, a long press, a drag
    def _held(self):
        if self._press is not None:
            self._moved = True                    # no launch on release
            self.grid.set_edit(True)
            self.grid._drag_over(self.index, self.mapToGlobal(self._press))

    def mousePressEvent(self, e):
        if e.button() == Qt.MouseButton.LeftButton:
            self._press, self._moved = e.position().toPoint(), False
            if not self.grid.edit:
                self._hold.start()
        super().mousePressEvent(e)

    def mouseMoveEvent(self, e):
        if self._press is not None:
            far = (e.position().toPoint() - self._press).manhattanLength() >= QApplication.startDragDistance()
            if self.grid.edit and (far or self._moved):
                self._moved = True
                self.grid._drag_over(self.index, e.globalPosition().toPoint())
                return
            if far:
                self._hold.stop()                 # the pointer left: not a long press
        super().mouseMoveEvent(e)

    def mouseReleaseEvent(self, e):
        self._hold.stop()
        pressed, self._press = self._press is not None, None
        quiet = pressed and (self._moved or self.grid.edit)      # arranging: nothing opens on the TV
        if quiet:
            self.blockSignals(True)
        super().mouseReleaseEvent(e)
        if quiet:
            self.blockSignals(False)
            if self._moved:
                self.grid._drop(self.index, e.globalPosition().toPoint())
        self._moved = False


class AppGrid(QWidget):
    """The app tiles of the remote: this TV's own, plus a "+" tile."""

    def __init__(self, state, panel):
        super().__init__()
        self.s, self.panel = state, panel
        self.edit = False
        v = QVBoxLayout(self)
        v.setContentsMargins(12, 0, 12, 8)
        v.setSpacing(4)
        self.grid = QGridLayout()
        self.grid.setContentsMargins(0, 0, 0, 0)
        self.grid.setSpacing(4)
        v.addLayout(self.grid)

        def link(text, on, accent=False):
            b = QPushButton(text)
            b.setFocusPolicy(Qt.FocusPolicy.NoFocus)
            b.setCursor(Qt.CursorShape.PointingHandCursor)
            b.setFont(F.font(10.5, QFont.Weight.DemiBold if accent else QFont.Weight.Normal))
            b.setStyleSheet(f"QPushButton{{border:none;background:transparent;padding:2px 6px;"
                            f"color:{F.Theme.css(F.T.accent if accent else F.T.fg_a(0.7))}}}"
                            f"QPushButton:hover{{color:{F.Theme.css(F.T.accent)}}}")
            b.clicked.connect(on)
            return b

        # while arranging: what to do, back to Flingport's own choice, done
        self.bar = QWidget()
        bl = QHBoxLayout(self.bar)
        bl.setContentsMargins(0, 0, 0, 0)
        bl.setSpacing(2)
        hint = QLabel(tr("Перетащите плитку, чтобы переставить"))
        hint.setFont(F.font(10))
        hint.setStyleSheet(f"color:{F.Theme.css(F.T.fg_a(0.5))};background:transparent")
        bl.addWidget(hint, 1)
        bl.addWidget(link(tr("По умолчанию"), self._reset))
        bl.addWidget(link(tr("Готово"), lambda: self.set_edit(False), accent=True))
        self.bar.setVisible(False)
        v.addWidget(self.bar)

        # the helper on the TV: asked once, nothing goes onto the TV before that
        self.ask = QWidget()
        al = QHBoxLayout(self.ask)
        al.setContentsMargins(0, 0, 0, 0)
        al.setSpacing(2)
        q = QLabel(tr("Помощник на ТВ"))
        q.setToolTip(tr("Показывает названия и иконки приложений ТВ."))
        q.setFont(F.font(10))
        q.setStyleSheet(f"color:{F.Theme.css(F.T.fg_a(0.6))};background:transparent")
        al.addWidget(q, 1)
        al.addWidget(link(tr("Поставить"), lambda: self._helper("yes"), accent=True))
        al.addWidget(link(tr("Без помощника"), lambda: self._helper("no")))
        self.ask.setVisible(False)
        v.addWidget(self.ask)

        self.chips: list = []
        self.plus = None
        self.per_row = 0                  # tiles per row from the panel layout; 0: as below
        self.tile_h = 24
        self._key = None
        self._active = object()
        self._listed: set = set()         # TVs whose app list was read in this run
        self._installed: dict = {}        # ip → every package on that TV (for "+")
        self._icons_asked: set = set()
        self.sync()

    # --- drawing
    def _build(self, apps):
        while self.grid.count():
            w = self.grid.takeAt(0).widget()
            if w:
                w.hide()
                w.setParent(None)        # gone from the panel now, freed on the next loop turn
                w.deleteLater()
        self.chips = []
        cols = self.per_row or (3 if any(TI.icon_file(a.get("pkg")) for a in apps) else 4)   # with icons: wider tiles
        for c in range(max(cols, self.grid.columnCount(), 4)):
            self.grid.setColumnStretch(c, 1 if c < cols else 0)
        for i, a in enumerate(apps):
            ch = Tile(self, i, a)
            self.chips.append(ch)
            self.grid.addWidget(ch, i // cols, i % cols)
        plus = F.Chip("", lambda: None)
        plus.setIcon(icon("plus", 12, F.T.on_tonal))
        plus.setIconSize(QSize(12, 12))
        plus.setFixedHeight(self.tile_h)
        plus.setToolTip(tr("Добавить приложение с ТВ"))
        plus.clicked.disconnect()
        plus.clicked.connect(lambda: self._add_menu(plus.mapToGlobal(plus.rect().bottomLeft())))
        self.plus = plus
        n = len(apps)
        if n < MAX_APPS:
            self.grid.addWidget(plus, n // cols, n % cols)
        else:
            plus.setParent(self)
            plus.hide()
        self._active = object()

    def sync(self):
        s = self.s
        if self.edit and not self.panel.isVisible():
            self.set_edit(False, place=False)                # the panel was closed while arranging
        apps = fav_apps(s)
        key = (tv_id(s), TI.version, tuple((a.get("name"), a.get("pkg"), a.get("link")) for a in apps))
        if key != self._key:
            self._key = key
            self._build(apps)
        if self._active != s.tv_app:
            self._active = s.tv_app
            for ch in self.chips:
                ch.set_active(bool(ch.pkg) and ch.pkg == s.tv_app)
        adb = s.adb_ok()
        ask = adb and TI.available() and not TI.asked(s.conf)
        if ask != self.ask.isVisibleTo(self):
            self.ask.setVisible(ask)
        if adb and not ask and self.panel.isVisible():
            self._read_tv()
            self._want_icons(apps)

    def set_layout(self, per_row: int, tile_h: int = 24):
        """Tiles per row (0: Flingport picks) and the tile height, from the panel layout."""
        if (per_row, tile_h) != (self.per_row, self.tile_h):
            self.per_row, self.tile_h = per_row, tile_h
            self._key = None                  # build the tiles again
            self.sync()

    def set_edit(self, on: bool, place=True):
        if on == self.edit:
            return
        self.edit = on
        self.bar.setVisible(on)
        for ch in self.chips:
            ch.badge.setVisible(on)
            ch.mark()
            ch._elide()
            ch._tip()
        if place and self.panel.isVisible():
            QTimer.singleShot(0, self.panel.place)           # the panel grows / shrinks by one line

    # --- what the TV has
    def _read_tv(self):
        """Once per TV and run, over ADB: the TV's launcher apps (with names and icons when the
        helper may run) and every installed package. Nothing chosen yet → Flingport's own tiles;
        tiles of apps the TV no longer has go. A short or failed answer changes nothing."""
        s, ip = self.s, self.s.ip
        if not ip or ip in self._listed:
            return
        self._listed.add(ip)
        helper = TI.allowed(s.conf) and TI.available()

        def work():
            r = F.adb_cmd(ip, ["shell", "pm", "list", "packages"], timeout=15)
            installed = {l.strip()[8:] for l in (r.stdout or "").splitlines() if l.strip().startswith("package:")}
            if r.returncode != 0 or len(installed) < 10:
                raise OSError("no package list")
            listed = []
            if helper:
                try:
                    listed = TI.all_apps(F.adb_cmd, ip)       # the helper: names and icons too
                except Exception as e:
                    print("tv icons:", repr(e), flush=True)
            q = F.adb_cmd(ip, ["shell", "cmd", "package", "query-activities", "--brief", "-a",
                               "android.intent.action.MAIN", "-c", "android.intent.category.LEANBACK_LAUNCHER"], timeout=15)
            tv = parse_launcher_apps(q.stdout) if q.returncode == 0 else []
            if tv:                                            # the TV launcher's own list: only those become tiles
                listed = [p for p in listed if p in tv] + [p for p in tv if p not in listed]
            return installed, [p for p in listed if p in installed and p not in _HIDDEN]

        def done(r, e):
            if e or not r:
                self._listed.discard(ip)                     # the TV was asleep: again next time
                return
            installed, have = r
            self._installed[ip] = have
            if ip != s.ip:
                return
            chosen = saved_apps(s)
            if chosen is not None:
                kept = [a for a in chosen if not a.get("pkg") or a["pkg"] in installed
                        or not PKG_RE.fullmatch(a["pkg"])]
                if len(kept) != len(chosen):
                    set_fav_apps(s, kept)
                else:
                    s.changed.emit()                         # the names and icons that just came
                return
            if not have:
                return
            links = {p: l for _, l, p in F.TV_APPS}
            order = [p for _, _, p in F.TV_APPS if p in have]                 # well-known first
            order += [p for p in KNOWN_APPS if p in have and p not in order]
            order += sorted((p for p in have if p not in order), key=lambda p: (TI.label(p) or label_for(p)).lower())
            set_fav_apps(s, [{"name": label_for(p), "pkg": p, "link": links.get(p, "")} for p in order[:AUTO_APPS]])
        s.bg(work, done)

    def _want_icons(self, apps):
        """Icons of the tiles the helper hasn't read yet: once per set of missing ones."""
        s, ip = self.s, self.s.ip
        if not ip or not TI.allowed(s.conf) or not TI.available():
            return
        need = TI.missing(a.get("pkg") for a in apps)
        mark = (ip, tuple(need))
        if not need or mark in self._icons_asked:
            return
        self._icons_asked.add(mark)

        def done(got, e):
            if e:
                self._icons_asked.discard(mark)              # the TV was asleep: try again later
                print("tv icons:", repr(e), flush=True)
            elif got:
                s.changed.emit()
        s.bg(lambda: TI.fetch(F.adb_cmd, ip, need), done)

    def _helper(self, answer: str):
        self.s.conf["tv_helper"] = answer
        F.save_conf(self.s.conf)
        self._listed.discard(self.s.ip)                      # read the TV again, with the helper this time
        self.s.changed.emit()

    # --- arranging
    def _tile_at(self, gpos):
        for ch in self.chips:
            if ch.rect().contains(ch.mapFromGlobal(gpos)):
                return ch.index
        return None

    def _drag_over(self, i, gpos):
        at = self._tile_at(gpos)
        for ch in self.chips:
            ch.mark(target=ch.index == at and at != i, lifted=ch.index == i)

    def _drop(self, i, gpos):
        at = self._tile_at(gpos)
        for ch in self.chips:
            ch.mark()
        apps = fav_apps(self.s)
        if at is not None and at != i and 0 <= i < len(apps) and 0 <= at < len(apps):
            apps.insert(at, apps.pop(i))                     # the dragged tile takes that place
            set_fav_apps(self.s, apps)

    def _reset(self):
        set_fav_apps(self.s, None)
        self._listed.discard(self.s.ip)                      # Flingport's own choice, from what the TV has now

    def _chip_menu(self, i, at):
        m = QMenu(self.panel)
        if not self.edit:
            m.addAction(tr("Изменить плитки"), lambda: self.set_edit(True))
        m.addAction(tr("Переименовать…"), lambda: self._rename(i))
        m.addSeparator()
        m.addAction(tr("Убрать"), lambda: self._remove(i))
        m.exec(at)

    def _remove(self, i):
        apps = fav_apps(self.s)
        if 0 <= i < len(apps):
            del apps[i]
            set_fav_apps(self.s, apps)

    def _ask(self, prompt, text=""):
        """Text input over the popup panel: hide it, ask, bring it back."""
        self.panel.hide()
        val, ok = QInputDialog.getText(None, tr("Flingport — приложение"), tr(prompt), text=text)
        QTimer.singleShot(0, self.panel.show_panel)
        return val.strip() if ok else None

    def _rename(self, i):
        apps = fav_apps(self.s)
        if not 0 <= i < len(apps):
            return
        name = self._ask("Название на кнопке:", tile_name(apps[i]))
        if name:
            apps[i]["name"] = name[:40]
            set_fav_apps(self.s, apps)

    def _add(self, app: dict):
        apps = fav_apps(self.s)
        if len(apps) >= MAX_APPS:
            self.s._set(last_error="Мест больше нет — уберите какое-нибудь приложение")
            return
        if any(a.get("pkg") == app.get("pkg") for a in apps if app.get("pkg")):
            return
        if not app.get("pkg") and any(a.get("link") == app.get("link") for a in apps if app.get("link")):
            return
        set_fav_apps(self.s, apps + [app])

    def _add_package(self):
        pkg = self._ask("Имя пакета приложения (например, org.videolan.vlc):")
        if not pkg:
            return
        if not PKG_RE.fullmatch(pkg):
            self.s._set(last_error="Это не похоже на имя пакета Android.")
            return
        self._add({"name": label_for(pkg), "pkg": pkg})

    def _add_menu(self, at):
        """The TV's apps that have no tile yet, with their icons."""
        s, rx = self.s, controller(self.s)
        apps = fav_apps(s)
        have = {a.get("pkg") for a in apps}
        m = QMenu(self.panel)
        full = len(apps) >= MAX_APPS
        if full:
            m.addAction(tr("Мест больше нет — уберите какое-нибудь приложение")).setEnabled(False)
            m.addSeparator()

        if s.tv_app and s.tv_app not in have and s.tv_app not in _HIDDEN:
            a = m.addAction(tr("Открытое на ТВ: ") + (TI.label(s.tv_app) or label_for(s.tv_app)),
                            lambda p=s.tv_app: self._add({"name": label_for(p), "pkg": p}))
            a.setEnabled(not full)
            m.addSeparator()
        links = {p: l for _, l, p in F.TV_APPS}
        if s.adb_ok():
            sep = m.addSeparator()
            m.addAction(tr("Указать пакет…"), self._add_package).setEnabled(not full)
            shown: list = []

            def line(text):
                a = QAction(tr(text), m)
                a.setEnabled(False)
                return a

            def one(p):
                a = QAction(TI.label(p) or label_for(p), m)
                ic = tile_icon(p, 18)
                if ic is not None:
                    a.setIcon(ic)
                a.setEnabled(not full)
                a.triggered.connect(lambda _=False: self._add({"name": label_for(p), "pkg": p, "link": links.get(p, "")}))
                return a

            def fill(pkgs, err=None):
                for a in shown:
                    m.removeAction(a)
                shown.clear()
                if pkgs is None:
                    acts = [line("Загружаю список…")]
                elif err or not pkgs:
                    acts = [line("Не удалось получить список")]
                else:
                    free = sorted((p for p in pkgs if p not in have and p not in _HIDDEN),
                                  key=lambda p: (TI.label(p) or label_for(p)).lower())
                    acts = [one(p) for p in free] or [line("Все приложения с ТВ уже на плитках")]
                m.insertActions(sep, acts)
                shown.extend(acts)

            def loaded(pkgs, err):
                try:
                    fill(pkgs or [], err)                    # the menu may still be open: fill it in place
                except RuntimeError:                         # …or already gone
                    pass

            known = self._installed.get(s.ip)
            fill(known if known else rx.tv_apps(loaded))
        else:
            own = s.sv.tv_apps() if F.SV.is_sv(s.device) else []
            # by what a tile opens, not by its name (a tile can be renamed): the same link, or a
            # well-known app's tile of that name (YouTube from the usual ones is the TV's YouTube)
            linked = {a.get("link") for a in apps if a.get("link")}
            usual = {label_for(a["pkg"]).casefold() for a in apps if a.get("pkg")}
            for name, link in own:                            # a Samsung: the apps it says it has
                if link not in linked and name.casefold() not in usual:
                    m.addAction(name, lambda n=name, l=link: self._add({"name": n, "link": l})).setEnabled(not full)
            for c in ([] if own else catalog()):              # no list from the TV, no ADB: the usual ones
                if c["pkg"] not in have:
                    m.addAction(c["name"], lambda c=c: self._add(c)).setEnabled(not full)
            if (s.device or {}).get("kind") == "samsung" and not own:
                m.addSeparator()
                m.addAction(tr("ТВ ещё не прислал свои приложения")).setEnabled(False)
            if not F.SV.is_sv(s.device):
                m.addSeparator()
                m.addAction(tr("Нужен ADB — «Подключение ТВ…»")).setEnabled(False)
        if not self.edit and apps:
            m.addSeparator()
            m.addAction(tr("Изменить плитки"), lambda: self.set_edit(True))
        m.exec(at)


# ---------------------------------------------------------------- modes: arrows · touchpad · numbers · media

def _text_key(text, tip, on, w=None, h=26):
    """A rounded key with a word on it (the Pill look without an icon)."""
    b = F.TonalButton(6, "padding:0 8px;")              # painted: eased hover and press
    b.setText(text)
    b.setToolTip(tip or "")
    b.setFont(F.font(11))
    b.setFixedHeight(h)
    if w:
        b.setFixedWidth(w)
    b.setFocusPolicy(Qt.FocusPolicy.NoFocus)
    b.setCursor(Qt.CursorShape.PointingHandCursor)
    b.clicked.connect(on)
    return b


def _color_key(color: str, tip: str, on):
    b = QPushButton()
    b.setFixedSize(30, 14)
    b.setToolTip(tip)
    b.setFocusPolicy(Qt.FocusPolicy.NoFocus)
    b.setCursor(Qt.CursorShape.PointingHandCursor)
    c = QColor(color)
    hov = QColor(c); hov = hov.lighter(125)
    b.setStyleSheet(f"QPushButton{{border:none;border-radius:7px;background:{c.name()}}}"
                    f"QPushButton:hover{{background:{hov.name()}}}")
    b.clicked.connect(on)
    return b


class MousePad(QWidget):
    """The remote's "Мышь" mode: a click captures the computer's mouse, and its moves, buttons and
    wheel drive a real mouse plugged into the TV — UHID over the fast-keys scrcpy session, as the
    Android app's MouseView. Android TV draws its own pointer. Alt or Esc (or closing the panel)
    gives the mouse back; the TV's mouse is unplugged then and its pointer goes."""
    GAIN = 1.0                                   # TV counts per logical pixel the mouse moves

    def __init__(self, state, w=300, h=150):
        super().__init__()
        self.s = state
        self.setFixedSize(w, h)
        self.setFocusPolicy(Qt.FocusPolicy.NoFocus)
        self.setCursor(Qt.CursorShape.PointingHandCursor)
        self.captured = False
        self._center = None
        self._res = [0.0, 0.0]
        self._wheel = 0.0
        self._buttons = 0
        self._fk = None

    # ---- the TV's mouse
    def _send(self, dx=0, dy=0, wheel=0):
        fk = self._fk
        if fk is not None:
            fk.send(FK.uhid_input(FK.MOUSE_ID, FK.mouse_report(self._buttons, dx, dy, wheel)))

    def capture(self):
        if self.captured:
            return
        if not self.s.adb_ok():
            self.update()
            return
        self._fk = self.s._fastkeys_for(self.s.ip)
        if self._fk is None:
            return
        self._fk.plug(FK.MOUSE_ID, FK.uhid_create(FK.MOUSE_ID, "Flingport Mouse", FK.HID_MOUSE))
        self.captured = True
        self._res, self._wheel, self._buttons = [0.0, 0.0], 0.0, 0
        self._center = self.mapToGlobal(self.rect().center())
        self.grabMouse()
        self.setMouseTracking(True)
        self.setCursor(Qt.CursorShape.BlankCursor)
        QCursor.setPos(self._center)
        QApplication.instance().installEventFilter(self)
        print("mouse: captured", flush=True)
        self.update()

    def release(self):
        if not self.captured:
            return
        self.captured = False
        QApplication.instance().removeEventFilter(self)
        self.releaseMouse()
        self.setMouseTracking(False)
        self.setCursor(Qt.CursorShape.PointingHandCursor)
        if self._buttons:
            self._buttons = 0
            self._send()
        if self._fk is not None:
            self._fk.unplug(FK.MOUSE_ID)
        if self._center is not None:
            QCursor.setPos(self._center)
        print("mouse: released", flush=True)
        self.update()

    # ---- Qt
    def eventFilter(self, obj, e):
        if self.captured and e.type() == QEvent.Type.KeyPress and e.key() in (Qt.Key.Key_Alt, Qt.Key.Key_Escape):
            self.release()
            return True
        return False

    def hideEvent(self, e):
        self.release()
        super().hideEvent(e)

    _MASK = {Qt.MouseButton.LeftButton: FK.LEFT, Qt.MouseButton.RightButton: FK.RIGHT,
             Qt.MouseButton.MiddleButton: FK.MIDDLE}

    def mousePressEvent(self, e):
        if not self.captured:
            if e.button() == Qt.MouseButton.LeftButton:
                self.capture()
            elif e.button() == Qt.MouseButton.RightButton:
                self._speed_menu(e.globalPosition().toPoint())
            return
        m = self._MASK.get(e.button())
        if m:
            self._buttons |= m
            self._send()

    def mouseReleaseEvent(self, e):
        if not self.captured:
            return
        m = self._MASK.get(e.button())
        if m:
            self._buttons &= ~m
            self._send()

    def mouseMoveEvent(self, e):
        if not self.captured or self._center is None:
            return
        g = e.globalPosition()
        dx, dy = g.x() - self._center.x(), g.y() - self._center.y()
        if dx == 0 and dy == 0:
            return
        k = self.GAIN * float(self.s.conf.get("pc_mouse_speed", 1.0))
        self._res[0] += dx * k
        self._res[1] += dy * k
        cx, cy = int(self._res[0]), int(self._res[1])
        self._res[0] -= cx
        self._res[1] -= cy
        while cx or cy:                              # a report carries at most 127 each way
            sx, sy = max(-127, min(127, cx)), max(-127, min(127, cy))
            self._send(sx, sy)
            cx -= sx
            cy -= sy
        QCursor.setPos(self._center)                 # back to the middle: the pointer never leaves

    SPEEDS = (0.5, 0.75, 1.0, 1.5, 2.0)

    def _speed_menu(self, at):
        cur = float(self.s.conf.get("pc_mouse_speed", 1.0))
        m = QMenu(self)
        m.addSection(F.tr("Скорость курсора на ТВ"))
        for v in self.SPEEDS:
            a = m.addAction(f"{v:g}×".replace(".", ","), lambda v=v: self._set_speed(v))
            a.setCheckable(True); a.setChecked(abs(v - cur) < 1e-6)
        m.exec(at)

    def _set_speed(self, v):
        self.s.conf["pc_mouse_speed"] = v
        F.save_conf(self.s.conf)
        self.update()

    def wheelEvent(self, e):
        if not self.captured:
            e.ignore()                               # the panel's own wheel: the TV's menus
            return
        self._wheel += e.angleDelta().y() / 120.0
        n = int(self._wheel)
        self._wheel -= n
        if n:
            self._send(wheel=n)
        e.accept()

    def paintEvent(self, e):
        T = F.T
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        r = QRectF(self.rect()).adjusted(1, 1, -1, -1)
        p.setPen(QPen(T.accent if self.captured else T.fg_a(0.12), 1.5))
        p.setBrush(T.acc_a(0.10) if self.captured else T.surface1)
        p.drawRoundedRect(r, 14, 14)
        if not self.s.adb_ok():
            lines = (F.tr("Нужна отладка (ADB)"), F.tr("«Подключение ТВ…» → шаг 3"))
        elif self.captured:
            lines = (F.tr("Мышь управляет ТВ"), F.tr("Alt или Esc — отпустить"))
        else:
            sp = float(self.s.conf.get("pc_mouse_speed", 1.0))
            lines = (F.tr("Щёлкните — мышь будет управлять ТВ"),
                     F.tr("Левая — щелчок, правая — назад, колёсико — прокрутка") + "\n"
                     + F.tr("Скорость %s · правый щелчок — изменить") % f"{sp:g}×".replace(".", ","))
        p.setPen(T.accent if self.captured else T.fg)
        p.setFont(F.font(11.5, QFont.Weight.DemiBold))
        p.drawText(r.adjusted(14, 0, -14, -r.height() / 2 + 4), Qt.AlignmentFlag.AlignHCenter | Qt.AlignmentFlag.AlignBottom
                   | Qt.TextFlag.TextWordWrap, lines[0])
        p.setPen(T.fg_a(0.6))
        p.setFont(F.font(10))
        p.drawText(r.adjusted(14, r.height() / 2 + 6, -14, 0), Qt.AlignmentFlag.AlignHCenter | Qt.AlignmentFlag.AlignTop
                   | Qt.TextFlag.TextWordWrap, lines[1])


class ModeStack(QWidget):
    """Tabs (Arrows · Touchpad · Numbers · Media) over pages of the same height, so the
    panel doesn't jump when switching. The choice is remembered."""

    def __init__(self, state, dpad: QWidget):
        super().__init__()
        self.s = state
        rx = controller(state)
        key = lambda n: (lambda: rx.key(K[n]))
        v = QVBoxLayout(self); v.setContentsMargins(0, 0, 0, 0); v.setSpacing(0)
        # a segmented control, so it doesn't read as one more row of app chips
        self.tabs_box = QWidget()
        ol = QHBoxLayout(self.tabs_box); ol.setContentsMargins(40, 4, 40, 0); ol.setSpacing(0)
        seg = QWidget()
        seg.setObjectName("modeseg")
        seg.setAttribute(Qt.WidgetAttribute.WA_StyledBackground)
        seg.setStyleSheet(f"QWidget#modeseg{{background:{F.Theme.css(F.T.surface2)};border-radius:8px}}")
        tl = QHBoxLayout(seg); tl.setContentsMargins(2, 2, 2, 2); tl.setSpacing(2)
        self.tabs = {}
        for mode, title in MODES:
            c = QPushButton()
            c.setText(title)
            c.setFixedHeight(20)
            c.setFocusPolicy(Qt.FocusPolicy.NoFocus)
            c.setCursor(Qt.CursorShape.PointingHandCursor)
            c.clicked.connect(lambda _=False, m=mode: self.set_mode(m))
            F.Wash(c, F.T.tonal, 5, when=lambda m=mode: m != self.mode)   # not over the selected one's pill
            self.tabs[mode] = c
            tl.addWidget(c, 1)
        self._pill = F.SlidePill(seg, F.T.primary_container, 5)
        ol.addWidget(seg)
        v.addWidget(self.tabs_box)
        self.stack = QStackedWidget()
        v.addWidget(self.stack)
        self.pages = {"dpad": dpad, "mouse": self._mouse_page(),
                      "num": self._num_page(key), "media": self._media_page(key)}
        for m, _ in MODES:
            self.stack.addWidget(self.pages[m])
        self.mode = None
        self.pinned = None                # the panel layout's one page ("pad"), no tabs
        self._fitted = None
        # conf "remote_pad"; until 0.8.5 it shared "remote_mode" with Remote access (off / gateway /
        # direct), so a tab click overwrote that setting: an old tab name there still counts here
        self.set_mode(self._chosen(), save=False)

    def _chosen(self):
        old = self.s.conf.get("remote_mode")
        return self.s.conf.get("remote_pad") or (old if old in self.pages else "dpad")

    def pin(self, mode):
        """Only this page, without the tabs (fling_layout "pad"); None: the tabs again."""
        mode = mode if mode in self.pages else None
        if mode == self.pinned:
            return
        self.pinned = mode
        self.set_mode(mode or self._chosen(), save=False)
        self._fit(mode)
        self.tabs_box.setVisible(mode is None)

    def _fit(self, only):
        """Pages of the same height, or the height of `only` alone."""
        if only == self._fitted:
            return
        self._fitted = only
        P = QSizePolicy.Policy
        for m, page in self.pages.items():
            page.setSizePolicy(*((P.Ignored, P.Ignored) if only and m != only else (P.Preferred, P.Preferred)))
        self.stack.layout().invalidate()     # hidden pages don't tell the stack themselves
        self.stack.updateGeometry()

    def set_mode(self, mode, save=True):
        if mode not in self.pages:
            mode = "dpad"
        if self.pinned and mode != self.pinned:
            if save:                         # `fling mouse` with one page pinned: kept for the tabs
                self.s.conf["remote_pad"] = mode
                F.save_conf(self.s.conf)
            return
        if mode == self.mode:
            return
        old = self.pages.get(self.mode)
        self.mode = mode
        self.stack.setCurrentWidget(self.pages[mode])
        if old is not None and getattr(old, "_fade_end", None):
            old._fade_end()                       # switched away mid-fade: nothing left half-shown
        page = self.pages[mode]
        if save and self.isVisible() and not any(a.graphicsEffect() is not None for a in F._ancestors(page)):
            F.fade_in(page, 140)                  # the pages are one height: the new one fades in in place
        self._pill.go(self.tabs[mode])
        T, css = F.T, F.Theme.css
        for m, c in self.tabs.items():
            on = m == mode
            c.setFont(F.font(10.5, QFont.Weight.DemiBold if on else QFont.Weight.Normal))
            c.setStyleSheet(
                f"QPushButton{{border:none;border-radius:5px;padding:0 6px;"
                f"background:{css(QColor(0, 0, 0, 0))};"
                f"color:{css(T.on_primary_container if on else T.fg_a(0.75))}}}")
        if save and self.s.conf.get("remote_pad") != mode:
            self.s.conf["remote_pad"] = mode
            if self.s.conf.get("remote_mode") in self.pages:   # the old shared key: a tab, not access
                self.s.conf.pop("remote_mode", None)
            F.save_conf(self.s.conf)
        if save:
            self.s.changed.emit()        # the panel re-reads which keys the keyboard hook takes

    def sync(self, bt_only=False):
        """Bluetooth-only remote: just the arrows (it knows only the basic keys)."""
        self.tabs_box.setVisible(not bt_only and not self.pinned)
        if self.pinned:
            self._fit("dpad" if bt_only else self.pinned)
        if bt_only and self.mode != "dpad":
            self.stack.setCurrentWidget(self.pages["dpad"])
        elif not bt_only:
            self.stack.setCurrentWidget(self.pages[self.mode])

    def _mouse_page(self):
        w = QWidget()
        row = QHBoxLayout(w); row.setContentsMargins(12, 8, 12, 4)
        self.mouse_pad = MousePad(self.s)
        row.addStretch(1); row.addWidget(self.mouse_pad); row.addStretch(1)
        return w

    def _num_page(self, key):
        w = QWidget()
        row = QHBoxLayout(w); row.setContentsMargins(12, 8, 12, 4); row.setSpacing(14)
        g = QGridLayout(); g.setSpacing(5)
        for i, d in enumerate("123456789"):
            g.addWidget(F.KeyButton(text=d, size=30, on=key(d)), i // 3, i % 3)
        back = F.KeyButton("back", size=30, on=key("back")); back.setToolTip("Назад")
        ok = F.KeyButton(text="OK", size=30, accented=True, on=key("ok")); ok.setToolTip("OK")
        g.addWidget(back, 3, 0); g.addWidget(F.KeyButton(text="0", size=30, on=key("0")), 3, 1); g.addWidget(ok, 3, 2)
        row.addStretch(1)
        row.addLayout(g)
        ch = QVBoxLayout(); ch.setSpacing(5)
        up = F.KeyButton("up", size=30, on=key("ch_up"), repeat=True); up.setToolTip("Канал +")
        dn = F.KeyButton("down", size=30, on=key("ch_down"), repeat=True); dn.setToolTip("Канал −")
        lab = F.label("CH", 10, F.T.fg_a(0.5), QFont.Weight.Bold)
        lab.setAlignment(Qt.AlignmentFlag.AlignCenter)
        ch.addStretch(1); ch.addWidget(up); ch.addWidget(lab); ch.addWidget(dn); ch.addStretch(1)
        row.addLayout(ch)
        fn = QVBoxLayout(); fn.setSpacing(5)
        for title, tip, name in (("Источник", "Источник сигнала (HDMI, антенна…)", "input"),
                                 ("Телегид", "Телепрограмма", "guide"),
                                 ("Инфо", "Сведения о передаче", "info"),
                                 ("Настройки", "Настройки ТВ", "settings")):
            fn.addWidget(_text_key(title, tip, key(name), w=96, h=30))
        row.addLayout(fn)
        row.addStretch(1)
        return w

    def _media_page(self, key):
        s = self.s
        w = QWidget()
        v = QVBoxLayout(w); v.setContentsMargins(12, 10, 12, 4); v.setSpacing(10)
        r1 = QHBoxLayout(); r1.setSpacing(10)
        play = lambda: s.toggle_play() if s.panel == "casting" else controller(s).key(K["play_pause"])
        r1.addStretch(1)
        for g, tip, fn, size, acc in (("prev", "Предыдущий трек", key("prev"), 30, False),
                                      ("rew", "Перемотка назад", key("rewind"), 34, False),
                                      ("pause", "Пауза / Играть", play, 44, True),
                                      ("fwd", "Перемотка вперёд", key("ffwd"), 34, False),
                                      ("next", "Следующий трек", key("next"), 30, False)):
            b = F.KeyButton(g, size=size, accented=acc, on=fn); b.setToolTip(tip)
            r1.addWidget(b, 0, Qt.AlignmentFlag.AlignVCenter)
        r1.addStretch(1)
        v.addLayout(r1)
        r2 = QHBoxLayout(); r2.setSpacing(6)
        stop = F.KeyButton("stop", size=28, on=key("stop")); stop.setToolTip("Стоп")
        r2.addStretch(1)
        r2.addWidget(stop)
        r2.addWidget(_text_key("Субтитры", "", key("captions"), h=28))
        r2.addWidget(_text_key("Звуковая дорожка", "", key("audio"), h=28))
        r2.addStretch(1)
        v.addLayout(r2)
        r3 = QHBoxLayout(); r3.setSpacing(8)
        r3.addStretch(1)
        for color, tip, name in (("#e5483f", "Красная кнопка", "red"), ("#34b55a", "Зелёная кнопка", "green"),
                                 ("#e8c22e", "Жёлтая кнопка", "yellow"), ("#3a7be0", "Синяя кнопка", "blue")):
            r3.addWidget(_color_key(color, tip, key(name)))
        r3.addStretch(1)
        v.addLayout(r3)
        hint = F.label("Цветные кнопки — для телеканалов и телетекста", 9.5, F.T.fg_a(0.4))
        hint.setAlignment(Qt.AlignmentFlag.AlignCenter)
        v.addWidget(hint)
        v.addStretch(1)
        return w


# ---------------------------------------------------------------- Numbers mode: the laptop's digit keys type digits

DIGIT_VK = {**{0x30 + i: str(i) for i in range(10)}, **{0x60 + i: str(i) for i in range(10)}}   # top row, numpad


def numbers_mode(panel) -> bool:
    m = getattr(panel, "modes", None)
    return bool(m and m.mode == "num" and not m.tabs_box.isHidden() and panel.state.remote_ready)


def digit_key(panel, key: int) -> bool:
    """Qt key → TV digit while the Numbers page is open (otherwise 8/4/6/2 stay arrows)."""
    k0 = Qt.Key.Key_0.value
    if numbers_mode(panel) and k0 <= int(key) <= k0 + 9:
        panel.state.tv_key(K[str(int(key) - k0)])
        return True
    return False


def hook_digit(panel, vk: int) -> bool:
    """The same for the Windows keyboard hook (virtual-key codes)."""
    if vk in DIGIT_VK and numbers_mode(panel):
        panel.state.tv_key(K[DIGIT_VK[vk]])
        return True
    return False


# ---------------------------------------------------------------- scene editor

def open_scene_editor(state, panel, index, template=None):
    if panel is not None and panel.isVisible():
        panel.hide()
    w = getattr(state, "_scene_editor", None)
    if w is not None:
        w.close()
    w = state._scene_editor = SceneEditor(state, index, template)
    w.show(); w.raise_(); w.activateWindow()


class SceneEditor(QWidget):
    def __init__(self, state, index=None, template=None):
        super().__init__(None, Qt.WindowType.Window)
        self.s, self.rx, self.index = state, controller(state), index
        self._given = template
        T = F.T
        scenes = self.rx.scenes()
        if index is not None and 0 <= index < len(scenes):
            sc = dict(scenes[index])
        else:
            self.index = None
            sc = dict(self._given) if self._given else self._template()
        self.steps = [dict(x) for x in sc.get("steps") or []]
        self.setWindowTitle(tr("Flingport — сцена"))
        self.setMinimumWidth(440)
        pal = self.palette(); pal.setColor(self.backgroundRole(), T.bg); self.setPalette(pal)
        self.setAutoFillBackground(True)
        v = QVBoxLayout(self); v.setContentsMargins(18, 16, 18, 16); v.setSpacing(10)
        v.addWidget(F.label("Сцена", 17, weight=QFont.Weight.Bold))
        hint = F.label("Сцена выполняет шаги по порядку: например, включает ТВ, открывает приложение и ставит громкость. "
                       "Запустить её можно из меню «⋯» на панели, из меню значка в трее или командой ",
                       11.5, T.fg_a(0.6), wrap=True)
        hint.setText(hint.text() + "fling scene \"…\".")
        v.addWidget(hint)
        v.addWidget(F.label("Название", 11, T.fg_a(0.6), QFont.Weight.DemiBold))
        self.name = F.field("Вечер кино")
        self.name.setFixedHeight(28)
        self.name.setText(sc.get("name") or "")
        v.addWidget(self.name)
        self.tv = QCheckBox()
        cur = (state.device or {}).get("name")
        self.tv.setText(tr("Сначала переключиться на ТВ: ") + (sc.get("tv") or cur or "—"))
        self.tv.setChecked(bool(sc.get("tv")))
        self.tv.setEnabled(bool(sc.get("tv") or cur))
        self.tv.setFont(F.font(11.5))
        self.tv.setStyleSheet(f"QCheckBox{{color:{F.Theme.css(T.fg)};spacing:8px}}"
                              f"QCheckBox::indicator{{width:13px;height:13px;border-radius:4px;"
                              f"border:1px solid {F.Theme.css(T.fg_a(0.35))};background:{F.Theme.css(T.fg_a(0.06))}}}"
                              f"QCheckBox::indicator:checked{{background:{F.Theme.css(T.accent)};"
                              f"border:1px solid {F.Theme.css(T.accent)}}}")
        self._tv_name = sc.get("tv") or cur
        self.tv.setVisible(len(state.devices) > 1 or bool(sc.get("tv")))
        v.addWidget(self.tv)
        self.list = QListWidget()
        self.list.setFont(F.font(12))
        self.list.setMinimumHeight(170)
        self.list.setStyleSheet(
            f"QListWidget{{background:{F.Theme.css(T.fg_a(0.05))};border:none;border-radius:8px;padding:4px;"
            f"color:{F.Theme.css(T.fg)}}}"
            f"QListWidget::item{{padding:5px 6px;border-radius:5px}}"
            f"QListWidget::item:selected{{background:{F.Theme.css(T.acc_a(0.25))};color:{F.Theme.css(T.fg)}}}")
        v.addWidget(self.list, 1)
        row = QHBoxLayout(); row.setSpacing(6)
        add = F.small_button("Добавить шаг", lambda: None)
        add.setText(tr("Добавить шаг"))
        add_menu = QMenu(add)
        add_menu.aboutToShow.connect(lambda: self._fill_add(add_menu))
        add.setMenu(add_menu)
        row.addWidget(add)
        row.addStretch(1)
        self.up = F.small_button("Выше", lambda: self._move(-1))
        self.down = F.small_button("Ниже", lambda: self._move(1))
        self.rm = F.small_button("Удалить шаг", self._remove)
        row.addWidget(self.up); row.addWidget(self.down); row.addWidget(self.rm)
        v.addLayout(row)
        self.msg = F.label("", 11, T.red, wrap=True)
        self.msg.hide()
        v.addWidget(self.msg)
        bottom = QHBoxLayout(); bottom.setSpacing(6)
        if self.index is not None:
            bottom.addWidget(F.small_button("Удалить сцену", self._delete))
        bottom.addStretch(1)
        bottom.addWidget(F.small_button("Запустить", self._run))
        bottom.addWidget(F.small_button("Отмена", self.close))
        save = F.small_button("Сохранить", self._save)
        save.setStyleSheet(F.primary_css(6, "padding:0 10px;"))
        bottom.addWidget(save)
        v.addLayout(bottom)
        self.list.currentRowChanged.connect(lambda _: self._buttons())
        self._refresh()
        self.resize(460, 520)

    def _template(self) -> dict:
        s = self.s
        apps = fav_apps(s)
        app = next((a for a in apps if a.get("pkg") == s.tv_app), apps[0] if apps else None)
        steps = [{"do": "wake"}]
        if app:
            steps.append({"do": "app", **{k: app[k] for k in ("name", "link", "pkg") if app.get(k)}})
        steps.append({"do": "volume", "pct": 20})
        return {"name": tr("Вечер кино"), "steps": steps}

    def _refresh(self, select=None):
        self.list.clear()
        for i, st in enumerate(self.steps, 1):
            self.list.addItem(f"{i}.  {self.rx.step_text(st)}")
        if select is not None and 0 <= select < len(self.steps):
            self.list.setCurrentRow(select)
        self._buttons()

    def _buttons(self):
        r = self.list.currentRow()
        self.up.setEnabled(r > 0)
        self.down.setEnabled(0 <= r < len(self.steps) - 1)
        self.rm.setEnabled(r >= 0)

    def _insert(self, st):
        r = self.list.currentRow()
        at = r + 1 if r >= 0 else len(self.steps)
        self.steps.insert(at, st)
        self._refresh(at)

    def _fill_add(self, m: QMenu):
        m.clear()
        m.addAction(tr("Включить ТВ"), lambda: self._insert({"do": "wake"}))
        am = m.addMenu(tr("Открыть приложение"))
        seen = set()
        for a in fav_apps(self.s) + catalog():
            k = a.get("pkg") or a.get("link")
            if k in seen:
                continue
            seen.add(k)
            am.addAction(a.get("name") or label_for(a.get("pkg") or ""),
                         lambda a=a: self._insert({"do": "app", **{x: a[x] for x in ("name", "link", "pkg") if a.get(x)}}))
        m.addAction(tr("Громкость ТВ…"), self._ask_volume)
        km = m.addMenu(tr("Кнопка пульта"))
        for k, title in SCENE_KEYS:
            km.addAction(tr(title), lambda k=k: self._ask_key(k))
        m.addSeparator()
        m.addAction(tr("Отправить вкладку браузера"), lambda: self._insert({"do": "cast_tab"}))
        m.addAction(tr("Отправить скопированную ссылку"), lambda: self._insert({"do": "cast_clip"}))
        m.addAction(tr("Отправить ссылку…"), self._ask_url)
        m.addAction(tr("Напечатать текст…"), self._ask_text)
        m.addAction(tr("Сделать снимок экрана ТВ"), lambda: self._insert({"do": "shot"}))
        m.addAction(tr("Открыть LIVE (экран ТВ)"), lambda: self._insert({"do": "live"}))
        m.addSeparator()
        m.addAction(tr("Подождать…"), self._ask_wait)
        tm = m.addMenu(tr("Таймер сна"))
        for mins in SLEEP_CHOICES:
            tm.addAction(tr(f"{mins} мин"), lambda n=mins: self._insert({"do": "sleep", "min": n}))
        m.addAction(tr("Выключить ТВ"), lambda: self._insert({"do": "off"}))

    def _ask_volume(self):
        n, ok = QInputDialog.getInt(self, tr("Flingport — сцена"), tr("Громкость ТВ, % от максимума:"), 20, 0, 100, 5)
        if ok:
            self._insert({"do": "volume", "pct": n})

    def _ask_key(self, k):
        if k not in ("up", "down", "left", "right", "vol_up", "vol_down", "next", "prev"):
            return self._insert({"do": "key", "key": k})
        n, ok = QInputDialog.getInt(self, tr("Flingport — сцена"), tr("Сколько раз нажать:"), 1, 1, 20, 1)
        if ok:
            self._insert({"do": "key", "key": k, **({"n": n} if n > 1 else {})})

    def _ask_url(self):
        url, ok = QInputDialog.getText(self, tr("Flingport — сцена"), tr("Ссылка (http:// или https://):"))
        url = (url or "").strip()
        if not ok or not url:
            return
        if not url.startswith(("http://", "https://")):
            self.msg.setText("Ссылка должна начинаться с http:// или https://."); self.msg.show()
            return
        if len(url) > SCENE_LINK_MAX:                # a cut link doesn't open
            self.msg.setText("Ссылка слишком длинная."); self.msg.show()
            return
        self.msg.hide()
        self._insert({"do": "cast", "url": url})

    def _ask_text(self):
        text, ok = QInputDialog.getText(self, tr("Flingport — сцена"), tr("Текст для ТВ:"))
        if ok and text:
            self._insert({"do": "text", "text": text[:500]})

    def _ask_wait(self):
        n, ok = QInputDialog.getInt(self, tr("Flingport — сцена"), tr("Подождать, секунд:"), 3, 1, 600, 1)
        if ok:
            self._insert({"do": "wait", "s": n})

    def _move(self, d):
        r = self.list.currentRow()
        j = r + d
        if 0 <= r < len(self.steps) and 0 <= j < len(self.steps):
            self.steps[r], self.steps[j] = self.steps[j], self.steps[r]
            self._refresh(j)

    def _remove(self):
        r = self.list.currentRow()
        if 0 <= r < len(self.steps):
            del self.steps[r]
            self._refresh(min(r, len(self.steps) - 1))

    def _scene(self) -> dict | None:
        name = self.name.text().strip()
        err = None if name else "Дайте сцене название."
        if not err and not self.steps:
            err = "Добавьте хотя бы один шаг."
        if err:
            self.msg.setText(err); self.msg.show()
            return None
        self.msg.hide()
        sc = {"name": name[:60], "steps": self.steps}
        if self.tv.isChecked() and self._tv_name:
            sc["tv"] = self._tv_name
        return sc

    def _save(self):
        sc = self._scene()
        if sc is None:
            return
        scenes = self.rx.scenes()
        others = [x for i, x in enumerate(scenes) if i != self.index]
        if any(x["name"].casefold() == sc["name"].casefold() for x in others):
            sc["name"] += " 2"
        if self.index is None:
            scenes.append(sc)
        else:
            scenes[self.index] = sc
        self.rx.save_scenes(scenes)
        self.close()

    def _run(self):
        sc = self._scene()
        if sc is not None:
            self.rx.run_scene(sc)

    def _delete(self):
        from PyQt6.QtWidgets import QMessageBox
        name = self.name.text().strip() or "?"
        if QMessageBox.question(self, tr("Flingport — сцена"), tr("Удалить сцену «") + name + tr("»?")) \
                != QMessageBox.StandardButton.Yes:
            return
        scenes = self.rx.scenes()
        if self.index is not None and 0 <= self.index < len(scenes):
            del scenes[self.index]
            self.rx.save_scenes(scenes)
        self.close()
