// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Tiny localization: Russian strings are the keys, English is looked up.
 *  Language pref "lang" in prefs "fling": "ru" | "en" | "auto" (default). */
final class L {
    private L() {}

    private static boolean en;
    private static final Map<String, String> EN = new HashMap<>();

    static void init(Context ctx) {
        Diag.init(ctx);                                    // every screen, service and receiver calls init first
        String pref = ctx.getSharedPreferences("fling", Context.MODE_PRIVATE).getString("lang", "auto");
        if ("en".equals(pref)) en = true;
        else if ("ru".equals(pref)) en = false;
        else en = !"ru".equals(Locale.getDefault().getLanguage());
    }

    static boolean english() { return en; }

    static String lang(Context ctx) {
        return ctx.getSharedPreferences("fling", Context.MODE_PRIVATE).getString("lang", "auto");
    }

    static void setLang(Context ctx, String lang) {
        ctx.getSharedPreferences("fling", Context.MODE_PRIVATE).edit().putString("lang", lang).apply();
        init(ctx);
    }

    static String t(String ru) {
        if (!en) return ru;
        String s = EN.get(ru);
        return s != null ? s : ru;
    }

    static String f(String ru, Object... args) { return String.format(t(ru), args); }

    private static void e(String ru, String en) { EN.put(ru, en); }

