# SPDX-License-Identifier: MIT
# Copyright (c) 2026 orfixe and the Fling port contributors
# Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
"""Built-in "How to use" guide. Shown by `fling help`, the panel's "?" and the tray menu.

Written by task (connect, cast, remote, LIVE, the agent, away from home), each with a line on how it
works underneath. Button names are the ones on screen: if a label changes in fling_app.py, change it
here too. Linux is the base text; WINDOWS replaces sections by title.
"""

# Each language: list of [section title, body]. Body lines start with "• ".
HELP = {
 "ru": [
  [
   "С чего начать",
   "• Flingport работает в трее у часов. Наберите `fling` в терминале или откройте его из меню приложений.\n"
   "• Клик по значку — панель. Правый клик — меню: сверху три быстрые кнопки (питание ТВ, пауза, "
   "без звука), ниже отправка видео, файлы и настройки.\n"
   "• В первый раз откройте «Подключение ТВ…»: три шага.\n"
   "• «?» в панели — эта справка."
  ],
  [
   "Подключить телевизор",
   "• «Подключение ТВ…» — три шага. У каждого видно состояние: «Готово», «Идёт…», «Ждёт вас» "
   "(написано, что нажать на ТВ) или «Не вышло» (кнопка повторит).\n"
   "• 1. Телевизор в сети. Flingport сам ищет Android TV, Google TV, Chromecast, Samsung, LG, Roku и другие. "
   "Не нашёлся — «Выбрать» внизу панели → «Добавить ТВ по IP…» (адрес — в настройках сети ТВ).\n"
   "• 2. Пульт по сети. ТВ покажет код из 6 знаков — наберите его. Samsung и LG вместо кода спрашивают "
   "разрешение на своём экране.\n"
   "• 3. Отладка (ADB) — для Android TV. Даёт настоящее «что играет», LIVE, снимки экрана, установку "
   "приложений и Fling Agent. На ТВ: Настройки → Система → Об устройстве → 7 раз нажмите «Сборка», "
   "затем в «Для разработчиков» включите «Отладка по USB». Когда ТВ спросит — «Разрешить», лучше с "
   "галочкой «Всегда»."
  ],
  [
   "Отправить видео на ТВ",
   "• «Отправить эту вкладку» — то, что открыто в браузере. Из любой программы — Meta+Shift+C.\n"
   "• «Отправить скопированную ссылку» — YouTube, прямые файлы (mp4, mkv, mp3, m3u8) и большинство "
   "видеосайтов.\n"
   "• Файлы и папки с компьютера: перетащите их на панель или «Файлы с компьютера на ТВ» в меню значка. "
   "Видео, музыка и фото играют по очереди, APK устанавливается.\n"
   "• Netflix, Кинопоиск и похожие так не отправить — их видео защищено. Откройте приложение плиткой и "
   "управляйте пультом."
  ],
  [
   "Пульт",
   "• Стрелки, OK, «Назад», «Домой», громкость. Пока панель открыта, работают и клавиши клавиатуры.\n"
   "• Режимы: «Стрелки», «Мышь», «Цифры», «Медиа». Колёсико мыши над панелью тоже листает меню ТВ.\n"
   "• «Мышь»: щелчок по полю отдаёт мышь компьютера телевизору — на ТВ появляется курсор, левая кнопка "
   "щёлкает, правая — «Назад», колёсико прокручивает. Alt или Esc — вернуть мышь. Нужна отладка (шаг 3).\n"
   "• Плитки открывают приложения ТВ, со значками самого ТВ.\n"
   "• Клавиатура в панели печатает на ТВ на любом языке, микрофон — голосовой поиск.\n"
   "• «Включить ТВ» работает и когда ТВ спит: Flingport будит его по сети."
  ],
  [
   "LIVE — экран ТВ на компьютере",
   "• Вкладка «● LIVE» вверху панели. Видео идёт с ТВ (через scrcpy, Flingport скачает его сам), мышь и "
   "клавиатура управляют ТВ. Нужна отладка (шаг 3).\n"
   "• Качество — кнопка справа вверху: размер кадра, кадры/с и поток. «Авто» (1280 px · 60 к/с) само "
   "снижается до 960 px · 30 к/с, если сеть не успевает. Самый быстрый отклик — 960 px · 60 к/с.\n"
   "• Мышь: «Мышь» — щелчок ровно туда, куда наведено. «Курсор ТВ» — курсор виден и на самом ТВ; с "
   "Fling Agent он стоит точно под мышью. «Только смотреть» — без управления.\n"
   "• В строке сверху: отклик — на сколько мс видео в окне отстаёт от ТВ (замеряет Fling Agent), "
   "пинг — только сеть.\n"
   "• «Диагностика LIVE…» в меню качества: отклик, пинг, кадры/с, кодек и совет, что улучшить.\n"
   "• Видео YouTube и Netflix в LIVE может быть чёрным — защита от записи; меню видно."
  ],
  [
   "Fling Agent на телевизоре",
   "• Приложение Flingport на ТВ (app.fling.tv). Ставится само, когда разрешён «Помощник на ТВ». "
   "Если Play Protect на ТВ попросит подтвердить — нажмите «Установить».\n"
   "• Держит ТВ на связи во сне и возвращает нужные настройки, если прошивка их сбросит.\n"
   "• Следит за местом, памятью, нагревом, Wi‑Fi и отладкой. Проблема — уведомление на ТВ; то же видно "
   "в Flingport: «Настройки → Пульт».\n"
   "• Рисует точный курсор в LIVE и замеряет отклик."
  ],
  [
   "Приставка в телевизоре",
   "• Если Android-приставка (Mi TV Stick и т. п.) вставлена в телевизор, громкость есть у обоих: "
   "у телевизора (0–100, по сети) и у приставки.\n"
   "• Flingport настраивает HDMI‑CEC на приставке: она просыпается — включается ТВ, засыпает — ТВ гаснет.\n"
   "• Samsung громкость по HDMI не принимает — Flingport ставит её по сети; большой шаг занимает пару секунд."
  ],
  [
   "Вне дома",
   "• «Настройки → Удалённый доступ», режимы:\n"
   "  - «Через этот компьютер» — Tailscale только на компьютере и телефоне. Компьютер дома открывает "
   "путь к ТВ, но только для устройств вашей сети Tailscale. Компьютер должен быть включён — пока шлюз "
   "работает, Flingport не даёт ему уснуть.\n"
   "  - «Напрямую к ТВ» — Tailscale на самом телевизоре, компьютер не нужен.\n"
   "• Под режимом — шаги. Они отмечаются сами и подсказывают, чего не хватает."
  ],
  [
   "Bluetooth-пульт",
   "• «Подключить как Bluetooth-пульт…» — когда пульт по сети не связать. На ТВ: Настройки → Пульты и "
   "аксессуары → Добавить аксессуар → «Flingport Remote».\n"
   "• Окно сопряжения открыто 3 минуты. По Bluetooth печатаются только латиница и цифры."
  ],
  [
   "Настройки и команды",
   "• Шестерёнка в панели: оформление, язык, пульт, трансляция, удалённый доступ, «О программе».\n"
   "• «Инструменты…» в меню значка: adb и scrcpy, а во вкладке «Каталог» — VLC, Kodi, Tailscale и "
   "другие приложения для ТВ из официальных источников.\n"
   "• Команды:\n"
   "  - `fling` — панель, `fling setup` — подключение ТВ\n"
   "  - `fling cast-tab` / `fling clip` — отправить вкладку / ссылку из буфера\n"
   "  - `fling send файл…`, `fling play файл|папка|ссылка…`, `fling next` / `fling prev`\n"
   "  - `fling screen` — LIVE, `fling screenshot` — снимок экрана ТВ\n"
   "  - `fling tv-on` / `fling tv-off` — включить / выключить ТВ\n"
   "  - `fling gateway on|off|status` — шлюз к ТВ\n"
   "  - `fling live-diagnose` — диагностика LIVE\n"
   "  - `fling adb` — ADB-консоль, `fling log` — журнал, `fling quit` — выход"
  ],
  [
   "Если что-то не так",
   "• ТВ не находится — компьютер и ТВ в одной сети? Иначе «Добавить ТВ по IP…».\n"
   "• Пульт не слушается — «Связать с ТВ» ещё раз; код на экране ТВ.\n"
   "• Нет LIVE, снимков, «что играет» — не включена отладка (шаг 3) или ТВ её не разрешил.\n"
   "• Чёрный снимок или чёрное видео в LIVE — защита от записи, не поломка.\n"
   "• «Отчёт для разработчика…» в меню значка собирает всё нужное в один файл.\n"
   "• Журнал: `~/.cache/fling/app.log`."
  ]
 ],
 "en": [
  [
   "Getting started",
   "• Flingport runs in the tray by the clock. Type `fling` in a terminal or open it from the app menu.\n"
   "• Click the icon for the panel. Right-click for the menu: three quick keys on top (TV power, pause, "
   "mute), then casting, files and settings.\n"
   "• The first time, open “Connect TV…”: three steps.\n"
   "• “?” in the panel opens this guide."
  ],
  [
   "Connect your TV",
   "• “Connect TV…” has three steps, each showing where it stands: “Done”, “Working…”, “Needs you” "
   "(it says what to press on the TV) or “Failed” (its button tries again).\n"
   "• 1. The TV on the network. Flingport finds Android TV, Google TV, Chromecast, Samsung, LG, Roku and "
   "others. Not found? “Select” at the bottom of the panel → “Add TV by IP…” (the address is in the "
   "TV's network settings).\n"
   "• 2. The network remote. The TV shows a 6-character code — type it. Samsung and LG ask for "
   "permission on their own screen instead.\n"
   "• 3. Debugging (ADB), for Android TV. It brings the real “now playing”, LIVE, screenshots, app "
   "installs and Fling Agent. On the TV: Settings → System → About → press “Build” 7 times, then turn "
   "on “USB debugging” in Developer options. When the TV asks, “Allow”, ideally with “Always”."
  ],
  [
   "Cast video to TV",
   "• “Cast this tab” sends what's open in the browser. From any app: Meta+Shift+C.\n"
   "• “Cast copied link” — YouTube, direct files (mp4, mkv, mp3, m3u8) and most video sites.\n"
   "• Files and folders from the computer: drag them onto the panel, or “Files from this computer to "
   "the TV” in the icon menu. Videos, music and photos play one after another, an APK installs.\n"
   "• Netflix and the like can't go this way — their video is protected. Open the app with its tile "
   "and use the remote."
  ],
  [
   "Remote",
   "• Arrows, OK, “Back”, “Home”, volume. While the panel is open, the keyboard's keys work too.\n"
   "• Modes: “Arrows”, “Mouse”, “Numbers”, “Media”. The mouse wheel over the panel moves through the TV's menus too.\n"
   "• “Mouse”: a click on the pad hands the computer's mouse to the TV — a pointer shows there, the left "
   "button clicks, the right one is “Back”, the wheel scrolls. Alt or Esc gives the mouse back. Needs debugging (step 3).\n"
   "• Tiles open the TV's apps, with the TV's own icons.\n"
   "• The keyboard in the panel types on the TV in any language; the mic is voice search.\n"
   "• “Turn on TV” works while the TV sleeps too: Flingport wakes it over the network."
  ],
  [
   "LIVE — the TV's screen on the computer",
   "• The “● LIVE” tab at the top of the panel. The video comes from the TV (via scrcpy; Flingport downloads "
   "it), the mouse and keyboard control the TV. Needs debugging (step 3).\n"
   "• Quality is the button at the top right: frame size, fps and bit rate. “Auto” (1280 px · 60 fps) "
   "steps down to 960 px · 30 fps when the network can't keep up. The quickest response is 960 px · 60 fps.\n"
   "• Mouse: “Mouse” clicks exactly where it points. “TV cursor” shows the cursor on the TV itself; with "
   "Fling Agent it sits right under the mouse. “Just watch” — no control.\n"
   "• In the line at the top: response — how many ms the video in the window is behind the TV (Flingport "
   "Agent measures it), ping — the network alone.\n"
   "• “LIVE diagnostics…” in the quality menu: response, ping, fps, codec and a tip.\n"
   "• YouTube and Netflix video may be black in LIVE — copy protection; menus show."
  ],
  [
   "Fling Agent on the TV",
   "• The Flingport app on the TV (app.fling.tv). It installs itself once “Helper on the TV” is "
   "allowed. Play Protect on the TV may ask to confirm — press “Install”.\n"
   "• Keeps the TV reachable while it sleeps and puts the needed settings back if the firmware resets them.\n"
   "• Watches storage, memory, heat, Wi‑Fi and debugging. A problem means a notification on the TV; "
   "Flingport shows the same in “Settings → Remote”.\n"
   "• Draws the exact cursor in LIVE and measures the response time."
  ],
  [
   "A box in a TV",
   "• When an Android box (Mi TV Stick and the like) is plugged into a TV, both have a volume: the "
   "TV's (0–100, over the network) and the box's.\n"
   "• Flingport sets the box's HDMI‑CEC: the box wakes — the TV turns on; the box sleeps — the TV goes off.\n"
   "• A Samsung ignores volume over HDMI, so Flingport sets it over the network; a big step takes a couple of seconds."
  ],
  [
   "Away from home",
   "• “Settings → Remote access”, the modes:\n"
   "  - “Through this computer”: Tailscale only on the computer and the phone. The computer at home "
   "opens the way to the TV, only for devices in your tailnet. It has to stay on — while the gateway "
   "serves, Flingport keeps it from sleeping.\n"
   "  - “Directly to the TV”: Tailscale on the TV itself, no computer needed.\n"
   "• Under the mode: steps. They tick themselves and show what is missing."
  ],
  [
   "Bluetooth remote",
   "• “Connect as a Bluetooth remote…” — when the network remote can't be paired. On the TV: Settings → "
   "Remotes & accessories → Add accessory → “Flingport Remote”.\n"
   "• Pairing stays open 3 minutes. Over Bluetooth only Latin letters and digits type."
  ],
  [
   "Settings and commands",
   "• The gear in the panel: appearance, language, remote, casting, remote access, “About”.\n"
   "• “Tools…” in the icon menu: adb and scrcpy, and on the “Catalog” tab VLC, Kodi, Tailscale and other "
   "TV apps from official sources.\n"
   "• Commands:\n"
   "  - `fling` — the panel, `fling setup` — Connect TV\n"
   "  - `fling cast-tab` / `fling clip` — cast the tab / the copied link\n"
   "  - `fling send file…`, `fling play file|folder|link…`, `fling next` / `fling prev`\n"
   "  - `fling screen` — LIVE, `fling screenshot` — a TV screenshot\n"
   "  - `fling tv-on` / `fling tv-off` — turn the TV on / off\n"
   "  - `fling gateway on|off|status` — the TV gateway\n"
   "  - `fling live-diagnose` — LIVE diagnostics\n"
   "  - `fling adb` — ADB console, `fling log` — the log, `fling quit` — quit"
  ],
  [
   "If something's wrong",
   "• TV not found — are the computer and the TV on the same network? Otherwise “Add TV by IP…”.\n"
   "• The remote doesn't respond — “Pair with TV” again; the code is on the TV's screen.\n"
   "• No LIVE, screenshots or “now playing” — debugging is off (step 3) or the TV didn't allow it.\n"
   "• A black screenshot or black video in LIVE — copy protection, not a fault.\n"
   "• “Report for the developer…” in the icon menu puts everything needed in one file.\n"
   "• Log: `~/.cache/fling/app.log`."
  ]
 ],
}


