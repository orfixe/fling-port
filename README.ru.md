<p align="center">
  <a href="https://boosty.to/orfixe"><img src="https://img.shields.io/badge/%D0%9F%D0%BE%D0%B4%D0%B4%D0%B5%D1%80%D0%B6%D0%B0%D1%82%D1%8C%20%D0%BD%D0%B0-Boosty-F15F2C?style=for-the-badge&logo=boosty&logoColor=white" alt="Поддержать на Boosty"></a>
  <br><sub>Fling бесплатный. Если он вам пригодился — поддержите разработку на <a href="https://boosty.to/orfixe">Boosty</a>.</sub>
</p>

<p align="right">
  <a href="README.md">English</a> &nbsp;·&nbsp; <b>Русский</b>
</p>

<p align="center">
  <img src="docs/screenshots/logo.png" width="96" alt="Логотип Fling">
</p>

<h1 align="center">Fling</h1>

<p align="center">
  <b>Ваш телевизор — из трея Windows, панели KDE, строки меню Mac, браузера и телефона.</b><br>
  Отправляйте вкладку или ссылку на Chromecast / Google TV — и управляйте самим телевизором.
</p>

<p align="center">
  <a href="https://github.com/orfixe/fling-port/releases/latest"><img src="https://img.shields.io/github/v/release/orfixe/fling-port?sort=semver&label=%D1%80%D0%B5%D0%BB%D0%B8%D0%B7" alt="Последний релиз"></a>
  <a href="#скачать"><img src="https://img.shields.io/badge/Windows-10%20%7C%2011-0078D6?logo=windows&logoColor=white" alt="Windows 10 | 11"></a>
  <a href="#скачать"><img src="https://img.shields.io/badge/Linux-KDE%20Plasma-1D99F3?logo=kde&logoColor=white" alt="Linux KDE Plasma"></a>
  <a href="#скачать"><img src="https://img.shields.io/badge/macOS-14%2B-000000?logo=apple&logoColor=white" alt="macOS 14+"></a>
  <a href="#скачать"><img src="https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white" alt="Android 8+"></a>
  <a href="#расширение-для-браузера"><img src="https://img.shields.io/badge/%D1%80%D0%B0%D1%81%D1%88%D0%B8%D1%80%D0%B5%D0%BD%D0%B8%D0%B5-Chrome%20%7C%20Edge%20%7C%20Firefox%20%7C%20Safari-4285F4?logo=googlechrome&logoColor=white" alt="Расширение для браузера"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/orfixe/fling-port?color=lightgrey" alt="Лицензия: MIT"></a>
  <img src="https://komarev.com/ghpvc/?username=orfixe-fling-port&label=%D0%BF%D1%80%D0%BE%D1%81%D0%BC%D0%BE%D1%82%D1%80%D1%8B&color=8a63d2&style=flat" alt="Просмотры">
</p>

<p align="center">
  <img src="docs/screenshots/hero.png" width="100%" alt="Fling в Windows, в браузере, в KDE Plasma и на Android">
  <br><sub>Панель в Windows · расширение для браузера · KDE Plasma · Android</sub>
</p>