    static {
        // first-run tips (Tour)
        e("Пропустить", "Skip");
        // messages (MainActivity.notice)
        e("Ошибка", "Error");
        e("Только для Android TV", "Android TV only");
        e("видеофайл", "video file");
        e("Адрес из настроек сети ТВ или из Tailscale", "The address from the TV's network settings or from Tailscale");
        e("Это не адрес. Пример: 192.168.1.50", "That's not an address. Example: 192.168.1.50");
        e("По адресу %s нет ТВ, которым Flingport умеет управлять.", "There's no TV Flingport can control at %s.");
        e("Этот ТВ не принимает текст", "This TV doesn't take text");
        e("Этот ТВ не открывает ссылки", "This TV doesn't open links");
        e("Этот ТВ не принимает файлы", "This TV doesn't take files");
        e("Этот ТВ не включается по сети", "This TV can't be turned on over the network");
        e("ТВ отклонил команду", "The TV refused the command");
        e("Tailscale включён. Добавьте ТВ по адресу из Tailscale.", "Tailscale is on. Add the TV by its Tailscale address.");
        e("Добавьте ТВ по адресу из Tailscale — ниже.", "Add the TV by its Tailscale address, below.");
        e("Включите, чтобы управлять ТВ вне дома.", "Turn it on to control the TV away from home.");
        e("Проверяю связь с ТВ…", "Checking the connection to the TV…");
        // updates (Updater)
        e("Обновление не скачалось", "The update didn't download");
        e("Скачать в браузере", "Download in the browser");
        e("Обновление уже скачивается — ход загрузки в уведомлении.", "The update is already downloading — see the notification.");
        e("Установлена %s. Загрузка идёт в фоне, ход — в уведомлении. Связь с ТВ и настройки сохранятся.",
          "You have %s. The update downloads in the background; the progress is in the notification. Pairing and settings are kept.");
        e("Чтобы Flingport мог поставить своё обновление, разрешите ему «Установку неизвестных приложений». Когда вернётесь, Flingport сразу предложит обновиться.",
          "To install its update, Flingport needs “Install unknown apps”. Allow it — when you come back, Flingport offers the update right away.");
        e("Скачиваю обновление в фоне — ход загрузки в уведомлении.", "Downloading the update in the background — see the notification.");
        e("установка отменена.", "the installation was cancelled.");
        e("Обновления Flingport", "Flingport updates");
        e("Новая версия вышла, скачана или не скачалась.", "A new version is out, downloaded, or didn't download.");
        e("Загрузка обновления", "Update download");
        e("Ход загрузки новой версии.", "The progress of a new version's download.");
        e("Новая версия Flingport %s", "New version: Flingport %s");
        e("Что нового", "What's new");
        e("Гостиная", "Living room");
        e("Установлена %s.", "Installed: %s.");
        e("Обновление скачано", "Update downloaded");
        e("Flingport %s скачан", "Flingport %s is downloaded");
        e("Готово к установке.", "Ready to install.");
        e("Подключаюсь к GitHub…", "Connecting to GitHub…");
        e("Обновление Flingport", "Flingport update");
        e("Обновление Flingport %s", "Flingport %s update");
        e("Сообщать о новых версиях", "Tell me about new versions");
        e("Пропустить эту версию", "Skip this version");
        e("Отчёт для разработчика", "Report for the developer");
        e("Отправить отчёт", "Send the report");
        e("Отчёт не получился: ", "The report failed: ");
        e("Устанавливать обновления автоматически", "Install updates automatically");
        e("Новая версия скачивается и устанавливается автоматически, пока Flingport закрыт. Android может один раз попросить подтверждение.",
                "A new version downloads and installs automatically while Flingport is closed. Android may ask you to confirm once.");
        e("Раз в день Flingport проверяет обновления на GitHub, даже когда закрыт, и сообщает о новой версии.",
                "Once a day Flingport checks GitHub for updates, even when closed, and tells you about a new version.");
        e("Связь оборвалась, повторяю (%d из %d)…", "The connection dropped, trying again (%d of %d)…");
        e("Не найден сервер %s: нет интернета или DNS не отвечает.", "Can't find the server %s: no internet, or DNS isn't answering.");
        e("Сервер %s не ответил вовремя. Попробуйте ещё раз или в другой сети.", "The server %s didn't answer in time. Try again, or on another network.");
        e("Соединение с %s обрывается: возможно, его блокирует сеть или провайдер. Попробуйте другую сеть (Wi‑Fi ↔ мобильный интернет) или VPN, либо скачайте в браузере.",
          "The connection to %s keeps dropping: the network or the provider may be blocking it. Try another network (Wi‑Fi ↔ mobile data) or a VPN, or download in the browser.");
        // Smart View for Samsung (Samsung.java)
        e("Зеркалировать экран", "Mirror screen");
        e("Включить ТВ по сети", "Turn the TV on over the network");
        e("Выберите телевизор в списке «Smart View»", "Choose the TV in the Smart View list");
        e("На этом телефоне нет экрана трансляции. Откройте Smart View в шторке быстрых настроек.", "This phone has no cast screen. Open Smart View from the quick settings panel.");
        e("Нажмите «Разрешить» на экране ТВ", "Press Allow on the TV screen");
        e("Не знаю MAC-адрес ТВ — включите его один раз пультом, чтобы Flingport его запомнил.", "Flingport doesn't know the TV's MAC address yet — turn the TV on once with its remote so Flingport can remember it.");
        e("Связь с ТВ прервалась.", "The connection to the TV was lost.");
        e("ТВ не ответил на запрос разрешения.", "The TV didn't answer the permission request.");
        e("ТВ не отвечает", "The TV doesn't answer");
        e("ТВ не отвечает — он выключен или в другой сети.", "The TV doesn't answer — it's off or on another network.");
        e("ТВ не поддерживает DLNA или он выключен.", "The TV doesn't support DLNA or it's off.");
        e("ТВ не принял ссылку: %s", "The TV didn't accept the link: %s");
        e("ТВ не принял файл: %s", "The TV didn't accept the file: %s");
        e("ТВ не разрешил подключение", "The TV refused the connection");
        e("ТВ не разрешил подключение. На ТВ: Общие → Диспетчер внешних устройств → Диспетчер подключения устройств — разрешите Fling.", "The TV refused the connection. On the TV: General → External Device Manager → Device Connection Manager — allow Fling.");
        e("Этого приложения нет на Samsung или Flingport не знает, как его открыть.", "This app isn't on the Samsung, or Flingport doesn't know how to open it.");
        // Settings → About
        e("Показать подсказки снова", "Show the tips again");
        e("Сборка", "Build");
        e("Далее", "Next");
        e("Готово", "Done");
        e("Полная инструкция", "Full guide");
        e("Ваш телевизор", "Your TV");
        e("Flingport находит ТВ в той же сети Wi‑Fi. «Сменить» — другой ТВ или добавить по IP.", "Flingport finds TVs on the same Wi‑Fi. “Switch” picks another TV or adds one by IP.");
        e("Нажмите, и на ТВ появится код из 6 символов. После этого работают пауза, приложения и стрелки.", "Tap it and the TV shows a 6‑character code. Then pause, apps and the d‑pad work.");
        e("Пульт", "Remote");
        e("Отправить видео", "Cast a video");
        e("В YouTube или браузере: «Поделиться» → «На телевизор». Или скопируйте ссылку и вставьте её здесь.", "In YouTube or a browser: Share → “Cast to TV”. Or copy a link and paste it here.");
        e("Что играет", "Now playing");
        e("Пауза, ±30 секунд и громкость того, что идёт на ТВ.", "Pause, ±30 seconds and volume for whatever is playing on the TV.");
        e("Язык", "Language");
        e("Подсказки", "Tips");
        e("Подсказки повторяет кнопка «?».", "The “?” button shows these tips again.");
        e("Как пользоваться", "How to use");
        e("Понятно", "Got it");
        e("Адрес телевизора", "The TV's address");
        e("Добавить", "Add");
        // remote access (Tailscale) and the path chip
        e("Удалённый доступ", "Remote access");
        e("Чтобы управлять телевизором вне дома, установите Tailscale на телефон и на ТВ. На ТВ его установит Flingport для ПК — из «Каталога».", "To control the TV away from home, install Tailscale on the phone and on the TV. Flingport for PC installs it on the TV from its Catalog.");
        e("Установить Tailscale", "Install Tailscale");
        e("Tailscale выключен. Включите его, чтобы управлять телевизором вне дома.", "Tailscale is off. Turn it on to control the TV away from home.");
        e("Добавить ТВ…", "Add a TV…");
        e("Открыть Tailscale", "Open Tailscale");
        e("Связь с ТВ есть", "Connected to the TV");
        e("Связь с ТВ через Tailscale", "Connected to the TV via Tailscale");
        e("Связь с ТВ через Tailscale · %d мс", "Connected to the TV via Tailscale · %d ms");
        e("Экран ТВ на телефоне", "TV screen on the phone");
        e("Экран ТВ на телефоне: смотрите и управляйте — дома и через Tailscale.", "The TV screen on your phone: watch and control it, at home or over Tailscale.");
        e("Снимок экрана ТВ", "TV screenshot");
        e("Сделать снимок", "Take screenshot");
        e("Делаю снимок экрана ТВ…", "Taking a TV screenshot…");
        e("Сохранить", "Save");
        e("Добавить приложение с ТВ", "Add an app from the TV");
        e("Заменить на…", "Replace with…");
        e("Убрать %s", "Remove %s");
        e("Перетащите плитку, чтобы переставить", "Drag a tile to move it");
        e("По умолчанию", "Default");
        e("Загружаю приложения с ТВ…", "Loading the TV's apps…");
        e("Для списка приложений нужна отладка на ТВ.", "The app list needs debugging on the TV.");
        e("Не удалось получить список приложений с ТВ.", "Couldn't get the TV's app list.");
        e("Все приложения с ТВ уже на плитках.", "All the TV's apps are already on tiles.");
        e("ТВ ещё не прислал свои приложения", "The TV hasn't sent its apps yet");
        e("%s не установлено на ТВ.", "%s isn't installed on the TV.");
        e("Чтобы открыть %s, нужна отладка на ТВ.", "Opening %s needs debugging on the TV.");
        e("Снимок сохранён в «Скриншоты»", "Saved to Screenshots");
        e("Не удалось сохранить снимок", "Couldn't save the screenshot");
        e("Снимок чёрный: видео защищено от снимков (DRM у YouTube/Netflix). Меню и главный экран ТВ снимаются нормально.", "The screenshot is black: the video is protected (DRM in YouTube/Netflix). Menus and the home screen capture fine.");
        e("Для снимка нужна отладка на ТВ.", "A screenshot needs debugging on the TV.");
        e("Снимок экрана не получился: ", "Screenshot failed: ");
        e("%s на ТВ", "%s on the TV");
        e("ТВ не сообщает, что сейчас играет — показываю только приложение.", "The TV doesn't report what's playing — showing the app only.");
        // errors: Cast / Atv
        e("Устройство не выбрано", "No device selected");
        e("ТВ не отвечает.", "The TV doesn't answer.");
        e("Не удалось связаться с ТВ. Он включён и в той же сети Wi‑Fi или Tailscale?", "Couldn't reach the TV. Is it on, and on the same Wi‑Fi or Tailscale network?");
        e("Соединение с ТВ потеряно.", "Lost the connection to the TV.");
        e("Нет соединения с ТВ", "Not connected to the TV");
        e("Телевизор не смог открыть это видео.", "The TV couldn't open this video.");
        e("Телевизор не запустил проигрыватель (%s).", "The TV didn't start the player (%s).");
        e("На ТВ сейчас ничего не играет.", "Nothing is playing on the TV.");
        e("Телевизор не запустил проигрыватель вовремя.", "The TV didn't start the player in time.");
        e("Сначала нажмите «Связать с ТВ»", "Tap “Pair with TV” first");
        e("Код не совпадает — посмотрите на экран ТВ ещё раз.", "That code doesn't match — check the TV screen again.");
        e("Телевизор закрыл соединение.", "The TV closed the connection.");
        e("Телевизор отклонил код (статус %s). Начните заново.", "The TV rejected the code (status %s). Start over.");
        e("Код должен состоять из 6 символов", "The code must be 6 characters");
        e("Код состоит из цифр 0–9 и букв A–F", "The code uses digits 0–9 and letters A–F");
        e("Телевизор больше не доверяет этому телефону — свяжите его с ТВ заново.", "The TV no longer trusts this phone — pair with the TV again.");
        // main screen
        e("В отправленном нет ссылки.", "There's no link in what was shared.");
        e("Ищу телевизор…", "Looking for the TV…");
        e("Чтобы открыть YouTube на ТВ, один раз нажмите «Связать с ТВ» ниже.", "To open YouTube on the TV, tap “Pair with TV” below once.");
        e("Эту страницу можно открыть на ТВ после того, как вы нажмёте «Связать с ТВ» ниже.", "This page opens on the TV once you tap “Pair with TV” below.");
        e("Отмена", "Cancel");
        e("Телевизор игнорирует паузу по Chromecast (так ведёт себя YouTube на ТВ). Нажмите «Связать с ТВ» ниже — пауза будет работать как кнопка пульта.",
          "The TV ignores pause over Chromecast (YouTube on the TV does that). Tap “Pair with TV” below — pause is sent as a remote button.");
        e("Перемотка этого видео работает только после «Связать с ТВ» — кнопка ниже.", "To skip around in this video, tap “Pair with TV” below.");
        e("Без доступа к микрофону голосовой ввод не работает.", "Voice typing needs microphone access.");
        e("Микрофон недоступен.", "The microphone is unavailable.");
        e("Остановить трансляцию", "Stop casting");
        e("Ссылка", "Link");
        e("Поделитесь ссылкой из YouTube или браузера → «На телевизор» — и видео сразу начнётся на ТВ. Или скопируйте ссылку и вставьте её здесь.",
          "Share a link from YouTube or a browser → “Cast to TV”, and it plays on the TV. Or copy a link and paste it here.");
        e("Отправить на ТВ", "Cast to TV");
        e("Вставить ссылку из буфера", "Paste copied link");
        e("В буфере обмена нет ссылки.", "There's no link on the clipboard.");
        e("Связываюсь с ТВ…", "Contacting the TV…");
        e("Введите код с экрана телевизора", "Enter the code from the TV screen");
        e("Связать", "Pair");
        e("Телевизор", "TV");
        e("Один раз свяжите телефон с ТВ, чтобы открыть приложения, стрелки, ввод текста, голосовой ввод и отправку YouTube-ссылок.",
          "Pair once with the TV to use apps, the d-pad, typing, voice typing and sending YouTube links.");
        e("Связать с ТВ", "Pair with TV");
        // Settings → Keys and permissions
        e("Ключи и разрешения", "Keys and permissions");
        e("Сбросить связь пульта", "Reset the remote pairing");
        e("Сбросить связь пульта?", "Reset the remote pairing?");
        e("Flingport сделает новый ключ пульта и забудет связанные ТВ. Чтобы снова управлять телевизором, нажмите «Связать с ТВ» и введите код с его экрана.",
          "Flingport makes a new remote key and forgets the paired TVs. To control a TV again, tap “Pair with TV” and enter the code from its screen.");
        e("Сбросить", "Reset");
        e("Новый ключ ADB", "New ADB key");
        e("Сделать новый ключ ADB?", "Make a new ADB key?");
        e("Старый ключ будет удалён. При следующем подключении ТВ снова спросит «Разрешить отладку?», а для беспроводной отладки понадобится новый код.",
          "The old key is deleted. On the next connection the TV asks “Allow debugging?” again, and Wireless debugging needs a new code.");
        e("Сделать", "Make");
        e("Забыть разрешения телевизоров", "Forget TV permissions");
        e("Забыть разрешения телевизоров?", "Forget TV permissions?");
        e("При следующем подключении телевизор снова спросит разрешение на своём экране.",
          "On the next connection the TV asks for permission on its screen again.");
        e("Это другой ТВ? Настройки → «Забыть разрешения телевизоров».", "Is this another TV? Settings → “Forget TV permissions”.");
        e("Подтвердите на экране ТВ", "Confirm on the TV screen");
        e("Разрешите на ТВ", "Allow on the TV");
        e("Телевизор спросит разрешение на своём экране.", "The TV asks for permission on its screen.");
        e("Этого приложения нет на ТВ.", "This app isn't on the TV.");
        e("Забыть", "Forget");
        e("Если ТВ перестал принимать команды. Список ТВ, плитки и настройки сохранятся.",
          "For when a TV stops taking commands. Your TVs, tiles and settings stay.");
        // Updater
        e("Версия %s · Проверить обновления", "Version %s · Check for updates");
        e("Версия %s", "Version %s");
        e("У вас последняя версия (%s).", "You have the latest version (%s).");
        e("Не удалось проверить обновления: ", "Couldn't check for updates: ");
        e("В версии %s нет файла Flingport.apk.", "Version %s has no Flingport.apk file.");
        e("Позже", "Later");
        e("Токен не подошёл", "The token didn't work");
        e("Нужен токен GitHub", "A GitHub token is needed");
        e("GitHub не отдаёт обновление без токена: так бывает с приватной копией репозитория. github.com → Settings → Developer settings → Fine-grained tokens → Generate: Repository access — только этот репозиторий, Permissions → Contents — Read-only. Токен хранится только на этом телефоне.", "GitHub doesn't give the update without a token: that happens with a private copy of the repository. github.com → Settings → Developer settings → Fine-grained tokens → Generate: Repository access — only this repository, Permissions → Contents — Read-only. The token is kept on this phone only.");
        e("Сохранить и проверить", "Save and check");
        e("Открыть GitHub", "Open GitHub");
        e("Разрешите установку", "Allow installation");
        e("Открыть настройки", "Open settings");
        e("Скачиваю…", "Downloading…");
        e("Скачиваю… %d%%", "Downloading… %d%%");
        e("Открываю установку…", "Opening the installer…");
        e("файл скачался не полностью", "the file didn't download completely");
        e("подпись нового APK не совпадает с установленным — удалите старый Flingport и поставьте новый вручную.", "the new APK's signature doesn't match the installed one — uninstall the old Flingport and install the new one manually.");
        e("Обновление не установилось: ", "The update didn't install: ");
        e("Телевизор ещё не найден.", "No TV found yet.");
        e("На телевизоре", "On the TV");
        e("Кнопки", "Buttons");
        e("Тачпад", "Touchpad");
        e("Без звука", "Mute");
        e("Кнопки громкости телефона тоже управляют ТВ", "The phone's volume buttons control the TV too");
        e("Напечатать на ТВ", "Type on TV");
        e("Говорите — текст уйдёт на ТВ.", "Speak — the text goes to the TV.");
        e("Голосовой ввод", "Voice typing");
        e("На телефоне нет распознавания речи.", "This phone has no speech recognition.");
        e("Речь не распознана.", "The speech wasn't recognised.");
        e("Распознаванию речи нужен интернет.", "Speech recognition needs the internet.");
        e("Для этого языка на телефоне нет распознавания речи.", "The phone has no speech recognition for this language.");
        e("Распознавание речи не сработало (код %d).", "Speech recognition failed (code %d).");
        e("Сменить", "Switch");
        e("Flingport для Android", "Flingport for Android");
        e("Ищу телевизор в сети…", "Looking for a TV on the network…");
        e("Пульт и трансляция на телевизор", "Remote and casting for your TV");
        e("Воспроизводится", "Playing");
        e("ТВ не принимает команды по Chromecast для этого видео. Нажмите «Связать с ТВ» ниже — пауза и перемотка будут работать как кнопки пульта.",
          "The TV ignores Chromecast commands for this video. Tap “Pair with TV” below — pause and skip are sent as remote buttons.");
        e("видеофайл · Chromecast", "video file · Chromecast");
        e("откроется в YouTube на ТВ", "opens in YouTube on the TV");
        e("сначала «Связать с ТВ»", "pair with TV first");
        e("откроется на ТВ", "opens on the TV");
        e("Отправить вместо текущего", "Cast this instead");
        e("Недавние", "Recent");
        e("Сейчас: %s", "Now: %s");
        e("ТВ выключен", "TV is off");
        e("Подключаюсь…", "Connecting…");
        e("Главный экран", "Home screen");
        e("Пауза на ТВ", "Pause on TV");
        e("ТВ", "TV");
        e("Откройте Flingport", "Open Flingport");
        e("Обновить", "Update");
        e("Обновить данные", "Refresh");
        e("Свайп — стрелки · касание — OK", "Swipe — arrows · tap — OK");
        e("долгое нажатие — назад", "long press for Back");

        // 0.4: phone files, playback notification, sleep timer, settings
        e("Сейчас на ТВ", "Now on TV");
        e("Не удалось открыть файл.", "Couldn't open the file.");
        e("Пропущено файлов: %d — %s", "Files skipped: %d — %s");
        e("Назад на 30 с", "Back 30 s");
        e("Вперёд на 30 с", "Forward 30 s");
        e("Закрыть", "Close");
        e("На «%s»", "On “%s”");
        e("Предыдущий", "Previous");
        e("Следующий", "Next");
        e("Пауза", "Pause");
        e("Воспроизвести", "Play");
        e("Отправляю на ТВ…", "Sending to the TV…");
        e("Отправляю файлы на ТВ (%d)…", "Sending %d files to the TV…");
        e("На телефоне нет приложения для выбора файлов.", "This phone has no app for picking files.");
        e("Файл с телефона", "File from this phone");
        e("На ТВ уходят только видео, музыка и фото.", "Only video, music and photos go to the TV.");
        e("Не удалось прочитать фото.", "Couldn't read the photo.");
        e("Таймер сна", "Sleep timer");
        e("Выключить таймер", "Cancel the timer");
        e("Таймер сна выключен", "Sleep timer cancelled");
        e("ТВ выключится в %s", "The TV will turn off at %s");
        e("Через %d мин", "In %d min");
        e("Через 1 час", "In 1 hour");
        e("Через 1,5 часа", "In 1.5 hours");
        e("Через %d часа", "In %d hours");
        e("в %s", "at %s");
        e("выкл.", "off");
        e("Настройки", "Settings");
        e("Play Игры", "Play Games");                       // TV app names (MainActivity.KNOWN_APPS)
        e("%s Гц", "%s Hz");
        e("Тема, цвет акцента, язык, уведомление с кнопками и кнопки громкости.", "Theme, accent colour, language, the playback notification and the volume keys.");
        e("Назад", "Back");
        e("Оформление", "Appearance");
        e("Светлая", "Light");
        e("Тёмная", "Dark");
        e("Авто", "Auto");
        e("Пример видео", "Sample video");
        e("Так будет выглядеть Flingport", "This is how Flingport will look");
        e("Цвет акцента", "Accent colour");
        e("Monet — цвета обоев", "Monet — wallpaper colours");
        e("Monet (цвета обоев) доступен с Android 12.", "Monet (wallpaper colours) needs Android 12.");
        e("Синий", "Blue");
        e("Индиго", "Indigo");
        e("Фиолетовый", "Purple");
        e("Розовый", "Pink");
        e("Бирюзовый", "Teal");
        e("Зелёный", "Green");
        e("Графит", "Graphite");
        e("Свой цвет", "Your own colour");
        e("Субтитры", "Subtitles");
        e("Первые шаги", "First steps");
        e("Тема", "Theme");
        e("О телевизоре", "About the TV");
        e("Сведения о ТВ и действия с ним работают через отладку по Wi‑Fi.", "TV details and actions work over Wireless debugging.");
        e("Спрашиваю ТВ…", "Asking the TV…");
        e("ТВ не ответил: ", "The TV didn't answer: ");
        e("Модель", "Model");
        e("патч %s", "patch %s");
        e("Экран", "Screen");
        e("Память", "Memory");
        e("Хранилище", "Storage");
        e("свободно %s из %s", "%s free of %s");
        e("Работает", "Up for");
        e("Приложений", "Apps");
        e("Закрыть «%s»", "Close %s");
        e("«%s» закрыто", "%s closed");
        e("Очистить кэш приложений", "Clear the apps' cache");
        e("Настройки ТВ", "TV settings");
        e("Перезагрузить ТВ", "Restart the TV");
        e("Скрыть громкость приставки", "Hide the box's volume");
        e("Громкость %s: %s из %s", "%s volume: %s of %s");
        e("Скрыть громкость других устройств", "Hide the other devices' volume");
        e("Телевизор %s", "%s TV");
        e("Звуковая система", "Audio system");
        e("Звуковая система %s", "%s audio system");
        e("Кнопки громкости телефона меняют громкость: %s", "The phone's volume keys change the volume of: %s");
        e("Громкость: %s", "Volume: %s");
        e("Звук идёт через «%s». Его громкость Flingport меняет, когда приставка передаёт громкость по HDMI-CEC.",
                "The sound goes through %s. Flingport changes its volume when the box passes the volume on over HDMI-CEC.");
        e("Перезагрузить ТВ?", "Restart the TV?");
        // the TV's apps (AppsActivity)
        e("Приложения ТВ", "TV apps");
        e("Установить APK", "Install APK");
        e("Недоступно в этой версии", "Not in this version");
        e("Поиск", "Search");
        e("Пользовательские", "User");
        e("Системные", "System");
        e("Отключённые", "Disabled");
        e("Имя", "Name");
        e("Дата", "Date");
        e("Размер", "Size");
        e("Загружаю список…", "Loading the list…");
        e("Нет приложений", "No apps");
        e("Приложений: %d", "Apps: %d");
        e("Выбрано: %d", "Selected: %d");
        e("Все", "All");
        e("КБ", "KB");
        e("Версия", "Version");
        e("Установлено", "Installed");
        e("Обновлено", "Updated");
        e("Тип", "Type");
        e("Системное", "System");
        e("Пользовательское", "User");
        e("Отключено", "Disabled");
        e("Удалено", "Removed");
        e("Остановить", "Stop");
        e("Очистить", "Clear");
        e("Очистить данные", "Clear data");
        e("Очистить данные «%s»?", "Clear the data of %s?");
        e("Настройки и файлы приложения удалятся.", "Its settings and files will be deleted.");
        e("Настройки и файлы приложений удалятся.", "Their settings and files will be deleted.");
        e("Отключить", "Disable");
        e("Отключить «%s»?", "Disable %s?");
        e("Приложение скроется с ТВ, пока его не включат.", "The app is hidden on the TV until enabled.");
        e("Удалить", "Uninstall");
        e("Удалить «%s»?", "Uninstall %s?");
        e("Системное приложение: ТВ может работать хуже. Вернуть можно здесь же.", "A system app: the TV may work worse. You can restore it here.");
        e("Среди них системные: ТВ может работать хуже. Вернуть можно здесь же.", "Some are system apps: the TV may work worse. You can restore them here.");
        e("Вернуть", "Restore");
        e("готово", "done");
        e("Не удалось: %s", "Failed: %s");
        e("%s: %d из %d…", "%s: %d of %d…");
        e("%s: %d из %d", "%s: %d of %d");
        e("Разрешения", "Permissions");
        e("Нет разрешений", "No permissions");
        e("Скачать APK", "Download APK");
        e("APK не найден", "APK not found");
        e("Скачиваю · %d%%", "Downloading · %d%%");
        e("Скачиваю %d из %d · %d%%", "Downloading %d of %d · %d%%");
        e("Сохранено в «Загрузки/Fling»", "Saved to Downloads/Fling");
        e("Нет доступа к памяти", "No storage access");
        e("Телевизор выключится и включится снова — около минуты.", "The TV turns off and on again — about a minute.");
        e("Перезагрузить", "Restart");
        e("ТВ перезагружается…", "The TV is restarting…");
        e("Очищаю кэш…", "Clearing the cache…");
        e("Освобождено %s", "Freed %s");
        e("Кэш уже был пуст", "The cache was already empty");
        e("ГБ", "GB");
        e("МБ", "MB");
        e("%d д %d ч", "%d d %d h");
        e("%d ч %d мин", "%d h %d min");
        e("%d мин", "%d min");
        e("Введите 6 цифр из окна на ТВ.", "Type the 6 digits from the window on the TV.");
        e("Код — 6 цифр с экрана ТВ.", "The code is the 6 digits on the TV screen.");
        e("Связываю…", "Pairing…");
        e("Не получилось.", "Didn't work.");
        e("ТВ не знает этот телефон — выполните сопряжение по коду.", "The TV doesn't know this phone — pair it with the code.");
        e("Сопряжение по коду требует Android 12 или новее.", "Pairing with a code needs Android 12 or newer.");
        e("Введите код с экрана YouTube на ТВ.", "Type the code from YouTube on the TV.");
        e("YouTube не ответил, попробуйте ещё раз.", "YouTube didn't answer, try again.");
        e("Быстрые кнопки", "Fast keys");
        e("Закрепить пульт", "Pin the remote");
        e("Пульт закреплён", "Remote pinned");
        e("Пульт откреплён", "Remote unpinned");
        e("Скорость стика, тачпада и мыши", "Stick, touchpad and mouse speed");
        e("Через отладку: кнопки без задержки.", "Over debugging: keys with no delay.");
        e("Оптимизация ТВ", "Optimise TV");
        e("Отключить выбранное", "Disable selected");
        e("Вернуть всё", "Restore all");
        e("Смотрю, что установлено на ТВ…", "Looking at what's installed on the TV…");
        e("Неизвестный ТВ", "Unknown TV");
        e("Профили: ", "Profiles: ");
        e("Flingport не проверялся на этом ТВ, возможны сбои. Любое изменение отменяет кнопка «Вернуть всё».", "Flingport hasn't been tested on this TV; things may break. “Restore all” undoes any change.");
        e("Безопасно", "Safe");
        e("Осторожно", "Caution");
        e("Для опытных", "Expert");
        e("Показать", "Show");
        e("Скрыть", "Hide");
        e("Реклама, промо, телеметрия и демо-режимы: то, чем вы пользуетесь, продолжит работать.", "Ads, promos, telemetry and demo modes: what you use keeps working.");
        e("Какая функция пропадёт, сказано в описании.", "Some feature goes away — the description says which.");
        e("Системные части, на которые опираются некоторые ТВ. Только если понимаете, что делаете.", "System parts some TVs rely on. Only if you know what you are doing.");
        e("отключено Flingport", "disabled by Flingport");
        e("уже отключено", "already off");
        e("изменено Flingport", "changed by Flingport");
        e("Анимации быстрее (×0,5)", "Faster animations (×0.5)");
        e("Окна, переходы и анимации интерфейса в два раза короче. Сейчас: ", "Window, transition and UI animations take half as long. Now: ");
        e(". Прежние значения Flingport запомнит и вернёт кнопкой «Вернуть всё».", ". Flingport keeps the old values and puts them back with “Restore all”.");
        e("окна", "windows");
        e("переходы", "transitions");
        e("анимации", "animator");
        e("Это Fire OS (Amazon), а не Google TV. Часть служб Amazon защищена и не отключится, а обновление Fire OS может включить отключённое обратно.", "This is Fire OS (Amazon), not Google TV. Some Amazon services are protected and won't disable, and a Fire OS update may turn disabled apps back on.");
        e("После обновления прошивки ТВ может включить приложения обратно — отключите их снова.", "After a firmware update the TV may turn apps back on — disable them again.");
        e("Найдено на ТВ: %d, из них включено: %d. Ничего не отмечено — выберите сами.", "Found on the TV: %d, still on: %d. Nothing is ticked — choose yourself.");
        e("На этом ТВ нет приложений из списков Flingport — чистить нечего.", "This TV has none of the apps on Flingport's lists — nothing to clean up.");
        e("…и ещё %d", "…and %d more");
        e("Отключить на «%s»: %d?", "Disable on “%s”: %d?");
        e("Да, отключить", "Yes, disable");
        e("Отключаю %d из %d: %s…", "Disabling %d of %d: %s…");
        e("Включаю %d из %d: %s…", "Enabling %d of %d: %s…");
        e("Отключено: %d из %d.", "Disabled: %d of %d.");
        e("Анимации: 0,5.", "Animations: 0.5.");
        e("Анимации: не вышло.", "Animations: failed.");
        e("Анимации: как было.", "Animations: as before.");
        e("Не вышло:", "Failed:");
        e("Если что-то работает не так — нажмите «Вернуть всё».", "If something misbehaves, press “Restore all”.");
        e("Включить обратно всё, что Flingport изменил на «%s» (%d)?", "Turn back on everything Flingport changed on “%s” (%d)?");
        e("Включено обратно: %d из %d.", "Turned back on: %d of %d.");
        e("Спросить ещё раз", "Ask again");
        e("Названия и иконки приложений ТВ.", "Names and icons of the TV's apps.");
        e("Янтарный", "Amber");
        e("Телефон не подключён к Wi‑Fi.", "The phone isn't connected to Wi‑Fi.");
        e("Телефон и ТВ в разных сетях Wi‑Fi.", "The phone and the TV are on different Wi‑Fi networks.");
        e("ТВ не отвечает: выключен или спит.", "The TV doesn't answer: off or asleep.");
        e("ТВ не отвечает через Tailscale.", "The TV doesn't answer over Tailscale.");
        e("Без помощника", "Skip the helper");
        e("Поставить", "Install");
        e("Показывает названия и иконки приложений ТВ.", "Shows the names and icons of the TV's apps.");
        e("1280 точек вместо 800: чётче, но менее плавно.", "1280 px instead of 800: sharper, less smooth.");
        e("Чёткий LIVE", "Sharp LIVE");
        e("Отклик кнопок пульта и геймпада.", "Remote and gamepad keys vibrate when pressed.");
        e("Вибрация", "Vibration");
        e("Подключаю геймпад…", "Connecting the gamepad…");
        e("Геймпад работает через отладку по Wi‑Fi.", "The gamepad works over Wi‑Fi debugging.");
        e("Геймпад", "Gamepad");
        e("Мышь", "Mouse");
        e("ЛКМ", "Left");
        e("ПКМ", "Right");
        e("Подключаю мышь…", "Connecting the mouse…");
        e("Мышь работает через отладку по Wi‑Fi.", "The mouse works over Wi‑Fi debugging.");
        e("Нужна отладка по Wi‑Fi", "Needs Wi‑Fi debugging");
        e("Ведите пальцем — курсор, касание — клик", "Slide to move, tap to click");
        e("Два пальца — прокрутка и «Назад»", "Two fingers: scroll and Back");
        e("Кнопки громкости телефона меняют громкость телевизора", "The phone's volume keys change the TV's volume");
        e("без звука", "muted");
        e("Громкость — на ТВ за приставкой", "Volume on the TV behind the box");
        e("Громкость меняет сам телевизор.", "The TV itself changes the volume.");
        e("Выберите телевизор", "Choose the TV");
        e("Телефон и ТВ — в одной сети Wi‑Fi.", "The phone and the TV on the same Wi‑Fi.");
        e("На ТВ появится код из 6 символов.", "The TV will show a 6-character code.");
        e("Жду код на ТВ…", "Waiting for the code on the TV…");
        e("Проверяю код…", "Checking the code…");
        e("Не получилось. Попробуйте ещё раз.", "Didn't work. Try again.");
        e("Ещё раз", "Try again");
        e("Включите отладку на ТВ", "Turn on debugging on the TV");
        e("Отладка работает.", "Debugging works.");
        e("Ставлю помощник на ТВ…", "Installing the helper on the TV…");
        e("Как на картинке: 7 раз «Сборка», затем «Отладка по USB» или «Отладка по Wi‑Fi» → «Подключить по коду».", "As in the picture: \"Build\" 7 times, then \"USB debugging\" or \"Wireless debugging\" → \"Pair with code\".");
        e("На ТВ: «Разрешить отладку?» → «Всегда разрешать» → «Разрешить».", "On the TV: \"Allow debugging?\" → \"Always allow\" → \"Allow\".");
        e("Проверяю…", "Checking…");
        e("Окна на ТВ нет? Выключите и включите «Отладка по USB», затем «Проверить».", "No window on the TV? Turn \"USB debugging\" off and on, then \"Check\".");
        e("ТВ не ответил: отладка выключена.", "The TV didn't answer: debugging is off.");
        e("На ТВ: «Отладка по Wi‑Fi» → «Подключить устройство с помощью кода».", "On the TV: \"Wireless debugging\" → \"Pair device with pairing code\".");
        e("Остальное — потом: Настройки → «Первые шаги».", "The rest later: Settings → \"First steps\".");
        e("Выбрать телевизор", "Choose the TV");
        e("Свяжите пульт", "Pair the remote");
        e("Введите код с экрана ТВ.", "Type the code from the TV screen.");
        e("Показать код на ТВ", "Show the code on the TV");
        e("Всё готово", "All set");
        e("Помощник на ТВ", "The helper on the TV");
        e("Начать", "Start");
        e("Проверить", "Check");
        e("Кнопками ±30 с", "Keys ±30 s");
        e("Точно, по коду с ТВ", "Exact, with the TV's code");
        e("Подключить YouTube на ТВ", "Link YouTube on the TV");
        e("На телевизоре откройте YouTube → Настройки → «Подключить телевизор по коду» и введите код с экрана.", "On the TV open YouTube → Settings → \"Link with TV code\" and type the code from the screen.");
        e("Подключить", "Link");
        e("Не получилось: ", "Didn't work: ");
        e("Подключено: %s. Перемотка на секунду, скорость, следующее и предыдущее видео.", "Linked: %s. Seek to the second, speed, next and previous video.");
        e("Точно — перемотка до секунды и скорость.", "Exact: seek to the second, and speed.");
        e("Отключить YouTube на ТВ", "Unlink YouTube on the TV");
        e("YouTube на ТВ не ответил: ", "YouTube on the TV didn't answer: ");
        e("YouTube на ТВ не подключён", "YouTube on the TV isn't linked");
        e("Код не подошёл — проверьте его на экране ТВ.", "The code didn't work — check it on the TV screen.");
        e("На телефоне", "On the phone");
        e("Дорожка", "Audio track");
        e("С начала", "From the start");
        e("Скорость", "Speed");
        e("YouTube на телефоне не установлен.", "YouTube isn't installed on the phone.");
        e("Ссылка с текущим моментом скопирована.", "Link to this moment copied.");
        e("Пульт и трансляция", "Remote and casting");
        e("Уведомление с кнопками", "Playback notification");
        e("Пульт ТВ", "TV remote");
        e("Питание", "Power");
        e("Тише", "Volume down");
        e("Громче", "Volume up");
        e("Пауза / пуск", "Play / pause");
        e("Пауза, перемотка и громкость на экране блокировки.", "Pause, seek and volume on the lock screen.");
        e("Кнопки громкости управляют ТВ", "Volume keys control the TV");
        e("Пока Flingport открыт.", "While Flingport is open.");
        e("Не отключать экран, пока открыт Flingport", "Keep the screen on while Flingport is open");
        e("Телефон не уйдёт в спящий режим, пока вы пользуетесь пультом.", "The phone won't go to sleep while you use the remote.");
        e("О приложении", "About");
        e("О проекте", "About the project");
        e("Версия", "Version");
        e("Сообщить о проблеме", "Report a problem");
        e("Проверка раз в сутки, в том числе когда приложение закрыто.", "Checks once a day, also while the app is closed.");
        e("Скачивает и ставит новую версию, когда приложение закрыто. Android может один раз попросить подтверждение.",
          "Downloads and installs a new version while the app is closed. Android may ask to confirm once.");
        e("Flingport — порт Fling (Damion Rashford, Tatiana). Разработка: orfixe. Лицензия MIT.",
          "Flingport is a port of Fling (Damion Rashford, Tatiana). Developed by orfixe. MIT License.");
        e("Проверить обновления", "Check for updates");

        // TV chooser (DevicePicker)
        e("GitHub ограничил число проверок с этого адреса. Попробуйте через час.", "GitHub limited checks from this address. Try again in an hour.");
        e("ADB · отладка по сети", "ADB · network debugging");
        e("LIVE и ADB, без пульта и Cast", "LIVE and ADB, no remote or Cast");
        e("Tailscale включён", "Tailscale is on");
        e("Tailscale выключен", "Tailscale is off");
        e("Tailscale не установлен", "Tailscale isn't installed");
        e("Wi‑Fi, ADB и Tailscale · обычно до 10 секунд.", "Wi‑Fi, ADB and Tailscale · usually up to 10 seconds.");
        e("В сети", "Online");
        e("Добавить по адресу", "Add by address");
        e("Wi‑Fi", "Wi‑Fi");
        e("Искать снова", "Search again");
        e("Ищу телевизоры…", "Looking for TVs…");
        e("Нажмите на ТВ, чтобы переключиться.", "Tap a TV to switch to it.");
        e("Найдено: %d", "Found: %d");
        e("Не в сети", "Offline");
        e("Нужен на телефоне и на ТВ, чтобы управлять телевизором вне дома.", "Needed on the phone and on the TV to control the TV away from home.");
        e("Открыть", "Open");
        e("ТВ включён и подключён к той же сети Wi‑Fi, что и телефон. Гостевая сеть не подходит.",
                "The TV is on and on the same Wi‑Fi as the phone. A guest network won't do.");
        e("VPN на телефоне выключен.",
                "The VPN on the phone is off.");
        e("Android TV и Google TV: Настройки → Система → Об устройстве → 7 раз «Сборка ОС Android TV». Затем Система → Для разработчиков → «Отладка по USB» или «Отладка по Wi‑Fi».",
                "Android TV and Google TV: Settings → System → About → press “Android TV OS build” 7 times. Then System → Developer options → “USB debugging” or “Wireless debugging”.");
        e("Нажмите «Искать снова». ТВ не появился — введите ниже его адрес из настроек сети телевизора.",
                "Tap “Search again”. If the TV doesn't show, enter its address below; it is in the TV's network settings.");
        e("Ниже — что проверить.", "What to check is below.");
        e("Проверяю %s…", "Checking %s…");
        e("Сейчас выбран", "Selected");
        e("Телевизоры", "TVs");
        e("Телевизоры не найдены", "No TVs found");
        e("Убрать этот ТВ из списка", "Remove this TV from the list");
        e("Установить", "Install");
        e("Устройство с ADB", "ADB device");
        // infrared remote (IrRemote, IrUi)
        e("ИК", "IR");
        e("ИК-пульт", "IR remote");
        e("Добавить ТВ по ИК", "Add a TV by IR");
        e("Наведите телефон на ТВ и нажмите «Питание»", "Point the phone at the TV and tap “Power”");
        e("Вариант %d из %d", "Option %d of %d");
        e("Сработало", "It worked");
        e("Следующий вариант", "Next option");
        e("Название", "Name");
        e("Канал −", "Channel −");
        e("Канал +", "Channel +");
        e("Меню", "Menu");
        e("По ИК трансляции нет", "No casting over IR");
        e("добавлен по IP", "added by IP");

        // Cast device authentication (CastAuth)
        e("Устройство не подтвердило, что это настоящий Chromecast, поэтому Flingport не стал с ним соединяться.", "The device didn't prove it is a genuine Chromecast, so Flingport didn't connect to it.");

        // LIVE: scrcpy session (Scrcpy)
        e("Файл scrcpy-server не совпал с контрольной суммой, поэтому он не запущен.", "The scrcpy-server file didn't match its checksum, so it wasn't started.");
        e("Подтвердите на ТВ «Разрешить отладку» и нажмите LIVE ещё раз.", "Accept “Allow debugging” on the TV, then tap LIVE again.");
        e("Для LIVE нужна отладка на ТВ.", "LIVE needs debugging on the TV.");
        // an error's repair, on the bar beside it
        e("Выбрать ТВ", "Choose TV");
        e("ТВ не принимает пульт.", "The TV doesn't accept the remote.");
        e("Связать заново", "Pair again");
        e("Переподключить", "Reconnect");
        e("Спросить на ТВ", "Ask on the TV");
        e("Включить отладку", "Turn on debugging");
        e("Разрешить", "Allow");
        e("Как включить", "How to turn it on");
        e("Отладка разрешена.", "Debugging allowed.");
        e("Отладка на ТВ выключена.", "Debugging is off on the TV.");
        e("ТВ не ответил на запрос отладки.", "The TV didn't answer the debugging request.");
        e("ТВ снова спрашивает разрешение на отладку.", "Asking the TV for debugging permission again.");
        e("ТВ отключил видео.", "The TV turned the video off.");
        e("ТВ не смог настроить видео.", "The TV couldn't set up the video.");
        e("ТВ не запустил scrcpy: %s", "The TV didn't start scrcpy: %s");
        e("Не удалось скачать scrcpy-server: ", "Couldn't download scrcpy-server: ");

        // LIVE: screen and mini remote (LiveActivity)
        e("Подключение…", "Connecting…");
        e("Переподключение…", "Reconnecting…");
        e("Снижаю качество…", "Lowering the quality…");
        e("Повторить", "Retry");
        e("Видео с ТВ прервалось.", "The video from the TV stopped.");
        e("Телефон не может показать видео с этого ТВ.", "This phone can't play the video from this TV.");
        e("Касание — OK, свайп — стрелки, удержание — «Назад»", "Tap for OK, swipe for the arrows, press and hold for Back");
        e("Домой", "Home");
        e("Вверх", "Up");
        e("Вниз", "Down");
        e("Влево", "Left");
        e("Вправо", "Right");
        e("Пауза / воспроизведение", "Play/pause");
        e("Клавиатура", "Keyboard");
        e("мс", "ms");
        // installing apps on the TV (InstallActivity)
        e("Установка на ТВ", "Install on TV");
        e("Выбрать файлы", "Choose files");
        e("Установить (%d)", "Install (%d)");
        e("Разрешить откат версии", "Allow downgrade");
        e("Выдать разрешения", "Grant permissions");
        e("Читаю файл…", "Reading the file…");
        e("В очереди", "Queued");
        e("Подключаюсь к ТВ…", "Connecting to the TV…");
        e("Устанавливаю…", "Installing…");
        e("Копирую OBB…", "Copying OBB…");
        e("Отменено", "Cancelled");
        e("%s из %s МБ · %s МБ/с", "%s of %s MB · %s MB/s");
        e("частей: %d", "%d parts");
        e("Не APK-файл", "Not an APK file");
        e("Файл не открылся", "Can't open the file");
        e("Зашифрованный .apkm — установить нельзя", "Encrypted .apkm can't be installed");
        e("Нет ТВ — выберите его в Flingport", "No TV — pick one in Flingport");
        e("Подтвердите на ТВ «Разрешить отладку» и повторите", "Accept “Allow debugging” on the TV and retry");
        e("Нужен ADB: «Отладка по сети» на ТВ", "Needs ADB: network debugging on the TV");
        e("Связь прервалась", "Connection lost");
        e("Другая подпись — удалите старую версию", "Different signature — uninstall the old version");
        e("На ТВ версия новее — разрешите откат", "Newer version on the TV — allow downgrade");
        e("Нужен более новый Android", "Needs a newer Android");
        e("Слишком старое для этого Android", "Too old for this Android");
        e("Не для процессора этого ТВ", "Not for this TV's CPU");
        e("Мало места на ТВ", "Not enough space on the TV");
        e("Не хватает частей приложения", "Parts of the app are missing");
        e("Конфликт с другим приложением", "Conflicts with another app");
        e("Нет нужной библиотеки на ТВ", "A required library is missing on the TV");
        e("ТВ запретил установку", "The TV blocked the install");
        e("Установка прервана", "Installation aborted");
        e("Файл повреждён", "The file is damaged");
    }