# Windows replaces a section by its title. None drops the section (no Bluetooth remote on Windows).
WINDOWS = {
 "ru": {
  "С чего начать":
   "• Flingport работает в трее у часов. Откройте его из меню Пуск или наберите `fling` в PowerShell.\n"
   "• Значка не видно — нажмите стрелку ^ у часов и перетащите его на панель задач.\n"
   "• Клик по значку — панель. Правый клик — меню: сверху три быстрые кнопки (питание ТВ, пауза, "
   "без звука), ниже отправка видео, файлы и настройки.\n"
   "• В первый раз откройте «Подключение ТВ…»: три шага.\n"
   "• «?» в панели — эта справка.",
  "Отправить видео на ТВ":
   "• Поставьте расширение Flingport в браузер (Chrome, Edge, Firefox). Оно сообщает Flingport, какая вкладка "
   "открыта, и продолжает видео на ТВ с того же места.\n"
   "• «Отправить эту вкладку» в панели или кнопка Flingport в браузере. Из любой программы — Win+Shift+C "
   "(если занято — Ctrl+Alt+Shift+C; в панели написано, какое работает). Сменить: Настройки → Трансляция.\n"
   "• «Отправить скопированную ссылку» — YouTube, прямые файлы (mp4, mkv, mp3, m3u8) и большинство "
   "видеосайтов.\n"
   "• Файлы и папки: перетащите на панель или в Проводнике правый клик → «Отправить» → «Flingport — на ТВ». "
   "Видео, музыка и фото играют по очереди, APK устанавливается.\n"
   "• Netflix, Кинопоиск и похожие так не отправить — их видео защищено. Откройте приложение плиткой и "
   "управляйте пультом.",
  "Bluetooth-пульт": None,
  "Если что-то не так":
   "• ТВ не находится — компьютер и ТВ в одной сети? При первом запуске Windows спросит про брандмауэр — "
   "разрешите Flingport в частной сети. Иначе «Добавить ТВ по IP…».\n"
   "• Пульт не слушается — «Связать с ТВ» ещё раз; код на экране ТВ.\n"
   "• Нет LIVE, снимков, «что играет» — не включена отладка (шаг 3) или ТВ её не разрешил.\n"
   "• «Отправить эту вкладку» серая — нет расширения или в его окошке не горит зелёная точка.\n"
   "• Микрофон молчит — Параметры → Конфиденциальность и защита → Микрофон → разрешите классическим "
   "приложениям.\n"
   "• Чёрный снимок или чёрное видео в LIVE — защита от записи, не поломка.\n"
   "• «Отчёт для разработчика…» в меню значка собирает всё нужное в один файл.\n"
   "• Журнал: `%LOCALAPPDATA%\\Fling\\logs\\app.log`.",
 },
 "en": {
  "Getting started":
   "• Flingport runs in the tray by the clock. Open it from the Start menu or type `fling` in PowerShell.\n"
   "• Can't see the icon? Click the ^ arrow by the clock and drag it onto the taskbar.\n"
   "• Click the icon for the panel. Right-click for the menu: three quick keys on top (TV power, pause, "
   "mute), then casting, files and settings.\n"
   "• The first time, open “Connect TV…”: three steps.\n"
   "• “?” in the panel opens this guide.",
  "Cast video to TV":
   "• Add the Flingport extension to the browser (Chrome, Edge, Firefox). It tells Flingport which tab is open "
   "and continues the video on the TV from the same spot.\n"
   "• “Cast this tab” in the panel or the Flingport button in the browser. From any app: Win+Shift+C "
   "(if taken, Ctrl+Alt+Shift+C; the panel says which one works). To change it: Settings → Casting.\n"
   "• “Cast copied link” — YouTube, direct files (mp4, mkv, mp3, m3u8) and most video sites.\n"
   "• Files and folders: drag them onto the panel, or in Explorer right-click → “Send to” → “Flingport - to "
   "the TV”. Videos, music and photos play one after another, an APK installs.\n"
   "• Netflix and the like can't go this way — their video is protected. Open the app with its tile and "
   "use the remote.",
  "Bluetooth remote": None,
  "If something's wrong":
   "• TV not found — are the computer and the TV on the same network? On first start Windows asks about "
   "the firewall — allow Flingport on private networks. Otherwise “Add TV by IP…”.\n"
   "• The remote doesn't respond — “Pair with TV” again; the code is on the TV's screen.\n"
   "• No LIVE, screenshots or “now playing” — debugging is off (step 3) or the TV didn't allow it.\n"
   "• “Cast this tab” greyed out — no extension, or its popup doesn't show a green dot.\n"
   "• Mic silent — Settings → Privacy & security → Microphone → allow desktop apps.\n"
   "• A black screenshot or black video in LIVE — copy protection, not a fault.\n"
   "• “Report for the developer…” in the icon menu puts everything needed in one file.\n"
   "• Log: `%LOCALAPPDATA%\\Fling\\logs\\app.log`.",
 },
}


def sections(lang: str, windows: bool = False):
    """The guide for one language, with the Windows variants applied."""
    out = []
    over = WINDOWS.get(lang, {}) if windows else {}
    for title, body in HELP[lang]:
        if title in over:
            if over[title] is None:
                continue
            body = over[title]
        out.append((title, body))
    return out