> [!WARNING]
> **В разработке.** От версии к версии многое меняется, а некоторые части ещё сырые
> (LIVE, ADB-консоль, сценарии, очереди, окно «Инструменты»). Пишите о том, что не работает, в
> [Issues](https://github.com/orfixe/fling-port/issues).

> [!NOTE]
> **Авторство.** Это **неофициальный** порт **[Fling](https://github.com/tatianathevisionary/fling)** —
> приложения для macOS, созданного **[Damion Rashford](https://github.com/damionrashford)** (автор кода)
> и опубликованного **[Tatiana](https://github.com/tatianathevisionary)**. Идея, дизайн, тексты,
> каталог приложений и работа с протоколами принадлежат им. Этот репозиторий не их проект и не
> связан с ними; он только переносит их приложение на Windows, Linux, Android и в браузер.
> Код для Windows, Linux, Android и браузера написан заново (Python/Qt, Java, JavaScript),
> Swift-код не копировался. Сборка для macOS — это оригинальное приложение на Swift с небольшими
> изменениями, по лицензии оригинала (Boost Software License 1.0). Подробнее — [CREDITS.md](CREDITS.md).

## Что умеет

- **Отправляет** на ТВ вкладку браузера, ссылку, файлы и плейлисты с компьютера — и продолжает
  с того места, где идёт видео на странице.
- **Работает пультом:** питание, приложения, стрелки, громкость, ввод текста, голосовой поиск —
  из трея, браузера, с клавиатуры или с телефона.
- **Знает, что на самом деле играет** на ТВ (название, обложка, время) — через ADB и связь с YouTube на ТВ.
- **LIVE** показывает экран ТВ на компьютере и телефоне, с мышью и клавиатурой (scrcpy).
- **Работает вне дома** через Tailscale, а также с телевизорами **Samsung** и экранами Miracast (Smart View).

## Скачать

Все файлы — на странице **[последнего релиза](https://github.com/orfixe/fling-port/releases/latest)**.
К каждому релизу приложен подписанный `SHA256SUMS.txt` — [как проверить подлинность файла](SECURITY.md#is-my-copy-the-real-fling) (на английском).

| Платформа | Файл | Как |
|---|---|---|
| <img src="docs/screenshots/os/windows.svg" width="14" alt=""> **Windows 10 / 11** | `Fling-Setup-<версия>.exe` | Запустите — ставится для вашего пользователя, без прав администратора. [Гайд](docs/install-windows.ru.md) |
| <img src="docs/screenshots/os/linux.svg" width="14" alt=""> **Linux** (KDE Plasma) | `Fling-Setup-<версия>-linux.run` | Разрешите запуск и откройте, или `bash Fling-Setup-*-linux.run`. [Подробнее](#linux) |
| <img src="docs/screenshots/os/apple.svg" width="14" alt=""> **macOS 14+** | `Fling.app.zip` | Установка из Терминала — [macos/README.md](macos/README.md#install-on-a-mac-recommended) (на английском) |
| <img src="docs/screenshots/os/android.svg" width="14" alt=""> **Android 8+** | [`Fling.apk`](https://github.com/orfixe/fling-port/releases/latest/download/Fling.apk) | Откройте на телефоне и разрешите установку из этого источника |
| 🧩 **Расширение для браузера** | `fling-chrome-<версия>.zip`, `fling-firefox-<версия>.zip` | Сначала поставьте приложение, затем [расширение](#расширение-для-браузера) |

Компьютер / телефон и телевизор должны быть в одной сети (или в одной сети Tailscale — см.
[Tailscale](docs/tailscale.ru.md)).

## Быстрый старт

1. **Установите** Fling для своей системы (выше). В Windows разрешите доступ к **частным сетям**,
   когда спросит брандмауэр, — иначе Fling не найдёт телевизор.
2. **Откройте панель** (значок в трее, `fling` или приложение на телефоне): через несколько секунд
   внизу появится телевизор с зелёной точкой.
3. **Один раз свяжите пульт:** «Связать с ТВ» → введите 6-символьный код с экрана ТВ.
4. *(По желанию)* **«Подключение ТВ…» → «Найти и подключить всё»** добавит ADB (настоящее «что
   играет», LIVE, снимки экрана) и код YouTube на ТВ. См. [Подключение ТВ](#подключение-тв).
5. **Отправляйте:** откройте видео в браузере и нажмите **Win+Shift+C** (Windows), **Meta+Shift+C**
   (KDE) или **Alt+Shift+C** в браузере с расширением.

## Скриншоты

<table>
  <tr>
    <td align="center" width="33%"><img src="docs/screenshots/panel-ru.png" alt="Панель с пультом"><br><sub>Панель: трансляция, режимы пульта, избранные приложения</sub></td>
    <td align="center" width="33%"><img src="docs/screenshots/tv-chooser-ru.png" alt="Выбор ТВ, в том числе через Tailscale"><br><sub>Выбор ТВ: поиск, карточки, ТВ через Tailscale</sub></td>
    <td align="center" width="33%"><img src="docs/screenshots/catalog-ru.png" alt="Инструменты: каталог официальных приложений"><br><sub>Каталог: официальные приложения для ТВ с проверкой перед установкой</sub></td>
  </tr>
  <tr>
    <td align="center" colspan="2"><img src="docs/screenshots/settings-ru.png" width="560" alt="Настройки: темы с предпросмотром"><br><sub>Настройки: 11 тем с живым предпросмотром</sub></td>
    <td align="center"><img src="docs/screenshots/extension-popup-en.png" alt="Окошко расширения для браузера"><br><sub>Расширение для браузера</sub></td>
  </tr>
  <tr>
    <td align="center" colspan="2"><img src="docs/screenshots/settings-remote-ru.png" width="560" alt="Настройки: Пульт"><br><sub>Настройки → Пульт: телевизор за приставкой, ключи и разрешения</sub></td>
    <td align="center"><img src="docs/screenshots/android-en.png" alt="Fling для Android"><br><sub>Android</sub></td>
  </tr>
</table>

## Возможности

### Пульт
- Питание, запуск приложений, стрелки, громкость, ввод текста на ТВ, голосовой поиск через микрофон.
- **Режимы пульта** под сеткой приложений: «Стрелки», «Тачпад», «Цифры», «Медиа»; колёсико или свайп где угодно = стрелки.
- **Избранные приложения для каждого ТВ** (закрепить, переставить, переименовать, добавить по пакету), **сценарии** и **таймер сна**.
- Ноутбук как **Bluetooth-пульт**, если сетевой пульт не связан (Linux).
- **«Настройки» → «Пульт» → «Ключи и разрешения…»**: забыть связь пульта с одним ТВ или со всеми,
  забыть разрешения Samsung или создать новый ключ ADB — без сброса приложения.

### Трансляция
- Текущая вкладка браузера (общесистемное сочетание или расширение), ссылки из буфера обмена,
  из «Поделиться» и меню правой кнопки; метки времени в ссылках YouTube, Twitch и Vimeo учитываются.
- **Продолжение на ТВ** с того же места, где идёт видео на странице; большинство сайтов, которые понимает [yt-dlp](https://github.com/yt-dlp/yt-dlp).
- Очереди, плейлисты (m3u / pls), слайд-шоу из фото, субтитры рядом с видео; фото, видео и музыка с телефона.
- Настоящее «что играет» через ADB, уведомление о смене видео, YouTube «Связать с ТВ по коду».

### LIVE — экран телевизора
- Собственный экран ТВ с мышью и клавиатурой (scrcpy): в Windows прямо в панели, в Linux и macOS —
  в окне scrcpy, на Android — с аппаратным декодированием, дома или через Tailscale.
- Снимки экрана ТВ и установка APK через ADB; окно **«Инструменты»** находит и обновляет adb / scrcpy,
  **«Каталог»** ставит официальные приложения для ТВ (VLC, Kodi, Jellyfin, Moonlight, Tailscale…).

### Samsung и Miracast (Smart View)
- Телевизоры Samsung: сетевой пульт, приложения и DLNA; зеркалирование экрана по Miracast, в том
  числе по Wi‑Fi Direct без общей сети. См. [docs/smart-view.ru.md](docs/smart-view.ru.md).

### Приставка Android TV в телевизоре Samsung
- Для приставки (Mi TV Stick и т. п.), вставленной в телевизор Samsung, — **два ползунка громкости,
  каждый под настоящим именем устройства**: **собственная громкость ТВ (0–100)** по сети и
  **громкость самой приставки** (её шаги). По HDMI‑CEC телевизоры Samsung громкость от приставки не
  принимают, поэтому Fling обращается к ТВ напрямую («Настройки» → «Пульт» → «Громкость телевизора
  за приставкой»; Windows, Linux).

### Везде
- Английский / русский интерфейс, темы (11 на компьютере, Material You на Android), приветствие при первом запуске.
- Удалённый доступ через **Tailscale** (пульт, ADB, LIVE). Подписанные релизы; в Windows `fling-guard`
  сверяет файлы Fling с подписанным списком.

<details>
<summary><b>Полная таблица возможностей</b></summary>

| | Windows | Linux (KDE) | Android | Расширение |
|---|:---:|:---:|:---:|:---:|
| Панель в стиле оригинального Fling | ✓ | ✓ | ✓ | ✓ окошко |
| Отправить текущую вкладку | ✓ **Win+Shift+C** | ✓ **Meta+Shift+C** | — | ✓ **Alt+Shift+C** |
| Продолжить на ТВ с того же места | ✓ ¹ | ✓ ¹ | — | ✓ |
| Ссылка из буфера / «Поделиться» / меню правой кнопки | ✓ | ✓ | ✓ | ✓ |
| Пауза, ±30 с, громкость, стоп | ✓ | ✓ | ✓ | ✓ |
| **Настоящее «что играет»** (название, обложка, время) через ADB | ✓ | ✓ | ✓ | ✓ |
| Уведомление о смене видео / трека (отключается) | ✓ | ✓ | — | — |
| YouTube «Связать с ТВ по коду» | ✓ | ✓ | — | — |
| Пульт: питание, приложения, стрелки, громкость, ввод текста | ✓ | ✓ | ✓ | ✓ |
| Голосовой поиск через микрофон | ✓ | ✓ | ✓ | — |
| Ноутбук как **Bluetooth-пульт** | — ² | ✓ | — | — |
| Окно «Подключение ТВ» в один клик | ✓ | ✓ | — | — |
| Стрелки колёсиком мыши или свайпом | ✓ | ✓ | ✓ | ✓ |
| Громкость кнопками телефона, плитка в быстрых настройках | — | — | ✓ | — |
| Режимы пульта (тачпад, цифры, медиаклавиши), избранные приложения, сценарии | ✓ | ✓ | — | избранные приложения |
| Таймер сна для ТВ | ✓ | ✓ | ✓ | — |
| Очередь, плейлисты (m3u / pls), слайд-шоу из фото, субтитры, продолжение просмотра | ✓ | ✓ | очередь ³ | — |
| Фото, видео и музыка с телефона («Поделиться» → «На телевизор») | — | — | ✓ | — |
| Уведомление с кнопками управления, в том числе на экране блокировки | — | — | ✓ | — |
| Настройки с темами и предпросмотром | ✓ 11 тем | ✓ 11 тем | ✓ и Material You | ✓ параметры |
| **LIVE** — экран ТВ с мышью и клавиатурой (scrcpy) | ✓ в панели | ✓ окно scrcpy | ✓ ⁴ | — |
| Удалённый доступ через **Tailscale** (пульт, ADB, LIVE вне дома) | ✓ | ✓ | ✓ | — |
| **Smart View**: телевизоры Samsung (пульт, приложения, DLNA) и зеркалирование по Miracast, в том числе по Wi‑Fi Direct | ✓ ⁵ | ✓ зеркалирование через GNOME Network Displays ⁵ | ✓ Samsung; зеркалирование через системную «Трансляцию» ⁵ | — |
| Приставка Android TV в телевизоре Samsung: громкость ТВ и приставки | ✓ | ✓ | — | — |
| Приветствие при первом запуске: язык, затем короткий анимированный тур (можно пропустить) | ✓ | ✓ | ✓ язык + подсказки | — |
| Окно **«Инструменты»**: найти, установить и обновить adb / scrcpy | ✓ | ✓ | — | — |
| **Каталог**: официальные приложения для ТВ с проверкой перед установкой | ✓ | ✓ | — | — |
| Подписанные релизы, защита от посторонних процессов | ✓ | — | — | — |
| Английский / русский интерфейс | ✓ | ✓ | ✓ | ✓ |
| Снимок экрана ТВ через ADB (сохраняется в «Изображения/Fling») | ✓ | ✓ | ✓ | — |
| Установка APK на ТВ через ADB (выбрать файл или правый клик по нему в Проводнике) | ✓ | ✓ | — | — |

<sub>¹ когда вкладку отправляет расширение. ² Windows не позволяет программам быть Bluetooth-клавиатурой / пультом.
³ несколько отправленных файлов играют друг за другом. ⁴ с версии 0.4.1, пока проверено на немногих устройствах.
⁵ с версии 0.5.0, подробнее — [docs/smart-view.ru.md](docs/smart-view.ru.md). Зеркалирование по Wi‑Fi Direct проверено
на гостиничном ТВ Samsung; сетевой пульт Samsung и DLNA — на имитаторе протокола, на настоящем ТВ ещё нет.</sub>

</details>

## Совместимость

| | Поддерживается | Проверено на |
|---|---|---|
| **Windows** | 10 (1809+) и 11, 64-бит; ноутбуки на ARM — через эмуляцию x64 | Windows 11 с Edge и Chrome |
| **Linux** | KDE Plasma (другие среды с системным треем должны работать; глобальное сочетание и размытие — только в KDE) | Kubuntu 26.04, CachyOS (Plasma 6, Wayland) |
| **macOS** | 14 и новее | — |
| **Android** | 8.0+ | Android 17 |
| **Браузеры** | Chrome, Edge, Brave, Opera, Vivaldi, Яндекс; Firefox 128+; Safari 17+ | Edge, Chrome (Firefox и Safari — ещё нет) |
| **Телевизоры** | Chromecast, Google TV, Android TV; Samsung (Smart View); экраны Miracast | телевизор с Google TV |

## Установка

### Windows

Скачайте **`Fling-Setup-<версия>.exe`** и запустите. Ставится только для вашего пользователя (без прав
администратора): ярлык в «Пуске», команда `fling`, по желанию автозапуск; удаление — «Параметры →
Приложения». Python, Qt, catt, yt-dlp и scrcpy уже внутри. SmartScreen может предупредить о
неподписанной программе: *Подробнее → Выполнить в любом случае*. После установки за файлами Fling
следит `fling-guard`: он сверяет их с подписанным списком.

**Из исходников:** дважды щёлкните **`windows\install.cmd`** — он поставит [uv](https://docs.astral.sh/uv/),
отдельный Python 3.12, PyQt6, catt и ADB в `%LOCALAPPDATA%\Fling`; `windows\uninstall.cmd`
удаляет всё. Пошагово: **[docs/install-windows.ru.md](docs/install-windows.ru.md)**.

### Linux

1. Скачайте **`Fling-Setup-<версия>-linux.run`** (при желании [проверьте](SECURITY.md#is-my-copy-the-real-fling)).
2. В Dolphin / «Файлах» разрешите запуск (*Свойства → Права → Исполняемый*) и щёлкните дважды,
   или в терминале: `bash Fling-Setup-*-linux.run`.
3. Запустите **Fling** из меню приложений. Значок появится в системном трее.

Установщик ставит Fling только для вашего пользователя и **не требует root**: всё идёт в `~/.local`
(отдельное окружение Python в `~/.local/share/fling`, `fling` в `~/.local/bin`, пункты меню,
сочетание **Meta+Shift+C** после повторного входа). Чего нет в системе — берётся из официальных
источников: PyQt6 и lz4 с PyPI, adb от Google, scrcpy из его релизов на GitHub (с проверкой
контрольных сумм издателя), [uv](https://docs.astral.sh/uv/) и catt — из их проектов. На Debian/Ubuntu,
Arch, Fedora и openSUSE он сначала предложит недостающие системные пакеты (спросит пароль; можно
отказаться или передать `--no-system` — из системы нужны только D-Bus / PyGObject для уведомлений KDE
и Bluetooth-пульта).

Обновление — запустить более новый `.run` (запущенный Fling перезапустится). Удаление:
`bash Fling-Setup-*-linux.run --uninstall`; `--extract ПАПКА` только распакует файлы.
Из исходников: `git clone https://github.com/orfixe/fling-port.git && fling-port/linux/install.sh`;
собрать `.run` из своей копии: `linux/make-run.sh` (→ `dist/`).

### macOS

Оригинальное приложение на Swift с небольшими изменениями. Ставится из Терминала, чтобы загрузку
не поместили в карантин; ничего не устанавливается, если файлы не совпадают с подписанным
`SHA256SUMS.txt` релиза. См. [macos/README.md](macos/README.md#install-on-a-mac-recommended) (на английском).

### Android

Поставьте [`Fling.apk`](https://github.com/orfixe/fling-port/releases/latest/download/Fling.apk) на телефон
(разрешите установку из этого источника). Без Google Play Services и Gradle — обычная Java, собранная
инструментами SDK из командной строки:

```sh
cd android
./build.sh        # нужны ANDROID_HOME (платформа android-36, build-tools) и JDK 17+
adb install -r Fling.apk
```

### Расширение для браузера

Одно расширение для **Chrome, Edge, Яндекс Браузера, Brave, Opera, Vivaldi, Firefox и Safari**
(`extension/src`, сборка — `python extension/build.py`). Это браузерная половина приложения:
окошко с кнопкой «Отправить эту вкладку» (или **«Возобновить на ТВ с 12:34»**), что играет,
пауза/перемотка/стоп, громкость и пульт; пункты «Отправить ссылку / видео / страницу» и «Отправить
с этого момента» в меню правой кнопки; **Alt+Shift+C** и сочетания, которые можно назначить самому;
недавние трансляции. Ещё оно сообщает приложению, какая вкладка открыта, — тогда «Отправить эту
вкладку» в панели и общесистемное сочетание работают с любым браузером.

Расширение общается **только** с приложением Fling на этом же компьютере (`http://127.0.0.1:47613`),
которое принимает расширения браузера и локальные программы и отказывает веб-страницам.

| Браузер | Установка |
|---|---|
| Chrome, Edge, Яндекс, Brave, Opera, Vivaldi | страница расширений → «Режим разработчика» → **«Загрузить распакованное»** → папка `extension\chrome` установленного приложения или распакованный `fling-chrome-….zip` из Releases |
| Firefox | `about:debugging` → **«Загрузить временное дополнение»** → `fling-firefox-….zip` (постоянная установка — в Developer Edition, пока расширения нет на AMO) |
| Safari (Mac) | `extension/safari/build-safari.sh` на Mac с Xcode; нужен Fling (сборка для macOS или `desktop/fling_app.py`) на этом же Mac (пока не проверялось) |

Подробно — в [гайде, часть 2](docs/install-windows.ru.md#часть-2-расширение-для-браузера).

## Подключение ТВ

Откройте **«Подключение ТВ…»** (панель, меню значка или `fling setup`) и нажмите **«Найти и подключить всё»**.
Каждый шаг показывает ✓ готово · ⏳ идёт · ! нужно действие на ТВ · ✗ ошибка.

1. **Поиск ТВ в сети** — обнаружение по mDNS/Cast; если устройств несколько, выберите нужное.
2. **Пульт (по сети)** — на ТВ появится код из 6 символов; введите его или нажимайте кнопки
   0–9 / A–F на экране (русская раскладка переводится сама).
3. **ADB** — ТВ спросит *«Разрешить отладку?»*: выберите **«Всегда разрешать»**. Если ADB выключен:
   *Настройки → Система → Об устройстве → 7 раз нажмите «Сборка ОС Android TV»*, затем
   *Настройки → Система → Для разработчиков → Отладка по USB + Беспроводная отладка*.
   Если ТВ показывает порт и код сопряжения, введите их в окне (`adb pair`).
4. **YouTube на ТВ** *(по желанию)* — *YouTube → Настройки → Связать с ТВ по коду*, введите 12 цифр.
5. **Bluetooth-пульт** *(запасной, Linux)* — на ТВ: *Настройки → Пульты и аксессуары → Добавить аксессуар →
   «Fling Remote»*. KDE попросит подтвердить сопряжение.

## Как пользоваться

- **Панель:** щёлкните значок в трее. Пробел — пауза/играть, ←/→ — ±30 с, Ctrl+. — стоп,
  колёсико где угодно — стрелки, Esc — закрыть. Кнопка ⟳ на обложке обновляет данные.
- **Отправить эту вкладку:** с [расширением](#расширение-для-браузера) Fling сразу знает активную вкладку
  Chrome, Edge, Firefox или Safari. Без него берёт активную вкладку Firefox из файла сессии
  (для быстрого отклика поставьте `browser.sessionstore.interval` = `2000` в `about:config`).
  Не отправляете вкладки браузера? Нажмите **«Скрыть»** под подсказкой про расширение в панели — вернуть
  можно в «Настройки → Основные → Отправка вкладок браузера».
- **Пульт:** под сеткой приложений переключайте «Стрелки», «Тачпад», «Цифры» и «Медиа». В меню **…** —
  сценарии, таймер сна, «Включить ТВ» и «Выключить ТВ»; закрепляйте избранные приложения для каждого ТВ.
- **Файлы, плейлисты, слайд-шоу:** перетащите файлы или папки на панель, выберите «Файлы с компьютера на ТВ…»
  или используйте `fling play` / `fling slideshow`. Субтитры рядом с видео подхватываются сами.
- **Настройки:** шестерёнка в углу панели — темы, цвет акцента, параметры пульта и трансляции.
- **Android:** поделитесь ссылкой с **Fling** из YouTube или браузера — она сразу уйдёт на ТВ;
  поделитесь фото, видео или музыкой («На телевизор») — телефон сыграет их на ТВ. Кнопки громкости
  управляют ТВ, пока приложение открыто или из уведомления. Добавьте плитку «Пауза на ТВ» в быстрые настройки.

Что можно отправить: YouTube (открывается в приложении YouTube на ТВ), прямые ссылки на файлы
(mp4, mkv, mov, webm, mp3, opus, m3u8, mpd…), фото (heic, webp и tiff конвертируются), файлы и
плейлисты с компьютера и большинство сайтов, которые понимает yt-dlp. Сервисы с защитой (Netflix
и т. п.) можно запустить и управлять ими, но не отправить.

<details>
<summary><b>Команды</b> (одинаковы в Linux и Windows, в PowerShell / cmd)</summary>

```text
fling             открыть панель (и запустить Fling, если нужно)
fling tray        запустить только значок в трее
fling setup       окно «Подключение ТВ»
fling settings    настройки (темы, пульт, трансляция)
fling about       настройки → «О программе»
fling tools       найти, установить или обновить adb и scrcpy
fling catalog     открыть каталог приложений для ТВ
fling help        встроенная инструкция
fling screenshot  снимок экрана ТВ (нужен ADB)
fling install-apk app.apk   установить APK на ТВ (нужен ADB; без файла — выбрать)
fling cast-tab    отправить текущую вкладку браузера
fling clip        отправить ссылку из буфера обмена
fling send файл…  на ТВ: APK устанавливаются, медиа играют, остальное — в папку Download
fling play [файл|папка|плейлист|ссылка…]   играть на ТВ по очереди (без аргументов — выбрать файлы)
fling slideshow [папка] [секунды]          слайд-шоу из фото (по умолчанию 7 с на фото)
fling next / fling prev                    следующий / предыдущий элемент очереди
fling scene "Название"                     запустить сценарий (например, из Планировщика заданий / cron)
fling sleep-timer N                        выключить ТВ через N минут
fling tv-on / fling tv-off                 включить / выключить ТВ
fling quit        выйти
fling tui         пульт в терминале (Linux)
```

</details>

## Как это работает

Fling говорит с телевизором по нескольким открытым протоколам и использует тот, что доступен:

| Канал | Для чего | Библиотека / реализация |
|---|---|---|
| **Google Cast v2** (TLS :8009) | трансляция, пауза/перемотка/громкость | [catt](https://github.com/skorokithakis/catt) в Windows/Linux; свой клиент на Java в Android |
| **Android TV Remote v2** (TLS :6466/:6467) | питание, кнопки, ссылки на приложения, ввод текста, голос | [androidtvremote2](https://github.com/tronikos/androidtvremote2) в Windows/Linux; свой клиент на Java в Android |
| **ADB по сети** (:5555) | что *на самом деле* играет (`dumpsys media_session`) | `adb` из platform-tools в Windows/Linux; свой ADB-клиент на Java в Android |
| **YouTube Lounge API** | точное видео и позиция в приложении YouTube на ТВ | [pyytlounge](https://github.com/FabioGNR/pyytlounge) |
| **Bluetooth LE HID** | кнопки, когда сетевой пульт не связан (Linux) | BlueZ D-Bus (`linux/bt_remote.py`) |
| **Локальный мост** (HTTP, 127.0.0.1:47613) | расширение браузера ↔ приложение | `desktop/fling_bridge.py`, `extension/` |

Зачем столько? Родной YouTube на Google TV показывает *замёрзшую* Cast-сессию (вечный
`BUFFERING`, старая обложка) и не слушается паузы по Cast. Fling это замечает, прячет устаревшие
данные и управляет через протокол пульта, а настоящие название, обложку и позицию берёт из ADB
или YouTube Lounge.

## Если что-то не работает

| Что видите | Что сделать |
|---|---|
| Пауза на YouTube не срабатывает | Свяжите пульт («Подключение ТВ» → шаг 2): родной YouTube игнорирует паузу по Cast. |
| Старая обложка / не то название | Это замёрзшая Cast-сессия ТВ; подключите ADB (шаг 3) — будет настоящее. |
| «Not a video page» | Обычные страницы отправить нельзя; откройте саму страницу с видео. |
| Не получается ввести код ТВ | Нажимайте кнопки на экране под полем. |
| Снимок экрана ТВ чёрный | DRM: видео защищено; Fling показывает данные о медиа вместо картинки. |
| Bluetooth-пульт не виден (Linux) | Нажмите «Подключить как Bluetooth-пульт» ещё раз (окно открыто 3 мин); проверьте, что `bluetoothctl show` показывает *Human Interface Device*. |
| Панель крошечная / размытая (Linux) | Fling берёт масштаб XWayland из `~/.config/kwinrc`; задайте `QT_SCALE_FACTOR`, чтобы переопределить. |
| Windows: ТВ не найден, расширение не видит приложение, микрофон, сочетания, чёрные углы | См. [гайд для Windows](docs/install-windows.ru.md#если-что-то-не-работает). |

Журналы: `~/.cache/fling/app.log`, `~/.cache/fling/bt.log` (Linux), `%LOCALAPPDATA%\Fling\logs\app.log` (Windows).

## Приватность

Всё происходит в вашей сети. Fling обращается только к телевизору, к `youtube.com` за названиями и
обложками (oEmbed и поиск) и к YouTube Lounge API, если вы связали YouTube.
Только по вашей просьбе он проверяет новую версию на GitHub («Настройки → О программе») и
скачивает adb / scrcpy у Google и с GitHub («Инструменты»).
Расширение передаёт адрес вкладки только приложению Fling на этом же компьютере и никогда — из
приватных окон. Сертификаты пульта хранятся в `~/.local/share/fling/atv/` (Linux),
`%LOCALAPPDATA%\Fling\atv\` (Windows) или в личном хранилище приложения (Android).
Ни аналитики, ни аккаунтов.

## Документация

| Документ | О чём |
|---|---|
| [Гайд для Windows](docs/install-windows.ru.md) · [EN](docs/install-windows.md) | Пошагово: приложение, расширение, первый запуск, проблемы |
| [Удалённый доступ через Tailscale](docs/tailscale.ru.md) · [EN](docs/tailscale.md) | Управление ТВ вне дома: настройка, правила доступа (ACL), что работает удалённо |
| [Smart View — Samsung и Miracast](docs/smart-view.ru.md) · [EN](docs/smart-view.md) | Зеркалирование экрана (и в отеле по Wi‑Fi Direct), пульт Samsung, DLNA, разрешение |
| [Architecture](docs/architecture.md) (англ.) | Компоненты, потоки, мост для браузера, источники «что играет», файлы |
| [Protocols](docs/protocols.md) (англ.) | Cast v2, Android TV Remote v2, ADB, YouTube Lounge, Bluetooth LE HID, API моста |
| [Development](docs/development.md) (англ.) | Сборка, проверки, тесты на настоящем ТВ, переводы, релизы |
| [Security](SECURITY.md) (англ.) | Проверка загрузок, что защищает после установки |
| [Changelog](CHANGELOG.md) (англ.) | Изменения по версиям |

<details>
<summary><b>Структура проекта</b></summary>

```text
desktop/             общий код Windows и Linux (PyQt6)
  fling_app.py       трей + панель + окно «Подключение ТВ» + окно инструкции
  fling_platform.py  всё, что зависит от ОС: пути, процессы, автозапуск, горячая клавиша, микрофон
  fling_bridge.py    локальный HTTP-мост для расширений браузера (только 127.0.0.1)
  fling_help.py      тексты встроенной инструкции (EN + RU, варианты для Windows)
  sf_icons.py        линейные значки в стиле SF Symbols
  fling_remote.py    режимы пульта (тачпад, цифры, медиа), избранные приложения, сценарии, таймер сна
  fling_media.py     что и как можно отправить: форматы, очереди, плейлисты, слайд-шоу, субтитры
  fling_settings.py  окно настроек (Оформление, Основные, Пульт, Трансляция, О программе)
  fling_themes.py    готовые темы и режим «Как в системе»
  fling_devices.py   окно выбора ТВ (поиск, карточки, добавление по IP)
  fling_tailscale.py удалённый доступ через Tailscale: ТВ в tailnet, поддержание связи, страница настроек
  fling_tools.py     окно «Инструменты»: найти / установить / обновить adb и scrcpy
  fling_samsung.py   Smart View: пульт Samsung, зеркалирование Miracast / Wi-Fi Direct, DLNA, разрешение ТВ
  fling_tvaudio.py   телевизор Samsung за приставкой Android TV: его собственная громкость
  fling_fastkeys.py  кнопки пульта по ADB: один открытый сеанс scrcpy (только управление) на ТВ
  fling_live.py      экран ТВ (LIVE): кодек, который ТВ сжимает аппаратно, флаги scrcpy
  fling_welcome.py   приветствие при первом запуске: язык, затем анимированный тур
guard/               fling-guard и fling-sign (Rust): подписанный список файлов, разрешённые процессы, сторож нагрузки
security/            открытый ключ релизов (fling-release.pub)
windows/
  install.ps1        установка из исходников / обновление / удаление (install.cmd, uninstall.cmd)
  build.ps1          отдельный Fling.exe + zip релиза (PyInstaller)
  setup-shortcuts.ps1  ярлык в «Пуске» + команда `fling` для отдельной сборки
linux/
  bt_remote.py       служба Bluetooth LE HID-пульта (BlueZ D-Bus)
  fling              запуск (один экземпляр, команды)
  fling-tui          пульт в терминале (bash + catt)
  install.sh         установка / удаление
macos/               оригинальное приложение на Swift с изменениями этого порта, install.sh
extension/
  src/               фоновая часть, окошко, настройки, переводы — один исходник для всех браузеров
  build.py           → dist/chrome, dist/firefox, dist/safari + zip-архивы
  safari/            скрипт-обёртка Xcode для Safari
android/
  src/app/fling/     MainActivity, Ui, Atv (пульт), Cast (Cast v2), Adb (ADB-клиент), Discovery (mDNS),
                     Proto (protobuf), Tls (самоподписанный сертификат), L (переводы), PauseTile,
                     MediaServer (файлы телефона), CastService (уведомление), SleepTimer, SettingsActivity
  res/, AndroidManifest.xml, build.sh
docs/                гайды, архитектура, протоколы, скриншоты
```

</details>

## Благодарности

- **[Fling](https://github.com/tatianathevisionary/fling)** — оригинальное приложение для macOS, его идея,
  дизайн, тексты и исследование протоколов. Создано **[Damion Rashford](https://github.com/damionrashford)**
  (автор оригинального кода) и опубликовано **[Tatiana](https://github.com/tatianathevisionary)**
  (владелец репозитория). Этот порт существует только благодаря их работе.
- [catt](https://github.com/skorokithakis/catt) (BSD-2-Clause),
  [androidtvremote2](https://github.com/tronikos/androidtvremote2) (Apache-2.0),
  [pyytlounge](https://github.com/FabioGNR/pyytlounge) (MIT),
  [PyQt6](https://www.riverbankcomputing.com/software/pyqt/) (GPL-3.0),
  [python-sounddevice](https://github.com/spatialaudio/python-sounddevice) (MIT),
  [PyInstaller](https://pyinstaller.org/), BlueZ, Android platform-tools.

Подробнее — в [CREDITS.md](CREDITS.md).

## Лицензия

Код этого порта — [MIT](LICENSE), © 2026 orfixe и участники порта Fling. Оригинальный Fling — его
дизайн, тексты и идея — принадлежит Damion Rashford и Tatiana, см. [NOTICE](NOTICE) и
[CREDITS.md](CREDITS.md). Сборка для Windows включает сторонние программы со своими лицензиями —
PyQt6 (GPL-3.0; полный исходный код — этот репозиторий), scrcpy (Apache-2.0) и другие:
[THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md). Распространяя порт, сохраняйте эти файлы и строку
об авторстве в приложении.