    static {
        // arranging the remote (MainActivity, RemoteLayout)
        e("Настроить пульт", "Arrange the remote");
        e("Вид пульта", "Remote layout");
        e("Классический", "Classic");
        e("Компактный", "Compact");
        e("Крупные кнопки", "Large keys");
        e("Плиток в ряд", "Tiles per row");
        e("Размер кнопок", "Key size");
        e("Порядок — тяните блок за точки. Переключатель — показать или скрыть.", "Order: drag a block by its dots. Switch: show or hide.");
        e("Перетащить", "Drag");
        e("Все изменения вы вносите на свой риск. Flingport и его авторы не несут ответственности за последствия любых ваших действий с телевизором, включая сбои в работе и потерю функций.",
                "You make all changes at your own risk. Flingport and its authors accept no liability for the consequences of anything you do to your TV, including malfunctions and lost features.");
        e("Только в тёмной теме.", "Dark theme only.");
        e("Аналоговый пульт", "Analog remote");
        e("Круг вместо кнопок-стрелок.", "A circle instead of the arrow keys.");
        e("Край круга или наклон — стрелки. Центр: касание — OK, удержание — «Назад».", "The edge or a lean is an arrow. The middle: tap for OK, hold for Back.");
        e("Нажмите у края круга или ведите палец: стрелка в ту сторону, чем дальше — тем чаще. В центре касание — OK, удержание — «Назад». Кнопки возвращаются в Настройках.",
                "Press near the edge or drag: an arrow that way, further means faster repeats. In the middle a tap is OK, a hold is Back. Settings bring the keys back.");
        e("Плитки приложений ТВ. Удерживайте плитку и тяните, чтобы переставить.", "Tiles of the TV's apps. Hold a tile and drag to move it.");
        e("Тачпад: свайп — стрелки, касание — OK. Мышь: курсор на ТВ, нужна отладка.", "Touchpad: swipe for the arrows, tap for OK. Mouse: a pointer on the TV, needs debugging.");
        e("Кнопки громкости телефона тоже управляют ТВ.", "The phone's volume keys control the TV too.");
        e("Текст уходит в поле, открытое на ТВ. Микрофон: удерживайте и говорите.", "The text goes into the field open on the TV. Mic: hold and speak.");
        e("Клавиша пульта, приложение, текст или уровень громкости. Добавляются в настройке пульта — карандаш.", "A remote key, an app, text or a volume level. Added while arranging the remote (the pencil).");
        e("Порядок блоков, скрытые блоки, свои кнопки, плиток в ряд, размер кнопок.", "Block order, hidden blocks, own keys, tiles per row, key size.");
        e("Пульт сохранён", "Remote saved");
        e("Выше", "Up");
        e("Ниже", "Down");
        e("Приложения", "Apps");
        e("Кнопки · Тачпад · Мышь", "Buttons · Touchpad · Mouse");
        e("Стрелки", "Arrow keys");
        e("Громкость", "Volume");
        e("Ползунки громкости", "Volume sliders");
        e("Свои кнопки", "Own keys");
        e("пинг %d мс", "ping %d ms");
        e("пинг —", "ping —");
        e("нет ответа", "no answer");
        e("не установлен", "not installed");
        e("Поставить Fling Agent", "Install Fling Agent");
        e("Обновить Fling Agent", "Update Fling Agent");
        e("Ставлю Fling Agent. Если ТВ спросит — подтвердите на его экране.", "Installing Fling Agent. If the TV asks, confirm on its screen.");
        e("Fling Agent работает на ТВ", "Fling Agent is running on the TV");
        e("Fling Agent не установился: ", "Fling Agent didn't install: ");
        e("мало места", "low storage");
        e("мало памяти", "low memory");
        e("перегрев", "overheating");
        e("слабый Wi‑Fi", "weak Wi‑Fi");
        e("отладка выключена", "debugging off");
        e("работает ✓", "running ✓");
        e("Показать значки приложений?", "Show the apps' icons?");
        e("Flingport поставит на ТВ помощник: он только читает названия и значки.",
                "Flingport installs a helper on the TV: it only reads the apps' names and icons.");
        e("Не нужно", "No, thanks");
        e("Быстрый жест уводит курсор дальше, медленный — точно.", "A quick swipe goes further, a slow one is precise.");
        e("Мышь: касание — щелчок, два пальца — прокрутка. Удерживайте значок мыши — скорость.",
                "Mouse: tap to click, two fingers to scroll. Hold the mouse icon for its speed.");
        e("Скорость курсора: %s×", "Pointer speed: %s×");
        e("Ускорение", "Acceleration");
        e("При медленном движении пальца курсор идёт точно за ним.",
                "With a slow move the pointer follows the finger exactly.");
        e("Связь с ТВ прервалась — подключаюсь снова.", "The link to the TV dropped. Connecting again.");
        e("ТВ не ответил вовремя — подключаюсь снова.", "The TV didn't answer in time. Connecting again.");
        e("ТВ не принял подключение. Он включён?", "The TV refused the connection. Is it on?");
        e("Свои кнопки: клавиша пульта, приложение, текст или громкость. Добавить — «+».",
                "Own keys: a remote key, an app, text or a volume level. Add with “+”.");
        e("Добавить кнопку", "Add a key");
        e("Переименовать", "Rename");
        e("Сдвинуть левее", "Move left");
        e("Сдвинуть правее", "Move right");
        e("Название кнопки", "Key name");
        e("Навигация", "Navigation");
        e("Воспроизведение", "Playback");
        e("Каналы и цифры", "Channels and digits");
        e("Цветные кнопки", "Colour keys");
        e("Другое", "Other");
        e("Играть / пауза", "Play / pause");
        e("Стоп", "Stop");
        e("Назад 10 с", "Back 10 s");
        e("Вперёд 10 с", "Forward 10 s");
        e("Предыдущее", "Previous");
        e("Следующее", "Next");
        e("Аудиодорожка", "Audio track");
        e("Источник", "Input");
        e("Телегид", "Guide");
        e("Инфо", "Info");
        e("Красная", "Red");
        e("Зелёная", "Green");
        e("Жёлтая", "Yellow");
        e("Синяя", "Blue");
        e("Вкл / выкл", "On / off");
        e("Включить", "Turn on");
        e("Сон", "Sleep");
        e("Приложение с ТВ", "An app on the TV");
        e("Свой текст", "Own text");
        e("Громкость на уровень", "Volume to a level");
        e("Сначала добавьте приложение на плитки — его можно будет поставить и сюда.",
                "Add the app to the tiles first, then it can go here too.");
        e("Что напечатать на ТВ", "What to type on the TV");
        e("Кнопка напечатает этот текст в поле, открытом на ТВ (поиск, логин).",
                "The key types this text into the field open on the TV (search, sign-in).");
        e("Кнопка сразу поставит эту громкость (0–100).", "The key sets this volume at once (0–100).");
        e("Нужно число от 0 до 100.", "Enter a number from 0 to 100.");
        e("Громкость %s", "Volume %s");
        e("Ввод текста", "Typing");
        // self-check (Guard)
        e("Эта копия Flingport изменена и не работает с ТВ.", "This copy of Flingport was modified and won't work with a TV.");
        e("Скачать Flingport с GitHub", "Get Flingport from GitHub");
        e("Файл %s повреждён — переустановите Flingport", "The file %s is damaged — reinstall Flingport");
        e("Файл обновления повреждён", "The update file is damaged");
        e("Файл обновления не от Flingport", "The update file isn't from Flingport");
    }
}
